package com.hakira.ledger.spark.job;

import com.hakira.ledger.spark.b3.B3Db;
import com.hakira.ledger.spark.b3.B3Json;
import com.hakira.ledger.spark.b3.B3Time;
import com.hakira.ledger.spark.r2.engine.FactorFormulaPort;
import com.hakira.ledger.spark.r2.engine.FactorPanelEngine;
import com.hakira.ledger.spark.r2.support.R2Checksums;
import com.hakira.ledger.spark.r2.support.R2Db;
import com.hakira.ledger.spark.r2.support.R2JobArgs;
import com.hakira.ledger.spark.r2.support.R2JobException;
import com.hakira.ledger.spark.r2.support.R2Locks;
import com.hakira.ledger.spark.r2.support.R2ResultWriters;
import com.hakira.ledger.spark.r2.support.R2RunLedger;

import java.math.BigDecimal;
import java.math.RoundingMode;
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

/** PHASE3-08 FactorPanel one-shot 作业（--panelId <id> [--triggeredBy who]）。 */
public class ResearchFactorPanelJob {
    public static void main(String[] args) {
        int code;
        try { code = run(args); }
        catch (IllegalArgumentException e) { System.err.println("INVALID_ARGUMENT: " + e.getMessage()); code = 2; }
        catch (Throwable t) { System.err.println("FACTOR_PANEL failed: " + t); t.printStackTrace(System.err); code = 1; }
        if (code != 0) System.exit(code);
    }

