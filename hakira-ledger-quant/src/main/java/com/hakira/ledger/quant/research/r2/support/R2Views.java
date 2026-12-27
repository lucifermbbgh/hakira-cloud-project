package com.hakira.ledger.quant.research.r2.support;

import com.hakira.ledger.quant.research.support.ResearchSupport;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-08 R2 响应视图（DB snake_case → API camelCase；字段与 detailed v1.3 §8.3/§9.1 对齐）。 */
public final class R2Views {
    private R2Views() {}

    public static String plain(Object v) {
        if (v == null) return null;
        if (v instanceof BigDecimal bd) return bd.toPlainString();
        return String.valueOf(v);
    }

    public static String str(Object v) { return ResearchSupport.str(v); }
    public static String iso(Object v) { return ResearchSupport.iso(v); }
    public static String date(Object v) { return ResearchSupport.dateStr(v); }
    public static int integer(Object v, int def) {
        Integer n = ResearchSupport.intVal(v); return n == null ? def : n;
    }
    public static List<Object> list(Object v) { return new ArrayList<>(ResearchSupport.list(v)); }
    public static List<String> stringList(Object v) { return ResearchSupport.stringList(v); }
    public static Map<String, Object> map(Object v) { return new LinkedHashMap<>(ResearchSupport.map(v)); }
    /** 可空 JSON 数组：raw null → null（空值是 null 不写 0/[]）。 */
    public static List<Object> nullableList(Object v) { return v == null ? null : list(v); }
    public static Map<String, Object> nullableMap(Object v) { return v == null ? null : map(v); }

