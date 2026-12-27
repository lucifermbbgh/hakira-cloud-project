package com.hakira.ledger.quant.evaluation.support;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.ledger.quant.research.support.ResearchSupport;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-09 评估报告通用常量 / 日期 / 舍入 / JSON 工具（EVAL_STD_V1）。 */
public final class EvaluationSupport {
    private EvaluationSupport() {}

    public static final String RULE_VERSION = "EVAL_STD_V1";
    public static final String SCHEMA_VERSION = "r3-eval-v1";
    public static final String COMPARISON_VERSION = "MANUAL_VS_RULE_V1";
    public static final String PAIRING_RULE = "SAME_DECISION_DATE_ACCOUNT_BUDGET_V1";
    public static final String DEFINITIONS_SCOPE = "REVIEWED_CYCLES";
    public static final String DISCLAIMER = "本报告按预登记口径给出评估结论或探索性描述，不构成投资建议；CRITERIA_MET 仅限该实验的窗口、样本与指标，不代表对未来收益的承诺，也不可外推。";
    public static final MathContext MC = MathContext.DECIMAL128;

    public static final List<String> EXCLUSION_REASONS = List.of("BACKFILL", "CANCELLED", "MANUAL_OVERRIDE");
    public static final List<String> NON_FORMAL_REASONS = List.of(
            "BACKFILL", "DATA_CUTOFF_MISSING", "DATA_CUTOFF_AFTER_DECISION_DAY",
            "SNAPSHOT_MISSING", "SNAPSHOT_NOT_CREATE", "SNAPSHOT_NOT_FROZEN", "SNAPSHOT_FROZEN_AFTER_ASOF",
            "CONFIRMED_AT_MISSING", "CONFIRMED_AFTER_EXECUTION_OPEN",
            "ORDER_POLICY_NOT_NEXT_OPEN", "ORDER_TYPE_NOT_MARKET", "ORDER_TIF_NOT_DAY",
            "ORDER_SIGNAL_DATE_MISSING", "ORDER_TRADE_DATE_MISMATCH", "ORDER_CREATED_AFTER_EXECUTION_OPEN",
            "BUY_SIGNAL_DATE_MISMATCH");
    public static final List<String> DISPOSITION_REASONS = List.of(
            "REVIEW_EXISTS", "DECISION_CANCELLED", "NO_LINKED_ORDERS", "ORDERS_TERMINAL_NO_FILL",
            "ORDERS_ACTIVE", "POSITION_OPEN", "REVIEW_PENDING", "INCONSISTENT_STATE");
    public static final List<String> ORDER_OUTCOME_KEYS = List.of(
            "total", "filled", "partiallyFilled", "expired", "rejected", "cancelled", "new", "active", "other");
    public static final List<String> METRIC_KEYS = List.of(
            "netReturn", "benchmarkReturn", "excessReturn", "winRate", "profitFactor", "maxDrawdown",
            "avgMae", "avgMfe", "fees", "turnover", "feeRatio", "totalNetPnl", "avgNetPnl",
            "stdNetReturn", "stdExcessReturn");

    public static final List<String> BASE_LIMITATIONS = List.of(
            "EVAL_STD_V1", "SMALL_SAMPLE_NO_STATISTICAL_INFERENCE", "NO_STATISTICAL_SIGNIFICANCE_TEST",
            "NOT_INVESTMENT_ADVICE", "AS_OF_BY_BUSINESS_DATE", "EVALUATION_MEAN_BY_CYCLE",
            "MAX_DRAWDOWN_COMPOUNDED_CYCLE_SEQUENCE", "TURNOVER_BUDGET_BASED",
            "REVIEW_MAE_MFE_WINDOW_USER_SELECTED", "OVERLAPPING_RETURNS_POSSIBLE",
            "ORDER_ASOF_STATUS_APPROXIMATE", "FEE_SCHEDULE_NOT_VERSIONED");

    public static final ObjectMapper JSON = new ObjectMapper()
            .configure(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS, true);

    public static BigDecimal zeroIfNull(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }

    public static LocalDate date(Object v) {
        String s = ResearchSupport.dateStr(v);
        if (s == null || s.isBlank()) return null;
        return LocalDate.parse(s.length() > 10 ? s.substring(0, 10) : s);
    }

