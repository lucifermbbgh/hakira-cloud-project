package com.hakira.ledger.spark.job;

import com.hakira.ledger.spark.b3.B3Db;
import com.hakira.ledger.spark.b3.B3Json;
import com.hakira.ledger.spark.b3.B3Time;
import com.hakira.ledger.spark.r2.engine.BacktestEngine;
import com.hakira.ledger.spark.r2.engine.BacktestFeeModel;
import com.hakira.ledger.spark.r2.engine.BacktestMetrics;
import com.hakira.ledger.spark.r2.engine.BacktestResultHasher;
import com.hakira.ledger.spark.r2.engine.StrategySignalEvaluator;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE3-08 ResearchBacktestJob（--backtestId <id> [--triggeredBy who]）。 */
public class ResearchBacktestJob {
    private static final List<String> BACKTEST_LIMITATIONS = List.of(
            "BACKTEST_CORPORATE_ACTIONS_NOT_MODELED", "BACKTEST_DIVIDENDS_IGNORED",
            "BACKTEST_SLIPPAGE_NOT_MODELED", "BACKTEST_INTRADAY_NOT_MODELED",
            "BACKTEST_NO_ACCOUNTING_CHAIN", "BACKTEST_FEES_SIMPLIFIED_V1");

    public static void main(String[] args) {
        int code;
        try { code = run(args); }
        catch (IllegalArgumentException e) { System.err.println("INVALID_ARGUMENT: " + e.getMessage()); code = 2; }
        catch (Throwable t) { System.err.println("BACKTEST failed: " + t); t.printStackTrace(System.err); code = 1; }
        if (code != 0) System.exit(code);
    }

