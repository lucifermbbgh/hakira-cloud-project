package com.hakira.ledger.flink.risk.sink;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.ledger.RiskTestSupport;
import com.hakira.ledger.flink.risk.metrics.RiskMetrics;
import com.hakira.ledger.flink.risk.model.EvalSkip;
import com.hakira.ledger.flink.testsupport.RecordingJdbc;
import org.apache.flink.configuration.Configuration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PHASE3-03 B1 EvalSkipJdbcSink：ON DUPLICATE KEY no-op 幂等；仅新插入计入 metrics。 */
class EvalSkipJdbcSinkTest {
    private RecordingJdbc.State db;
    private RiskRunLedger ledger;

    @BeforeEach
    void setUp() throws Exception {
        db = RecordingJdbc.install();
        ledger = RiskTestSupport.ledger(db, "SJR-SKIP-TEST", "LIVE");
        db.respond(call -> {
            String s = call.oneLineSql();
            if (s.startsWith("INSERT INTO alert_eval_skip") || s.startsWith("UPDATE stream_job_run")) {
                return RecordingJdbc.Reply.update(1);
            }
            throw new AssertionError("unexpected SQL " + call);
        });
    }

    @AfterEach
    void tearDown() { if (db != null) db.close(); }

    private EvalSkip skip(String reason) {
        EvalSkip s = new EvalSkip();
        s.ruleCode = "MULTI_REVERSAL_5M";
        s.ruleVersion = "1.0";
        s.eventId = "EVT-SKIP-1";
        s.eventType = "AUDIT.REVERSE_ENTRY";
        s.reasonCode = reason;
        s.detail = "window closed: windowEnd+lateness <= watermark";
        s.occurredAt = "2026-12-26 10:00:10.000";
        s.windowStart = "2026-12-26 10:00:00.000";
        s.windowEnd = "2026-12-26 10:05:00.000";
        s.detectedAt = FlinkTime.nowDb();
        s.isReplay = false;
        return s;
    }

    @Test
    void newSkipIsInsertedIdempotentlyAndCountsMetrics() throws Exception {
        EvalSkipJdbcSink sink = new EvalSkipJdbcSink(ledger, new RiskMetrics());
        sink.open(new Configuration());
        sink.invoke(skip("LATE_AFTER_WINDOW_CLOSED"), null);
        RecordingJdbc.Call call = db.onlyCallContaining("INSERT INTO alert_eval_skip");
        assertFalse(call.sql.contains("ON DUPLICATE KEY"), "plain INSERT + 1062 catch");
        assertFalse(call.sql.contains("INSERT IGNORE"));
        assertEquals(12, call.args.size());
        assertEquals("MULTI_REVERSAL_5M", call.arg(1));
        assertEquals("1.0", call.arg(2));
        assertEquals("EVT-SKIP-1", call.arg(3));
        assertEquals("AUDIT.REVERSE_ENTRY", call.arg(4));
        assertEquals("LATE_AFTER_WINDOW_CLOSED", call.arg(5));
        assertEquals("window closed: windowEnd+lateness <= watermark", call.arg(6));
        assertEquals("2026-12-26 10:00:10.000", call.arg(7));
        assertEquals("2026-12-26 10:00:00.000", call.arg(8));
        assertEquals("2026-12-26 10:05:00.000", call.arg(9));
        assertEquals("SJR-SKIP-TEST", call.arg(11), "run_id falls back to ledger runId");
        assertEquals(0, ((Number) call.arg(12)).intValue());

        // metrics flush happened or is pending; flush explicitly to assert counters
        List<RecordingJdbc.Call> countCalls = db.callsContaining("input_count=input_count+?");
        // first invoke triggers maybeFlush (lastFlushMs initial 0 -> due) so counters must be persisted
        assertEquals(1, countCalls.size(), "new skip should record dlq_count + lateSkipCount");
        assertEquals(List.of(0L, 0L, 0L, 0L, 1L, "SJR-SKIP-TEST"), countCalls.get(0).args);
        assertTrue(db.callsContaining("JSON_SET").stream().anyMatch(c -> "$.lateSkipCount".equals(c.arg(1))));

        // duplicate skip (MySQL 1062) must NOT count again and must not fail
        db.respond(c -> {
            if (c.oneLineSql().startsWith("INSERT INTO alert_eval_skip")) {
                throw new java.sql.SQLException("Duplicate entry for key uk_alert_eval_skip", "23000", 1062);
            }
            throw new AssertionError("unexpected SQL " + c);
        });
        int before = db.calls().size();
        sink.invoke(skip("LATE_AFTER_WINDOW_CLOSED"), null);
        assertEquals(before + 1, db.calls().size(), "only the INSERT runs on duplicate; no metric/ledger SQL");
        sink.close();
    }

    @Test
    void lookupFailedSkipAlsoCountsDlqButNotLateSkip() throws Exception {
        RiskMetrics metrics = new RiskMetrics();
        EvalSkipJdbcSink sink = new EvalSkipJdbcSink(ledger, metrics);
        sink.open(new Configuration());
        sink.invoke(skip("LOOKUP_FAILED"), null);
        assertTrue(db.callsContaining("JSON_SET").stream().noneMatch(c -> "$.lateSkipCount".equals(c.arg(1))));
        List<RecordingJdbc.Call> countCalls = db.callsContaining("input_count=input_count+?");
        assertEquals(List.of(0L, 0L, 0L, 0L, 1L, "SJR-SKIP-TEST"), countCalls.get(0).args);
        sink.close();
    }
}
