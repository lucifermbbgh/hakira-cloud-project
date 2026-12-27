package com.hakira.ledger.spark.r2.engine;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** 分层收益：按 (value ASC, code ASC) 排序，0-based group=floor(i×q/n)；top=Qq，bottom=Q1。 */
public final class QuantileCalculator {
    private QuantileCalculator() {}

    public record Result(List<BigDecimal> quantileReturns, BigDecimal topReturn,
                         BigDecimal bottomReturn, BigDecimal longShortReturn) {}

    /** 调用方需保证 n≥q；n<q 返回 null。 */
    public static Result compute(List<ForwardReturnCalculator.Sample> samples, int q) {
        if (samples == null || q <= 0 || samples.size() < q) return null;
        int n = samples.size();
        List<ForwardReturnCalculator.Sample> sorted = new ArrayList<>(samples);
        sorted.sort(Comparator.comparing(ForwardReturnCalculator.Sample::factorValue)
                .thenComparing(ForwardReturnCalculator.Sample::code));
        double[] sums = new double[q];
        int[] counts = new int[q];
        for (int i = 0; i < n; i++) {
            int g = (int) (((long) i * q) / n);
            sums[g] += sorted.get(i).forwardReturn();
            counts[g]++;
        }
        List<BigDecimal> ret = new ArrayList<>(q);
        for (int g = 0; g < q; g++) {
            double mean = counts[g] == 0 ? 0.0 : sums[g] / counts[g];
            ret.add(BigDecimal.valueOf(mean).setScale(8, RoundingMode.HALF_UP));
        }
        BigDecimal top = ret.get(q - 1);
        BigDecimal bottom = ret.get(0);
        BigDecimal ls = top.subtract(bottom).setScale(8, RoundingMode.HALF_UP);
        return new Result(ret, top, bottom, ls);
    }
}
