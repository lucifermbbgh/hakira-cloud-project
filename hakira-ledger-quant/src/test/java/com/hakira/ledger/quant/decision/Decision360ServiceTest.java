package com.hakira.ledger.quant.decision;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.mapper.QuantDecisionMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@SuppressWarnings("unchecked")
class Decision360ServiceTest extends SurefireWarmupBase {
    @Mock private QuantDecisionMapper mapper;
    @Mock private DecisionPrecheckService precheckService;
    private Decision360Service service;

    private static Map<String, Object> m(Object... kv) {
        Map<String, Object> x = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) x.put((String) kv[i], kv[i + 1]);
        return x;
    }

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-27T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
        service = new Decision360Service(mapper, new ObjectMapper(), precheckService, clock);
        when(mapper.listItems("QD-1")).thenReturn(new ArrayList<>());
        when(mapper.listMemoVersions("QD-1")).thenReturn(new ArrayList<>());
        when(mapper.selectReviewAudits("QD-1")).thenReturn(new ArrayList<>());
        when(mapper.selectLinkedOrdersAll("QD-1")).thenReturn(new ArrayList<>());
        when(mapper.selectDecisionFillsByDecision("QD-1")).thenReturn(new ArrayList<>());
        when(mapper.selectAuditLogsByEntityIds(anyList())).thenReturn(new ArrayList<>());
        when(precheckService.precheck("QD-1")).thenReturn(m("formalEligible", false, "state", "LEGACY_READ_ONLY"));
    }

    private Map<String, Object> decision(String source) {
        return m("decisionId", "QD-1", "accountId", "SIM-1", "status", "CLOSED", "source", source,
                "decisionDate", LocalDate.of(2026, 12, 24), "dataCutoff", LocalDateTime.of(2026, 12, 24, 15, 0),
                "createdAt", LocalDateTime.of(2026, 12, 24, 15, 1), "createdBy", "alice", "exitPolicyJson", "{}", "backfill", 0);
    }

    private Map<String, Object> snapshotRow() {
        return m("schemaVersion", "a2-snapshot-v1", "captureStage", "CREATE", "snapshotHash", "hash",
                "dataCutoff", LocalDateTime.of(2026, 12, 24, 15, 0), "createdAt", LocalDateTime.of(2026, 12, 24, 15, 1),
                "frozenAt", LocalDateTime.of(2026, 12, 24, 15, 2), "universeJson", "{}", "ruleJson", null,
                "metricsJson", "[]", "metricsDefinitionComplete", 0, "factorTraceJson", "[]", "candidatesJson", "[]",
                "constraintsJson", "{}", "calculationJson", "[]", "sourceRefsJson", "[]", "unknownsJson", "[]");
    }

    private Map<String, Object> order(String id, String code, String side) {
        return m("orderId", id, "code", code, "side", side, "qty", 300, "status", "NEW");
    }

    private Map<String, Object> fill(String id, String code, String side, int qty, String amount, String commission, String stamp, String transfer) {
        return m("fillId", id, "orderId", "O-1", "code", code, "side", side, "qty", qty,
                "amount", new BigDecimal(amount), "commission", new BigDecimal(commission),
                "stampDuty", new BigDecimal(stamp), "transferFee", new BigDecimal(transfer));
    }

    @Test
    void legacyDecisionIsReadOnlyWithStrategyHintOnlyInLegacyCompat() {
        Map<String, Object> d = decision("RULE");
        when(mapper.selectDecision("QD-1")).thenReturn(d);
        when(mapper.selectSnapshot("QD-1")).thenReturn(null);
        when(mapper.selectLatestMemo("QD-1")).thenReturn(null);
        when(mapper.selectReview("QD-1")).thenReturn(null);
        when(mapper.selectStrategyMatchedOrderIds("QD-1", "SIM-1")).thenReturn(List.of("ORD-OLD"));
        Map<String, Object> out = service.build("QD-1");
        assertEquals(Boolean.TRUE, out.get("legacy"));
        assertNull(((Map<?, ?>) out.get("decisionDoc")).get("snapshot"));
        Map<String, Object> lc = (Map<String, Object>) out.get("legacyCompat");
        assertEquals(List.of("ORD-OLD"), lc.get("strategyMatchedOrderIds"));
        Map<String, Object> ex = (Map<String, Object>) out.get("execution");
        assertEquals(Boolean.FALSE, ex.get("linked"));
        assertEquals(List.of(), ex.get("orders"));
        List<Map<String, Object>> missing = (List<Map<String, Object>>) out.get("missing");
        assertTrue(missing.stream().anyMatch(x -> "snapshot".equals(x.get("field"))));
        Map<String, Object> prov = (Map<String, Object>) ((Map<String, Object>) out.get("decisionDoc")).get("provenance");
        assertEquals("MISSING", prov.get("question"));
        assertEquals("MISSING", prov.get("factorTrace"));
    }

    @Test
    void reconciliationLeavesAbsentOrdersAndFillsNullAndSummaryDoesNotFabricateZeros() {
        when(mapper.selectDecision("QD-1")).thenReturn(decision("RULE"));
        when(mapper.selectSnapshot("QD-1")).thenReturn(snapshotRow());
        when(mapper.selectLatestMemo("QD-1")).thenReturn(null);
        when(mapper.selectReview("QD-1")).thenReturn(null);
        when(mapper.listItems("QD-1")).thenReturn(List.of(m("code", "600036", "plannedQty", 300), m("code", "600000", "plannedQty", 200)));
        when(mapper.selectLinkedOrdersAll("QD-1")).thenReturn(List.of(order("O-1", "600036", "BUY")));
        when(mapper.selectTradeOpsByEntityIds(anyList())).thenReturn(new ArrayList<>());
        Map<String, Object> out = service.build("QD-1");
        Map<String, Object> ex = (Map<String, Object>) out.get("execution");
        List<Map<String, Object>> recon = (List<Map<String, Object>>) ex.get("reconciliation");
        Map<String, Object> a = recon.get(0), b = recon.get(1);
        assertEquals("600036", a.get("code"));
        assertEquals(300L, ((Number) a.get("linkedBuyQty")).longValue());
        assertNull(a.get("linkedSellQty"));
        assertNull(a.get("filledBuyQty")); assertNull(a.get("filledSellQty")); assertNull(a.get("openQty"));
        assertNull(a.get("buyAmount")); assertNull(a.get("sellAmount")); assertNull(a.get("fees"));
        for (String k : List.of("linkedBuyQty", "filledBuyQty", "linkedSellQty", "filledSellQty", "openQty", "buyAmount", "sellAmount", "fees")) {
            assertNull(b.get(k), k);
        }
        Map<String, Object> sum = (Map<String, Object>) ex.get("summary");
        assertEquals(1, sum.get("orderCount")); assertEquals(0, sum.get("fillCount"));
        assertNull(sum.get("buyQty")); assertNull(sum.get("sellQty")); assertNull(sum.get("buyAmount"));
        assertNull(sum.get("sellAmount")); assertNull(sum.get("fees"));
    }

    @Test
    void reconciliationSumsLinkedAndFilledValuesForCodesWithData() {
        when(mapper.selectDecision("QD-1")).thenReturn(decision("RULE"));
        when(mapper.selectSnapshot("QD-1")).thenReturn(snapshotRow());
        when(mapper.selectLatestMemo("QD-1")).thenReturn(null);
        when(mapper.selectReview("QD-1")).thenReturn(null);
        when(mapper.listItems("QD-1")).thenReturn(List.of(m("code", "600036", "plannedQty", 300), m("code", "600000", "plannedQty", 200)));
        when(mapper.selectLinkedOrdersAll("QD-1")).thenReturn(List.of(order("O-1", "600036", "BUY"), order("O-2", "600036", "SELL")));
        when(mapper.selectDecisionFillsByDecision("QD-1")).thenReturn(List.of(
                fill("F-1", "600036", "BUY", 300, "3000.00", "5.00", "0.00", "0.00"),
                fill("F-2", "600036", "SELL", 100, "1100.00", "5.00", "0.55", "0.00")));
        when(mapper.selectVoucherLinksByFillIds(anyList())).thenReturn(new ArrayList<>());
        when(mapper.selectTradeOpsByEntityIds(anyList())).thenReturn(new ArrayList<>());
        Map<String, Object> out = service.build("QD-1");
        Map<String, Object> ex = (Map<String, Object>) out.get("execution");
        List<Map<String, Object>> recon = (List<Map<String, Object>>) ex.get("reconciliation");
        Map<String, Object> a = recon.get(0);
        assertEquals(300L, ((Number) a.get("linkedBuyQty")).longValue());
        assertEquals(300L, ((Number) a.get("linkedSellQty")).longValue());
        assertEquals(300L, ((Number) a.get("filledBuyQty")).longValue());
        assertEquals(100L, ((Number) a.get("filledSellQty")).longValue());
        assertEquals(200L, ((Number) a.get("openQty")).longValue());
        assertEquals(0, new BigDecimal("3000.00").compareTo((BigDecimal) a.get("buyAmount")));
        assertEquals(0, new BigDecimal("1100.00").compareTo((BigDecimal) a.get("sellAmount")));
        assertEquals(0, new BigDecimal("10.55").compareTo((BigDecimal) a.get("fees")));
        Map<String, Object> b = recon.get(1);
        assertNull(b.get("linkedBuyQty")); assertNull(b.get("filledBuyQty")); assertNull(b.get("openQty"));
        Map<String, Object> sum = (Map<String, Object>) ex.get("summary");
        assertEquals(2, sum.get("orderCount")); assertEquals(2, sum.get("fillCount"));
        assertEquals(300L, ((Number) sum.get("buyQty")).longValue());
        assertEquals(100L, ((Number) sum.get("sellQty")).longValue());
        assertEquals(0, new BigDecimal("3000.00").compareTo((BigDecimal) sum.get("buyAmount")));
        assertEquals(0, new BigDecimal("1100.00").compareTo((BigDecimal) sum.get("sellAmount")));
        assertEquals(0, new BigDecimal("10.55").compareTo((BigDecimal) sum.get("fees")));
    }

    @Test
    void timelineIncludesEveryMemoVersion() {
        when(mapper.selectDecision("QD-1")).thenReturn(decision("RULE"));
        when(mapper.selectSnapshot("QD-1")).thenReturn(snapshotRow());
        when(mapper.selectLatestMemo("QD-1")).thenReturn(m("memoId", "QDM-2", "memoVersion", 2, "state", "FROZEN",
                "contentJson", "{}", "contentHash", "h2", "createdBy", "bob", "createdAt", LocalDateTime.of(2026, 12, 24, 16, 0)));
        when(mapper.listMemoVersions("QD-1")).thenReturn(List.of(
                m("memoId", "QDM-1", "memoVersion", 1, "state", "DRAFT", "createdBy", "alice", "createdAt", LocalDateTime.of(2026, 12, 24, 15, 5)),
                m("memoId", "QDM-2", "memoVersion", 2, "state", "FROZEN", "createdBy", "bob", "createdAt", LocalDateTime.of(2026, 12, 24, 16, 0))));
        when(mapper.selectReview("QD-1")).thenReturn(null);
        Map<String, Object> out = service.build("QD-1");
        List<Map<String, Object>> timeline = (List<Map<String, Object>>) out.get("timeline");
        List<Map<String, Object>> memos = new ArrayList<>();
        for (Map<String, Object> e : timeline) if ("MEMO_SAVED".equals(e.get("type"))) memos.add(e);
        assertEquals(2, memos.size());
        assertEquals("QDM-1", memos.get(0).get("refId"));
        assertEquals("QDM-2", memos.get(1).get("refId"));
        assertTrue(String.valueOf(memos.get(0).get("title")).contains("v1"));
        assertTrue(String.valueOf(memos.get(1).get("title")).contains("v2"));
    }

    @Test
    void manualWithoutMemoHasThesisMissingEvenWithSnapshot() {
        when(mapper.selectDecision("QD-1")).thenReturn(decision("MANUAL"));
        when(mapper.selectSnapshot("QD-1")).thenReturn(snapshotRow());
        when(mapper.selectLatestMemo("QD-1")).thenReturn(null);
        when(mapper.selectReview("QD-1")).thenReturn(null);
        Map<String, Object> out = service.build("QD-1");
        Map<String, Object> prov = (Map<String, Object>) ((Map<String, Object>) out.get("decisionDoc")).get("provenance");
        assertEquals("MISSING", prov.get("thesis"));
        assertEquals("MISSING", prov.get("question"));
        assertEquals("NOT_APPLICABLE", prov.get("factorTrace"));
    }

    @Test
    void ruleWithoutMemoDerivesThesisFromSnapshotRule() {
        when(mapper.selectDecision("QD-1")).thenReturn(decision("RULE"));
        Map<String, Object> snap = snapshotRow();
        snap.put("ruleJson", "{\"ruleName\":\"评分规则\",\"description\":\"按因子排序\",\"definitionComplete\":true}");
        when(mapper.selectSnapshot("QD-1")).thenReturn(snap);
        when(mapper.selectLatestMemo("QD-1")).thenReturn(null);
        when(mapper.selectReview("QD-1")).thenReturn(null);
        Map<String, Object> out = service.build("QD-1");
        Map<String, Object> prov = (Map<String, Object>) ((Map<String, Object>) out.get("decisionDoc")).get("provenance");
        assertEquals("DERIVED", prov.get("thesis"));
        assertEquals("RULE_METADATA", prov.get("question"));
    }
}
