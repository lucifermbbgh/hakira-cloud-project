package com.hakira.ledger.quant.research.support;

import com.hakira.ledger.quant.SurefireWarmupBase;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FactorAnomalyDetectorTest extends SurefireWarmupBase {
    @Test
    void flagsOnlyExtremeRobustZAndDoesNotMutate() {
        Map<String, BigDecimal> vals = new LinkedHashMap<>();
        for (int i = 1; i <= 5; i++) vals.put("C" + i, BigDecimal.valueOf(i));
        vals.put("OUT", BigDecimal.valueOf(100));
        FactorAnomalyDetector.Outcome o = FactorAnomalyDetector.detect(vals);
        assertEquals(List.of("EXTREME_ROBUST_Z"), o.flags().get("OUT"));
        assertNull(o.flags().get("C1"));
        assertEquals(BigDecimal.valueOf(100), vals.get("OUT"));
        assertEquals("ROBUST_Z_8_V1", o.stats().get("anomalyRuleVersion"));
        assertEquals(6, o.stats().get("n"));
    }

    @Test
    void smallSampleOrZeroMadProducesNoFlags() {
        Map<String, BigDecimal> four = Map.of("A", BigDecimal.ONE, "B", BigDecimal.TEN, "C", BigDecimal.valueOf(100), "D", BigDecimal.valueOf(1000));
        assertTrue(FactorAnomalyDetector.detect(four).flags().isEmpty());
        Map<String, BigDecimal> equal = new LinkedHashMap<>();
        for (int i = 0; i < 6; i++) equal.put("C" + i, BigDecimal.TEN);
        assertTrue(FactorAnomalyDetector.detect(equal).flags().isEmpty());
        assertEquals(BigDecimal.ZERO, FactorAnomalyDetector.detect(equal).stats().get("mad"));
    }
}