    public static int run(String[] args) throws Exception {
        R2JobArgs a = R2JobArgs.parse(args, "backtestId");
        String backtestId = a.id();
        B3Db.Settings db = B3Db.fromEnv();
        Map<String, Object> run = loadRun(db, backtestId);
        if (run == null) { System.err.println("BACKTEST_NOT_FOUND " + backtestId); return 2; }
        if ("SUCCESS".equals(R2Db.str(run, "status"))) {
            System.out.println("BACKTEST_OK backtestId=" + backtestId + " alreadySuccess=true");
            return 0;
        }
        String lockName = R2Locks.backtestLock(backtestId);
        try (R2Locks.Lock lock = R2Locks.Lock.tryAcquire(db, lockName)) {
            if (lock == null) { System.out.println("LOCK_BUSY " + lockName); return 3; }
            Map<String, Object> dataset0 = loadOne(db, "quant_dataset_version", "dataset_version_id",
                    R2Db.str(run, "dataset_version_id"));
            LocalDate tradeDate = dataset0 != null ? R2Db.date(dataset0, "as_of_date")
                    : R2Db.date(run, "end_date");
            LocalDateTime cutoff = B3Time.now();
            R2RunLedger.AttemptContext ctx = R2RunLedger.begin(db, "P3_R2_BT:" + backtestId,
                    "BACKTEST", tradeDate, "QPR-" + backtestId, backtestId, cutoff, a.triggeredBy());
            long t0 = System.currentTimeMillis();
            try {
                if (!lock.verifyOwner()) throw new IllegalStateException("R2 lock owner lost");
                try (Connection c = R2Db.connect(db)) {
                    R2Db.update(c, "UPDATE quant_backtest_run SET status='RUNNING', started_at=?, " +
                            "error_code=NULL, error_msg=NULL, finished_at=NULL WHERE backtest_id=?",
                            B3Time.now(), backtestId);
                }
                run = loadRun(db, backtestId);
                BacktestPrepared p = prepare(db, run);
                BacktestEngine.Outcome outcome = BacktestEngine.run(p.input);

                int K = p.input.tradingDays().size() - 1;
                Map<String, Object> metrics = outcome.metrics();
                List<Object> mergedWarnings = new ArrayList<>(R2Db.list(R2Db.str(run, "warnings_json")));
                for (Map<String, Object> w : outcome.warnings()) addWarning(mergedWarnings, w);
                if (K < 60) {
                    Map<String, Object> w = new LinkedHashMap<>();
                    w.put("code", "SHORT_BACKTEST_WINDOW"); w.put("message", "K<60");
                    addWarning(mergedWarnings, w);
                }
                if (BacktestMetrics.filledOrderCount(metrics) < 20) {
                    Map<String, Object> w = new LinkedHashMap<>();
                    w.put("code", "FEW_TRADES"); w.put("message", "filledOrderCount<20");
                    addWarning(mergedWarnings, w);
                }
                List<String> mergedLimits = new ArrayList<>();
                for (Object o : R2Db.list(R2Db.str(run, "limitations_json"))) {
                    if (o != null) mergedLimits.add(String.valueOf(o));
                }
                for (String s : BACKTEST_LIMITATIONS) if (!mergedLimits.contains(s)) mergedLimits.add(s);
                if ("ALL_A_SHARE".equals(p.universeKind)) {
                    for (String s : List.of("SURVIVORSHIP_BIAS_RISK", "UNIVERSE_FROZEN_AT_ASOF")) {
                        if (!mergedLimits.contains(s)) mergedLimits.add(s);
                    }
                }
                String resultHash = BacktestResultHasher.resultHash(R2Db.str(run, "input_checksum"),
                        metrics, outcome.equity(), outcome.trades());
                LocalDateTime finished = B3Time.now();
                Map<String, Object> attMetrics = new LinkedHashMap<>();
                attMetrics.put("backtestId", backtestId);
                attMetrics.put("resultHash", resultHash);
                attMetrics.put("finalEquity", metrics.get("finalEquity"));
                attMetrics.put("equityRows", outcome.equity().size());
                attMetrics.put("tradeRows", outcome.trades().size());
                attMetrics.put("positionRows", outcome.positions().size());
                attMetrics.put("filledOrderCount", metrics.get("filledOrderCount"));
                attMetrics.put("durationMs", System.currentTimeMillis() - t0);
                String metricsJson = B3Json.write(attMetrics);
                List<String> ids = new ArrayList<>();
                ids.add(R2Db.str(run, "dataset_version_id"));
                ids.add(R2Db.str(run, "universe_snapshot_id"));
                ids.addAll(p.panelIds);
                String inputIds = B3Json.write(ids);

                try (Connection c = R2Db.connect(db)) {
                    c.setAutoCommit(false);
                    try {
                        if (!lock.verifyOwner()) throw new IllegalStateException("R2 lock owner lost before write");
                        R2ResultWriters.deleteBacktestResults(c, backtestId);
                        R2ResultWriters.insertBacktestEquity(c, backtestId, outcome.equity());
                        R2ResultWriters.insertBacktestTrades(c, backtestId, outcome.trades());
                        R2ResultWriters.insertBacktestPositions(c, backtestId, outcome.positions());
                        R2Db.update(c, "UPDATE quant_backtest_run SET metrics_json=?, warnings_json=?," +
                                "limitations_json=?, result_hash=?, status='SUCCESS', error_code=NULL," +
                                "error_msg=NULL, finished_at=? WHERE backtest_id=?",
                                B3Json.write(metrics), B3Json.write(mergedWarnings), B3Json.write(mergedLimits),
                                resultHash, finished, backtestId);
                        R2RunLedger.finish(c, ctx, "SUCCESS", null, null, backtestId, inputIds, metricsJson);
                        c.commit();
                    } catch (SQLException | RuntimeException e) {
                        try { c.rollback(); } catch (SQLException ignored) {}
                        throw e;
                    }
                }
                System.out.println("BACKTEST_OK backtestId=" + backtestId + " K=" + K
                        + " equityRows=" + outcome.equity().size() + " tradeRows=" + outcome.trades().size()
                        + " resultHash=" + resultHash);
                return 0;
            } catch (Throwable t) {
                String ec = t instanceof R2JobException re ? re.errorCode() : "SPARK_JOB_FAILED";
                String msg = t.getMessage() == null ? t.toString() : t.getMessage();
                try { failBacktest(db, ctx, backtestId, ec, msg, B3Time.now()); }
                catch (Exception fe) {
                    R2RunLedger.markFailed(db, ctx, ec, msg);
                    System.err.println("WARN failBacktest cleanup failed: " + fe.getMessage());
                }
                System.err.println("BACKTEST_FAILED backtestId=" + backtestId
                        + " ERROR_CODE=" + ec + ": " + msg);
                return 1;
            }
        }
    }

