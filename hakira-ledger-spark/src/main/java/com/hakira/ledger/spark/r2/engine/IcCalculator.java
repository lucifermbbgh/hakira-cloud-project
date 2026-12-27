package com.hakira.ledger.spark.r2.engine;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.Comparator;

/** Pearson IC 与 Spearman RankIC（平均秩）；分母为 0/常量列返回 null（不写 0）。 */
public final class IcCalculator {
    private IcCalculator() {}

    public static Double pearson(double[] x, double[] y) {
        if (x == null || y == null || x.length != y.length || x.length < 2) return null;
        int n = x.length;
        if (allEqual(x) || allEqual(y)) return null;
        double mx = 0, my = 0;
        for (int i = 0; i < n; i++) { mx += x[i]; my += y[i]; }
        mx /= n; my /= n;
        double cov = 0, sxx = 0, syy = 0;
        for (int i = 0; i < n; i++) {
            double dx = x[i] - mx, dy = y[i] - my;
            cov += dx * dy; sxx += dx * dx; syy += dy * dy;
        }
        if (sxx <= 0 || syy <= 0) return null;
        double denom = Math.sqrt(sxx * syy);
        if (denom == 0 || !Double.isFinite(denom)) return null;
        double r = cov / denom;
        if (!Double.isFinite(r)) return null;
        if (r > 1.0) r = 1.0;
        if (r < -1.0) r = -1.0;
        return r;
    }

    public static Double spearman(double[] x, double[] y) {
        if (x == null || y == null || x.length != y.length || x.length < 2) return null;
        return pearson(averageRanks(x), averageRanks(y));
    }

    /** 平均秩（升序 1-based；并列取 (firstRank+lastRank)/2）。 */
    public static double[] averageRanks(double[] x) {
        int n = x.length;
        Integer[] idx = new Integer[n];
        for (int i = 0; i < n; i++) idx[i] = i;
        Arrays.sort(idx, Comparator.comparingDouble((Integer i) -> x[i]).thenComparingInt(i -> i));
        double[] ranks = new double[n];
        int i = 0;
        while (i < n) {
            int j = i;
            while (j + 1 < n && Double.compare(x[idx[j + 1]], x[idx[i]]) == 0) j++;
            double avg = ((i + 1) + (j + 1)) / 2.0;
            for (int k = i; k <= j; k++) ranks[idx[k]] = avg;
            i = j + 1;
        }
        return ranks;
    }

    private static boolean allEqual(double[] a) {
        for (int i = 1; i < a.length; i++) if (Double.compare(a[i], a[0]) != 0) return false;
        return true;
    }

    /** HALF_UP 舍入（null → null，-0 → 0）。 */
    public static BigDecimal round(Double v, int scale) {
        if (v == null || !Double.isFinite(v)) return null;
        if (v == 0.0) return BigDecimal.ZERO.setScale(scale, RoundingMode.HALF_UP);
        return BigDecimal.valueOf(v).setScale(scale, RoundingMode.HALF_UP);
    }

    public static BigDecimal round(BigDecimal v, int scale) {
        if (v == null) return null;
        return v.setScale(scale, RoundingMode.HALF_UP);
    }
}
