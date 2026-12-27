package com.hakira.ledger.quant.evaluation.service;

import com.hakira.ledger.quant.evaluation.EvaluationFixtures;
import com.hakira.ledger.quant.evaluation.model.EvaluationSample;
import com.hakira.ledger.quant.evaluation.support.EvaluationSupport;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class EvaluationReportHasherTest {
    @Test
    void sampleDigestIsOrderInsensitiveAndContentSensitive() {
        EvaluationSample a = EvaluationFixtures.metricSample("A", "2026-01-12", "0.02", "200.00", "0.01", "0.01", "-0.02", "0.03", "20.00", "10000.00", "10200.00", "20000.00");
        EvaluationSample b = EvaluationFixtures.metricSample("B", "2026-01-13", "-0.01", "-100.00", "0.01", "-0.02", "-0.03", "0.01", "20.00", "10000.00", "9900.00", "20000.00");
        a.source = "RULE"; b.source = "MANUAL";
        List<EvaluationSample> l1 = new ArrayList<>(List.of(a, b));
        List<EvaluationSample> l2 = new ArrayList<>(List.of(b, a));
        String d1 = EvaluationReportHasher.sampleDigest(l1);
        String d2 = EvaluationReportHasher.sampleDigest(l2);
        assertEquals(64, d1.length());
        assertEquals(d1, d2);
        b.netReturn = new BigDecimal("0.999000");
        assertNotEquals(d1, EvaluationReportHasher.sampleDigest(l1));
    }

    @Test
    void reportHashIsCanonicalAndChangesWithContent() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("schemaVersion", "r3-eval-v1");
        p.put("ruleVersion", "EVAL_STD_V1");
        p.put("a", new BigDecimal("0.010000"));
        p.put("b", new ArrayList<>(List.of("x", "y")));
        String h1 = EvaluationReportHasher.reportHash(p);
        // reconstruct with different insertion order and numerically equal BigDecimal scale
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("b", new ArrayList<>(List.of("x", "y")));
        q.put("a", new BigDecimal("0.01"));
        q.put("ruleVersion", "EVAL_STD_V1");
        q.put("schemaVersion", "r3-eval-v1");
        assertEquals(h1, EvaluationReportHasher.reportHash(q));
        q.put("a", new BigDecimal("0.02"));
        assertNotEquals(h1, EvaluationReportHasher.reportHash(q));
    }

    private Map<String, Object> payload() {
        Map<String, Object> exp = EvaluationFixtures.map("title", "评估测试实验",
                "windowStartDate", "2026-01-05", "windowEndDate", "2026-01-20", "effectiveWindowEnd", "2026-01-20");
        Map<String, Object> sc = EvaluationFixtures.map("operator", ">=", "threshold", "0");
        Map<String, Object> refs = EvaluationFixtures.map("datasetVersionId", "DSV1", "universeSnapshotId", "US1",
                "strategyVersionId", "SV1", "backtestRunId", null);
        Map<String, Object> counts = new LinkedHashMap<>();
        for (String k : List.of("linkedCount", "frameCount", "pendingDueCount", "notConfirmedCount", "sampleCount",
                "excludedCount", "afterExclusionCount", "nonFormalCount", "formalSampleCount", "reviewedCount",
                "openCount", "noTradeCount", "cancelledCount", "outOfFrameCount")) counts.put(k, 0);
        Map<String, Object> metrics = new LinkedHashMap<>();
        Map<String, Object> obs = new LinkedHashMap<>();
        for (String k : EvaluationSupport.METRIC_KEYS) { metrics.put(k, null); obs.put(k, 0); }
        metrics.put("definitionsVersion", "EVAL_STD_V1"); metrics.put("scope", "REVIEWED_CYCLES"); metrics.put("observations", obs);
        Map<String, Object> stopping = EvaluationFixtures.map("stopAfterDate", null, "effectiveWindowEnd", "2026-01-20",
                "windowClosed", true, "stopIfDrawdownExceeds", null, "stopIfLossStreak", null, "fired", false,
                "triggered", List.of(), "maxDrawdown", null, "observedLossStreak", 0);
        Map<String, Object> comparison = EvaluationFixtures.map("status", "INSUFFICIENT", "comparable", false,
                "pairing", EvaluationFixtures.map("eligiblePairCount", 0, "meanNetReturnDiff", null,
                        "meanExcessReturnDiff", null, "manualWins", 0, "ruleWins", 0, "ties", 0),
                "notes", List.of("描述性对照，不构成人工/规则优劣结论，不做显著性检验。"));
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("experimentId", "EXP-TEST-1"); p.put("experimentDefinitionHash", "defhash-1");
        p.put("experiment", exp); p.put("asOfDate", "2026-01-20"); p.put("windowClosed", true);
        p.put("conclusionLevel", "EXPLORATORY"); p.put("sampleStatus", "INSUFFICIENT_SAMPLE");
        p.put("verdict", null); p.put("verdictReason", null); p.put("blockingReasons", List.of("INSUFFICIENT_SAMPLE"));
        p.put("primaryMetric", "EXCESS_RETURN"); p.put("successCriteria", sc); p.put("minSamples", 30);
        p.put("primaryMetricValue", null); p.put("primaryMetricN", 0);
        p.put("counts", counts); p.put("metrics", metrics); p.put("comparison", comparison);
        p.put("stopping", stopping); p.put("warnings", List.of(EvaluationFixtures.map("code", "WINDOW_ENDED_BEFORE_REGISTRATION")));
        p.put("limitations", List.of("EVAL_STD_V1")); p.put("refs", refs);
        p.put("sampleDigest", "digest"); p.put("disclaimer", EvaluationSupport.DISCLAIMER);
        return p;
    }

    @Test
    void markdownIsDeterministicAndHasNoBannedWords() {
        Map<String, Object> p = payload();
        String m1 = EvaluationReportHasher.markdown(p, "EV-20260120-deadbeef");
        String m2 = EvaluationReportHasher.markdown(p, "EV-20260120-deadbeef");
        assertEquals(m1, m2);
        assertTrue(m1.contains("PHASE3-09 评估报告"));
        assertTrue(m1.contains("**EXPLORATORY**"));
        assertTrue(m1.contains("sampleStatus: INSUFFICIENT_SAMPLE"));
        assertTrue(m1.contains("| maxDrawdown | — | 0 |"));
        assertTrue(m1.contains("GET /quant/research/evaluations/EV-20260120-deadbeef/samples"), m1);
        assertFalse(m1.contains("/evaluations/—/samples"));
        for (String banned : List.of("策略有效", "验证通过", "推荐买入", "稳赚", "保证收益", "跑赢大盘")) {
            assertFalse(m1.contains(banned), "banned " + banned);
        }
        assertFalse(m1.contains("verdict: CRITERIA_MET"));
    }

    @Test
    void markdownKeepsWarningFields() {
        Map<String, Object> p = payload();
        Map<String, Object> w = new LinkedHashMap<>();
        w.put("code", "BENCHMARK_DATA_MISSING"); w.put("message", "missing close");
        w.put("capturedAt", "2026-01-20T10:00:00+08:00"); w.put("count", 2);
        p.put("warnings", List.of(w));
        String m = EvaluationReportHasher.markdown(p, "EV-20260120-deadbeef");
        assertTrue(m.contains("BENCHMARK_DATA_MISSING: missing close @2026-01-20T10:00:00+08:00(2)"), m);
    }
}
