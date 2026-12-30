package com.hakira.ledger.quant.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.feedback.FeedbackDecisionSnapshotService;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.decision.*;
import com.hakira.ledger.quant.dto.QuantDecisionCreateRequest;
import com.hakira.ledger.quant.dto.QuantDecisionManualCreateRequest;
import com.hakira.ledger.quant.mapper.QuantDecisionMapper;
import com.hakira.ledger.quant.mapper.QuantMetricMapper;
import com.hakira.ledger.quant.mapper.QuantRuleMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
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
class QuantDecisionServiceA2Test extends SurefireWarmupBase {
    @Mock private QuantDecisionMapper decisionMapper;
    @Mock private QuantRuleMapper ruleMapper;
    @Mock private QuantMetricService metricService;
    @Mock private QuantMetricMapper metricMapper;
    @Mock private DecisionSnapshotBuilder snapshotBuilder;
    @Mock private DecisionMemoService memoService;
    @Mock private DecisionPrecheckService precheckService;
    @Mock private DecisionReviewService reviewService;
    @Mock private DecisionReviewAuditService reviewAuditService;
    @Mock private Decision360Service decision360Service;
    @Mock private DecisionAttentionService decisionAttentionService;
    @Mock private FeedbackDecisionSnapshotService feedbackDecisionSnapshotService;
    private QuantDecisionService service;
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 27);
    private static final LocalDate YESTERDAY = LocalDate.of(2026, 12, 26);

    private static Map<String, Object> m(Object... kv) {
        Map<String, Object> x = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) x.put((String) kv[i], kv[i + 1]);
        return x;
    }

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-27T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
        service = new QuantDecisionService(decisionMapper, ruleMapper, metricService, metricMapper,
                new ObjectMapper(), clock, snapshotBuilder, memoService, precheckService, reviewService,
                reviewAuditService, decision360Service, decisionAttentionService,
                org.mockito.Mockito.mock(com.hakira.ledger.quant.research.r2.service.ExperimentGuard.class), feedbackDecisionSnapshotService);
        when(decisionMapper.countAccount("SIM-001")).thenReturn(1);
        when(ruleMapper.selectRun("QRUN-1")).thenReturn(m("runId", "QRUN-1", "ruleId", "QR-1", "ruleVersion", 1,
                "tradeDate", YESTERDAY, "industryCode", "SW21", "universeSize", 1, "topN", 10));
        when(decisionMapper.selectCalendarIsOpen(YESTERDAY)).thenReturn(1);
    }

    private QuantDecisionCreateRequest req(Boolean backfill, String reason) {
        QuantDecisionCreateRequest r = new QuantDecisionCreateRequest();
        r.setRunId("QRUN-1"); r.setAccountId("SIM-001"); r.setTotalBudget(new BigDecimal("100000"));
        r.setBackfill(backfill); r.setBackfillReason(reason);
        return r;
    }

    @Test
    void historicalRunWithoutBackfillRejectedBeforeWriting() {
        BizException e = assertThrows(BizException.class, () -> service.create(req(false, null), "alice"));
        assertTrue(e.getMessage().contains("非回溯的 RULE 决策要求"), e.getMessage());
        verify(ruleMapper, never()).listResults(anyString());
        verify(decisionMapper, never()).insertDecision(any());
    }

    @Test
    void backfillTrueRequiresReason() {
        BizException e = assertThrows(BizException.class, () -> service.create(req(true, null), "alice"));
        assertTrue(e.getMessage().contains("backfillReason"), e.getMessage());
        verify(decisionMapper, never()).insertDecision(any());
    }

    @Test
    void backfillCreateUsesBackfillStageAndWritesSnapshot() {
        when(decisionMapper.selectCalendarIsOpen(YESTERDAY)).thenReturn(1);
        when(ruleMapper.listResults("QRUN-1")).thenReturn(List.of(m("code", "600036", "name", "招商银行",
                "triggered", 1, "score", 88.0, "rankNo", 1)));
        when(decisionMapper.selectCloses(eq(YESTERDAY), anyList())).thenReturn(List.of(m("code", "600036", "close", new BigDecimal("50.00"))));
        when(ruleMapper.selectRule("QR-1")).thenReturn(m("ruleId", "QR-1", "version", 1, "ruleType", "SCORE"));
        when(ruleMapper.listItems(anyString())).thenReturn(List.of());
        when(metricMapper.listMetrics()).thenReturn(List.of());
        when(snapshotBuilder.buildRule(anyString(), any(), anyList(), any(), anyList(), any(), anyList(), anyList(),
                anyString(), eq("BACKFILL"))).thenReturn(m("captureStage", "BACKFILL", "snapshotHash", "abc"));
        when(decisionMapper.listItems(anyString())).thenReturn(List.of());
        when(precheckService.precheck(anyString())).thenReturn(m("legacy", false, "state", "NOT_READY"));
        service.create(req(true, "补录历史 run"), "alice");
        ArgumentCaptor<Map<String, Object>> dcap = ArgumentCaptor.forClass(Map.class);
        verify(decisionMapper).insertDecision(dcap.capture());
        assertEquals(1, dcap.getValue().get("backfill"));
        assertEquals("补录历史 run", dcap.getValue().get("backfillReason"));
        ArgumentCaptor<Map<String, Object>> scap = ArgumentCaptor.forClass(Map.class);
        verify(decisionMapper).insertSnapshot(scap.capture());
        assertEquals("BACKFILL", scap.getValue().get("captureStage"));
        verify(decisionMapper).insertAuditLog(eq("DECISION_CREATED"), eq("alice"), anyString(), anyString());
        verify(feedbackDecisionSnapshotService).ensureForDecision(anyString(), eq("SIM-001"), eq("QR-1"), eq(1), eq(YESTERDAY), eq("alice"));
    }

    @Test
    void nonBackfillManualHistoricalDateRejected() {
        QuantDecisionManualCreateRequest r = new QuantDecisionManualCreateRequest();
        r.setAccountId("SIM-001"); r.setDecisionDate(YESTERDAY.toString());
        r.setTotalBudget(new BigDecimal("100000")); r.setBackfill(false);
        BizException e = assertThrows(BizException.class, () -> service.manualCreate(r, "alice"));
        assertTrue(e.getMessage().contains("非回溯的手工决策 decisionDate 必须为今天"), e.getMessage());
        verify(decisionMapper, never()).insertDecision(any());
    }

    @Test
    void todayRunBeforeT15CutoffRejectedAsFutureCutoff() {
        when(ruleMapper.selectRun("QRUN-TODAY")).thenReturn(m("runId", "QRUN-TODAY", "ruleId", "QR-1", "ruleVersion", 1,
                "tradeDate", TODAY, "industryCode", "SW21", "universeSize", 1, "topN", 10));
        when(decisionMapper.selectCalendarIsOpen(TODAY)).thenReturn(1);
        QuantDecisionCreateRequest r = req(false, null);
        r.setRunId("QRUN-TODAY");
        BizException e = assertThrows(BizException.class, () -> service.create(r, "alice"));
        assertTrue(e.getMessage().contains("数据截止不得晚于当前时间"), e.getMessage());
        verify(ruleMapper, never()).listResults(anyString());
        verify(decisionMapper, never()).insertDecision(any());
    }
}
