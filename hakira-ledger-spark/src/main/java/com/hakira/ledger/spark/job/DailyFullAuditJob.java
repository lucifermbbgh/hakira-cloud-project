package com.hakira.ledger.spark.job;

import com.hakira.ledger.spark.b3.AuditFinding;
import com.hakira.ledger.spark.b3.B3CalendarGuard;
import com.hakira.ledger.spark.b3.B3Constants;
import com.hakira.ledger.spark.b3.B3Db;
import com.hakira.ledger.spark.b3.B3Json;
import com.hakira.ledger.spark.b3.B3Lock;
import com.hakira.ledger.spark.b3.B3Options;
import com.hakira.ledger.spark.b3.B3RunLedger;
import com.hakira.ledger.spark.b3.B3Time;
import com.hakira.ledger.spark.b3.FullAuditComputer;
import com.hakira.ledger.spark.b3.FullAuditResult;
import org.apache.spark.sql.SparkSession;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-05 B3-lite 全量审计（Spark one-shot；AUDIT_FULL 当前态 8 条旧规则，5+3 分流）。 */
public class DailyFullAuditJob {
    public static void main(String[] args) {
        int code;
        try {
            code = run(args);
        } catch (IllegalArgumentException e) {
            System.err.println("INVALID_ARGUMENT: " + e.getMessage());
            code = 2;
        } catch (Throwable t) {
            System.err.println("DAILY_FULL_AUDIT failed: " + t);
            t.printStackTrace(System.err);
            code = 1;
        }
        if (code != 0) System.exit(code);
    }

    public static int run(String[] args) throws Exception {
        B3Options.AuditOptions o = B3Options.parseAudit(args);
        B3Db.Settings db = B3Db.fromEnv();
        LocalDate tradeDate = o.tradeDate();
        String triggeredBy = o.triggeredBy();

        try (B3Lock lock = new B3Lock(db, B3Lock.nameFor(tradeDate))) {
            if (!lock.acquire()) {
                System.out.println("LOCK_BUSY " + lock.name());
                return 3;
            }
            LocalDateTime observedAt = B3Time.now();
            B3RunLedger.AttemptContext ctx = B3RunLedger.begin(db, B3Constants.STAGE_AUDIT_FULL,
                    tradeDate, observedAt, triggeredBy);
            boolean terminal = false;
            try {
                if (!lock.verifyOwner()) throw new IllegalStateException("B3 lock owner lost");

                B3CalendarGuard.Result guard;
                try (Connection c = db.connect()) {
                    guard = B3CalendarGuard.check(c, tradeDate, B3Time.today());
                }
                if (guard.isSkipped() || guard.isFailed()) {
                    String status = guard.isSkipped() ? B3Constants.STATUS_SKIPPED : B3Constants.STATUS_FAILED;
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("engineVersion", B3Constants.ENGINE_VERSION);
                    m.put("observedAt", B3Time.iso(observedAt));
                    m.put("reason", guard.errorCode());
                    finish(db, ctx, status, guard.errorCode(), guard.message(), null, observedAt, B3Json.write(m));
                    terminal = true;
                    System.out.println("DAILY_FULL_AUDIT " + status + " tradeDate=" + tradeDate
                            + " attemptId=" + ctx.attemptId() + " reason=" + guard.errorCode());
                    return guard.isSkipped() ? 0 : 1;
                }

                long t0 = System.currentTimeMillis();
                SparkSession spark = null;
                try {
                    spark = SparkSession.builder().appName("DAILY_FULL_AUDIT " + tradeDate)
                            .config("spark.sql.session.timeZone", "Asia/Shanghai")
                            .config("spark.ui.enabled", "false").getOrCreate();
                    FullAuditResult result = FullAuditComputer.compute(spark, db, tradeDate, observedAt);
                    Map<String, Object> metrics = new LinkedHashMap<>(result.metrics());
                    metrics.put("durationMs", System.currentTimeMillis() - t0);
                    String metricsJson = B3Json.write(metrics);

                    try (Connection c = db.connect()) {
                        c.setAutoCommit(false);
                        try {
                            if (!lock.verifyOwner()) throw new IllegalStateException("B3 lock owner lost before write");
                            insertFindings(c, ctx, result.findings());
                            B3RunLedger.finish(c, ctx, B3Constants.STATUS_SUCCESS, null, null, null,
                                    observedAt, metricsJson);
                            c.commit();
                        } catch (Exception e) {
                            try { c.rollback(); } catch (SQLException ignored) {}
                            throw e;
                        }
                    }
                    terminal = true;
                    System.out.println("DAILY_FULL_AUDIT SUCCESS tradeDate=" + tradeDate
                            + " runId=" + ctx.runId() + " attemptId=" + ctx.attemptId()
                            + " totalHits=" + metrics.get("totalHits")
                            + " dailyAnomalyHits=" + metrics.get("dailyAnomalyHits")
                            + " reconcileOnlyHits=" + metrics.get("reconcileOnlyHits"));
                    return 0;
                } finally {
                    if (spark != null) {
                        try { spark.stop(); } catch (Exception ignored) {}
                    }
                }
            } catch (Throwable t) {
                if (!terminal) B3RunLedger.markFailed(db, ctx, B3Constants.ERROR_SPARK_JOB_FAILED, String.valueOf(t));
                System.err.println("DAILY_FULL_AUDIT FAILED tradeDate=" + tradeDate + " attemptId=" + ctx.attemptId() + ": " + t);
                t.printStackTrace(System.err);
                return 1;
            }
        }
    }

    private static void finish(B3Db.Settings db, B3RunLedger.AttemptContext ctx, String status,
                               String errorCode, String errorMsg, String snapshotId,
                               LocalDateTime cutoff, String metricsJson) throws SQLException {
        try (Connection c = db.connect()) {
            c.setAutoCommit(false);
            try {
                B3RunLedger.finish(c, ctx, status, errorCode, errorMsg, snapshotId, cutoff, metricsJson);
                c.commit();
            } catch (SQLException e) {
                try { c.rollback(); } catch (SQLException ignored) {}
                throw e;
            }
        }
    }

    private static void insertFindings(Connection c, B3RunLedger.AttemptContext ctx,
                                       List<AuditFinding> findings) throws SQLException {
        if (findings == null || findings.isEmpty()) return;
        String sql = "INSERT INTO daily_audit_finding(run_id,attempt_id,trade_date,observed_at,rule_code,rule_version," +
                "rule_name,severity,delivery_class,subject_type,subject_id,entity_date,detail,evidence_json) " +
                "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (AuditFinding f : findings) {
                ps.setString(1, ctx.runId());
                ps.setString(2, ctx.attemptId());
                ps.setString(3, ctx.tradeDate().toString());
                ps.setString(4, B3Time.db(ctx.dataCutoff()));
                ps.setString(5, f.ruleCode());
                ps.setString(6, f.ruleVersion());
                ps.setString(7, f.ruleName());
                ps.setString(8, f.severity());
                ps.setString(9, f.deliveryClass());
                ps.setString(10, f.subjectType());
                ps.setString(11, f.subjectId());
                if (f.entityDate() == null) ps.setNull(12, Types.VARCHAR); else ps.setString(12, f.entityDate().toString());
                ps.setString(13, B3RunLedger.trunc(f.detail(), 1000));
                ps.setString(14, B3Json.write(f.evidence()));
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }
}
