package com.hakira.ledger.flink.market.rule;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.market.model.QuoteFacts;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.model.AlertRuleSpec;
import com.hakira.ledger.flink.risk.model.EvalSkip;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

/** B2 alert_eval_skip 写入（同 B1 表/SQL；普通 INSERT 仅吸收 1062；返回是否新插入）。 */
public final class MarketSkipWriter {
    private MarketSkipWriter() {}

    static final String INSERT_SQL = "INSERT INTO alert_eval_skip (rule_code, rule_version, event_id, event_type, "
            + "reason_code, detail, occurred_at, window_start, window_end, detected_at, run_id, is_replay, created_at) "
            + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,NOW(3))";

    public static EvalSkip skip(AlertRuleSpec rule, NormalizedEvent ev, long detectedAtMs, String reasonCode,
                                String detail, boolean isReplay, String runId) {
        EvalSkip s = new EvalSkip();
        s.ruleCode = rule.ruleCode;
        s.ruleVersion = rule.ruleVersion;
        s.eventId = ev.eventId;
        s.eventType = ev.eventType;
        s.reasonCode = reasonCode;
        s.detail = detail == null ? null : (detail.length() > 500 ? detail.substring(0, 500) : detail);
        s.occurredAt = ev.occurredAt;
        s.detectedAt = FlinkTime.formatEpochMs(detectedAtMs);
        s.runId = runId;
        s.isReplay = isReplay;
        return s;
    }

    public static boolean write(Connection conn, EvalSkip s, String defaultRunId, boolean defaultReplay) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(INSERT_SQL)) {
            ps.setString(1, s.ruleCode);
            ps.setString(2, s.ruleVersion);
            ps.setString(3, s.eventId);
            ps.setString(4, s.eventType);
            ps.setString(5, s.reasonCode);
            ps.setString(6, s.detail);
            ps.setString(7, s.occurredAt);
            ps.setString(8, s.windowStart);
            ps.setString(9, s.windowEnd);
            ps.setString(10, s.detectedAt);
            ps.setString(11, s.runId == null ? defaultRunId : s.runId);
            ps.setInt(12, (s.isReplay || defaultReplay) ? 1 : 0);
            ps.executeUpdate();
            return true;
        } catch (SQLException e) {
            if (e.getErrorCode() == 1062) return false;
            throw e;
        }
    }
}
