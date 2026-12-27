package com.hakira.ledger.quant.research.r2.mapper;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE3-08 R2 仓储：13 张新表 + 只读 3-07/行情/决策查询（全部 JdbcTemplate；不写 3-07/旧表）。 */
@Repository
@RequiredArgsConstructor
public class R2Repository {
    private final JdbcTemplate jdbc;

    private static final Set<String> COUNT_TABLES = Set.of("quant_factor_panel", "quant_factor_validation",
            "quant_factor_correlation", "quant_strategy_version", "quant_backtest_run", "quant_experiment", "quant_research_report");

    private static final String PANEL_COLS = "panel_id, metric_code, metric_version, definition_hash, dataset_version_id, " +
            "universe_snapshot_id, date_from, date_to, engine_version, input_checksum, universe_size, trade_day_count, " +
            "row_count, ok_count, missing_count, invalid_count, anomaly_count, coverage_ratio, missing_reasons_json, stats_json, " +
            "warnings_json, limitations_json, status, error_code, error_msg, created_by, created_at, started_at, finished_at";
    private static final String VALIDATION_COLS = "validation_id, panel_id, metric_code, metric_version, definition_hash, " +
            "dataset_version_id, universe_snapshot_id, date_from, date_to, horizons_json, quantile_count, min_obs, min_dates, " +
            "forward_return_method, engine_version, input_checksum, sample_status, warnings_json, limitations_json, result_hash, " +
            "reproduce_of, status, error_code, error_msg, request_id, request_hash, created_by, created_at, started_at, finished_at";
    private static final String CORRELATION_COLS = "correlation_id, panel_a_id, panel_b_id, metric_a_code, metric_a_version, " +
            "metric_a_definition_hash, metric_b_code, metric_b_version, metric_b_definition_hash, dataset_version_id, " +
            "universe_snapshot_id, date_from, date_to, method, min_obs, min_dates, engine_version, input_checksum, n_dates, n_obs, " +
            "mean_corr, std_corr, min_corr, max_corr, positive_ratio, sample_status, daily_corr_json, warnings_json, limitations_json, " +
            "result_hash, reproduce_of, status, error_code, error_msg, request_id, request_hash, created_by, created_at, started_at, finished_at";
    private static final String STRATEGY_COLS = "strategy_version_id, strategy_name, description, version_no, " +
            "previous_strategy_version_id, rule_type, logic_op, top_n, weighting, source_rule_id, source_rule_version, " +
            "spec_json, definition_hash, status, created_by, created_at";
    private static final String BACKTEST_COLS = "backtest_id, strategy_version_id, strategy_definition_hash, strategy_spec_json, " +
            "dataset_version_id, universe_snapshot_id, factor_panel_ids_json, start_date, end_date, benchmark_code, " +
            "benchmark_method_version, benchmark_params_json, initial_portfolio_state_json, initial_equity, participation_rate, " +
            "fee_model_json, execution_policy, order_type, tif, engine_version, input_checksum, status, error_code, error_msg, " +
            "metrics_json, warnings_json, limitations_json, reproduce_of, result_hash, request_id, request_hash, created_by, " +
            "created_at, started_at, finished_at";
    private static final String EXPERIMENT_COLS = "experiment_id, experiment_group_id, version_no, previous_experiment_id, " +
            "status, schema_version, title, hypothesis, falsification_condition, primary_metric, success_criteria_json, min_samples, " +
            "sample_unit, window_start_date, window_end_date, dataset_version_id, universe_snapshot_id, strategy_version_id, " +
            "backtest_run_id, benchmark_json, warnings_json, limitations_json, spec_json, definition_hash, registered_by, " +
            "registered_at, request_id, request_hash";
    private static final String REPORT_COLS = "report_id, report_type, ref_id, title, schema_version, payload_json, markdown, " +
            "report_hash, limitations_json, generated_by, generated_at";

    private static Object d(LocalDate v) { return v == null ? null : java.sql.Date.valueOf(v); }
    private static Object dt(LocalDate v) { return d(v); }

