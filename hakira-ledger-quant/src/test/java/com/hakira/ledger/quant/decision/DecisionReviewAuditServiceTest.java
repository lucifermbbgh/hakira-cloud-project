package com.hakira.ledger.quant.decision;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.dto.DecisionReviewAuditRequest;
import com.hakira.ledger.quant.mapper.QuantDecisionMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DecisionReviewAuditServiceTest extends SurefireWarmupBase {
    @Mock private QuantDecisionMapper mapper;
    private DecisionReviewAuditService service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-27T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
        service = new DecisionReviewAuditService(mapper, new ObjectMapper(), clock);
        when(mapper.selectDecisionForUpdate("QD-1")).thenReturn(new LinkedHashMap<>());
        when(mapper.selectReview("QD-1")).thenReturn(new LinkedHashMap<>(Map.of("reviewId", "QRV-1")));
    }

    private DecisionReviewAuditRequest request() {
        DecisionReviewAuditRequest r = new DecisionReviewAuditRequest();
        r.setReviewId("QRV-1"); r.setRequestId("req-1");
        r.setProcessVerdict("COMPLIANT"); r.setJudgmentVerdict("RIGHT"); r.setJudgmentBasis("价格按预期走");
        DecisionReviewAuditRequest.Attribution a = new DecisionReviewAuditRequest.Attribution();
        a.setCode("THESIS"); a.setNote("逻辑被验证"); r.setAttribution(List.of(a));
        r.setSampleLimitations(List.of("单一样本")); r.setNextLessons(List.of("继续等回踩")); r.setEvidenceRefs(List.of("ev-1"));
        return r;
    }

    @Test
    void requestIdIsCheckedBeforeAuditNoAndSameRetryIsIdempotent() {
        when(mapper.selectReviewAuditByRequestId("QD-1", "req-1")).thenReturn(null);
        when(mapper.maxAuditNo("QD-1")).thenReturn(0);
        when(mapper.insertReviewAudit(any())).thenReturn(1);
        Map<String, Object> first = service.audit("QD-1", request(), "alice");
        assertEquals(Boolean.FALSE, first.get("idempotent"));
        assertEquals(1, first.get("auditNo"));
        ArgumentCaptor<Map<String, Object>> cap = ArgumentCaptor.forClass(Map.class);
        InOrder io = inOrder(mapper);
        io.verify(mapper).selectDecisionForUpdate("QD-1");
        io.verify(mapper).selectReview("QD-1");
        io.verify(mapper).selectReviewAuditByRequestId("QD-1", "req-1");
        io.verify(mapper).maxAuditNo("QD-1");
        io.verify(mapper).insertReviewAudit(cap.capture());
        io.verify(mapper).insertAuditLog(eq("DECISION_REVIEW_AUDITED"), eq("alice"), eq("QD-1"), anyString());
        Map<String, Object> inserted = cap.getValue();
        assertNotNull(inserted.get("requestHash"));
        assertNotNull(inserted.get("contentHash"));
        // retry with same requestId: lookup finds the existing row; no new auditNo/insert
        when(mapper.selectReviewAuditByRequestId("QD-1", "req-1")).thenReturn(inserted);
        Map<String, Object> second = service.audit("QD-1", request(), "alice");
        assertEquals(Boolean.TRUE, second.get("idempotent"));
        assertEquals(1, second.get("auditNo"));
        verify(mapper, times(1)).maxAuditNo("QD-1");
        verify(mapper, times(1)).insertReviewAudit(any());
    }

    @Test
    void sameRequestIdWithDifferentContentIsRejected() {
        Map<String, Object> old = new LinkedHashMap<>();
        old.put("requestHash", "different-hash"); old.put("auditNo", 1); old.put("auditId", "QRA-1");
        when(mapper.selectReviewAuditByRequestId("QD-1", "req-1")).thenReturn(old);
        assertThrows(BizException.class, () -> service.audit("QD-1", request(), "alice"));
        verify(mapper, never()).maxAuditNo(anyString());
        verify(mapper, never()).insertReviewAudit(any());
    }

    @Test
    void wrongJudgmentNeedsNonNoneAttributionAndRequiredSamples() {
        DecisionReviewAuditRequest bad = request();
        bad.setJudgmentVerdict("WRONG");
        DecisionReviewAuditRequest.Attribution none = new DecisionReviewAuditRequest.Attribution();
        none.setCode("NONE"); bad.setAttribution(List.of(none));
        assertThrows(BizException.class, () -> service.audit("QD-1", bad, "alice"));
        DecisionReviewAuditRequest noLimits = request();
        noLimits.setSampleLimitations(new ArrayList<>());
        assertThrows(BizException.class, () -> service.audit("QD-1", noLimits, "alice"));
        verify(mapper, never()).maxAuditNo(anyString());
    }
}
