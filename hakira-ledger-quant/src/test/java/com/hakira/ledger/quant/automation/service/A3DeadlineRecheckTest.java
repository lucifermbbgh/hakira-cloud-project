package com.hakira.ledger.quant.automation.service;

import com.hakira.ledger.quant.automation.client.EntryClient;
import com.hakira.ledger.quant.automation.client.TradeClient;
import com.hakira.ledger.quant.automation.gate.ExperimentStopGate;
import com.hakira.ledger.quant.automation.mapper.AutomationMapper;
import com.hakira.ledger.quant.evaluation.service.EvaluationReportService;
import com.hakira.ledger.quant.service.QuantDecisionService;
import com.hakira.ledger.quant.service.QuantMetricService;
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
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** review blocking 3：stage 开始后在 09:29、动作前跨过 09:30 → 必须重新读 Clock，SKIPPED FORMAL_WINDOW_CLOSED，不得确认/建单。 */
@ExtendWith(MockitoExtension.class)
class A3DeadlineRecheckTest {
    static final class MutableClock extends Clock {
        Instant instant = Instant.parse("2026-12-29T01:29:59Z"); // 09:29:59 +08
        final ZoneId zone = ZoneId.of("Asia/Shanghai");
        public ZoneId getZone() { return zone; }
        public Clock withZone(ZoneId z) { return this; }
        public Instant instant() { return instant; }
        void at(String local) { instant = LocalDateTime.parse(local).atZone(zone).toInstant(); }
    }
    @Mock AutomationMapper repo;
    @Mock QuantMetricService metricService;
    @Mock QuantDecisionService decisionService;
    @Mock EvaluationReportService evaluationService;
    @Mock DailyActionTxService actionTx;
    @Mock ExperimentStopGate stopGate;
    @Mock TradeClient tradeClient;
    @Mock EntryClient entryClient;
    @Mock DailyReplayService replayService;
    MutableClock clock;
    DailyStageExecutor executor;
    static final LocalDate D = LocalDate.of(2026,12,28);
    static final LocalDate E = LocalDate.of(2026,12,29);
    static final LocalDateTime DEADLINE = LocalDateTime.of(2026,12,29,9,30);

    @BeforeEach void setUp() {
        clock = new MutableClock();
        executor = new DailyStageExecutor(repo, metricService, decisionService, evaluationService, actionTx, stopGate, tradeClient, entryClient, replayService, clock);
        when(repo.ldOf(any())).thenAnswer(i -> i.getArgument(0) instanceof LocalDate d ? d : null);
        when(repo.ldtOf(any())).thenAnswer(i -> i.getArgument(0) instanceof LocalDateTime d ? d : null);
    }

    @Test void autoConfirmStartingAt0929ButClockPasses0930BeforeActionIsSkipped() {
        Map<String,Object> run = new LinkedHashMap<>(); run.put("dailyRunId","R"); run.put("tradeDate",D); run.put("executionDate",E); run.put("runMode","NORMAL"); run.put("formalDeadlineAt",DEADLINE);
        Map<String,Object> policy = new LinkedHashMap<>(); policy.put("mode","EXPERIMENT_ONLY"); run.put("autoConfirmPolicyJson", policy);
        when(repo.map(any())).thenAnswer(i -> i.getArgument(0) instanceof Map<?,?> m && "EXPERIMENT_ONLY".equals(m.get("mode")) ? new LinkedHashMap<>(policy) : new LinkedHashMap<>());
        when(repo.listPolicyDecisionTargets("R")).thenReturn(List.of(Map.of("decisionId","D1","laneKey","L1")));
        Map<String,Object> d = new LinkedHashMap<>(); d.put("decisionId","D1"); d.put("status","DRAFT"); d.put("source","RULE"); d.put("experimentId",null); d.put("backfill",0);
        when(repo.findDecisionRow("D1")).thenAnswer(i -> { clock.at("2026-12-29T09:30:01"); return d; });
        when(repo.countPendingDraft("R")).thenReturn(0);
        when(repo.actionSummary("R")).thenReturn(new LinkedHashMap<>());
        StageOutcome o = executor.execute(run, "AUTO_CONFIRM", "A", 1, D.atTime(17,0));
        assertEquals("SUCCESS", o.status());
        verify(actionTx, never()).autoConfirm(anyString(), anyString(), anyString(), any(), any(), any(), any(), any(), any());
        verify(repo).saveAction(eq("R"), eq("AUTO_CONFIRM"), eq("AUTO_CONFIRM"), eq("D1"), eq("SKIPPED"), eq(false), eq("DECISION"), eq("D1"), eq("A"), eq("FORMAL_WINDOW_CLOSED"), anyString(), any());
    }

    @Test void orderCreateStartingAt0929ButSlowProbeCrosses0930DoesNotCreateOrAdopt() {
        Map<String,Object> run = new LinkedHashMap<>(); run.put("dailyRunId","R"); run.put("tradeDate",D); run.put("executionDate",E); run.put("runMode","NORMAL"); run.put("formalDeadlineAt",DEADLINE);
        Map<String,Object> d = new LinkedHashMap<>(); d.put("decisionId","D1"); d.put("status","CONFIRMED"); d.put("accountId","ACC"); d.put("experimentId",null); d.put("decisionDate",D); d.put("ruleId","QR-1"); d.put("ruleVersion",1); d.put("confirmedAt",E.atTime(8,0)); d.put("dataCutoff",D.atTime(17,0)); d.put("backfill",0); d.put("captureStage","CREATE"); d.put("frozenAt",E.atTime(8,0));
        when(repo.orderActionCandidateDecisions("R")).thenReturn(List.of(d));
        Map<String,Object> item = new LinkedHashMap<>(); item.put("code","600000"); item.put("plannedQty",100);
        when(repo.listDecisionItems("D1")).thenReturn(List.of(item));
        when(repo.listOrders("D1")).thenAnswer(i -> { clock.at("2026-12-29T09:30:01"); return new ArrayList<>(); });
        when(repo.countPendingDraft("R")).thenReturn(0);
        when(repo.actionSummary("R")).thenReturn(new LinkedHashMap<>());
        StageOutcome o = executor.execute(run, "ORDER_CREATE", "A", 1, D.atTime(17,0));
        assertEquals("SUCCESS", o.status());
        verify(tradeClient, never()).createOrder(any());
        verify(repo).saveAction(eq("R"), eq("ORDER_CREATE"), eq("ORDER_CREATE"), eq("D1|600000"), eq("SKIPPED"), eq(false), isNull(), isNull(), eq("A"), eq("FORMAL_WINDOW_CLOSED"), anyString(), any());
        verify(repo, never()).saveAction(anyString(), anyString(), anyString(), anyString(), eq("SUCCESS"), anyBoolean(), any(), any(), any(), any(), any(), any());
    }
}