    private record BacktestPrepared(BacktestEngine.Input input, List<String> panelIds, String universeKind) {}

    private static BacktestPrepared prepare(B3Db.Settings db, Map<String, Object> run) throws Exception {
        String backtestId = R2Db.str(run, "backtest_id");
        String strategyId = R2Db.str(run, "strategy_version_id");
        String strategyHash = R2Db.str(run, "strategy_definition_hash");
        String datasetId = R2Db.str(run, "dataset_version_id");
        String universeId = R2Db.str(run, "universe_snapshot_id");
        LocalDate startDate = R2Db.date(run, "start_date");
        LocalDate endDate = R2Db.date(run, "end_date");

        Map<String, Object> strategy;
        Map<String, Object> dataset;
        Map<String, Object> universe;
        try (Connection c = R2Db.connect(db)) {
            strategy = R2Db.one(c, "SELECT * FROM quant_strategy_version WHERE strategy_version_id=?", strategyId);
            dataset = R2Db.one(c, "SELECT * FROM quant_dataset_version WHERE dataset_version_id=?", datasetId);
            universe = R2Db.one(c, "SELECT * FROM quant_universe_snapshot WHERE universe_snapshot_id=?", universeId);
        }
        if (strategy == null) throw new R2JobException("STRATEGY_VERSION_NOT_FOUND", strategyId);
        if (!strategyHash.equals(R2Db.str(strategy, "definition_hash"))) {
            throw new R2JobException("STRATEGY_DEFINITION_INVALID", strategyId);
        }
        if (dataset == null) throw new R2JobException("DATASET_VERSION_NOT_FOUND", datasetId);
        if (!"PUBLISHED".equals(R2Db.str(dataset, "status"))
                || "FAIL".equals(R2Db.str(dataset, "quality_status"))) {
            throw new R2JobException("DATASET_VERSION_NOT_PUBLISHED", datasetId);
        }
        if (universe == null || !"PUBLISHED".equals(R2Db.str(universe, "status"))) {
            throw new R2JobException("UNIVERSE_SNAPSHOT_NOT_FOUND", universeId);
        }
        if (!datasetId.equals(R2Db.str(universe, "dataset_version_id"))
                || !R2Db.date(dataset, "as_of_date").equals(R2Db.date(universe, "as_of_date"))) {
            throw new R2JobException("UNIVERSE_ASOF_MISMATCH", "universe/dataset mismatch");
        }
        LocalDate dsFrom = R2Db.date(dataset, "date_from");
        LocalDate dsAsOf = R2Db.date(dataset, "as_of_date");
        if (!startDate.isBefore(endDate)) {
            throw new R2JobException("BACKTEST_WINDOW_TOO_SHORT", "startDate>=endDate");
        }
        if (startDate.isBefore(dsFrom) || endDate.isAfter(dsAsOf)) {
            throw new R2JobException("DATE_OUT_OF_DATASET_RANGE", "window outside dataset");
        }

        List<LocalDate> tradingDays = new ArrayList<>();
        List<String> universeCodes = new ArrayList<>();
        try (Connection c = R2Db.connect(db)) {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT trade_date FROM market_calendar WHERE is_open=1 AND trade_date BETWEEN ? AND ? ORDER BY trade_date")) {
                ps.setString(1, startDate.toString()); ps.setString(2, endDate.toString());
                try (ResultSet rs = ps.executeQuery()) { while (rs.next()) tradingDays.add(rs.getDate(1).toLocalDate()); }
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT code FROM quant_universe_snapshot_item WHERE universe_snapshot_id=? ORDER BY code")) {
                ps.setString(1, universeId);
                try (ResultSet rs = ps.executeQuery()) { while (rs.next()) universeCodes.add(rs.getString(1)); }
            }
        }
        if (tradingDays.size() < 2 || !tradingDays.get(0).equals(startDate)
                || !tradingDays.get(tradingDays.size() - 1).equals(endDate)) {
            throw new R2JobException("CALENDAR_NOT_COVERED", "calendar does not match start/end");
        }
        if (universeCodes.isEmpty()) throw new R2JobException("EMPTY_UNIVERSE", universeId);

