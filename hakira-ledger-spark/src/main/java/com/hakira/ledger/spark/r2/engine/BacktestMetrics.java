package com.hakira.ledger.spark.r2.engine;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** r2-backtest-metrics-v1（详设 §5.11）：K = D 行数−1；年化/波动用 K；averageEquity 含 K+1 点。 */
public final class BacktestMetrics {
    private BacktestMetrics() {}

    public static final String METRICS_VERSION = "r2-backtest-metrics-v1";
    public static final int ANNUALIZATION_DAYS = 250;
    private static final BigDecimal ONE = BigDecimal.ONE;

    public static Map<String, Object> compute(List<BacktestEngine.EquityRow> equity,
                                              List<BacktestEngine.TradeRow> trades) {
        int K = equity.size() - 1;
        if (K < 1) throw new IllegalArgumentException("equity rows must be >= 2");
        BigDecimal e0 = equity.get(0).equity();
        BigDecimal eK = equity.get(K).equity();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("initialEquity", e0.setScale(2, RoundingMode.HALF_UP));
        m.put("finalEquity", eK.setScale(2, RoundingMode.HALF_UP));

        double ratio = eK.doubleValue() / e0.doubleValue();
        BigDecimal totalReturn = r10(BigDecimal.valueOf(ratio).subtract(ONE));
        m.put("totalReturn", totalReturn);
        m.put("annualizedReturn", r10(BigDecimal.valueOf(Math.pow(Math.max(ratio, 0), ANNUALIZATION_DAYS / (double) K) - 1)));

        Double vol = null;
        if (K >= 2) {
            double[] rs = new double[K];
            double sum = 0;
            for (int i = 1; i <= K; i++) {
                BigDecimal dr = equity.get(i).dailyReturn();
                rs[i - 1] = dr == null ? 0.0 : dr.doubleValue();
                sum += rs[i - 1];
            }
            double mean = sum / K;
            double sq = 0; for (double r : rs) sq += (r - mean) * (r - mean);
            vol = Math.sqrt(sq / (K - 1)) * Math.sqrt(ANNUALIZATION_DAYS);
        }
        m.put("annualizedVolatility", vol == null ? null : r10(BigDecimal.valueOf(vol)));

        BigDecimal peak = e0;
        int peakIdx = 0;
        double maxDd = 0.0;
        int ddStart = -1, ddEnd = -1;
        for (int i = 0; i <= K; i++) {
            BigDecimal e = equity.get(i).equity();
            if (e.compareTo(peak) > 0) { peak = e; peakIdx = i; }
            if (peak.signum() > 0) {
                double dd = 1.0 - e.doubleValue() / peak.doubleValue();
                if (dd > maxDd) { maxDd = dd; ddStart = peakIdx; ddEnd = i; }
            }
        }
        m.put("maxDrawdown", r10(BigDecimal.valueOf(maxDd)));
        m.put("maxDrawdownStartDate", ddStart < 0 ? null : equity.get(ddStart).tradeDate().toString());
        m.put("maxDrawdownEndDate", ddEnd < 0 ? null : equity.get(ddEnd).tradeDate().toString());

        BigDecimal bK = equity.get(K).benchmarkIndex();
        BigDecimal benchTotal = bK == null ? null : r10(bK.subtract(ONE));
        m.put("benchmarkTotalReturn", benchTotal);
        m.put("excessTotalReturn",
                benchTotal == null ? null : r10(totalReturn.subtract(benchTotal)));

        BigDecimal sumEquity = BigDecimal.ZERO;
        for (BacktestEngine.EquityRow row : equity) sumEquity = sumEquity.add(row.equity());
        BigDecimal avgEquity = sumEquity.divide(BigDecimal.valueOf(equity.size()), 6, RoundingMode.HALF_UP);
        m.put("averageEquity", avgEquity);

        BigDecimal buyAmount = new BigDecimal("0.00"), sellAmount = new BigDecimal("0.00");
        BigDecimal totalCommission = new BigDecimal("0.00"), totalStamp = new BigDecimal("0.00"),
                totalTransfer = new BigDecimal("0.00");
        int filled = 0, partial = 0, expired = 0, rejected = 0, skipped = 0;
        for (BacktestEngine.TradeRow t : trades) {
            if (t.amount() != null && t.filledQty() > 0) {
                if ("BUY".equals(t.side())) buyAmount = buyAmount.add(t.amount());
                else if ("SELL".equals(t.side())) sellAmount = sellAmount.add(t.amount());
            }
            if (t.commission() != null) totalCommission = totalCommission.add(t.commission());
            if (t.stampDuty() != null) totalStamp = totalStamp.add(t.stampDuty());
            if (t.transferFee() != null) totalTransfer = totalTransfer.add(t.transferFee());
            switch (String.valueOf(t.status())) {
                case "FILLED" -> filled++;
                case "PARTIALLY_FILLED" -> partial++;
                case "EXPIRED" -> expired++;
                case "REJECTED" -> rejected++;
                case "SKIPPED" -> skipped++;
                default -> { }
            }
        }
        BigDecimal totalFees = totalCommission.add(totalStamp).add(totalTransfer)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal turnover = avgEquity.signum() <= 0 ? null
                : r10(buyAmount.add(sellAmount).divide(avgEquity.multiply(BigDecimal.valueOf(2)), 16, RoundingMode.HALF_UP));
        m.put("turnoverRatio", turnover);
        m.put("totalFees", totalFees);
        m.put("totalCommission", totalCommission.setScale(2, RoundingMode.HALF_UP));
        m.put("totalStampDuty", totalStamp.setScale(2, RoundingMode.HALF_UP));
        m.put("totalTransferFee", totalTransfer.setScale(2, RoundingMode.HALF_UP));
        m.put("feeRatio", avgEquity.signum() <= 0 ? null
                : r10(totalFees.divide(avgEquity, 16, RoundingMode.HALF_UP)));
        m.put("buyAmount", buyAmount.setScale(2, RoundingMode.HALF_UP));
        m.put("sellAmount", sellAmount.setScale(2, RoundingMode.HALF_UP));
        m.put("filledOrderCount", filled);
        m.put("partialOrderCount", partial);
        m.put("expiredOrderCount", expired);
        m.put("rejectedOrderCount", rejected);
        m.put("skippedOrderCount", skipped);
        m.put("holdingsCountEnd", equity.get(K).holdingsCount());
        m.put("cashEnd", equity.get(K).cash().setScale(2, RoundingMode.HALF_UP));
        m.put("annualizationDays", ANNUALIZATION_DAYS);
        m.put("metricsVersion", METRICS_VERSION);
        return m;
    }

    private static BigDecimal r10(BigDecimal v) {
        return v.setScale(10, RoundingMode.HALF_UP);
    }

    public static int filledOrderCount(Map<String, Object> metrics) {
        Object v = metrics.get("filledOrderCount");
        return v instanceof Number n ? n.intValue() : 0;
    }
}