    public static int run(String[] args) throws Exception {
        R2JobArgs a = R2JobArgs.parse(args, "panelId");
        String panelId = a.id();
        B3Db.Settings db = B3Db.fromEnv();
        Map<String, Object> panel = load(db, "quant_factor_panel", "panel_id", panelId);
        if (panel == null) { System.err.println("PANEL_NOT_FOUND " + panelId); return 2; }
        if ("SUCCESS".equals(R2Db.str(panel, "status"))) {
            System.out.println("FACTOR_PANEL_OK panelId=" + panelId + " alreadySuccess=true");
            return 0;
        }
        String lockName = R2Locks.panelLock(panelId);
        try (R2Locks.Lock lock = R2Locks.Lock.tryAcquire(db, lockName)) {
            if (lock == null) { System.out.println("LOCK_BUSY " + lockName); return 3; }
            Map<String, Object> dataset = load(db, "quant_dataset_version", "dataset_version_id",
                    R2Db.str(panel, "dataset_version_id"));
            LocalDate tradeDate = dataset != null ? R2Db.date(dataset, "as_of_date")
                    : R2Db.date(panel, "date_to");
            LocalDateTime cutoff = B3Time.now();
            R2RunLedger.AttemptContext ctx = R2RunLedger.begin(db, "P3_R2_FP:" + panelId,
                    "FACTOR_PANEL_BUILD", tradeDate, "QPR-" + panelId, panelId, cutoff, a.triggeredBy());
            long t0 = System.currentTimeMillis();
            try {
                if (!lock.verifyOwner()) throw new IllegalStateException("R2 lock owner lost");
                try (Connection c = R2Db.connect(db)) {
                    R2Db.update(c, "UPDATE quant_factor_panel SET status='RUNNING', started_at=?, " +
                            "error_code=NULL, error_msg=NULL, finished_at=NULL WHERE panel_id=?",
                            B3Time.now(), panelId);
                }
                panel = load(db, "quant_factor_panel", "panel_id", panelId);
                String metricCode = R2Db.str(panel, "metric_code");
                String metricVersion = R2Db.str(panel, "metric_version");
                String definitionHash = R2Db.str(panel, "definition_hash");
                String datasetId = R2Db.str(panel, "dataset_version_id");
                String universeId = R2Db.str(panel, "universe_snapshot_id");
                LocalDate dateFrom = R2Db.date(panel, "date_from");
                LocalDate dateTo = R2Db.date(panel, "date_to");
                String engineVersion = R2Db.str(panel, "engine_version");

                if (dataset == null) throw new R2JobException("DATASET_VERSION_NOT_FOUND", datasetId);
                if (!"PUBLISHED".equals(R2Db.str(dataset, "status"))
                        || "FAIL".equals(R2Db.str(dataset, "quality_status"))) {
                    throw new R2JobException("DATASET_VERSION_NOT_PUBLISHED", datasetId);
                }
                LocalDate dsFrom = R2Db.date(dataset, "date_from");
                LocalDate dsAsOf = R2Db.date(dataset, "as_of_date");
                if (dateTo.isAfter(dsAsOf) || dateFrom.isBefore(dsFrom) || dateFrom.isAfter(dateTo)) {
                    throw new R2JobException("INVALID_DATE_RANGE", "panel range outside dataset");
                }
                Map<String, Object> universe = load(db, "quant_universe_snapshot", "universe_snapshot_id", universeId);
                if (universe == null || !"PUBLISHED".equals(R2Db.str(universe, "status"))) {
                    throw new R2JobException("UNIVERSE_SNAPSHOT_NOT_FOUND", universeId);
                }
                if (!datasetId.equals(R2Db.str(universe, "dataset_version_id"))
                        || !dsAsOf.equals(R2Db.date(universe, "as_of_date"))) {
                    throw new R2JobException("UNIVERSE_ASOF_MISMATCH", "universe/dataset mismatch");
                }
                Map<String, Object> mv = null;
                try (Connection c = R2Db.connect(db)) {
                    mv = R2Db.one(c, "SELECT * FROM quant_metric_version WHERE metric_code=? AND version=?",
                            metricCode, metricVersion);
                }
                if (mv == null || !definitionHash.equals(R2Db.str(mv, "definition_hash"))) {
                    throw new R2JobException("METRIC_VERSION_NOT_FOUND", metricCode + "@" + metricVersion);
                }
                String computedInput = R2Checksums.factorPanelInput(metricCode, metricVersion, definitionHash,
                        datasetId, R2Db.str(dataset, "checksum"), universeId, R2Db.str(universe, "checksum"),
                        dateFrom, dateTo, R2Checksums.PANEL_ENGINE_VERSION);
                if (!computedInput.equals(R2Db.str(panel, "input_checksum"))) {
                    throw new R2JobException("INPUT_CHECKSUM_MISMATCH", computedInput);
                }

                List<String> codes = new ArrayList<>();
                List<LocalDate> openDays = new ArrayList<>();
                LocalDate calMin = null, calMax = null;
                long calCount = 0;
                try (Connection c = R2Db.connect(db)) {
                    try (PreparedStatement ps = c.prepareStatement(
                            "SELECT code FROM quant_universe_snapshot_item WHERE universe_snapshot_id=? ORDER BY code")) {
                        ps.setString(1, universeId);
                        try (ResultSet rs = ps.executeQuery()) { while (rs.next()) codes.add(rs.getString(1)); }
                    }
                    if (codes.isEmpty()) throw new R2JobException("EMPTY_UNIVERSE", universeId);
                    try (PreparedStatement ps = c.prepareStatement(
                            "SELECT trade_date FROM market_calendar WHERE is_open=1 AND trade_date BETWEEN ? AND ? ORDER BY trade_date")) {
                        ps.setString(1, dateFrom.toString()); ps.setString(2, dateTo.toString());
                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) openDays.add(rs.getDate(1).toLocalDate());
                        }
                    }
                    Map<String, Object> cal = R2Db.one(c,
                            "SELECT COUNT(*) c, MIN(trade_date) mn, MAX(trade_date) mx FROM market_calendar");
                    if (cal != null) {
                        calCount = ((Number) cal.getOrDefault("c", 0)).longValue();
                        calMin = R2Db.date(cal, "mn"); calMax = R2Db.date(cal, "mx");
                    }
                }
                if (openDays.isEmpty()) throw new R2JobException("CALENDAR_NOT_COVERED", "no open days in range");
                LocalDate needFrom = openDays.get(0).minusDays(250);
                if (dsFrom != null && dsFrom.isAfter(needFrom)) needFrom = dsFrom;
                if (calCount == 0 || calMin == null || calMax == null
                        || calMin.isAfter(needFrom) || calMax.isBefore(dateTo)) {
                    throw new R2JobException("CALENDAR_NOT_COVERED",
                            "need [" + needFrom + "," + dateTo + "] got [" + calMin + "," + calMax + "]");
                }

                Integer mh = R2Db.intObj(mv, "min_history_bars");
                int minHistory = mh == null ? FactorFormulaPort.minHistory(metricCode) : mh;
                LocalDate globalStart = openDays.get(0).minusDays(250);
                if (dsFrom != null && dsFrom.isAfter(globalStart)) globalStart = dsFrom;
                Map<String, List<FactorPanelEngine.Bar>> barsByCode = new HashMap<>();
                try (Connection c = R2Db.connect(db)) {
                    String sql = "SELECT b.code,b.trade_date,b.close,b.amount FROM market_daily_bar b " +
                            "JOIN quant_universe_snapshot_item u ON u.universe_snapshot_id=? AND u.code=b.code " +
                            "WHERE b.trade_date BETWEEN ? AND ? ORDER BY b.code ASC,b.trade_date ASC";
                    try (PreparedStatement ps = c.prepareStatement(sql)) {
                        ps.setString(1, universeId);
                        ps.setString(2, globalStart.toString());
                        ps.setString(3, dateTo.toString());
                        ps.setFetchSize(Integer.MIN_VALUE);
                        try (ResultSet rs = ps.executeQuery()) {
                            while (rs.next()) {
                                String code = rs.getString(1);
                                barsByCode.computeIfAbsent(code, k -> new ArrayList<>())
                                        .add(new FactorPanelEngine.Bar(rs.getDate(2).toLocalDate(),
                                                rs.getBigDecimal(3), rs.getBigDecimal(4)));
                            }
                        }
                    }
                }

                FactorPanelEngine.Outcome out = FactorPanelEngine.compute(codes, openDays, barsByCode,
                        dsFrom, dateTo, metricCode, minHistory);
                long rowCount = out.values().size();
                BigDecimal coverage = rowCount == 0 ? null
                        : BigDecimal.valueOf(out.okCount()).divide(BigDecimal.valueOf(rowCount), 6, RoundingMode.HALF_UP);
                LocalDateTime finished = B3Time.now();
                Map<String, Object> metrics = new LinkedHashMap<>();
                metrics.put("panelId", panelId);
                metrics.put("metricCode", metricCode);
                metrics.put("metricVersion", metricVersion);
                metrics.put("universeSize", codes.size());
                metrics.put("tradeDayCount", openDays.size());
                metrics.put("rowCount", rowCount);
                metrics.put("okCount", out.okCount());
                metrics.put("missingCount", out.missingCount());
                metrics.put("invalidCount", out.invalidCount());
                metrics.put("anomalyCount", out.anomalyCount());
                metrics.put("coverageRatio", coverage);
                metrics.put("durationMs", System.currentTimeMillis() - t0);
                String metricsJson = B3Json.write(metrics);
                String inputIds = B3Json.write(List.of(datasetId, universeId));

                try (Connection c = R2Db.connect(db)) {
                    c.setAutoCommit(false);
                    try {
                        if (!lock.verifyOwner()) throw new IllegalStateException("R2 lock owner lost before write");
                        R2ResultWriters.deletePanelValues(c, panelId);
                        R2ResultWriters.insertPanelValues(c, panelId, out.values());
                        R2Db.update(c, "UPDATE quant_factor_panel SET universe_size=?, trade_day_count=?, row_count=?," +
                                "ok_count=?, missing_count=?, invalid_count=?, anomaly_count=?, coverage_ratio=?," +
                                "missing_reasons_json=?, stats_json=?, status='SUCCESS', error_code=NULL," +
                                "error_msg=NULL, finished_at=? WHERE panel_id=?",
                                codes.size(), openDays.size(), rowCount, out.okCount(), out.missingCount(),
                                out.invalidCount(), out.anomalyCount(), coverage,
                                B3Json.write(out.reasonCounts()), B3Json.write(out.stats()), finished, panelId);
                        R2RunLedger.finish(c, ctx, "SUCCESS", null, null, panelId, inputIds, metricsJson);
                        c.commit();
                    } catch (SQLException | RuntimeException e) {
                        try { c.rollback(); } catch (SQLException ignored) {}
                        throw e;
                    }
                }
                System.out.println("FACTOR_PANEL_OK panelId=" + panelId + " rowCount=" + rowCount
                        + " ok=" + out.okCount() + " anomaly=" + out.anomalyCount());
                return 0;
            } catch (Throwable t) {
                String ec = t instanceof R2JobException re ? re.errorCode() : "SPARK_JOB_FAILED";
                String msg = t.getMessage() == null ? t.toString() : t.getMessage();
                try {
                    failPanel(db, ctx, panelId, ec, msg, B3Time.now());
                } catch (Exception fe) {
                    R2RunLedger.markFailed(db, ctx, ec, msg);
                    System.err.println("WARN failPanel cleanup failed: " + fe.getMessage());
                }
                System.err.println("FACTOR_PANEL_FAILED panelId=" + panelId + " ERROR_CODE=" + ec + ": " + msg);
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

    private static void failPanel(B3Db.Settings db, R2RunLedger.AttemptContext ctx, String panelId,
                                  String errorCode, String errorMsg, LocalDateTime now) throws SQLException {
        try (Connection c = R2Db.connect(db)) {
            c.setAutoCommit(false);
            try {
                R2ResultWriters.deletePanelValues(c, panelId);
                R2Db.update(c, "UPDATE quant_factor_panel SET status='FAILED', error_code=?, error_msg=?, " +
                        "finished_at=? WHERE panel_id=?",
                        R2RunLedger.trunc(errorCode, 64), R2RunLedger.trunc(errorMsg, 500), now, panelId);
                String metrics = B3Json.write(Map.of("errorCode", errorCode));
                R2RunLedger.finish(c, ctx, "FAILED", errorCode, errorMsg, panelId, null, metrics);
                c.commit();
            } catch (SQLException | RuntimeException e) {
                try { c.rollback(); } catch (SQLException ignored) {}
                throw e;
            }
        }
    }
}