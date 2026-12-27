package com.hakira.ledger.spark.job;

import com.hakira.ledger.spark.b3.B3Db;
import com.hakira.ledger.spark.b3.B3Json;
import com.hakira.ledger.spark.b3.B3Time;
import com.hakira.ledger.spark.r2.engine.ForwardReturnCalculator;
import com.hakira.ledger.spark.r2.engine.IcCalculator;
import com.hakira.ledger.spark.r2.engine.QuantileCalculator;
import com.hakira.ledger.spark.r2.engine.ValidationSummaryCalculator;
import com.hakira.ledger.spark.r2.support.R2CanonicalJson;
import com.hakira.ledger.spark.r2.support.R2Checksums;
import com.hakira.ledger.spark.r2.support.R2Db;
import com.hakira.ledger.spark.r2.support.R2JobArgs;
import com.hakira.ledger.spark.r2.support.R2JobException;
import com.hakira.ledger.spark.r2.support.R2Locks;
import com.hakira.ledger.spark.r2.support.R2ResultWriters;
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

/** PHASE3-08 FactorValidation one-shot 作业（--validationId <id> [--triggeredBy who]）。 */
public class ResearchFactorValidationJob {
    public static void main(String[] args) {
        int code;
        try { code = run(args); }
        catch (IllegalArgumentException e) { System.err.println("INVALID_ARGUMENT: " + e.getMessage()); code = 2; }
        catch (Throwable t) { System.err.println("FACTOR_VALIDATION failed: " + t); t.printStackTrace(System.err); code = 1; }
        if (code != 0) System.exit(code);
    }

