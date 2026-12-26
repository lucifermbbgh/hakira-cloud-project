package com.hakira.ledger.flink.market.function;

import com.hakira.ledger.flink.contract.DlqEventWriter;
import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.market.job.MarketTopics;
import com.hakira.ledger.flink.market.metrics.MarketMetrics;
import com.hakira.ledger.flink.market.model.PositionFact;
import com.hakira.ledger.flink.market.model.PortfolioThresholdRow;
import com.hakira.ledger.flink.market.model.QuoteData;
import com.hakira.ledger.flink.market.model.QuoteFacts;
import com.hakira.ledger.flink.market.model.ScopeFacts;
import com.hakira.ledger.flink.market.rule.MarketBucketKey;
import com.hakira.ledger.flink.market.rule.MarketObservationDao;
import com.hakira.ledger.flink.market.rule.MarketQuoteSnapshotWriter;
import com.hakira.ledger.flink.market.rule.MarketRuleCatalog;
import com.hakira.ledger.flink.market.rule.MarketRuleEvaluator;
import com.hakira.ledger.flink.market.rule.MarketSkipWriter;
import com.hakira.ledger.flink.market.rule.PositionThresholdResolver;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.model.AlertRuleSpec;
import com.hakira.ledger.flink.risk.model.EvalSkip;
import com.hakira.ledger.flink.risk.rule.ObservationRuleEvaluator;
import com.hakira.ledger.flink.risk.util.RiskJdbc;
import org.apache.flink.api.common.state.CheckpointListener;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.streaming.api.functions.ProcessFunction;
import org.apache.flink.util.Collector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.List;
import java.util.Map;

/**
 * B2 行情处理：语义校验 → market_quote_snapshot 幂等写 → stale/范围判断 → 只读查询（关注/持仓/阈值）→
 * MarketRuleEvaluator 纯函数 → AlertHit 输出到 B1 AlertJdbcSink；未评估/缺字段/查询失败写 alert_eval_skip。
 */
public class QuoteEvaluateFunction extends ProcessFunction<NormalizedEvent, AlertHit> implements CheckpointListener {
    private static final long serialVersionUID = 1L;
    private static final Logger LOG = LoggerFactory.getLogger(QuoteEvaluateFunction.class);

    private final RiskRunLedger ledger;
    private final MarketMetrics metrics;
    private transient Connection conn;
    private transient MarketObservationDao dao;

    public QuoteEvaluateFunction(RiskRunLedger ledger, MarketMetrics metrics) {
        this.ledger = ledger;
        this.metrics = metrics;
    }

    private boolean isReplay() { return "REPLAY".equals(ledger.getRunMode()); }

    @Override
    public void open(Configuration parameters) throws Exception {
        super.open(parameters);
        conn = RiskJdbc.connect(ledger.getJdbcUrl(), ledger.getJdbcUser(), ledger.getJdbcPassword());
        conn.setAutoCommit(true);
        dao = new MarketObservationDao(conn);
    }

    @Override
    public void close() throws Exception {
        try { metrics.flush(ledger); } catch (Exception ex) { LOG.warn("b2 quote metrics flush failed: {}", ex.getMessage()); }
        if (conn != null) { try { conn.close(); } catch (Exception ignored) {} }
        super.close();
    }

    @Override
    public void notifyCheckpointComplete(long checkpointId) {
        try { metrics.flush(ledger); } catch (Exception ex) { LOG.warn("b2 quote metrics flush on checkpoint failed: {}", ex.getMessage()); }
    }