    public static LocalDateTime dateTime(Object v) {
        if (v == null) return null;
        if (v instanceof Timestamp ts) return ts.toLocalDateTime();
        if (v instanceof LocalDateTime ldt) return ldt;
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) return null;
        try { return LocalDateTime.parse(s.replace(' ', 'T')); } catch (Exception ignore) { /* fallthrough */ }
        try { return Timestamp.valueOf(s).toLocalDateTime(); } catch (Exception ignore) { return null; }
    }

    public static String iso(LocalDateTime v) { return v == null ? null : ResearchSupport.iso(v); }

    public static String str(Object v) { return ResearchSupport.str(v); }
    public static Integer integer(Object v) { return ResearchSupport.intVal(v); }
    public static int intVal(Object v, int def) { Integer n = ResearchSupport.intVal(v); return n == null ? def : n; }
    public static BigDecimal dec(Object v) { return ResearchSupport.decVal(v); }
    public static boolean bool(Object v) { return ResearchSupport.bool(v); }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> asMap(Object v) {
        if (v == null) return new LinkedHashMap<>();
        if (v instanceof Map) return new LinkedHashMap<>((Map<String, Object>) v);
        if (v instanceof String || v instanceof byte[]) {
            try {
                Object o = JSON.readValue(ResearchSupport.str(v), Object.class);
                if (o instanceof Map) return new LinkedHashMap<>((Map<String, Object>) o);
            } catch (Exception ignore) { /* fallthrough */ }
        }
        return new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    public static List<Object> asList(Object v) {
        if (v == null) return new ArrayList<>();
        if (v instanceof List) return new ArrayList<>((List<Object>) v);
        if (v instanceof String || v instanceof byte[]) {
            try {
                Object o = JSON.readValue(ResearchSupport.str(v), Object.class);
                if (o instanceof List) return new ArrayList<>((List<Object>) o);
            } catch (Exception ignore) { /* fallthrough */ }
        }
        return new ArrayList<>();
    }

    public static List<String> stringList(Object v) {
        List<String> out = new ArrayList<>();
        for (Object o : asList(v)) if (o != null) out.add(String.valueOf(o));
        return out;
    }

    public static List<Map<String, Object>> mapList(Object v) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object o : asList(v)) if (o instanceof Map<?, ?> m) {
            Map<String, Object> mm = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) mm.put(String.valueOf(e.getKey()), e.getValue());
            out.add(mm);
        }
        return out;
    }

    public static String toJson(Object v) {
        try { return JSON.writeValueAsString(v); }
        catch (Exception e) { throw ResearchSupport.bad("JSON_SERIALIZE_FAILED", e.getMessage()); }
    }

    public static String randomHex8() { return ResearchSupport.randomHex12().substring(0, 8); }

    public static BigDecimal scale(BigDecimal v, int scale) {
        return v == null ? null : v.setScale(scale, RoundingMode.HALF_UP);
    }

    public static BigDecimal mean(List<BigDecimal> xs, int scale) {
        if (xs == null || xs.isEmpty()) return null;
        BigDecimal sum = BigDecimal.ZERO;
        for (BigDecimal x : xs) if (x != null) sum = sum.add(x);
        return sum.divide(BigDecimal.valueOf(xs.size()), MC).setScale(scale, RoundingMode.HALF_UP);
    }

    public static BigDecimal median(List<BigDecimal> xs) {
        if (xs == null || xs.isEmpty()) return null;
        List<BigDecimal> s = new ArrayList<>();
        for (BigDecimal x : xs) if (x != null) s.add(x);
        if (s.isEmpty()) return null;
        s.sort(BigDecimal::compareTo);
        int n = s.size();
        if (n % 2 == 1) return s.get(n / 2).setScale(6, RoundingMode.HALF_UP);
        return s.get(n / 2 - 1).add(s.get(n / 2)).divide(BigDecimal.valueOf(2), MC).setScale(6, RoundingMode.HALF_UP);
    }

    public static LocalDateTime asOfEnd(LocalDate asOfDate) {
        return asOfDate.atTime(23, 59, 59, 999_000_000);
    }

    public static LocalDateTime executionOpen(LocalDate executionDate) {
        return executionDate.atTime(9, 30);
    }

    public static String metricKeyForPrimary(String primaryMetric) {
        return switch (primaryMetric == null ? "" : primaryMetric) {
            case "NET_RETURN" -> "netReturn";
            case "EXCESS_RETURN" -> "excessReturn";
            case "MAX_DRAWDOWN" -> "maxDrawdown";
            case "WIN_RATE" -> "winRate";
            case "PROFIT_FACTOR" -> "profitFactor";
            default -> throw ResearchSupport.bad("UNSUPPORTED_PRIMARY_METRIC", String.valueOf(primaryMetric));
        };
    }

    public static boolean isNonBlank(String s) { return s != null && !s.isBlank(); }
}
