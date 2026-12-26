package com.hakira.ledger.flink.risk.ledger;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.testsupport.RecordingJdbc;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PHASE3-03 B1: STREAM_RISK_REVIEW 运行账本 SQL / 终态映射 / attempt 递增 / JSON 指标自增。 */
class RiskRunLedgerTest {
    private static final String RUN_ID = "SJR-20261226-120000-TEST";
    private RecordingJdbc.State db;
    private RiskRunLedger ledger;

    @BeforeEach
    void setUp() throws Exception {
        db = RecordingJdbc.install();
        ledger = RiskTestSupport.ledger(db, RUN_ID, "LIVE");
    }

    @AfterEach
    void tearDown() { if (db != null) db.close(); }

    @Test
    void jobCodeIsStreamRiskReviewAndAccessorsExposeRunIdentity() {
        assertEquals("STREAM_RISK_REVIEW", RiskRunLedger.JOB_CODE);
        assertEquals(db.url, ledger.getJdbcUrl());
        assertEquals("tester", ledger.getJdbcUser());
        assertEquals("secret", ledger.getJdbcPassword());
        assertEquals(RUN_ID, ledger.getRunId());
        assertEquals("LIVE", ledger.getRunMode());
    }

    @Test
    void markRunningBindsJobIdOffsetsAndAdvancesStatus() {
        ledger.markRunning("jid-b1", "{\"trade-events\":[{\"partition\":0,\"offset\":10}]}",
                "{\"trade-events\":[{\"partition\":0,\"offset\":20}]}",
                "{\"trade-events\":[{\"partition\":0,\"offset\":8}]}");
        RecordingJdbc.Call call = db.onlyCallContaining("UPDATE stream_job_run SET status=?");
        assertEquals(List.of("RUNNING", "jid-b1", "{\"trade-events\":[{\"partition\":0,\"offset\":10}]}",
                "{\"trade-events\":[{\"partition\":0,\"offset\":20}]}",
                "{\"trade-events\":[{\"partition\":0,\"offset\":8}]}", RUN_ID), call.args);
        assertTrue(call.sql.contains("flink_job_id=?"));
        assertTrue(call.sql.contains("input_from_offsets=?"));
        assertTrue(call.sql.contains("input_to_offsets=?"));
        assertTrue(call.sql.contains("committed_offsets=?"));
    }

    @Test
    void addCountsIncrementsEveryCounterAndSkipsZeroDelta() {
        ledger.addCounts(1, 2, 3, 4, 5);
        RecordingJdbc.Call call = db.onlyCallContaining("input_count=input_count+?");
        assertEquals(List.of(1L, 2L, 3L, 4L, 5L, RUN_ID), call.args);
        int before = db.calls().size();
        ledger.addCounts(0, 0, 0, 0, 0);
        assertEquals(before, db.calls().size());
    }

    @Test
    void heartbeatWatermarkAndCheckpointQueries() {
        ledger.heartbeat();
        assertEquals(Arrays.asList(RUN_ID, "RUNNING"), db.onlyCallContaining("SET heartbeat_at=NOW(3) WHERE run_id=? AND status=?").args);

        long epochMs = LocalDateTime.of(2026, 12, 28, 18, 0, 0, 123_000_000)
                .atZone(FlinkTime.SHANGHAI).toInstant().toEpochMilli();
        ledger.updateWatermark(epochMs);
        assertEquals(Arrays.asList("2026-12-28 18:00:00.123", RUN_ID), db.onlyCallContaining("SET watermark_at=?").args);

        ledger.checkpoint(7, null);
        RecordingJdbc.Call first = db.onlyCallContaining("SET checkpoint_no=?");
        assertEquals(Arrays.asList(7L, RUN_ID), first.args);
        assertTrue(first.sql.contains("checkpoint_at=NOW(3)"));
        assertFalse(first.sql.contains("watermark_at=?"));

        ledger.checkpoint(8, epochMs);
        List<RecordingJdbc.Call> calls = db.callsContaining("SET checkpoint_no=?");
        assertEquals(2, calls.size());
        assertEquals(Arrays.asList(8L, "2026-12-28 18:00:00.123", RUN_ID), calls.get(1).args);
    }

    @Test
    void finishStatesOnlyFromPendingOrRunningAndTruncateError() {
        ledger.finishSuccess();
        RecordingJdbc.Call call = db.onlyCallContaining("SET status=?, finished_at=NOW(3)");
        assertEquals(Arrays.asList("SUCCESS", null, null, RUN_ID, "PENDING", "RUNNING"), call.args);
        assertTrue(call.sql.contains("WHERE run_id=? AND status IN (?, ?)"));

        ledger.finishFailed("RULE_CATALOG_MISMATCH", "x".repeat(1500));
        ledger.finishCancelled("cancelled by user");
        List<RecordingJdbc.Call> calls = db.callsContaining("SET status=?, finished_at=NOW(3)");
        assertEquals(3, calls.size());
        assertEquals("FAILED", calls.get(1).arg(1));
        assertEquals("RULE_CATALOG_MISMATCH", calls.get(1).arg(2));
        assertEquals(1000, ((String) calls.get(1).arg(3)).length());
        assertEquals("CANCELLED", calls.get(2).arg(1));
        assertEquals("JOB_CANCELLED", calls.get(2).arg(2));
    }