    public static int run(String[] args) throws Exception {
        R2JobArgs a = R2JobArgs.parse(args, "validationId");
        String validationId = a.id();
        B3Db.Settings db = B3Db.fromEnv();
        Map<String, Object> v = load(db, "quant_factor_validation", "validation_id", validationId);
        if (v == null) { System.err.println("FACTOR_VALIDATION_NOT_FOUND " + validationId); return 2; }
        if ("SUCCESS".equals(R2Db.str(v, "status"))) {
            System.out.println("FACTOR_VALIDATION_OK validationId=" + validationId + " alreadySuccess=true");
            return 0;
        }
        String lockName = R2Locks.validationLock(validationId);
        try (R2Locks.Lock lock = R2Locks.Lock.tryAcquire(db, lockName)) {
            if (lock == null) { System.out.println("LOCK_BUSY " + lockName); return 3; }
            Map<String, Object> dataset = load(db, "quant_dataset_version", "dataset_version_id",
                    R2Db.str(v, "dataset_version_id"));
            LocalDate tradeDate = dataset != null ? R2Db.date(dataset, "as_of_date")
                    : R2Db.date(v, "date_to");
            LocalDateTime cutoff = B3Time.now();
            R2RunLedger.AttemptContext ctx = R2RunLedger.begin(db, "P3_R2_VAL:" + validationId,
                    "FACTOR_VALIDATION", tradeDate, "QPR-" + validationId, validationId, cutoff, a.triggeredBy());
            long t0 = System.currentTimeMillis();
            try {
                if (!lock.verifyOwner()) throw new IllegalStateException("R2 lock owner lost");
                try (Connection c = R2Db.connect(db)) {
                    R2Db.update(c, "UPDATE quant_factor_validation SET status='RUNNING', started_at=?, " +
                            "error_code=NULL, error_msg=NULL, finished_at=NULL WHERE validation_id=?",
                            B3Time.now(), validationId);
                }
                v = load(db, "quant_factor_validation", "validation_id", validationId);
                String panelId = R2Db.str(v, "panel_id");
                String datasetId = R2Db.str(v, "dataset_version_id");
                String universeId = R2Db.str(v, "universe_snapshot_id");
                String metricCode = R2Db.str(v, "metric_code");
                String metricVersion = R2Db.str(v, "metric_version");
                String definitionHash = R2Db.str(v, "definition_hash");
                LocalDate dateFrom = R2Db.date(v, "date_from");
                LocalDate dateTo = R2Db.date(v, "date_to");
                int quantileCount = R2Db.intVal(v, "quantile_count", 5);
                int minObs = R2Db.intVal(v, "min_obs", 20);
                int minDates = R2Db.intVal(v, "min_dates", 20);
                String fwdMethod = R2Db.str(v, "forward_return_method");
                String engineVersion = R2Db.str(v, "engine_version");
                if (!R2Checksums.FORWARD_RETURN_METHOD.equals(fwdMethod)) {
                    throw new R2JobException("UNSUPPORTED_FORWARD_RETURN_METHOD", String.valueOf(fwdMethod));
                }
                List<Integer> horizons = new ArrayList<>();
                for (Object o : R2Db.list(R2Db.str(v, "horizons_json"))) {
                    if (o instanceof Number n) horizons.add(n.intValue());
                }
                horizons.sort(Integer::compareTo);

                if (dataset == null) throw new R2JobException("DATASET_VERSION_NOT_FOUND", datasetId);
                if (!"PUBLISHED".equals(R2Db.str(dataset, "status"))
                        || "FAIL".equals(R2Db.str(dataset, "quality_status"))) {
                    throw new R2JobException("DATASET_VERSION_NOT_PUBLISHED", datasetId);
                }
                Map<String, Object> panel = load(db, "quant_factor_panel", "panel_id", panelId);
                if (panel == null) throw new R2JobException("FACTOR_PANEL_NOT_FOUND", panelId);
                if (!"SUCCESS".equals(R2Db.str(panel, "status"))) {
                    throw new R2JobException("FACTOR_PANEL_NOT_SUCCESS", panelId);
                }
                if (!metricCode.equals(R2Db.str(panel, "metric_code"))
                        || !metricVersion.equals(R2Db.str(panel, "metric_version"))
                        || !definitionHash.equals(R2Db.str(panel, "definition_hash"))
                        || !datasetId.equals(R2Db.str(panel, "dataset_version_id"))
                        || !universeId.equals(R2Db.str(panel, "universe_snapshot_id"))) {
                    throw new R2JobException("FACTOR_PANEL_MISMATCH", panelId);
                }
                LocalDate pdFrom = R2Db.date(panel, "date_from");
                LocalDate pdTo = R2Db.date(panel, "date_to");
                if (dateFrom.isBefore(pdFrom) || dateTo.isAfter(pdTo) || dateFrom.isAfter(dateTo)) {
                    throw new R2JobException("INVALID_DATE_RANGE", "validation range outside panel");
                }
                Map<String, Object> universe = load(db, "quant_universe_snapshot", "universe_snapshot_id", universeId);
                if (universe == null || !"PUBLISHED".equals(R2Db.str(universe, "status"))) {
                    throw new R2JobException("UNIVERSE_SNAPSHOT_NOT_FOUND", universeId);
                }
                String computedInput = R2Checksums.factorValidationInput(panelId,
                        R2Db.str(panel, "input_checksum"), metricCode, metricVersion, definitionHash,
                        dateFrom, dateTo, horizons, quantileCount, minObs, minDates,
                        R2Checksums.FORWARD_RETURN_METHOD, R2Checksums.VALIDATION_ENGINE_VERSION);
                if (!computedInput.equals(R2Db.str(v, "input_checksum"))) {
                    throw new R2JobException("INPUT_CHECKSUM_MISMATCH", computedInput);
                }

                List<LocalDate> tradingDays = new ArrayList<>();
                try (Connection c = R2Db.connect(db)) {
                    try (PreparedStatement ps = c.prepareStatement(
                            "SELECT trade_date FROM market_calendar WHERE is_open=1 " +
                            "AND trade_date BETWEEN ? AND ? ORDER BY trade_date")) {
                        ps.setString(1, R2Db.date(dataset, "date_from").toString());
                        ps.setString(2, R2Db.date(dataset, "as_of_date").toString());
                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) tradingDays.add(rs.getDate(1).toLocalDate());
                        }
                    }
                }
                if (tradingDays.isEmpty()) throw new R2JobException("CALENDAR_NOT_COVERED", "no trading days");
                Map<LocalDate, Integer> index = new HashMap<>();
                for (int i = 0; i < tradingDays.size(); i++) index.put(tradingDays.get(i), i);
                List<LocalDate> signalDates = new ArrayList<>();
                for (LocalDate d : tradingDays) if (!d.isBefore(dateFrom) && !d.isAfter(dateTo)) signalDates.add(d);
                if (signalDates.isEmpty()) throw new R2JobException("INVALID_DATE_RANGE", "no signal dates");
                int maxH = 0; for (int h : horizons) maxH = Math.max(maxH, h);
                int firstSignalIdx = index.get(signalDates.get(0));
                int lastSignalIdx = index.get(signalDates.get(signalDates.size() - 1));
                int minEntryIdx = firstSignalIdx + 1;
                int maxExitIdx = Math.min(lastSignalIdx + maxH, tradingDays.size() - 1);

                Map<LocalDate, Map<String, BigDecimal>> valuesByDate = new HashMap<>();
                Map<LocalDate, Map<String, ForwardReturnCalculator.Bar>> barsByDate = new HashMap<>();
                try (Connection c = R2Db.connect(db)) {
                    try (PreparedStatement ps = c.prepareStatement(
                            "SELECT trade_date,code,value FROM quant_factor_panel_value " +
                            "WHERE panel_id=? AND value_status='OK' AND value IS NOT NULL " +
                            "AND trade_date BETWEEN ? AND ?")) {
                        ps.setString(1, panelId); ps.setString(2, dateFrom.toString()); ps.setString(3, dateTo.toString());
                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) {
                                valuesByDate.computeIfAbsent(rs.getDate(1).toLocalDate(), k -> new HashMap<>())
                                        .put(rs.getString(2), rs.getBigDecimal(3));
                            }
                        }
                    }
                    if (minEntryIdx <= maxExitIdx) {
                        String sql = "SELECT b.code,b.trade_date,b.open,b.close,b.trade_status " +
                                "FROM market_daily_bar b JOIN quant_universe_snapshot_item u " +
                                "ON u.universe_snapshot_id=? AND u.code=b.code " +
                                "WHERE b.trade_date BETWEEN ? AND ? ORDER BY b.trade_date ASC,b.code ASC";
                        try (PreparedStatement ps = c.prepareStatement(sql)) {
                            ps.setString(1, universeId);
                            ps.setString(2, tradingDays.get(minEntryIdx).toString());
                            ps.setString(3, tradingDays.get(maxExitIdx).toString());
                            ps.setFetchSize(Integer.MIN_VALUE);
                            try (ResultSet rs = ps.executeQuery()) {
                                while (rs.next()) {
                                    barsByDate.computeIfAbsent(rs.getDate(2).toLocalDate(), k -> new HashMap<>())
                                            .put(rs.getString(1), new ForwardReturnCalculator.Bar(
                                                    rs.getBigDecimal(3), rs.getBigDecimal(4), rs.getString(5)));
                                }
                            }
                        }
                    }
                }

                List<ValidationSummaryCalculator.DailyResult> daily = new ArrayList<>();
                for (LocalDate t : signalDates) {
                    int s = index.get(t);
                    Map<String, BigDecimal> vals = valuesByDate.getOrDefault(t, Map.of());
                    for (int h : horizons) {
                        ForwardReturnCalculator.Window w = ForwardReturnCalculator.window(tradingDays, s, h);
                        if (!w.available()) {
                            daily.add(new ValidationSummaryCalculator.DailyResult(t, h, w.entryDate(),
                                    w.exitDate(), 0, null, null, "NO_FORWARD_WINDOW", null, null, null, null));
                            continue;
                        }
                        List<ForwardReturnCalculator.Sample> samples =
                                ForwardReturnCalculator.crossSection(w, vals, barsByDate);
                        int n = samples.size();
                        BigDecimal ic = null, rankIc = null;
                        String reason = null;
                        List<BigDecimal> qr = null;
                        BigDecimal top = null, bottom = null, ls = null;
                        if (n < minObs) {
                            reason = "INSUFFICIENT_SAMPLES";
                        } else {
                            double[] x = new double[n], y = new double[n];
                            for (int k = 0; k < n; k++) {
                                x[k] = samples.get(k).factorValue().doubleValue();
                                y[k] = samples.get(k).forwardReturn();
                            }
                            Number icd = IcCalculator.pearson(x, y);
                            Number rkd = IcCalculator.spearman(x, y);
                            ic = IcCalculator.round(icd == null ? null : icd.doubleValue(), 8);
                            rankIc = IcCalculator.round(rkd == null ? null : rkd.doubleValue(), 8);
                            if (ic == null || rankIc == null) reason = "NO_VARIANCE";
                            if (n >= Math.max(minObs, quantileCount)) {
                                QuantileCalculator.Result q = QuantileCalculator.compute(samples, quantileCount);
                                if (q != null) {
                                    qr = q.quantileReturns(); top = q.topReturn();
                                    bottom = q.bottomReturn(); ls = q.longShortReturn();
                                }
                            }
                        }
                        daily.add(new ValidationSummaryCalculator.DailyResult(t, h, w.entryDate(),
                                w.exitDate(), n, ic, rankIc, reason, qr, top, bottom, ls));
                    }
                }

                ValidationSummaryCalculator.Summary summary = ValidationSummaryCalculator.summarize(
                        R2Db.str(v, "input_checksum"), horizons, daily, minDates);
                List<Object> existingWarnings = R2Db.list(R2Db.str(v, "warnings_json"));
                List<Object> mergedWarnings = new ArrayList<>(existingWarnings);
                for (Map<String, Object> w : summary.warnings()) {
                    boolean dup = false;
                    String cw = R2CanonicalJson.canonical(w);
                    for (Object e : mergedWarnings) {
                        if (cw.equals(R2CanonicalJson.canonical(e))) { dup = true; break; }
                    }
                    if (!dup) mergedWarnings.add(w);
                }
                LocalDateTime finished = B3Time.now();
                Map<String, Object> metrics = new LinkedHashMap<>();
                metrics.put("validationId", validationId);
                metrics.put("panelId", panelId);
                metrics.put("sampleStatus", summary.sampleStatus());
                metrics.put("horizons", horizons);
                metrics.put("dailyRows", daily.size());
                metrics.put("resultHash", summary.resultHash());
                metrics.put("durationMs", System.currentTimeMillis() - t0);
                String metricsJson = B3Json.write(metrics);
                String inputIds = B3Json.write(List.of(datasetId, universeId, panelId));

                try (Connection c = R2Db.connect(db)) {
                    c.setAutoCommit(false);
                    try {
                        if (!lock.verifyOwner()) throw new IllegalStateException("R2 lock owner lost before write");
                        R2ResultWriters.deleteValidationResults(c, validationId);
                        R2ResultWriters.insertValidationHorizons(c, validationId, summary.horizons());
                        R2ResultWriters.insertValidationDaily(c, validationId, daily);
                        R2Db.update(c, "UPDATE quant_factor_validation SET sample_status=?, warnings_json=?," +
                                "result_hash=?, status='SUCCESS', error_code=NULL, error_msg=NULL, finished_at=? " +
                                "WHERE validation_id=?",
                                summary.sampleStatus(), B3Json.write(mergedWarnings), summary.resultHash(),
                                finished, validationId);
                        R2RunLedger.finish(c, ctx, "SUCCESS", null, null, validationId, inputIds, metricsJson);
                        c.commit();
                    } catch (SQLException | RuntimeException e) {
                        try { c.rollback(); } catch (SQLException ignored) {}
                        throw e;
                    }
                }
                System.out.println("FACTOR_VALIDATION_OK validationId=" + validationId + " sampleStatus="
                        + summary.sampleStatus() + " horizons=" + summary.horizons().size()
                        + " dailyRows=" + daily.size());
                return 0;
            } catch (Throwable t) {
                String ec = t instanceof R2JobException re ? re.errorCode() : "SPARK_JOB_FAILED";
                String msg = t.getMessage() == null ? t.toString() : t.getMessage();
                try { failValidation(db, ctx, validationId, ec, msg, B3Time.now()); }
                catch (Exception fe) {
                    R2RunLedger.markFailed(db, ctx, ec, msg);
                    System.err.println("WARN failValidation cleanup failed: " + fe.getMessage());
                }
                System.err.println("FACTOR_VALIDATION_FAILED validationId=" + validationId
                        + " ERROR_CODE=" + ec + ": " + msg);
                return 1;
            }
        }
    }

    private static Map<String, Object> load(B3Db.Settings db, String table, String keyCol, String id)
            throws SQLException {
        try (Connection c = R2Db.connect(db)) {
            return R2Db.one(c, "SELECT * FROM " + table + " WHERE " + keyCol + "=?", id);
        }
    }

    private static void failValidation(B3Db.Settings db, R2RunLedger.AttemptContext ctx,
                                       String validationId, String errorCode, String errorMsg,
                                       LocalDateTime now) throws SQLException {
        try (Connection c = R2Db.connect(db)) {
            c.setAutoCommit(false);
            try {
                R2ResultWriters.deleteValidationResults(c, validationId);
                R2Db.update(c, "UPDATE quant_factor_validation SET status='FAILED', error_code=?, " +
                        "error_msg=?, finished_at=? WHERE validation_id=?",
                        R2RunLedger.trunc(errorCode, 64), R2RunLedger.trunc(errorMsg, 500), now, validationId);
                R2RunLedger.finish(c, ctx, "FAILED", errorCode, errorMsg, validationId, null,
                        B3Json.write(Map.of("errorCode", errorCode)));
                c.commit();
            } catch (SQLException | RuntimeException e) {
                try { c.rollback(); } catch (SQLException ignored) {}
                throw e;
            }
        }
    }
}