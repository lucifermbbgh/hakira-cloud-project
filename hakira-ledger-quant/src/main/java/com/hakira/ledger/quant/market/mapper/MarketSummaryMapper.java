package com.hakira.ledger.quant.market.mapper;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** PHASE3-04 B2 摘要读：交易日历 / 来源健康 / MARKET_QUOTE 告警汇总。 */
@Repository
@RequiredArgsConstructor
public class MarketSummaryMapper {
    private final JdbcTemplate jdbcTemplate;

    public LocalDate selectCalendarMaxDate() {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList("SELECT MAX(trade_date) AS maxDate FROM market_calendar");
        if (rows.isEmpty() || rows.get(0).get("maxDate") == null) return null;
        Object v = rows.get(0).get("maxDate");
        if (v instanceof LocalDate d) return d;
        if (v instanceof java.sql.Date d) return d.toLocalDate();
        try { return LocalDate.parse(String.valueOf(v).substring(0, 10)); } catch (Exception e) { return null; }
    }

    public Integer selectCalendarIsOpen(LocalDate tradeDate) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT is_open AS isOpen FROM market_calendar WHERE trade_date = ?", tradeDate);
        if (rows.isEmpty()) return null;
        Object v = rows.get(0).get("isOpen");
        return v instanceof Number n ? n.intValue() : null;
    }

    public List<Map<String, Object>> listSourceStates() {
        return jdbcTemplate.queryForList(
                "SELECT source_key AS sourceKey, scope_key AS scopeKey, last_attempt_at AS lastAttemptAt, "
                + "last_success_at AS lastSuccessAt, consecutive_failures AS consecutiveFailures, degraded, "
                + "degraded_since AS degradedSince, last_error_code AS lastErrorCode, last_error_msg AS lastErrorMsg, "
                + "last_ok_meta_json AS lastOkMetaJson, cursor_json AS cursorJson, updated_at AS updatedAt "
                + "FROM market_data_source_state WHERE scope_key = 'WATCH'");
    }

    public List<Map<String, Object>> listMarketFamilyAlerts() {
        return jdbcTemplate.queryForList(
                "SELECT a.status AS status, a.severity AS severity, a.due_at AS dueAt FROM realtime_alert a "
                + "JOIN alert_rule r ON r.rule_code = a.rule_code AND r.rule_version = a.rule_version "
                + "WHERE r.family = 'MARKET_QUOTE' AND a.has_live_occurrence = 1");
    }
}
