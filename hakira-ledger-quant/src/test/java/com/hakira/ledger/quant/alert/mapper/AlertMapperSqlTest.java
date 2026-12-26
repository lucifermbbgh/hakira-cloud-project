package com.hakira.ledger.quant.alert.mapper;

import com.hakira.ledger.quant.SurefireWarmupBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PHASE3-03 B1 关键 SQL 断言（as-of 用 visible_at/seq、旧表只读计数、ON DUPLICATE 幂等、参数化）。 */
class AlertMapperSqlTest extends SurefireWarmupBase {

    private FakeJdbcTemplate jdbc;
    private AlertMapper mapper;
    private AlertLegacyMapper legacyMapper;
    private AlertEvidenceMapper evidenceMapper;
    private AlertDispositionMapper dispositionMapper;

    @BeforeEach
    void setUp() {
        jdbc = new FakeJdbcTemplate();
        mapper = new AlertMapper(jdbc);
        legacyMapper = new AlertLegacyMapper(jdbc);
        evidenceMapper = new AlertEvidenceMapper(jdbc);
        dispositionMapper = new AlertDispositionMapper(jdbc);
    }

    private static String norm(String sql) { return sql.replaceAll("\\s+", " ").trim(); }

    @Test
    void selectAlertForUpdateAndRealtimeListUseParameterizedFilters() {
        jdbc.listResult = List.of();
        mapper.selectAlertForUpdate("ALT-1");
        assertTrue(norm(jdbc.sql).endsWith("FOR UPDATE"));
        assertArrayEquals(new Object[]{"ALT-1"}, jdbc.args);

        LocalDateTime from = LocalDateTime.of(2026, 12, 26, 0, 0);
        LocalDateTime to = LocalDateTime.of(2026, 12, 27, 0, 0);
        mapper.listRealtimeAlerts("STREAM-001", "SIM-001", "600000", List.of("HIGH", "CRITICAL"), from, to,
                "LIVE", to);
        String sql = norm(jdbc.sql);
        assertTrue(sql.contains("AND a.rule_code = ?"));
        assertTrue(sql.contains("AND a.account_id = ?"));
        assertTrue(sql.contains("AND a.code = ?"));
        assertTrue(sql.contains("AND a.severity IN (?,?)"));
        assertTrue(sql.contains("AND a.first_seen_at >= ?"));
        assertTrue(sql.contains("AND a.first_seen_at < ?"));
        assertTrue(sql.contains("AND a.origin = ?"));
        assertTrue(sql.contains("AND a.created_at <= ?"));
        assertArrayEquals(new Object[]{"STREAM-001", "SIM-001", "600000", "HIGH", "CRITICAL", from, to, "LIVE", to},
                jdbc.args);
    }

    @Test
    void asOfUsesVisibleAtAndLatestSeqSnapshotNeverDetectedAt() {
        LocalDateTime asOf = LocalDateTime.of(2026, 12, 26, 12, 0);
        mapper.listOccurrences("ALT-1", 20, asOf);
        String sql = norm(jdbc.sql);
        assertTrue(sql.contains("AND visible_at <= ?"), sql);
        assertFalse(sql.contains("detected_at <="), sql);
        assertArrayEquals(new Object[]{"ALT-1", asOf, 20}, jdbc.args);

        mapper.listOccurrences("ALT-1", 20, null);
        assertFalse(norm(jdbc.sql).contains("visible_at <="), jdbc.sql);
        assertArrayEquals(new Object[]{"ALT-1", 20}, jdbc.args);

        mapper.latestStatesAsOf(asOf);
        sql = norm(jdbc.sql);
        assertTrue(sql.contains("ROW_NUMBER() OVER (PARTITION BY alert_id ORDER BY seq DESC)"), sql);
        assertTrue(sql.contains("FROM alert_disposition WHERE created_at <= ?"), sql);
        assertFalse(sql.contains("detected_at"), sql);

        mapper.liveAlertIdsAsOf(asOf);
        assertTrue(norm(jdbc.sql).contains("is_replay = 0 AND visible_at <= ?"), jdbc.sql);

        mapper.occurrenceAgg("ALT-1", asOf);
        assertTrue(norm(jdbc.sql).contains("MAX(occurred_at) AS lastEventAt"), jdbc.sql);

        mapper.occurrenceAggAsOf(asOf);
        sql = norm(jdbc.sql);
        assertTrue(sql.contains("WHERE visible_at <= ? GROUP BY alert_id"), sql);
        assertTrue(sql.contains("MAX(occurred_at) AS lastEventAt"), sql);

        mapper.latestOccurrencesAsOf(asOf);
        sql = norm(jdbc.sql);
        assertTrue(sql.contains("ROW_NUMBER() OVER (PARTITION BY alert_id ORDER BY visible_at DESC, occurrence_id DESC)"), sql);
        assertTrue(sql.contains("FROM alert_occurrence WHERE visible_at <= ?"), sql);
        assertFalse(sql.contains("detected_at"), sql);

        mapper.listDispositions("ALT-1", asOf);
        assertTrue(norm(jdbc.sql).contains("AND created_at <= ?"), jdbc.sql);

        mapper.listSuppressions("ALT-1", asOf);
        assertTrue(norm(jdbc.sql).contains("AND created_at <= ?"), jdbc.sql);
    }

