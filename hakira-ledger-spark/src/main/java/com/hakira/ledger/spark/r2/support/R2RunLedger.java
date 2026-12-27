package com.hakira.ledger.spark.r2.support;

import com.hakira.ledger.spark.b3.B3Db;
import com.hakira.ledger.spark.b3.B3Time;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** PHASE3-08 R2 作业共用 attempt 账本：每对象独立 pipeline_definition_id，run_id=QPR-<objectId>。 */
public final class R2RunLedger {
    private R2RunLedger() {}

    public record AttemptContext(String runId, String attemptId, int attempt, String pipelineDefinitionId,
                                 String stage, LocalDate tradeDate, LocalDateTime dataCutoff) {}

    public static String attemptId(String objectId, int attempt) {
        return String.format(Locale.ROOT, "QPA-%s-%04d", objectId, attempt);
    }

    /** 拿锁后：收口本 run 旧 RUNNING（ORPHANED_ATTEMPT）、建/取 run 头、新建 attempt 并置 RUNNING。 */
    public static AttemptContext begin(B3Db.Settings settings, String pipelineDefinitionId, String stage,
                                       LocalDate tradeDate, String runId, String objectId,
                                       LocalDateTime dataCutoff, String triggeredBy) throws SQLException {
        try (Connection c = R2Db.connect(settings)) {
            c.setAutoCommit(false);
            try {
                List<String> running = new ArrayList<>();
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT attempt_id FROM quant_pipeline_run_attempt WHERE run_id=? AND status='RUNNING' FOR UPDATE")) {
                    ps.setString(1, runId);
                    try (ResultSet rs = ps.executeQuery()) { while (rs.next()) running.add(rs.getString(1)); }
                }
                boolean failedCurrent = false;
                String currentAttempt = null;
                String runStatus = null;
                int attempt = 0;
                boolean exists = false;
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT attempt,current_attempt_id,status FROM quant_pipeline_run WHERE run_id=? FOR UPDATE")) {
                    ps.setString(1, runId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            exists = true;
                            attempt = rs.getInt(1);
                            currentAttempt = rs.getString(2);
                            runStatus = rs.getString(3);
                        }
                    }
                }
                for (String aid : running) {
                    try (PreparedStatement ps = c.prepareStatement(
                            "UPDATE quant_pipeline_run_attempt SET status='FAILED', error_code='ORPHANED_ATTEMPT', " +
                            "error_msg='previous R2 job lost lock/connection; finalized on next lock acquisition', " +
                            "finished_at=NOW(3) WHERE attempt_id=? AND status='RUNNING'")) {
                        ps.setString(1, aid);
                        ps.executeUpdate();
                    }
                    if (aid.equals(currentAttempt)) failedCurrent = true;
                }
                if (failedCurrent && "RUNNING".equals(runStatus)) {
                    try (PreparedStatement ps = c.prepareStatement(
                            "UPDATE quant_pipeline_run SET status='FAILED', updated_at=NOW(3) WHERE run_id=?")) {
                        ps.setString(1, runId);
                        ps.executeUpdate();
                    }
                }
                if (!exists) {
                    String runKey = pipelineDefinitionId + "|" + tradeDate + "|" + stage;
                    try (PreparedStatement ps = c.prepareStatement(
                            "INSERT INTO quant_pipeline_run(run_id,pipeline_definition_id,trade_date,stage,run_key," +
                            "status,attempt,current_attempt_id,run_mode,data_cutoff,triggered_by) " +
                            "VALUES(?,?,?,?,?,'PENDING',0,NULL,'NORMAL',?,?)")) {
                        ps.setString(1, runId);
                        ps.setString(2, pipelineDefinitionId);
                        ps.setString(3, tradeDate.toString());
                        ps.setString(4, stage);
                        ps.setString(5, runKey);
                        ps.setString(6, B3Time.db(dataCutoff));
                        ps.setString(7, triggeredBy);
                        ps.executeUpdate();
                    }
                }
                int next = attempt + 1;
                String aid = attemptId(objectId, next);
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO quant_pipeline_run_attempt(attempt_id,run_id,attempt,status,started_at," +
                        "data_cutoff,triggered_by) VALUES(?,?,?,'RUNNING',NOW(3),?,?)")) {
                    ps.setString(1, aid);
                    ps.setString(2, runId);
                    ps.setInt(3, next);
                    ps.setString(4, B3Time.db(dataCutoff));
                    ps.setString(5, triggeredBy);
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE quant_pipeline_run SET status='RUNNING', attempt=?, current_attempt_id=?, " +
                        "run_mode='NORMAL', data_cutoff=?, triggered_by=?, updated_at=NOW(3) WHERE run_id=?")) {
                    ps.setInt(1, next);
                    ps.setString(2, aid);
                    ps.setString(3, B3Time.db(dataCutoff));
                    ps.setString(4, triggeredBy);
                    ps.setString(5, runId);
                    ps.executeUpdate();
                }
                c.commit();
                return new AttemptContext(runId, aid, next, pipelineDefinitionId, stage, tradeDate, dataCutoff);
            } catch (SQLException | RuntimeException e) {
                try { c.rollback(); } catch (SQLException ignored) {}
                throw e;
            }
        }
    }

    public static void finish(Connection c, AttemptContext ctx, String status, String errorCode,
                              String errorMsg, String outputSnapshotId, String inputSnapshotIdsJson,
                              String metricsJson) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE quant_pipeline_run_attempt SET status=?, finished_at=NOW(3), output_snapshot_id=?, " +
                "input_snapshot_ids=?, metrics_json=?, error_code=?, error_msg=? WHERE attempt_id=?")) {
            ps.setString(1, status);
            ps.setString(2, outputSnapshotId);
            ps.setString(3, inputSnapshotIdsJson);
            ps.setString(4, metricsJson);
            ps.setString(5, trunc(errorCode, 64));
            ps.setString(6, trunc(errorMsg, 1000));
            ps.setString(7, ctx.attemptId());
            ps.executeUpdate();
        }
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE quant_pipeline_run SET status=?, updated_at=NOW(3) " +
                "WHERE run_id=? AND current_attempt_id=?")) {
            ps.setString(1, status);
            ps.setString(2, ctx.runId());
            ps.setString(3, ctx.attemptId());
            ps.executeUpdate();
        }
    }

    public static void markFailed(B3Db.Settings settings, AttemptContext ctx, String errorCode, String errorMsg) {
        try (Connection c = R2Db.connect(settings)) {
            c.setAutoCommit(false);
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE quant_pipeline_run_attempt SET status='FAILED', error_code=?, error_msg=?, " +
                    "finished_at=NOW(3) WHERE attempt_id=? AND status='RUNNING'")) {
                ps.setString(1, trunc(errorCode, 64));
                ps.setString(2, trunc(errorMsg, 1000));
                ps.setString(3, ctx.attemptId());
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE quant_pipeline_run SET status='FAILED', updated_at=NOW(3) " +
                    "WHERE run_id=? AND current_attempt_id=? AND status='RUNNING'")) {
                ps.setString(1, ctx.runId());
                ps.setString(2, ctx.attemptId());
                ps.executeUpdate();
            }
            c.commit();
        } catch (Exception e) {
            System.err.println("WARN R2 markFailed failed: " + e.getMessage());
        }
    }

    public static String trunc(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}
