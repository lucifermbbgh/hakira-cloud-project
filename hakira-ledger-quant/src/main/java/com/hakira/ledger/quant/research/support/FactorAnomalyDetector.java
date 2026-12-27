package com.hakira.ledger.quant.research.support;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** 横截面稳健 z 异常标记（ROBUST_Z_8_V1）：只标记，不改值、不缩尾。 */
public final class FactorAnomalyDetector {
    private FactorAnomalyDetector() {}
    public static final String RULE_VERSION = "ROBUST_Z_8_V1";
    public static final double THRESHOLD = 8.0;

    public record Outcome(Map<String, List<String>> flags, Map<String, Object> stats) {}

    public static Outcome detect(Map<String, BigDecimal> okValues) {
        Map<String, BigDecimal> sorted = new TreeMap<>(okValues);
        int n = sorted.size();
        List<BigDecimal> values = new ArrayList<>(sorted.values());
        java.util.Collections.sort(values);
        BigDecimal median = n == 0 ? null : median(values);
        BigDecimal mad = null;
        if (median != null) {
            List<BigDecimal> dev = new ArrayList<>();
            for (BigDecimal v : values) dev.add(v.subtract(median).abs());
            java.util.Collections.sort(dev);
            mad = median(dev);
        }
        Map<String, List<String>> flags = new LinkedHashMap<>();
        if (n >= 5 && mad != null && mad.signum() > 0) {
            for (Map.Entry<String, BigDecimal> e : sorted.entrySet()) {
                double z = 0.6745 * (e.getValue().doubleValue() - median.doubleValue()) / mad.doubleValue();
                if (Math.abs(z) > THRESHOLD) flags.put(e.getKey(), List.of("EXTREME_ROBUST_Z"));
            }
        }
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("anomalyRuleVersion", RULE_VERSION);
        stats.put("n", n);
        stats.put("median", median);
        stats.put("mad", mad);
        stats.put("threshold", THRESHOLD);
        stats.put("validValueMin", values.isEmpty() ? null : values.get(0));
        stats.put("validValueMax", values.isEmpty() ? null : values.get(n - 1));
        return new Outcome(flags, stats);
    }

    private static BigDecimal median(List<BigDecimal> sorted) {
        int n = sorted.size();
        if (n == 0) return null;
        if (n % 2 == 1) return sorted.get(n / 2);
        return sorted.get(n / 2 - 1).add(sorted.get(n / 2)).divide(BigDecimal.valueOf(2), MathContext.DECIMAL128);
    }
}