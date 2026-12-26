package com.hakira.ledger.spark.job;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * PHASE3-02 B0 Spark 日终骨架 DAILY_STREAM_CLOSE（one-shot local[2]）：
 * 读 stream_event_record 的 (trade_date=T, visible_at<=asOf) 切片 → 不可变快照 + 质量 + 血缘 + quant_pipeline_run。
 */
public class DailyStreamCloseJob {
    static final String PIPELINE_DEFINITION_ID = "P3_B0_DAILY_CLOSE";
    static final String STAGE = "STREAM_DAILY_CLOSE";
    static final String DATASET = "STREAM_EVENT_DAILY";
    static final String JOB_CODE = "DAILY_STREAM_CLOSE";
    static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    static final DateTimeFormatter DB_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    static final DateTimeFormatter YMD = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static void main(String[] args) {
        int code;
        try {
            code = run(args);
        } catch (Throwable t) {
            System.err.println("DAILY_STREAM_CLOSE failed: " + t);
            t.printStackTrace(System.err);
            code = 1;
        }
        if (code != 0) System.exit(code);
    }

    public static int run(String[] args) throws Exception {
        DailyStreamCloseOptions o = DailyStreamCloseOptions.parse(args);
        String url = System.getenv("HAKIRA_DB_URL");
        if (url == null || url.isBlank()) throw new IllegalStateException("HAKIRA_DB_URL is required");
        String user = envOr("HAKIRA_DB_USER", "root");
        String pass = envOr("HAKIRA_DB_PASSWORD", "root");
        String asOfDb = DB_FMT.format(o.asOf);
        long t0 = System.currentTimeMillis();

        try (Connection conn = DriverManager.getConnection(url, user, pass)) {
            conn.setAutoCommit(true);
            AttemptCtx ctx = beginAttempt(conn, o, asOfDb);
            Integer isOpen = calendarIsOpen(conn, o.tradeDate);
            if (isOpen == null) {
                finishAttempt(conn, ctx, "FAILED", "CALENDAR_MISSING", "market_calendar has no row for " + o.tradeDate, null, null);
                return 1;
            }
            if (isOpen == 0) {
                finishAttempt(conn, ctx, "SKIPPED", "NON_TRADING_DAY", "not a trading day: " + o.tradeDate, null, "{\"reason\":\"NON_TRADING_DAY\"}");
                return 0;
            }

            SparkSession spark = null;
            boolean finished = false;
            try {
                spark = SparkSession.builder().appName("DAILY_STREAM_CLOSE " + o.tradeDate)
                        .config("spark.sql.session.timeZone", "Asia/Shanghai")
                        .config("spark.ui.enabled", "false").getOrCreate();

                String sliceSql = "(SELECT event_id, raw_payload_hash, late_arrival FROM stream_event_record "
                        + "WHERE trade_date = '" + o.tradeDate + "' AND visible_at <= '" + asOfDb + "') AS t";
                Dataset<Row> events = spark.read().format("jdbc")
                        .option("url", url).option("user", user).option("password", pass)
                        .option("driver", "com.mysql.cj.jdbc.Driver")
                        .option("dbtable", sliceSql)
                        .load().select("event_id", "raw_payload_hash", "late_arrival");
                long rowCount = events.count();
                long lateCount = events.filter("late_arrival = 1").count();
                List<Row> collected = events.select("event_id", "raw_payload_hash").collectAsList();
                List<String[]> pairs = new ArrayList<>();
                for (Row r : collected) pairs.add(new String[]{r.getString(0), r.getString(1)});
                String checksum = EventChecksum.compute(pairs);

                long dlqOpen = dlqOpenCount(conn, o, asOfDb);
                Snapshot existing = findSnapshot(conn, o, asOfDb);
                boolean existingPublished = existing != null && "PUBLISHED".equals(existing.status);
                LocalDateTime now = LocalDateTime.now(SHANGHAI);
                List<DailyQualityRules.QualityResult> qs = DailyQualityRules.evaluate(rowCount, lateCount, dlqOpen,
                        existingPublished, existing == null ? null : existing.checksum, checksum,
                        o.asOf, o.tradeDate, now);
                String overall = DailyQualityRules.overall(qs);
                boolean checksumMismatch = existingPublished && existing.checksum != null && !existing.checksum.equals(checksum);
                boolean blocked = existing != null && "FAILED".equals(existing.status);
                String snapshotId = null;
                boolean snapshotReused = false;

                if (existing == null) {
                    String newId = "SNP-" + DATASET + "-" + YMD.format(o.tradeDate) + "-"
                            + o.asOf.atZone(SHANGHAI).toInstant().toEpochMilli();
                    if (newId.length() > 48) newId = newId.substring(0, 48);
                    String snapStatus = "FAIL".equals(overall) ? "FAILED" : "PUBLISHED";
                    Map<String, Object> refs = new LinkedHashMap<>();
                    refs.put("table", "stream_event_record");
                    refs.put("tradeDate", o.tradeDate.toString());
                    refs.put("visibleAtLte", asOfDb);
                    insertSnapshot(conn, newId, o, asOfDb, toJson(refs), rowCount, checksum, overall, snapStatus, ctx.runId);
                    snapshotId = newId;
                } else if (existingPublished && checksum.equals(existing.checksum)) {
                    snapshotId = existing.id;
                    snapshotReused = true;
                }

                upsertQuality(conn, ctx.runId, o, asOfDb, qs);
                if (snapshotId != null) insertLineage(conn, ctx.runId, snapshotId, o.tradeDate.toString());

                String finalStatus;
                String errorCode = null;
                String errorMsg = null;
                if (blocked) {
                    finalStatus = "FAILED";
                    errorCode = "SNAPSHOT_ASOF_FAILED";
                    errorMsg = "existing data_snapshot for same as_of has status=FAILED; use a new asOf";
                } else if ("FAIL".equals(overall) || checksumMismatch) {
                    finalStatus = "FAILED";
                    errorCode = "QUALITY_GATE_FAILED";
                    errorMsg = "quality gate FAIL (overall=" + overall + ")";
                } else {
                    finalStatus = "SUCCESS";
                }

                Map<String, Object> metrics = new LinkedHashMap<>();
                metrics.put("rowCount", rowCount);
                metrics.put("checksum", checksum);
                metrics.put("dlqOpen", dlqOpen);
                metrics.put("lateCount", lateCount);
                metrics.put("durationMs", System.currentTimeMillis() - t0);
                metrics.put("snapshotReused", snapshotReused);
                metrics.put("overall", overall);
                finishAttempt(conn, ctx, finalStatus, errorCode, errorMsg, snapshotId, toJson(metrics));
                finished = true;
                return "SUCCESS".equals(finalStatus) ? 0 : 1;
            } catch (Throwable t) {
                if (!finished) {
                    String msg = t.getClass().getName() + ": " + t.getMessage();
                    if (msg.length() > 900) msg = msg.substring(0, 900);
                    try {
                        finishAttempt(conn, ctx, "FAILED", "SPARK_JOB_FAILED", msg, null, null);
                    } catch (Exception e) {
                        System.err.println("failed to mark attempt FAILED: " + e);
                    }
                }
                System.err.println("DAILY_STREAM_CLOSE processing failed: " + t);
                t.printStackTrace(System.err);
                return 1;
            } finally {
                if (spark != null) {
                    try { spark.stop(); } catch (Exception ignored) { }
                }
            }
        }
    }