    @Test
    void mergeMetricsUsesJsonMergePatchAndIncrementUsesJsonSet() {
        ledger.mergeMetrics("{\"startPolicy\":\"latest\",\"freshStart\":true}");
        RecordingJdbc.Call merge = db.onlyCallContaining("JSON_MERGE_PATCH");
        assertEquals("{\"startPolicy\":\"latest\",\"freshStart\":true}", merge.arg(1));
        assertEquals(RUN_ID, merge.arg(2));
        assertTrue(merge.sql.contains("CAST(? AS JSON)"));

        ledger.incrementMetric("$.evaluatedCount", 3);
        RecordingJdbc.Call inc = db.onlyCallContaining("JSON_SET");
        assertEquals("$.evaluatedCount", inc.arg(1));
        assertEquals("$.evaluatedCount", inc.arg(2));
        assertEquals(3L, inc.arg(3));
        assertEquals(RUN_ID, inc.arg(4));

        ledger.incrementRuleHit("STREAM-001", 2);
        List<RecordingJdbc.Call> sets = db.callsContaining("JSON_SET");
        assertEquals(2, sets.size());
        RecordingJdbc.Call hit = sets.get(1);
        assertTrue(hit.sql.contains("'$.ruleHits'"), "must create parent ruleHits object before nested JSON_SET");
        assertEquals("$.\"STREAM-001\"", hit.arg(1));
        assertEquals("$.\"ruleHits\".\"STREAM-001\"", hit.arg(2));
        assertEquals(2L, hit.arg(3));
        assertEquals(RUN_ID, hit.arg(4));

        int before = db.calls().size();
        ledger.incrementMetric("$.evaluatedCount", 0);
        assertEquals(before, db.calls().size(), "zero delta must not issue SQL");
    }

    @Test
    void reconcileMappingCoversAllFlinkTerminalStatesAndHeartbeatTimeout() {
        assertArrayEquals(new String[]{"SUCCESS", null}, RiskRunLedger.reconcileMapping("FINISHED", false));
        assertArrayEquals(new String[]{"FAILED", "FLINK_JOB_FAILED"}, RiskRunLedger.reconcileMapping("FAILED", false));
        assertArrayEquals(new String[]{"CANCELLED", "JOB_CANCELLED"}, RiskRunLedger.reconcileMapping("CANCELED", false));
        assertArrayEquals(new String[]{"FAILED", "HEARTBEAT_TIMEOUT"}, RiskRunLedger.reconcileMapping(null, true));
        assertArrayEquals(new String[]{"FAILED", "HEARTBEAT_TIMEOUT"}, RiskRunLedger.reconcileMapping("NOT_FOUND", true));
        assertNull(RiskRunLedger.reconcileMapping(null, false));
        assertNull(RiskRunLedger.reconcileMapping("RUNNING", false));
    }

    @Test
    void nextAttemptIsMaxPlusOne() throws Exception {
        db.respond(call -> {
            if (call.oneLineSql().startsWith("SELECT COALESCE(MAX(attempt), 0)")) {
                return RecordingJdbc.Reply.rows(new Object[]{3});
            }
            throw new AssertionError("unexpected sql " + call);
        });
        try (Connection c = DriverManager.getConnection(db.url, "u", "p")) {
            assertEquals(4, RiskRunLedger.nextAttempt(c, "STREAM_RISK_REVIEW:LIVE"));
        }
        RecordingJdbc.Call call = db.onlyCallContaining("COALESCE(MAX(attempt), 0)");
        assertEquals(List.of("STREAM_RISK_REVIEW:LIVE"), call.args);
        assertTrue(call.sql.contains("FROM stream_job_run WHERE logical_run_key = ?"));
    }

    @Test
    void duplicateKeyDetectionOnlyAbsorbsMysql1062() {
        assertTrue(RiskRunLedger.isDuplicateKey(new SQLException("dup", "23000", 1062)));
        assertTrue(RiskRunLedger.isDuplicateKey(new SQLException("dup", null, 1062)));
        assertFalse(RiskRunLedger.isDuplicateKey(new SQLException("not null", "23000", 1048)),
                "other SQLState 23 constraint errors must not be treated as idempotent");
        assertFalse(RiskRunLedger.isDuplicateKey(new SQLException("other", "23000", 0)));
        assertFalse(RiskRunLedger.isDuplicateKey(new SQLException("syntax", "42000", 1064)));
        assertFalse(RiskRunLedger.isDuplicateKey(null));
    }

    @Test
    void sqlFailuresWrapAsIllegalStateException() {
        db.respond(call -> { throw new SQLException("connection gone", "08001", 0); });
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> ledger.heartbeat());
        assertTrue(ex.getMessage().contains("stream_job_run ledger update failed"));
        assertInstanceOf(SQLException.class, ex.getCause());
    }
}
