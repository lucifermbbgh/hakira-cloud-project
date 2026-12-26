package com.hakira.ledger.spark.b3;

import com.hakira.ledger.spark.job.DailyFullAuditJob;
import com.hakira.ledger.spark.job.DailyMarketQualityJob;
import com.hakira.ledger.spark.job.DailyReconcileJob;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** AC-04/05/06 integration：真实 MySQL GET_LOCK、账本 attempt 隔离、孤儿收口与日历失败码。 */
class B3LockLedgerIntegrationTest {
    @BeforeAll
    static void setUpClass() throws Exception {
        Assumptions.assumeTrue(B3IntegrationSupport.available(), "local MySQL 3307 unavailable; integration test skipped");
        B3IntegrationSupport.init("lock_ledger");
    }

    @AfterAll
    static void tearDownClass() { B3IntegrationSupport.drop(); }

    @BeforeEach
    void setUp() throws Exception {
        B3IntegrationSupport.reset();
        B3IntegrationSupport.seedCalendar(B3IntegrationSupport.T, true);
    }

    @Test
    void getLockUsesIndependentSessionAndBusyJobDoesNotCreateAttempt() throws Exception {
        String lockName = B3Lock.nameFor(LocalDate.parse(B3IntegrationSupport.T));
        assertNull(B3IntegrationSupport.str("SELECT IS_USED_LOCK(?)", lockName));
        try (B3Lock lock = new B3Lock(B3IntegrationSupport.settings(), lockName)) {
            assertTrue(lock.acquire());
            assertTrue(lock.verifyOwner());
            // 另一连接看到该命名锁正被占用
            try (Connection other = B3IntegrationSupport.connect()) {
                try (var ps = other.prepareStatement("SELECT IS_USED_LOCK(?) IS NOT NULL")) {
                    ps.setString(1, lockName);
                    try (var rs = ps.executeQuery()) { assertTrue(rs.next()); assertTrue(rs.getBoolean(1)); }
                }
            }
            // 第二把同 T 锁拿不到
            try (B3Lock contender = new B3Lock(B3IntegrationSupport.settings(), lockName)) {
                assertTrue(!contender.acquire());
            }
            // job 的锁门禁：返回 3 且不建 attempt、不动 pipeline_run
            long attemptsBefore = B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_pipeline_run_attempt");
            long runsBefore = B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_pipeline_run");
            int rc = DailyFullAuditJob.run(new String[]{"--tradeDate", B3IntegrationSupport.T, "--triggeredBy", "it"});
            assertEquals(3, rc);
            assertEquals(attemptsBefore, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_pipeline_run_attempt"));
            assertEquals(runsBefore, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_pipeline_run"));
        }
        // close 必须释放锁；可被新会话重取
        assertNull(B3IntegrationSupport.str("SELECT IS_USED_LOCK(?)", lockName));
        try (B3Lock next = new B3Lock(B3IntegrationSupport.settings(), lockName)) {
            assertTrue(next.acquire()); assertTrue(next.verifyOwner());
            next.close();
        }
        assertNull(B3IntegrationSupport.str("SELECT IS_USED_LOCK(?)", lockName));
    }

    @Test
    void orphanRunningAttemptIsFailedAndProtectedByNewAttempt() throws Exception {
        LocalDateTime fixedCut = LocalDateTime.of(2026, 12, 25, 18, 5);
        B3RunLedger.AttemptContext first = B3RunLedger.begin(B3IntegrationSupport.settings(),
                B3Constants.STAGE_AUDIT_FULL, LocalDate.parse(B3IntegrationSupport.T), fixedCut, "it");
        B3IntegrationSupport.update("UPDATE quant_pipeline_run_attempt SET metrics_json='{\"orphan\":true}' WHERE attempt_id=?", first.attemptId());
        assertEquals(1, B3IntegrationSupport.longVal("SELECT attempt FROM quant_pipeline_run WHERE run_id=?", first.runId()));
        assertEquals("RUNNING", B3IntegrationSupport.str("SELECT status FROM quant_pipeline_run_attempt WHERE attempt_id=?", first.attemptId()));
        assertEquals(first.attemptId(), B3IntegrationSupport.str(
                "SELECT current_attempt_id FROM quant_pipeline_run WHERE run_id=?", first.runId()));
        // 模拟崩溃：不 finish，直接同 T 再 begin
        B3RunLedger.AttemptContext second = B3RunLedger.begin(B3IntegrationSupport.settings(),
                B3Constants.STAGE_AUDIT_FULL, LocalDate.parse(B3IntegrationSupport.T), fixedCut.plusMinutes(1), "it2");
        assertEquals("FAILED", B3IntegrationSupport.str("SELECT status FROM quant_pipeline_run_attempt WHERE attempt_id=?", first.attemptId()));
        assertEquals(B3Constants.ERROR_ORPHANED_ATTEMPT, B3IntegrationSupport.str(
                "SELECT error_code FROM quant_pipeline_run_attempt WHERE attempt_id=?", first.attemptId()));
        assertNotNull(B3IntegrationSupport.str("SELECT finished_at FROM quant_pipeline_run_attempt WHERE attempt_id=?", first.attemptId()));
        assertTrue(B3IntegrationSupport.str("SELECT metrics_json FROM quant_pipeline_run_attempt WHERE attempt_id=?", first.attemptId()).contains("orphan"));
        assertEquals("RUNNING", B3IntegrationSupport.str("SELECT status FROM quant_pipeline_run_attempt WHERE attempt_id=?", second.attemptId()));
        assertEquals(2, B3IntegrationSupport.longVal("SELECT attempt FROM quant_pipeline_run_attempt WHERE attempt_id=?", second.attemptId()));
        assertEquals(second.attemptId(), B3IntegrationSupport.str(
                "SELECT current_attempt_id FROM quant_pipeline_run WHERE run_id=?", second.runId()));
        assertEquals(2, B3IntegrationSupport.longVal("SELECT attempt FROM quant_pipeline_run WHERE run_id=?", second.runId()));
        // 完成第二次后，第三次 begin 不得破坏已完成 attempt，且只新增一个 RUNNING
        try (Connection c = B3IntegrationSupport.connect()) {
            c.setAutoCommit(false);
            B3RunLedger.finish(c, second, B3Constants.STATUS_SUCCESS, null, null, null, fixedCut.plusMinutes(2), "{\"ok\":true}");
            c.commit();
        }
        B3RunLedger.AttemptContext third = B3RunLedger.begin(B3IntegrationSupport.settings(),
                B3Constants.STAGE_AUDIT_FULL, LocalDate.parse(B3IntegrationSupport.T), fixedCut.plusMinutes(3), "it3");
        assertEquals("SUCCESS", B3IntegrationSupport.str("SELECT status FROM quant_pipeline_run_attempt WHERE attempt_id=?", second.attemptId()));
        assertTrue(B3IntegrationSupport.str("SELECT metrics_json FROM quant_pipeline_run_attempt WHERE attempt_id=?", second.attemptId()).contains("ok"));
        assertEquals("FAILED", B3IntegrationSupport.str("SELECT status FROM quant_pipeline_run_attempt WHERE attempt_id=?", first.attemptId()));
        assertEquals(1L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM quant_pipeline_run_attempt WHERE status='RUNNING'"));
        assertEquals(third.attemptId(), B3IntegrationSupport.str(
                "SELECT current_attempt_id FROM quant_pipeline_run WHERE run_id=?", third.runId()));
        assertEquals(3, B3IntegrationSupport.longVal("SELECT attempt FROM quant_pipeline_run WHERE run_id=?", third.runId()));
    }

    @Test
    void calendarNonTradingNotCoveredAndFutureAreTerminalAttemptOutcomes() throws Exception {
        String closed = "2026-12-24";
        B3IntegrationSupport.seedCalendar(closed, false);
        int rcClosed = DailyFullAuditJob.run(new String[]{"--tradeDate", closed, "--triggeredBy", "it"});
        assertEquals(0, rcClosed);
        assertEquals("SKIPPED", B3IntegrationSupport.str("SELECT a.status FROM quant_pipeline_run_attempt a " +
                "JOIN quant_pipeline_run r ON r.run_id=a.run_id WHERE r.stage='AUDIT_FULL' AND r.trade_date=? " +
                "ORDER BY a.attempt DESC LIMIT 1", closed));
        assertEquals(B3Constants.ERROR_NON_TRADING_DAY, B3IntegrationSupport.str("SELECT a.error_code FROM quant_pipeline_run_attempt a " +
                "JOIN quant_pipeline_run r ON r.run_id=a.run_id WHERE r.stage='AUDIT_FULL' AND r.trade_date=? " +
                "ORDER BY a.attempt DESC LIMIT 1", closed));

        // 三阶段必须都走日历守卫并留下 SKIPPED，且不产生业务输出
        assertEquals(0, DailyMarketQualityJob.run(new String[]{"--tradeDate", closed, "--asOf", "2026-12-24T18:00:00+08:00", "--triggeredBy", "it"}));
        assertEquals(0, DailyReconcileJob.run(new String[]{"--tradeDate", closed, "--triggeredBy", "it"}));
        for (String stage : new String[]{"AUDIT_FULL", "MARKET_QUALITY_SNAPSHOT", "RECONCILE_STREAM_BATCH"}) {
            assertEquals("SKIPPED", B3IntegrationSupport.str("SELECT a.status FROM quant_pipeline_run_attempt a " +
                    "JOIN quant_pipeline_run r ON r.run_id=a.run_id WHERE r.stage=? AND r.trade_date=? " +
                    "ORDER BY a.attempt DESC LIMIT 1", stage, closed), stage);
            assertEquals(B3Constants.ERROR_NON_TRADING_DAY, B3IntegrationSupport.str("SELECT a.error_code FROM quant_pipeline_run_attempt a " +
                    "JOIN quant_pipeline_run r ON r.run_id=a.run_id WHERE r.stage=? AND r.trade_date=? " +
                    "ORDER BY a.attempt DESC LIMIT 1", stage, closed), stage);
        }
        assertEquals(0L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM data_snapshot"));
        assertEquals(0L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM stream_batch_reconcile_summary"));

        String notCovered = "2026-12-26"; // <= today, > MAX(market_calendar)=2026-12-25
        int rcCoverage = DailyFullAuditJob.run(new String[]{"--tradeDate", notCovered, "--triggeredBy", "it"});
        assertEquals(1, rcCoverage);
        assertEquals("FAILED", B3IntegrationSupport.str("SELECT a.status FROM quant_pipeline_run_attempt a " +
                "JOIN quant_pipeline_run r ON r.run_id=a.run_id WHERE r.stage='AUDIT_FULL' AND r.trade_date=? " +
                "ORDER BY a.attempt DESC LIMIT 1", notCovered));
        assertEquals(B3Constants.ERROR_CALENDAR_NOT_COVERED, B3IntegrationSupport.str("SELECT a.error_code FROM quant_pipeline_run_attempt a " +
                "JOIN quant_pipeline_run r ON r.run_id=a.run_id WHERE r.stage='AUDIT_FULL' AND r.trade_date=? " +
                "ORDER BY a.attempt DESC LIMIT 1", notCovered));

        String future = LocalDate.now().plusDays(1).toString();
        int rcFuture = DailyFullAuditJob.run(new String[]{"--tradeDate", future, "--triggeredBy", "it"});
        assertEquals(1, rcFuture);
        assertEquals(B3Constants.ERROR_TRADE_DATE_IN_FUTURE, B3IntegrationSupport.str("SELECT a.error_code FROM quant_pipeline_run_attempt a " +
                "JOIN quant_pipeline_run r ON r.run_id=a.run_id WHERE r.stage='AUDIT_FULL' AND r.trade_date=? " +
                "ORDER BY a.attempt DESC LIMIT 1", future));
        assertEquals(0L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM daily_audit_finding"));
        assertEquals(0L, B3IntegrationSupport.longVal("SELECT COUNT(*) FROM data_snapshot"));
    }
}
