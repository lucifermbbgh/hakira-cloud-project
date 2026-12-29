package com.hakira.ledger.quant.evaluation.v2;

import com.hakira.ledger.quant.SurefireWarmupBase;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EvaluationV2CalculatorTest extends SurefireWarmupBase {
    private static List<BigDecimal> xs(String... s) { return java.util.Arrays.stream(s).map(BigDecimal::new).toList(); }

    @Test
    void handExampleHasExpectedRiskReturnMetrics() {
        EvaluationV2Calculator.Result r = EvaluationV2Calculator.calculate(
                xs("0.01", "-0.02", "0.01", "-0.01"), xs("0.005", "-0.01", "0.005", "-0.005"), null);
        var m = r.metrics();
        assertEquals(4, m.get("sampleDays"));
        assertEquals(new BigDecimal("-0.0102989800"), m.get("twr"));
        assertEquals(new BigDecimal("-0.4791014783"), m.get("annualizedReturn"));
        assertEquals(new BigDecimal("0.2381176180"), m.get("annualizedVolatility"));
        assertEquals(new BigDecimal("-2.6457513111"), m.get("sharpeRatio"));
        assertEquals(new BigDecimal("-3.5496478699"), m.get("sortinoRatio"));
        assertEquals(new BigDecimal("0.0200980000"), m.get("maxDrawdown"));
        assertEquals(3, m.get("maxDrawdownDurationDays"));
        assertEquals(new BigDecimal("-23.8382664113"), m.get("calmarRatio"));
        assertEquals(new BigDecimal("-0.0050748738"), m.get("benchmarkTwr"));
        assertEquals(new BigDecimal("-0.0052241063"), m.get("excessReturn"));
        assertEquals(new BigDecimal("-0.2048649867"), m.get("annualizedExcessReturn"));
        assertEquals(new BigDecimal("-2.6457513111"), m.get("informationRatio"));
        assertTrue(r.warnings().contains("RISK_FREE_RATE_ZERO_ASSUMED"));
    }

    @Test
    void insufficientSampleProducesNoMetrics() {
        EvaluationV2Calculator.Result r = EvaluationV2Calculator.calculate(xs("0.01"), xs("0.01"), BigDecimal.ZERO);
        assertEquals(1, r.metrics().get("sampleDays"));
        assertTrue(r.warnings().contains("INSUFFICIENT_SAMPLE_DAYS"));
        assertFalse(r.metrics().containsKey("twr"));
    }

    @Test
    void benchmarkMissingIsNotSilentlyZero() {
        EvaluationV2Calculator.Result r = EvaluationV2Calculator.calculate(
                xs("0.01", "-0.01"), List.of(), BigDecimal.ZERO);
        assertTrue(r.warnings().contains("BENCHMARK_RETURNS_INCOMPLETE"));
        assertFalse(r.metrics().containsKey("excessReturn"));
        assertNull(r.metrics().get("informationRatio"));
    }
}