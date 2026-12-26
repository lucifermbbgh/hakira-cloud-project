package com.hakira.ledger.flink.risk.ledger;

import com.hakira.ledger.flink.testsupport.RecordingJdbc;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** C2：RiskRunLedger.newRun(jobCode, …) 重载与默认 logical_run_key（B2=STREAM_MARKET_REVIEW:LIVE）；旧签名仍为 STREAM_RISK_REVIEW。 */
class RiskRunLedgerJobCodeTest {
    private RecordingJdbc.State db;

    @BeforeEach
    void setUp() { db = RecordingJdbc.install(); }

    @AfterEach
    void tearDown() { if (db != null) db.close(); }

    @Test
    void logicalRunKeyDefaultsByJobCodeAndExplicitValueKept() {
        assertEquals("STREAM_MARKET_REVIEW:LIVE", RiskRunLedger.resolveLogicalRunKey("STREAM_MARKET_REVIEW", null));
        assertEquals("STREAM_MARKET_REVIEW:LIVE", RiskRunLedger.resolveLogicalRunKey("STREAM_MARKET_REVIEW", ""));
        assertEquals("STREAM_RISK_REVIEW:LIVE", RiskRunLedger.resolveLogicalRunKey(null, null));
        assertEquals("STREAM_RISK_REVIEW:LIVE", RiskRunLedger.resolveLogicalRunKey(RiskRunLedger.JOB_CODE, null));
        assertEquals("STREAM_MARKET_REVIEW:REPLAY:rk-1", RiskRunLedger.resolveLogicalRunKey("STREAM_MARKET_REVIEW", "STREAM_MARKET_REVIEW:REPLAY:rk-1"));
    }

    @Test
    void insertPendingBindsInjectedJobCodeAndAttempt() throws Exception {
        db.respond(call -> {
            if (call.oneLineSql().startsWith("SELECT COALESCE(MAX(attempt), 0)")) {
                return RecordingJdbc.Reply.rows(new Object[]{2});
            }
            if (call.oneLineSql().startsWith("INSERT INTO stream_job_run")) {
                return RecordingJdbc.Reply.update(1);
            }
            throw new AssertionError("unexpected SQL " + call);
        });
        try (Connection c = DriverManager.getConnection(db.url, "u", "p")) {
            RiskRunLedger.insertPending(c, "SJR-20261227-000000-abcd", "STREAM_MARKET_REVIEW", "phase3-04-v1.0.0",
                    "LIVE", "STREAM_MARKET_REVIEW:LIVE", "alice", null);
        }
        RecordingJdbc.Call ins = db.onlyCallContaining("INSERT INTO stream_job_run");
        assertEquals(9, ins.args.size());
        assertEquals("SJR-20261227-000000-abcd", ins.arg(1));
        assertEquals("STREAM_MARKET_REVIEW", ins.arg(2));
        assertEquals("phase3-04-v1.0.0", ins.arg(3));
        assertEquals("LIVE", ins.arg(4));
        assertEquals("STREAM_MARKET_REVIEW:LIVE", ins.arg(5));
        assertEquals(3, ((Number) ins.arg(6)).intValue());
        assertEquals("PENDING", ins.arg(7));
        assertEquals("alice", ins.arg(8));
        assertEquals(null, ins.arg(9));
        RecordingJdbc.Call max = db.onlyCallContaining("COALESCE(MAX(attempt), 0)");
        assertEquals(List.of("STREAM_MARKET_REVIEW:LIVE"), max.args);
        // 旧 job_code 路径未变
        db.respond(call -> call.oneLineSql().startsWith("SELECT COALESCE(MAX(attempt), 0)")
                ? RecordingJdbc.Reply.rows(new Object[]{0}) : RecordingJdbc.Reply.update(1));
        try (Connection c = DriverManager.getConnection(db.url, "u", "p")) {
            RiskRunLedger.insertPending(c, "SJR-OLD", "STREAM_RISK_REVIEW", "phase3-03-v1.0.0",
                    "LIVE", "STREAM_RISK_REVIEW:LIVE", "bob", null);
        }
        List<RecordingJdbc.Call> inserts = db.callsContaining("INSERT INTO stream_job_run");
        assertEquals(2, inserts.size());
        assertEquals("STREAM_RISK_REVIEW", inserts.get(1).arg(2));
        assertTrue(inserts.get(1).arg(6) instanceof Integer);
    }
}