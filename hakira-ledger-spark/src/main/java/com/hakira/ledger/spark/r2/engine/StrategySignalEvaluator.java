package com.hakira.ledger.spark.r2.engine;

import com.hakira.ledger.spark.r2.support.R2JobException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 信号评估：SCORE（与 QuantRuleService 同百分位/方向/score 舍入，tie code ASC）与 TRIGGER（AND/OR/BETWEEN）。 */
public final class StrategySignalEvaluator {
    private StrategySignalEvaluator() {}

    public record ExitPolicy(BigDecimal stopLossPct, BigDecimal takeProfitPct, Integer maxHoldDays) {}

    public record Rebalance(String frequency, Integer n) {
        public boolean isRebalanceDay(int index) {
            if ("DAILY".equals(frequency)) return true;
            return n != null && n > 0 && index % n == 0;
        }
    }

    public record Item(String metricCode, String metricVersion, String direction, BigDecimal weight,
                       String operator, BigDecimal threshold1, BigDecimal threshold2) {}

    public record StrategySpec(String ruleType, String logicOp, int topN, String weighting,
                               List<Item> items, Rebalance rebalance, ExitPolicy exitPolicy) {}

    public record Selected(String code, int rankNo, BigDecimal score, BigDecimal weight) {}

    public record Selection(List<Selected> selected, List<Map<String, Object>> warnings) {}

    /** 因子值 map 的 key 一律是 metricCode@metricVersion（同 code 多版本不互相覆盖）。 */
    public static String metricKey(String metricCode, String metricVersion) {
        return metricCode + "@" + metricVersion;
    }

    public static String metricKey(Item item) {
        return metricKey(item.metricCode(), item.metricVersion());
    }

    public static Selection evaluate(StrategySpec spec, List<String> universeCodes,
                                     Map<String, Map<String, BigDecimal>> valuesByMetricKey) {
        List<String> codes = new ArrayList<>(universeCodes);
        codes.sort(Comparator.naturalOrder());
        List<Map<String, Object>> warnings = new ArrayList<>();
        if ("TRIGGER".equals(spec.ruleType())) return evaluateTrigger(spec, codes, valuesByMetricKey, warnings);
        return evaluateScore(spec, codes, valuesByMetricKey, warnings);
    }

    private static Selection evaluateScore(StrategySpec spec, List<String> codes,
                                           Map<String, Map<String, BigDecimal>> valuesByMetricKey,
                                           List<Map<String, Object>> warnings) {
        Map<String, double[]> sorted = new LinkedHashMap<>();
        for (Item it : spec.items()) {
            Map<String, BigDecimal> vm = valuesByMetricKey.getOrDefault(metricKey(it), Map.of());
            double[] arr = codes.stream().map(vm::get).filter(java.util.Objects::nonNull)
                    .mapToDouble(BigDecimal::doubleValue).sorted().toArray();
            sorted.put(metricKey(it), arr);
        }
        double totalWeight = 0;
        for (Item it : spec.items()) totalWeight += it.weight().doubleValue();
        List<Selected> candidates = new ArrayList<>();
        for (String code : codes) {
            double sw = 0;
            for (Item it : spec.items()) {
                BigDecimal bdv = valuesByMetricKey.getOrDefault(metricKey(it), Map.of()).get(code);
                double p;
                if (bdv == null) p = 0;
                else {
                    double v = bdv.doubleValue();
                    String dir = it.direction();
                    if ("NEUTRAL".equals(dir)) p = Math.max(0, 1 - Math.abs(v - 50) / 50.0);
                    else {
                        double rank = percentile(sorted.get(metricKey(it)), v);
                        p = "LOWER".equals(dir) ? 1 - rank : rank;
                    }
                }
                sw += it.weight().doubleValue() * p;
            }
            double score = totalWeight == 0 ? 0 : 100 * sw / totalWeight;
            candidates.add(new Selected(code, 0, BigDecimal.valueOf(score).setScale(2, RoundingMode.HALF_UP), null));
        }
        candidates.sort(Comparator.comparing((Selected s) -> s.score()).reversed()
                .thenComparing(Selected::code));
        int k = Math.min(spec.topN(), candidates.size());
        List<Selected> top = new ArrayList<>();
        for (int i = 0; i < k; i++) {
            Selected s = candidates.get(i);
            top.add(new Selected(s.code(), i + 1, s.score(), null));
        }
        List<Selected> out = new ArrayList<>();
        if (k > 0) {
            if ("SCORE_PROPORTIONAL".equals(spec.weighting())) {
                BigDecimal sum = BigDecimal.ZERO;
                for (Selected s : top) sum = sum.add(s.score());
                if (sum.signum() <= 0) {
                    warnings.add(Map.of("code", "WEIGHTING_SUM_ZERO"));
                    return new Selection(out, warnings);
                }
                for (Selected s : top) {
                    out.add(new Selected(s.code(), s.rankNo(), s.score(),
                            s.score().divide(sum, 8, RoundingMode.HALF_UP)));
                }
            } else {
                BigDecimal w = BigDecimal.ONE.divide(BigDecimal.valueOf(k), 8, RoundingMode.HALF_UP);
                for (Selected s : top) out.add(new Selected(s.code(), s.rankNo(), s.score(), w));
            }
        }
        return new Selection(out, warnings);
    }

