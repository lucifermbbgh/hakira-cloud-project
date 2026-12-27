package com.hakira.ledger.quant.evaluation;

import com.hakira.ledger.quant.evaluation.model.EvaluationPlan;
import com.hakira.ledger.quant.evaluation.model.EvaluationSample;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/** PHASE3-09 单元测试公共 fixture。 */
public final class EvaluationFixtures {
    private EvaluationFixtures() {}

    public static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }

    public static LocalDate nextTradingDay(LocalDate d) {
        LocalDate n = d.plusDays(1);
        while (n.getDayOfWeek() == DayOfWeek.SATURDAY || n.getDayOfWeek() == DayOfWeek.SUNDAY) n = n.plusDays(1);
        return n;
    }

    public static Map<String, Object> experimentRow() {
        String spec = "{\"exclusionRules\":{\"excludeBackfill\":true,\"excludeCancelled\":true,\"excludeManualOverride\":false}," +
                "\"stoppingRules\":{\"stopAfterDate\":null,\"stopIfDrawdownExceeds\":null,\"stopIfLossStreak\":null}}";
        return map(
                "experiment_id", "EXP-TEST-1", "experiment_group_id", "EXP-TEST-1", "version_no", 1,
                "status", "REGISTERED", "schema_version", "r2-experiment-v1",
                "title", "评估测试实验", "hypothesis", "H", "falsification_condition", "F",
                "primary_metric", "EXCESS_RETURN", "success_criteria_json", "{\"operator\":\">=\",\"threshold\":\"0\"}",
                "min_samples", 2, "sample_unit", "DECISION_CYCLE",
                "window_start_date", "2026-01-05", "window_end_date", "2026-01-20",
                "dataset_version_id", "DSV-T1", "universe_snapshot_id", "US-T1",
                "strategy_version_id", "SV-T1", "backtest_run_id", null,
                "benchmark_json", null, "warnings_json", "[]", "limitations_json", "[]",
                "spec_json", spec, "definition_hash", "defhash-1", "registered_by", "alice",
                "registered_at", "2026-01-06 10:00:00");
    }

    public static EvaluationPlan plan() { return EvaluationPlan.from(experimentRow()); }

    public static Map<String, Object> decision(String id, String date, String source) {
        return map("decision_id", id, "account_id", "ACC-T", "source", source, "decision_date", date,
                "data_cutoff", date + " 15:00:00", "status", "CLOSED", "backfill", 0,
                "confirmed_at", date + " 20:00:00", "cancelled_at", null, "total_budget", new BigDecimal("20000.00"),
                "experiment_id", "EXP-TEST-1");
    }

    public static Map<String, Object> snapshot(String frozenAt) {
        return map("capture_stage", "CREATE", "frozen_at", frozenAt);
    }

    public static Map<String, Object> order(String id, String decisionId, String side, String signalDate, String tradeDate,
                                             String createTime, String updatedAt, String status, int qty, int filledQty) {
        return map("order_id", id, "decision_id", decisionId, "account_id", "ACC-T", "code", "600000", "side", side,
                "order_type", "MARKET", "tif", "DAY", "execution_policy", "NEXT_OPEN", "signal_date", signalDate,
                "trade_date", tradeDate, "create_time", createTime, "updated_at", updatedAt, "status", status,
                "qty", qty, "filled_qty", filledQty);
    }

    public static Map<String, Object> fill(String id, String orderId, String decisionId, String tradeDate, String tradeTime, int qty) {
        return map("fill_id", id, "order_id", orderId, "decision_id", decisionId, "code", "600000", "side", "BUY",
                "qty", qty, "amount", new BigDecimal("10000.00"), "commission", new BigDecimal("5.00"),
                "stamp_duty", BigDecimal.ZERO, "transfer_fee", new BigDecimal("0.10"), "trade_date", tradeDate,
                "trade_time", tradeTime);
    }

    public static Map<String, Object> review(String id, String decisionId, String reviewDate) {
        return map("review_id", id, "decision_id", decisionId, "review_date", reviewDate,
                "buy_amount", new BigDecimal("10000.00"), "sell_amount", new BigDecimal("10200.00"),
                "fees", new BigDecimal("20.00"), "net_pnl", new BigDecimal("180.00"),
                "net_return", new BigDecimal("0.018000"), "benchmark_return", new BigDecimal("0.010000"),
                "excess_return", new BigDecimal("0.008000"), "mae", new BigDecimal("-0.020000"),
                "mfe", new BigDecimal("0.030000"), "win", 1);
    }

    public static Map<String, Object> audit(String decisionId, int auditNo, String verdict, String createdAt) {
        return map("decision_id", decisionId, "audit_no", auditNo, "process_verdict", verdict, "created_at", createdAt);
    }

    public static EvaluationSample metricSample(String id, String reviewDate, String netReturn, String netPnl,
                                                 String benchmarkReturn, String excessReturn, String mae, String mfe,
                                                 String fees, String buy, String sell, String budget) {
        EvaluationSample s = new EvaluationSample();
        s.decisionId = id;
        s.decisionDate = LocalDate.parse("2026-01-07");
        s.reviewDate = LocalDate.parse(reviewDate);
        s.inFormalSample = true; s.inMetric = true;
        s.disposition = "REVIEWED"; s.dispositionReason = "REVIEW_EXISTS";
        s.netReturn = netReturn == null ? null : new BigDecimal(netReturn);
        s.netPnl = netPnl == null ? null : new BigDecimal(netPnl);
        s.benchmarkReturn = benchmarkReturn == null ? null : new BigDecimal(benchmarkReturn);
        s.excessReturn = excessReturn == null ? null : new BigDecimal(excessReturn);
        s.mae = mae == null ? null : new BigDecimal(mae);
        s.mfe = mfe == null ? null : new BigDecimal(mfe);
        s.fees = fees == null ? null : new BigDecimal(fees);
        s.buyAmount = buy == null ? null : new BigDecimal(buy);
        s.sellAmount = sell == null ? null : new BigDecimal(sell);
        s.totalBudget = budget == null ? null : new BigDecimal(budget);
        s.win = s.netPnl == null ? null : s.netPnl.signum() > 0;
        return s;
    }

    public static LocalDateTime ldt(String s) { return LocalDateTime.parse(s.replace(' ', 'T')); }
    public static LocalDate ld(String s) { return LocalDate.parse(s); }
}
