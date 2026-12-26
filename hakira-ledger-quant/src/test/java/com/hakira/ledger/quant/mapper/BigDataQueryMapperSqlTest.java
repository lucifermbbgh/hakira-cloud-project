package com.hakira.ledger.quant.mapper;

import com.hakira.ledger.quant.SurefireWarmupBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PHASE3-02 B0: BigDataQueryMapper SQL 静态语义（stale 120s 判定 / 过滤绑定 / 参数化）。 */
class BigDataQueryMapperSqlTest extends SurefireWarmupBase {

    private FakeJdbcTemplate jdbc;
    private BigDataQueryMapper mapper;

    @BeforeEach
    void setUp() {
        jdbc = new FakeJdbcTemplate();
        mapper = new BigDataQueryMapper(jdbc);
    }

    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    private static String normalize(String sql) {
        return sql.replaceAll("\\s+", " ").trim();
    }

    /** 只记录 SQL / 参数并返回预置结果的 JdbcTemplate（不连数据库）。 */
    private static final class FakeJdbcTemplate extends JdbcTemplate {
        String sql;
        Object[] args;
        List<Map<String, Object>> listResult = new ArrayList<>();
        Long countResult = 0L;

        @Override
        public List<Map<String, Object>> queryForList(String sql) {
            return queryForList(sql, new Object[0]);
        }

        @Override
        public List<Map<String, Object>> queryForList(String sql, Object... args) {
            this.sql = sql;
            this.args = args;
            return listResult;
        }

        @Override
        public <T> T queryForObject(String sql, Class<T> requiredType, Object... args) {
            this.sql = sql;
            this.args = args;
            return requiredType.cast(countResult);
        }
    }

    @Test
    void staleExpressionRequiresRunningAndHeartbeatOlderThan120Seconds() {
        mapper.streamRuns(null, null, 20);

        String sql = normalize(jdbc.sql);
        assertTrue(sql.contains("CASE WHEN status = 'RUNNING' AND heartbeat_at < DATE_SUB(NOW(3), INTERVAL 120 SECOND) THEN 1 ELSE 0 END AS is_stale"), sql);
        assertTrue(sql.contains("FROM stream_job_run r"), sql);
        assertTrue(sql.endsWith("LIMIT ?"), sql);
        assertArrayEquals(new Object[]{20}, jdbc.args);
    }

    @Test
    void streamJobsPicksLatestAttemptPerJobCodeWithStaleColumn() {
        mapper.streamJobs();

        String sql = normalize(jdbc.sql);
        assertTrue(sql.contains("ROW_NUMBER() OVER (PARTITION BY job_code ORDER BY COALESCE(started_at, created_at) DESC, attempt DESC) AS rn"), sql);
        assertTrue(sql.contains("AS is_stale"), sql);
        assertTrue(sql.contains("WHERE rn = 1"), sql);
        assertTrue(sql.contains("ORDER BY job_code"), sql);
        assertArrayEquals(new Object[0], jdbc.args);
    }

    @Test
    void streamRunDetailSelectsByRunIdWithStaleColumn() {
        jdbc.listResult = List.of(row("run_id", "SJR-1"));

        Map<String, Object> found = mapper.streamRun("SJR' OR '1'='1");

        assertNotNull(found);
        String sql = normalize(jdbc.sql);
        assertTrue(sql.contains("FROM stream_job_run r WHERE r.run_id = ?"), sql);
        assertTrue(sql.contains("AS is_stale"), sql);
        assertArrayEquals(new Object[]{"SJR' OR '1'='1"}, jdbc.args);
        assertFalse(jdbc.sql.contains("'1'='1"), "runId 必须参数化绑定，不能拼接进 SQL");

        jdbc.listResult = new ArrayList<>();
        assertNull(mapper.streamRun("missing"));
    }

    @Test
    void streamRunsNormalizesFiltersAndBindsArguments() {
        mapper.streamRuns(" STREAM_INGEST_NORMALIZE ", " running ", 100);

        String sql = normalize(jdbc.sql);
        assertTrue(sql.contains("AND r.job_code = ?"), sql);
        assertTrue(sql.contains("AND r.status = ?"), sql);
        assertTrue(sql.contains("ORDER BY COALESCE(r.started_at, r.created_at) DESC, r.attempt DESC LIMIT ?"), sql);
        assertArrayEquals(new Object[]{"STREAM_INGEST_NORMALIZE", "RUNNING", 100}, jdbc.args);

        mapper.streamRuns(null, "   ", 20);
        String bare = normalize(jdbc.sql);
        assertFalse(bare.contains("job_code = ?"), bare);
        assertFalse(bare.contains("status = ?"), bare);
        assertArrayEquals(new Object[]{20}, jdbc.args);
    }