    private static Selection evaluateTrigger(StrategySpec spec, List<String> codes,
                                             Map<String, Map<String, BigDecimal>> valuesByMetricKey,
                                             List<Map<String, Object>> warnings) {
        boolean and = !"OR".equals(spec.logicOp());
        List<String> hits = new ArrayList<>();
        for (String code : codes) {
            boolean hit = and;
            for (Item it : spec.items()) {
                BigDecimal v = valuesByMetricKey.getOrDefault(metricKey(it), Map.of()).get(code);
                boolean ok = v != null && compare(v, it.operator(), it.threshold1(), it.threshold2());
                if (and) hit = hit && ok; else hit = hit || ok;
            }
            if (hit) hits.add(code);
        }
        if (hits.size() > spec.topN()) {
            hits = new ArrayList<>(hits.subList(0, spec.topN()));
            warnings.add(Map.of("code", "TRIGGER_TOP_N_TRUNCATED"));
        }
        List<Selected> out = new ArrayList<>();
        int k = hits.size();
        if (k > 0) {
            BigDecimal w = BigDecimal.ONE.divide(BigDecimal.valueOf(k), 8, RoundingMode.HALF_UP);
            for (int i = 0; i < k; i++) out.add(new Selected(hits.get(i), i + 1, null, w));
        }
        return new Selection(out, warnings);
    }

    private static boolean compare(BigDecimal v, String op, BigDecimal t1, BigDecimal t2) {
        if (t1 == null) return false;
        int c1 = v.compareTo(t1);
        if (op == null) return false;
        return switch (op) {
            case ">" -> c1 > 0;
            case ">=" -> c1 >= 0;
            case "<" -> c1 < 0;
            case "<=" -> c1 <= 0;
            case "BETWEEN" -> t2 != null && c1 >= 0 && v.compareTo(t2) <= 0;
            default -> false;
        };
    }

    private static double percentile(double[] sorted, double v) {
        if (sorted == null || sorted.length == 0) return 0;
        int less = 0, eq = 0;
        for (double x : sorted) { if (x < v) less++; else if (x == v) eq++; }
        return (less + 0.5 * eq) / sorted.length;
    }

    /** 从 quant 冻结的 strategy_spec_json（已 parse 成 Map）还原强类型 spec。 */
    @SuppressWarnings("unchecked")
    public static StrategySpec parseSpec(Map<String, Object> spec) {
        if (spec == null) throw new R2JobException("INVALID_STRATEGY", "strategy spec null");
        String ruleType = String.valueOf(spec.get("ruleType"));
        String logicOp = spec.get("logicOp") == null ? null : String.valueOf(spec.get("logicOp"));
        int topN = intOf(spec.get("topN"), 10);
        String weighting = String.valueOf(spec.get("weighting"));
        List<Item> items = new ArrayList<>();
        Object rawItems = spec.get("items");
        if (rawItems instanceof List<?> list) {
            for (Object o : list) {
                Map<String, Object> m = (Map<String, Object>) o;
                String mc = String.valueOf(m.get("metricCode"));
                String mv = m.get("metricVersion") == null ? null : String.valueOf(m.get("metricVersion"));
                if ("TRIGGER".equals(ruleType)) {
                    items.add(new Item(mc, mv, null, null, m.get("operator") == null ? null : String.valueOf(m.get("operator")),
                            dec(m.get("threshold1")), dec(m.get("threshold2"))));
                } else {
                    items.add(new Item(mc, mv, m.get("direction") == null ? null : String.valueOf(m.get("direction")),
                            dec(m.get("weight")), null, null, null));
                }
            }
        }
        Map<String, Object> reb = spec.get("rebalance") instanceof Map<?, ?> rm
                ? (Map<String, Object>) rm : new LinkedHashMap<>();
        Rebalance rebalance = new Rebalance(String.valueOf(reb.get("frequency")),
                reb.get("n") == null ? null : intOf(reb.get("n"), 0));
        Map<String, Object> ex = spec.get("exitPolicy") instanceof Map<?, ?> em
                ? (Map<String, Object>) em : new LinkedHashMap<>();
        ExitPolicy exit = new ExitPolicy(dec(ex.get("stopLossPct")), dec(ex.get("takeProfitPct")),
                ex.get("maxHoldDays") == null ? null : intOf(ex.get("maxHoldDays"), 0));
        return new StrategySpec(ruleType, logicOp, topN, weighting, items, rebalance, exit);
    }

    public static BigDecimal dec(Object v) {
        if (v == null) return null;
        if (v instanceof BigDecimal bd) return bd;
        return new BigDecimal(String.valueOf(v));
    }

    public static int intOf(Object v, int def) {
        if (v == null) return def;
        if (v instanceof Number n) return n.intValue();
        return Integer.parseInt(String.valueOf(v));
    }
}