package com.hakira.ledger.spark.r2;

import com.hakira.ledger.spark.r2.engine.BacktestEngine;
import com.hakira.ledger.spark.r2.engine.BacktestResultHasher;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class BacktestResultHasherTest {
    private static final LocalDate D0 = LocalDate.parse("2026-12-21");
    private static final LocalDate D1 = LocalDate.parse("2026-12-22");

    private static BacktestEngine.EquityRow eq(LocalDate d, String equity) {
        return new BacktestEngine.EquityRow(d, new BigDecimal(equity), new BigDecimal("1.0000000000"),
                new BigDecimal("100.00"), new BigDecimal("10.00"), new BigDecimal("0.0100000000"),
                new BigDecimal("100.000000"), new BigDecimal("1.0000000000"),
                new BigDecimal("0.0100000000"), new BigDecimal("0.0000000000"), 1,
                new BigDecimal("0.00"), new BigDecimal("0.00"), new BigDecimal("0.00"));
    }

    private static BacktestEngine.TradeRow tr(String code, String side) {
        return new BacktestEngine.TradeRow(1, D0, D1, code, side, "REBALANCE", 100, 100, 0,
                new BigDecimal("10.0000"), new BigDecimal("1000.00"), new BigDecimal("5.00"),
                new BigDecimal("0.00"), new BigDecimal("0.01"), "FILLED", null, 1,
                new BigDecimal("0.50000000"), null);
    }

    @Test
    void hashIsDeterministicOrderInsensitiveAndSensitiveToChanges() {
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("finalEquity", new BigDecimal("101.00"));
        metrics.put("metricsVersion", "r2-backtest-metrics-v1");
        List<BacktestEngine.EquityRow> eqs = new ArrayList<>(List.of(eq(D1, "101.00"), eq(D0, "100.00")));
        List<BacktestEngine.TradeRow> trs = new ArrayList<>(List.of(tr("600000", "BUY"), tr("600000", "SELL")));
        String h1 = BacktestResultHasher.resultHash("input", metrics, eqs, trs);
        String h2 = BacktestResultHasher.resultHash("input", metrics,
                List.of(eq(D0, "100.00"), eq(D1, "101.00")),
                List.of(tr("600000", "SELL"), tr("600000", "BUY")));
        assertEquals(h1, h2);
        assertEquals(64, h1.length());
        assertNotEquals(h1, BacktestResultHasher.resultHash("input2", metrics, eqs, trs));
        List<BacktestEngine.EquityRow> changedEq = new ArrayList<>(eqs);
        changedEq.set(0, eq(D1, "101.01"));
        assertNotEquals(h1, BacktestResultHasher.resultHash("input", metrics, changedEq, trs));
        assertNotEquals(h1, BacktestResultHasher.resultHash("input", metrics, eqs,
                List.of(tr("600000", "BUY"), tr("600001", "SELL"))));
    }
}