    @Test
    void legacyCountsExcludeSupersededAndFilterByAsOf() {
        LocalDateTime asOf = LocalDateTime.of(2026, 12, 26, 12, 0);
        jdbc.objectResult = 3L;
        long n = legacyMapper.countAuditFindingsOpen(List.of("STREAM-001", "BIG_AMOUNT"), asOf);
        assertEquals(3L, n);
        String sql = norm(jdbc.sql);
        assertTrue(sql.contains("status = 'OPEN'"));
        assertTrue(sql.contains("AND first_seen <= ?"));
        assertTrue(sql.contains("AND rule_code NOT IN (?,?)"));
        assertArrayEquals(new Object[]{asOf, "STREAM-001", "BIG_AMOUNT"}, jdbc.args);

        legacyMapper.countRiskAlertsOpen(asOf);
        assertTrue(norm(jdbc.sql).contains("FROM risk_alert WHERE status = 'OPEN' AND created_at <= ?"));

        legacyMapper.countSupersededFindings(List.of("STREAM-001"), asOf);
        sql = norm(jdbc.sql);
        assertTrue(sql.contains("WHERE rule_code IN (?)"));
        assertTrue(sql.contains("AND first_seen <= ?"));
        assertArrayEquals(new Object[]{"STREAM-001", asOf}, jdbc.args);
    }

    @Test
    void sourceEventQuerySelectsPublishedAndReceivedFourTuple() {
        evidenceMapper.selectSourceEvents(List.of("E1", "E2"));
        String sql = norm(jdbc.sql);
        assertTrue(sql.contains("occurred_at AS occurredAt"));
        assertTrue(sql.contains("published_at AS publishedAt"));
        assertTrue(sql.contains("received_at AS receivedAt"));
        assertTrue(sql.contains("visible_at AS visibleAt"));
        assertTrue(sql.contains("WHERE event_id IN (?,?)"));
        assertArrayEquals(new Object[]{"E1", "E2"}, jdbc.args);

        evidenceMapper.selectVoucherLines("E-1", java.time.LocalDate.of(2026, 12, 26));
        assertTrue(norm(jdbc.sql).contains("WHERE entry_id = ? AND entry_date = ? ORDER BY line_no ASC"));
    }

    @Test
    void dispositionWritesAreParameterizedAndOnlyUseNoOpDuplicateKey() {
        dispositionMapper.insertOutbox("AEV-1", "ALT-1", "ALERT.CLOSED", "dk", "{}");
        String sql = norm(jdbc.sql);
        assertTrue(sql.contains("INSERT INTO alert_event_outbox"));
        assertTrue(sql.contains("ON DUPLICATE KEY UPDATE event_id=event_id"));
        assertFalse(sql.toUpperCase().contains("INSERT IGNORE"));
        assertArrayEquals(new Object[]{"AEV-1", "ALT-1", "ALERT.CLOSED", "dk", "{}"}, jdbc.args);

        dispositionMapper.insertAuditLog("ALERT_ACKNOWLEDGE", "alice", "REALTIME_ALERT", "ALT-1", "detail");
        assertTrue(norm(jdbc.sql).contains("INSERT INTO audit_log(operation, operator, entity_type, entity_id, detail)"));

        Map<String, Object> alert = new LinkedHashMap<>();
        alert.put("alertId", "ALT-1");
        alert.put("status", "ACKNOWLEDGED");
        alert.put("dueAt", LocalDateTime.now());
        dispositionMapper.updateAlertState(alert);
        sql = norm(jdbc.sql);
        assertTrue(sql.startsWith("UPDATE realtime_alert SET status=?, owner=?, due_at=?"));
        assertTrue(sql.contains("lock_version=lock_version+1"));
        assertTrue(sql.contains("WHERE alert_id=?"));
        assertEquals(24, jdbc.args.length);
        assertEquals("ALT-1", jdbc.args[23]);
        assertEquals("ACKNOWLEDGED", jdbc.args[0]);

        dispositionMapper.selectByRequestId("ALT-1", "req-1");
        assertTrue(norm(jdbc.sql).contains("WHERE alert_id = ? AND request_id = ?"));
        assertArrayEquals(new Object[]{"ALT-1", "req-1"}, jdbc.args);
    }

