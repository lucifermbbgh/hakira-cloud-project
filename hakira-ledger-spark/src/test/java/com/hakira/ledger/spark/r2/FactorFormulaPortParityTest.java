package com.hakira.ledger.spark.r2;

import com.hakira.ledger.spark.r2.engine.FactorFormulaPort;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** VEC-9-60：9 个 v1 指标与 3-07 FactorCalculator 固定期望（详设 §3.4）逐项相等。 */
class FactorFormulaPortParityTest {
    static List<FactorFormulaPort.FormulaBar> vec960() {
        List<FactorFormulaPort.FormulaBar> bars = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            BigDecimal close = new BigDecimal("10")
                    .add(new BigDecimal("0.1").multiply(BigDecimal.valueOf(i)))
                    .add(new BigDecimal("0.2").multiply(BigDecimal.valueOf(i % 7)))
                    .setScale(4, RoundingMode.HALF_UP);
            BigDecimal amount = BigDecimal.valueOf(1_000_000L + 1000L * i).setScale(2, RoundingMode.HALF_UP);
            bars.add(new FactorFormulaPort.FormulaBar(close, amount));
        }
        return bars;
    }

    private static String fmt(Double v) {
        return BigDecimal.valueOf(v).setScale(6, RoundingMode.HALF_UP).toPlainString();
    }

    @Test
    void vec960MatchesAllNineExpectedValues() {
        Map<String, Double> m = FactorFormulaPort.calc(vec960());
        assertEquals(9, m.size());
        assertEquals("0.219512", fmt(m.get("TREND_STRENGTH")));
        assertEquals("0.122449", fmt(m.get("ROC20")));
        assertEquals("0.514517", fmt(m.get("VOL20")));
        assertEquals("1049500.000000", fmt(m.get("AMT20")));
        assertEquals("62.068966", fmt(m.get("RSI14")));
        assertEquals("15.540000", fmt(m.get("MA20")));
        assertEquals("13.530000", fmt(m.get("MA60")));
        assertEquals("0.061776", fmt(m.get("CLOSE_MA20_DIST")));
        assertEquals("0.034621", fmt(m.get("MA20_SLOPE")));
    }

    @Test
    void minHistoryMatchesDesignAndShortHistoryOmitsMetrics() {
        assertEquals(60, FactorFormulaPort.minHistory("TREND_STRENGTH"));
        assertEquals(21, FactorFormulaPort.minHistory("ROC20"));
        assertEquals(21, FactorFormulaPort.minHistory("VOL20"));
        assertEquals(20, FactorFormulaPort.minHistory("AMT20"));
        assertEquals(15, FactorFormulaPort.minHistory("RSI14"));
        assertEquals(20, FactorFormulaPort.minHistory("MA20"));
        assertEquals(60, FactorFormulaPort.minHistory("MA60"));
        assertEquals(20, FactorFormulaPort.minHistory("CLOSE_MA20_DIST"));
        assertEquals(25, FactorFormulaPort.minHistory("MA20_SLOPE"));
        assertEquals(0, FactorFormulaPort.minHistory("NOPE"));
        List<FactorFormulaPort.FormulaBar> bars = vec960();
        Map<String, Double> shortMap = FactorFormulaPort.calc(bars.subList(0, 20));
        assertNotNull(shortMap.get("MA20"));
        assertNull(shortMap.get("MA60"));
        assertNull(shortMap.get("ROC20"));
        assertNull(FactorFormulaPort.value("NOPE", bars));
        assertTrue(FactorFormulaPort.calc(bars.subList(0, 5)).isEmpty());
    }

    @Test
    void calcFiltersNonPositiveAndNullCloseLike307() {
        List<FactorFormulaPort.FormulaBar> bars = new ArrayList<>();
        bars.add(new FactorFormulaPort.FormulaBar(null, new BigDecimal("0.00")));
        bars.add(new FactorFormulaPort.FormulaBar(new BigDecimal("0.0000"), new BigDecimal("0.00")));
        bars.addAll(vec960());
        Map<String, Double> withJunk = FactorFormulaPort.calc(bars);
        Map<String, Double> clean = FactorFormulaPort.calc(vec960());
        assertEquals(clean.keySet(), withJunk.keySet());
        for (String k : clean.keySet()) assertEquals(clean.get(k), withJunk.get(k), k);
        assertFalse(clean.isEmpty());
    }
}
