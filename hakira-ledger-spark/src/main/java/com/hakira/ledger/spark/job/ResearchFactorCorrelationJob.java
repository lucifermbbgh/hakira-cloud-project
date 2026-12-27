package com.hakira.ledger.spark.job;

import com.hakira.ledger.spark.b3.B3Db;
import com.hakira.ledger.spark.b3.B3Json;
import com.hakira.ledger.spark.b3.B3Time;
import com.hakira.ledger.spark.r2.engine.CorrelationCalculator;
import com.hakira.ledger.spark.r2.support.R2CanonicalJson;
import com.hakira.ledger.spark.r2.support.R2Checksums;
import com.hakira.ledger.spark.r2.support.R2Db;
import com.hakira.ledger.spark.r2.support.R2JobArgs;
import com.hakira.ledger.spark.r2.support.R2JobException;
import com.hakira.ledger.spark.r2.support.R2Locks;
import com.hakira.ledger.spark.r2.support.R2RunLedger;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-08 FactorCorrelation one-shot 作业（--correlationId <id> [--triggeredBy who]）。 */
public class ResearchFactorCorrelationJob {
    public static void main(String[] args) {
        int code;
        try { code = run(args); }
        catch (IllegalArgumentException e) { System.err.println("INVALID_ARGUMENT: " + e.getMessage()); code = 2; }
        catch (Throwable t) { System.err.println("FACTOR_CORRELATION failed: " + t); t.printStackTrace(System.err); code = 1; }
        if (code != 0) System.exit(code);
    }

