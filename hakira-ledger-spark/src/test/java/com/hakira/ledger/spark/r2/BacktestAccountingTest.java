package com.hakira.ledger.spark.r2;

import com.hakira.ledger.spark.r2.engine.BacktestAccounting;
import com.hakira.ledger.spark.r2.support.R2JobException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BacktestAccountingTest {
    private static void eq(String exp, BigDecimal act) {
        assertEquals(0, new BigDecimal(exp).compareTo(act), "expected " + exp + " got " + act);
    }

    @Test
    void singleAggregationRoundsEachPositionBeforeSumming() {
        // 2 × round2(1×1.005)=1.01 → 2.02；不是 round2(2×1.005)=2.01
        BigDecimal a = BacktestAccounting.marketValue(1, new BigDecimal("1.0050"));
        BigDecimal b = BacktestAccounting.marketValue(1, new BigDecimal("1.0050"));
        eq("1.01", a);
        eq("2.02", BacktestAccounting.sumMarketValues(List.of(a, b)));
        eq("3.02", BacktestAccounting.equity(new BigDecimal("1.00"), new BigDecimal("2.02")));
    }

    @Test
    void averageCostIncludesBuyFeesAndRoundsSix() {
        BigDecimal avg = BacktestAccounting.averageCost(100, new BigDecimal("10.000000"),
                new BigDecimal("1000.00"), new BigDecimal("5.00"), 200);
        eq("10.025000", avg);
        BigDecimal first = BacktestAccounting.averageCost(0, null, new BigDecimal("1000.00"),
                new BigDecimal("5.00"), 100);
        eq("10.050000", first);
    }

    @Test
    void invariantHelperThrowsWithStableCode() {
        R2JobException e = assertThrows(R2JobException.class,
                () -> BacktestAccounting.require(false, "equity mismatch"));
        assertEquals("BACKTEST_ACCOUNTING_INVARIANT_FAILED", e.errorCode());
        BacktestAccounting.require(true, "ok");
    }
}
