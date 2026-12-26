package com.hakira.ledger.quant.decision;

import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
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
        when(mapper.selectReviewAudits("QD-1")).thenReturn(new ArrayList<>());
        when(mapper.selectLinkedOrdersAll("QD-1")).thenReturn(new ArrayList<>());
        when(mapper.selectDecisionFillsByDecision("QD-1")).thenReturn(new ArrayList<>());
        when(mapper.selectAuditLogsByEntityIds(anyList())).thenReturn(new ArrayList<>());
        when(precheckService.precheck("QD-1")).thenReturn(m("formalEligible", false, "state", "LEGACY_READ_ONLY"));
    }

    @Test
    void legacyDecisionIsReadOnlyWithStrategyHintOnlyInLegacyCompat() {
        Map<String, Object> d = m("decisionId", "QD-1", "accountId", "SIM-1", "status", "CLOSED", "source", "RULE",
                "decisionDate", LocalDate.of(2026, 12, 24), "dataCutoff", LocalDateTime.of(2026, 12, 24, 15, 0),
                "createdAt", LocalDateTime.of(2026, 12, 24, 15, 1), "createdBy", "alice", "exitPolicyJson", "{}", "backfill", 0);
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
}
