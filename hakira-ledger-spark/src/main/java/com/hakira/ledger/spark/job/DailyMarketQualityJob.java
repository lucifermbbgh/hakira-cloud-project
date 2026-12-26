package com.hakira.ledger.spark.job;

import com.hakira.ledger.spark.b3.B3CalendarGuard;
import com.hakira.ledger.spark.b3.B3Constants;
import com.hakira.ledger.spark.b3.B3Db;
import com.hakira.ledger.spark.b3.B3Json;
import com.hakira.ledger.spark.b3.B3Lock;
import com.hakira.ledger.spark.b3.B3Options;
import com.hakira.ledger.spark.b3.B3RunLedger;
import com.hakira.ledger.spark.b3.B3Time;
import com.hakira.ledger.spark.b3.MarketDailySelector;
import com.hakira.ledger.spark.b3.MarketQualityFacts;
import com.hakira.ledger.spark.b3.MarketQualityResult;
import com.hakira.ledger.spark.b3.MarketQualityRules;
import com.hakira.ledger.spark.b3.MarketQuoteRow;
import com.hakira.ledger.spark.b3.MarketSourceState;
import org.apache.spark.sql.Dataset;
import org.apache.spark.sql.Row;
import org.apache.spark.sql.SparkSession;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** PHASE3-05 B3-lite 行情日终质量 + MARKET_QUOTE_DAILY 快照（关注域 POC；as-of 切片；checksum v2）。 */
public class DailyMarketQualityJob {
    public static void main(String[] args) {
        int code;
        try {
            code = run(args);
        } catch (IllegalArgumentException e) {
            System.err.println("INVALID_ARGUMENT: " + e.getMessage());
            code = 2;
        } catch (Throwable t) {
            System.err.println("DAILY_MARKET_QUALITY failed: " + t);
            t.printStackTrace(System.err);
            code = 1;
        }
        if (code != 0) System.exit(code);
    }

    private record Existing(String snapshotId, String status, String checksum, Map<String, Object> sourceRefs) {}

