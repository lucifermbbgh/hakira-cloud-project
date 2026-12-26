package com.hakira.ledger.flink.risk.metrics;

import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.ledger.RiskTestSupport;
import com.hakira.ledger.flink.testsupport.RecordingJdbc;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PHASE3-03 B1: 算子增量 metrics flush（counts + JSON_SET 标量/r ul eHits 自增）。 */
class RiskMetricsTest {
    private RecordingJdbc.State db;
    private RiskRunLedger ledger;

    @BeforeEach
    void setUp() throws Exception {
        db = RecordingJdbc.install();
        ledger = RiskTestSupport.ledger(db, "SJR-RUN-M", "LIVE");
    }

    @AfterEach
    void tearDown() { if (db != null) db.close(); }

    @Test
    void flushWritesCountsAndEveryMetricDeltaViaJsonSet() {
        RiskMetrics m = new RiskMetrics();
        m.recordInput(true);
        m.recordEvaluated();
        m.recordLate();
        m.recordSkip("LATE_AFTER_WINDOW_CLOSED");
        m.recordDuplicate();
        m.recordOutput();
        m.recordCreated();
        m.recordReopened();
        m.recordAccumulated();
        m.recordIdleAdvance();
        m.recordTruncated();
        m.recordRuleHit("BIG_AMOUNT");
        m.recordRuleHit("BIG_AMOUNT");
        assertTrue(m.hasPending());
        m.flush(ledger);
        assertFalse(m.hasPending());

        RecordingJdbc.Call counts = db.onlyCallContaining("input_count=input_count+?");
        assertEquals(List.of(1L, 1L, 1L, 1L, 1L, "SJR-RUN-M"), counts.args);

        List<RecordingJdbc.Call> sets = db.callsContaining("JSON_SET");
        assertEquals(8, sets.size());
        assertMetric(sets, "$.evaluatedCount", 1L);
        assertMetric(sets, "$.lateSkipCount", 1L);
        assertMetric(sets, "$.watermarkIdleAdvances", 1L);
        assertMetric(sets, "$.alertsCreated", 1L);
        assertMetric(sets, "$.alertsReopened", 1L);
        assertMetric(sets, "$.alertsAccumulated", 1L);
        assertMetric(sets, "$.seenEventIdsTruncated", 1L);
        assertMetric(sets, "$.\"ruleHits\".\"BIG_AMOUNT\"", 2L);
        for (RecordingJdbc.Call c : sets) {
            assertTrue(c.sql.contains("JSON_EXTRACT("));
            assertTrue(c.sql.contains("AS SIGNED"), "JSON scalar extraction must cast to SIGNED");
            assertEquals("SJR-RUN-M", c.arg(4));
        }

        int before = db.calls().size();
        m.flush(ledger);
        assertEquals(before, db.calls().size(), "no pending deltas => no SQL");
    }

    @Test
    void invalidEnvelopeIncrementsInputInvalidAndDlq() {
        RiskMetrics m = new RiskMetrics();
        m.recordInput(false);
        m.flush(ledger);
        RecordingJdbc.Call counts = db.onlyCallContaining("input_count=input_count+?");
        assertEquals(List.of(1L, 0L, 0L, 0L, 1L, "SJR-RUN-M"), counts.args);
        assertMetric(db.callsContaining("JSON_SET"), "$.invalidCount", 1L);
    }

    @Test
    void duePolicyFlushesAfterTwentyOpsOrOneSecond() {
        RiskMetrics m = new RiskMetrics();
        assertFalse(m.due(0L));
        m.recordEvaluated();
        assertFalse(m.due(999L));
        assertTrue(m.due(1000L));
        RiskMetrics m2 = new RiskMetrics();
        for (int i = 0; i < 19; i++) m2.recordEvaluated();
        assertFalse(m2.due(0L));
        m2.recordEvaluated();
        assertTrue(m2.due(0L));
        m2.maybeFlush(ledger, 0L);
        assertMetric(db.callsContaining("JSON_SET"), "$.evaluatedCount", 20L);
    }

    private static void assertMetric(List<RecordingJdbc.Call> sets, String path, long delta) {
        RecordingJdbc.Call found = sets.stream().filter(c -> path.equals(c.arg(2))).findFirst().orElse(null);
        assertTrue(found != null, "missing JSON_SET for " + path);
        assertEquals(path, found.arg(2));
        assertEquals(delta, ((Number) found.arg(3)).longValue());
    }
}
