package com.hakira.ledger.quant.decision;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.dto.QuantDecisionReviewRequest;
import com.hakira.ledger.quant.mapper.QuantDecisionMapper;
import com.hakira.ledger.quant.service.QuantMetricService;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DecisionReviewServiceTest extends SurefireWarmupBase {
    @Mock private QuantDecisionMapper mapper;
    @Mock private QuantMetricService metricService;
    @Mock private DecisionPrecheckService precheckService;
    private DecisionReviewService service;
    private static final LocalDate DEC = LocalDate.of(2026, 12, 25);
    private static final LocalDate DAY = LocalDate.of(2026, 12, 26);

    private static Map<String, Object> m(Object... kv) {
        Map<String, Object> x = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) x.put((String) kv[i], kv[i + 1]);
        return x;
    }

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-27T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
        service = new DecisionReviewService(mapper, metricService, new ObjectMapper(), clock, precheckService);
        when(mapper.selectDecisionForUpdate("QD-1")).thenReturn(m("decisionDate", DEC, "accountId", "SIM-1"));
        when(metricService.resolveDate(anyString())).thenReturn(DAY);
    }

    private QuantDecisionReviewRequest req() {
        QuantDecisionReviewRequest r = new QuantDecisionReviewRequest();
        r.setReviewDate("2026-12-26"); r.setExitReason("TIME_EXIT"); r.setFollowUp("HOLD"); r.setFollowUpNote("观察");
        return r;
    }

    @Test
    void notReadyIsSuccessOutcomeNotExceptionAndReadsNoOrders() {
        when(mapper.selectReview("QD-1")).thenReturn(null);
        when(precheckService.precheck("QD-1")).thenReturn(m("state", "NOT_READY", "reviewCount", 0));
        Map<String, Object> out = service.review("QD-1", req(), "alice");
        assertEquals(Boolean.FALSE, out.get("applied"));
        assertEquals("NOT_READY", out.get("outcome"));
        assertNull(out.get("review"));
        verify(mapper, never()).selectDecisionOrders(anyString(), anyString());
        verify(mapper, never()).insertReview(any());
    }

    @Test
    void alreadyReviewedReturnsExistingReviewWithoutWriting() {
        Map<String, Object> existing = m("reviewId", "QRV-1", "decisionId", "QD-1", "detailJson", "{}");
        when(mapper.selectReview("QD-1")).thenReturn(existing);
        when(precheckService.precheck("QD-1")).thenReturn(m("state", "REVIEWED", "reviewCount", 1));
        Map<String, Object> out = service.review("QD-1", req(), "alice");
        assertEquals(Boolean.FALSE, out.get("applied"));
        assertEquals("ALREADY_REVIEWED", out.get("outcome"));
        assertEquals(1, out.get("reviewCount"));
        assertNotNull(out.get("review"));
        verify(mapper, never()).insertReview(any());
        verify(mapper, never()).selectDecisionOrders(anyString(), anyString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void readyReviewUsesExplicitDecisionIdOrdersAndWritesOnce() throws Exception {
        when(mapper.selectReview("QD-1")).thenReturn(null);
        Map<String, Object> ready = m("state", "READY", "reviewCount", 0);
        Map<String, Object> reviewed = m("state", "REVIEWED", "reviewCount", 1);
        when(precheckService.precheck("QD-1")).thenReturn(ready, reviewed);
        when(mapper.listItems("QD-1")).thenReturn(List.of(m("code", "600036", "name", "招商银行")));
        when(mapper.selectDecisionOrders("QD-1", "SIM-1")).thenReturn(List.of(m("orderId", "O-1"), m("orderId", "O-2")));
        when(mapper.selectDecisionFills("QD-1", "SIM-1")).thenReturn(List.of(
                m("fillId", "F-1", "orderId", "O-1", "code", "600036", "side", "BUY", "qty", 300, "amount", 3000.0,
                        "commission", 5.0, "stampDuty", 0.0, "transferFee", 0.0, "tradeDate", DEC),
                m("fillId", "F-2", "orderId", "O-2", "code", "600036", "side", "SELL", "qty", 300, "amount", 3300.0,
                        "commission", 5.0, "stampDuty", 1.65, "transferFee", 0.0, "tradeDate", DAY)));
        when(mapper.selectBars(anyList(), any(LocalDate.class), any(LocalDate.class))).thenReturn(List.of(
                m("code", "600036", "open", 10.2, "high", 11.2, "low", 9.8, "close", 11.0)));
        when(mapper.selectBenchmarkClose(DEC)).thenReturn(new java.math.BigDecimal("4000"));
        when(mapper.selectBenchmarkClose(DAY)).thenReturn(new java.math.BigDecimal("4040"));
        when(mapper.insertReview(any())).thenReturn(1);
        when(mapper.updateStatus("QD-1", "CLOSED")).thenReturn(1);
        Map<String, Object> out = service.review("QD-1", req(), "alice");
        assertEquals(Boolean.TRUE, out.get("applied"));
        assertEquals("REVIEWED", out.get("outcome"));
        ArgumentCaptor<Map<String, Object>> cap = ArgumentCaptor.forClass(Map.class);
        verify(mapper).insertReview(cap.capture());
        Map<String, Object> row = cap.getValue();
        assertEquals("alice", row.get("reviewedBy"));
        assertEquals(64, String.valueOf(row.get("inputDigest")).length());
        Map<String, Object> detail = new ObjectMapper().readValue(String.valueOf(row.get("detailJson")), Map.class);
        assertEquals(List.of("O-1", "O-2"), detail.get("linkedOrderIds"));
        assertEquals(List.of("F-1", "F-2"), detail.get("linkedFillIds"));
        assertEquals("A2_LINKED", detail.get("computedBy"));
        verify(mapper).selectDecisionOrders("QD-1", "SIM-1");
        verify(mapper).selectDecisionFills("QD-1", "SIM-1");
        verify(mapper).updateStatus("QD-1", "CLOSED");
        verify(mapper).insertAuditLog(eq("DECISION_REVIEWED"), eq("alice"), eq("QD-1"), anyString());
    }

    @Test
    void reviewFillsSqlUsesDecisionIdAndNeverStrategy() throws Exception {
        Select a = QuantDecisionMapper.class.getMethod("selectDecisionOrders", String.class, String.class).getAnnotation(Select.class);
        Select b = QuantDecisionMapper.class.getMethod("selectDecisionFills", String.class, String.class).getAnnotation(Select.class);
        String as = String.join(" ", a.value()), bs = String.join(" ", b.value());
        assertTrue(as.contains("decision_id = #{decisionId}"));
        assertTrue(bs.contains("o.decision_id = #{decisionId}"));
        assertFalse(as.contains("strategy"));
        assertFalse(bs.contains("strategy"));
    }
}
