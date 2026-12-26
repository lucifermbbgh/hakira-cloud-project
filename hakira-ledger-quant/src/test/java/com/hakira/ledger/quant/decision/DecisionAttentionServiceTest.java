package com.hakira.ledger.quant.decision;

import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.mapper.QuantDecisionMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DecisionAttentionServiceTest extends SurefireWarmupBase {
    @Mock private QuantDecisionMapper mapper;
    @Mock private DecisionPrecheckService precheckService;
    private DecisionAttentionService service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-27T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
        service = new DecisionAttentionService(mapper, precheckService, clock);
    }

    private static Map<String, Object> m(Object... kv) {
        Map<String, Object> x = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) x.put((String) kv[i], kv[i + 1]);
        return x;
    }

    private static Map<String, Object> dec(String id, String status) {
        return m("decisionId", id, "status", status, "accountId", "SIM-1", "decisionDate", LocalDate.of(2026, 12, 25),
                "dataCutoff", LocalDateTime.of(2026, 12, 25, 15, 0), "createdAt", LocalDateTime.of(2026, 12, 25, 15, 5),
                "confirmedAt", LocalDateTime.of(2026, 12, 25, 15, 10));
    }

    private static Map<String, Object> pre(String state, String blocker, boolean canCancel) {
        Map<String, Object> w = new LinkedHashMap<>(); w.put("nextTradingDate", "2026-12-28");
        Map<String, Object> b = new LinkedHashMap<>(); b.put("code", blocker); b.put("nextStep", "做 " + blocker); b.put("action", "CREATE_LINKED_ORDER");
        return m("state", state, "primaryBlocker", blocker, "canCancel", canCancel, "executionWindow", w,
                "blockers", blocker == null ? List.of() : List.of(b));
    }

    @Test
    void classifiesFourBucketsAndCountsBeforeLimit() {
        when(mapper.listAttentionDecisions(null)).thenReturn(List.of(
                dec("QD-1", "DRAFT"), dec("QD-2", "CONFIRMED"), dec("QD-3", "CONFIRMED"), dec("QD-4", "CONFIRMED")));
        when(precheckService.precheck("QD-1")).thenReturn(pre("NOT_READY", "NOT_CONFIRMED", true));
        when(precheckService.precheck("QD-2")).thenReturn(pre("READY", null, false));
        when(precheckService.precheck("QD-3")).thenReturn(pre("NOT_READY", "ORDERS_PENDING_EXECUTION", true));
        when(precheckService.precheck("QD-4")).thenReturn(pre("NOT_READY", "NOT_CLOSED", false));
        Map<String, Object> out = service.attention(null, 2);
        Map<String, Object> c = (Map<String, Object>) out.get("counts");
        assertEquals(4, c.get("total"));
        assertEquals(1, c.get("pendingConfirm")); assertEquals(1, c.get("pendingExecution"));
        assertEquals(1, c.get("closureExceptions")); assertEquals(1, c.get("readyToReview"));
        List<Map<String, Object>> items = (List<Map<String, Object>>) out.get("items");
        assertEquals(2, items.size());
        assertEquals("DECISION_CLOSURE_EXCEPTION", items.get(0).get("type"));
        assertEquals("DECISION_PENDING_CONFIRM", items.get(1).get("type"));
        assertEquals("QUANT_DECISION", ((Map<String, Object>) items.get(0).get("subjectRef")).get("type"));
        assertEquals("2026-12-28", items.get(0).get("executionDate"));
    }

    @Test
    void pendingExecutionIsLowSeverityWithOpenOrdersAction() {
        when(mapper.listAttentionDecisions("SIM-1")).thenReturn(List.of(dec("QD-3", "CONFIRMED")));
        when(precheckService.precheck("QD-3")).thenReturn(pre("NOT_READY", "ORDERS_PENDING_EXECUTION", true));
        Map<String, Object> out = service.attention("SIM-1", 50);
        Map<String, Object> item = ((List<Map<String, Object>>) out.get("items")).get(0);
        assertEquals("DECISION_PENDING_EXECUTION", item.get("type")); assertEquals("LOW", item.get("severity"));
        assertTrue(((List<Map<String, Object>>) item.get("actions")).stream().anyMatch(a -> "OPEN_ORDERS".equals(a.get("code"))));
    }
}
