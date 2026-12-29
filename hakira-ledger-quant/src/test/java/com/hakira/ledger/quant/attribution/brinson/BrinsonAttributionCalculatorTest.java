package com.hakira.ledger.quant.attribution.brinson;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BrinsonAttributionCalculatorTest {
    private static BigDecimal d(String v) { return new BigDecimal(v); }
    private static void eq(String expected, BigDecimal actual) { assertEquals(0, new BigDecimal(expected).compareTo(actual), () -> "expected " + expected + " got " + actual); }

    @Test
    void twoIndustriesPlusCashReconciles() {
        Map<String, BigDecimal> wp = Map.of("SW21-MED", d("0.6"), "SW21-BANK", d("0.2"), "CASH", d("0.2"));
        Map<String, BigDecimal> rp = Map.of("SW21-MED", d("0.02"), "SW21-BANK", d("-0.01"), "CASH", d("0"));
        Map<String, BigDecimal> wb = Map.of("SW21-MED", d("0.5"), "SW21-BANK", d("0.5"));
        Map<String, BigDecimal> rb = Map.of("SW21-MED", d("0.01"), "SW21-BANK", d("0.02"));
        var r = BrinsonAttributionCalculator.calculate(LocalDate.parse("2026-12-02"), wp, rp, wb, rb);
        eq("0.010", r.portfolioReturn()); eq("0.015", r.benchmarkReturn()); eq("-0.005", r.excessReturn());
        eq("-0.005", r.allocationEffect()); eq("-0.010", r.selectionEffect()); eq("0.010", r.interactionEffect());
        assertEquals(0, r.excessReturn().compareTo(r.totalEffect()));
        assertEquals(3, r.sectors().size());
        var med = r.sectors().stream().filter(s -> s.sectorCode().equals("SW21-MED")).findFirst().orElseThrow();
        eq("-0.0005", med.allocation()); eq("0.005", med.selection()); eq("0.001", med.interaction());
        var cash = r.sectors().stream().filter(s -> s.sectorCode().equals("CASH")).findFirst().orElseThrow();
        eq("-0.003", cash.allocation()); eq("0", cash.selection()); eq("0", cash.interaction());
    }

    @Test
    void zeroPortfolioWeightCancelsSelectionAndInteraction() {
        Map<String, BigDecimal> wp = new LinkedHashMap<>(); wp.put("A", d("0")); wp.put("B", d("1"));
        Map<String, BigDecimal> rp = new LinkedHashMap<>(); rp.put("A", d("0")); rp.put("B", d("0.02"));
        Map<String, BigDecimal> wb = new LinkedHashMap<>(); wb.put("A", d("0.5")); wb.put("B", d("0.5"));
        Map<String, BigDecimal> rb = new LinkedHashMap<>(); rb.put("A", d("0.03")); rb.put("B", d("0.01"));
        var r = BrinsonAttributionCalculator.calculate(LocalDate.parse("2026-12-02"), wp, rp, wb, rb);
        var a = r.sectors().stream().filter(s -> s.sectorCode().equals("A")).findFirst().orElseThrow();
        eq("0", a.portfolioReturn());
        assertEquals(0, a.selection().negate().compareTo(a.interaction()));
        eq("0", a.selection().add(a.interaction()));
        assertEquals(0, r.excessReturn().compareTo(r.totalEffect()));
    }

    @Test
    void absentBenchmarkWeightStillReconciles() {
        Map<String, BigDecimal> wp = Map.of("X", d("1"));
        Map<String, BigDecimal> rp = Map.of("X", d("0.03"));
        Map<String, BigDecimal> wb = Map.of("B", d("1"));
        Map<String, BigDecimal> rb = Map.of("B", d("0.01"));
        var r = BrinsonAttributionCalculator.calculate(LocalDate.parse("2026-12-02"), wp, rp, wb, rb);
        assertEquals(0, r.excessReturn().compareTo(r.totalEffect()));
        assertTrue(r.sectors().size() == 2);
    }
}
