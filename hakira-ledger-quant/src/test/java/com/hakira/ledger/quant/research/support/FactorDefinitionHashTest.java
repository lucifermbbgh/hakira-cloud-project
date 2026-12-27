package com.hakira.ledger.quant.research.support;

import com.hakira.ledger.quant.SurefireWarmupBase;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FactorDefinitionHashTest extends SurefireWarmupBase {
    @Test
    void matchesSeededMa20Definition() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("metric_code", "MA20"); m.put("version", "v1"); m.put("metric_name", "20日均线");
        m.put("category", "趋势"); m.put("unit", "CNY"); m.put("direction", "HIGHER");
        m.put("formula", "avg(close,20)"); m.put("window_days", 20); m.put("min_history_bars", 20);
        m.put("data_source", "MARKET_DAILY_BAR");
        m.put("dependencies_json", "[\"market_daily_bar.close\"]");
        m.put("description", "does not affect hash");
        assertEquals("7584dd8b0c104dd27aa88b8d82455bf50e0ec0faf003fe632174760b7fc95668", FactorDefinitionHash.hash(m));
        String canon = FactorDefinitionHash.canonical(m);
        assertTrue(canon.startsWith("FACTOR_DEF_V1\nmetricCode=MA20\n"));
        assertTrue(canon.endsWith("dependencies=[\"market_daily_bar.close\"]\n"));
        assertFalse(canon.contains("description"));
    }

    @Test
    void dependenciesAreSortedAndDeduped() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("metric_code", "X"); m.put("version", "v1"); m.put("metric_name", "x");
        m.put("direction", "NEUTRAL");
        m.put("dependencies_json", "[\"b\",\"a\",\"b\"]");
        String canon = FactorDefinitionHash.canonical(m);
        assertTrue(canon.contains("dependencies=[\"a\",\"b\"]\n"));
    }
}
