package com.hakira.ledger.quant.tca;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** PHASE3-12 TCA pure arithmetic; positive cost means adverse to the account. */
final class TcaCalculator {
    private static final BigDecimal BPS = new BigDecimal("10000");
    private TcaCalculator() {}

    static BigDecimal slippageBps(String side, BigDecimal fill, BigDecimal benchmark) {
        if (fill == null || benchmark == null || benchmark.signum() <= 0) return null;
        if (!"BUY".equals(side) && !"SELL".equals(side)) return null;
        BigDecimal adverse = "BUY".equals(side) ? fill.subtract(benchmark) : benchmark.subtract(fill);
        return adverse.divide(benchmark, 12, RoundingMode.HALF_UP).multiply(BPS).setScale(4, RoundingMode.HALF_UP);
    }

    static BigDecimal shortfallAmount(String side, BigDecimal fill, BigDecimal benchmark, long qty) {
        if (fill == null || benchmark == null || benchmark.signum() <= 0 || qty <= 0) return null;
        if (!"BUY".equals(side) && !"SELL".equals(side)) return null;
        BigDecimal adverse = "BUY".equals(side) ? fill.subtract(benchmark) : benchmark.subtract(fill);
        return adverse.multiply(BigDecimal.valueOf(qty)).setScale(2, RoundingMode.HALF_UP);
    }

    static BigDecimal weightedBps(BigDecimal shortfallAmount, BigDecimal benchmarkNotional) {
        if (shortfallAmount == null || benchmarkNotional == null || benchmarkNotional.signum() <= 0) return null;
        return shortfallAmount.divide(benchmarkNotional, 12, RoundingMode.HALF_UP).multiply(BPS).setScale(4, RoundingMode.HALF_UP);
    }

    static BigDecimal ratio(long numerator, long denominator) {
        if (denominator == 0) return null;
        return BigDecimal.valueOf(numerator).divide(BigDecimal.valueOf(denominator), 8, RoundingMode.HALF_UP);
    }

    static BigDecimal ratio(BigDecimal numerator, BigDecimal denominator) {
        if (numerator == null || denominator == null || denominator.signum() == 0) return null;
        return numerator.divide(denominator, 8, RoundingMode.HALF_UP);
    }
}