    @Test
    void countStreamRunsUsesSameFiltersWithoutLimit() {
        jdbc.countResult = 3L;
        assertEquals(3L, mapper.countStreamRuns("JOB", "failed"));

        String sql = normalize(jdbc.sql);
        assertTrue(sql.startsWith("SELECT COUNT(*) FROM stream_job_run WHERE 1=1"), sql);
        assertTrue(sql.contains("AND job_code = ?"), sql);
        assertTrue(sql.contains("AND status = ?"), sql);
        assertFalse(sql.contains("LIMIT"), sql);
        assertArrayEquals(new Object[]{"JOB", "FAILED"}, jdbc.args);

        jdbc.countResult = 0L;
        assertEquals(0L, mapper.countStreamRuns(null, null));
        assertArrayEquals(new Object[0], jdbc.args);
    }

    @Test
    void dlqFilterTreatsAllAsNoStatusFilter() {
        mapper.dlq("OPEN", 20);
        assertTrue(normalize(jdbc.sql).contains("AND status = ?"), normalize(jdbc.sql));
        assertArrayEquals(new Object[]{"OPEN", 20}, jdbc.args);

        mapper.dlq("ALL", 5);
        assertFalse(normalize(jdbc.sql).contains("AND status = ?"), normalize(jdbc.sql));
        assertArrayEquals(new Object[]{5}, jdbc.args);

        mapper.dlq(null, 5);
        assertArrayEquals(new Object[]{5}, jdbc.args);

        jdbc.countResult = 2L;
        assertEquals(2L, mapper.countDlq(" resolved "));
        assertTrue(normalize(jdbc.sql).startsWith("SELECT COUNT(*) FROM stream_dlq_event WHERE 1=1"), normalize(jdbc.sql));
        assertArrayEquals(new Object[]{"RESOLVED"}, jdbc.args);
    }

    @Test
    void datasetFiltersAreBoundAndOrdered() {
        mapper.snapshots("STREAM_EVENT_DAILY", "2026-12-28", 5);
        String sql = normalize(jdbc.sql);
        assertTrue(sql.contains("FROM data_snapshot WHERE 1=1"), sql);
        assertTrue(sql.contains("AND snapshot_type = ?"), sql);
        assertTrue(sql.contains("AND target_date = ?"), sql);
        assertTrue(sql.contains("ORDER BY target_date DESC, as_of DESC LIMIT ?"), sql);
        assertArrayEquals(new Object[]{"STREAM_EVENT_DAILY", "2026-12-28", 5}, jdbc.args);

        mapper.quality("STREAM_EVENT_DAILY", "2026-12-28", 10);
        assertTrue(normalize(jdbc.sql).contains("FROM data_quality_result WHERE 1=1"), normalize(jdbc.sql));
        assertArrayEquals(new Object[]{"STREAM_EVENT_DAILY", "2026-12-28", 10}, jdbc.args);

        mapper.pipelineRuns("P3_B0_DAILY_CLOSE", "2026-12-28", 7);
        sql = normalize(jdbc.sql);
        assertTrue(sql.contains("FROM quant_pipeline_run WHERE 1=1"), sql);
        assertTrue(sql.contains("AND pipeline_definition_id = ?"), sql);
        assertTrue(sql.contains("AND trade_date = ?"), sql);
        assertTrue(sql.contains("ORDER BY trade_date DESC, updated_at DESC LIMIT ?"), sql);
        assertArrayEquals(new Object[]{"P3_B0_DAILY_CLOSE", "2026-12-28", 7}, jdbc.args);
    }

    @Test
    void pipelineAttemptsAndLineageUseParameterizedOrderedQueries() {
        mapper.pipelineAttempts("QPR-1");
        String attempts = normalize(jdbc.sql);
        assertTrue(attempts.contains("FROM quant_pipeline_run_attempt WHERE run_id = ? ORDER BY attempt ASC"), attempts);
        assertArrayEquals(new Object[]{"QPR-1"}, jdbc.args);

        mapper.lineage("SNAPSHOT", "SNP-1");
        String lineage = normalize(jdbc.sql);
        assertTrue(lineage.contains("FROM data_lineage WHERE target_type = ? AND target_id = ? ORDER BY lineage_id ASC"), lineage);
        assertArrayEquals(new Object[]{"SNAPSHOT", "SNP-1"}, jdbc.args);
    }
}
