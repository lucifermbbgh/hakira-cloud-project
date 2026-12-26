package com.hakira.ledger.quant.decision;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.dto.DecisionMemoRequest;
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
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DecisionMemoServiceTest extends SurefireWarmupBase {
    @Mock private QuantDecisionMapper mapper;
    private final ObjectMapper om = new ObjectMapper();
    private DecisionMemoService service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-27T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
        service = new DecisionMemoService(mapper, om, clock);
    }

    private DecisionMemoRequest completeRequest() {
        DecisionMemoRequest r = new DecisionMemoRequest();
        r.setQuestion("为什么买？"); r.setThesis(" 趋势向上 ");
        r.setEvidence(List.of("年报", " ")); r.setInvalidation(List.of("跌破20日线"));
        return r;
    }

    @Test
    void normalizeUsesAllKeysAndMinimumRequiresFourFields() {
        DecisionMemoRequest empty = new DecisionMemoRequest();
        Map<String, Object> c = service.normalize(empty);
        assertEquals("a2-memo-v1", c.get("schemaVersion"));
        assertTrue(c.containsKey("alternatives"));
        assertEquals(List.of("question", "thesis", "evidence", "invalidation"), service.minimumMissing(c));
        Map<String, Object> ok = service.normalize(completeRequest());
        assertEquals("趋势向上", ok.get("thesis"));
        assertEquals(List.of("年报"), ok.get("evidence"));
        assertTrue(service.minimumMissing(ok).isEmpty());
    }

    @Test
    void saveLocksDecisionRowBeforeAppendingVersionAndAudits() {
        Map<String, Object> d = new LinkedHashMap<>(); d.put("status", "DRAFT");
        when(mapper.selectDecisionForUpdate("QD-1")).thenReturn(d);
        when(mapper.maxMemoVersion("QD-1")).thenReturn(1);
        when(mapper.insertMemo(any())).thenReturn(1);
        when(mapper.selectLatestMemo("QD-1")).thenReturn(null);
        service.save("QD-1", completeRequest(), "alice");
        ArgumentCaptor<Map<String, Object>> cap = ArgumentCaptor.forClass(Map.class);
        InOrder io = inOrder(mapper);
        io.verify(mapper).selectDecisionForUpdate("QD-1");
        io.verify(mapper).maxMemoVersion("QD-1");
        io.verify(mapper).insertMemo(cap.capture());
        io.verify(mapper).insertAuditLog(eq("DECISION_MEMO_SAVED"), eq("alice"), eq("QD-1"), anyString());
        Map<String, Object> row = cap.getValue();
        assertEquals(2, row.get("memoVersion"));
        assertEquals("DRAFT", row.get("state"));
        assertEquals(64, String.valueOf(row.get("contentHash")).length());
    }

    @Test
    void saveRejectsConfirmedDecision() {
        Map<String, Object> d = new LinkedHashMap<>(); d.put("status", "CONFIRMED");
        when(mapper.selectDecisionForUpdate("QD-1")).thenReturn(d);
        assertThrows(BizException.class, () -> service.save("QD-1", completeRequest(), "alice"));
        verify(mapper, never()).insertMemo(any());
    }

    @Test
    void freezeLatestFreezesOnlyDraftVersion() {
        Map<String, Object> row = new LinkedHashMap<>(); row.put("memoId", "QDM-1"); row.put("state", "DRAFT");
        Map<String, Object> frozen = new LinkedHashMap<>(row); frozen.put("state", "FROZEN"); frozen.put("contentJson", "{}");
        when(mapper.selectLatestMemo("QD-1")).thenReturn(row, frozen);
        when(mapper.freezeMemo("QDM-1", "alice", LocalDateTime.of(2026, 12, 27, 10, 0))).thenReturn(1);
        service.freezeLatest("QD-1", "alice", LocalDateTime.of(2026, 12, 27, 10, 0));
        verify(mapper).freezeMemo("QDM-1", "alice", LocalDateTime.of(2026, 12, 27, 10, 0));
    }
}
