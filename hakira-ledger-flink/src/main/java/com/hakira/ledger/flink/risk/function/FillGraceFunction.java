package com.hakira.ledger.flink.risk.function;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.metrics.RiskMetrics;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.model.AlertRuleSpec;
import com.hakira.ledger.flink.risk.model.EvalSkip;
import com.hakira.ledger.flink.risk.model.PendingFill;
import com.hakira.ledger.flink.risk.rule.EventFields;
import com.hakira.ledger.flink.risk.rule.ObservationRuleEvaluator;
import com.hakira.ledger.flink.risk.rule.RiskObservationDao;
import com.hakira.ledger.flink.risk.rule.RiskRuleCatalog;
import com.hakira.ledger.flink.risk.util.RiskJson;
import org.apache.flink.api.common.state.MapState;
import org.apache.flink.api.common.state.MapStateDescriptor;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.streaming.api.functions.KeyedProcessFunction;
import org.apache.flink.util.Collector;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * FILL_WITHOUT_VOUCHER：keyed by fillId；processing-time timer（now+graceMs）；
 * 到点查询 trade_voucher_link / event_consume_log；无 link → Hit(TIMER:sourceEventId)；
 * 查询异常 → LOOKUP_FAILED skip（不误报），到点不重试（靠 replay）。
 */
public class FillGraceFunction extends KeyedProcessFunction<String, NormalizedEvent, AlertHit> {
    private static final long serialVersionUID = 1L;
    private final RiskRunLedger ledger;
    private final RiskMetrics metrics;
    private final RiskObservationDao dao;
    private transient MapState<String, PendingFill> pending;

    public FillGraceFunction(RiskRunLedger ledger, RiskMetrics metrics) {
        this(ledger, metrics, new RiskObservationDao(ledger.getJdbcUrl(), ledger.getJdbcUser(), ledger.getJdbcPassword()));
    }

    public FillGraceFunction(RiskRunLedger ledger, RiskMetrics metrics, RiskObservationDao dao) {
        this.ledger = ledger;
        this.metrics = metrics;
        this.dao = dao;
    }

    private boolean isReplay() { return "REPLAY".equals(ledger.getRunMode()); }

    @Override
    public void open(Configuration parameters) throws Exception {
        super.open(parameters);
        pending = getRuntimeContext().getMapState(new MapStateDescriptor<>("b1-fill-grace-pending", String.class, PendingFill.class));
        try {
            dao.open();
        } catch (SQLException e) {
            throw new IllegalStateException("cannot open observation db connection: " + e.getMessage(), e);
        }
    }

    @Override
    public void close() throws Exception {
        dao.close();
        super.close();
    }

    @Override
    public void processElement(NormalizedEvent e, Context ctx, Collector<AlertHit> out) throws Exception {
        if (!"ORDER_FILLED".equals(e.eventType)) return;
        Map<String, Object> data = RiskJson.parseData(e.dataJson);
        String fillId = EventFields.text(data, "fillId");
        BigDecimal amount = EventFields.decimal(data, "amount");
        if (fillId == null || amount == null) return;
        AlertRuleSpec rule = RiskRuleCatalog.require("FILL_WITHOUT_VOUCHER");
        long graceMs = rule.longParam("graceMs", 120000L);
        PendingFill p = new PendingFill();
        p.eventId = e.eventId;
        p.fillId = fillId;
        p.occurredAt = e.occurredAt;
        p.publishedAt = e.publishedAt;
        p.receivedAt = e.receivedAt;
        p.occurredAtEpochMs = e.occurredAtEpochMs;
        p.tradeDate = e.tradeDate;
        p.accountId = EventFields.text(data, "accountId");
        p.code = EventFields.text(data, "code");
        p.side = EventFields.text(data, "side");
        p.amount = amount.toPlainString();
        p.fees = EventFields.sumFees(data).toPlainString();
        p.deadlineMs = ctx.timerService().currentProcessingTime() + graceMs;
        pending.put(e.eventId, p);
        ctx.timerService().registerProcessingTimeTimer(p.deadlineMs);
    }

    @Override
    public void onTimer(long timestamp, OnTimerContext ctx, Collector<AlertHit> out) throws Exception {
        AlertRuleSpec rule = RiskRuleCatalog.require("FILL_WITHOUT_VOUCHER");
        List<PendingFill> due = new ArrayList<>();
        for (Map.Entry<String, PendingFill> en : pending.entries()) {
            PendingFill p = en.getValue();
            if (p != null && p.deadlineMs <= timestamp) due.add(p);
        }
        for (PendingFill p : due) {
            long detectedAtMs = System.currentTimeMillis();
            String observedAt = FlinkTime.formatEpochMs(detectedAtMs);
            try {
                RiskObservationDao.LinkRow link = dao.findLinkByFillId(p.fillId);
                RiskObservationDao.ConsumeLogRow log = dao.findConsumeLog(p.eventId, p.fillId);
                if (link == null) {
                    long wm = ctx.timerService().currentWatermark();
                    boolean late = RiskLateMarkFunction.isLate(wm, p.occurredAtEpochMs);
                    out.collect(ObservationRuleEvaluator.fillWithoutVoucherHit(rule, p, log, detectedAtMs, late, isReplay(), observedAt));
                }
            } catch (SQLException ex) {
                ctx.output(RiskTags.SKIP_TAG, EvalSkip.of(rule, p.eventId, "ORDER_FILLED", p.occurredAt, detectedAtMs,
                        "LOOKUP_FAILED", ObservationRuleEvaluator.sqlDetail(ex), isReplay()));
            }
            pending.remove(p.eventId);
        }
        metrics.maybeFlush(ledger, System.currentTimeMillis());
    }
}
