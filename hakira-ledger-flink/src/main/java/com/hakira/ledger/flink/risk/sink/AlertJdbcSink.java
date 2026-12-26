package com.hakira.ledger.flink.risk.sink;

import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.metrics.RiskMetrics;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.model.AlertRuleSpec;
import com.hakira.ledger.flink.risk.rule.DedupePlanner;
import com.hakira.ledger.flink.risk.rule.RiskRuleCatalog;
import org.apache.flink.api.common.state.CheckpointListener;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.streaming.api.functions.sink.RichSinkFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.DriverManager;

/** B1 告警幂等 JDBC sink：每个 hit 一个事务；单写者（parallelism=1）；checkpoint 回写账本。 */
public class AlertJdbcSink extends RichSinkFunction<AlertHit> implements CheckpointListener {
    private static final long serialVersionUID = 1L;
    private static final Logger LOG = LoggerFactory.getLogger(AlertJdbcSink.class);
    private final RiskRunLedger ledger;
    private final RiskMetrics metrics;
    private final RuleLookup ruleLookup;
    private transient Connection conn;

    /** B1 旧构造：默认 RiskRuleCatalog::get（不捕获的静态方法引用，Serializable）。 */
    public AlertJdbcSink(RiskRunLedger ledger, RiskMetrics metrics) {
        this(ledger, metrics, RiskRuleCatalog::get);
    }

    /** C3：B2 注入 MarketRuleCatalog::get；B1 默认构造行为不变。 */
    public AlertJdbcSink(RiskRunLedger ledger, RiskMetrics metrics, RuleLookup ruleLookup) {
        this.ledger = ledger;
        this.metrics = metrics;
        this.ruleLookup = ruleLookup;
    }

    @Override
    public void open(Configuration parameters) throws Exception {
        super.open(parameters);
        conn = com.hakira.ledger.flink.risk.util.RiskJdbc.connect(ledger.getJdbcUrl(), ledger.getJdbcUser(), ledger.getJdbcPassword());
        conn.setAutoCommit(true);
    }

    @Override
    public void invoke(AlertHit hit, Context context) throws Exception {
        AlertRuleSpec rule = ruleLookup == null ? null : ruleLookup.get(hit.ruleCode);
        if (rule == null) throw new IllegalStateException("unknown rule in AlertHit: " + hit.ruleCode);
        metrics.recordRuleHit(hit.ruleCode);
        AlertSinkCore.SinkResult r = AlertSinkCore.process(conn, hit, rule, ledger.getRunId());
        if (r.duplicate) {
            metrics.recordDuplicate();
        } else {
            metrics.recordOutput();
            switch (r.kind) {
                case NEW: metrics.recordCreated(); break;
                case REOPEN: metrics.recordReopened(); break;
                case ACCUMULATE_ACTIVE:
                case ACCUMULATE_TERMINAL:
                case SUPPRESSED: metrics.recordAccumulated(); break;
                default: break;
            }
        }
        metrics.maybeFlush(ledger, System.currentTimeMillis());
    }

    @Override
    public void notifyCheckpointComplete(long checkpointId) {
        try {
            metrics.flush(ledger);
        } catch (Exception ex) {
            LOG.warn("b1 alert-sink metrics flush on checkpoint failed: {}", ex.getMessage());
        }
        try {
            ledger.checkpoint(checkpointId, null);
        } catch (Exception ex) {
            LOG.error("b1 ledger checkpoint update failed: checkpointId={}, error={}", checkpointId, ex.getMessage());
        }
    }

    @Override
    public void close() throws Exception {
        try { metrics.flush(ledger); } catch (Exception ex) { LOG.warn("b1 metrics flush on close failed: {}", ex.getMessage()); }
        if (conn != null) { try { conn.close(); } catch (Exception ignored) {} }
        super.close();
    }
}