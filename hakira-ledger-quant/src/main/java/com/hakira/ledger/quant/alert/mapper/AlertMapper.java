package com.hakira.ledger.quant.alert.mapper;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** PHASE3-03 B1 实时告警只读查询（realtime_alert / alert_occurrence / alert_disposition / alert_rule / alert_eval_skip）。 */
@Repository
@RequiredArgsConstructor
public class AlertMapper {

    private final JdbcTemplate jdbcTemplate;

    public static final String ALERT_COLS =
            "a.alert_id AS alertId, a.dedupe_key AS dedupeKey, a.rule_code AS ruleCode, a.rule_version AS ruleVersion, "
            + "a.origin AS origin, a.has_live_occurrence AS hasLiveOccurrence, a.cycle_no AS cycleNo, a.severity AS severity, "
            + "a.status AS status, a.subject_type AS subjectType, a.subject_id AS subjectId, a.account_id AS accountId, "
            + "a.code AS code, a.order_id AS orderId, a.fill_id AS fillId, a.entry_id AS entryId, a.title AS title, "
            + "a.summary AS summary, a.expected_json AS expectedJson, a.actual_json AS actualJson, "
            + "a.actual_impact_json AS actualImpactJson, a.potential_impact_json AS potentialImpactJson, "
            + "a.first_seen_at AS firstSeenAt, a.first_event_at AS firstEventAt, a.first_published_at AS firstPublishedAt, "
            + "a.first_received_at AS firstReceivedAt, a.last_seen_at AS lastSeenAt, a.last_event_at AS lastEventAt, "
            + "a.occurrence_count AS occurrenceCount, a.reopen_count AS reopenCount, a.status_changed_at AS statusChangedAt, "
            + "a.owner AS owner, a.due_at AS dueAt, a.escalated AS escalated, a.escalated_at AS escalatedAt, "
            + "a.pending_review_by AS pendingReviewBy, a.pending_review_at AS pendingReviewAt, "
            + "a.pending_review_action AS pendingReviewAction, a.pending_review_result AS pendingReviewResult, "
            + "a.pending_review_reason AS pendingReviewReason, a.pending_review_basis AS pendingReviewBasis, "
            + "a.pending_review_duplicate_of AS pendingReviewDuplicateOf, a.pending_review_from_status AS pendingReviewFromStatus, "
            + "a.reviewer AS reviewer, a.reviewed_at AS reviewedAt, a.review_note AS reviewNote, "
            + "a.close_result AS closeResult, a.close_reason AS closeReason, a.close_basis AS closeBasis, "
            + "a.closed_by AS closedBy, a.closed_at AS closedAt, a.suppressed_until AS suppressedUntil, "
            + "a.data_cutoff AS dataCutoff, a.evidence_as_of AS evidenceAsOf, a.lock_version AS lockVersion, "
            + "a.created_at AS createdAt, a.updated_at AS updatedAt";

    public static final String DISPOSITION_COLS =
            "seq, disposition_id AS dispositionId, alert_id AS alertId, alert_type AS alertType, action, "
            + "from_status AS fromStatus, to_status AS toStatus, result, reason, basis, note, operator, "
            + "operator_roles AS operatorRoles, request_id AS requestId, to_owner AS toOwner, override_flag AS overrideFlag, "
            + "suppression_id AS suppressionId, duplicate_of_alert_id AS duplicateOfAlertId, due_at AS dueAt, "
            + "state_after_json AS stateAfterJson, created_at AS createdAt";

