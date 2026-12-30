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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DecisionPrecheckServiceTest extends SurefireWarmupBase {
    @Mock private QuantDecisionMapper mapper;
    private DecisionPrecheckService service;
    private static final LocalDate DEC = LocalDate.of(2026, 12, 25);

    private static Map<String, Object> m(Object... kv) {
        Map<String, Object> x = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) x.put((String) kv[i], kv[i + 1]);
        return x;
    }

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-27T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
        service = new DecisionPrecheckService(mapper, new ObjectMapper(), clock);
        when(mapper.selectNextTradingDate(any())).thenReturn(LocalDate.of(2026, 12, 28));
        when(mapper.listItems(anyString())).thenReturn(new ArrayList<>());
        when(mapper.selectLinkedOrdersAll(anyString())).thenReturn(new ArrayList<>());
        when(mapper.selectDecisionFillsByDecision(anyString())).thenReturn(new ArrayList<>());
        when(mapper.selectReview(anyString())).thenReturn(null);
        when(mapper.selectSnapshot(anyString())).thenReturn(null);
        when(mapper.selectLatestMemo(anyString())).thenReturn(null);
        when(mapper.countReviewAudits(anyString())).thenReturn(0);
    }

    private Map<String, Object> decision(String status, String source, int backfill) {
        return m("decisionId", "QD-1", "accountId", "SIM-1", "decisionDate", DEC,
                "dataCutoff", LocalDateTime.of(2026, 12, 25, 15, 0), "status", status, "source", source, "backfill", backfill);
    }

    private Map<String, Object> order(String id, String side, String status, int qty, int filled) {
        return m("orderId", id, "accountId", "SIM-1", "code", "600036", "side", side, "qty", qty,
                "filledQty", filled, "status", status, "orderType", "MARKET", "executionPolicy", "NEXT_OPEN");
    }

    private Map<String, Object> fill(String id, String side, int qty, double amount) {
        return m("fillId", id, "orderId", "O-1", "code", "600036", "side", side, "qty", qty,
                "amount", amount, "commission", 0, "stampDuty", 0, "transferFee", 0);
    }

    private void readyFixture() {
        when(mapper.selectDecision("QD-1")).thenReturn(decision("CONFIRMED", "RULE", 0));
        when(mapper.selectSnapshot("QD-1")).thenReturn(m("captureStage", "CREATE", "metricsDefinitionComplete", 0));
        when(mapper.listItems("QD-1")).thenReturn(List.of(m("code", "600036", "plannedQty", 300)));
        when(mapper.selectLinkedOrdersAll("QD-1")).thenReturn(List.of(order("O-1", "BUY", "FILLED", 300, 300), order("O-2", "SELL", "FILLED", 300, 300)));
        when(mapper.selectDecisionFillsByDecision("QD-1")).thenReturn(List.of(fill("F-1", "BUY", 300, 3000.0), fill("F-2", "SELL", 300, 3300.0)));
    }

    @Test
    void draftManualWithoutMemoShowsNotConfirmedAndMemoIncomplete() {
        when(mapper.selectDecision("QD-1")).thenReturn(decision("DRAFT", "MANUAL", 0));
        Map<String, Object> p = service.precheck("QD-1");
        assertEquals("NOT_READY", p.get("state"));
        assertEquals(Boolean.FALSE, p.get("canReview"));
        List<Map<String, Object>> bs = (List<Map<String, Object>>) p.get("blockers");
        assertTrue(bs.stream().anyMatch(b -> "NOT_CONFIRMED".equals(b.get("code"))));
        assertTrue(bs.stream().anyMatch(b -> "MEMO_INCOMPLETE".equals(b.get("code"))));
    }

    @Test
    void confirmedWithoutOrdersIsNoLinkedOrdersNotException() {
        when(mapper.selectDecision("QD-1")).thenReturn(decision("CONFIRMED", "RULE", 0));
        when(mapper.selectSnapshot("QD-1")).thenReturn(m("captureStage", "CREATE"));
        Map<String, Object> p = service.precheck("QD-1");
        assertEquals("NOT_READY", p.get("state"));
        assertEquals("NO_LINKED_ORDERS", p.get("primaryBlocker"));
        assertEquals(Boolean.FALSE, p.get("canReview"));
        assertEquals(Boolean.TRUE, p.get("canCancel"));
        assertEquals(Boolean.TRUE, p.get("formalEligible"));
    }

    @Test
    void readyWhenLinkedBuysAndSellsClose() {
        readyFixture();
        Map<String, Object> p = service.precheck("QD-1");
        assertEquals("READY", p.get("state"));
        assertEquals(Boolean.TRUE, p.get("canReview"));
        Map<String, Object> c = (Map<String, Object>) p.get("counts");
        assertEquals(300L, ((Number) c.get("buyQty")).longValue());
        assertEquals(300L, ((Number) c.get("sellQty")).longValue());
    }

    @Test
    void openOrderBlocksReadyEvenWhenFillsClose() {
        readyFixture();
        List<Map<String, Object>> oo = new ArrayList<>((List<Map<String, Object>>) mapper.selectLinkedOrdersAll("QD-1"));
        oo.add(order("O-3", "BUY", "NEW", 100, 0));
        when(mapper.selectLinkedOrdersAll("QD-1")).thenReturn(oo);
        Map<String, Object> p = service.precheck("QD-1");
        assertEquals("NOT_READY", p.get("state"));
        assertEquals("ORDERS_PENDING_EXECUTION", p.get("primaryBlocker"));
    }

    @Test
    void closedWithoutReviewIsStateInconsistentNotLegacy() {
        when(mapper.selectDecision("QD-1")).thenReturn(decision("CLOSED", "RULE", 0));
        Map<String, Object> p = service.precheck("QD-1");
        assertEquals("NOT_READY", p.get("state"));
        assertEquals("STATE_INCONSISTENT", p.get("primaryBlocker"));
        assertNotEquals("LEGACY_READ_ONLY", p.get("state"));
    }

    @Test
    void legacyClosedWithReviewIsLegacyReadOnly() {
        when(mapper.selectDecision("QD-1")).thenReturn(decision("CLOSED", "RULE", 0));
        when(mapper.selectReview("QD-1")).thenReturn(m("reviewId", "QRV-1"));
        Map<String, Object> p = service.precheck("QD-1");
        assertEquals("LEGACY_READ_ONLY", p.get("state"));
        assertEquals(Boolean.FALSE, p.get("canReview"));
        assertEquals(Boolean.TRUE, p.get("legacy"));
    }

    @Test
    void cancelledPartiallyFilledOrderCountsOnlyFilledQty() {
        when(mapper.selectDecision("QD-1")).thenReturn(decision("CONFIRMED", "RULE", 0));
        when(mapper.selectLinkedOrdersAll("QD-1")).thenReturn(List.of(order("O-1", "BUY", "CANCELLED", 300, 100)));
        Map<String, Object> p = service.precheck("QD-1");
        Map<String, Object> c = (Map<String, Object>) p.get("counts");
        assertEquals(100L, ((Number) c.get("boundBuyQty")).longValue());
    }

    @Test
    void dailyBfIsAnAllowedExecutionPolicy() {
        readyFixture();
        List<Map<String, Object>> oo = new ArrayList<>((List<Map<String, Object>>) mapper.selectLinkedOrdersAll("QD-1"));
        Map<String, Object> sell = new LinkedHashMap<>(oo.get(1));
        sell.put("executionPolicy", "DAILY_BF");
        oo.set(1, sell);
        when(mapper.selectLinkedOrdersAll("QD-1")).thenReturn(oo);
        Map<String, Object> p = service.precheck("QD-1");
        assertEquals("READY", p.get("state"));
        List<Map<String, Object>> bs = (List<Map<String, Object>>) p.get("blockers");
        assertTrue(bs.stream().noneMatch(b -> "LINK_INTEGRITY_ERROR".equals(b.get("code"))));
    }

    @Test
    void backfillIsNotFormalEligible() {
        when(mapper.selectDecision("QD-1")).thenReturn(decision("CONFIRMED", "RULE", 1));
        when(mapper.selectSnapshot("QD-1")).thenReturn(m("captureStage", "BACKFILL"));
        Map<String, Object> p = service.precheck("QD-1");
        assertEquals(Boolean.FALSE, p.get("formalEligible"));
        List<Map<String, Object>> ws = (List<Map<String, Object>>) p.get("warnings");
        assertTrue(ws.stream().anyMatch(w -> "BACKFILL_NON_FORMAL".equals(w.get("code"))));
    }
}
