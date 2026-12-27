package com.hakira.ledger.spark.r2.engine;

import com.hakira.ledger.spark.r2.support.R2Checksums;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** horizon 汇总（nDates/nObs/mean/median/std/std-1/ICIR/positiveRatio/分层均值/warnings/reasons/resultHash）。 */
public final class ValidationSummaryCalculator {
    private ValidationSummaryCalculator() {}

    public record DailyResult(LocalDate signalDate, int horizonDays, LocalDate entryDate, LocalDate exitDate,
                              int n, BigDecimal ic, BigDecimal rankIc, String reasonCode,
                              List<BigDecimal> quantileReturns, BigDecimal topReturn,
                              BigDecimal bottomReturn, BigDecimal longShortReturn) {}

    public record HorizonResult(int horizonDays, int nDates, long nObs, int nDatesQuantile,
                                BigDecimal meanIc, BigDecimal medianIc, BigDecimal stdIc,
                                BigDecimal icir, BigDecimal positiveIcRatio,
                                BigDecimal meanRankIc, BigDecimal medianRankIc, BigDecimal stdRankIc,
                                BigDecimal rankIcIr, BigDecimal positiveRankIcRatio,
                                BigDecimal meanTopReturn, BigDecimal meanBottomReturn,
                                BigDecimal meanLongShortReturn, List<BigDecimal> quantileMeanReturns,
                                String sampleStatus, Map<String, Integer> reasons) {}

    public record Summary(String sampleStatus, List<HorizonResult> horizons,
                          List<Map<String, Object>> warnings, String resultHash) {}

    public static Summary summarize(String inputChecksum, List<Integer> horizons, List<DailyResult> daily,
                                    int minDates) {
        List<Integer> hs = new ArrayList<>(horizons);
        hs.sort(Integer::compareTo);
        List<DailyResult> sortedDaily = new ArrayList<>(daily);
        sortedDaily.sort(Comparator.comparing(DailyResult::signalDate)
                .thenComparingInt(DailyResult::horizonDays));

        List<HorizonResult> out = new ArrayList<>();
        List<Map<String, Object>> warnings = new ArrayList<>();
        boolean allAdequate = true;
        for (int h : hs) {
            List<DailyResult> rows = new ArrayList<>();
            for (DailyResult d : sortedDaily) if (d.horizonDays() == h) rows.add(d);
            List<BigDecimal> ics = new ArrayList<>();
            List<BigDecimal> rics = new ArrayList<>();
            long nObs = 0;
            for (DailyResult d : rows) {
                if (d.ic() != null) { ics.add(d.ic()); nObs += d.n(); }
                if (d.rankIc() != null) rics.add(d.rankIc());
            }
            int nDates = ics.size();
            Stats si = stats(ics);
            Stats sr = stats(rics);

            int nDatesQuantile = 0;
            List<List<BigDecimal>> qDays = new ArrayList<>();
            List<BigDecimal> tops = new ArrayList<>();
            List<BigDecimal> bottoms = new ArrayList<>();
            List<BigDecimal> lss = new ArrayList<>();
            for (DailyResult d : rows) {
                if (d.quantileReturns() != null && !d.quantileReturns().isEmpty()) {
                    qDays.add(d.quantileReturns());
                    nDatesQuantile++;
                    if (d.topReturn() != null) tops.add(d.topReturn());
                    if (d.bottomReturn() != null) bottoms.add(d.bottomReturn());
                    if (d.longShortReturn() != null) lss.add(d.longShortReturn());
                }
            }
            List<BigDecimal> qMeans = null;
            BigDecimal meanTop = null, meanBottom = null, meanLs = null;
            if (nDatesQuantile > 0) {
                int q = qDays.get(0).size();
                qMeans = new ArrayList<>();
                for (int j = 0; j < q; j++) {
                    double s = 0;
                    for (List<BigDecimal> day : qDays) s += day.get(j).doubleValue();
                    qMeans.add(round8(s / nDatesQuantile));
                }
                meanTop = meanOf(tops);
                meanBottom = meanOf(bottoms);
                meanLs = meanOf(lss);
            }
            String sampleStatus = nDates >= minDates ? "ADEQUATE" : "INSUFFICIENT";
            if (!"ADEQUATE".equals(sampleStatus)) {
                allAdequate = false;
                Map<String, Object> w = new LinkedHashMap<>();
                w.put("code", "INSUFFICIENT_SAMPLE");
                w.put("horizonDays", h);
                w.put("message", "n_dates<min_dates");
                warnings.add(w);
            }
            Map<String, Integer> reasons = new LinkedHashMap<>();
            for (DailyResult d : rows) {
                if (d.reasonCode() != null) reasons.merge(d.reasonCode(), 1, Integer::sum);
            }
            out.add(new HorizonResult(h, nDates, nObs, nDatesQuantile,
                    si.mean(), si.median(), si.std(), ratio(si.meanD(), si.stdD()), si.positiveRatio(),
                    sr.mean(), sr.median(), sr.std(), ratio(sr.meanD(), sr.stdD()), sr.positiveRatio(),
                    meanTop, meanBottom, meanLs, qMeans, sampleStatus, reasons));
        }
        String overall = allAdequate ? "ADEQUATE" : "INSUFFICIENT";
        String hash = R2Checksums.validationResultHash(inputChecksum, out, sortedDaily);
        return new Summary(overall, out, warnings, hash);
    }

    private record Stats(int n, BigDecimal mean, BigDecimal median, BigDecimal std,
                         BigDecimal positiveRatio, double meanD, double stdD) {}

    private static Stats stats(List<BigDecimal> vals) {
        int n = vals.size();
        if (n == 0) return new Stats(0, null, null, null, null, Double.NaN, Double.NaN);
        double[] d = new double[n];
        double sum = 0;
        int positive = 0;
        for (int i = 0; i < n; i++) {
            d[i] = vals.get(i).doubleValue(); sum += d[i];
            if (d[i] > 0) positive++;
        }
        double mean = sum / n;
        double[] sorted = d.clone();
        java.util.Arrays.sort(sorted);
        double median = n % 2 == 1 ? sorted[n / 2] : (sorted[n / 2 - 1] + sorted[n / 2]) / 2.0;
        Double std = null;
        if (n >= 2) {
            double sq = 0; for (double x : d) sq += (x - mean) * (x - mean);
            std = Math.sqrt(sq / (n - 1));
        }
        BigDecimal positiveRatio = BigDecimal.valueOf(positive)
                .divide(BigDecimal.valueOf(n), 6, RoundingMode.HALF_UP);
        return new Stats(n, round8(mean), round8(median), std == null ? null : round8(std),
                positiveRatio, mean, std == null ? Double.NaN : std);
    }

    private static BigDecimal ratio(double mean, double std) {
        if (Double.isNaN(std) || std <= 0) return null;
        return round8(mean / std);
    }

    private static BigDecimal meanOf(List<BigDecimal> vals) {
        if (vals == null || vals.isEmpty()) return null;
        double s = 0; for (BigDecimal v : vals) s += v.doubleValue();
        return round8(s / vals.size());
    }

    private static BigDecimal round8(double v) {
        if (v == 0.0) return BigDecimal.ZERO.setScale(8, RoundingMode.HALF_UP);
        return BigDecimal.valueOf(v).setScale(8, RoundingMode.HALF_UP);
    }
}