    public static int run(String[] args) throws Exception {
        R2JobArgs a = R2JobArgs.parse(args, "correlationId");
        String correlationId = a.id();
        B3Db.Settings db = B3Db.fromEnv();
        Map<String, Object> corr = load(db, correlationId);
        if (corr == null) { System.err.println("FACTOR_CORRELATION_NOT_FOUND " + correlationId); return 2; }
        if ("SUCCESS".equals(R2Db.str(corr, "status"))) {
            System.out.println("FACTOR_CORRELATION_OK correlationId=" + correlationId + " alreadySuccess=true");
            return 0;
        }
        String lockName = R2Locks.correlationLock(correlationId);
        try (R2Locks.Lock lock = R2Locks.Lock.tryAcquire(db, lockName)) {
            if (lock == null) { System.out.println("LOCK_BUSY " + lockName); return 3; }
            Map<String, Object> dataset = loadDataset(db, R2Db.str(corr, "dataset_version_id"));
            LocalDate tradeDate = dataset != null ? R2Db.date(dataset, "as_of_date")
                    : R2Db.date(corr, "date_to");
            LocalDateTime cutoff = B3Time.now();
            R2RunLedger.AttemptContext ctx = R2RunLedger.begin(db, "P3_R2_CORR:" + correlationId,
                    "FACTOR_CORRELATION", tradeDate, "QPR-" + correlationId, correlationId, cutoff, a.triggeredBy());
            long t0 = System.currentTimeMillis();
            try {
                if (!lock.verifyOwner()) throw new IllegalStateException("R2 lock owner lost");
                try (Connection c = R2Db.connect(db)) {
                    R2Db.update(c, "UPDATE quant_factor_correlation SET status='RUNNING', started_at=?, " +
                            "error_code=NULL, error_msg=NULL, finished_at=NULL WHERE correlation_id=?",
                            B3Time.now(), correlationId);
                }
                corr = load(db, correlationId);
                String panelAId = R2Db.str(corr, "panel_a_id");
                String panelBId = R2Db.str(corr, "panel_b_id");
                String datasetId = R2Db.str(corr, "dataset_version_id");
                String universeId = R2Db.str(corr, "universe_snapshot_id");
                LocalDate dateFrom = R2Db.date(corr, "date_from");
                LocalDate dateTo = R2Db.date(corr, "date_to");
                String method = R2Db.str(corr, "method");
                int minObs = R2Db.intVal(corr, "min_obs", 20);
                int minDates = R2Db.intVal(corr, "min_dates", 20);
                String engineVersion = R2Db.str(corr, "engine_version");
                if (!"SPEARMAN".equals(method)) {
                    throw new R2JobException("UNSUPPORTED_CORRELATION_METHOD", String.valueOf(method));
                }
                if (dataset == null) throw new R2JobException("DATASET_VERSION_NOT_FOUND", datasetId);
                if (!"PUBLISHED".equals(R2Db.str(dataset, "status"))
                        || "FAIL".equals(R2Db.str(dataset, "quality_status"))) {
                    throw new R2JobException("DATASET_VERSION_NOT_PUBLISHED", datasetId);
                }
                Map<String, Object> pa = loadPanel(db, panelAId);
                Map<String, Object> pb = loadPanel(db, panelBId);
                if (pa == null || pb == null) throw new R2JobException("FACTOR_PANEL_NOT_FOUND", panelAId + "/" + panelBId);
                if (!"SUCCESS".equals(R2Db.str(pa, "status")) || !"SUCCESS".equals(R2Db.str(pb, "status"))) {
                    throw new R2JobException("FACTOR_PANEL_NOT_SUCCESS", panelAId + "/" + panelBId);
                }
                if (!datasetId.equals(R2Db.str(pa, "dataset_version_id"))
                        || !datasetId.equals(R2Db.str(pb, "dataset_version_id"))
                        || !universeId.equals(R2Db.str(pa, "universe_snapshot_id"))
                        || !universeId.equals(R2Db.str(pb, "universe_snapshot_id"))) {
                    throw new R2JobException("FACTOR_CORRELATION_PANEL_MISMATCH", "dataset/universe mismatch");
                }
                if (!eq(corr, pa, "metric_a_code", "metric_code")
                        || !eq(corr, pa, "metric_a_version", "metric_version")
                        || !eq(corr, pa, "metric_a_definition_hash", "definition_hash")
                        || !eq(corr, pb, "metric_b_code", "metric_code")
                        || !eq(corr, pb, "metric_b_version", "metric_version")
                        || !eq(corr, pb, "metric_b_definition_hash", "definition_hash")) {
                    throw new R2JobException("FACTOR_CORRELATION_PANEL_MISMATCH", "metric mismatch");
                }
                String computedInput = R2Checksums.factorCorrelationInput(panelAId,
                        R2Db.str(pa, "input_checksum"), panelBId, R2Db.str(pb, "input_checksum"),
                        dateFrom, dateTo, method, minObs, minDates, R2Checksums.VALIDATION_ENGINE_VERSION);
                if (!computedInput.equals(R2Db.str(corr, "input_checksum"))) {
                    throw new R2JobException("INPUT_CHECKSUM_MISMATCH", computedInput);
                }

                List<LocalDate> dates = new ArrayList<>();
                try (Connection c = R2Db.connect(db)) {
                    try (PreparedStatement ps = c.prepareStatement(
                            "SELECT trade_date FROM market_calendar WHERE is_open=1 " +
                            "AND trade_date BETWEEN ? AND ? ORDER BY trade_date")) {
                        ps.setString(1, dateFrom.toString()); ps.setString(2, dateTo.toString());
                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) dates.add(rs.getDate(1).toLocalDate());
                        }
                    }
                }
                if (dates.isEmpty()) throw new R2JobException("INVALID_DATE_RANGE", "no trading days");
                Map<LocalDate, Map<String, BigDecimal>> aVals = new HashMap<>();
                Map<LocalDate, Map<String, BigDecimal>> bVals = new HashMap<>();
                try (Connection c = R2Db.connect(db)) {
                    loadValues(c, panelAId, dateFrom, dateTo, aVals);
                    loadValues(c, panelBId, dateFrom, dateTo, bVals);
                }
                CorrelationCalculator.Outcome out = CorrelationCalculator.compute(dates, aVals, bVals,
                        minObs, minDates);

                List<Object> mergedWarnings = new ArrayList<>(R2Db.list(R2Db.str(corr, "warnings_json")));
                if (out.nDates() < minDates) {
                    Map<String, Object> w = new LinkedHashMap<>();
                    w.put("code", "INSUFFICIENT_SAMPLE");
                    String cw = R2CanonicalJson.canonical(w);
                    boolean dup = false;
                    for (Object e : mergedWarnings) if (cw.equals(R2CanonicalJson.canonical(e))) { dup = true; break; }
                    if (!dup) mergedWarnings.add(w);
                }
                List<Map<String, Object>> dailyJson = new ArrayList<>();
                for (CorrelationCalculator.DailyCorr d : out.daily()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("tradeDate", d.tradeDate().toString());
                    m.put("n", d.n());
                    m.put("corr", d.corr());
                    dailyJson.add(m);
                }
                String resultHash = R2Checksums.correlationResultHash(R2Db.str(corr, "input_checksum"),
                        method, out);
                LocalDateTime finished = B3Time.now();
                Map<String, Object> metrics = new LinkedHashMap<>();
                metrics.put("correlationId", correlationId);
                metrics.put("nDates", out.nDates());
                metrics.put("nObs", out.nObs());
                metrics.put("sampleStatus", out.sampleStatus());
                metrics.put("resultHash", resultHash);
                metrics.put("durationMs", System.currentTimeMillis() - t0);
                String metricsJson = B3Json.write(metrics);
                String inputIds = B3Json.write(List.of(datasetId, universeId, panelAId, panelBId));

                try (Connection c = R2Db.connect(db)) {
                    c.setAutoCommit(false);
                    try {
                        if (!lock.verifyOwner()) throw new IllegalStateException("R2 lock owner lost before write");
                        R2Db.update(c, "UPDATE quant_factor_correlation SET n_dates=?, n_obs=?, mean_corr=?," +
                                "std_corr=?, min_corr=?, max_corr=?, positive_ratio=?, sample_status=?," +
                                "daily_corr_json=?, warnings_json=?, result_hash=?, status='SUCCESS'," +
                                "error_code=NULL, error_msg=NULL, finished_at=? WHERE correlation_id=?",
                                out.nDates(), out.nObs(), out.meanCorr(), out.stdCorr(),
                                out.minCorr(), out.maxCorr(), out.positiveRatio(), out.sampleStatus(),
                                B3Json.write(dailyJson), B3Json.write(mergedWarnings), resultHash,
                                finished, correlationId);
                        R2RunLedger.finish(c, ctx, "SUCCESS", null, null, correlationId, inputIds, metricsJson);
                        c.commit();
                    } catch (SQLException | RuntimeException e) {
                        try { c.rollback(); } catch (SQLException ignored) {}
                        throw e;
                    }
                }
                System.out.println("FACTOR_CORRELATION_OK correlationId=" + correlationId
                        + " nDates=" + out.nDates() + " sampleStatus=" + out.sampleStatus());
                return 0;
            } catch (Throwable t) {
                String ec = t instanceof R2JobException re ? re.errorCode() : "SPARK_JOB_FAILED";
                String msg = t.getMessage() == null ? t.toString() : t.getMessage();
                try { failCorrelation(db, ctx, correlationId, ec, msg, B3Time.now()); }
                catch (Exception fe) {
                    R2RunLedger.markFailed(db, ctx, ec, msg);
                    System.err.println("WARN failCorrelation cleanup failed: " + fe.getMessage());
                }
                System.err.println("FACTOR_CORRELATION_FAILED correlationId=" + correlationId
                        + " ERROR_CODE=" + ec + ": " + msg);
                return 1;
            }
        }
    }

    private static boolean eq(Map<String, Object> a, Map<String, Object> b, String ka, String kb) {
        String x = R2Db.str(a, ka), y = R2Db.str(b, kb);
        return x == null ? y == null : x.equals(y);
    }

    private static Map<String, Object> load(B3Db.Settings db, String correlationId) throws SQLException {
        try (Connection c = R2Db.connect(db)) {
            return R2Db.one(c, "SELECT * FROM quant_factor_correlation WHERE correlation_id=?", correlationId);
        }
    }

    private static Map<String, Object> loadDataset(B3Db.Settings db, String datasetId) throws SQLException {
        try (Connection c = R2Db.connect(db)) {
            return R2Db.one(c, "SELECT * FROM quant_dataset_version WHERE dataset_version_id=?", datasetId);
        }
    }

    private static Map<String, Object> loadPanel(B3Db.Settings db, String panelId) throws SQLException {
        try (Connection c = R2Db.connect(db)) {
            return R2Db.one(c, "SELECT * FROM quant_factor_panel WHERE panel_id=?", panelId);
        }
    }

    private static void loadValues(Connection c, String panelId, LocalDate from, LocalDate to,
                                   Map<LocalDate, Map<String, BigDecimal>> out) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT trade_date,code,value FROM quant_factor_panel_value " +
                "WHERE panel_id=? AND value_status='OK' AND value IS NOT NULL " +
                "AND trade_date BETWEEN ? AND ?")) {
            ps.setString(1, panelId); ps.setString(2, from.toString()); ps.setString(3, to.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.computeIfAbsent(rs.getDate(1).toLocalDate(), k -> new HashMap<>())
                            .put(rs.getString(2), rs.getBigDecimal(3));
                }
            }
        }
    }

    private static void failCorrelation(B3Db.Settings db, R2RunLedger.AttemptContext ctx,
                                       String correlationId, String errorCode, String errorMsg,
                                       LocalDateTime now) throws SQLException {
        try (Connection c = R2Db.connect(db)) {
            c.setAutoCommit(false);
            try {
                R2Db.update(c, "UPDATE quant_factor_correlation SET status='FAILED', error_code=?, " +
                        "error_msg=?, finished_at=? WHERE correlation_id=?",
                        R2RunLedger.trunc(errorCode, 64), R2RunLedger.trunc(errorMsg, 500), now, correlationId);
                R2RunLedger.finish(c, ctx, "FAILED", errorCode, errorMsg, correlationId, null,
                        B3Json.write(Map.of("errorCode", errorCode)));
                c.commit();
            } catch (SQLException | RuntimeException e) {
                try { c.rollback(); } catch (SQLException ignored) {}
                throw e;
            }
        }
    }
}