package com.hakira.ledger.flink.risk.sink;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.model.AlertRuleSpec;
import com.hakira.ledger.flink.risk.rule.AlertHits;
import com.hakira.ledger.flink.risk.rule.DedupePlanner;
import com.hakira.ledger.flink.risk.util.DbTime;
import com.hakira.ledger.flink.risk.util.RiskJson;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * AlertJdbcSink 的事务核心（§4.8，单测可直接用 RecordingJdbc 连接驱动）：
 * 每个 hit 一个事务：latest FOR UPDATE → 有效抑制 → DedupePlanner → occurrence 幂等插入 →
 * NEW / ACCUMULATE / REOPEN / SUPPRESSED 分支 → 系统 disposition / outbox → commit。
 * 重复 occurrence 不改状态、不计数、不发 outbox；仅 LIVE 时把 has_live_occurrence 置 1。
 */
public final class AlertSinkCore {
    private AlertSinkCore() {}

    public static class SinkResult {
        public DedupePlanner.Kind kind;
        public String alertId;
        public String occurrenceId;
        public boolean duplicate;
        public int cycleNo;
        public int occurrenceCount;
        public int reopenCount;
    }

    private static final String SELECT_LATEST = "SELECT alert_id, status, cycle_no, occurrence_count, reopen_count, last_seen_at, "
            + "has_live_occurrence FROM realtime_alert WHERE dedupe_key=? ORDER BY cycle_no DESC LIMIT 1 FOR UPDATE";
    private static final String SELECT_SUPPRESSION = "SELECT suppression_id, suppressed_until FROM alert_suppression "
            + "WHERE dedupe_key=? AND revoked_at IS NULL AND suppressed_until > ? ORDER BY suppressed_until DESC LIMIT 1";

    private static final String INSERT_OCCURRENCE = "INSERT INTO alert_occurrence (occurrence_id, alert_id, rule_code, rule_version, "
            + "dedupe_key, occurrence_key, event_id, source_event_ids, occurred_at, published_at, received_at, window_start, window_end, "
            + "detected_at, visible_at, late_arrival, is_replay, observed_json, data_cutoff, run_id, created_at) "
            + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";

    private static final String INSERT_ALERT = "INSERT INTO realtime_alert (alert_id, dedupe_key, rule_code, rule_version, origin, "
            + "has_live_occurrence, cycle_no, severity, status, subject_type, subject_id, account_id, code, order_id, fill_id, entry_id, "
            + "title, summary, expected_json, actual_json, actual_impact_json, potential_impact_json, first_seen_at, first_event_at, "
            + "first_published_at, first_received_at, last_seen_at, last_event_at, occurrence_count, reopen_count, status_changed_at, "
            + "due_at, data_cutoff, evidence_as_of, suppressed_until, created_at, updated_at) "
            + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";

    private static final String UPDATE_ACCUMULATE = "UPDATE realtime_alert SET occurrence_count=occurrence_count+1, last_seen_at=?, "
            + "last_event_at=GREATEST(COALESCE(last_event_at, ?), ?), data_cutoff=?, evidence_as_of=?, expected_json=?, actual_json=?, "
            + "summary=?, actual_impact_json=COALESCE(?, actual_impact_json), potential_impact_json=COALESCE(?, potential_impact_json), "
            + "has_live_occurrence=CASE WHEN ? THEN 1 ELSE has_live_occurrence END, updated_at=? WHERE alert_id=?";

