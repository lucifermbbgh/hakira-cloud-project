package com.hakira.ledger.flink.ledger;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.testsupport.RecordingJdbc;
import com.hakira.ledger.flink.testsupport.SchemaSql;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PHASE3-02 B0: stream_job_run 账本 SQL / 状态迁移单测（假 JDBC，无 Docker）。 */
class RunLedgerTest {

    private static final String RUN_ID = "SJR-20261228-0000";

    private RecordingJdbc.State db;
    private StreamRunLedger ledger;

    @BeforeEach
    void setUp() throws Exception {
        db = RecordingJdbc.install();
        ledger = newLedger(db, RUN_ID, "LIVE");
    }

    @AfterEach
    void tearDown() {
        if (db != null) db.close();
    }

    /** StreamRunLedger 构造器是 private（正常入口 newRun 需 HAKIRA_DB_URL + 真库），单测用反射注入假 JDBC URL。 */
    private static StreamRunLedger newLedger(RecordingJdbc.State db, String runId, String runMode) throws Exception {
        Constructor<StreamRunLedger> ctor = StreamRunLedger.class.getDeclaredConstructor(
                String.class, String.class, String.class, String.class, String.class);
        ctor.setAccessible(true);
        return ctor.newInstance(db.url, "tester", "secret", runId, runMode);
    }

    @Test
    void accessorsExposeConfiguredRunIdentity() {
        assertEquals(db.url, ledger.getJdbcUrl());
        assertEquals("tester", ledger.getJdbcUser());
        assertEquals("secret", ledger.getJdbcPassword());
        assertEquals(RUN_ID, ledger.getRunId());
        assertEquals("LIVE", ledger.getRunMode());
    }

    @Test
    void markRunningBindsJobIdOffsetsAndRunId() {
        ledger.markRunning("jid-1",
                "{\"trade-events\":[{\"partition\":0,\"offset\":1}]}",
                "{\"trade-events\":[{\"partition\":0,\"offset\":2}]}",
                "{\"trade-events\":[{\"partition\":0,\"offset\":0}]}");

        RecordingJdbc.Call call = db.onlyCallContaining("UPDATE stream_job_run SET status=?");
        assertEquals(List.of("RUNNING", "jid-1",
                "{\"trade-events\":[{\"partition\":0,\"offset\":1}]}",
                "{\"trade-events\":[{\"partition\":0,\"offset\":2}]}",
                "{\"trade-events\":[{\"partition\":0,\"offset\":0}]}",
                RUN_ID), call.args);
        assertTrue(call.sql.contains("flink_job_id=?"));
        assertTrue(call.sql.contains("input_from_offsets=?"));
        assertTrue(call.sql.contains("input_to_offsets=?"));
        assertTrue(call.sql.contains("committed_offsets=?"));
        assertTrue(call.sql.contains("started_at=NOW(3)"));
        assertTrue(call.sql.contains("heartbeat_at=NOW(3)"));
        assertTrue(call.sql.contains("WHERE run_id=?"));
    }

    @Test
    void addCountsIncrementsEveryCounterAndSkipsZeroDelta() {
        ledger.addCounts(1, 2, 3, 4, 5);

        RecordingJdbc.Call call = db.onlyCallContaining("input_count=input_count+?");
        assertEquals(List.of(1L, 2L, 3L, 4L, 5L, RUN_ID), call.args);
        for (String col : List.of("input_count", "output_count", "duplicate_count", "late_count", "dlq_count")) {
            assertTrue(call.sql.contains(col + "=" + col + "+?"), "missing increment for " + col);
        }
        assertTrue(call.sql.contains("heartbeat_at=NOW(3)"));

        int before = db.calls().size();
        ledger.addCounts(0, 0, 0, 0, 0);
        assertEquals(before, db.calls().size(), "全 0 增量不应触发 UPDATE");
    }

    @Test
    void heartbeatOnlyUpdatesRunningRows() {
        ledger.heartbeat();

        RecordingJdbc.Call call = db.onlyCallContaining("UPDATE stream_job_run SET heartbeat_at=NOW(3)");
        assertEquals(Arrays.asList(RUN_ID, "RUNNING"), call.args);
        assertTrue(call.sql.contains("AND status=?"));
    }

    @Test
    void updateWatermarkFormatsEpochMillisInShanghai() {
        long epochMs = LocalDateTime.of(2026, 12, 28, 18, 0, 0, 123_000_000)
                .atZone(FlinkTime.SHANGHAI).toInstant().toEpochMilli();

        ledger.updateWatermark(epochMs);

        RecordingJdbc.Call call = db.onlyCallContaining("SET watermark_at=?");
        assertEquals(Arrays.asList("2026-12-28 18:00:00.123", RUN_ID), call.args);
    }

