package com.hakira.ledger.flink.risk.ledger;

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

/** PHASE3-03 B1 STREAM_RISK_REVIEW 运行账本（复用 stream_job_run；不改 B0 行语义）。 */
public class RiskRunLedger implements Serializable {
    private static final long serialVersionUID = 1L;
    public static final String JOB_CODE = "STREAM_RISK_REVIEW";
    public static final String DEFAULT_JOB_VERSION = "phase3-03-v1.0.0";
    private static final DateTimeFormatter RUN_TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final String jdbcUrl;
    private final String jdbcUser;
    private final String jdbcPassword;
    private final String runId;
    private final String runMode;

    RiskRunLedger(String jdbcUrl, String jdbcUser, String jdbcPassword, String runId, String runMode) {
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

    public static RiskRunLedger newRun(String runMode, String logicalRunKey, String jobVersion,
                                       String triggeredBy, String replayOfRunId) {
        return newRun(JOB_CODE, runMode, logicalRunKey, jobVersion, triggeredBy, replayOfRunId);
    }

    /** C2：带 jobCode 的重载（B2 用 STREAM_MARKET_REVIEW）；旧签名委托 JOB_CODE，B1 行为不变。 */
    public static RiskRunLedger newRun(String jobCode, String runMode, String logicalRunKey, String jobVersion,
                                       String triggeredBy, String replayOfRunId) {
        String url = System.getenv("HAKIRA_DB_URL");
        if (url == null || url.isBlank()) {
            throw new IllegalStateException("HAKIRA_DB_URL is required for stream job ledger");
        }
        String user = envOr("HAKIRA_DB_USER", "root");
        String pass = envOr("HAKIRA_DB_PASSWORD", "root");
        String jv = jobVersion == null ? DEFAULT_JOB_VERSION : jobVersion;
        if (jv.length() > 40) jv = jv.substring(0, 40);
        String tb = triggeredBy == null ? "ops" : triggeredBy;
        if (tb.length() > 64) tb = tb.substring(0, 64);
        String jc = (jobCode == null || jobCode.isBlank()) ? JOB_CODE : jobCode;
        if (jc.length() > 64) jc = jc.substring(0, 64);
        String logical = resolveLogicalRunKey(jc, logicalRunKey);
        if (logical.length() > 160) logical = logical.substring(0, 160);
        for (int tries = 0; tries < 5; tries++) {
            String runId = "SJR-" + RUN_TS.format(LocalDateTime.now(FlinkTime.SHANGHAI)) + "-"
                    + UUID.randomUUID().toString().substring(0, 4);
            try (Connection c = com.hakira.ledger.flink.risk.util.RiskJdbc.connect(url, user, pass)) {
                insertPending(c, runId, jc, jv, runMode, logical, tb, replayOfRunId);
                return new RiskRunLedger(url, user, pass, runId, runMode);
            } catch (SQLException e) {
                if (isDuplicateKey(e) && tries < 4) continue;
                throw new IllegalStateException("stream_job_run insert failed: " + e.getMessage(), e);
            }
        }
        throw new IllegalStateException("stream_job_run insert failed after retries");
    }

    /** 默认 logical_run_key：<jobCode>:LIVE（B2=STREAM_MARKET_REVIEW:LIVE）；REPLAY 必须显式传入。 */
    public static String resolveLogicalRunKey(String jobCode, String logicalRunKey) {
        String jc = (jobCode == null || jobCode.isBlank()) ? JOB_CODE : jobCode;
        return (logicalRunKey == null || logicalRunKey.isBlank()) ? jc + ":LIVE" : logicalRunKey;
    }

    /** 插入 PENDING 行并分配 attempt（同 logical_run_key 下 MAX+1）；package-private 供单测用。 */
    static void insertPending(Connection c, String runId, String jobCode, String jobVersion, String runMode,
                              String logicalRunKey, String triggeredBy, String replayOfRunId) throws SQLException {
        int attempt = nextAttempt(c, logicalRunKey);
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO stream_job_run "
                + "(run_id, job_code, job_version, run_mode, logical_run_key, attempt, status, started_at, heartbeat_at, triggered_by, replay_of_run_id) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, NOW(3), NOW(3), ?, ?)")) {
            ps.setString(1, runId);
            ps.setString(2, jobCode);
            ps.setString(3, jobVersion);
            ps.setString(4, runMode);
            ps.setString(5, logicalRunKey);
            ps.setInt(6, attempt);
            ps.setString(7, "PENDING");
            ps.setString(8, triggeredBy);
            ps.setString(9, replayOfRunId);
            ps.executeUpdate();
        }
    }

    /** attempt = MAX(attempt)+1 per logical_run_key（唯一键 uk_stream_run_attempt 兜底）。 */
    static int nextAttempt(Connection c, String logicalRunKey) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COALESCE(MAX(attempt), 0) FROM stream_job_run WHERE logical_run_key = ?")) {
            ps.setString(1, logicalRunKey);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1) + 1;
            }
        }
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

    /** 合并 metrics_json（startPolicy/freshStart/ruleCatalogVersion/replayReason 等初始与补充键）。 */
    public void mergeMetrics(String json) {
        if (json == null) return;
        exec("UPDATE stream_job_run SET metrics_json = JSON_MERGE_PATCH(COALESCE(metrics_json, JSON_OBJECT()), CAST(? AS JSON)), "
                + "heartbeat_at=NOW(3) WHERE run_id=?", json, runId);
    }

    /** JSON 路径标量自增（如 $.watermarkIdleAdvances）；路径由调用方固定构造。 */
    public void incrementMetric(String jsonPath, long delta) {
        if (delta == 0) return;
        exec("UPDATE stream_job_run SET metrics_json = JSON_SET(COALESCE(metrics_json, JSON_OBJECT()), ?, "
                        + "COALESCE(CAST(JSON_EXTRACT(COALESCE(metrics_json, JSON_OBJECT()), ?) AS SIGNED), 0) + ?), "
                        + "heartbeat_at=NOW(3) WHERE run_id=?",
                jsonPath, jsonPath, delta, runId);
    }

    public void incrementRuleHit(String ruleCode, long delta) {
        if (delta == 0) return;
        // JSON_SET 只在最后一级创建缺失 key；必须先确保父对象 $.ruleHits 存在，否则会静默 no-op。
        String member = "$.\"" + ruleCode + "\"";
        String fullPath = "$.\"ruleHits\".\"" + ruleCode + "\"";
        exec("UPDATE stream_job_run SET metrics_json = JSON_SET(COALESCE(metrics_json, JSON_OBJECT()), '$.ruleHits', "
                        + "JSON_SET(COALESCE(JSON_EXTRACT(metrics_json, '$.ruleHits'), JSON_OBJECT()), ?, "
                        + "COALESCE(CAST(JSON_EXTRACT(metrics_json, ?) AS SIGNED), 0) + ?)), heartbeat_at=NOW(3) WHERE run_id=?",
                member, fullPath, delta, runId);
    }

    public void finishSuccess() { finish("SUCCESS", null, null); }

    public void finishFailed(String errorCode, String errorMsg) { finish("FAILED", errorCode, errorMsg); }

    public void finishCancelled(String errorMsg) { finish("CANCELLED", "JOB_CANCELLED", errorMsg); }

    /** 只从 PENDING/RUNNING 写终态；已终态的行不动。 */
    public void finish(String status, String errorCode, String errorMsg) {
        String msg = errorMsg == null ? null : (errorMsg.length() > 1000 ? errorMsg.substring(0, 1000) : errorMsg);
        exec("UPDATE stream_job_run SET status=?, finished_at=NOW(3), error_code=?, error_msg=? "
                        + "WHERE run_id=? AND status IN (?, ?)",
                status, errorCode, msg, runId, "PENDING", "RUNNING");
    }

    private void exec(String sql, Object... args) {
        try (Connection c = com.hakira.ledger.flink.risk.util.RiskJdbc.connect(jdbcUrl, jdbcUser, jdbcPassword);
             PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException("stream_job_run ledger update failed: " + e.getMessage(), e);
        }
    }

    /** 只吸收 MySQL duplicate-key（1062）；其它 SQLState 23 约束错误不得当幂等。 */
    public static boolean isDuplicateKey(SQLException e) {
        if (e == null) return false;
        return e.getErrorCode() == 1062;
    }

    /**
     * LIVE reconcile（risk-reconcile-runs）对 Flink REST 状态的终态映射（与脚本同口径）：
     * FINISHED→SUCCESS / FAILED→FAILED(FLINK_JOB_FAILED) / CANCELED→CANCELLED(JOB_CANCELLED)；
     * 其余（REST 不可达或查无此 job）且心跳超时 → FAILED(HEARTBEAT_TIMEOUT)。
     * @return {status, errorCode} 或 null（保持 RUNNING/PENDING）
     */
    public static String[] reconcileMapping(String restStatus, boolean heartbeatStale) {
        if ("FINISHED".equals(restStatus)) return new String[]{"SUCCESS", null};
        if ("FAILED".equals(restStatus)) return new String[]{"FAILED", "FLINK_JOB_FAILED"};
        if ("CANCELED".equals(restStatus)) return new String[]{"CANCELLED", "JOB_CANCELLED"};
        if (heartbeatStale) return new String[]{"FAILED", "HEARTBEAT_TIMEOUT"};
        return null;
    }
}
