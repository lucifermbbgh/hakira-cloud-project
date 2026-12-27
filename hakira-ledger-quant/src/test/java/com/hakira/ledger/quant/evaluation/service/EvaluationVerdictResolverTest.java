package com.hakira.ledger.quant.evaluation.service;

import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.evaluation.EvaluationFixtures;
import com.hakira.ledger.quant.evaluation.model.EvaluationPlan;
import com.hakira.ledger.quant.evaluation.model.EvaluationSample;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class EvaluationVerdictResolverTest extends SurefireWarmupBase {
    private final EvaluationVerdictResolver vr = new EvaluationVerdictResolver();

    private Map<String, Object> metrics(String primaryKey, String value, int n) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("netReturn", null); m.put("benchmarkReturn", null); m.put("excessReturn", null);
        m.put("winRate", null); m.put("profitFactor", null); m.put("maxDrawdown", null);
        m.put("avgMae", null); m.put("avgMfe", null); m.put("fees", null); m.put("turnover", null);
        m.put("feeRatio", null); m.put("totalNetPnl", null); m.put("avgNetPnl", null);
        m.put("stdNetReturn", null); m.put("stdExcessReturn", null);
        if (value != null) m.put(primaryKey, new BigDecimal(value));
        Map<String, Object> obs = new LinkedHashMap<>();
        for (String k : List.of("netReturn", "benchmarkReturn", "excessReturn", "winRate", "profitFactor",
                "maxDrawdown", "avgMae", "avgMfe", "fees", "turnover", "feeRatio", "totalNetPnl", "avgNetPnl",
                "stdNetReturn", "stdExcessReturn")) obs.put(k, 0);
        obs.put(primaryKey, n);
        m.put("observations", obs);
        return m;
    }

    private Map<String, Object> counts(int formal) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("formalSampleCount", formal); return c;
    }

    private Map<String, Object> noStop() {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("triggered", List.of()); s.put("fired", false); return s;
    }

    @Test
    void windowOpenAlwaysExploratoryEvenIfEnoughSamples() {
        EvaluationPlan p = EvaluationFixtures.plan();
        var r = vr.resolve(p, LocalDate.parse("2026-01-15"), metrics("excessReturn", "0.03", 5), counts(5), noStop());
        assertEquals("WINDOW_OPEN", r.sampleStatus);
        assertEquals("EXPLORATORY", r.conclusionLevel);
        assertNull(r.verdict);
        assertTrue(r.blockingReasons.contains("WINDOW_NOT_CLOSED"));
        assertEquals(new BigDecimal("0.03"), r.primaryMetricValue);
        assertEquals(5, r.primaryMetricN);
    }

    @Test
    void insufficientSampleAndMetricGates() {
        EvaluationPlan p = EvaluationFixtures.plan();
        LocalDate closed = LocalDate.parse("2026-01-20");
        var r1 = vr.resolve(p, closed, metrics("excessReturn", "0.03", 1), counts(1), noStop());
        assertEquals("INSUFFICIENT_SAMPLE", r1.sampleStatus);
        assertEquals("EXPLORATORY", r1.conclusionLevel);
        assertNull(r1.verdict);
        assertTrue(r1.blockingReasons.contains("INSUFFICIENT_SAMPLE"));
        assertTrue(r1.blockingReasons.contains("INSUFFICIENT_PRIMARY_METRIC"));

        var r2 = vr.resolve(p, closed, metrics("excessReturn", "0.03", 1), counts(2), noStop());
        assertEquals("INSUFFICIENT_PRIMARY_METRIC", r2.sampleStatus);
        assertNull(r2.verdict);
        assertTrue(r2.blockingReasons.contains("INSUFFICIENT_PRIMARY_METRIC"));
        assertFalse(r2.blockingReasons.contains("INSUFFICIENT_SAMPLE"));

        var r3 = vr.resolve(p, closed, metrics("excessReturn", null, 2), counts(2), noStop());
        assertEquals("READY", r3.sampleStatus);
        assertEquals("INCONCLUSIVE", r3.verdict);
    }

    @Test
    void readyVerdictsCriteriaMetNotMetAndEmptyBlocking() {
        EvaluationPlan p = EvaluationFixtures.plan();
        LocalDate closed = LocalDate.parse("2026-01-20");
        var met = vr.resolve(p, closed, metrics("excessReturn", "0.006667", 2), counts(2), noStop());
        assertEquals("READY", met.sampleStatus);
        assertEquals("FORMAL", met.conclusionLevel);
        assertEquals("CRITERIA_MET", met.verdict);
        assertTrue(met.blockingReasons.isEmpty());
        assertTrue(met.verdictReason.contains("EXCESS_RETURN=0.006667 >= 0 → true"));
        var not = vr.resolve(p, closed, metrics("excessReturn", "-0.01", 2), counts(2), noStop());
        assertEquals("CRITERIA_NOT_MET", not.verdict);
        assertTrue(not.verdictReason.endsWith("→ false"));
    }

    @Test
    void operatorBoundaries() {
        assertTrue(EvaluationVerdictResolver.matches(new BigDecimal("0"), ">=", BigDecimal.ZERO));
        assertFalse(EvaluationVerdictResolver.matches(new BigDecimal("0"), ">", BigDecimal.ZERO));
        assertTrue(EvaluationVerdictResolver.matches(new BigDecimal("0"), "<=", BigDecimal.ZERO));
        assertFalse(EvaluationVerdictResolver.matches(new BigDecimal("0"), "<", BigDecimal.ZERO));
        assertTrue(EvaluationVerdictResolver.matches(new BigDecimal("0.01"), ">", BigDecimal.ZERO));
        assertTrue(EvaluationVerdictResolver.matches(new BigDecimal("-0.01"), "<", BigDecimal.ZERO));
    }

    @Test
    void profitFactorNullWithEnoughObservationsIsReadyInconclusive() {
        EvaluationPlan p = EvaluationFixtures.plan();
        p.primaryMetric = "PROFIT_FACTOR";
        LocalDate closed = LocalDate.parse("2026-01-20");
        Map<String, Object> m = metrics("profitFactor", null, 2);
        var r = vr.resolve(p, closed, m, counts(2), noStop());
        assertEquals("READY", r.sampleStatus);
        assertEquals("FORMAL", r.conclusionLevel);
        assertEquals("INCONCLUSIVE", r.verdict);
        assertTrue(r.verdictReason.contains("PROFIT_FACTOR=null (NO_LOSSES)"));
        assertEquals(2, r.primaryMetricN);
    }

    @Test
    void winRateZeroIsAValueNotNull() {
        EvaluationPlan p = EvaluationFixtures.plan();
        p.primaryMetric = "WIN_RATE";
        LocalDate closed = LocalDate.parse("2026-01-20");
        var r = vr.resolve(p, closed, metrics("winRate", "0.000000", 2), counts(2), noStop());
        assertEquals("READY", r.sampleStatus);
        assertEquals("CRITERIA_MET", r.verdict);
        assertNotNull(r.primaryMetricValue);
    }

    @Test
    void stoppingRulesFireAndChangeVerdict() {
        EvaluationPlan p = EvaluationFixtures.plan();
        p.stopIfDrawdownExceeds = new BigDecimal("0.2");
        LocalDate closed = LocalDate.parse("2026-01-20");
        Map<String, Object> st = new LinkedHashMap<>();
        st.put("triggered", List.of("STOP_IF_DRAWDOWN_EXCEEDS", "STOP_IF_LOSS_STREAK"));
        st.put("fired", true); st.put("observedLossStreak", 3);
        var r = vr.resolve(p, closed, metrics("excessReturn", "0.03", 2), counts(2), st);
        assertEquals("READY", r.sampleStatus);
        assertEquals("FORMAL", r.conclusionLevel);
        assertEquals("STOPPED_BY_RULE", r.verdict);
        assertTrue(r.verdictReason.startsWith("STOPPED_BY_RULE: "));

        var before = vr.resolve(p, closed, metrics("excessReturn", "0.03", 1), counts(1), st);
        assertEquals("STOPPED_BEFORE_THRESHOLD", before.sampleStatus);
        assertEquals("EXPLORATORY", before.conclusionLevel);
        assertNull(before.verdict);
        assertTrue(before.blockingReasons.contains("STOPPING_RULE_FIRED"));
    }

    @Test
    void stoppedReasonUsesStoppingMaxDrawdownWhenPrimaryMetricIsNotDrawdown() {
        EvaluationPlan p = EvaluationFixtures.plan();
        p.primaryMetric = "EXCESS_RETURN"; p.minSamples = 2; p.stopIfDrawdownExceeds = new BigDecimal("0.2");
        LocalDate closed = LocalDate.parse("2026-01-20");
        Map<String, Object> st = new LinkedHashMap<>();
        st.put("triggered", List.of("STOP_IF_DRAWDOWN_EXCEEDS"));
        st.put("maxDrawdown", new BigDecimal("0.250000"));
        st.put("observedLossStreak", 0);
        var r = vr.resolve(p, closed, metrics("excessReturn", "0.030000", 2), counts(2), st);
        assertEquals("STOPPED_BY_RULE", r.verdict);
        assertTrue(r.verdictReason.contains("maxDrawdown=0.250000"), r.verdictReason);
        assertFalse(r.verdictReason.contains("maxDrawdown=0.030000"), r.verdictReason);
    }

    @Test
    void stoppingComputationUsesStrictDrawdownAndTrailingLossStreak() {
        EvaluationPlan p = EvaluationFixtures.plan();
        p.stopIfDrawdownExceeds = new BigDecimal("0.2");
        List<EvaluationSample> samples = new ArrayList<>();
        samples.add(EvaluationFixtures.metricSample("A", "2026-01-12", "0.05", "500", null, null, null, null, "0", "1", "1", "1"));
        samples.add(EvaluationFixtures.metricSample("B", "2026-01-13", "-0.01", "-100", null, null, null, null, "0", "1", "1", "1"));
        samples.add(EvaluationFixtures.metricSample("C", "2026-01-14", "-0.02", "-200", null, null, null, null, "0", "1", "1", "1"));
        samples.add(EvaluationFixtures.metricSample("D", "2026-01-15", "-0.03", "-300", null, null, null, null, "0", "1", "1", "1"));
        Map<String, Object> st = vr.resolveStopping(p, samples, new BigDecimal("0.199999"), false);
        assertEquals(3, st.get("observedLossStreak"));
        assertEquals(Boolean.FALSE, st.get("fired"));
        // drawdown exactly equals threshold (strict >) → not fired
        Map<String, Object> stEq = vr.resolveStopping(p, samples, new BigDecimal("0.2"), false);
        assertEquals(Boolean.FALSE, stEq.get("fired"));
        Map<String, Object> stGt = vr.resolveStopping(p, samples, new BigDecimal("0.200001"), false);
        assertEquals(Boolean.TRUE, stGt.get("fired"));
        assertTrue(((List<?>) stGt.get("triggered")).contains("STOP_IF_DRAWDOWN_EXCEEDS"));

        // loss streak rule separately
        EvaluationPlan p2 = EvaluationFixtures.plan();
        p2.stopIfLossStreak = 2;
        Map<String, Object> st2 = vr.resolveStopping(p2, samples, null, false);
        assertEquals(Boolean.TRUE, st2.get("fired"));
        assertTrue(((List<?>) st2.get("triggered")).contains("STOP_IF_LOSS_STREAK"));
        p2.stopIfLossStreak = 4;
        Map<String, Object> st3 = vr.resolveStopping(p2, samples, null, false);
        assertEquals(Boolean.FALSE, st3.get("fired"));
    }
}
