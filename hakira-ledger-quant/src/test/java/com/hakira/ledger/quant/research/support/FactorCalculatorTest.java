package com.hakira.ledger.quant.research.support;

import com.hakira.ledger.quant.SurefireWarmupBase;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FactorCalculatorTest extends SurefireWarmupBase {
    private static Map<String, Object> bar(String date, double close, Double amount) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("trade_date", date); m.put("close", close); m.put("amount", amount);
        return m;
    }

    @Test
    void computesNineMetricsWithLegacyThresholds() {
        List<Map<String, Object>> bars = new ArrayList<>();
        for (int i = 0; i < 60; i++) bars.add(bar("2026-01-" + String.format("%02d", i + 1), 10 + i * 0.1, 1000.0 + i));
        Map<String, Double> v = FactorCalculator.calc(bars);
        assertEquals(9, v.size());
        double ma20 = 0; for (int i = 40; i < 60; i++) ma20 += 10 + i * 0.1; ma20 /= 20;
        assertEquals(ma20, v.get("MA20"), 1e-9);
        assertEquals(bars.get(59).get("close") instanceof Double d ? d : 0, 15.9, 1e-9);
        assertEquals(15.9 / ma20 - 1, v.get("CLOSE_MA20_DIST"), 1e-9);
        assertTrue(v.get("TREND_STRENGTH") > 0); assertEquals(60, FactorCalculator.minHistory("TREND_STRENGTH"));
        assertEquals(25, FactorCalculator.minHistory("MA20_SLOPE"));
    }

    @Test
    void thresholdsMatchLegacyAndInvalidCloseIsFiltered() {
        List<Map<String, Object>> bars = new ArrayList<>();
        for (int i = 0; i < 20; i++) bars.add(bar("2026-02-" + String.format("%02d", i + 1), 10 + i, 100.0));
        assertTrue(FactorCalculator.calc(bars).containsKey("MA20"));
        assertFalse(FactorCalculator.calc(bars).containsKey("ROC20"));
        assertFalse(FactorCalculator.calc(bars).containsKey("MA60"));
        List<Map<String, Object>> withBad = new ArrayList<>(bars);
        for (int i = 0; i < 5; i++) withBad.add(bar("2026-03-0" + (i + 1), 0.0, 100.0));
        Map<String, Double> v = FactorCalculator.calc(withBad);
        assertEquals(FactorCalculator.calc(bars).get("MA20"), v.get("MA20"), 1e-9);
        assertTrue(FactorCalculator.calc(List.of(bar("x", 10, 1.0))).isEmpty());
    }
}
