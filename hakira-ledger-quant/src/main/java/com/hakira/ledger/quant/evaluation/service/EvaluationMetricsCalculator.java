package com.hakira.ledger.quant.evaluation.service;

import com.hakira.ledger.quant.evaluation.model.EvaluationSample;
import com.hakira.ledger.quant.evaluation.support.EvaluationSupport;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-09 指标计算：EVAL_STD_V1（只基于 inMetric 的 reviewed 正式样本）。 */
@Service
public class EvaluationMetricsCalculator {
    private static final BigDecimal ONE = BigDecimal.ONE;

    public static class BenchmarkApplyResult {
        public int missing;
        public int diff;
    }

    /** 逐周期重算基准/超额（caller 负责解析 benchmark 的 resolved/indexCode/closes）。 */
    public BenchmarkApplyResult applyBenchmark(List<EvaluationSample> metricSamples, boolean resolved,
                                               Map<LocalDate, BigDecimal> closes) {
        BenchmarkApplyResult r = new BenchmarkApplyResult();
        for (EvaluationSample s : metricSamples) {
            if (!s.inMetric) continue;
            BigDecimal c0 = closes == null ? null : closes.get(s.decisionDate);
            BigDecimal c1 = closes == null ? null : closes.get(s.reviewDate);
            if (!resolved || c0 == null || c1 == null || c0.signum() <= 0 || c1.signum() <= 0) {
                s.benchmarkReturn = null;
                s.excessReturn = null;
                if (resolved) r.missing++;
                continue;
            }
            BigDecimal ratio = c1.divide(c0, 8, RoundingMode.HALF_UP);
            s.benchmarkReturn = ratio.subtract(ONE).setScale(6, RoundingMode.HALF_UP);
            s.excessReturn = s.netReturn == null ? null
                    : s.netReturn.subtract(s.benchmarkReturn).setScale(6, RoundingMode.HALF_UP);
            if (s.reviewBenchmarkReturn != null && s.reviewBenchmarkReturn.compareTo(s.benchmarkReturn) != 0) r.diff++;
        }
        return r;
    }

