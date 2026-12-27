package com.hakira.ledger.quant.research.support;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-07 因子公式（从 QuantMetricService.calc 原样抽取，行为与旧 /quant/metrics/compute 保持一致）。 */
public final class FactorCalculator {
    private FactorCalculator() {}

    public static final Map<String, Integer> MIN_HISTORY = Map.ofEntries(
            Map.entry("TREND_STRENGTH", 60), Map.entry("ROC20", 21), Map.entry("VOL20", 21),
            Map.entry("AMT20", 20), Map.entry("RSI14", 15), Map.entry("MA20", 20),
            Map.entry("MA60", 60), Map.entry("CLOSE_MA20_DIST", 20), Map.entry("MA20_SLOPE", 25));

    public static int minHistory(String metricCode) {
        return MIN_HISTORY.getOrDefault(metricCode, 0);
    }

    public static Map<String, Double> calc(List<Map<String, Object>> raw) {
        List<Map<String, Object>> bars = new ArrayList<>();
        for (Map<String, Object> r : raw) {
            Object cl = r.get("close");
            if (cl != null && dbl(cl) > 0) bars.add(r);
        }
        int n = bars.size();
        double[] c = new double[n];
        double[] amt = new double[n];
        for (int i = 0; i < n; i++) {
            c[i] = dbl(bars.get(i).get("close"));
            Object a = bars.get(i).get("amount");
            amt[i] = a == null ? 0 : dbl(a);
        }
        Map<String, Double> m = new LinkedHashMap<>();
        if (n >= 20) {
            double ma20 = avg(c, n - 20, n);
            m.put("MA20", ma20);
            m.put("CLOSE_MA20_DIST", c[n - 1] / ma20 - 1);
            m.put("AMT20", avg(amt, n - 20, n));
        }
        if (n >= 60) {
            double ma60 = avg(c, n - 60, n);
            m.put("MA60", ma60);
            m.put("TREND_STRENGTH", c[n - 1] / ma60 - 1);
        }
        if (n >= 21) {
            m.put("ROC20", c[n - 1] / c[n - 21] - 1);
            double[] rs = new double[20];
            for (int i = n - 20, j = 0; i < n; i++, j++) rs[j] = c[i] / c[i - 1] - 1;
            double mean = 0; for (double x : rs) mean += x; mean /= rs.length;
            double sq = 0; for (double x : rs) sq += (x - mean) * (x - mean);
            double st = rs.length > 1 ? Math.sqrt(sq / (rs.length - 1)) : 0;
            m.put("VOL20", st * Math.sqrt(252));
        }
        if (n >= 15) {
            double gain = 0, loss = 0;
            for (int i = n - 14; i < n; i++) {
                double d = c[i] - c[i - 1];
                if (d > 0) gain += d; else loss -= d;
            }
            double rsi;
            if (loss == 0) rsi = gain == 0 ? 50 : 100;
            else { double rs = gain / loss; rsi = 100 - 100 / (1 + rs); }
            m.put("RSI14", rsi);
        }
        if (n >= 25) {
            double now = avg(c, n - 20, n);
            double prev = avg(c, n - 25, n - 5);
            m.put("MA20_SLOPE", now / prev - 1);
        }
        return m;
    }

    private static double avg(double[] a, int from, int to) {
        double s = 0; for (int i = from; i < to; i++) s += a[i];
        return s / (to - from);
    }

    private static double dbl(Object o) { return o == null ? 0 : ((Number) o).doubleValue(); }
}