        StrategySignalEvaluator.StrategySpec spec =
                StrategySignalEvaluator.parseSpec(R2Db.map(R2Db.str(run, "strategy_spec_json")));
        if (!"NEXT_OPEN".equals(R2Db.str(run, "execution_policy"))
                || !"MARKET".equals(R2Db.str(run, "order_type"))
                || !"DAY".equals(R2Db.str(run, "tif"))) {
            throw new R2JobException("BACKTEST_EXECUTION_NOT_SUPPORTED", "execution policy/order/tif");
        }

        List<String> panelIds = new ArrayList<>();
        for (Object o : R2Db.list(R2Db.str(run, "factor_panel_ids_json"))) panelIds.add(String.valueOf(o));
        panelIds.sort(String::compareTo);
        if (new HashSet<>(panelIds).size() != panelIds.size()) {
            throw new R2JobException("FACTOR_PANEL_SET_MISMATCH", "duplicate factorPanelIds");
        }
        Map<String, Map<LocalDate, Map<String, BigDecimal>>> factorValues = new LinkedHashMap<>();
        List<R2Checksums.PanelRef> panelRefs = new ArrayList<>();
        Set<String> panelMetricKeys = new HashSet<>();
        for (String pid : panelIds) {
            Map<String, Object> panel;
            try (Connection c = R2Db.connect(db)) {
                panel = R2Db.one(c, "SELECT * FROM quant_factor_panel WHERE panel_id=?", pid);
            }
            if (panel == null) throw new R2JobException("FACTOR_PANEL_SET_MISMATCH", "missing panel " + pid);
            if (!"SUCCESS".equals(R2Db.str(panel, "status"))) {
                throw new R2JobException("FACTOR_PANEL_NOT_SUCCESS", pid);
            }
            if (!datasetId.equals(R2Db.str(panel, "dataset_version_id"))
                    || !universeId.equals(R2Db.str(panel, "universe_snapshot_id"))
                    || R2Db.date(panel, "date_from").isAfter(startDate)
                    || R2Db.date(panel, "date_to").isBefore(endDate)) {
                throw new R2JobException("FACTOR_PANEL_MISMATCH", pid);
            }
            String mc = R2Db.str(panel, "metric_code");
            String mv = R2Db.str(panel, "metric_version");
            Map<String, Object> mver;
            try (Connection c = R2Db.connect(db)) {
                mver = R2Db.one(c, "SELECT * FROM quant_metric_version WHERE metric_code=? AND version=?", mc, mv);
            }
            if (mver == null || !R2Db.str(panel, "definition_hash").equals(R2Db.str(mver, "definition_hash"))) {
                throw new R2JobException("FACTOR_PANEL_MISMATCH", pid + " metric version");
            }
            String metricKey = mc + "@" + mv;
            if (factorValues.containsKey(metricKey) || !panelMetricKeys.add(metricKey)) {
                throw new R2JobException("FACTOR_PANEL_SET_MISMATCH", "duplicate metric key " + metricKey);
            }
            panelRefs.add(new R2Checksums.PanelRef(pid, R2Db.str(panel, "input_checksum")));

            Map<LocalDate, Map<String, BigDecimal>> byDate = new HashMap<>();
            try (Connection c = R2Db.connect(db); PreparedStatement ps = c.prepareStatement(
                    "SELECT trade_date,code,value FROM quant_factor_panel_value WHERE panel_id=? " +
                    "AND value_status='OK' AND value IS NOT NULL AND trade_date BETWEEN ? AND ?")) {
                ps.setString(1, pid); ps.setString(2, startDate.toString()); ps.setString(3, endDate.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        byDate.computeIfAbsent(rs.getDate(1).toLocalDate(), k -> new HashMap<>())
                                .put(rs.getString(2), rs.getBigDecimal(3));
                    }
                }
            }
            factorValues.put(metricKey, byDate);
        }
        Set<String> required = new HashSet<>();
        for (StrategySignalEvaluator.Item it : spec.items()) required.add(StrategySignalEvaluator.metricKey(it));
        if (!required.equals(panelMetricKeys)) {
            throw new R2JobException("FACTOR_PANEL_SET_MISMATCH", "required=" + required + " panels=" + panelMetricKeys);
        }

        Map<LocalDate, Map<String, BacktestEngine.Bar>> bars = new HashMap<>();
        try (Connection c = R2Db.connect(db)) {
            String sql = "SELECT b.code,b.trade_date,b.open,b.close,b.volume,b.trade_status " +
                    "FROM market_daily_bar b JOIN quant_universe_snapshot_item u " +
                    "ON u.universe_snapshot_id=? AND u.code=b.code " +
                    "WHERE b.trade_date BETWEEN ? AND ? ORDER BY b.trade_date ASC,b.code ASC";
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                ps.setString(1, universeId); ps.setString(2, startDate.toString()); ps.setString(3, endDate.toString());
                ps.setFetchSize(Integer.MIN_VALUE);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        bars.computeIfAbsent(rs.getDate(2).toLocalDate(), k -> new HashMap<>())
                                .put(rs.getString(1), new BacktestEngine.Bar(rs.getString(1),
                                        rs.getDate(2).toLocalDate(), rs.getBigDecimal(3), rs.getBigDecimal(4),
                                        rs.getObject(5) == null ? null : rs.getLong(5), rs.getString(6)));
                    }
                }
            }
        }

        Map<String, Object> benchmark;
        try (Connection c = R2Db.connect(db)) {
            benchmark = R2Db.one(c, "SELECT * FROM quant_benchmark WHERE benchmark_code=?",
                    R2Db.str(run, "benchmark_code"));
        }
        if (benchmark == null) throw new R2JobException("BENCHMARK_NOT_FOUND", R2Db.str(run, "benchmark_code"));
        if (!"ACTIVE".equals(R2Db.str(benchmark, "status"))
                || !"INDEX".equals(R2Db.str(benchmark, "benchmark_type"))) {
            throw new R2JobException("UNSUPPORTED_BENCHMARK_TYPE", R2Db.str(run, "benchmark_code"));
        }
        if (!R2Db.str(run, "benchmark_method_version").equals(R2Db.str(benchmark, "method_version"))) {
            throw new R2JobException("BENCHMARK_METHOD_MISMATCH", "method version");
        }
        String indexCode = R2Db.str(benchmark, "index_code");
        Map<String, Object> bparams = R2Db.map(R2Db.str(run, "benchmark_params_json"));
        if (bparams.get("indexCode") != null) indexCode = String.valueOf(bparams.get("indexCode"));
        Map<LocalDate, BigDecimal> benchmarkClose = new HashMap<>();
        try (Connection c = R2Db.connect(db); PreparedStatement ps = c.prepareStatement(
                "SELECT trade_date,close FROM market_index_bar WHERE index_code=? " +
                "AND trade_date BETWEEN ? AND ? AND close IS NOT NULL ORDER BY trade_date")) {
            ps.setString(1, indexCode); ps.setString(2, dsFrom.toString()); ps.setString(3, dsAsOf.toString());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) benchmarkClose.put(rs.getDate(1).toLocalDate(), rs.getBigDecimal(2));
            }
        }

        Map<String, Object> initState = R2Db.map(R2Db.str(run, "initial_portfolio_state_json"));
        BigDecimal cash = decObj(initState.get("cash"));
        List<BacktestEngine.InitialPosition> initPositions = new ArrayList<>();
        if (initState.get("positions") instanceof List<?> plist) {
            for (Object o : plist) {
                Map<?, ?> m = (Map<?, ?>) o;
                String code = String.valueOf(m.get("code"));
                int qty = ((Number) m.get("qty")).intValue();
                initPositions.add(new BacktestEngine.InitialPosition(code, qty, decObj(m.get("avgCost"))));
            }
        }
        if (cash == null) throw new R2JobException("INVALID_INITIAL_STATE", "cash missing");
        BacktestFeeModel feeModel = BacktestFeeModel.parse(R2Db.map(R2Db.str(run, "fee_model_json")));
        BigDecimal participation = R2Db.dec(run, "participation_rate");

        String computedInput = R2Checksums.backtestInput(strategyId, strategyHash, datasetId,
                R2Db.str(dataset, "checksum"), universeId, R2Db.str(universe, "checksum"), panelRefs,
                startDate, endDate, R2Db.str(run, "benchmark_code"),
                R2Db.str(run, "benchmark_method_version"),
                R2CanonicalJson.canonicalJson(R2Db.str(run, "benchmark_params_json")),
                R2CanonicalJson.canonicalJson(R2Db.str(run, "initial_portfolio_state_json")),
                participation,
                R2CanonicalJson.canonicalJson(R2Db.str(run, "fee_model_json")),
                R2Db.str(run, "execution_policy"), R2Db.str(run, "order_type"),
                R2Db.str(run, "tif"), R2Db.str(run, "engine_version"));
        if (!computedInput.equals(R2Db.str(run, "input_checksum"))) {
            throw new R2JobException("INPUT_CHECKSUM_MISMATCH", computedInput);
        }

        BacktestEngine.Input input = new BacktestEngine.Input(tradingDays, universeCodes, bars,
                factorValues, spec, cash, initPositions, R2Db.dec(run, "initial_equity"),
                participation, feeModel, benchmarkClose);
        return new BacktestPrepared(input, panelIds, R2Db.str(universe, "universe_kind"));
    }

    private static void addWarning(List<Object> warnings, Map<String, Object> w) {
        String cw = R2CanonicalJson.canonical(w);
        String code = String.valueOf(w.get("code"));
        for (Object e : warnings) {
            if (e instanceof Map<?, ?> m && code.equals(String.valueOf(m.get("code")))) return;
        }
        warnings.add(w);
    }

    private static BigDecimal decObj(Object v) {
        if (v == null) return null;
        if (v instanceof BigDecimal bd) return bd;
        return new BigDecimal(String.valueOf(v));
    }

    private static Map<String, Object> loadRun(B3Db.Settings db, String id) throws SQLException {
        try (Connection c = R2Db.connect(db)) {
            return R2Db.one(c, "SELECT * FROM quant_backtest_run WHERE backtest_id=?", id);
        }
    }

    private static Map<String, Object> loadOne(B3Db.Settings db, String table, String keyCol, String id)
            throws SQLException {
        try (Connection c = R2Db.connect(db)) {
            return R2Db.one(c, "SELECT * FROM " + table + " WHERE " + keyCol + "=?", id);
        }
    }

    private static void failBacktest(B3Db.Settings db, R2RunLedger.AttemptContext ctx, String backtestId,
                                     String errorCode, String errorMsg, LocalDateTime now) throws SQLException {
        try (Connection c = R2Db.connect(db)) {
            c.setAutoCommit(false);
            try {
                R2ResultWriters.deleteBacktestResults(c, backtestId);
                R2Db.update(c, "UPDATE quant_backtest_run SET status='FAILED', error_code=?, error_msg=?," +
                        "finished_at=? WHERE backtest_id=?",
                        R2RunLedger.trunc(errorCode, 64), R2RunLedger.trunc(errorMsg, 500), now, backtestId);
                R2RunLedger.finish(c, ctx, "FAILED", errorCode, errorMsg, backtestId, null,
                        B3Json.write(Map.of("errorCode", errorCode)));
                c.commit();
            } catch (SQLException | RuntimeException e) {
                try { c.rollback(); } catch (SQLException ignored) {}
                throw e;
            }
        }
    }
}