    public Map<String, Object> compute(List<EvaluationSample> samples) {
        List<EvaluationSample> R = new ArrayList<>();
        for (EvaluationSample s : samples) if (s.inMetric) R.add(s);
        R.sort(Comparator.comparing((EvaluationSample s) -> s.reviewDate, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(s -> s.decisionId, Comparator.nullsLast(String::compareTo)));
        int reviewedCount = R.size();

        List<BigDecimal> nr = nonNull(R, "nr");
        List<BigDecimal> bre = nonNull(R, "bre");
        List<BigDecimal> ex = nonNull(R, "ex");
        List<BigDecimal> mae = nonNull(R, "mae");
        List<BigDecimal> mfe = nonNull(R, "mfe");
        List<BigDecimal> feesList = nonNull(R, "fees");
        List<BigDecimal> buyList = nonNull(R, "buy");
        List<BigDecimal> netPnlList = nonNull(R, "pnl");

        BigDecimal netReturn = mean(nr);
        BigDecimal benchmarkReturn = mean(bre);
        BigDecimal excessReturn = mean(ex);
        BigDecimal winRate = null;
        if (reviewedCount > 0) {
            long wins = R.stream().filter(s -> s.netPnl != null && s.netPnl.signum() > 0).count();
            winRate = BigDecimal.valueOf(wins).divide(BigDecimal.valueOf(reviewedCount), 6, RoundingMode.HALF_UP);
        }
        BigDecimal profitFactor = null;
        if (reviewedCount > 0) {
            BigDecimal pos = BigDecimal.ZERO, neg = BigDecimal.ZERO;
            for (EvaluationSample s : R) {
                if (s.netPnl == null) continue;
                if (s.netPnl.signum() > 0) pos = pos.add(s.netPnl);
                else if (s.netPnl.signum() < 0) neg = neg.add(s.netPnl.negate());
            }
            if (neg.signum() > 0) profitFactor = pos.divide(neg, 6, RoundingMode.HALF_UP);
        }
        MdResult md = maxDrawdown(R);
        BigDecimal avgMae = mean(mae);
        BigDecimal avgMfe = mean(mfe);
        BigDecimal fees = reviewedCount == 0 ? null : sum(feesList);
        BigDecimal sumBuy = sum(buyList);
        BigDecimal feeRatio = (fees == null || sumBuy.signum() == 0) ? null
                : fees.divide(sumBuy, 6, RoundingMode.HALF_UP);
        BigDecimal turnover = null;
        if (reviewedCount > 0) {
            BigDecimal sumBudget = BigDecimal.ZERO;
            for (EvaluationSample s : R) sumBudget = sumBudget.add(s.totalBudget == null ? BigDecimal.ZERO : s.totalBudget);
            BigDecimal sumTrade = BigDecimal.ZERO;
            for (EvaluationSample s : R) {
                if (s.buyAmount != null) sumTrade = sumTrade.add(s.buyAmount);
                if (s.sellAmount != null) sumTrade = sumTrade.add(s.sellAmount);
            }
            if (sumBudget.signum() > 0) {
                turnover = sumTrade.divide(sumBudget.multiply(BigDecimal.valueOf(2)), 6, RoundingMode.HALF_UP);
            }
        }
        BigDecimal totalNetPnl = reviewedCount == 0 ? null : sum(netPnlList);
        BigDecimal avgNetPnl = reviewedCount == 0 ? null
                : totalNetPnl.divide(BigDecimal.valueOf(reviewedCount), 2, RoundingMode.HALF_UP);
        BigDecimal stdNetReturn = std(nr);
        BigDecimal stdExcessReturn = std(ex);

        Map<String, Object> obs = new LinkedHashMap<>();
        obs.put("netReturn", nr.size());
        obs.put("benchmarkReturn", bre.size());
        obs.put("excessReturn", ex.size());
        obs.put("winRate", reviewedCount);
        obs.put("profitFactor", reviewedCount);
        obs.put("maxDrawdown", md.used);
        obs.put("avgMae", mae.size());
        obs.put("avgMfe", mfe.size());
        obs.put("fees", reviewedCount);
        obs.put("turnover", reviewedCount);
        obs.put("feeRatio", reviewedCount);
        obs.put("totalNetPnl", reviewedCount);
        obs.put("avgNetPnl", reviewedCount);
        obs.put("stdNetReturn", nr.size());
        obs.put("stdExcessReturn", ex.size());

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("definitionsVersion", EvaluationSupport.RULE_VERSION);
        m.put("scope", EvaluationSupport.DEFINITIONS_SCOPE);
        m.put("netReturn", netReturn);
        m.put("benchmarkReturn", benchmarkReturn);
        m.put("excessReturn", excessReturn);
        m.put("winRate", winRate);
        m.put("profitFactor", profitFactor);
        m.put("maxDrawdown", md.value);
        m.put("avgMae", avgMae);
        m.put("avgMfe", avgMfe);
        m.put("fees", fees);
        m.put("turnover", turnover);
        m.put("feeRatio", feeRatio);
        m.put("totalNetPnl", totalNetPnl);
        m.put("avgNetPnl", avgNetPnl);
        m.put("stdNetReturn", stdNetReturn);
        m.put("stdExcessReturn", stdExcessReturn);
        m.put("observations", obs);
        return m;
    }

    public static BigDecimal mean(List<BigDecimal> xs) {
        if (xs == null || xs.isEmpty()) return null;
        BigDecimal sum = sum(xs);
        return sum.divide(BigDecimal.valueOf(xs.size()), MathContext.DECIMAL128).setScale(6, RoundingMode.HALF_UP);
    }

    public static BigDecimal sum(List<BigDecimal> xs) {
        BigDecimal sum = BigDecimal.ZERO;
        if (xs != null) for (BigDecimal x : xs) if (x != null) sum = sum.add(x);
        return sum;
    }

    public static BigDecimal std(List<BigDecimal> xs) {
        if (xs == null || xs.size() < 2) return null;
        BigDecimal sum = sum(xs);
        BigDecimal mean = sum.divide(BigDecimal.valueOf(xs.size()), MathContext.DECIMAL128);
        BigDecimal ss = BigDecimal.ZERO;
        for (BigDecimal x : xs) {
            BigDecimal d = x.subtract(mean);
            ss = ss.add(d.multiply(d));
        }
        BigDecimal var = ss.divide(BigDecimal.valueOf(xs.size() - 1), MathContext.DECIMAL128);
        return var.sqrt(MathContext.DECIMAL128).setScale(6, RoundingMode.HALF_UP);
    }

    private static final class MdResult {
        BigDecimal value;
        int used;
    }

    private MdResult maxDrawdown(List<EvaluationSample> sortedR) {
        MdResult res = new MdResult();
        BigDecimal equity = ONE;
        BigDecimal peak = equity;
        BigDecimal maxDd = null;
        int used = 0;
        for (EvaluationSample s : sortedR) {
            if (s.netReturn == null) continue;
            equity = equity.multiply(ONE.add(s.netReturn)).setScale(6, RoundingMode.HALF_UP);
            if (equity.compareTo(peak) > 0) peak = equity;
            BigDecimal dd = ONE.subtract(equity.divide(peak, MathContext.DECIMAL128)).setScale(6, RoundingMode.HALF_UP);
            if (maxDd == null || dd.compareTo(maxDd) > 0) maxDd = dd;
            used++;
        }
        res.value = maxDd;
        res.used = used;
        return res;
    }

    private List<BigDecimal> nonNull(List<EvaluationSample> R, String which) {
        List<BigDecimal> out = new ArrayList<>();
        for (EvaluationSample s : R) {
            BigDecimal v = switch (which) {
                case "nr" -> s.netReturn;
                case "bre" -> s.benchmarkReturn;
                case "ex" -> s.excessReturn;
                case "mae" -> s.mae;
                case "mfe" -> s.mfe;
                case "fees" -> s.fees;
                case "buy" -> s.buyAmount;
                case "pnl" -> s.netPnl;
                default -> null;
            };
            if (v != null) out.add(v);
        }
        return out;
    }
}
