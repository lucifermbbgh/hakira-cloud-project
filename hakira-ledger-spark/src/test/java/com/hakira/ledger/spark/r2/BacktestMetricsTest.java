package com.hakira.ledger.spark.r2;

import com.hakira.ledger.spark.r2.engine.BacktestEngine;
import com.hakira.ledger.spark.r2.engine.BacktestMetrics;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class BacktestMetricsTest {
    private static final LocalDate D0 = LocalDate.parse("2026-12-21");
    private static final LocalDate D1 = LocalDate.parse("2026-12-22");
    private static final LocalDate D2 = LocalDate.parse("2026-12-23");

    private static BacktestEngine.EquityRow eq(LocalDate d, String equity, String idx, String cash,
                                               String pv, String dr, String bIndex, String bRet) {
        return new BacktestEngine.EquityRow(d, new BigDecimal(equity), new BigDecimal(idx),
                new BigDecimal(cash), new BigDecimal(pv), dr == null ? null : new BigDecimal(dr),
                new BigDecimal("100.000000"), new BigDecimal(bIndex),
                bRet == null ? null : new BigDecimal(bRet), new BigDecimal("0.0000000000"),
                1, new BigDecimal("0.00"), new BigDecimal("0.00"), new BigDecimal("0.00"));
    }

    private static BacktestEngine.TradeRow trade(int seq, String side, String status, int filled,
                                                  String amount, String commission, String stamp, String transfer) {
        return new BacktestEngine.TradeRow(seq, D0, D1, "600000", side, "REBALANCE", 100, filled,
                filled == 100 ? 0 : 100 - filled, new BigDecimal("10.0000"),
                amount == null ? null : new BigDecimal(amount), new BigDecimal(commission),
                new BigDecimal(stamp), new BigDecimal(transfer), status, null, 1, null, null);
    }

    @Test
    void metricsUseKRangesAndAllListedFieldsArePresent() {
        List<BacktestEngine.EquityRow> equity = List.of(
                eq(D0, "100.00", "1.0000000000", "100.00", "0.00", null, "1.0000000000", null),
                eq(D1, "110.00", "1.1000000000", "80.00", "30.00", "0.1000000000", "1.0000000000", "0.0000000000"),
                eq(D2, "99.00", "0.9900000000", "70.00", "29.00", "-0.1000000000", "1.0500000000", "0.0500000000"));
        List<BacktestEngine.TradeRow> trades = List.of(
                trade(1, "BUY", "FILLED", 100, "50.00", "1.00", "0.00", "1.00"),
                trade(2, "SELL", "PARTIALLY_FILLED", 1, "30.00", "1.00", "1.00", "1.00"),
                trade(3, "BUY", "EXPIRED", 0, null, "0.00", "0.00", "0.00"),
                trade(4, "BUY", "REJECTED", 0, null, "0.00", "0.00", "0.00"),
                trade(5, "BUY", "SKIPPED", 0, null, "0.00", "0.00", "0.00"));
        Map<String, Object> m = BacktestMetrics.compute(equity, trades);
        assertEquals(new BigDecimal("100.00"), m.get("initialEquity"));
        assertEquals(new BigDecimal("99.00"), m.get("finalEquity"));
        assertEquals(new BigDecimal("-0.0100000000"), m.get("totalReturn"));
        double expectedAnnual = Math.pow(99.0 / 100.0, 250.0 / 2) - 1.0;
        assertEquals(0, BigDecimal.valueOf(expectedAnnual).setScale(10, java.math.RoundingMode.HALF_UP)
                .compareTo((BigDecimal) m.get("annualizedReturn")));
        double sd = Math.sqrt((Math.pow(0.1 - 0.0, 2) + Math.pow(-0.1 - 0.0, 2)) / 1.0) * Math.sqrt(250.0);
        assertEquals(0, BigDecimal.valueOf(sd).setScale(10, java.math.RoundingMode.HALF_UP)
                .compareTo((BigDecimal) m.get("annualizedVolatility")));
        assertEquals(new BigDecimal("0.1000000000"), m.get("maxDrawdown"));
        assertEquals(D1.toString(), m.get("maxDrawdownStartDate"));
        assertEquals(D2.toString(), m.get("maxDrawdownEndDate"));
        assertEquals(new BigDecimal("0.0500000000"), m.get("benchmarkTotalReturn"));
        assertEquals(new BigDecimal("-0.0600000000"), m.get("excessTotalReturn"));
        assertEquals(new BigDecimal("103.000000"), m.get("averageEquity"));
        assertEquals(new BigDecimal("5.00"), m.get("totalFees"));
        assertEquals(new BigDecimal("2.00"), m.get("totalCommission"));
        assertEquals(new BigDecimal("1.00"), m.get("totalStampDuty"));
        assertEquals(new BigDecimal("2.00"), m.get("totalTransferFee"));
        assertEquals(new BigDecimal("50.00"), m.get("buyAmount"));
        assertEquals(new BigDecimal("30.00"), m.get("sellAmount"));
        assertEquals(1, m.get("filledOrderCount"));
        assertEquals(1, m.get("partialOrderCount"));
        assertEquals(1, m.get("expiredOrderCount"));
        assertEquals(1, m.get("rejectedOrderCount"));
        assertEquals(1, m.get("skippedOrderCount"));
        assertEquals(1, m.get("holdingsCountEnd"));
        assertEquals(new BigDecimal("70.00"), m.get("cashEnd"));
        assertEquals(250, m.get("annualizationDays"));
        assertEquals("r2-backtest-metrics-v1", m.get("metricsVersion"));
        assertEquals(28, m.size()); // 全部字段包含 null 都写
        assertEquals(0, new BigDecimal("80.00").divide(new BigDecimal("206.00"), 10,
                java.math.RoundingMode.HALF_UP).compareTo((BigDecimal) m.get("turnoverRatio")));
    }

    @Test
    void kOneHasNoVolatilityAndNoDrawdownDates() {
        List<BacktestEngine.EquityRow> equity = List.of(
                eq(D0, "100.00", "1.0000000000", "100.00", "0.00", null, "1.0000000000", null),
                eq(D1, "101.00", "1.0100000000", "100.00", "1.00", "0.0100000000", "1.0000000000", "0.0000000000"));
        Map<String, Object> m = BacktestMetrics.compute(equity, List.of());
        assertNull(m.get("annualizedVolatility"));
        assertEquals(new BigDecimal("0E-10"), m.get("maxDrawdown"));
        assertNull(m.get("maxDrawdownStartDate"));
        assertNull(m.get("maxDrawdownEndDate"));
        assertEquals(250, m.get("annualizationDays"));
    }
}