    @Override
    public void processElement(NormalizedEvent ev, Context ctx, Collector<AlertHit> out) throws Exception {
        long nowMs = System.currentTimeMillis();
        String nowDb = FlinkTime.formatEpochMs(nowMs);
        QuoteData.ParseResult pr = QuoteData.parse(ev);
        if (!pr.ok()) {
            boolean inserted = DlqEventWriter.write(conn, ev.topic, ev.partitionNo, ev.kafkaOffset, ev.eventId,
                    pr.reasonCode, pr.detail, ev.rawPayloadHash, ev.rawPayload, ledger.getRunId());
            if (inserted) metrics.recordDlq();
            metrics.maybeFlush(ledger, nowMs);
            return;
        }
        QuoteData q = pr.data;
        metrics.recordQuotesSeen();
        boolean stored = MarketQuoteSnapshotWriter.write(conn, ev, q, nowDb, isReplay(), ledger.getRunId());
        if (stored) metrics.recordSnapshotStored(); else metrics.recordSnapshotDuplicate();
        if (q.stale) {
            metrics.recordQuoteStale();
            metrics.maybeFlush(ledger, nowMs);
            return;
        }

        int[] counts;
        try {
            counts = dao.scopeCounts(q.code);
        } catch (SQLException ex) {
            LOG.error("b2 quote scope lookup failed eventId={} code={}: {}", ev.eventId, q.code, ex.getMessage());
            for (AlertRuleSpec rule : MarketRuleCatalog.all()) {
                writeSkip(rule, ev, nowMs, "LOOKUP_FAILED", "SCOPE_LOOKUP_FAILED: " + ObservationRuleEvaluator.sqlDetail(ex));
            }
            metrics.maybeFlush(ledger, nowMs);
            return;
        }
        boolean holding = counts[0] > 0;
        boolean manual = counts[1] > 0;
        if (!holding && !manual) {
            metrics.recordQuoteOutOfScope();
            metrics.maybeFlush(ledger, nowMs);
            return;
        }

        ScopeFacts scope = new ScopeFacts();
        scope.inScope = true;
        scope.holding = holding;
        scope.manual = manual;
        // 本事件查询失败的规则掩码：失败规则不进 evaluator（不再用默认阈值回退，不得同时写 skip + hit）
        Set<String> failedRules = new LinkedHashSet<>();

        if (manual) {
            try {
                MarketObservationDao.WatchRow w = dao.findWatch(q.code);
                if (w != null) {
                    scope.manualBelowPrice = w.alertBelowPrice;
                    scope.manualAbovePrice = w.alertAbovePrice;
                    scope.manualChangePctAbs = w.changePctAbs;
                } else {
                    scope.manual = false;
                }
            } catch (SQLException ex) {
                // §5.8：手工关注查询异常 → reasonCode=WATCH_ITEM_LOOKUP_FAILED，受影响规则
                // WATCH_PRICE_THRESHOLD + QUOTE_DAILY_MOVE；本事件屏蔽这两条规则（不得回落 RULE_DEFAULT 5.0 误报）
                failedRules.add("WATCH_PRICE_THRESHOLD");
                failedRules.add("QUOTE_DAILY_MOVE");
                for (String rc : new String[]{"WATCH_PRICE_THRESHOLD", "QUOTE_DAILY_MOVE"}) {
                    writeSkip(MarketRuleCatalog.require(rc), ev, nowMs, "WATCH_ITEM_LOOKUP_FAILED",
                            "watch_item lookup: " + ObservationRuleEvaluator.sqlDetail(ex));
                }
            }
        }

        List<PositionFact> positions = new ArrayList<>();
        if (holding) {
            try {
                positions = dao.positions(q.code);
            } catch (SQLException ex) {
                // §5.8：持仓查询异常 → reasonCode=POSITION_LOOKUP_FAILED，3 条 POSITION 规则均屏蔽
                for (String rc : new String[]{"POSITION_COST_BREAK", "POSITION_STOP_LOSS", "POSITION_TAKE_PROFIT"}) {
                    failedRules.add(rc);
                    writeSkip(MarketRuleCatalog.require(rc), ev, nowMs, "POSITION_LOOKUP_FAILED",
                            "positions query: " + ObservationRuleEvaluator.sqlDetail(ex));
                }
            }
        }
        for (PositionFact p : positions) scope.holdingAccounts.add(p.accountId);

        QuoteFacts f = new QuoteFacts();
        f.event = ev;
        f.quote = q;
        f.detectedAtMs = nowMs;
        f.evaluatedAtDb = nowDb;
        f.bucket = MarketBucketKey.bucket(q.quoteTimeEpochMs, MarketRuleCatalog.require("QUOTE_DAILY_MOVE").dedupeWindowMinutes);
        f.scope = scope;
        f.positions = positions;
        f.isReplay = isReplay();
        f.thresholdsByAccount = new LinkedHashMap<>();
        f.failedRules = failedRules;

        for (PositionFact p : positions) {
            QuoteFacts.AccountThresholds at = new QuoteFacts.AccountThresholds();
            f.thresholdsByAccount.put(p.accountId, at);
            try {
                List<PortfolioThresholdRow> rows = dao.thresholds(p.accountId, q.code);
                at.stopLoss = PositionThresholdResolver.resolveStopLoss(rows);
                at.takeProfit = PositionThresholdResolver.resolveTakeProfit(rows);
            } catch (SQLException ex) {
                // §5.8：阈值候选查询异常同样写 POSITION_LOOKUP_FAILED，但只影响 STOP/TAKE（本账户），
                // 不影响 POSITION_COST_BREAK（它不需要组合阈值）。
                at.thresholdsFailed = true;
                for (String rc : new String[]{"POSITION_STOP_LOSS", "POSITION_TAKE_PROFIT"}) {
                    writeSkip(MarketRuleCatalog.require(rc), ev, nowMs, "POSITION_LOOKUP_FAILED",
                            "threshold candidates query account=" + p.accountId + ": " + ObservationRuleEvaluator.sqlDetail(ex));
                }
            }
        }

        metrics.recordQuoteEvaluated();
        MarketRuleEvaluator.EvalResult result = MarketRuleEvaluator.evaluate(f);
        for (MarketRuleEvaluator.SkipSpec s : result.skips) {
            writeSkip(MarketRuleCatalog.require(s.ruleCode), ev, nowMs, s.reasonCode, s.detail);
        }
        for (AlertHit hit : result.hits) out.collect(hit);
        metrics.maybeFlush(ledger, nowMs);
    }

    private void writeSkip(AlertRuleSpec rule, NormalizedEvent ev, long nowMs, String reason, String detail) throws SQLException {
        EvalSkip s = MarketSkipWriter.skip(rule, ev, nowMs, reason, detail, isReplay(), ledger.getRunId());
        boolean inserted = MarketSkipWriter.write(conn, s, ledger.getRunId(), isReplay());
        if (inserted) metrics.recordEvalSkip();
    }
}