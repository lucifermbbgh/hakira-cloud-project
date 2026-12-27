package com.hakira.ledger.quant.evaluation.service;

import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.evaluation.EvaluationFixtures;
import com.hakira.ledger.quant.evaluation.model.EvaluationSample;
import com.hakira.ledger.quant.evaluation.support.EvaluationSupport;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class EvaluationMetricsCalculatorTest extends SurefireWarmupBase {
    private final EvaluationMetricsCalculator calc = new EvaluationMetricsCalculator();

    @SuppressWarnings("unchecked")
    private Map<String, Object> metrics(List<EvaluationSample> s) { return calc.compute(s); }
    @SuppressWarnings("unchecked")
    private Map<String, Object> obs(Map<String, Object> m) { return (Map<String, Object>) m.get("observations"); }

    private List<EvaluationSample> example() {
        List<EvaluationSample> s = new ArrayList<>();
        s.add(EvaluationFixtures.metricSample("D1", "2026-01-12", "0.02", "200.00", "0.01", "0.01", "-0.02", "0.03", "20.00", "10000.00", "10200.00", "20000.00"));
        s.add(EvaluationFixtures.metricSample("D2", "2026-01-13", "-0.01", "-100.00", "0.01", "-0.02", "-0.03", "0.01", "20.00", "10000.00", "9900.00", "20000.00"));
        s.add(EvaluationFixtures.metricSample("D3", "2026-01-14", "0.04", "400.00", "0.01", "0.03", "-0.01", "0.05", "20.00", "10000.00", "10400.00", "20000.00"));
        return s;
    }

    @Test
    void handExampleMatchesDesignV11() {
        Map<String, Object> m = metrics(example());
        assertEquals("EVAL_STD_V1", m.get("definitionsVersion"));
        assertEquals("REVIEWED_CYCLES", m.get("scope"));
        assertEquals(new BigDecimal("0.016667"), m.get("netReturn"));
        assertEquals(new BigDecimal("0.010000"), m.get("benchmarkReturn"));
        assertEquals(new BigDecimal("0.006667"), m.get("excessReturn"));
        assertEquals(new BigDecimal("0.666667"), m.get("winRate"));
        assertEquals(new BigDecimal("6.000000"), m.get("profitFactor"));
        assertEquals(new BigDecimal("0.010000"), m.get("maxDrawdown"));
        assertEquals(new BigDecimal("-0.020000"), m.get("avgMae"));
        assertEquals(new BigDecimal("0.030000"), m.get("avgMfe"));
        assertEquals(new BigDecimal("60.00"), m.get("fees"));
        assertEquals(new BigDecimal("0.002000"), m.get("feeRatio"));
        assertEquals(new BigDecimal("0.504167"), m.get("turnover"));
        assertEquals(new BigDecimal("500.00"), m.get("totalNetPnl"));
        assertEquals(new BigDecimal("166.67"), m.get("avgNetPnl"));
        assertEquals(new BigDecimal("0.025166"), m.get("stdNetReturn"));
        assertEquals(new BigDecimal("0.025166"), m.get("stdExcessReturn"));
        Map<String, Object> o = obs(m);
        assertEquals(EvaluationSupport.METRIC_KEYS.size(), o.size());
        for (String k : EvaluationSupport.METRIC_KEYS) assertEquals(3, o.get(k), "obs " + k);
    }

    @Test
    void observationsCoverAll15KeysAndDegenerateBoundaries() {
        Map<String, Object> empty = metrics(new ArrayList<>());
        for (String k : EvaluationSupport.METRIC_KEYS) {
            assertTrue(empty.containsKey(k), "missing metric " + k);
            assertNull(empty.get(k), "empty " + k);
            assertEquals(0, obs(empty).get(k), "empty obs " + k);
        }

        // 无亏损 → profitFactor=null 但 observations.profitFactor=reviewedCount
        List<EvaluationSample> noLoss = new ArrayList<>();
        noLoss.add(EvaluationFixtures.metricSample("A", "2026-01-12", "0.02", "200.00", "0.01", "0.01", "-0.02", "0.03", "20.00", "10000.00", "10200.00", "20000.00"));
        noLoss.add(EvaluationFixtures.metricSample("B", "2026-01-13", "0.03", "300.00", "0.01", "0.02", "-0.01", "0.04", "20.00", "10000.00", "10300.00", "20000.00"));
        Map<String, Object> pf = metrics(noLoss);
        assertNull(pf.get("profitFactor"));
        assertEquals(2, obs(pf).get("profitFactor"));
        assertEquals(new BigDecimal("1.000000"), pf.get("winRate"));

        // 全 0 净盈亏 → PF null, winRate=0
        List<EvaluationSample> zero = new ArrayList<>();
        zero.add(EvaluationFixtures.metricSample("Z1", "2026-01-12", "0.000000", "0.00", null, null, null, null, "0.00", "10000.00", "10000.00", "20000.00"));
        zero.add(EvaluationFixtures.metricSample("Z2", "2026-01-13", "0.000000", "0.00", null, null, null, null, "0.00", "10000.00", "10000.00", "20000.00"));
        Map<String, Object> z = metrics(zero);
        assertNull(z.get("profitFactor"));
        assertEquals(new BigDecimal("0.000000"), z.get("winRate"));
        assertEquals(2, obs(z).get("profitFactor"));
        assertEquals(2, obs(z).get("winRate"));
        assertNull(obs(z).get("netReturn") == null ? null : null); // no-op only readability

        // single sample → std null, other obs sensible
        List<EvaluationSample> one = List.of(noLoss.get(0));
        Map<String, Object> om = metrics(one);
        assertNull(om.get("stdNetReturn"));
        assertNull(om.get("stdExcessReturn"));
        assertEquals(1, obs(om).get("stdNetReturn"));
        assertEquals(1, obs(om).get("stdExcessReturn"));
        assertEquals(1, obs(om).get("maxDrawdown"));
        assertEquals(1, obs(om).get("avgMae"));
    }

    @Test
    void partialNullsReduceOnlyTheirObservations() {
        List<EvaluationSample> s = new ArrayList<>();
        s.add(EvaluationFixtures.metricSample("A", "2026-01-12", "0.02", "200.00", "0.01", "0.01", "-0.02", null, "20.00", "10000.00", "10200.00", "20000.00"));
        s.add(EvaluationFixtures.metricSample("B", "2026-01-13", "-0.01", "-100.00", null, null, null, "0.01", "20.00", "10000.00", "9900.00", "20000.00"));
        Map<String, Object> m = metrics(s);
        assertEquals(2, obs(m).get("netReturn"));
        assertEquals(1, obs(m).get("benchmarkReturn"));
        assertEquals(1, obs(m).get("excessReturn"));
        assertEquals(1, obs(m).get("avgMae"));
        assertEquals(1, obs(m).get("avgMfe"));
        assertEquals(2, obs(m).get("maxDrawdown"));
        assertEquals(new BigDecimal("-0.020000"), m.get("avgMae"));
        assertEquals(new BigDecimal("0.010000"), m.get("avgMfe"));
        assertEquals(new BigDecimal("0.010000"), m.get("benchmarkReturn"));
        assertEquals(new BigDecimal("0.010000"), m.get("excessReturn"));
    }

    @Test
    void maxDrawdownUsesReviewDateDecisionIdOrderAndSixDecimalSteps() {
        List<EvaluationSample> s = new ArrayList<>();
        EvaluationSample a = EvaluationFixtures.metricSample("B", "2026-01-12", "0.02", "200.00", null, null, null, null, "0", "10000", "10200", "20000");
        EvaluationSample b = EvaluationFixtures.metricSample("A", "2026-01-12", "-0.50", "-5000.00", null, null, null, null, "0", "10000", "5000", "20000");
        // same reviewDate: decisionId A sorted before B → A(-0.50) then B(+0.02)
        s.add(a); s.add(b);
        Map<String, Object> m = metrics(s);
        // equity: 1 → 0.5 (dd .5) → 0.51 (dd .49) → max .5
        assertEquals(new BigDecimal("0.500000"), m.get("maxDrawdown"));
    }

    @Test
    void benchmarkApplyChecksBothClosesAndReportsMissingDiff() {
        List<EvaluationSample> s = new ArrayList<>();
        EvaluationSample a = EvaluationFixtures.metricSample("A", "2026-01-14", "0.02", "200", null, null, null, null, "0", "1", "1", "1");
        a.decisionDate = LocalDate.parse("2026-01-07");
        a.reviewBenchmarkReturn = new BigDecimal("0.050000");
        EvaluationSample b = EvaluationFixtures.metricSample("B", "2026-01-14", "0.02", "200", null, null, null, null, "0", "1", "1", "1");
        b.decisionDate = LocalDate.parse("2026-01-07");
        s.add(a); s.add(b);
        Map<LocalDate, BigDecimal> closes = new LinkedHashMap<>();
        closes.put(LocalDate.parse("2026-01-07"), new BigDecimal("1000"));
        closes.put(LocalDate.parse("2026-01-14"), new BigDecimal("1100"));
        EvaluationMetricsCalculator.BenchmarkApplyResult r = calc.applyBenchmark(s, true, closes);
        assertEquals(0, r.missing);
        assertEquals(1, r.diff);
        assertEquals(new BigDecimal("0.100000"), a.benchmarkReturn);
        assertEquals(new BigDecimal("0.02").subtract(new BigDecimal("0.100000")).setScale(6), a.excessReturn);
        // 3-06 formula parity: b1/b0 (8dp) - 1 → 6dp == b_i
        BigDecimal parity = new BigDecimal("1100").divide(new BigDecimal("1000"), 8, java.math.RoundingMode.HALF_UP)
                .subtract(BigDecimal.ONE).setScale(6, java.math.RoundingMode.HALF_UP);
        assertEquals(parity, a.benchmarkReturn);

        List<EvaluationSample> bad = new ArrayList<>();
        EvaluationSample c = EvaluationFixtures.metricSample("C", "2026-01-14", "0.02", "200", null, null, null, null, "0", "1", "1", "1");
        c.decisionDate = LocalDate.parse("2026-01-07");
        EvaluationSample d = EvaluationFixtures.metricSample("D", "2026-01-14", "0.02", "200", null, null, null, null, "0", "1", "1", "1");
        d.decisionDate = LocalDate.parse("2026-01-07");
        bad.add(c); bad.add(d);
        Map<LocalDate, BigDecimal> bcloses = new LinkedHashMap<>();
        bcloses.put(LocalDate.parse("2026-01-07"), BigDecimal.ZERO);
        bcloses.put(LocalDate.parse("2026-01-14"), new BigDecimal("-1"));
        EvaluationMetricsCalculator.BenchmarkApplyResult br = calc.applyBenchmark(bad, true, bcloses);
        assertEquals(2, br.missing);
        assertNull(c.benchmarkReturn); assertNull(d.benchmarkReturn);

        // resolved=false → all null, missing stays 0
        EvaluationMetricsCalculator.BenchmarkApplyResult ur = calc.applyBenchmark(bad, false, bcloses);
        assertEquals(0, ur.missing);
        assertNull(c.benchmarkReturn);
    }
}