    public static int run(String[] args) throws Exception {
        B3Options.MarketOptions o = B3Options.parseMarket(args);
        B3Db.Settings db = B3Db.fromEnv();
        LocalDate tradeDate = o.tradeDate();
        String triggeredBy = o.triggeredBy();

        try (B3Lock lock = new B3Lock(db, B3Lock.nameFor(tradeDate))) {
            if (!lock.acquire()) {
                System.out.println("LOCK_BUSY " + lock.name());
                return 3;
            }
            LocalDateTime nowAt = B3Time.now();
            LocalDateTime asOf = o.asOf() != null ? o.asOf() : nowAt;
            B3RunLedger.AttemptContext ctx = B3RunLedger.begin(db, B3Constants.STAGE_MARKET_QUALITY,
                    tradeDate, asOf, triggeredBy);
            boolean terminal = false;
            try {
                if (!lock.verifyOwner()) throw new IllegalStateException("B3 lock owner lost");

                B3CalendarGuard.Result guard;
                try (Connection c = db.connect()) { guard = B3CalendarGuard.check(c, tradeDate, B3Time.today()); }
                if (guard.isSkipped() || guard.isFailed()) {
                    String status = guard.isSkipped() ? B3Constants.STATUS_SKIPPED : B3Constants.STATUS_FAILED;
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("engineVersion", B3Constants.ENGINE_VERSION);
                    m.put("asOf", B3Time.iso(asOf));
                    m.put("reason", guard.errorCode());
                    finishAttempt(db, ctx, status, guard.errorCode(), guard.message(), null, asOf, B3Json.write(m));
                    terminal = true;
                    System.out.println("DAILY_MARKET_QUALITY " + status + " tradeDate=" + tradeDate
                            + " attemptId=" + ctx.attemptId() + " reason=" + guard.errorCode());
                    return guard.isSkipped() ? 0 : 1;
                }

                List<String> scopeCodes;
                try (Connection c = db.connect()) { scopeCodes = loadScope(c); }
                if (scopeCodes.isEmpty()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("engineVersion", B3Constants.ENGINE_VERSION);
                    m.put("asOf", B3Time.iso(asOf));
                    m.put("reason", B3Constants.ERROR_WATCH_SCOPE_EMPTY);
                    finishAttempt(db, ctx, B3Constants.STATUS_SKIPPED, B3Constants.ERROR_WATCH_SCOPE_EMPTY,
                            "watch scope is empty", null, asOf, B3Json.write(m));
                    terminal = true;
                    System.out.println("DAILY_MARKET_QUALITY SKIPPED tradeDate=" + tradeDate
                            + " attemptId=" + ctx.attemptId() + " reason=" + B3Constants.ERROR_WATCH_SCOPE_EMPTY);
                    return 0;
                }

                LocalDateTime scopeCapturedAt = B3Time.now();
                long t0 = System.currentTimeMillis();
                SparkSession spark = null;
                try {
                    spark = SparkSession.builder().appName("DAILY_MARKET_QUALITY " + tradeDate)
                            .config("spark.sql.session.timeZone", "Asia/Shanghai")
                            .config("spark.ui.enabled", "false").getOrCreate();
                    List<MarketQuoteRow> all = loadSlice(spark, db, tradeDate, asOf);
                    List<MarketQuoteRow> slice = MarketDailySelector.inScope(all, scopeCodes);
                    List<MarketQuoteRow> selected = MarketDailySelector.selectLatest(slice);
                    List<String> missing = MarketDailySelector.missingCodes(scopeCodes, selected);
                    String checksum = MarketDailySelector.checksum(tradeDate, asOf, scopeCodes, missing, selected);
                    Map<String, Object> refs = MarketDailySelector.sourceRefs(tradeDate, asOf, scopeCapturedAt, scopeCodes, missing);

                    Existing existing;
                    MarketSourceState sourceState;
                    try (Connection c = db.connect()) {
                        existing = loadExisting(c, tradeDate, asOf);
                        sourceState = loadSourceState(c);
                    }
                    boolean existingPublished = existing != null && "PUBLISHED".equals(existing.status());
                    boolean metadataMatches = existingPublished
                            && MarketDailySelector.metadataMatches(existing.sourceRefs(), scopeCodes, missing);
                    MarketQualityFacts facts = new MarketQualityFacts(tradeDate, asOf, nowAt, scopeCodes.size(),
                            slice, selected, missing, existingPublished, metadataMatches,
                            existing == null ? null : existing.checksum(), checksum, sourceState);
                    List<MarketQualityResult> quality = MarketQualityRules.evaluate(facts);
                    String overall = MarketQualityRules.overall(quality);

                    boolean newSnapshot = false;
                    boolean reused = false;
                    boolean usableSnapshot = false;
                    String snapshotId = null;
                    String attemptStatus;
                    String errorCode = null;
                    String errorMsg = null;

                    if (existing != null && "FAILED".equals(existing.status())) {
                        attemptStatus = B3Constants.STATUS_FAILED;
                        errorCode = B3Constants.ERROR_SNAPSHOT_ASOF_FAILED;
                        errorMsg = "existing snapshot FAILED at this as_of; use a new asOf";
                    } else if (existingPublished && !metadataMatches) {
                        attemptStatus = B3Constants.STATUS_FAILED;
                        errorCode = B3Constants.ERROR_SNAPSHOT_SCOPE_CHANGED;
                        errorMsg = "watch scope/missing metadata changed for same as_of; use a new asOf";
                    } else if (existingPublished && metadataMatches && checksum.equals(existing.checksum())) {
                        snapshotId = existing.snapshotId();
                        reused = true; usableSnapshot = true;
                        if ("FAIL".equals(overall)) {
                            attemptStatus = B3Constants.STATUS_FAILED;
                            errorCode = B3Constants.ERROR_QUALITY_GATE_FAILED;
                            errorMsg = "quality overall FAIL on reused snapshot";
                        } else {
                            attemptStatus = B3Constants.STATUS_SUCCESS;
                        }
                    } else if (existingPublished && metadataMatches) {
                        attemptStatus = B3Constants.STATUS_FAILED;
                        errorCode = B3Constants.ERROR_QUALITY_GATE_FAILED;
                        errorMsg = "SNAPSHOT_CHECKSUM_MISMATCH existing=" + existing.checksum() + " current=" + checksum;
                    } else if (existing == null) {
                        snapshotId = MarketDailySelector.snapshotId(tradeDate, asOf);
                        newSnapshot = true; usableSnapshot = true;
                        if ("FAIL".equals(overall)) {
                            attemptStatus = B3Constants.STATUS_FAILED;
                            errorCode = B3Constants.ERROR_QUALITY_GATE_FAILED;
                            errorMsg = "quality overall FAIL";
                        } else {
                            attemptStatus = B3Constants.STATUS_SUCCESS;
                        }
                    } else {
                        attemptStatus = B3Constants.STATUS_FAILED;
                        errorCode = B3Constants.ERROR_SNAPSHOT_ASOF_FAILED;
                        errorMsg = "existing snapshot has unsupported status=" + existing.status();
                    }

                    List<Map<String, Object>> rules = new ArrayList<>();
                    for (MarketQualityResult r : quality) rules.add(r.toMap());
                    List<String> missingMetric = missing.size() > 100 ? new ArrayList<>(missing.subList(0, 100)) : new ArrayList<>(missing);
                    Map<String, Object> metrics = new LinkedHashMap<>();
                    metrics.put("engineVersion", B3Constants.ENGINE_VERSION);
                    metrics.put("asOf", B3Time.iso(asOf));
                    metrics.put("nowAt", B3Time.iso(nowAt));
                    metrics.put("scopeCapturedAt", B3Time.iso(scopeCapturedAt));
                    metrics.put("scopeCount", scopeCodes.size());
                    metrics.put("sliceRowCount", slice.size());
                    metrics.put("selectedRowCount", selected.size());
                    metrics.put("missingCount", missing.size());
                    metrics.put("missingCodes", missingMetric);
                    metrics.put("qualityOverall", overall);
                    metrics.put("coverageScope", "WATCH_UNIVERSE");
                    metrics.put("notFullMarket", true);
                    metrics.put("isPoc", true);
                    metrics.put("rules", rules);
                    metrics.put("snapshotId", snapshotId);
                    metrics.put("snapshotReused", reused);
                    metrics.put("checksum", checksum);
                    metrics.put("durationMs", System.currentTimeMillis() - t0);
                    String metricsJson = B3Json.write(metrics);

                    try (Connection c = db.connect()) {
                        c.setAutoCommit(false);
                        try {
                            if (!lock.verifyOwner()) throw new IllegalStateException("B3 lock owner lost before write");
                            upsertQuality(c, ctx, tradeDate, asOf, quality);
                            if (newSnapshot) {
                                String snapStatus = "FAIL".equals(overall) ? "FAILED" : "PUBLISHED";
                                insertSnapshot(c, snapshotId, tradeDate, asOf, refs, selected.size(), checksum,
                                        overall, snapStatus, ctx.runId(), triggeredBy);
                                insertItems(c, snapshotId, tradeDate, selected);
                                writeLineage(c, ctx, snapshotId, tradeDate, asOf);
                            } else if (reused || usableSnapshot) {
                                writeLineage(c, ctx, snapshotId, tradeDate, asOf);
                            }
                            B3RunLedger.finish(c, ctx, attemptStatus, errorCode, errorMsg, snapshotId,
                                    asOf, metricsJson);
                            c.commit();
                        } catch (Exception e) {
                            try { c.rollback(); } catch (SQLException ignored) {}
                            throw e;
                        }
                    }
                    terminal = true;
                    System.out.println("DAILY_MARKET_QUALITY " + attemptStatus + " tradeDate=" + tradeDate
                            + " attemptId=" + ctx.attemptId() + " overall=" + overall
                            + " snapshotId=" + snapshotId + " reused=" + reused
                            + " errorCode=" + errorCode);
                    return B3Constants.STATUS_SUCCESS.equals(attemptStatus) ? 0 : 1;
                } finally {
                    if (spark != null) { try { spark.stop(); } catch (Exception ignored) {} }
                }
            } catch (Throwable t) {
                if (!terminal) B3RunLedger.markFailed(db, ctx, B3Constants.ERROR_SPARK_JOB_FAILED, String.valueOf(t));
                System.err.println("DAILY_MARKET_QUALITY FAILED tradeDate=" + tradeDate + " attemptId=" + ctx.attemptId() + ": " + t);
                t.printStackTrace(System.err);
                return 1;
            }
        }
    }

