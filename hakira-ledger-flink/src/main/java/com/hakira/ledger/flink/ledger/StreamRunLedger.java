package com.hakira.ledger.flink.ledger;

import com.hakira.ledger.flink.job.FlinkTime;

import java.io.Serializable;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/** PHASE3-02 B0 stream_job_run 运行账本（每次提交/重试一行）。 */
public class StreamRunLedger implements Serializable {
    private static final long serialVersionUID = 1L;
    public static final String JOB_CODE = "STREAM_INGEST_NORMALIZE";
    private static final DateTimeFormatter RUN_TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final String jdbcUrl;
    private final String jdbcUser;
    private final String jdbcPassword;
    private final String runId;
    private final String runMode;

    private StreamRunLedger(String jdbcUrl, String jdbcUser, String jdbcPassword, String runId, String runMode) {
        this.jdbcUrl = jdbcUrl;
        this.jdbcUser = jdbcUser;
        this.jdbcPassword = jdbcPassword;
        this.runId = runId;
        this.runMode = runMode;
    }

    public String getJdbcUrl() { return jdbcUrl; }
    public String getJdbcUser() { return jdbcUser; }
    public String getJdbcPassword() { return jdbcPassword; }
    public String getRunId() { return runId; }
    public String getRunMode() { return runMode; }

    public static StreamRunLedger newRun(String runMode, String logicalRunKey, String jobVersion,
                                         String triggeredBy, String replayOfRunId) {
        String url = System.getenv("HAKIRA_DB_URL");
        if (url == null || url.isBlank()) {
            throw new IllegalStateException("HAKIRA_DB_URL is required for stream job ledger");
        }
        String user = envOr("HAKIRA_DB_USER", "root");
        String pass = envOr("HAKIRA_DB_PASSWORD", "root");
        String jv = jobVersion == null ? "phase3-02" : jobVersion;
        String tb = triggeredBy == null ? "ops" : triggeredBy;
        if (jv.length() > 40) jv = jv.substring(0, 40);
        if (tb.length() > 64) tb = tb.substring(0, 64);
        String logical = logicalRunKey == null ? "STREAM_INGEST_NORMALIZE:LIVE" : logicalRunKey;
        if (logical.length() > 160) logical = logical.substring(0, 160);
        for (int tries = 0; tries < 5; tries++) {
            String runId = "SJR-" + RUN_TS.format(LocalDateTime.now(FlinkTime.SHANGHAI)) + "-" + UUID.randomUUID().toString().substring(0, 4);
            try (Connection c = DriverManager.getConnection(url, user, pass)) {
                int attempt;
                try (PreparedStatement ps = c.prepareStatement("SELECT COALESCE(MAX(attempt), 0) FROM stream_job_run WHERE logical_run_key = ?")) {
                    ps.setString(1, logical);
                    try (ResultSet rs = ps.executeQuery()) { rs.next(); attempt = rs.getInt(1) + 1; }
                }
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO stream_job_run "
                        + "(run_id, job_code, job_version, run_mode, logical_run_key, attempt, status, started_at, heartbeat_at, triggered_by, replay_of_run_id) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, NOW(3), NOW(3), ?, ?)")) {
                    ps.setString(1, runId);
                    ps.setString(2, JOB_CODE);
                    ps.setString(3, jv);
                    ps.setString(4, runMode);
                    ps.setString(5, logical);
                    ps.setInt(6, attempt);
                    ps.setString(7, "PENDING");
                    ps.setString(8, tb);
                    ps.setString(9, replayOfRunId);
                    ps.executeUpdate();
                }
                return new StreamRunLedger(url, user, pass, runId, runMode);
            } catch (SQLException e) {
                if (isDuplicateKey(e) && tries < 4) continue;
                throw new IllegalStateException("stream_job_run insert failed: " + e.getMessage(), e);
            }
        }
        throw new IllegalStateException("stream_job_run insert failed after retries");
    }

    private static String envOr(String key, String def) {
        String v = System.getenv(key);
        return v == null || v.isBlank() ? def : v;
    }

    public void markRunning(String flinkJobId, String inputFromJson, String inputToJson, String committedJson) {
        exec("UPDATE stream_job_run SET status=?, flink_job_id=?, input_from_offsets=?, input_to_offsets=?, "
                + "committed_offsets=?, started_at=NOW(3), heartbeat_at=NOW(3) WHERE run_id=?",
                "RUNNING", flinkJobId, inputFromJson, inputToJson, committedJson, runId);
    }

    /** input/output/duplicate/late/dlq 为本次增量。 */
    public void addCounts(long input, long output, long duplicate, long late, long dlq) {
        if (input == 0 && output == 0 && duplicate == 0 && late == 0 && dlq == 0) return;
        exec("UPDATE stream_job_run SET input_count=input_count+?, output_count=output_count+?, "
                        + "duplicate_count=duplicate_count+?, late_count=late_count+?, dlq_count=dlq_count+?, "
                        + "heartbeat_at=NOW(3) WHERE run_id=?",
                input, output, duplicate, late, dlq, runId);
    }

    public void heartbeat() {
        exec("UPDATE stream_job_run SET heartbeat_at=NOW(3) WHERE run_id=? AND status=?", runId, "RUNNING");
    }

    public void updateWatermark(long epochMs) {
        exec("UPDATE stream_job_run SET watermark_at=? WHERE run_id=?", FlinkTime.formatEpochMs(epochMs), runId);
    }

    public void checkpoint(long checkpointNo, Long watermarkEpochMs) {
        if (watermarkEpochMs == null) {
            exec("UPDATE stream_job_run SET checkpoint_no=?, checkpoint_at=NOW(3), heartbeat_at=NOW(3) WHERE run_id=?",
                    checkpointNo, runId);
        } else {
            exec("UPDATE stream_job_run SET checkpoint_no=?, checkpoint_at=NOW(3), heartbeat_at=NOW(3), watermark_at=? WHERE run_id=?",
                    checkpointNo, FlinkTime.formatEpochMs(watermarkEpochMs), runId);
        }
    }

    public void finishSuccess() {
        finish("SUCCESS", null, null);
    }

    public void finishFailed(String errorCode, String errorMsg) {
        finish("FAILED", errorCode, errorMsg);
    }

    public void finishCancelled(String errorMsg) {
        finish("CANCELLED", "JOB_CANCELLED", errorMsg);
    }

    /** 只从 PENDING/RUNNING 写终态；已终态的行不动。 */
    public void finish(String status, String errorCode, String errorMsg) {
        String msg = errorMsg == null ? null : (errorMsg.length() > 1000 ? errorMsg.substring(0, 1000) : errorMsg);
        exec("UPDATE stream_job_run SET status=?, finished_at=NOW(3), error_code=?, error_msg=? "
                + "WHERE run_id=? AND status IN (?, ?)",
                status, errorCode, msg, runId, "PENDING", "RUNNING");
    }

    private void exec(String sql, Object... args) {
        try (Connection c = DriverManager.getConnection(jdbcUrl, jdbcUser, jdbcPassword);
             PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("stream_job_run ledger update failed: " + e.getMessage(), e);
        }
    }

    public static boolean isDuplicateKey(SQLException e) {
        if (e == null) return false;
        String state = e.getSQLState();
        return e.getErrorCode() == 1062 || (state != null && state.startsWith("23"));
    }
}