    public static Map<String, Object> panel(Map<String, Object> r) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("panelId", str(r.get("panel_id")));
        o.put("metricCode", str(r.get("metric_code")));
        o.put("metricVersion", str(r.get("metric_version")));
        o.put("definitionHash", str(r.get("definition_hash")));
        o.put("datasetVersionId", str(r.get("dataset_version_id")));
        o.put("universeSnapshotId", str(r.get("universe_snapshot_id")));
        o.put("dateFrom", date(r.get("date_from")));
        o.put("dateTo", date(r.get("date_to")));
        o.put("engineVersion", str(r.get("engine_version")));
        o.put("inputChecksum", str(r.get("input_checksum")));
        o.put("universeSize", r.get("universe_size"));
        o.put("tradeDayCount", r.get("trade_day_count"));
        o.put("rowCount", r.get("row_count"));
        o.put("okCount", r.get("ok_count"));
        o.put("missingCount", r.get("missing_count"));
        o.put("invalidCount", r.get("invalid_count"));
        o.put("anomalyCount", r.get("anomaly_count"));
        o.put("coverageRatio", r.get("coverage_ratio"));
        o.put("missingReasons", nullableMap(r.get("missing_reasons_json")));
        o.put("stats", nullableMap(r.get("stats_json")));
        o.put("warnings", list(r.get("warnings_json")));
        o.put("limitations", stringList(r.get("limitations_json")));
        o.put("status", str(r.get("status")));
        o.put("errorCode", str(r.get("error_code")));
        o.put("errorMsg", str(r.get("error_msg")));
        o.put("createdBy", str(r.get("created_by")));
        o.put("createdAt", iso(r.get("created_at")));
        o.put("startedAt", iso(r.get("started_at")));
        o.put("finishedAt", iso(r.get("finished_at")));
        return o;
    }

    public static Map<String, Object> horizonSummary(Map<String, Object> r) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("horizonDays", r.get("horizon_days"));
        o.put("nDates", r.get("n_dates"));
        o.put("nObs", r.get("n_obs"));
        o.put("nDatesQuantile", r.get("n_dates_quantile"));
        o.put("meanIc", r.get("mean_ic"));
        o.put("medianIc", r.get("median_ic"));
        o.put("stdIc", r.get("std_ic"));
        o.put("icir", r.get("icir"));
        o.put("positiveIcRatio", r.get("positive_ic_ratio"));
        o.put("meanRankIc", r.get("mean_rank_ic"));
        o.put("medianRankIc", r.get("median_rank_ic"));
        o.put("stdRankIc", r.get("std_rank_ic"));
        o.put("rankIcir", r.get("rank_icir"));
        o.put("positiveRankIcRatio", r.get("positive_rank_ic_ratio"));
        o.put("meanTopReturn", r.get("mean_top_return"));
        o.put("meanBottomReturn", r.get("mean_bottom_return"));
        o.put("meanLongShortReturn", r.get("mean_long_short_return"));
        o.put("quantileMeanReturns", nullableList(r.get("quantile_mean_returns_json")));
        o.put("sampleStatus", str(r.get("sample_status")));
        o.put("reasons", nullableMap(r.get("reasons_json")));
        return o;
    }

    public static Map<String, Object> validation(Map<String, Object> r) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("validationId", str(r.get("validation_id")));
        o.put("panelId", str(r.get("panel_id")));
        o.put("metricCode", str(r.get("metric_code")));
        o.put("metricVersion", str(r.get("metric_version")));
        o.put("definitionHash", str(r.get("definition_hash")));
        o.put("datasetVersionId", str(r.get("dataset_version_id")));
        o.put("universeSnapshotId", str(r.get("universe_snapshot_id")));
        o.put("dateFrom", date(r.get("date_from")));
        o.put("dateTo", date(r.get("date_to")));
        o.put("horizons", list(r.get("horizons_json")));
        o.put("quantileCount", r.get("quantile_count"));
        o.put("minObs", r.get("min_obs"));
        o.put("minDates", r.get("min_dates"));
        o.put("forwardReturnMethod", str(r.get("forward_return_method")));
        o.put("engineVersion", str(r.get("engine_version")));
        o.put("inputChecksum", str(r.get("input_checksum")));
        o.put("sampleStatus", str(r.get("sample_status")));
        o.put("warnings", list(r.get("warnings_json")));
        List<String> validationLimitations = stringList(r.get("limitations_json"));
        if (!validationLimitations.contains("FACTOR_VALIDATION_DESCRIPTIVE_ONLY")) {
            validationLimitations.add("FACTOR_VALIDATION_DESCRIPTIVE_ONLY");
        }
        o.put("limitations", validationLimitations);
        o.put("status", str(r.get("status")));
        o.put("errorCode", str(r.get("error_code")));
        o.put("errorMsg", str(r.get("error_msg")));
        o.put("reproduceOf", str(r.get("reproduce_of")));
        o.put("resultHash", str(r.get("result_hash")));
        o.put("createdBy", str(r.get("created_by")));
        o.put("createdAt", iso(r.get("created_at")));
        o.put("startedAt", iso(r.get("started_at")));
        o.put("finishedAt", iso(r.get("finished_at")));
        return o;
    }

    public static Map<String, Object> validationDaily(Map<String, Object> r) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("signalDate", date(r.get("signal_date")));
        o.put("horizonDays", r.get("horizon_days"));
        o.put("entryDate", date(r.get("entry_date")));
        o.put("exitDate", date(r.get("exit_date")));
        o.put("n", r.get("n"));
        o.put("ic", r.get("ic"));
        o.put("rankIC", r.get("rank_ic"));
        o.put("reasonCode", str(r.get("reason_code")));
        o.put("quantileReturns", list(r.get("quantile_returns_json")));
        o.put("topReturn", r.get("top_return"));
        o.put("bottomReturn", r.get("bottom_return"));
        o.put("longShortReturn", r.get("long_short_return"));
        return o;
    }

    public static Map<String, Object> correlation(Map<String, Object> r) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("correlationId", str(r.get("correlation_id")));
        o.put("panelAId", str(r.get("panel_a_id")));
        o.put("panelBId", str(r.get("panel_b_id")));
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("metricCode", str(r.get("metric_a_code"))); a.put("metricVersion", str(r.get("metric_a_version")));
        a.put("definitionHash", str(r.get("metric_a_definition_hash")));
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("metricCode", str(r.get("metric_b_code"))); b.put("metricVersion", str(r.get("metric_b_version")));
        b.put("definitionHash", str(r.get("metric_b_definition_hash")));
        o.put("metricA", a); o.put("metricB", b);
        o.put("datasetVersionId", str(r.get("dataset_version_id")));
        o.put("universeSnapshotId", str(r.get("universe_snapshot_id")));
        o.put("dateFrom", date(r.get("date_from")));
        o.put("dateTo", date(r.get("date_to")));
        o.put("method", str(r.get("method")));
        o.put("minObs", r.get("min_obs"));
        o.put("minDates", r.get("min_dates"));
        o.put("engineVersion", str(r.get("engine_version")));
        o.put("inputChecksum", str(r.get("input_checksum")));
        o.put("nDates", r.get("n_dates"));
        o.put("nObs", r.get("n_obs"));
        o.put("meanCorr", r.get("mean_corr"));
        o.put("stdCorr", r.get("std_corr"));
        o.put("minCorr", r.get("min_corr"));
        o.put("maxCorr", r.get("max_corr"));
        o.put("positiveRatio", r.get("positive_ratio"));
        o.put("sampleStatus", str(r.get("sample_status")));
        o.put("daily", nullableList(r.get("daily_corr_json")));
        o.put("warnings", list(r.get("warnings_json")));
        o.put("limitations", stringList(r.get("limitations_json")));
        o.put("status", str(r.get("status")));
        o.put("errorCode", str(r.get("error_code")));
        o.put("errorMsg", str(r.get("error_msg")));
        o.put("reproduceOf", str(r.get("reproduce_of")));
        o.put("resultHash", str(r.get("result_hash")));
        o.put("createdBy", str(r.get("created_by")));
        o.put("createdAt", iso(r.get("created_at")));
        o.put("startedAt", iso(r.get("started_at")));
        o.put("finishedAt", iso(r.get("finished_at")));
        return o;
    }

    public static Map<String, Object> strategy(Map<String, Object> r) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("strategyVersionId", str(r.get("strategy_version_id")));
        o.put("strategyName", str(r.get("strategy_name")));
        o.put("description", str(r.get("description")));
        o.put("versionNo", r.get("version_no"));
        o.put("previousStrategyVersionId", str(r.get("previous_strategy_version_id")));
        o.put("ruleType", str(r.get("rule_type")));
        o.put("logicOp", str(r.get("logic_op")));
        o.put("topN", r.get("top_n"));
        o.put("weighting", str(r.get("weighting")));
        o.put("sourceRuleId", str(r.get("source_rule_id")));
        o.put("sourceRuleVersion", r.get("source_rule_version"));
        o.put("spec", map(r.get("spec_json")));
        o.put("definitionHash", str(r.get("definition_hash")));
        o.put("status", str(r.get("status")));
        o.put("createdBy", str(r.get("created_by")));
        o.put("createdAt", iso(r.get("created_at")));
        return o;
    }

    public static Map<String, Object> backtest(Map<String, Object> r) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("backtestId", str(r.get("backtest_id")));
        o.put("status", str(r.get("status")));
        o.put("strategyVersionId", str(r.get("strategy_version_id")));
        o.put("strategyDefinitionHash", str(r.get("strategy_definition_hash")));
        o.put("datasetVersionId", str(r.get("dataset_version_id")));
        o.put("universeSnapshotId", str(r.get("universe_snapshot_id")));
        o.put("factorPanelIds", list(r.get("factor_panel_ids_json")));
        o.put("startDate", date(r.get("start_date")));
        o.put("endDate", date(r.get("end_date")));
        Map<String, Object> bench = new LinkedHashMap<>();
        bench.put("benchmarkCode", str(r.get("benchmark_code")));
        bench.put("methodVersion", str(r.get("benchmark_method_version")));
        bench.put("params", map(r.get("benchmark_params_json")));
        o.put("benchmark", bench);
        o.put("initialPortfolioState", map(r.get("initial_portfolio_state_json")));
        o.put("initialEquity", plain(r.get("initial_equity")));
        o.put("participationRate", r.get("participation_rate"));
        o.put("feeModel", map(r.get("fee_model_json")));
        o.put("executionPolicy", str(r.get("execution_policy")));
        o.put("orderType", str(r.get("order_type")));
        o.put("tif", str(r.get("tif")));
        o.put("engineVersion", str(r.get("engine_version")));
        o.put("inputChecksum", str(r.get("input_checksum")));
        Object metrics = r.get("metrics_json");
        o.put("metrics", metrics == null ? null : map(metrics));
        o.put("warnings", list(r.get("warnings_json")));
        o.put("limitations", stringList(r.get("limitations_json")));
        o.put("reproduceOf", str(r.get("reproduce_of")));
        o.put("resultHash", str(r.get("result_hash")));
        o.put("errorCode", str(r.get("error_code")));
        o.put("errorMsg", str(r.get("error_msg")));
        o.put("createdBy", str(r.get("created_by")));
        o.put("createdAt", iso(r.get("created_at")));
        o.put("startedAt", iso(r.get("started_at")));
        o.put("finishedAt", iso(r.get("finished_at")));
        return o;
    }

    public static Map<String, Object> equityRow(Map<String, Object> r) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("tradeDate", date(r.get("trade_date")));
        o.put("equity", plain(r.get("equity")));
        o.put("equityIndex", r.get("equity_index"));
        o.put("cash", plain(r.get("cash")));
        o.put("positionValue", plain(r.get("position_value")));
        o.put("dailyReturn", r.get("daily_return"));
        o.put("benchmarkValue", r.get("benchmark_value"));
        o.put("benchmarkIndex", r.get("benchmark_index"));
        o.put("benchmarkDailyReturn", r.get("benchmark_daily_return"));
        o.put("drawdown", r.get("drawdown"));
        o.put("holdingsCount", r.get("holdings_count"));
        o.put("buyAmount", plain(r.get("buy_amount")));
        o.put("sellAmount", plain(r.get("sell_amount")));
        o.put("fees", plain(r.get("fees")));
        return o;
    }

    public static Map<String, Object> tradeRow(Map<String, Object> r) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("tradeSeq", r.get("trade_seq"));
        o.put("signalDate", date(r.get("signal_date")));
        o.put("executionDate", date(r.get("execution_date")));
        o.put("code", str(r.get("code")));
        o.put("side", str(r.get("side")));
        o.put("triggerCode", str(r.get("trigger_code")));
        o.put("requestedQty", r.get("requested_qty"));
        o.put("filledQty", r.get("filled_qty"));
        o.put("expiredQty", r.get("expired_qty"));
        o.put("price", plain(r.get("price")));
        o.put("amount", plain(r.get("amount")));
        o.put("commission", plain(r.get("commission")));
        o.put("stampDuty", plain(r.get("stamp_duty")));
        o.put("transferFee", plain(r.get("transfer_fee")));
        o.put("status", str(r.get("status")));
        o.put("reasonCode", str(r.get("reason_code")));
        o.put("rankNo", r.get("rank_no"));
        o.put("targetWeight", r.get("target_weight"));
        return o;
    }

    public static Map<String, Object> positionRow(Map<String, Object> r) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("tradeDate", date(r.get("trade_date")));
        o.put("code", str(r.get("code")));
        o.put("qty", r.get("qty"));
        o.put("avgCost", plain(r.get("avg_cost")));
        o.put("entryDate", date(r.get("entry_date")));
        o.put("valuationPrice", plain(r.get("valuation_price")));
        o.put("priceDate", date(r.get("price_date")));
        o.put("marketValue", plain(r.get("market_value")));
        o.put("weight", r.get("weight"));
        return o;
    }

    public static Map<String, Object> experiment(Map<String, Object> r, int linkedDecisionCount) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("experimentId", str(r.get("experiment_id")));
        o.put("experimentGroupId", str(r.get("experiment_group_id")));
        o.put("versionNo", r.get("version_no"));
        o.put("previousExperimentId", str(r.get("previous_experiment_id")));
        o.put("status", str(r.get("status")));
        o.put("schemaVersion", str(r.get("schema_version")));
        o.put("title", str(r.get("title")));
        o.put("hypothesis", str(r.get("hypothesis")));
        o.put("falsificationCondition", str(r.get("falsification_condition")));
        o.put("primaryMetric", str(r.get("primary_metric")));
        o.put("successCriteria", map(r.get("success_criteria_json")));
        o.put("minSamples", r.get("min_samples"));
        o.put("sampleUnit", str(r.get("sample_unit")));
        o.put("windowStartDate", date(r.get("window_start_date")));
        o.put("windowEndDate", date(r.get("window_end_date")));
        o.put("datasetVersionId", str(r.get("dataset_version_id")));
        o.put("universeSnapshotId", str(r.get("universe_snapshot_id")));
        o.put("strategyVersionId", str(r.get("strategy_version_id")));
        o.put("backtestRunId", str(r.get("backtest_run_id")));
        Object bench = r.get("benchmark_json");
        o.put("benchmark", bench == null ? null : map(bench));
        o.put("warnings", list(r.get("warnings_json")));
        o.put("limitations", stringList(r.get("limitations_json")));
        o.put("spec", map(r.get("spec_json")));
        o.put("definitionHash", str(r.get("definition_hash")));
        o.put("registeredBy", str(r.get("registered_by")));
        o.put("registeredAt", iso(r.get("registered_at")));
        o.put("linkedDecisionCount", linkedDecisionCount);
        return o;
    }

    public static Map<String, Object> report(Map<String, Object> r) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("reportId", str(r.get("report_id")));
        o.put("reportType", str(r.get("report_type")));
        o.put("refId", str(r.get("ref_id")));
        o.put("title", str(r.get("title")));
        o.put("schemaVersion", str(r.get("schema_version")));
        o.put("reportHash", str(r.get("report_hash")));
        o.put("payload", map(r.get("payload_json")));
        o.put("markdown", str(r.get("markdown")));
        o.put("limitations", stringList(r.get("limitations_json")));
        o.put("generatedBy", str(r.get("generated_by")));
        o.put("generatedAt", iso(r.get("generated_at")));
        return o;
    }

    public static Map<String, Object> page(List<Map<String, Object>> items, long total, int limit, int offset) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("items", items); o.put("total", total); o.put("limit", limit); o.put("offset", offset);
        return o;
    }
}
