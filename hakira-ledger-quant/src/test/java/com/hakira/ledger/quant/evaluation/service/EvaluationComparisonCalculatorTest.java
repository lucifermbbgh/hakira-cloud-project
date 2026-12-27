package com.hakira.ledger.quant.evaluation.service;

import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.evaluation.EvaluationFixtures;
import com.hakira.ledger.quant.evaluation.model.EvaluationPlan;
import com.hakira.ledger.quant.evaluation.model.EvaluationSample;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class EvaluationComparisonCalculatorTest extends SurefireWarmupBase {
    private final EvaluationComparisonCalculator calc = new EvaluationComparisonCalculator(new EvaluationMetricsCalculator());
    private final Set<String> U = new HashSet<>(List.of("600000", "600001"));

    private EvaluationSample s(String id, String source, String date, String account, String budget, String nr, String ex) {
        EvaluationSample s = EvaluationFixtures.metricSample(id, "2026-01-20", nr, "100.00", "0.01", ex,
                "-0.01", "0.02", "10.00", "10000.00", "10100.00", budget);
        s.source = source; s.decisionDate = LocalDate.parse(date); s.accountId = account;
        return s;
    }

    private Map<String, List<String>> items(List<EvaluationSample> samples) {
        Map<String, List<String>> m = new LinkedHashMap<>();
        for (EvaluationSample x : samples) m.put(x.decisionId, List.of("600000"));
        return m;
    }

    private Map<String, Object> counts(int sample, int reviewed, int formal) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("sampleCount", sample); c.put("reviewedCount", reviewed); c.put("formalSampleCount", formal);
        return c;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> gm(Object o) { return (Map<String, Object>) o; }

    @Test
    void pairsOnlyOneRuleOneManualSameDateAccountBudgetAndUniverse() {
        EvaluationPlan p = EvaluationFixtures.plan();
        LocalDate asOf = LocalDate.parse("2026-01-20");
        List<EvaluationSample> samples = new ArrayList<>();
        samples.add(s("R1", "RULE", "2026-01-08", "ACC-A", "10000.00", "0.02", "0.01"));
        samples.add(s("R2", "RULE", "2026-01-08", "ACC-A", "20000.00", "0.03", "0.02"));
        samples.add(s("R3", "RULE", "2026-01-09", "ACC-A", "10000.00", "0.04", "0.03"));
        EvaluationSample m1 = s("M1", "MANUAL", "2026-01-08", "ACC-A", "10000.00", "0.05", "0.04"); m1.manualOverrideFlag = true;
        samples.add(m1);
        samples.add(s("M2", "MANUAL", "2026-01-09", "ACC-A", "10000.00", "0.06", "0.05"));
        samples.add(s("M3", "MANUAL", "2026-01-09", "ACC-A", "10000.00", "0.062", "0.052"));
        EvaluationSample outside = s("M4", "MANUAL", "2026-01-08", "ACC-A", "10000.00", "0.09", "0.08");
        samples.add(outside);
        Map<String, List<String>> ic = items(samples);
        ic.put("M4", List.of("999999"));
        Map<String, Object> countsRule = counts(3, 3, 3);
        Map<String, Object> countsManual = counts(4, 4, 4);
        Map<String, Object> c = calc.compute(p, asOf, samples, ic, U, countsRule, countsManual);

        assertEquals("MANUAL_VS_RULE_V1", c.get("comparisonVersion"));
        assertEquals("COMPARABLE", c.get("status"));
        assertEquals(Boolean.TRUE, c.get("comparable"));
        assertFalse(c.containsKey("verdict"));
        List<?> excluded = (List<?>) c.get("excludedFromComparison");
        assertEquals(1, excluded.size());
        assertEquals("M4", gm(excluded.get(0)).get("decisionId"));
        assertEquals("OUTSIDE_EXPERIMENT_UNIVERSE", gm(excluded.get(0)).get("reason"));
        assertNull(outside.pairKey);

        Map<String, Object> groups = gm(c.get("groups"));
        Map<String, Object> rule = gm(groups.get("RULE"));
        Map<String, Object> manual = gm(groups.get("MANUAL"));
        assertEquals(3, rule.get("comparisonEligibleCount"));
        assertEquals(3, manual.get("comparisonEligibleCount"));
        assertEquals(1, manual.get("deviationCount"));
        assertEquals(0, rule.get("deviationCount"));
        assertSame(countsRule, rule.get("counts"));
        assertSame(countsManual, manual.get("counts"));
        assertEquals(3, rule.get("sampleCount"));
        assertEquals(3, rule.get("reviewedCount"));
        assertEquals(3, rule.get("formalSampleCount"));
        Map<String, Object> ruleMetrics = gm(rule.get("metrics"));
        assertEquals(new BigDecimal("0.030000"), ruleMetrics.get("netReturn"));
        assertNotNull(manual.get("metrics")); // M1,M2,M3 in comparison set

        Map<String, Object> pairing = gm(c.get("pairing"));
        assertEquals("SAME_DECISION_DATE_ACCOUNT_BUDGET_V1", pairing.get("rule"));
        assertEquals(1, pairing.get("eligiblePairCount"));
        assertEquals(1, pairing.get("ambiguousKeyCount"));
        assertEquals(1, pairing.get("unpairedRuleCount"));
        assertEquals(0, pairing.get("unpairedManualCount"));
        assertEquals(1, pairing.get("pairedNetReturnN"));
        assertEquals(new BigDecimal("0.030000"), pairing.get("meanNetReturnDiff"));
        assertEquals(new BigDecimal("0.030000"), pairing.get("medianNetReturnDiff"));
        assertEquals(new BigDecimal("0.030000"), pairing.get("meanExcessReturnDiff"));
        assertEquals(1, pairing.get("manualWins"));
        assertEquals(0, pairing.get("ruleWins"));
        assertEquals(0, pairing.get("ties"));
        List<?> pairs = (List<?>) pairing.get("pairs");
        assertEquals(1, pairs.size());
        Map<String, Object> pr = gm(pairs.get(0));
        assertEquals("R1", pr.get("ruleDecisionId"));
        assertEquals("M1", pr.get("manualDecisionId"));
        assertEquals(new BigDecimal("0.030000"), pr.get("netReturnDiff"));

        // pairKey filled for comparison-set samples (6 = all except excluded M4)
        for (EvaluationSample x : samples) if (!x.decisionId.equals("M4")) assertNotNull(x.pairKey, x.decisionId);
        // checks: 7, detail non-empty
        List<?> checks = (List<?>) c.get("checks");
        assertEquals(7, checks.size());
        for (Object ck : checks) {
            Map<String, Object> cm = gm(ck);
            assertNotNull(cm.get("code"));
            assertTrue(cm.get("detail") != null && !String.valueOf(cm.get("detail")).isBlank(), "detail required");
            assertEquals("PASS", cm.get("status"));
        }
    }

    @Test
    void noPairsIsDescriptiveOnlyAndInsufficientGroupIsNotComparable() {
        EvaluationPlan p = EvaluationFixtures.plan();
        LocalDate asOf = LocalDate.parse("2026-01-20");
        List<EvaluationSample> onePairless = new ArrayList<>();
        onePairless.add(s("R1", "RULE", "2026-01-08", "ACC-A", "10000.00", "0.02", "0.01"));
        onePairless.add(s("M1", "MANUAL", "2026-01-09", "ACC-A", "10000.00", "0.05", "0.04"));
        Map<String, Object> c = calc.compute(p, asOf, onePairless, items(onePairless), U, counts(1, 1, 1), counts(1, 1, 1));
        assertEquals("DESCRIPTIVE_ONLY", c.get("status"));
        assertEquals(Boolean.FALSE, c.get("comparable"));
        assertTrue(((List<?>) c.get("reasons")).contains("NO_MATCHED_PAIRS"));
        Map<String, Object> pairing = gm(c.get("pairing"));
        assertEquals(0, pairing.get("eligiblePairCount"));
        assertEquals(1, pairing.get("unpairedRuleCount"));
        assertEquals(1, pairing.get("unpairedManualCount"));
        List<?> checks = (List<?>) c.get("checks");
        boolean unknownPairing = false;
        for (Object ck : checks) if ("PAIR_SAME_DATE_ACCOUNT_BUDGET".equals(gm(ck).get("code"))) {
            assertEquals("UNKNOWN", gm(ck).get("status")); unknownPairing = true;
        }
        assertTrue(unknownPairing);

        List<EvaluationSample> onlyRule = new ArrayList<>();
        onlyRule.add(s("R1", "RULE", "2026-01-08", "ACC-A", "10000.00", "0.02", "0.01"));
        Map<String, Object> c2 = calc.compute(p, asOf, onlyRule, items(onlyRule), U, counts(1, 1, 1), counts(0, 0, 0));
        assertEquals("INSUFFICIENT", c2.get("status"));
        assertEquals(Boolean.FALSE, c2.get("comparable"));
        assertTrue(((List<?>) c2.get("checks")).isEmpty());
        assertTrue(((List<?>) c2.get("reasons")).contains("NO_COMPARISON_SAMPLES"));
    }

    @Test
    void missingDecisionItemsAreExcludedFromComparisonOnly() {
        EvaluationPlan p = EvaluationFixtures.plan();
        LocalDate asOf = LocalDate.parse("2026-01-20");
        List<EvaluationSample> samples = new ArrayList<>();
        samples.add(s("R1", "RULE", "2026-01-08", "ACC-A", "10000.00", "0.02", "0.01"));
        samples.add(s("M1", "MANUAL", "2026-01-08", "ACC-A", "10000.00", "0.05", "0.04"));
        Map<String, List<String>> ic = items(samples);
        ic.remove("M1");
        Map<String, Object> c = calc.compute(p, asOf, samples, ic, U, counts(1, 1, 1), counts(1, 1, 1));
        assertEquals("INSUFFICIENT", c.get("status"));
        List<?> excluded = (List<?>) c.get("excludedFromComparison");
        assertEquals(1, excluded.size());
        assertEquals("NO_DECISION_ITEMS", gm(excluded.get(0)).get("reason"));
    }
}