    @Test
    void checkpointWritesWatermarkOnlyWhenProvided() {
        ledger.checkpoint(7, null);
        RecordingJdbc.Call first = db.onlyCallContaining("SET checkpoint_no=?");
        assertEquals(Arrays.asList(7L, RUN_ID), first.args);
        assertTrue(first.sql.contains("checkpoint_at=NOW(3)"));
        assertTrue(first.sql.contains("heartbeat_at=NOW(3)"));
        assertFalse(first.sql.contains("watermark_at=?"));

        long epochMs = LocalDateTime.of(2026, 12, 28, 18, 0, 0, 123_000_000)
                .atZone(FlinkTime.SHANGHAI).toInstant().toEpochMilli();
        ledger.checkpoint(8, epochMs);

        List<RecordingJdbc.Call> calls = db.callsContaining("SET checkpoint_no=?");
        assertEquals(2, calls.size());
        RecordingJdbc.Call second = calls.get(1);
        assertEquals(Arrays.asList(8L, "2026-12-28 18:00:00.123", RUN_ID), second.args);
        assertTrue(second.sql.contains("watermark_at=?"));
    }

    @Test
    void finishSuccessWritesTerminalStateAndGuardsAgainstOverwrite() {
        ledger.finishSuccess();

        RecordingJdbc.Call call = db.onlyCallContaining("SET status=?, finished_at=NOW(3)");
        assertEquals(Arrays.asList("SUCCESS", null, null, RUN_ID, "PENDING", "RUNNING"), call.args);
        assertTrue(call.sql.contains("finished_at=NOW(3)"));
        assertTrue(call.sql.contains("WHERE run_id=? AND status IN (?, ?)"),
                "终态只允许从 PENDING/RUNNING 写入，已终态行不动");
    }

    @Test
    void finishFailedAndCancelledUseDistinctCodes() {
        ledger.finishFailed("FLINK_JOB_FAILED", "boom");
        ledger.finishCancelled("cancelled by user");

        List<RecordingJdbc.Call> calls = db.callsContaining("SET status=?, finished_at=NOW(3)");
        assertEquals(2, calls.size());
        assertEquals(Arrays.asList("FAILED", "FLINK_JOB_FAILED", "boom", RUN_ID, "PENDING", "RUNNING"), calls.get(0).args);
        assertEquals(Arrays.asList("CANCELLED", "JOB_CANCELLED", "cancelled by user", RUN_ID, "PENDING", "RUNNING"), calls.get(1).args);
    }

    @Test
    void finishTruncatesLongErrorMessagesAndAllowsNull() {
        ledger.finish("FAILED", "E", "x".repeat(1500));
        RecordingJdbc.Call truncated = db.callsContaining("SET status=?, finished_at=NOW(3)").get(0);
        assertEquals(1000, ((String) truncated.args.get(2)).length());
        assertEquals("FAILED", truncated.args.get(0));

        ledger.finish("SUCCESS", null, null);
        RecordingJdbc.Call nullable = db.callsContaining("SET status=?, finished_at=NOW(3)").get(1);
        assertNull(nullable.args.get(1));
        assertNull(nullable.args.get(2));
    }

    @Test
    void duplicateKeyDetectionRecognisesMysql1062AndSqlStateClass23() {
        assertTrue(StreamRunLedger.isDuplicateKey(new SQLException("dup", "23000", 1062)));
        assertTrue(StreamRunLedger.isDuplicateKey(new SQLException("dup", "23001", 0)));
        assertTrue(StreamRunLedger.isDuplicateKey(new SQLException("dup", null, 1062)));
        assertFalse(StreamRunLedger.isDuplicateKey(new SQLException("other", "42S02", 1146)));
        assertFalse(StreamRunLedger.isDuplicateKey(null));
    }

    @Test
    void sqlFailuresAreWrappedAsIllegalStateException() {
        db.respond(call -> { throw new SQLException("connection gone", "08001", 0); });

        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> ledger.heartbeat());

        assertTrue(ex.getMessage().contains("stream_job_run ledger update failed"));
        assertInstanceOf(SQLException.class, ex.getCause());
    }

    @Test
    void schemaEnforcesLogicalRunKeyAttemptUniqueness() {
        String sql = SchemaSql.streamPlatform();
        assertTrue(sql.contains("UNIQUE KEY uk_stream_run_attempt (logical_run_key, attempt)"),
                "stream_job_run 必须由 (logical_run_key, attempt) 唯一键保证 attempt 不重复");
        assertTrue(sql.contains("PRIMARY KEY (run_id)"));
    }
}