    private static final String UPDATE_REOPEN = "UPDATE realtime_alert SET status='OPEN', reopen_count=reopen_count+1, "
            + "occurrence_count=occurrence_count+1, owner=NULL, due_at=?, escalated=0, escalated_at=NULL, pending_review_by=NULL, "
            + "pending_review_at=NULL, pending_review_action=NULL, pending_review_result=NULL, pending_review_reason=NULL, "
            + "pending_review_basis=NULL, pending_review_duplicate_of=NULL, pending_review_from_status=NULL, reviewer=NULL, "
            + "reviewed_at=NULL, review_note=NULL, close_result=NULL, close_reason=NULL, close_basis=NULL, closed_by=NULL, closed_at=NULL, "
            + "suppressed_until=NULL, last_seen_at=?, last_event_at=GREATEST(COALESCE(last_event_at, ?), ?), status_changed_at=?, "
            + "data_cutoff=?, evidence_as_of=?, expected_json=?, actual_json=?, summary=?, "
            + "actual_impact_json=COALESCE(?, actual_impact_json), potential_impact_json=COALESCE(?, potential_impact_json), "
            + "has_live_occurrence=CASE WHEN ? THEN 1 ELSE has_live_occurrence END, updated_at=? WHERE alert_id=?";

    private static final String INSERT_DISPOSITION = "INSERT INTO alert_disposition (disposition_id, alert_id, alert_type, action, "
            + "from_status, to_status, result, operator, request_id, override_flag, due_at, state_after_json, created_at) "
            + "VALUES (?,?,'REALTIME_ALERT',?,?,?,NULL,'system',NULL,0,?,?,?)";

    private static final String INSERT_OUTBOX = "INSERT INTO alert_event_outbox (event_id, alert_id, event_type, dedupe_key, payload, "
            + "status, retry_count, created_at, updated_at) VALUES (?,?,?,?,?,'NEW',0,?,?) "
            + "ON DUPLICATE KEY UPDATE event_id=event_id";

    public static SinkResult process(Connection conn, AlertHit hit, AlertRuleSpec rule, String runId) throws SQLException {
        boolean prevAuto = conn.getAutoCommit();
        conn.setAutoCommit(false);
        try {
            String nowDb = queryNow(conn);
            long nowMs = DbTime.toEpochMs(nowDb);
            DedupePlanner.Latest latest = selectLatest(conn, hit.dedupeKey());
            DedupePlanner.Suppression suppression = selectSuppression(conn, hit.dedupeKey(), nowDb);
            DedupePlanner.Decision decision = DedupePlanner.decide(latest, suppression, rule, nowMs);
            String alertId = decision.kind == DedupePlanner.Kind.NEW ? newAlertId(nowDb) : latest.alertId;
            if (decision.kind == DedupePlanner.Kind.SUPPRESSED) hit.markSuppressed();

            String occurrenceId = newId("AOC-", nowDb, 8);
            int occAffected = insertOccurrence(conn, hit, alertId, occurrenceId, runId, nowDb);
            if (occAffected == 0) {
                // B3 定稿：只有成功插入的 is_replay=0 occurrence 才计入 has_live_occurrence。
                // duplicate occurrence 分支只 COMMIT + duplicateCount 返回：不改状态/计数/outbox/可见性。
                conn.commit();
                SinkResult r = new SinkResult();
                r.kind = decision.kind;
                r.alertId = latest == null ? null : latest.alertId;
                r.occurrenceId = occurrenceId;
                r.duplicate = true;
                r.cycleNo = decision.cycleNo;
                r.occurrenceCount = latest == null ? 0 : latest.occurrenceCount;
                r.reopenCount = latest == null ? 0 : latest.reopenCount;
                return r;
            }

            SinkResult r = new SinkResult();
            r.kind = decision.kind;
            r.alertId = alertId;
            r.occurrenceId = occurrenceId;
            r.duplicate = false;
            r.cycleNo = decision.cycleNo;
            int isLive = hit.isReplay ? 0 : 1;
            switch (decision.kind) {
                case NEW: {
                    String dueAt = DbTime.plusMinutes(nowDb, rule.dueMinutes);
                    insertAlert(conn, hit, rule, alertId, decision.cycleNo, nowDb, dueAt);
                    insertDisposition(conn, alertId, "CREATED", null, "OPEN", dueAt,
                            stateJson("OPEN", dueAt, 0), nowDb);
                    insertOutbox(conn, hit, alertId, occurrenceId, "ALERT.RAISED", "OPEN", 1, nowDb);
                    r.occurrenceCount = 1;
                    r.reopenCount = 0;
                    break;
                }
                case ACCUMULATE_ACTIVE:
                case ACCUMULATE_TERMINAL:
                case SUPPRESSED: {
                    updateAccumulate(conn, hit, alertId, nowDb, isLive);
                    if (decision.kind == DedupePlanner.Kind.ACCUMULATE_ACTIVE) {
                        insertOutbox(conn, hit, alertId, occurrenceId, "ALERT.UPDATED", latest.status,
                                latest.occurrenceCount + 1, nowDb);
                    }
                    r.occurrenceCount = latest.occurrenceCount + 1;
                    r.reopenCount = latest.reopenCount;
                    break;
                }
                case REOPEN: {
                    String dueAt = DbTime.plusMinutes(nowDb, rule.dueMinutes);
                    updateReopen(conn, hit, alertId, nowDb, dueAt, isLive);
                    insertDisposition(conn, alertId, "REOPENED", latest.status, "OPEN", dueAt,
                            stateJson("OPEN", dueAt, latest.reopenCount + 1), nowDb);
                    insertOutbox(conn, hit, alertId, occurrenceId, "ALERT.UPDATED", "OPEN",
                            latest.occurrenceCount + 1, nowDb);
                    r.occurrenceCount = latest.occurrenceCount + 1;
                    r.reopenCount = latest.reopenCount + 1;
                    break;
                }
                default:
                    throw new IllegalStateException("unexpected decision: " + decision.kind);
            }
            conn.commit();
            return r;
        } catch (SQLException | RuntimeException e) {
            try { conn.rollback(); } catch (Exception ignored) {}
            throw e;
        } finally {
            try { conn.setAutoCommit(prevAuto); } catch (Exception ignored) {}
        }
    }

