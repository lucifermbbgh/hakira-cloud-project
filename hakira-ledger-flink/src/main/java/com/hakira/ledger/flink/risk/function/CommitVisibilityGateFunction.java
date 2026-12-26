package com.hakira.ledger.flink.risk.function;

import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.metrics.RiskMetrics;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.model.AlertRuleSpec;
import com.hakira.ledger.flink.risk.model.EvalSkip;
import com.hakira.ledger.flink.risk.model.GatePending;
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

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * AUDIT.TRADE_BOOKED 提交可见性门（keyed by entryId）：
 * processing grace（默认 3000ms）+ 有界重试 [2000,5000,10000] 确认 journal_entry 已提交可见后才评估
 * VOUCHER_BOOKING_MISMATCH；不可见不产生 Hit；耗尽写 alert_eval_skip(LOOKUP_NOT_VISIBLE)。
 */
public class CommitVisibilityGateFunction extends KeyedProcessFunction<String, NormalizedEvent, AlertHit> {
    private static final long serialVersionUID = 1L;
    private final RiskRunLedger ledger;
    private final RiskMetrics metrics;
    private final RiskObservationDao dao;
    private transient MapState<String, GatePending> pending;

    public CommitVisibilityGateFunction(RiskRunLedger ledger, RiskMetrics metrics) {
        this(ledger, metrics, new RiskObservationDao(ledger.getJdbcUrl(), ledger.getJdbcUser(), ledger.getJdbcPassword()));
    }

    public CommitVisibilityGateFunction(RiskRunLedger ledger, RiskMetrics metrics, RiskObservationDao dao) {
        this.ledger = ledger;
        this.metrics = metrics;
        this.dao = dao;
    }

    private boolean isReplay() { return "REPLAY".equals(ledger.getRunMode()); }

    @Override
    public void open(Configuration parameters) throws Exception {
        super.open(parameters);
        pending = getRuntimeContext().getMapState(
                new MapStateDescriptor<>("b1-voucher-gate-pending", String.class, GatePending.class));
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
        if (!"AUDIT.TRADE_BOOKED".equals(e.eventType)) return;
        Map<String, Object> data = RiskJson.parseData(e.dataJson);
        String entryId = EventFields.text(data, "entityId");
        if (entryId == null) return;
        AlertRuleSpec rule = RiskRuleCatalog.require("VOUCHER_BOOKING_MISMATCH");
        long graceMs = rule.longParam("visibilityGraceMs", 3000L);
        GatePending p = new GatePending();
        p.entryId = entryId;
        p.eventId = e.eventId;
        p.occurredAt = e.occurredAt;
        p.publishedAt = e.publishedAt;
        p.receivedAt = e.receivedAt;
        p.occurredAtEpochMs = e.occurredAtEpochMs;
        p.lateArrival = e.lateArrival;
        p.attempt = 0;
        p.deadlineMs = ctx.timerService().currentProcessingTime() + graceMs;
        p.eventType = e.eventType;
        pending.put(e.eventId, p);
        ctx.timerService().registerProcessingTimeTimer(p.deadlineMs);
    }

    @Override
    public void onTimer(long timestamp, OnTimerContext ctx, Collector<AlertHit> out) throws Exception {
        AlertRuleSpec rule = RiskRuleCatalog.require("VOUCHER_BOOKING_MISMATCH");
        List<GatePending> due = new ArrayList<>();
        for (Map.Entry<String, GatePending> en : pending.entries()) {
            GatePending p = en.getValue();
            if (p != null && p.deadlineMs <= timestamp) due.add(p);
        }
        List<Long> retries = rule.longListParam("visibilityRetryDelaysMs");
        for (GatePending p : due) {
            long detectedAtMs = System.currentTimeMillis();
            boolean visible;
            try {
                visible = dao.journalVisible(p.entryId);
            } catch (SQLException ex) {
                ctx.output(RiskTags.SKIP_TAG, EvalSkip.of(rule, p.eventId, p.eventType, p.occurredAt, detectedAtMs,
                        "LOOKUP_FAILED", ObservationRuleEvaluator.sqlDetail(ex), isReplay()));
                pending.remove(p.eventId);
                continue;
            }
            if (visible) {
                ObservationRuleEvaluator.Outcome outcome =
                        ObservationRuleEvaluator.voucherBooking(rule, toEvent(p), p.entryId, dao, detectedAtMs);
                for (EvalSkip s : outcome.skips) ctx.output(RiskTags.SKIP_TAG, s);
                for (AlertHit h : outcome.hits) out.collect(h);
                pending.remove(p.eventId);
            } else if (p.attempt < retries.size()) {
                long delay = retries.get(p.attempt);
                p.attempt = p.attempt + 1;
                p.deadlineMs = timestamp + delay;
                pending.put(p.eventId, p);
                ctx.timerService().registerProcessingTimeTimer(p.deadlineMs);
            } else {
                ctx.output(RiskTags.SKIP_TAG, EvalSkip.of(rule, p.eventId, p.eventType, p.occurredAt, detectedAtMs,
                        "LOOKUP_NOT_VISIBLE", "entry not visible after retries: entryId=" + p.entryId, isReplay()));
                pending.remove(p.eventId);
            }
        }
        metrics.maybeFlush(ledger, System.currentTimeMillis());
    }

    private NormalizedEvent toEvent(GatePending p) {
        NormalizedEvent e = new NormalizedEvent();
        e.eventId = p.eventId;
        e.eventType = p.eventType;
        e.occurredAt = p.occurredAt;
        e.publishedAt = p.publishedAt;
        e.receivedAt = p.receivedAt;
        e.occurredAtEpochMs = p.occurredAtEpochMs;
        e.lateArrival = p.lateArrival;
        e.replay = isReplay();
        e.tradeDate = p.occurredAt == null ? null : p.occurredAt.substring(0, Math.min(10, p.occurredAt.length()));
        return e;
    }
}
