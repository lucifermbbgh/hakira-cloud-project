package com.hakira.ledger.quant.b3.mapper;

import com.hakira.ledger.quant.SurefireWarmupBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class B3DailyQueryMapperSqlTest extends SurefireWarmupBase {
    private FakeJdbcTemplate jdbc;
    private B3DailyQueryMapper mapper;

    @BeforeEach
    void setUp() { jdbc = new FakeJdbcTemplate(); mapper = new B3DailyQueryMapper(jdbc); }

    private static String norm(String s) { return s.replaceAll("\\s+", " ").trim(); }

    @Test
    void latestRunsAndAttemptQueriesAreParameterized() {
        mapper.latestRuns("2026-12-25");
        String sql = norm(jdbc.sql);
        assertTrue(sql.contains("WHERE r.pipeline_definition_id=? AND r.trade_date=?"));
        assertTrue(sql.contains("LEFT JOIN quant_pipeline_run_attempt a ON a.attempt_id=r.current_attempt_id"));
        assertArrayEquals(new Object[]{"P3_B3_DAILY_LITE", "2026-12-25"}, jdbc.args);
        mapper.latestAttempt("2026-12-25", "AUDIT_FULL");
        assertTrue(norm(jdbc.sql).contains("ORDER BY a.attempt DESC LIMIT 1"));
        assertArrayEquals(new Object[]{"P3_B3_DAILY_LITE", "2026-12-25", "AUDIT_FULL"}, jdbc.args);
    }

    @Test
    void findingsFiltersAndPagingBindAllArguments() {
        mapper.findings("A1", "BIG_AMOUNT", "RECONCILE_ONLY", 20, 5);
        String sql = norm(jdbc.sql);
        assertTrue(sql.contains("rule_code=?") && sql.contains("delivery_class=?"));
        assertTrue(sql.contains("ORDER BY rule_code ASC, subject_type ASC, subject_id ASC, finding_id ASC LIMIT ? OFFSET ?"));
        assertArrayEquals(new Object[]{"A1", "BIG_AMOUNT", "RECONCILE_ONLY", 20, 5}, jdbc.args);
        jdbc.countResult = 3L;
        assertEquals(3L, mapper.countFindings("A1", null, null));
        assertTrue(norm(jdbc.sql).contains("SELECT COUNT(*) FROM daily_audit_finding WHERE attempt_id=?"));
    }

    @Test
    void snapshotItemsCastDecimalsAndExposeQuoteMissing() {
        mapper.snapshotItems("SNP-1", 100, 0);
        String sql = norm(jdbc.sql);
        assertTrue(sql.contains("CAST(q.price AS CHAR) AS price") && sql.contains("quote_missing"));
        assertTrue(sql.contains("LEFT JOIN market_quote_snapshot q ON q.event_id=i.event_id"));
        assertTrue(sql.endsWith("ORDER BY i.code ASC LIMIT ? OFFSET ?"));
        assertArrayEquals(new Object[]{"SNP-1", 100, 0}, jdbc.args);
    }

    @Test
    void reconcileDiffsFilterExplainedAndCount() {
        mapper.reconcileDiffs("R1", "BIG_AMOUNT", Boolean.FALSE, 20, 0);
        String sql = norm(jdbc.sql);
        assertTrue(sql.contains("rule_code=?") && sql.contains("explained=?"));
        assertArrayEquals(new Object[]{"R1", "BIG_AMOUNT", 0, 20, 0}, jdbc.args);
        jdbc.countResult = 4L;
        assertEquals(4L, mapper.countReconcileDiffs("R1", "BIG_AMOUNT", Boolean.TRUE));
        assertArrayEquals(new Object[]{"R1", "BIG_AMOUNT", 1}, jdbc.args);
    }

    private static final class FakeJdbcTemplate extends JdbcTemplate {
        String sql; Object[] args; List<Map<String, Object>> listResult = new ArrayList<>(); Long countResult = 0L;
        @Override public List<Map<String, Object>> queryForList(String sql, Object... args) {
            this.sql = sql; this.args = args; return listResult;
        }
        @Override public <T> T queryForObject(String sql, Class<T> requiredType, Object... args) {
            this.sql = sql; this.args = args; return requiredType.cast(countResult);
        }
    }
}
