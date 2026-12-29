package com.hakira.ledger.quant.evaluation.v2;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-12 评估 v2：仅基于日度 TWR 序列计算组合风险调整指标（不改 EVAL_STD_V1）。 */
public final class EvaluationV2Calculator {
    private EvaluationV2Calculator() {}

    private static final MathContext MC = MathContext.DECIMAL128;
    private static final BigDecimal ONE = BigDecimal.ONE;
    private static final BigDecimal SQRT_252 = BigDecimal.valueOf(Math.sqrt(252.0));
    public static final int ANNUALIZATION_DAYS = 252;
    private static final int SCALE = 10;

    public record Result(Map<String, Object> metrics, List<String> warnings) {}

    private static BigDecimal q(BigDecimal v) { return v == null ? null : v.setScale(SCALE, RoundingMode.HALF_UP); }
    private static BigDecimal sum(List<BigDecimal> xs) { BigDecimal s = BigDecimal.ZERO; for (BigDecimal x : xs) s = s.add(x); return s; }
    private static BigDecimal mean(List<BigDecimal> xs) { return xs.isEmpty() ? null : sum(xs).divide(BigDecimal.valueOf(xs.size()), MC); }
    private static BigDecimal sampleStd(List<BigDecimal> xs) {
        if (xs == null || xs.size() < 2) return null;
        BigDecimal m = mean(xs), ss = BigDecimal.ZERO;
        for (BigDecimal x : xs) { BigDecimal d = x.subtract(m); ss = ss.add(d.multiply(d)); }
        return ss.divide(BigDecimal.valueOf(xs.size() - 1L), MC).sqrt(MC);
    }
    public static BigDecimal cumulative(List<BigDecimal> rs) {
        BigDecimal w = ONE; for (BigDecimal r : rs) w = w.multiply(ONE.add(r)); return w.subtract(ONE);
    }
    private static BigDecimal annualize(BigDecimal cumulative, int n) {
        if (n <= 0) return null;
        double base = ONE.add(cumulative).doubleValue();
        if (base <= 0) return null;
        return BigDecimal.valueOf(Math.pow(base, (double) ANNUALIZATION_DAYS / n) - 1.0);
    }

    /** returns 为日度 TWR 收益，benchmarkReturns 与 returns 等长且不能为 null。 */
    public static Result calculate(List<BigDecimal> returns, List<BigDecimal> benchmarkReturns, BigDecimal riskFreeRateAnnual) {
        List<String> warnings = new ArrayList<>();
        Map<String, Object> m = new LinkedHashMap<>();
        int n = returns == null ? 0 : returns.size();
        m.put("sampleDays", n);
        BigDecimal rf = riskFreeRateAnnual == null ? BigDecimal.ZERO : riskFreeRateAnnual;
        if (rf.compareTo(BigDecimal.ZERO) == 0) warnings.add("RISK_FREE_RATE_ZERO_ASSUMED");
        if (n < 2) {
            warnings.add("INSUFFICIENT_SAMPLE_DAYS");
            return new Result(m, warnings);
        }
        BigDecimal twr = cumulative(returns);
        BigDecimal mean = mean(returns);
        BigDecimal std = sampleStd(returns);
        BigDecimal vol = std == null ? null : std.multiply(SQRT_252);
        BigDecimal annReturn = annualize(twr, n);
        BigDecimal annMean = mean.multiply(BigDecimal.valueOf(ANNUALIZATION_DAYS));
        BigDecimal sharpe = null;
        if (std != null && std.compareTo(BigDecimal.ZERO) > 0) {
            sharpe = annMean.subtract(rf).divide(vol, MC);
        } else warnings.add("VOLATILITY_ZERO_OR_INSUFFICIENT");
        BigDecimal downsideDaily = BigDecimal.ZERO;
        for (BigDecimal r : returns) {
            BigDecimal x = r.compareTo(BigDecimal.ZERO) < 0 ? r : BigDecimal.ZERO;
            downsideDaily = downsideDaily.add(x.multiply(x));
        }
        BigDecimal downside = downsideDaily.divide(BigDecimal.valueOf(n), MC).sqrt(MC).multiply(SQRT_252);
        BigDecimal sortino = null;
        if (downside.compareTo(BigDecimal.ZERO) > 0) sortino = annMean.subtract(rf).divide(downside, MC);
        else warnings.add("NO_DOWNSIDE_RISK_SORTINO_NULL");
        BigDecimal wealth = ONE, peak = ONE, maxDd = BigDecimal.ZERO;
        int peakAt = 0, maxDur = 0;
        for (int i = 0; i < n; i++) {
            wealth = wealth.multiply(ONE.add(returns.get(i)));
            if (wealth.compareTo(peak) > 0) { peak = wealth; peakAt = i + 1; }
            else maxDur = Math.max(maxDur, (i + 1) - peakAt);
            BigDecimal dd = ONE.subtract(wealth.divide(peak, MC));
            if (dd.compareTo(maxDd) > 0) maxDd = dd;
        }
        BigDecimal calmar = null;
        if (maxDd.compareTo(BigDecimal.ZERO) > 0 && annReturn != null) calmar = annReturn.divide(maxDd, MC);
        else warnings.add("ZERO_MAX_DRAWDOWN_CALMAR_NULL");
        m.put("twr", q(twr));
        m.put("annualizedReturn", q(annReturn));
        m.put("annualizedMeanReturn", q(annMean));
        m.put("annualizedVolatility", q(vol));
        m.put("sharpeRatio", q(sharpe));
        m.put("downsideDeviationAnnualized", q(downside));
        m.put("sortinoRatio", q(sortino));
        m.put("maxDrawdown", q(maxDd));
        m.put("maxDrawdownDurationDays", maxDur);
        m.put("calmarRatio", q(calmar));
        // 基准/超额：只有全样本 benchmark 收益齐全时才计算
        boolean bmOk = benchmarkReturns != null && benchmarkReturns.size() == n;
        if (bmOk) for (BigDecimal b : benchmarkReturns) if (b == null) { bmOk = false; break; }
        if (bmOk) {
            BigDecimal bTwr = cumulative(benchmarkReturns);
            BigDecimal bAnn = annualize(bTwr, n);
            BigDecimal bStd = sampleStd(benchmarkReturns);
            List<BigDecimal> active = new ArrayList<>();
            for (int i = 0; i < n; i++) active.add(returns.get(i).subtract(benchmarkReturns.get(i)));
            BigDecimal activeMean = mean(active);
            BigDecimal activeStd = sampleStd(active);
            BigDecimal te = activeStd == null ? null : activeStd.multiply(SQRT_252);
            BigDecimal ir = null;
            if (te != null && te.compareTo(BigDecimal.ZERO) > 0) ir = activeMean.multiply(BigDecimal.valueOf(ANNUALIZATION_DAYS)).divide(te, MC);
            else warnings.add("TRACKING_ERROR_ZERO_IR_NULL");
            m.put("benchmarkTwr", q(bTwr));
            m.put("benchmarkAnnualizedReturn", q(bAnn));
            m.put("benchmarkAnnualizedVolatility", bStd == null ? null : q(bStd.multiply(SQRT_252)));
            m.put("excessReturn", q(twr.subtract(bTwr)));
            m.put("annualizedExcessReturn", annReturn == null || bAnn == null ? null : q(annReturn.subtract(bAnn)));
            m.put("trackingErrorAnnualized", q(te));
            m.put("informationRatio", q(ir));
        } else {
            warnings.add("BENCHMARK_RETURNS_INCOMPLETE");
        }
        return new Result(m, warnings);
    }
}