    public long countAll(String table) {
        if (!COUNT_TABLES.contains(table)) throw new IllegalArgumentException("table");
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class);
        return n == null ? 0L : n;
    }

    /** 通用 INSERT（表/列名均为代码常量或内部构造；不接收外部输入）。 */
    public int insertRow(String table, Map<String, Object> row) {
        List<String> cols = new ArrayList<>(row.keySet());
        StringBuilder sql = new StringBuilder("INSERT INTO ").append(table).append(" (").append(String.join(",", cols)).append(") VALUES (");
        for (int i = 0; i < cols.size(); i++) { if (i > 0) sql.append(','); sql.append('?'); }
        sql.append(')');
        Object[] args = new Object[cols.size()];
        for (int i = 0; i < cols.size(); i++) args[i] = row.get(cols.get(i));
        return jdbc.update(sql.toString(), args);
    }

    // ================= FactorPanel =================
    public Map<String, Object> findPanel(String panelId) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT " + PANEL_COLS + " FROM quant_factor_panel WHERE panel_id=?", panelId);
        return l.isEmpty() ? null : l.get(0);
    }
    public Map<String, Object> findReusablePanel(String inputChecksum) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT " + PANEL_COLS + " FROM quant_factor_panel WHERE input_checksum=? " +
                "AND status IN ('REQUESTED','RUNNING','SUCCESS') ORDER BY created_at DESC, panel_id DESC LIMIT 1", inputChecksum);
        return l.isEmpty() ? null : l.get(0);
    }
    public int insertPanel(Map<String, Object> row) { return insertRow("quant_factor_panel", row); }
    public List<Map<String, Object>> listPanels(String metricCode, String datasetVersionId, String universeSnapshotId, String status,
                                                LocalDate dateFrom, LocalDate dateTo, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT " + PANEL_COLS + " FROM quant_factor_panel WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (metricCode != null) { sql.append(" AND metric_code=?"); args.add(metricCode); }
        if (datasetVersionId != null) { sql.append(" AND dataset_version_id=?"); args.add(datasetVersionId); }
        if (universeSnapshotId != null) { sql.append(" AND universe_snapshot_id=?"); args.add(universeSnapshotId); }
        if (status != null) { sql.append(" AND status=?"); args.add(status); }
        if (dateFrom != null) { sql.append(" AND date_from>=?"); args.add(d(dateFrom)); }
        if (dateTo != null) { sql.append(" AND date_to<=?"); args.add(d(dateTo)); }
        sql.append(" ORDER BY created_at DESC, panel_id DESC LIMIT ? OFFSET ?"); args.add(limit); args.add(offset);
        return jdbc.queryForList(sql.toString(), args.toArray());
    }
    public long countPanels(String metricCode, String datasetVersionId, String universeSnapshotId, String status,
                            LocalDate dateFrom, LocalDate dateTo) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM quant_factor_panel WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (metricCode != null) { sql.append(" AND metric_code=?"); args.add(metricCode); }
        if (datasetVersionId != null) { sql.append(" AND dataset_version_id=?"); args.add(datasetVersionId); }
        if (universeSnapshotId != null) { sql.append(" AND universe_snapshot_id=?"); args.add(universeSnapshotId); }
        if (status != null) { sql.append(" AND status=?"); args.add(status); }
        if (dateFrom != null) { sql.append(" AND date_from>=?"); args.add(d(dateFrom)); }
        if (dateTo != null) { sql.append(" AND date_to<=?"); args.add(d(dateTo)); }
        Long n = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }
    public List<Map<String, Object>> panelValues(String panelId, LocalDate tradeDate, String code, String status,
                                                 Boolean anomalyOnly, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT trade_date, code, value, value_status, reason_code, anomaly_flags_json " +
                "FROM quant_factor_panel_value WHERE panel_id=?");
        List<Object> args = new ArrayList<>(); args.add(panelId);
        if (tradeDate != null) { sql.append(" AND trade_date=?"); args.add(d(tradeDate)); }
        if (code != null) { sql.append(" AND code=?"); args.add(code); }
        if (status != null) { sql.append(" AND value_status=?"); args.add(status); }
        if (Boolean.TRUE.equals(anomalyOnly)) { sql.append(" AND anomaly_flags_json IS NOT NULL"); }
        sql.append(" ORDER BY trade_date ASC, code ASC LIMIT ? OFFSET ?"); args.add(limit); args.add(offset);
        return jdbc.queryForList(sql.toString(), args.toArray());
    }
    public long countPanelValues(String panelId, LocalDate tradeDate, String code, String status, Boolean anomalyOnly) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM quant_factor_panel_value WHERE panel_id=?");
        List<Object> args = new ArrayList<>(); args.add(panelId);
        if (tradeDate != null) { sql.append(" AND trade_date=?"); args.add(d(tradeDate)); }
        if (code != null) { sql.append(" AND code=?"); args.add(code); }
        if (status != null) { sql.append(" AND value_status=?"); args.add(status); }
        if (Boolean.TRUE.equals(anomalyOnly)) { sql.append(" AND anomaly_flags_json IS NOT NULL"); }
        Long n = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }

    // ================= FactorValidation =================
    public Map<String, Object> findValidation(String id) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT " + VALIDATION_COLS + " FROM quant_factor_validation WHERE validation_id=?", id);
        return l.isEmpty() ? null : l.get(0);
    }
    public Map<String, Object> findReusableValidation(String inputChecksum) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT " + VALIDATION_COLS + " FROM quant_factor_validation WHERE input_checksum=? " +
                "AND status IN ('REQUESTED','RUNNING','SUCCESS') ORDER BY created_at ASC, validation_id ASC LIMIT 1", inputChecksum);
        return l.isEmpty() ? null : l.get(0);
    }
    public Map<String, Object> findValidationByRequestId(String requestId) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT " + VALIDATION_COLS + " FROM quant_factor_validation WHERE request_id=?", requestId);
        return l.isEmpty() ? null : l.get(0);
    }
    public int insertValidation(Map<String, Object> row) { return insertRow("quant_factor_validation", row); }
    public List<Map<String, Object>> listValidations(String panelId, String metricCode, String status, String sampleStatus, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT " + VALIDATION_COLS + " FROM quant_factor_validation WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (panelId != null) { sql.append(" AND panel_id=?"); args.add(panelId); }
        if (metricCode != null) { sql.append(" AND metric_code=?"); args.add(metricCode); }
        if (status != null) { sql.append(" AND status=?"); args.add(status); }
        if (sampleStatus != null) { sql.append(" AND sample_status=?"); args.add(sampleStatus); }
        sql.append(" ORDER BY created_at DESC, validation_id DESC LIMIT ? OFFSET ?"); args.add(limit); args.add(offset);
        return jdbc.queryForList(sql.toString(), args.toArray());
    }
    public long countValidations(String panelId, String metricCode, String status, String sampleStatus) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM quant_factor_validation WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (panelId != null) { sql.append(" AND panel_id=?"); args.add(panelId); }
        if (metricCode != null) { sql.append(" AND metric_code=?"); args.add(metricCode); }
        if (status != null) { sql.append(" AND status=?"); args.add(status); }
        if (sampleStatus != null) { sql.append(" AND sample_status=?"); args.add(sampleStatus); }
        Long n = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }
    public List<Map<String, Object>> validationHorizons(String validationId) {
        return jdbc.queryForList("SELECT horizon_days, n_dates, n_obs, n_dates_quantile, mean_ic, median_ic, std_ic, icir, " +
                "positive_ic_ratio, mean_rank_ic, median_rank_ic, std_rank_ic, rank_icir, positive_rank_ic_ratio, mean_top_return, " +
                "mean_bottom_return, mean_long_short_return, quantile_mean_returns_json, sample_status, reasons_json " +
                "FROM quant_factor_validation_horizon WHERE validation_id=? ORDER BY horizon_days ASC", validationId);
    }
    public List<Map<String, Object>> validationDaily(String validationId, Integer horizonDays, LocalDate from, LocalDate to, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT signal_date, horizon_days, entry_date, exit_date, n, ic, rank_ic, reason_code, " +
                "quantile_returns_json, top_return, bottom_return, long_short_return FROM quant_factor_validation_daily WHERE validation_id=?");
        List<Object> args = new ArrayList<>(); args.add(validationId);
        if (horizonDays != null) { sql.append(" AND horizon_days=?"); args.add(horizonDays); }
        if (from != null) { sql.append(" AND signal_date>=?"); args.add(d(from)); }
        if (to != null) { sql.append(" AND signal_date<=?"); args.add(d(to)); }
        sql.append(" ORDER BY signal_date ASC, horizon_days ASC LIMIT ? OFFSET ?"); args.add(limit); args.add(offset);
        return jdbc.queryForList(sql.toString(), args.toArray());
    }
    public long countValidationDaily(String validationId, Integer horizonDays, LocalDate from, LocalDate to) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM quant_factor_validation_daily WHERE validation_id=?");
        List<Object> args = new ArrayList<>(); args.add(validationId);
        if (horizonDays != null) { sql.append(" AND horizon_days=?"); args.add(horizonDays); }
        if (from != null) { sql.append(" AND signal_date>=?"); args.add(d(from)); }
        if (to != null) { sql.append(" AND signal_date<=?"); args.add(d(to)); }
        Long n = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }

    // ================= FactorCorrelation =================
    public Map<String, Object> findCorrelation(String id) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT " + CORRELATION_COLS + " FROM quant_factor_correlation WHERE correlation_id=?", id);
        return l.isEmpty() ? null : l.get(0);
    }
    public Map<String, Object> findReusableCorrelation(String inputChecksum) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT " + CORRELATION_COLS + " FROM quant_factor_correlation WHERE input_checksum=? " +
                "AND status IN ('REQUESTED','RUNNING','SUCCESS') ORDER BY created_at ASC, correlation_id ASC LIMIT 1", inputChecksum);
        return l.isEmpty() ? null : l.get(0);
    }
    public Map<String, Object> findCorrelationByRequestId(String requestId) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT " + CORRELATION_COLS + " FROM quant_factor_correlation WHERE request_id=?", requestId);
        return l.isEmpty() ? null : l.get(0);
    }
    public int insertCorrelation(Map<String, Object> row) { return insertRow("quant_factor_correlation", row); }
    public List<Map<String, Object>> listCorrelations(String panelAId, String panelBId, String status, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT " + CORRELATION_COLS + " FROM quant_factor_correlation WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (panelAId != null) { sql.append(" AND panel_a_id=?"); args.add(panelAId); }
        if (panelBId != null) { sql.append(" AND panel_b_id=?"); args.add(panelBId); }
        if (status != null) { sql.append(" AND status=?"); args.add(status); }
        sql.append(" ORDER BY created_at DESC, correlation_id DESC LIMIT ? OFFSET ?"); args.add(limit); args.add(offset);
        return jdbc.queryForList(sql.toString(), args.toArray());
    }
    public long countCorrelations(String panelAId, String panelBId, String status) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM quant_factor_correlation WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (panelAId != null) { sql.append(" AND panel_a_id=?"); args.add(panelAId); }
        if (panelBId != null) { sql.append(" AND panel_b_id=?"); args.add(panelBId); }
        if (status != null) { sql.append(" AND status=?"); args.add(status); }
        Long n = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }

    // ================= StrategyVersion =================
    public Map<String, Object> findStrategy(String id) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT " + STRATEGY_COLS + " FROM quant_strategy_version WHERE strategy_version_id=?", id);
        return l.isEmpty() ? null : l.get(0);
    }
    public Map<String, Object> findStrategyByHash(String definitionHash) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT " + STRATEGY_COLS + " FROM quant_strategy_version WHERE definition_hash=?", definitionHash);
        return l.isEmpty() ? null : l.get(0);
    }
    public int insertStrategy(Map<String, Object> row) { return insertRow("quant_strategy_version", row); }
    public List<Map<String, Object>> listStrategies(String ruleType, String status, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT " + STRATEGY_COLS + " FROM quant_strategy_version WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (ruleType != null) { sql.append(" AND rule_type=?"); args.add(ruleType); }
        if (status != null) { sql.append(" AND status=?"); args.add(status); }
        sql.append(" ORDER BY created_at DESC, strategy_version_id DESC LIMIT ? OFFSET ?"); args.add(limit); args.add(offset);
        return jdbc.queryForList(sql.toString(), args.toArray());
    }
    public long countStrategies(String ruleType, String status) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM quant_strategy_version WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (ruleType != null) { sql.append(" AND rule_type=?"); args.add(ruleType); }
        if (status != null) { sql.append(" AND status=?"); args.add(status); }
        Long n = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }
    public Map<String, Object> findRule(String ruleId) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT rule_id, version FROM quant_rule WHERE rule_id=?", ruleId);
        return l.isEmpty() ? null : l.get(0);
    }

    // ================= Backtest =================
    public Map<String, Object> findBacktest(String id) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT " + BACKTEST_COLS + " FROM quant_backtest_run WHERE backtest_id=?", id);
        return l.isEmpty() ? null : l.get(0);
    }
    public Map<String, Object> findReusableBacktest(String inputChecksum) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT " + BACKTEST_COLS + " FROM quant_backtest_run WHERE input_checksum=? " +
                "AND status IN ('REQUESTED','RUNNING','SUCCESS') ORDER BY created_at ASC, backtest_id ASC LIMIT 1", inputChecksum);
        return l.isEmpty() ? null : l.get(0);
    }
    public Map<String, Object> findBacktestByRequestId(String requestId) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT " + BACKTEST_COLS + " FROM quant_backtest_run WHERE request_id=?", requestId);
        return l.isEmpty() ? null : l.get(0);
    }
    public int insertBacktest(Map<String, Object> row) { return insertRow("quant_backtest_run", row); }
    public List<Map<String, Object>> listBacktests(String strategyVersionId, String datasetVersionId, String universeSnapshotId,
                                                    String status, String inputChecksum, String reproduceOf, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT " + BACKTEST_COLS + " FROM quant_backtest_run WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (strategyVersionId != null) { sql.append(" AND strategy_version_id=?"); args.add(strategyVersionId); }
        if (datasetVersionId != null) { sql.append(" AND dataset_version_id=?"); args.add(datasetVersionId); }
        if (universeSnapshotId != null) { sql.append(" AND universe_snapshot_id=?"); args.add(universeSnapshotId); }
        if (status != null) { sql.append(" AND status=?"); args.add(status); }
        if (inputChecksum != null) { sql.append(" AND input_checksum=?"); args.add(inputChecksum); }
        if (reproduceOf != null) { sql.append(" AND reproduce_of=?"); args.add(reproduceOf); }
        sql.append(" ORDER BY created_at DESC, backtest_id DESC LIMIT ? OFFSET ?"); args.add(limit); args.add(offset);
        return jdbc.queryForList(sql.toString(), args.toArray());
    }
    public long countBacktests(String strategyVersionId, String datasetVersionId, String universeSnapshotId,
                               String status, String inputChecksum, String reproduceOf) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM quant_backtest_run WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (strategyVersionId != null) { sql.append(" AND strategy_version_id=?"); args.add(strategyVersionId); }
        if (datasetVersionId != null) { sql.append(" AND dataset_version_id=?"); args.add(datasetVersionId); }
        if (universeSnapshotId != null) { sql.append(" AND universe_snapshot_id=?"); args.add(universeSnapshotId); }
        if (status != null) { sql.append(" AND status=?"); args.add(status); }
        if (inputChecksum != null) { sql.append(" AND input_checksum=?"); args.add(inputChecksum); }
        if (reproduceOf != null) { sql.append(" AND reproduce_of=?"); args.add(reproduceOf); }
        Long n = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }
    public List<Map<String, Object>> backtestEquity(String backtestId, LocalDate from, LocalDate to) {
        StringBuilder sql = new StringBuilder("SELECT trade_date, equity, equity_index, cash, position_value, daily_return, " +
                "benchmark_value, benchmark_index, benchmark_daily_return, drawdown, holdings_count, buy_amount, sell_amount, fees " +
                "FROM quant_backtest_equity_daily WHERE backtest_id=?");
        List<Object> args = new ArrayList<>(); args.add(backtestId);
        if (from != null) { sql.append(" AND trade_date>=?"); args.add(d(from)); }
        if (to != null) { sql.append(" AND trade_date<=?"); args.add(d(to)); }
        sql.append(" ORDER BY trade_date ASC");
        return jdbc.queryForList(sql.toString(), args.toArray());
    }
    public List<Map<String, Object>> backtestTrades(String backtestId, LocalDate signalDate, LocalDate executionDate, String code,
                                                     String status, String side, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT trade_seq, signal_date, execution_date, code, side, trigger_code, requested_qty, " +
                "filled_qty, expired_qty, price, amount, commission, stamp_duty, transfer_fee, status, reason_code, rank_no, target_weight " +
                "FROM quant_backtest_trade WHERE backtest_id=?");
        List<Object> args = new ArrayList<>(); args.add(backtestId);
        if (signalDate != null) { sql.append(" AND signal_date=?"); args.add(d(signalDate)); }
        if (executionDate != null) { sql.append(" AND execution_date=?"); args.add(d(executionDate)); }
        if (code != null) { sql.append(" AND code=?"); args.add(code); }
        if (status != null) { sql.append(" AND status=?"); args.add(status); }
        if (side != null) { sql.append(" AND side=?"); args.add(side); }
        sql.append(" ORDER BY signal_date ASC, code ASC, side ASC LIMIT ? OFFSET ?"); args.add(limit); args.add(offset);
        return jdbc.queryForList(sql.toString(), args.toArray());
    }
    public long countBacktestTrades(String backtestId, LocalDate signalDate, LocalDate executionDate, String code, String status, String side) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM quant_backtest_trade WHERE backtest_id=?");
        List<Object> args = new ArrayList<>(); args.add(backtestId);
        if (signalDate != null) { sql.append(" AND signal_date=?"); args.add(d(signalDate)); }
        if (executionDate != null) { sql.append(" AND execution_date=?"); args.add(d(executionDate)); }
        if (code != null) { sql.append(" AND code=?"); args.add(code); }
        if (status != null) { sql.append(" AND status=?"); args.add(status); }
        if (side != null) { sql.append(" AND side=?"); args.add(side); }
        Long n = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }
    public List<Map<String, Object>> backtestPositions(String backtestId, LocalDate tradeDate, String code, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT trade_date, code, qty, avg_cost, entry_date, valuation_price, price_date, " +
                "market_value, weight FROM quant_backtest_position_daily WHERE backtest_id=?");
        List<Object> args = new ArrayList<>(); args.add(backtestId);
        if (tradeDate != null) { sql.append(" AND trade_date=?"); args.add(d(tradeDate)); }
        if (code != null) { sql.append(" AND code=?"); args.add(code); }
        sql.append(" ORDER BY trade_date ASC, code ASC LIMIT ? OFFSET ?"); args.add(limit); args.add(offset);
        return jdbc.queryForList(sql.toString(), args.toArray());
    }
    public long countBacktestPositions(String backtestId, LocalDate tradeDate, String code) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM quant_backtest_position_daily WHERE backtest_id=?");
        List<Object> args = new ArrayList<>(); args.add(backtestId);
        if (tradeDate != null) { sql.append(" AND trade_date=?"); args.add(d(tradeDate)); }
        if (code != null) { sql.append(" AND code=?"); args.add(code); }
        Long n = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }

    // ================= Experiment =================
    public Map<String, Object> findExperiment(String id) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT " + EXPERIMENT_COLS + " FROM quant_experiment WHERE experiment_id=?", id);
        return l.isEmpty() ? null : l.get(0);
    }
    public Map<String, Object> findExperimentByRequestId(String requestId) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT " + EXPERIMENT_COLS + " FROM quant_experiment WHERE request_id=?", requestId);
        return l.isEmpty() ? null : l.get(0);
    }
    public Map<String, Object> findExperimentByDefinitionHash(String definitionHash) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT " + EXPERIMENT_COLS + " FROM quant_experiment WHERE definition_hash=? " +
                "ORDER BY registered_at ASC, experiment_id ASC LIMIT 1", definitionHash);
        return l.isEmpty() ? null : l.get(0);
    }
    public Map<String, Object> findExperimentByGroupAndHash(String groupId, String definitionHash) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT " + EXPERIMENT_COLS + " FROM quant_experiment " +
                "WHERE experiment_group_id=? AND definition_hash=? ORDER BY version_no ASC LIMIT 1", groupId, definitionHash);
        return l.isEmpty() ? null : l.get(0);
    }
    public int maxExperimentVersion(String groupId) {
        Integer n = jdbc.queryForObject("SELECT COALESCE(MAX(version_no),0) FROM quant_experiment WHERE experiment_group_id=?", Integer.class, groupId);
        return n == null ? 0 : n;
    }
    public int insertExperiment(Map<String, Object> row) { return insertRow("quant_experiment", row); }
    public List<Map<String, Object>> listExperiments(String status, String strategyVersionId, String datasetVersionId,
                                                      String primaryMetric, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT " + EXPERIMENT_COLS + " FROM quant_experiment WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (status != null) { sql.append(" AND status=?"); args.add(status); }
        if (strategyVersionId != null) { sql.append(" AND strategy_version_id=?"); args.add(strategyVersionId); }
        if (datasetVersionId != null) { sql.append(" AND dataset_version_id=?"); args.add(datasetVersionId); }
        if (primaryMetric != null) { sql.append(" AND primary_metric=?"); args.add(primaryMetric); }
        sql.append(" ORDER BY registered_at DESC, experiment_id DESC LIMIT ? OFFSET ?"); args.add(limit); args.add(offset);
        return jdbc.queryForList(sql.toString(), args.toArray());
    }
    public long countExperiments(String status, String strategyVersionId, String datasetVersionId, String primaryMetric) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM quant_experiment WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (status != null) { sql.append(" AND status=?"); args.add(status); }
        if (strategyVersionId != null) { sql.append(" AND strategy_version_id=?"); args.add(strategyVersionId); }
        if (datasetVersionId != null) { sql.append(" AND dataset_version_id=?"); args.add(datasetVersionId); }
        if (primaryMetric != null) { sql.append(" AND primary_metric=?"); args.add(primaryMetric); }
        Long n = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }
    public List<Map<String, Object>> experimentDecisions(String experimentId, int limit, int offset) {
        return jdbc.queryForList("SELECT decision_id, decision_date, source, rule_id, run_id, status, total_budget, created_at " +
                "FROM quant_decision WHERE experiment_id=? ORDER BY decision_date DESC, decision_id DESC LIMIT ? OFFSET ?",
                experimentId, limit, offset);
    }
    public long countExperimentDecisions(String experimentId) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM quant_decision WHERE experiment_id=?", Long.class, experimentId);
        return n == null ? 0L : n;
    }

    // ================= ResearchReport =================
    public Map<String, Object> findReport(String id) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT " + REPORT_COLS + " FROM quant_research_report WHERE report_id=?", id);
        return l.isEmpty() ? null : l.get(0);
    }
    public Map<String, Object> findReportByRefHash(String reportType, String refId, String reportHash) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT " + REPORT_COLS + " FROM quant_research_report " +
                "WHERE report_type=? AND ref_id=? AND report_hash=?", reportType, refId, reportHash);
        return l.isEmpty() ? null : l.get(0);
    }
    public int insertReport(Map<String, Object> row) { return insertRow("quant_research_report", row); }
    public List<Map<String, Object>> listReports(String reportType, String refId, int limit, int offset) {
        StringBuilder sql = new StringBuilder("SELECT " + REPORT_COLS + " FROM quant_research_report WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (reportType != null) { sql.append(" AND report_type=?"); args.add(reportType); }
        if (refId != null) { sql.append(" AND ref_id=?"); args.add(refId); }
        sql.append(" ORDER BY generated_at DESC, report_id DESC LIMIT ? OFFSET ?"); args.add(limit); args.add(offset);
        return jdbc.queryForList(sql.toString(), args.toArray());
    }
    public long countReports(String reportType, String refId) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM quant_research_report WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (reportType != null) { sql.append(" AND report_type=?"); args.add(reportType); }
        if (refId != null) { sql.append(" AND ref_id=?"); args.add(refId); }
        Long n = jdbc.queryForObject(sql.toString(), Long.class, args.toArray());
        return n == null ? 0L : n;
    }

    // ================= 只读支撑 =================
    public Map<String, Object> findCurrentMetric(String metricCode) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT metric_code, metric_name, version, definition_hash, direction, status " +
                "FROM quant_metric WHERE metric_code=?", metricCode);
        return l.isEmpty() ? null : l.get(0);
    }
    public List<Map<String, Object>> listActiveMetrics() {
        return jdbc.queryForList("SELECT metric_code, metric_name, version, definition_hash, direction, status FROM quant_metric " +
                "WHERE status='ACTIVE' ORDER BY metric_code ASC");
    }
    public Map<String, Object> findIndustrySnapshot(String snapshotId) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT snapshot_id, standard_code, standard_version, as_of_date, authority, " +
                "is_official, is_poc, source_name, source_url, license_ref, license_note, captured_at, status, node_count, root_count, " +
                "member_count FROM quant_industry_snapshot WHERE snapshot_id=?", snapshotId);
        return l.isEmpty() ? null : l.get(0);
    }
    public boolean existsLaterIndustrySnapshot(String standardCode, LocalDate afterExclusive, LocalDate upToInclusive) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM quant_industry_snapshot WHERE standard_code=? AND status='PUBLISHED' " +
                "AND as_of_date > ? AND as_of_date <= ?", Long.class, standardCode, d(afterExclusive), d(upToInclusive));
        return n != null && n > 0;
    }
    public boolean isTradingDay(LocalDate day) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM market_calendar WHERE trade_date=? AND is_open=1", Long.class, d(day));
        return n != null && n > 0;
    }
    public BigDecimal closeOn(String code, LocalDate day) {
        List<BigDecimal> l = jdbc.queryForList("SELECT close FROM market_daily_bar WHERE code=? AND trade_date=?", BigDecimal.class, code, d(day));
        return l.isEmpty() ? null : l.get(0);
    }
    public boolean universeItemExists(String universeId, String code) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM quant_universe_snapshot_item WHERE universe_snapshot_id=? AND code=?",
                Long.class, universeId, code);
        return n != null && n > 0;
    }
    public Map<String, Object> findBenchmark(String code) {
        List<Map<String, Object>> l = jdbc.queryForList("SELECT benchmark_code, benchmark_name, benchmark_type, index_code, standard_code, " +
                "industry_code, method_version, weighting, source_table, is_poc, is_official, status FROM quant_benchmark " +
                "WHERE benchmark_code=? OR index_code=? ORDER BY (benchmark_code=?) DESC LIMIT 1", code, code, code);
        return l.isEmpty() ? null : l.get(0);
    }
}
