package com.hakira.ledger.quant.alert.mapper;

import com.hakira.ledger.quant.alert.support.AlertRows;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** PHASE3-03 B1 告警处置写路径（只写新表 + audit_log 镜像 + alert_event_outbox；不写业务/旧表）。 */
@Repository
@RequiredArgsConstructor
public class AlertDispositionMapper {

    private final JdbcTemplate jdbcTemplate;

    private static void bind(PreparedStatement ps, int i, Object v) throws SQLException {
        if (v == null) ps.setObject(i, null);
        else if (v instanceof LocalDateTime t) ps.setObject(i, t);
        else if (v instanceof Boolean b) ps.setObject(i, b ? 1 : 0);
        else ps.setObject(i, v);
    }

    public Map<String, Object> selectByRequestId(String alertId, String requestId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT " + AlertMapper.DISPOSITION_COLS + " FROM alert_disposition "
                + "WHERE alert_id = ? AND request_id = ?", alertId, requestId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private static final String INSERT_DISPOSITION = "INSERT INTO alert_disposition(disposition_id, alert_id, "
            + "alert_type, action, from_status, to_status, result, reason, basis, note, operator, operator_roles, "
            + "request_id, to_owner, override_flag, suppression_id, duplicate_of_alert_id, due_at, state_after_json, "
            + "created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";

    /** seq 由 MySQL AUTO_INCREMENT 生成，用 JDBC generated keys 取回（不应用层自算）。 */
    public long insertDisposition(Map<String, Object> d) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(INSERT_DISPOSITION, new String[]{"seq"});
            bind(ps, 1, d.get("dispositionId"));
            bind(ps, 2, d.get("alertId"));
            bind(ps, 3, d.get("alertType"));
            bind(ps, 4, d.get("action"));
            bind(ps, 5, d.get("fromStatus"));
            bind(ps, 6, d.get("toStatus"));
            bind(ps, 7, d.get("result"));
            bind(ps, 8, d.get("reason"));
            bind(ps, 9, d.get("basis"));
            bind(ps, 10, d.get("note"));
            bind(ps, 11, d.get("operator"));
            bind(ps, 12, d.get("operatorRoles"));
            bind(ps, 13, d.get("requestId"));
            bind(ps, 14, d.get("toOwner"));
            bind(ps, 15, AlertRows.bool(d.get("overrideFlag")) ? 1 : 0);
            bind(ps, 16, d.get("suppressionId"));
            bind(ps, 17, d.get("duplicateOfAlertId"));
            bind(ps, 18, d.get("dueAt"));
            bind(ps, 19, d.get("stateAfterJson"));
            bind(ps, 20, d.get("createdAt"));
            return ps;
        }, kh);
        Number key = kh.getKey();
        if (key == null) throw new IllegalStateException("alert_disposition seq 未返回");
        return key.longValue();
    }

    private static final String UPDATE_ALERT_STATE = "UPDATE realtime_alert SET status=?, owner=?, due_at=?, "
            + "escalated=?, escalated_at=?, pending_review_by=?, pending_review_at=?, pending_review_action=?, "
            + "pending_review_result=?, pending_review_reason=?, pending_review_basis=?, "
            + "pending_review_duplicate_of=?, pending_review_from_status=?, reviewer=?, reviewed_at=?, review_note=?, "
            + "close_result=?, close_reason=?, close_basis=?, closed_by=?, closed_at=?, suppressed_until=?, "
            + "status_changed_at=?, lock_version=lock_version+1, updated_at=NOW(3) WHERE alert_id=?";

    public int updateAlertState(Map<String, Object> a) {
        Object[] args = new Object[] {
                a.get("status"), a.get("owner"), a.get("dueAt"), AlertRows.bool(a.get("escalated")) ? 1 : 0,
                a.get("escalatedAt"), a.get("pendingReviewBy"), a.get("pendingReviewAt"),
                a.get("pendingReviewAction"), a.get("pendingReviewResult"), a.get("pendingReviewReason"),
                a.get("pendingReviewBasis"), a.get("pendingReviewDuplicateOf"), a.get("pendingReviewFromStatus"),
                a.get("reviewer"), a.get("reviewedAt"), a.get("reviewNote"), a.get("closeResult"),
                a.get("closeReason"), a.get("closeBasis"), a.get("closedBy"), a.get("closedAt"),
                a.get("suppressedUntil"), a.get("statusChangedAt"), a.get("alertId")
        };
        return jdbcTemplate.update(UPDATE_ALERT_STATE, args);
    }

    public int insertSuppression(Map<String, Object> s) {
        return jdbcTemplate.update(
                "INSERT INTO alert_suppression(suppression_id, dedupe_key, alert_id, rule_code, subject_type, "
                + "subject_id, suppressed_from, suppressed_until, reason, operator) VALUES(?,?,?,?,?,?,?,?,?,?)",
                s.get("suppressionId"), s.get("dedupeKey"), s.get("alertId"), s.get("ruleCode"),
                s.get("subjectType"), s.get("subjectId"), s.get("suppressedFrom"), s.get("suppressedUntil"),
                s.get("reason"), s.get("operator"));
    }

    public int revokeSuppression(String suppressionId, String alertId, LocalDateTime revokedAt, String revokedBy,
            String revokeReason) {
        return jdbcTemplate.update(
                "UPDATE alert_suppression SET revoked_at=?, revoked_by=?, revoke_reason=? "
                + "WHERE suppression_id=? AND alert_id=? AND revoked_at IS NULL",
                revokedAt, revokedBy, revokeReason, suppressionId, alertId);
    }

    public Map<String, Object> selectSuppression(String suppressionId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT suppression_id AS suppressionId, dedupe_key AS dedupeKey, alert_id AS alertId, "
                + "rule_code AS ruleCode, subject_type AS subjectType, subject_id AS subjectId, "
                + "suppressed_from AS suppressedFrom, suppressed_until AS suppressedUntil, reason, operator, "
                + "created_at AS createdAt, revoked_at AS revokedAt, revoked_by AS revokedBy, "
                + "revoke_reason AS revokeReason FROM alert_suppression WHERE suppression_id = ?", suppressionId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** 该 dedupeKey 的有效抑制（未撤销且未过期）的最大 suppressed_until；无则 null。 */
    public LocalDateTime selectMaxActiveSuppressedUntil(String dedupeKey, LocalDateTime now) {
        Timestamp ts = jdbcTemplate.queryForObject(
                "SELECT MAX(suppressed_until) FROM alert_suppression WHERE dedupe_key = ? "
                + "AND revoked_at IS NULL AND suppressed_until > ?", Timestamp.class, dedupeKey, now);
        return ts == null ? null : ts.toLocalDateTime();
    }

    public int insertOutbox(String eventId, String alertId, String eventType, String dedupeKey, String payload) {
        return jdbcTemplate.update(
                "INSERT INTO alert_event_outbox(event_id, alert_id, event_type, dedupe_key, payload, status) "
                + "VALUES(?,?,?,?,?,'NEW') ON DUPLICATE KEY UPDATE event_id=event_id",
                eventId, alertId, eventType, dedupeKey, payload);
    }

    public int insertAuditLog(String operation, String operator, String entityType, String entityId, String detail) {
        return jdbcTemplate.update(
                "INSERT INTO audit_log(operation, operator, entity_type, entity_id, detail) VALUES(?,?,?,?,?)",
                operation, operator, entityType, entityId, detail);
    }

    public List<Map<String, Object>> selectPendingOutbox(int limit) {
        return jdbcTemplate.queryForList(
                "SELECT event_id AS eventId, alert_id AS alertId, event_type AS eventType, dedupe_key AS dedupeKey, "
                + "payload, retry_count AS retryCount FROM alert_event_outbox WHERE status = 'NEW' "
                + "ORDER BY created_at ASC, event_id ASC LIMIT ?", limit);
    }

    public int markOutboxSent(String eventId) {
        return jdbcTemplate.update(
                "UPDATE alert_event_outbox SET status='SENT', sent_at=NOW(3), last_error=NULL WHERE event_id = ?",
                eventId);
    }

    public int markOutboxAttempt(String eventId, int retryCount, String status, String lastError) {
        return jdbcTemplate.update(
                "UPDATE alert_event_outbox SET retry_count=?, status=?, last_error=? WHERE event_id = ?",
                retryCount, status, lastError, eventId);
    }
}
