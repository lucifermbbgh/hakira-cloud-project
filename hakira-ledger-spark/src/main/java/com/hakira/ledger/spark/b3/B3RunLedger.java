package com.hakira.ledger.spark.b3;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** B3 复用 quant_pipeline_run/attempt：新 attempt、孤儿收口、终态写入。 */
public final class B3RunLedger {
    private B3RunLedger() {}

    public record AttemptContext(String runId, String attemptId, int attempt, String stage, LocalDate tradeDate, LocalDateTime dataCutoff) {}

    public static String runId(String stage, LocalDate tradeDate) {
        return "QPR-" + tradeDate.format(B3Time.YMD) + "-" + stage;
    }

    public static String attemptId(String stage, LocalDate tradeDate, int attempt) {
        return "QPA-" + tradeDate.format(B3Time.YMD) + "-" + stage + "-" + String.format(Locale.ROOT, "%04d", attempt);
    }

    /** 持锁后调用：先收口同 T 旧 RUNNING（本 pipeline），再取/建当前 stage 逻辑 run 与新 attempt。 */
    public static AttemptContext begin(B3Db.Settings settings, String stage, LocalDate tradeDate,
                                       LocalDateTime dataCutoff, String triggeredBy) throws SQLException {
        try (Connection c = settings.connect()) {
            c.setAutoCommit(false);
            try {
                List<String[]> runs = new ArrayList<>();
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT run_id,current_attempt_id,status FROM quant_pipeline_run " +
                        "WHERE pipeline_definition_id=? AND trade_date=? FOR UPDATE")) {
                    ps.setString(1, B3Constants.PIPELINE_DEFINITION_ID);
                    ps.setString(2, tradeDate.toString());
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) runs.add(new String[]{rs.getString(1), rs.getString(2), rs.getString(3)});
                    }
                }
                for (String[] run : runs) {
                    List<String> running = new ArrayList<>();
                    try (PreparedStatement ps = c.prepareStatement(
                            "SELECT attempt_id FROM quant_pipeline_run_attempt WHERE run_id=? AND status='RUNNING' FOR UPDATE")) {
                        ps.setString(1, run[0]);
                        try (ResultSet rs = ps.executeQuery()) { while (rs.next()) running.add(rs.getString(1)); }
                    }
                    Set<String> failedIds = new HashSet<>();
                    for (String aid : running) {
                        try (PreparedStatement ps = c.prepareStatement(
                                "UPDATE quant_pipeline_run_attempt SET status='FAILED', error_code=?, error_msg=?, finished_at=NOW(3) " +
                                "WHERE attempt_id=? AND status='RUNNING'")) {
                            ps.setString(1, B3Constants.ERROR_ORPHANED_ATTEMPT);
                            ps.setString(2, "previous B3 job lost lock/connection; finalized on next lock acquisition");
                            ps.setString(3, aid);
                            ps.executeUpdate();
                        }
                        failedIds.add(aid);
                    }
                    if ("RUNNING".equals(run[2]) && run[1] != null && failedIds.contains(run[1])) {
                        try (PreparedStatement ps = c.prepareStatement(
                                "UPDATE quant_pipeline_run SET status='FAILED', updated_at=NOW(3) WHERE run_id=?")) {
                            ps.setString(1, run[0]);
                            ps.executeUpdate();
                        }
                    }
                }

                String runId = runId(stage, tradeDate);
                int attempt = 0;
                boolean exists = false;
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT attempt FROM quant_pipeline_run WHERE pipeline_definition_id=? AND trade_date=? AND stage=? FOR UPDATE")) {
                    ps.setString(1, B3Constants.PIPELINE_DEFINITION_ID);
                    ps.setString(2, tradeDate.toString());
                    ps.setString(3, stage);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) { attempt = rs.getInt(1); exists = true; }
                    }
                }
                if (!exists) {
                    String runKey = B3Constants.PIPELINE_DEFINITION_ID + "|" + tradeDate + "|" + stage;
                    try (PreparedStatement ps = c.prepareStatement(
                            "INSERT INTO quant_pipeline_run(run_id,pipeline_definition_id,trade_date,stage,run_key,status,attempt,current_attempt_id,run_mode,data_cutoff,triggered_by) " +
                            "VALUES(?,?,?,?,?,'PENDING',0,NULL,'NORMAL',?,?)")) {
                        ps.setString(1, runId);
                        ps.setString(2, B3Constants.PIPELINE_DEFINITION_ID);
                        ps.setString(3, tradeDate.toString());
                        ps.setString(4, stage);
                        ps.setString(5, runKey);
                        setDateTime(ps, 6, dataCutoff);
                        ps.setString(7, triggeredBy);
                        ps.executeUpdate();
                    }
                }
                int next = attempt + 1;
                String attemptId = attemptId(stage, tradeDate, next);
                try (PreparedStatement ps = c.prepareStatement(
                        "INSERT INTO quant_pipeline_run_attempt(attempt_id,run_id,attempt,status,started_at,data_cutoff,triggered_by) " +
                        "VALUES(?,?,?,'RUNNING',NOW(3),?,?)")) {
                    ps.setString(1, attemptId);
                    ps.setString(2, runId);
                    ps.setInt(3, next);
                    setDateTime(ps, 4, dataCutoff);
                    ps.setString(5, triggeredBy);
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE quant_pipeline_run SET status='RUNNING', attempt=?, current_attempt_id=?, data_cutoff=?, " +
                        "triggered_by=?, run_mode='NORMAL', updated_at=NOW(3) WHERE run_id=?")) {
                    ps.setInt(1, next);
                    ps.setString(2, attemptId);
                    setDateTime(ps, 3, dataCutoff);
                    ps.setString(4, triggeredBy);
                    ps.setString(5, runId);
                    ps.executeUpdate();
                }
                c.commit();
                return new AttemptContext(runId, attemptId, next, stage, tradeDate, dataCutoff);
            } catch (SQLException | RuntimeException e) {
                try { c.rollback(); } catch (SQLException ignored) {}
                throw e;
            }
        }
    }

    public static void finish(Connection c, AttemptContext ctx, String status, String errorCode, String errorMsg,
                              String outputSnapshotId, LocalDateTime dataCutoff, String metricsJson) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE quant_pipeline_run_attempt SET status=?, finished_at=NOW(3), data_cutoff=?, output_snapshot_id=?, " +
                "metrics_json=?, error_code=?, error_msg=? WHERE attempt_id=?")) {
            ps.setString(1, status);
            setDateTime(ps, 2, dataCutoff);
            ps.setString(3, outputSnapshotId);
            ps.setString(4, metricsJson);
            ps.setString(5, trunc(errorCode, 64));
            ps.setString(6, trunc(errorMsg, 1000));
            ps.setString(7, ctx.attemptId());
            ps.executeUpdate();
        }
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE quant_pipeline_run SET status=?, data_cutoff=?, updated_at=NOW(3) " +
                "WHERE run_id=? AND current_attempt_id=?")) {
            ps.setString(1, status);
            setDateTime(ps, 2, dataCutoff);
            ps.setString(3, ctx.runId());
            ps.setString(4, ctx.attemptId());
            ps.executeUpdate();
        }
    }

    /** 意外异常时用新短连接标记失败，不覆盖旧已成功 attempt。 */
    public static void markFailed(B3Db.Settings settings, AttemptContext ctx, String errorCode, String errorMsg) {
        try (Connection c = settings.connect()) {
            c.setAutoCommit(false);
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE quant_pipeline_run_attempt SET status='FAILED', error_code=?, error_msg=?, finished_at=NOW(3) " +
                    "WHERE attempt_id=? AND status='RUNNING'")) {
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
            System.err.println("WARN B3 markFailed failed: " + e.getMessage());
        }
    }

    public static void setDateTime(PreparedStatement ps, int index, LocalDateTime dt) throws SQLException {
        if (dt == null) ps.setNull(index, Types.VARCHAR);
        else ps.setString(index, B3Time.db(dt));
    }

    public static String trunc(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}