    @Test
    void maxActiveSuppressedUntilUsesUnrevokedFutureWindow() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 26, 12, 0);
        Timestamp ts = Timestamp.valueOf(LocalDateTime.of(2026, 12, 26, 23, 0));
        jdbc.objectResult = ts;
        LocalDateTime v = dispositionMapper.selectMaxActiveSuppressedUntil("dk", now);
        assertEquals(LocalDateTime.of(2026, 12, 26, 23, 0), v);
        String sql = norm(jdbc.sql);
        assertTrue(sql.contains("revoked_at IS NULL AND suppressed_until > ?"), sql);
        assertArrayEquals(new Object[]{"dk", now}, jdbc.args);
    }

    @Test
    void evalSkipsOrderAndPageWithBoundArgs() {
        jdbc.listResult = new ArrayList<>();
        mapper.listEvalSkips("MULTI_REVERSAL_5M", "LATE_AFTER_WINDOW_CLOSED", 20, 40);
        String sql = norm(jdbc.sql);
        assertTrue(sql.contains("ORDER BY detected_at DESC, skip_id DESC LIMIT ? OFFSET ?"), sql);
        assertArrayEquals(new Object[]{"MULTI_REVERSAL_5M", "LATE_AFTER_WINDOW_CLOSED", 20, 40}, jdbc.args);
        jdbc.objectResult = 5L;
        assertEquals(5L, mapper.countEvalSkips("MULTI_REVERSAL_5M", "LATE_AFTER_WINDOW_CLOSED"));
        assertTrue(norm(jdbc.sql).contains("AND rule_code = ? AND reason_code = ?"));
    }

    @Test
    void occurrenceQueriesExposePublishedReceivedOccurredVisibleColumns() {
        mapper.listOccurrences("ALT-1", 20, null);
        String sql = norm(jdbc.sql);
        assertTrue(sql.contains("occurred_at AS occurredAt"));
        assertTrue(sql.contains("published_at AS publishedAt"));
        assertTrue(sql.contains("received_at AS receivedAt"));
        assertTrue(sql.contains("visible_at AS visibleAt"));
        assertTrue(sql.contains("observed_json AS observedJson"));
        assertTrue(sql.contains("ORDER BY visible_at DESC, occurrence_id DESC LIMIT ?"));
    }

    @Test
    void familyFilterUsesAlertRuleSubqueryAndBoundFamilyArgs() {
        jdbc.listResult = new ArrayList<>();
        mapper.listRuleFamilies();
        assertTrue(norm(jdbc.sql).contains("SELECT DISTINCT family AS family FROM alert_rule WHERE family IS NOT NULL"), jdbc.sql);

        mapper.listEvalSkips("RULE", "REASON", List.of("MARKET_QUOTE"), 10, 20);
        String sql = norm(jdbc.sql);
        assertTrue(sql.contains("AND rule_code IN (SELECT rule_code FROM alert_rule WHERE family IN (?))"), sql);
        assertArrayEquals(new Object[]{"RULE", "REASON", "MARKET_QUOTE", 10, 20}, jdbc.args);

        jdbc.objectResult = 4L;
        assertEquals(4L, mapper.countEvalSkips("RULE", "REASON", List.of("MARKET_QUOTE")));
        assertTrue(norm(jdbc.sql).contains("family IN (?)"));
        assertArrayEquals(new Object[]{"RULE", "REASON", "MARKET_QUOTE"}, jdbc.args);

        mapper.countEvalSkips(null, null);
        assertFalse(norm(jdbc.sql).contains("alert_rule"), "无 family 时 SQL 不 join alert_rule");
    }

    /** 仅记录 SQL/参数并返回预置结果的 JdbcTemplate（不连数据库）。 */
    private static final class FakeJdbcTemplate extends JdbcTemplate {
        String sql;
        Object[] args = new Object[0];
        List<Map<String, Object>> listResult = new ArrayList<>();
        Object objectResult = 0L;

        @Override public List<Map<String, Object>> queryForList(String sql) {
            this.sql = sql; this.args = new Object[0]; return listResult;
        }
        @Override public List<Map<String, Object>> queryForList(String sql, Object... args) {
            this.sql = sql; this.args = args; return listResult;
        }
        @Override public <T> T queryForObject(String sql, Class<T> requiredType) {
            this.sql = sql; this.args = new Object[0]; return requiredType.cast(objectResult);
        }
        @Override public <T> T queryForObject(String sql, Class<T> requiredType, Object... args) {
            this.sql = sql; this.args = args; return requiredType.cast(objectResult);
        }
        @Override public int update(String sql, Object... args) {
            this.sql = sql; this.args = args; return 1;
        }
    }
}