    public Map<String, Object> selectAlert(String alertId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT " + ALERT_COLS + " FROM realtime_alert a WHERE a.alert_id = ?", alertId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public Map<String, Object> selectAlertForUpdate(String alertId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT " + ALERT_COLS + " FROM realtime_alert a WHERE a.alert_id = ? FOR UPDATE", alertId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public int countAlert(String alertId) {
        Long n = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM realtime_alert WHERE alert_id = ?", Long.class, alertId);
        return n == null ? 0 : n.intValue();
    }

    /** 列表静态过滤：rule/account/code/severity/from-to/origin；asOf 模式追加 created_at ≤ asOf。 */
    public List<Map<String, Object>> listRealtimeAlerts(String ruleCode, String accountId, String code,
            List<String> severities, LocalDateTime from, LocalDateTime to, String origin, LocalDateTime asOf) {
        StringBuilder sql = new StringBuilder("SELECT " + ALERT_COLS + " FROM realtime_alert a WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (ruleCode != null) { sql.append(" AND a.rule_code = ?"); args.add(ruleCode); }
        if (accountId != null) { sql.append(" AND a.account_id = ?"); args.add(accountId); }
        if (code != null) { sql.append(" AND a.code = ?"); args.add(code); }
        if (severities != null && !severities.isEmpty()) {
            sql.append(" AND a.severity IN (");
            for (int i = 0; i < severities.size(); i++) sql.append(i == 0 ? "?" : ",?");
            sql.append(")");
            args.addAll(severities);
        }
        if (from != null) { sql.append(" AND a.first_seen_at >= ?"); args.add(from); }
        if (to != null) { sql.append(" AND a.first_seen_at < ?"); args.add(to); }
        if (origin != null) { sql.append(" AND a.origin = ?"); args.add(origin); }
        if (asOf != null) { sql.append(" AND a.created_at <= ?"); args.add(asOf); }
        sql.append(" ORDER BY a.alert_id");
        return jdbcTemplate.queryForList(sql.toString(), args.toArray());
    }

    public Map<String, Object> selectRule(String ruleCode, String ruleVersion) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT rule_code AS ruleCode, rule_version AS ruleVersion, rule_name AS ruleName, family, severity, "
                + "trigger_type AS triggerType, subject_type AS subjectType, params_json AS paramsJson, "
                + "window_json AS windowJson, dedupe_window_minutes AS dedupeWindowMinutes, "
                + "reopen_policy AS reopenPolicy, due_minutes AS dueMinutes, close_requires_result AS closeRequiresResult, "
                + "close_requires_second_review AS closeRequiresSecondReview, legacy_rule_code AS legacyRuleCode, "
                + "legacy_superseded AS legacySuperseded, enabled, effective_from AS effectiveFrom, created_at AS createdAt "
                + "FROM alert_rule WHERE rule_code = ? AND rule_version = ?", ruleCode, ruleVersion);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public List<Map<String, Object>> listRules() {
        return jdbcTemplate.queryForList(
                "SELECT rule_code AS ruleCode, rule_version AS ruleVersion, rule_name AS ruleName, family, severity, "
                + "trigger_type AS triggerType, subject_type AS subjectType, params_json AS paramsJson, "
                + "window_json AS windowJson, dedupe_window_minutes AS dedupeWindowMinutes, "
                + "reopen_policy AS reopenPolicy, due_minutes AS dueMinutes, close_requires_result AS closeRequiresResult, "
                + "close_requires_second_review AS closeRequiresSecondReview, legacy_rule_code AS legacyRuleCode, "
                + "legacy_superseded AS legacySuperseded, enabled, effective_from AS effectiveFrom "
                + "FROM alert_rule ORDER BY rule_code, rule_version");
    }

    public List<Map<String, Object>> listOccurrences(String alertId, int limit, LocalDateTime asOf) {
        String sql = "SELECT occurrence_id AS occurrenceId, alert_id AS alertId, rule_code AS ruleCode, "
                + "rule_version AS ruleVersion, dedupe_key AS dedupeKey, occurrence_key AS occurrenceKey, "
                + "event_id AS eventId, source_event_ids AS sourceEventIds, occurred_at AS occurredAt, "
                + "published_at AS publishedAt, received_at AS receivedAt, window_start AS windowStart, "
                + "window_end AS windowEnd, detected_at AS detectedAt, visible_at AS visibleAt, "
                + "late_arrival AS lateArrival, is_replay AS isReplay, observed_json AS observedJson, "
                + "data_cutoff AS dataCutoff, run_id AS runId FROM alert_occurrence WHERE alert_id = ?"
                + (asOf != null ? " AND visible_at <= ?" : "")
                + " ORDER BY visible_at DESC, occurrence_id DESC LIMIT ?";
        if (asOf != null) return jdbcTemplate.queryForList(sql, alertId, asOf, limit);
        return jdbcTemplate.queryForList(sql, alertId, limit);
    }

    /** 证据用：按 visible_at 升序取全部（asOf 过滤）。 */
    public List<Map<String, Object>> listOccurrencesAsc(String alertId, LocalDateTime asOf) {
        String sql = "SELECT occurrence_id AS occurrenceId, alert_id AS alertId, rule_code AS ruleCode, "
                + "rule_version AS ruleVersion, dedupe_key AS dedupeKey, occurrence_key AS occurrenceKey, "
                + "event_id AS eventId, source_event_ids AS sourceEventIds, occurred_at AS occurredAt, "
                + "published_at AS publishedAt, received_at AS receivedAt, window_start AS windowStart, "
                + "window_end AS windowEnd, detected_at AS detectedAt, visible_at AS visibleAt, "
                + "late_arrival AS lateArrival, is_replay AS isReplay, observed_json AS observedJson, "
                + "data_cutoff AS dataCutoff, run_id AS runId FROM alert_occurrence WHERE alert_id = ?"
                + (asOf != null ? " AND visible_at <= ?" : "")
                + " ORDER BY visible_at ASC, occurrence_id ASC";
        if (asOf != null) return jdbcTemplate.queryForList(sql, alertId, asOf);
        return jdbcTemplate.queryForList(sql, alertId);
    }

    public Map<String, Object> occurrenceAgg(String alertId, LocalDateTime asOf) {
        String sql = "SELECT COUNT(*) AS cnt, MIN(visible_at) AS minVisibleAt, MAX(visible_at) AS lastSeenAt, "
                + "MAX(detected_at) AS maxDetectedAt, MAX(occurred_at) AS lastEventAt FROM alert_occurrence WHERE alert_id = ?"
                + (asOf != null ? " AND visible_at <= ?" : "");
        List<Map<String, Object>> rows = asOf != null
                ? jdbcTemplate.queryForList(sql, alertId, asOf) : jdbcTemplate.queryForList(sql, alertId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public int countLiveOccurrences(String alertId, LocalDateTime asOf) {
        String sql = "SELECT COUNT(*) FROM alert_occurrence WHERE alert_id = ? AND is_replay = 0"
                + (asOf != null ? " AND visible_at <= ?" : "");
        Long n = asOf != null
                ? jdbcTemplate.queryForObject(sql, Long.class, alertId, asOf)
                : jdbcTemplate.queryForObject(sql, Long.class, alertId);
        return n == null ? 0 : n.intValue();
    }

    /** as-of occurrence 聚合（按 alert 分组，visible_at ≤ asOf）。 */
    public List<Map<String, Object>> occurrenceAggAsOf(LocalDateTime asOf) {
        return jdbcTemplate.queryForList(
                "SELECT alert_id AS alertId, COUNT(*) AS cnt, MAX(visible_at) AS lastSeenAt, "
                + "MAX(detected_at) AS maxDetectedAt, MAX(occurred_at) AS lastEventAt "
                + "FROM alert_occurrence WHERE visible_at <= ? GROUP BY alert_id",
                asOf);
    }

    /** as-of：存在 LIVE occurrence（is_replay=0 且 visible_at ≤ asOf）的 alert_id 列表。 */
    public List<Map<String, Object>> liveAlertIdsAsOf(LocalDateTime asOf) {
        return jdbcTemplate.queryForList(
                "SELECT DISTINCT alert_id AS alertId FROM alert_occurrence WHERE is_replay = 0 AND visible_at <= ?",
                asOf);
    }

    /** as-of：每个 alert 截至 asOf 的最新一条 occurrence 的 observed_json（用于 expected/actual 回放）。 */
    public List<Map<String, Object>> latestOccurrencesAsOf(LocalDateTime asOf) {
        return jdbcTemplate.queryForList(
                "SELECT alertId, observedJson FROM (SELECT alert_id AS alertId, observed_json AS observedJson, "
                + "ROW_NUMBER() OVER (PARTITION BY alert_id ORDER BY visible_at DESC, occurrence_id DESC) AS rn "
                + "FROM alert_occurrence WHERE visible_at <= ?) t WHERE rn = 1",
                asOf);
    }

    /** as-of：每个 alert 截至 asOf 的最新 seq disposition 的 state_after_json。 */
    public List<Map<String, Object>> latestStatesAsOf(LocalDateTime asOf) {
        return jdbcTemplate.queryForList(
                "SELECT alertId, stateAfterJson FROM (SELECT alert_id AS alertId, state_after_json AS stateAfterJson, "
                + "ROW_NUMBER() OVER (PARTITION BY alert_id ORDER BY seq DESC) AS rn FROM alert_disposition "
                + "WHERE created_at <= ?) t WHERE rn = 1",
                asOf);
    }

    public List<Map<String, Object>> acknowledgedAlertIds(LocalDateTime asOf) {
        String sql = "SELECT DISTINCT alert_id AS alertId FROM alert_disposition WHERE action = 'ACKNOWLEDGE'"
                + (asOf != null ? " AND created_at <= ?" : "");
        if (asOf != null) return jdbcTemplate.queryForList(sql, asOf);
        return jdbcTemplate.queryForList(sql);
    }

    public List<Map<String, Object>> listDispositions(String alertId, LocalDateTime asOf) {
        String sql = "SELECT " + DISPOSITION_COLS + " FROM alert_disposition WHERE alert_id = ?"
                + (asOf != null ? " AND created_at <= ?" : "") + " ORDER BY seq ASC";
        if (asOf != null) return jdbcTemplate.queryForList(sql, alertId, asOf);
        return jdbcTemplate.queryForList(sql, alertId);
    }

    public List<Map<String, Object>> listSuppressions(String alertId, LocalDateTime asOf) {
        String sql = "SELECT suppression_id AS suppressionId, dedupe_key AS dedupeKey, alert_id AS alertId, "
                + "rule_code AS ruleCode, subject_type AS subjectType, subject_id AS subjectId, "
                + "suppressed_from AS suppressedFrom, suppressed_until AS suppressedUntil, reason, operator, "
                + "created_at AS createdAt, revoked_at AS revokedAt, revoked_by AS revokedBy, revoke_reason AS revokeReason "
                + "FROM alert_suppression WHERE alert_id = ?" + (asOf != null ? " AND created_at <= ?" : "")
                + " ORDER BY created_at ASC, suppression_id ASC";
        if (asOf != null) return jdbcTemplate.queryForList(sql, alertId, asOf);
        return jdbcTemplate.queryForList(sql, alertId);
    }

    public List<Map<String, Object>> listEvalSkips(String ruleCode, String reasonCode, int limit, int offset) {
        return listEvalSkips(ruleCode, reasonCode, null, limit, offset);
    }

    /** PHASE3-04 C4：eval-skips 可选 family 过滤（规则目录 family 精确匹配）。 */
    public List<Map<String, Object>> listEvalSkips(String ruleCode, String reasonCode, List<String> families,
            int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT skip_id AS skipId, rule_code AS ruleCode, "
                + "rule_version AS ruleVersion, event_id AS eventId, event_type AS eventType, reason_code AS reasonCode, "
                + "detail, occurred_at AS occurredAt, window_start AS windowStart, window_end AS windowEnd, "
                + "detected_at AS detectedAt, run_id AS runId, is_replay AS isReplay FROM alert_eval_skip WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (ruleCode != null) { sql.append(" AND rule_code = ?"); args.add(ruleCode); }
        if (reasonCode != null) { sql.append(" AND reason_code = ?"); args.add(reasonCode); }
        appendFamilyFilter(sql, args, families);
        sql.append(" ORDER BY detected_at DESC, skip_id DESC LIMIT ? OFFSET ?");
        args.add(limit);
        args.add(offset);
        return jdbcTemplate.queryForList(sql.toString(), args.toArray());
    }

    public long countEvalSkips(String ruleCode, String reasonCode) {
        return countEvalSkips(ruleCode, reasonCode, null);
    }

    public long countEvalSkips(String ruleCode, String reasonCode, List<String> families) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM alert_eval_skip WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (ruleCode != null) { sql.append(" AND rule_code = ?"); args.add(ruleCode); }
        if (reasonCode != null) { sql.append(" AND reason_code = ?"); args.add(reasonCode); }
        appendFamilyFilter(sql, args, families);
        Long n = jdbcTemplate.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }

    private static void appendFamilyFilter(StringBuilder sql, List<Object> args, List<String> families) {
        if (families == null || families.isEmpty()) return;
        sql.append(" AND rule_code IN (SELECT rule_code FROM alert_rule WHERE family IN (");
        for (int i = 0; i < families.size(); i++) sql.append(i == 0 ? "?" : ",?");
        sql.append("))");
        args.addAll(families);
    }

    /** PHASE3-04 C4：规则目录中出现过的 family 列表（family 参数校验用）。 */
    public List<Map<String, Object>> listRuleFamilies() {
        return jdbcTemplate.queryForList(
                "SELECT DISTINCT family AS family FROM alert_rule WHERE family IS NOT NULL ORDER BY family");
    }
}