    private static List<String> loadScope(Connection c) throws SQLException {
        List<String> out = new ArrayList<>();
        String sql = "SELECT DISTINCT code FROM (" +
                "SELECT code FROM trade_position WHERE qty_total > 0 UNION SELECT code FROM market_watch_item WHERE enabled=1" +
                ") u ORDER BY code";
        try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) out.add(rs.getString(1));
        }
        return out;
    }

    private static List<MarketQuoteRow> loadSlice(SparkSession spark, B3Db.Settings db,
                                                  LocalDate tradeDate, LocalDateTime asOf) {
        String sql = "SELECT event_id, code, trade_date, price, prev_close, change_pct, volume, amount," +
                " high, low, limit_up, limit_down, halted, quote_time, fetched_at, visible_at, source," +
                " is_poc, stale, stale_reason, is_replay FROM market_quote_snapshot" +
                " WHERE trade_date = '" + tradeDate + "' AND visible_at <= '" + B3Time.db(asOf) + "'";
        Dataset<Row> df = spark.read().format("jdbc")
                .option("url", db.url()).option("user", db.user()).option("password", db.password())
                .option("driver", "com.mysql.cj.jdbc.Driver")
                .option("dbtable", "(" + sql + ") t").load();
        return df.collectAsList().stream().map(MarketQuoteRow::fromRow).collect(Collectors.toList());
    }

    private static Existing loadExisting(Connection c, LocalDate tradeDate, LocalDateTime asOf) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT snapshot_id,status,checksum,source_refs_json FROM data_snapshot " +
                "WHERE snapshot_type=? AND target_date=? AND as_of=?")) {
            ps.setString(1, B3Constants.MARKET_SNAPSHOT_TYPE);
            ps.setString(2, tradeDate.toString());
            ps.setString(3, B3Time.db(asOf));
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                Map<String, Object> refs = new LinkedHashMap<>();
                String raw = rs.getString(4);
                if (raw != null && !raw.isBlank()) {
                    try { refs = B3Json.readMap(raw); } catch (Exception ignored) { refs = new LinkedHashMap<>(); }
                }
                return new Existing(rs.getString(1), rs.getString(2), rs.getString(3), refs);
            }
        }
    }

    private static MarketSourceState loadSourceState(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT degraded,degraded_since,last_error_code FROM market_data_source_state " +
                "WHERE source_key=? AND scope_key=?")) {
            ps.setString(1, B3Constants.SOURCE_KEY_QUOTE);
            ps.setString(2, B3Constants.SOURCE_SCOPE);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                boolean degraded = rs.getInt(1) != 0;
                Timestamp ds = rs.getTimestamp(2);
                return new MarketSourceState(degraded, ds == null ? null : B3Time.iso(B3Time.fromTimestamp(ds)),
                        rs.getString(3));
            }
        }
    }

    private static void finishAttempt(B3Db.Settings db, B3RunLedger.AttemptContext ctx, String status,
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

    private static void upsertQuality(Connection c, B3RunLedger.AttemptContext ctx, LocalDate tradeDate,
                                      LocalDateTime asOf, List<MarketQualityResult> quality) throws SQLException {
        String sql = "INSERT INTO data_quality_result(scope,dataset,target_date,rule_code,severity,status," +
                "checked_count,failed_count,detail,run_id,as_of) VALUES('BATCH',?,?,?,?,?,?,?,?,?,?) " +
                "ON DUPLICATE KEY UPDATE severity=VALUES(severity),status=VALUES(status)," +
                "checked_count=VALUES(checked_count),failed_count=VALUES(failed_count),detail=VALUES(detail),as_of=VALUES(as_of)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (MarketQualityResult r : quality) {
                ps.setString(1, B3Constants.MARKET_DATASET);
                ps.setString(2, tradeDate.toString());
                ps.setString(3, r.ruleCode());
                ps.setString(4, r.severity());
                ps.setString(5, r.status());
                ps.setLong(6, r.checkedCount());
                ps.setLong(7, r.failedCount());
                ps.setString(8, B3RunLedger.trunc(r.detail(), 1000));
                ps.setString(9, ctx.runId());
                ps.setString(10, B3Time.db(asOf));
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private static void insertSnapshot(Connection c, String snapshotId, LocalDate tradeDate, LocalDateTime asOf,
                                       Map<String, Object> refs, int rowCount, String checksum, String qualityStatus,
                                       String status, String runId, String triggeredBy) throws SQLException {
        String sql = "INSERT INTO data_snapshot(snapshot_id,snapshot_type,target_date,as_of,source_refs_json," +
                "row_count,checksum,quality_status,status,run_id,created_by) VALUES(?,?,?,?,?,?,?,?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, snapshotId);
            ps.setString(2, B3Constants.MARKET_SNAPSHOT_TYPE);
            ps.setString(3, tradeDate.toString());
            ps.setString(4, B3Time.db(asOf));
            ps.setString(5, B3Json.write(refs));
            ps.setInt(6, rowCount);
            ps.setString(7, checksum);
            ps.setString(8, qualityStatus);
            ps.setString(9, status);
            ps.setString(10, runId);
            ps.setString(11, triggeredBy);
            ps.executeUpdate();
        }
    }

    private static void insertItems(Connection c, String snapshotId, LocalDate tradeDate,
                                    List<MarketQuoteRow> selected) throws SQLException {
        if (selected.isEmpty()) return;
        String sql = "INSERT INTO market_daily_snapshot_item(snapshot_id,code,event_id,trade_date) VALUES(?,?,?,?)";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (MarketQuoteRow r : selected) {
                ps.setString(1, snapshotId); ps.setString(2, r.code()); ps.setString(3, r.eventId());
                ps.setString(4, tradeDate.toString());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    private static void writeLineage(Connection c, B3RunLedger.AttemptContext ctx, String snapshotId,
                                     LocalDate tradeDate, LocalDateTime asOf) throws SQLException {
        String sql = "INSERT IGNORE INTO data_lineage(target_type,target_id,source_type,source_id,relation,job_code,run_id) " +
                "VALUES(?,?,?,?,?,?,?)";
        String job = B3Constants.MARKET_JOB_CODE;
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            addLineage(ps, "SNAPSHOT", snapshotId, "RUN", ctx.runId(), "DERIVED_FROM", job, ctx.runId());
            addLineage(ps, "SNAPSHOT", snapshotId, "MARKET_QUOTE_SNAPSHOT",
                    "MARKET_QUOTE_DAILY:" + tradeDate + ":" + B3Time.iso(asOf), "AGGREGATES", job, ctx.runId());
            addLineage(ps, "QUALITY", "MARKET_QUOTE_DAILY:" + tradeDate, "SNAPSHOT", snapshotId,
                    "CHECKS", job, ctx.runId());
            ps.executeBatch();
        }
    }

    private static void addLineage(PreparedStatement ps, String tt, String tid, String st, String sid,
                                   String rel, String job, String runId) throws SQLException {
        ps.setString(1, tt); ps.setString(2, tid); ps.setString(3, st); ps.setString(4, sid);
        ps.setString(5, rel); ps.setString(6, job); ps.setString(7, runId); ps.addBatch();
    }
}
