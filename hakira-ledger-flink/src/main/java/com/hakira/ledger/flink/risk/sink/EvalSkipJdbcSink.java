package com.hakira.ledger.flink.risk.sink;

import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.metrics.RiskMetrics;
import com.hakira.ledger.flink.risk.model.EvalSkip;
import org.apache.flink.api.common.state.CheckpointListener;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.streaming.api.functions.sink.RichSinkFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;

/** alert_eval_skip 幂等写入：ON DUPLICATE KEY UPDATE skip_id=skip_id（仅吸收 duplicate-key）。 */
public class EvalSkipJdbcSink extends RichSinkFunction<EvalSkip> implements CheckpointListener {
    private static final Logger LOG = LoggerFactory.getLogger(EvalSkipJdbcSink.class);
    private static final long serialVersionUID = 1L;
    private static final String INSERT_SQL = "INSERT INTO alert_eval_skip (rule_code, rule_version, event_id, event_type, "
            + "reason_code, detail, occurred_at, window_start, window_end, detected_at, run_id, is_replay, created_at) "
            + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,NOW(3))";
    private final RiskRunLedger ledger;
    private final RiskMetrics metrics;
    private transient Connection conn;
    private transient PreparedStatement insert;

    public EvalSkipJdbcSink(RiskRunLedger ledger, RiskMetrics metrics) {
        this.ledger = ledger;
        this.metrics = metrics;
    }

    @Override
    public void open(Configuration parameters) throws Exception {
        super.open(parameters);
        conn = com.hakira.ledger.flink.risk.util.RiskJdbc.connect(ledger.getJdbcUrl(), ledger.getJdbcUser(), ledger.getJdbcPassword());
        conn.setAutoCommit(true);
        insert = conn.prepareStatement(INSERT_SQL);
    }

    @Override
    public void invoke(EvalSkip s, Context context) throws Exception {
        insert.setString(1, s.ruleCode);
        insert.setString(2, s.ruleVersion);
        insert.setString(3, s.eventId);
        insert.setString(4, s.eventType);
        insert.setString(5, s.reasonCode);
        insert.setString(6, s.detail);
        insert.setString(7, s.occurredAt);
        insert.setString(8, s.windowStart);
        insert.setString(9, s.windowEnd);
        insert.setString(10, s.detectedAt);
        insert.setString(11, s.runId == null ? ledger.getRunId() : s.runId);
        insert.setInt(12, s.isReplay ? 1 : 0);
        try {
            insert.executeUpdate();
            metrics.recordSkip(s.reasonCode);
            metrics.maybeFlush(ledger, System.currentTimeMillis());
        } catch (java.sql.SQLException e) {
            // 同 AlertSinkCore：Connector/J 默认 CLIENT_FOUND_ROWS 下 ON DUPLICATE KEY no-op 返回 1；
            // 用普通 INSERT + 仅吸收 1062 duplicate-key，避免重放时重复计 dlq/lateSkip。
            if (e.getErrorCode() != 1062) throw e;
        }
    }

    @Override
    public void notifyCheckpointComplete(long checkpointId) {
        try {
            metrics.flush(ledger);
        } catch (Exception ex) {
            LOG.warn("b1 eval-skip metrics flush on checkpoint failed: {}", ex.getMessage());
        }
    }

    @Override
    public void close() throws Exception {
        try { metrics.flush(ledger); } catch (Exception ex) { LOG.warn("b1 eval-skip metrics flush on close failed: {}", ex.getMessage()); }
        if (insert != null) { try { insert.close(); } catch (Exception ignored) {} }
        if (conn != null) { try { conn.close(); } catch (Exception ignored) {} }
        super.close();
    }
}
