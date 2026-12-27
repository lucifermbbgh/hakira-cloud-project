package com.hakira.ledger.spark.r2.engine;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** FactorCorrelation：逐交易日 INNER JOIN 两 panel OK 值的 Spearman（平均秩），n<minObs 跳过。 */
public final class CorrelationCalculator {
    private CorrelationCalculator() {}

    public record DailyCorr(LocalDate tradeDate, int n, BigDecimal corr) {}

    public record Outcome(List<DailyCorr> daily, int nDates, long nObs, BigDecimal meanCorr,
                          BigDecimal stdCorr, BigDecimal minCorr, BigDecimal maxCorr,
                          BigDecimal positiveRatio, String sampleStatus) {}

    public static Outcome compute(List<LocalDate> dates,
                                  Map<LocalDate, Map<String, BigDecimal>> panelA,
                                  Map<LocalDate, Map<String, BigDecimal>> panelB,
                                  int minObs, int minDates) {
        List<LocalDate> ds = new ArrayList<>(dates);
        ds.sort(Comparator.naturalOrder());
        List<DailyCorr> daily = new ArrayList<>();
        long nObs = 0;
        for (LocalDate d : ds) {
            Map<String, BigDecimal> a = panelA.getOrDefault(d, Map.of());
            Map<String, BigDecimal> b = panelB.getOrDefault(d, Map.of());
            TreeSet<String> codes = new TreeSet<>(a.keySet());
            codes.retainAll(b.keySet());
            List<Double> xs = new ArrayList<>();
            List<Double> ys = new ArrayList<>();
            for (String code : codes) {
                BigDecimal av = a.get(code), bv = b.get(code);
                if (av == null || bv == null) continue;
                xs.add(av.doubleValue()); ys.add(bv.doubleValue());
            }
            int n = xs.size();
            if (n < minObs) continue;
            Double corr = IcCalculator.spearman(toArray(xs), toArray(ys));
            if (corr == null) continue;
            daily.add(new DailyCorr(d, n, IcCalculator.round(corr, 8)));
            nObs += n;
        }
        int nDates = daily.size();
        BigDecimal mean = null, std = null, min = null, max = null, posRatio = null;
        if (nDates > 0) {
            double s = 0;
            double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
            int positive = 0;
            double[] vals = new double[nDates];
            for (int i = 0; i < nDates; i++) {
                double v = daily.get(i).corr().doubleValue();
                vals[i] = v; s += v;
                if (v > 0) positive++;
                lo = Math.min(lo, v); hi = Math.max(hi, v);
            }
            double m = s / nDates;
            mean = IcCalculator.round(m, 8);
            min = IcCalculator.round(lo, 8);
            max = IcCalculator.round(hi, 8);
            posRatio = BigDecimal.valueOf(positive).divide(BigDecimal.valueOf(nDates), 6, RoundingMode.HALF_UP);
            if (nDates >= 2) {
                double sq = 0; for (double x : vals) sq += (x - m) * (x - m);
                std = IcCalculator.round(Math.sqrt(sq / (nDates - 1)), 8);
            }
        }
        String sampleStatus = nDates >= minDates ? "ADEQUATE" : "INSUFFICIENT";
        return new Outcome(daily, nDates, nObs, mean, std, min, max, posRatio, sampleStatus);
    }

    private static double[] toArray(List<Double> list) {
        double[] a = new double[list.size()];
        for (int i = 0; i < a.length; i++) a[i] = list.get(i);
        return a;
    }
}
