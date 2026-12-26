package com.hakira.ledger.flink.risk.function;

import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.metrics.RiskMetrics;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.model.EvalSkip;
import com.hakira.ledger.flink.risk.rule.EventFields;
import com.hakira.ledger.flink.risk.rule.EventRuleEvaluator;
import com.hakira.ledger.flink.risk.rule.ObservationRuleEvaluator;
import com.hakira.ledger.flink.risk.rule.RiskObservationDao;
import com.hakira.ledger.flink.risk.util.RiskJson;
import org.apache.flink.api.common.state.CheckpointListener;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.streaming.api.functions.ProcessFunction;
import org.apache.flink.util.Collector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;
import java.util.Map;

/**
 * 逐事件规则：ORDER_FILLED → BIG_AMOUNT / NEGATIVE_CASH / ORDER_FILL_CHAIN_INVALID；
 * AUDIT.* → STREAM-001/002（AUDIT.TRADE_BOOKED 的 VOUCHER 由 gate 分支评估）；
 * 同时负责全部规则必填字段校验（EVENT_FIELD_MISSING）。
 */
public class EventRuleFunction extends ProcessFunction<NormalizedEvent, AlertHit> implements CheckpointListener {
    private static final Logger LOG = LoggerFactory.getLogger(EventRuleFunction.class);
    private static final long serialVersionUID = 1L;
    private final RiskRunLedger ledger;
    private final RiskMetrics metrics;
    private final RiskObservationDao dao;

    public EventRuleFunction(RiskRunLedger ledger, RiskMetrics metrics) {
        this(ledger, metrics, new RiskObservationDao(ledger.getJdbcUrl(), ledger.getJdbcUser(), ledger.getJdbcPassword()));
    }

    public EventRuleFunction(RiskRunLedger ledger, RiskMetrics metrics, RiskObservationDao dao) {
        this.ledger = ledger;
        this.metrics = metrics;
        this.dao = dao;
    }

    @Override
    public void open(Configuration parameters) throws Exception {
        super.open(parameters);
        try {
            dao.open();
        } catch (SQLException e) {
            throw new IllegalStateException("cannot open observation db connection: " + e.getMessage(), e);
        }
    }

    @Override
    public void notifyCheckpointComplete(long checkpointId) {
        try {
            metrics.flush(ledger);
        } catch (Exception ex) {
            LOG.warn("b1 event-rules metrics flush on checkpoint failed: {}", ex.getMessage());
        }
    }

    @Override
    public void close() throws Exception {
        metrics.flush(ledger);
        dao.close();
        super.close();
    }

    @Override
    public void processElement(NormalizedEvent e, Context ctx, Collector<AlertHit> out) {
        long detectedAtMs = System.currentTimeMillis();
        Map<String, Object> data = RiskJson.parseData(e.dataJson);
        EventRuleEvaluator.Outcome all = new EventRuleEvaluator.Outcome();
        if ("ORDER_FILLED".equals(e.eventType)) {
            metrics.recordEvaluated();
            all.skips.addAll(EventRuleEvaluator.validateOrderFilledFields(e, data, detectedAtMs));
            all.hits.addAll(EventRuleEvaluator.evaluateOrderFilled(e, data, detectedAtMs).hits);
            ObservationRuleEvaluator.Outcome obs = ObservationRuleEvaluator.observeOrderFilled(e, data, dao, detectedAtMs);
            all.hits.addAll(obs.hits);
            all.skips.addAll(obs.skips);
        } else if (EventFields.isAudit(e)) {
            metrics.recordEvaluated();
            all.skips.addAll(EventRuleEvaluator.validateAuditFields(e, data, detectedAtMs));
            all.hits.addAll(EventRuleEvaluator.evaluateAudit(e, data, detectedAtMs).hits);
        }
        for (EvalSkip s : all.skips) ctx.output(RiskTags.SKIP_TAG, s);
        for (AlertHit h : all.hits) out.collect(h);
        metrics.maybeFlush(ledger, System.currentTimeMillis());
    }
}
