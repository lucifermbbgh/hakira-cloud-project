package com.hakira.ledger.spark.r2;

import com.hakira.ledger.spark.r2.engine.ForwardReturnCalculator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ForwardReturnCalculatorTest {
    private static final LocalDate D0 = LocalDate.parse("2026-12-18"); // Fri
    private static final LocalDate D1 = LocalDate.parse("2026-12-21");
    private static final LocalDate D2 = LocalDate.parse("2026-12-22");
    private static final LocalDate D3 = LocalDate.parse("2026-12-23");
    private static final List<LocalDate> DAYS = List.of(D0, D1, D2, D3);

    @Test
    void windowUsesNextOpenAndTHorizonClose() {
        ForwardReturnCalculator.Window w1 = ForwardReturnCalculator.window(DAYS, 0, 1);
        assertTrue(w1.available());
        assertEquals(D1, w1.entryDate()); assertEquals(D1, w1.exitDate());
        ForwardReturnCalculator.Window w2 = ForwardReturnCalculator.window(DAYS, 0, 2);
        assertEquals(D1, w2.entryDate()); assertEquals(D2, w2.exitDate());
        ForwardReturnCalculator.Window out = ForwardReturnCalculator.window(DAYS, 2, 2);
        assertFalse(out.available());
        assertEquals(D3, out.entryDate()); assertNull(out.exitDate());
        ForwardReturnCalculator.Window out2 = ForwardReturnCalculator.window(DAYS, 3, 1);
        assertFalse(out2.available()); assertNull(out2.entryDate()); assertNull(out2.exitDate());
    }

    @Test
    void crossSectionFiltersStatusOpenCloseAndComputesRatio() {
        Map<String, BigDecimal> vals = new HashMap<>();
        vals.put("A", new BigDecimal("1")); vals.put("B", new BigDecimal("2"));
        vals.put("C", new BigDecimal("3")); vals.put("D", new BigDecimal("4"));
        vals.put("E", new BigDecimal("5"));
        Map<LocalDate, Map<String, ForwardReturnCalculator.Bar>> bars = new HashMap<>();
        Map<String, ForwardReturnCalculator.Bar> entry = new HashMap<>();
        entry.put("A", new ForwardReturnCalculator.Bar(new BigDecimal("10"), new BigDecimal("10"), "NORMAL"));
        entry.put("B", new ForwardReturnCalculator.Bar(new BigDecimal("20"), new BigDecimal("20"), "NORMAL"));
        entry.put("C", new ForwardReturnCalculator.Bar(new BigDecimal("30"), new BigDecimal("30"), "LIMIT_UP"));
        entry.put("D", new ForwardReturnCalculator.Bar(null, new BigDecimal("40"), "NORMAL"));
        entry.put("E", new ForwardReturnCalculator.Bar(new BigDecimal("50"), new BigDecimal("50"), "NORMAL"));
        bars.put(D1, entry);
        Map<String, ForwardReturnCalculator.Bar> exit = new HashMap<>();
        exit.put("A", new ForwardReturnCalculator.Bar(null, new BigDecimal("11"), "NORMAL"));
        exit.put("B", new ForwardReturnCalculator.Bar(null, new BigDecimal("18"), "NORMAL"));
        exit.put("C", new ForwardReturnCalculator.Bar(null, new BigDecimal("31"), "NORMAL"));
        exit.put("D", new ForwardReturnCalculator.Bar(null, new BigDecimal("41"), "NORMAL"));
        bars.put(D2, exit);
        ForwardReturnCalculator.Window w = ForwardReturnCalculator.window(DAYS, 0, 2);
        List<ForwardReturnCalculator.Sample> out = ForwardReturnCalculator.crossSection(w, vals, bars);
        assertEquals(2, out.size());
        assertEquals("A", out.get(0).code());
        assertEquals(0.1, out.get(0).forwardReturn(), 1e-12);
        assertEquals("B", out.get(1).code());
        assertEquals(-0.1, out.get(1).forwardReturn(), 1e-12);
        assertTrue(ForwardReturnCalculator.crossSection(ForwardReturnCalculator.window(DAYS, 3, 1),
                vals, bars).isEmpty());
    }

    @Test
    void exitCloseMustBePositiveAndEntryBarMustExist() {
        Map<String, BigDecimal> vals = Map.of("A", BigDecimal.ONE, "B", BigDecimal.TEN);
        Map<LocalDate, Map<String, ForwardReturnCalculator.Bar>> bars = new HashMap<>();
        bars.put(D1, Map.of("A", new ForwardReturnCalculator.Bar(BigDecimal.TEN, BigDecimal.TEN, "NORMAL"),
                "B", new ForwardReturnCalculator.Bar(BigDecimal.TEN, BigDecimal.TEN, "NORMAL")));
        Map<String, ForwardReturnCalculator.Bar> ex = new HashMap<>();
        ex.put("A", new ForwardReturnCalculator.Bar(null, BigDecimal.ZERO, "NORMAL"));
        ex.put("B", new ForwardReturnCalculator.Bar(null, new BigDecimal("10"), "NORMAL"));
        bars.put(D2, ex);
        List<ForwardReturnCalculator.Sample> out = ForwardReturnCalculator.crossSection(
                ForwardReturnCalculator.window(DAYS, 0, 2), vals, bars);
        assertEquals(1, out.size());
        assertEquals("B", out.get(0).code());
        assertEquals(0.0, out.get(0).forwardReturn(), 1e-12);
    }
}