    static class AttemptCtx {
        final String runId;
        final String attemptId;
        AttemptCtx(String runId, String attemptId) {
            this.runId = runId;
            this.attemptId = attemptId;
        }
    }

    static class Snapshot {
        String id;
        String status;
        String checksum;
    }

    static AttemptCtx beginAttempt(Connection conn, DailyStreamCloseOptions o, String asOfDb) throws SQLException {
        boolean prevAuto = conn.getAutoCommit();
        conn.setAutoCommit(false);
        try {
            String runId = null;
            int cur = 0;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT run_id, attempt FROM quant_pipeline_run WHERE pipeline_definition_id=? AND trade_date=? AND stage=? FOR UPDATE")) {
                ps.setString(1, PIPELINE_DEFINITION_ID);
                ps.setString(2, o.tradeDate.toString());
                ps.setString(3, STAGE);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        runId = rs.getString(1);
                        cur = rs.getInt(2);
                    }
                }
            }
            if (runId == null) {
                runId = "QPR-" + YMD.format(o.tradeDate) + "-STREAM_DAILY_CLOSE";
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO quant_pipeline_run (run_id, pipeline_definition_id, trade_date, stage, run_key, status, attempt, run_mode, triggered_by) "
                                + "VALUES (?,?,?,?,?,?,?,?,?)")) {
                    ps.setString(1, runId);
                    ps.setString(2, PIPELINE_DEFINITION_ID);
                    ps.setString(3, o.tradeDate.toString());
                    ps.setString(4, STAGE);
                    ps.setString(5, PIPELINE_DEFINITION_ID + "|" + o.tradeDate + "|" + STAGE);
                    ps.setString(6, "PENDING");
                    ps.setInt(7, 0);
                    ps.setString(8, o.runMode);
                    ps.setString(9, o.triggeredBy);
                    ps.executeUpdate();
                }
            }
            int attempt = cur + 1;
            String attemptId = "QPA-" + runId.substring(4) + "-" + String.format("%04d", attempt);
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO quant_pipeline_run_attempt (attempt_id, run_id, attempt, status, started_at, data_cutoff, triggered_by) "
                            + "VALUES (?,?,?,?,NOW(3),?,?)")) {
                ps.setString(1, attemptId);
                ps.setString(2, runId);
                ps.setInt(3, attempt);
                ps.setString(4, "RUNNING");
                ps.setString(5, asOfDb);
                ps.setString(6, o.triggeredBy);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE quant_pipeline_run SET status=?, attempt=?, current_attempt_id=?, data_cutoff=?, triggered_by=?, run_mode=?, updated_at=NOW(3) WHERE run_id=?")) {
                ps.setString(1, "RUNNING");
                ps.setInt(2, attempt);
                ps.setString(3, attemptId);
                ps.setString(4, asOfDb);
                ps.setString(5, o.triggeredBy);
                ps.setString(6, o.runMode);
                ps.setString(7, runId);
                ps.executeUpdate();
            }
            conn.commit();
            return new AttemptCtx(runId, attemptId);
        } catch (SQLException e) {
            try { conn.rollback(); } catch (Exception ignored) { }
            throw e;
        } finally {
            try { conn.setAutoCommit(prevAuto); } catch (Exception ignored) { }
        }
    }

    static void finishAttempt(Connection conn, AttemptCtx ctx, String status, String errorCode, String errorMsg,
                               String snapshotId, String metricsJson) throws SQLException {
        String msg = errorMsg == null ? null : (errorMsg.length() > 1000 ? errorMsg.substring(0, 1000) : errorMsg);
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE quant_pipeline_run_attempt SET status=?, finished_at=NOW(3), output_snapshot_id=?, metrics_json=?, error_code=?, error_msg=? WHERE attempt_id=?")) {
            ps.setString(1, status);
            ps.setString(2, snapshotId);
            ps.setString(3, metricsJson);
            ps.setString(4, errorCode);
            ps.setString(5, msg);
            ps.setString(6, ctx.attemptId);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE quant_pipeline_run SET status=?, updated_at=NOW(3) WHERE run_id=?")) {
            ps.setString(1, status);
            ps.setString(2, ctx.runId);
            ps.executeUpdate();
        }
    }

    static Integer calendarIsOpen(Connection conn, java.time.LocalDate tradeDate) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT is_open FROM market_calendar WHERE trade_date=?")) {
            ps.setString(1, tradeDate.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                return rs.getInt(1);
            }
        }
    }

    static long dlqOpenCount(Connection conn, DailyStreamCloseOptions o, String asOfDb) throws SQLException {
        String sql = "SELECT COUNT(*) FROM stream_dlq_event WHERE first_seen_at >= ? AND first_seen_at < ? "
                + "AND first_seen_at <= ? AND (resolved_at IS NULL OR resolved_at > ?)";
        LocalDateTime start = o.tradeDate.atStartOfDay();
        LocalDateTime end = start.plusDays(1);
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, DB_FMT.format(start));
            ps.setString(2, DB_FMT.format(end));
            ps.setString(3, asOfDb);
            ps.setString(4, asOfDb);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    static Snapshot findSnapshot(Connection conn, DailyStreamCloseOptions o, String asOfDb) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT snapshot_id, status, checksum FROM data_snapshot WHERE snapshot_type=? AND target_date=? AND as_of=?")) {
            ps.setString(1, DATASET);
            ps.setString(2, o.tradeDate.toString());
            ps.setString(3, asOfDb);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                Snapshot s = new Snapshot();
                s.id = rs.getString(1);
                s.status = rs.getString(2);
                s.checksum = rs.getString(3);
                return s;
            }
        }
    }

    static void insertSnapshot(Connection conn, String snapshotId, DailyStreamCloseOptions o, String asOfDb,
                               String sourceRefsJson, long rowCount, String checksum, String qualityStatus,
                               String status, String runId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO data_snapshot (snapshot_id, snapshot_type, target_date, as_of, source_refs_json, row_count, checksum, quality_status, status, run_id, created_by) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?)")) {
            ps.setString(1, snapshotId);
            ps.setString(2, DATASET);
            ps.setString(3, o.tradeDate.toString());
            ps.setString(4, asOfDb);
            ps.setString(5, sourceRefsJson);
            ps.setLong(6, rowCount);
            ps.setString(7, checksum);
            ps.setString(8, qualityStatus);
            ps.setString(9, status);
            ps.setString(10, runId);
            ps.setString(11, o.triggeredBy);
            ps.executeUpdate();
        }
    }

    static void upsertQuality(Connection conn, String runId, DailyStreamCloseOptions o, String asOfDb,
                              List<DailyQualityRules.QualityResult> qs) throws SQLException {
        String sql = "INSERT INTO data_quality_result (scope, dataset, target_date, rule_code, severity, status, checked_count, failed_count, detail, run_id, as_of) "
                + "VALUES (?,?,?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE severity=VALUES(severity), status=VALUES(status), "
                + "checked_count=VALUES(checked_count), failed_count=VALUES(failed_count), detail=VALUES(detail), as_of=VALUES(as_of)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (DailyQualityRules.QualityResult q : qs) {
                ps.setString(1, "BATCH");
                ps.setString(2, DATASET);
                ps.setString(3, o.tradeDate.toString());
                ps.setString(4, q.ruleCode);
                ps.setString(5, q.severity);
                ps.setString(6, q.status);
                ps.setLong(7, q.checkedCount);
                ps.setLong(8, q.failedCount);
                ps.setString(9, q.detail != null && q.detail.length() > 1000 ? q.detail.substring(0, 1000) : q.detail);
                ps.setString(10, runId);
                ps.setString(11, asOfDb);
                ps.executeUpdate();
            }
        }
    }

    static void insertLineage(Connection conn, String runId, String snapshotId, String tradeDate) throws SQLException {
        String sql = "INSERT IGNORE INTO data_lineage (target_type, target_id, source_type, source_id, relation, job_code, run_id) VALUES (?,?,?,?,?,?,?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, "SNAPSHOT"); ps.setString(2, snapshotId); ps.setString(3, "RUN"); ps.setString(4, runId);
            ps.setString(5, "DERIVED_FROM"); ps.setString(6, JOB_CODE); ps.setString(7, runId); ps.executeUpdate();
            ps.setString(1, "SNAPSHOT"); ps.setString(2, snapshotId); ps.setString(3, "STREAM_EVENT_RECORD");
            ps.setString(4, DATASET + ":" + tradeDate); ps.setString(5, "AGGREGATES"); ps.setString(6, JOB_CODE);
            ps.setString(7, runId); ps.executeUpdate();
            ps.setString(1, "QUALITY"); ps.setString(2, DATASET + ":" + tradeDate); ps.setString(3, "SNAPSHOT");
            ps.setString(4, snapshotId); ps.setString(5, "CHECKS"); ps.setString(6, JOB_CODE);
            ps.setString(7, runId); ps.executeUpdate();
        }
    }

    static String toJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("json serialization failed: " + e.getMessage(), e);
        }
    }

    private static String envOr(String key, String def) {
        String v = System.getenv(key);
        return v == null || v.isBlank() ? def : v;
    }
}