    // ------------------------------------------------------------------ queries

    static String queryNow(Connection conn) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT NOW(3)");
             ResultSet rs = ps.executeQuery()) {
            if (rs.next()) {
                LocalDateTime ldt = DbTime.read(rs, 1);
                if (ldt != null) return FlinkTime.DB_FMT.format(ldt);
            }
        }
        return FlinkTime.nowDb();
    }

    static DedupePlanner.Latest selectLatest(Connection conn, String dedupeKey) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(SELECT_LATEST)) {
            ps.setString(1, dedupeKey);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                DedupePlanner.Latest l = new DedupePlanner.Latest();
                l.alertId = rs.getString(1);
                l.status = rs.getString(2);
                l.cycleNo = rs.getInt(3);
                l.occurrenceCount = rs.getInt(4);
                l.reopenCount = rs.getInt(5);
                String lastSeen = DbTime.readDbString(rs, 6);
                l.lastSeenMs = lastSeen == null ? 0L : DbTime.toEpochMs(lastSeen);
                l.hasLiveOccurrence = rs.getInt(7) != 0;
                return l;
            }
        }
    }

    static DedupePlanner.Suppression selectSuppression(Connection conn, String dedupeKey, String nowDb) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(SELECT_SUPPRESSION)) {
            ps.setString(1, dedupeKey);
            ps.setString(2, nowDb);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                DedupePlanner.Suppression s = new DedupePlanner.Suppression();
                s.suppressionId = rs.getString(1);
                String until = DbTime.readDbString(rs, 2);
                s.suppressedUntilMs = until == null ? 0L : DbTime.toEpochMs(until);
                return s;
            }
        }
    }

    // ------------------------------------------------------------------ writes

    private static int insertOccurrence(Connection conn, AlertHit hit, String alertId, String occurrenceId,
                                        String runId, String nowDb) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(INSERT_OCCURRENCE)) {
            ps.setString(1, occurrenceId);
            ps.setString(2, alertId);
            ps.setString(3, hit.ruleCode);
            ps.setString(4, hit.ruleVersion);
            ps.setString(5, hit.dedupeKey());
            ps.setString(6, hit.occurrenceKey);
            ps.setString(7, hit.eventId);
            ps.setString(8, RiskJson.toJson(hit.sourceEventIds == null ? List.of() : hit.sourceEventIds));
            ps.setString(9, hit.occurredAt);
            ps.setString(10, hit.publishedAt);
            ps.setString(11, hit.receivedAt);
            ps.setString(12, hit.windowStart);
            ps.setString(13, hit.windowEnd);
            ps.setString(14, hit.detectedAt);
            ps.setString(15, nowDb);
            ps.setInt(16, hit.lateArrival ? 1 : 0);
            ps.setInt(17, hit.isReplay ? 1 : 0);
            ps.setString(18, hit.observedJson);
            ps.setString(19, hit.detectedAt);
            ps.setString(20, runId);
            ps.setString(21, nowDb);
            return ps.executeUpdate();
        } catch (SQLException e) {
            // MySQL Connector/J 默认 CLIENT_FOUND_ROWS：ON DUPLICATE KEY UPDATE occurrence_id=occurrence_id
            // 对重复行也返回 affectedRows=1，无法区分新插入（重放会误走 ACCUMULATE/outbox）。
            // 依详设 §4.8.1：改用普通 INSERT，仅吸收 duplicate-key(1062)；其它 SQLException 抛出回滚。
            if (e.getErrorCode() == 1062) return 0;
            throw e;
        }
    }

    private static void insertAlert(Connection conn, AlertHit hit, AlertRuleSpec rule, String alertId, int cycleNo,
                                    String nowDb, String dueAt) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(INSERT_ALERT)) {
            int i = 1;
            ps.setString(i++, alertId);
            ps.setString(i++, hit.dedupeKey());
            ps.setString(i++, hit.ruleCode);
            ps.setString(i++, hit.ruleVersion);
            ps.setString(i++, hit.isReplay ? "REPLAY" : "LIVE");
            ps.setInt(i++, hit.isReplay ? 0 : 1);
            ps.setInt(i++, cycleNo);
            ps.setString(i++, hit.severity);
            ps.setString(i++, "OPEN");
            ps.setString(i++, hit.subjectType);
            ps.setString(i++, hit.subjectId);
            ps.setString(i++, hit.accountId);
            ps.setString(i++, hit.code);
            ps.setString(i++, hit.orderId);
            ps.setString(i++, hit.fillId);
            ps.setString(i++, hit.entryId);
            ps.setString(i++, hit.title);
            ps.setString(i++, hit.summary);
            ps.setString(i++, hit.expectedJson);
            ps.setString(i++, hit.actualJson);
            ps.setString(i++, hit.actualImpactJson);
            ps.setString(i++, hit.potentialImpactJson);
            ps.setString(i++, nowDb);
            ps.setString(i++, hit.occurredAt);
            ps.setString(i++, hit.publishedAt);
            ps.setString(i++, hit.receivedAt);
            ps.setString(i++, nowDb);
            ps.setString(i++, hit.occurredAt);
            ps.setInt(i++, 1);
            ps.setInt(i++, 0);
            ps.setString(i++, nowDb);
            ps.setString(i++, dueAt);
            ps.setString(i++, hit.detectedAt);
            ps.setString(i++, hit.detectedAt);
            ps.setString(i++, null);
            ps.setString(i++, nowDb);
            ps.setString(i++, nowDb);
            ps.executeUpdate();
        }
    }

    private static void updateAccumulate(Connection conn, AlertHit hit, String alertId, String nowDb, int isLive) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(UPDATE_ACCUMULATE)) {
            int i = 1;
            ps.setString(i++, nowDb);
            ps.setString(i++, hit.occurredAt);
            ps.setString(i++, hit.occurredAt);
            ps.setString(i++, hit.detectedAt);
            ps.setString(i++, hit.detectedAt);
            ps.setString(i++, hit.expectedJson);
            ps.setString(i++, hit.actualJson);
            ps.setString(i++, hit.summary);
            ps.setString(i++, hit.actualImpactJson);
            ps.setString(i++, hit.potentialImpactJson);
            ps.setInt(i++, isLive);
            ps.setString(i++, nowDb);
            ps.setString(i++, alertId);
            ps.executeUpdate();
        }
    }

    private static void updateReopen(Connection conn, AlertHit hit, String alertId, String nowDb, String dueAt,
                                     int isLive) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(UPDATE_REOPEN)) {
            int i = 1;
            ps.setString(i++, dueAt);
            ps.setString(i++, nowDb);
            ps.setString(i++, hit.occurredAt);
            ps.setString(i++, hit.occurredAt);
            ps.setString(i++, nowDb);
            ps.setString(i++, hit.detectedAt);
            ps.setString(i++, hit.detectedAt);
            ps.setString(i++, hit.expectedJson);
            ps.setString(i++, hit.actualJson);
            ps.setString(i++, hit.summary);
            ps.setString(i++, hit.actualImpactJson);
            ps.setString(i++, hit.potentialImpactJson);
            ps.setInt(i++, isLive);
            ps.setString(i++, nowDb);
            ps.setString(i++, alertId);
            ps.executeUpdate();
        }
    }

    private static void insertDisposition(Connection conn, String alertId, String action, String fromStatus, String toStatus,
                                          String dueAt, String stateJson, String nowDb) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(INSERT_DISPOSITION)) {
            ps.setString(1, newId("ADP-", nowDb, 8));
            ps.setString(2, alertId);
            ps.setString(3, action);
            ps.setString(4, fromStatus);
            ps.setString(5, toStatus);
            ps.setString(6, dueAt);
            ps.setString(7, stateJson);
            ps.setString(8, nowDb);
            ps.executeUpdate();
        }
    }

    private static void insertOutbox(Connection conn, AlertHit hit, String alertId, String occurrenceId, String eventType,
                                     String status, int occurrenceCount, String nowDb) throws SQLException {
        String eventId = "AEV:" + alertId + ":OCC:" + occurrenceId;
        Map<String, Object> env = new LinkedHashMap<>();
        env.put("eventId", eventId);
        env.put("type", eventType);
        env.put("source", "flink-risk-review");
        env.put("occurredAt", DbTime.toIso(nowDb));
        env.put("publishedAt", DbTime.toIso(nowDb));
        env.put("schemaVersion", "1.0");
        String subject = hit.subjectType + ":" + hit.subjectId;
        env.put("subject", subject);
        env.put("correlationId", alertId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("alertType", "REALTIME_ALERT");
        data.put("alertId", alertId);
        data.put("dedupeKey", hit.dedupeKey());
        data.put("severity", hit.severity);
        data.put("status", status);
        data.put("subject", subject);
        data.put("ruleCode", hit.ruleCode);
        data.put("ruleVersion", hit.ruleVersion);
        data.put("occurrenceCount", occurrenceCount);
        env.put("data", data);
        try (PreparedStatement ps = conn.prepareStatement(INSERT_OUTBOX)) {
            ps.setString(1, eventId);
            ps.setString(2, alertId);
            ps.setString(3, eventType);
            ps.setString(4, hit.dedupeKey());
            ps.setString(5, RiskJson.toJson(env));
            ps.setString(6, nowDb);
            ps.setString(7, nowDb);
            ps.executeUpdate();
        }
    }

    // ------------------------------------------------------------------ helpers

    public static String stateJson(String status, String dueAt, int reopenCount) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", status);
        m.put("owner", null);
        m.put("dueAt", dueAt);
        m.put("escalated", false);
        m.put("escalatedAt", null);
        m.put("reopenCount", reopenCount);
        m.put("pendingReview", null);
        m.put("closed", null);
        m.put("suppressedUntil", null);
        return RiskJson.toJson(m);
    }

    private static String compactTs(String nowDb) {
        String digits = nowDb.replaceAll("[^0-9]", "");
        return digits.length() >= 14 ? digits.substring(0, 14) : digits;
    }

    private static String newId(String prefix, String nowDb, int hexLen) {
        String hex = UUID.randomUUID().toString().replace("-", "");
        return prefix + compactTs(nowDb) + "-" + hex.substring(0, hexLen);
    }

    static String newAlertId(String nowDb) {
        return newId("ALT-", nowDb, 6);
    }
}