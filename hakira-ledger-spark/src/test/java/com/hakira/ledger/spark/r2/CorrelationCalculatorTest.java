package com.hakira.ledger.spark.r2;

import com.hakira.ledger.spark.r2.engine.CorrelationCalculator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CorrelationCalculatorTest {
    private static final LocalDate D1 = LocalDate.parse("2026-12-21");
    private static final LocalDate D2 = LocalDate.parse("2026-12-22");
    private static final LocalDate D3 = LocalDate.parse("2026-12-23");

    private static Map<LocalDate, Map<String, BigDecimal>> map(String... vals) {
        Map<LocalDate, Map<String, BigDecimal>> m = new HashMap<>();
        for (int i = 0; i + 1 < vals.length; i += 2) {
            Map<String, BigDecimal> v = new HashMap<>();
            for (int j = 0; j < 4; j++) v.put("C" + j, new BigDecimal(vals[i + 1]));
            m.put(LocalDate.parse(vals[i]), v);
        }
        return m;
    }

    @Test
    void selfCorrelationIsOneAndSummaryIsComputed() {
        Map<LocalDate, Map<String, BigDecimal>> a = new HashMap<>();
        Map<LocalDate, Map<String, BigDecimal>> b = new HashMap<>();
        for (LocalDate d : List.of(D1, D2, D3)) {
            a.put(d, Map.of("A", new BigDecimal("1"), "B", new BigDecimal("2"),
                    "C", new BigDecimal("3"), "D", new BigDecimal("4")));
            b.put(d, a.get(d));
        }
        CorrelationCalculator.Outcome o = CorrelationCalculator.compute(List.of(D3, D1, D2),
                a, b, 3, 3);
        assertEquals(3, o.nDates());
        assertEquals(12L, o.nObs());
        assertEquals("1.00000000", o.meanCorr().toPlainString());
        assertEquals("0.00000000", o.stdCorr().toPlainString());
        assertEquals("1.00000000", o.minCorr().toPlainString());
        assertEquals("1.00000000", o.maxCorr().toPlainString());
        assertEquals("1.000000", o.positiveRatio().toPlainString());
        assertEquals("ADEQUATE", o.sampleStatus());
        assertEquals(D1, o.daily().get(0).tradeDate());
        assertEquals(4, o.daily().get(0).n());
    }

    @Test
    void spearmanNotPerfectAndMinObsSkip() {
        Map<LocalDate, Map<String, BigDecimal>> a = new HashMap<>();
        Map<LocalDate, Map<String, BigDecimal>> b = new HashMap<>();
        a.put(D1, Map.of("A", new BigDecimal("1"), "B", new BigDecimal("2"),
                "C", new BigDecimal("3"), "D", new BigDecimal("4")));
        b.put(D1, Map.of("A", new BigDecimal("1"), "B", new BigDecimal("3"),
                "C", new BigDecimal("2"), "D", new BigDecimal("4")));
        a.put(D2, Map.of("A", BigDecimal.ONE, "B", new BigDecimal("2")));
        b.put(D2, Map.of("A", BigDecimal.ONE, "B", new BigDecimal("2")));
        CorrelationCalculator.Outcome o = CorrelationCalculator.compute(List.of(D1, D2),
                a, b, 3, 3);
        assertEquals(1, o.nDates());
        assertEquals(4L, o.nObs());
        assertEquals(0.8, o.daily().get(0).corr().doubleValue(), 1e-12);
        assertEquals("INSUFFICIENT", o.sampleStatus());

        CorrelationCalculator.Outcome none = CorrelationCalculator.compute(List.of(D1, D2),
                a, b, 10, 3);
        assertEquals(0, none.nDates());
        assertNull(none.meanCorr()); assertNull(none.stdCorr());
        assertTrue(none.daily().isEmpty());
    }
}
