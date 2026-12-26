package com.hakira.ledger.quant.decision;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.ledger.quant.SurefireWarmupBase;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** PHASE3-06 A2 快照 builder：分数贡献 / 未选原因 / 版本不匹配 / metrics unknown / MANUAL。 */
class DecisionSnapshotBuilderTest extends SurefireWarmupBase {
    private final ObjectMapper om = new ObjectMapper();
    private final DecisionSnapshotBuilder builder = new DecisionSnapshotBuilder(om, null);

    private static Map<String, Object> m(Object... kv) {
        Map<String, Object> x = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) x.put((String) kv[i], kv[i + 1]);
        return x;
    }

    @Test
    @SuppressWarnings("unchecked")
    void manualSnapshotIsNotApplicableFactorAndKeepsBudgetCalculation() throws Exception {
        Map<String, Object> decision = m("decisionId", "QD-1", "decisionDate", LocalDate.of(2026, 12, 25),
                "dataCutoff", LocalDateTime.of(2026, 12, 25, 15, 0), "totalBudget", new BigDecimal("100000"),
                "exitPolicyJson", "{}");
        List<Map<String, Object>> items = List.of(m("code", "600036", "name", "招商银行", "rankNo", 1,
                "score", null, "triggered", 1, "targetWeight", new BigDecimal("0.2000"), "plannedQty", 100,
                "referencePrice", new BigDecimal("50.0000"), "estimatedAmount", new BigDecimal("5000.00")));
        Map<String, Object> row = builder.buildManual("QD-1", decision, items, new ArrayList<>(), "alice", "BACKFILL");
        assertEquals("BACKFILL", row.get("captureStage"));
        assertEquals(1, row.get("metricsDefinitionComplete"));
        assertEquals(64, String.valueOf(row.get("snapshotHash")).length());
        assertEquals(null, row.get("ruleJson"));
        assertTrue(String.valueOf(row.get("factorTraceJson")).equals("[]"));
        List<?> candidates = om.readValue(String.valueOf(row.get("candidatesJson")), List.class);
        assertEquals(1, candidates.size());
        assertTrue(String.valueOf(row.get("calculationJson")).contains("600036"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void ruleScoreSnapshotCarriesFactorTraceContributionAndUnknownMetrics() throws Exception {
        Map<String, Object> decision = m("decisionId", "QD-2", "decisionDate", LocalDate.of(2026, 12, 25),
                "dataCutoff", LocalDateTime.of(2026, 12, 25, 15, 0), "totalBudget", new BigDecimal("100000"),
                "maxItems", 1, "exitPolicyJson", "{\"timeExit\":\"T+1_CLOSE\"}");
        List<Map<String, Object>> items = List.of(m("code", "600036", "name", "招商银行", "rankNo", 1,
                "score", 88.0, "triggered", 1, "targetWeight", new BigDecimal("0.1000"), "plannedQty", 100,
                "referencePrice", new BigDecimal("500.00"), "estimatedAmount", new BigDecimal("50000.00")));
        List<Map<String, Object>> results = List.of(
                m("code", "600036", "name", "招商银行", "triggered", 1, "score", 88.0, "rankNo", 1,
                        "detailJson", "{\"items\":[{\"metricCode\":\"TREND_STRENGTH\",\"value\":0.2,\"weight\":30,\"percentile\":0.9,\"direction\":\"HIGHER\"},{\"metricCode\":\"ROC20\",\"value\":0.1,\"weight\":25,\"percentile\":0.8,\"direction\":\"HIGHER\"}]}"),
                m("code", "600000", "name", "浦发银行", "triggered", 1, "score", 70.0, "rankNo", 2,
                        "detailJson", "{\"items\":[{\"metricCode\":\"TREND_STRENGTH\",\"value\":0.1,\"weight\":30,\"percentile\":0.7,\"direction\":\"HIGHER\"}]}"));
        Map<String, Object> run = m("runId", "QRUN-1", "ruleId", "QR-SCORE", "ruleVersion", 1,
                "tradeDate", LocalDate.of(2026, 12, 25), "industryCode", "SW21-MED", "universeSize", 79, "topN", 10);
        Map<String, Object> rule = m("ruleId", "QR-SCORE", "ruleName", "评分", "ruleType", "SCORE", "logicOp", "AND",
                "industryCode", "SW21-MED", "description", "按因子评分", "version", 1, "topN", 10, "status", "ACTIVE");
        List<Map<String, Object>> ruleItems = List.of(
                m("seq", 1, "metricCode", "TREND_STRENGTH", "operator", null, "threshold1", null, "threshold2", null, "weight", 30),
                m("seq", 2, "metricCode", "ROC20", "operator", null, "threshold1", null, "threshold2", null, "weight", 25));
        List<Map<String, Object>> metrics = List.of(m("metricCode", "TREND_STRENGTH", "metricName", "趋势", "direction", "HIGHER", "version", "v1"));
        Map<String, Object> row = builder.buildRule("QD-2", decision, items, run, results, rule, ruleItems, metrics, "alice", "CREATE");
        assertEquals(0, row.get("metricsDefinitionComplete"));
        assertTrue(String.valueOf(row.get("unknownsJson")).contains("METRIC_DEFINITION_VERSION_UNVERIFIED"));
        List<Map<String, Object>> cands = om.readValue(String.valueOf(row.get("candidatesJson")), List.class);
        assertEquals(Boolean.TRUE, cands.get(0).get("selected"));
        assertEquals("BEYOND_MAX_ITEMS", cands.get(1).get("reasonCode"));
        List<Map<String, Object>> ft = om.readValue(String.valueOf(row.get("factorTraceJson")), List.class);
        List<Map<String, Object>> fitems = (List<Map<String, Object>>) ft.get(0).get("items");
        assertNotNull(fitems.get(0).get("contributionPoints"));
        assertNotNull(fitems.get(0).get("contributionShare"));
        assertTrue(String.valueOf(row.get("ruleJson")).contains("\"definitionComplete\":true"));
    }

    @Test
    void ruleVersionMismatchIsUnknownNotCurrentDefinition() {
        Map<String, Object> decision = m("decisionId", "QD-3", "decisionDate", LocalDate.of(2026, 12, 25),
                "dataCutoff", LocalDateTime.of(2026, 12, 25, 15, 0), "totalBudget", new BigDecimal("100000"),
                "maxItems", 10, "exitPolicyJson", "{}");
        Map<String, Object> run = m("runId", "QRUN-1", "ruleId", "QR-FIX", "ruleVersion", 1,
                "tradeDate", LocalDate.of(2026, 12, 25), "industryCode", "SW21-MED", "universeSize", 1, "topN", 10);
        Map<String, Object> rule = m("ruleId", "QR-FIX", "ruleName", "新版本", "ruleType", "SCORE", "logicOp", "AND",
                "industryCode", "SW21-MED", "description", "x", "version", 2, "topN", 10, "status", "ACTIVE");
        List<Map<String, Object>> results = List.of(m("code", "600036", "name", "招商银行", "triggered", 1, "score", 80,
                "rankNo", 1, "detailJson", "{\"items\":[{\"metricCode\":\"X\",\"value\":1,\"weight\":1,\"percentile\":0.5}]}"));
        Map<String, Object> row = builder.buildRule("QD-3", decision, List.of(), run, results, rule, List.of(), List.of(), "a", "CREATE");
        assertTrue(String.valueOf(row.get("ruleJson")).contains("\"definitionComplete\":false"));
        assertTrue(String.valueOf(row.get("unknownsJson")).contains("RULE_VERSION_MISMATCH"));
        assertFalse(String.valueOf(row.get("ruleJson")).contains("新版本\""));
    }
}
