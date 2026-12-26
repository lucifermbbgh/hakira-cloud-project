package com.hakira.ledger.quant.alert.mapper;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** PHASE3-03 B1 旧告警表只读查询（audit_finding / risk_alert；绝不写旧表）。 */
@Repository
@RequiredArgsConstructor
public class AlertLegacyMapper {

    private final JdbcTemplate jdbcTemplate;

    public List<Map<String, Object>> listAuditFindings() {
        return jdbcTemplate.queryForList(
                "SELECT finding_id AS findingId, rule_code AS ruleCode, rule_name AS ruleName, severity, "
                + "entity_type AS entityType, entity_id AS entityId, detail, status, first_seen AS firstSeen, "
                + "last_seen AS lastSeen, ack_by AS ackBy, ack_time AS ackTime, ack_note AS ackNote "
                + "FROM audit_finding ORDER BY first_seen DESC, finding_id ASC");
    }

    public List<Map<String, Object>> listRiskAlerts() {
        return jdbcTemplate.queryForList(
                "SELECT alert_id AS alertId, portfolio_id AS portfolioId, account_id AS accountId, code, "
                + "rule_type AS ruleType, severity, status, message, metric_value AS metricValue, "
                + "limit_value AS limitValue, trade_date AS tradeDate, created_at AS createdAt, "
                + "acked_at AS ackedAt, acked_by AS ackedBy FROM risk_alert ORDER BY created_at DESC, alert_id ASC");
    }

    /** 已接管（cutover 显式置 legacy_superseded=1 且 enabled=1）的旧规则 code。 */
    public List<Map<String, Object>> supersededRuleCodes() {
        return jdbcTemplate.queryForList(
                "SELECT DISTINCT legacy_rule_code AS legacyRuleCode FROM alert_rule "
                + "WHERE legacy_superseded = 1 AND enabled = 1 AND legacy_rule_code IS NOT NULL ORDER BY legacy_rule_code");
    }

    public long countAuditFindingsOpen(Collection<String> superseded, LocalDateTime asOf) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM audit_finding WHERE status = 'OPEN'");
        List<Object> args = new ArrayList<>();
        if (asOf != null) { sql.append(" AND first_seen <= ?"); args.add(asOf); }
        if (superseded != null && !superseded.isEmpty()) {
            sql.append(" AND rule_code NOT IN (");
            int i = 0;
            for (String s : superseded) { sql.append(i++ == 0 ? "?" : ",?"); args.add(s); }
            sql.append(")");
        }
        Long n = jdbcTemplate.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }

    public long countRiskAlertsOpen(LocalDateTime asOf) {
        String sql = "SELECT COUNT(*) FROM risk_alert WHERE status = 'OPEN'" + (asOf != null ? " AND created_at <= ?" : "");
        Long n = asOf != null ? jdbcTemplate.queryForObject(sql, Long.class, asOf)
                : jdbcTemplate.queryForObject(sql, Long.class);
        return n == null ? 0L : n;
    }

    public long countSupersededFindings(Collection<String> superseded, LocalDateTime asOf) {
        if (superseded == null || superseded.isEmpty()) return 0L;
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM audit_finding WHERE rule_code IN (");
        List<Object> args = new ArrayList<>();
        int i = 0;
        for (String s : superseded) { sql.append(i++ == 0 ? "?" : ",?"); args.add(s); }
        sql.append(")");
        if (asOf != null) { sql.append(" AND first_seen <= ?"); args.add(asOf); }
        Long n = jdbcTemplate.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }
}
