package com.hakira.ledger.quant.automation.service;

import com.hakira.ledger.quant.automation.mapper.AutomationMapper;
import com.hakira.ledger.quant.automation.support.A3Lock;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** v1.2 blocking 回归：pending=0 但有新确认必须先 ORDER_CREATE 续跑；已 SUCCESS 的后续 stage 不新建 attempt。 */
@ExtendWith(MockitoExtension.class)
class A3WaitingResumeTest {
    @Mock AutomationMapper repo;
    @Mock DailyPipelineDefService defService;
    @Mock DailyStageExecutor stageExecutor;
    @Mock DailyQueryService queryService;
    @Mock DailyReplayService replayService;
    @Mock A3Lock lock;
    @Mock A3Lock.Acquired acquired;
    DailyRunService service;
    Clock clock = Clock.fixed(Instant.parse("2026-12-29T00:00:00Z"), ZoneId.of("Asia/Shanghai")); // 2026-12-29 08:00 +08
    LocalDate T = LocalDate.of(2026, 12, 28);
    LocalDate E = LocalDate.of(2026, 12, 29);
    Map<String,Object> run = new LinkedHashMap<>();

    @BeforeEach void setUp() {
        service = new DailyRunService(repo, defService, stageExecutor, queryService, replayService, lock, clock, "OFF");
        run.put("dailyRunId", "QDR-20261228-aabbccdd");
        run.put("pipelineDefinitionId", "P3_A3_T");
        run.put("ledgerPipelineDefinitionId", "P3_A3_T");
        run.put("tradeDate", T);
        run.put("executionDate", E);
        run.put("runMode", "NORMAL");
        run.put("status", "WAITING_CONFIRMATION");
        run.put("formalDeadlineAt", E.atTime(9, 30));
        when(lock.acquire(anyString(), any())).thenReturn(acquired);
        when(repo.findRun("QDR-20261228-aabbccdd")).thenReturn(run);
        when(repo.ldOf(any())).thenAnswer(i -> i.getArgument(0) instanceof LocalDate d ? d : null);
        when(repo.ldtOf(any())).thenAnswer(i -> i.getArgument(0) instanceof LocalDateTime d ? d : null);
    }
    private List<Map<String,Object>> allSuccessAttempts() {
        List<Map<String,Object>> list = new ArrayList<>();
        for (String st : List.of("GUARD","EXECUTE_ORDERS","REVIEW","METRIC","RULE_RUN","DECISION_CREATE","AUTO_CONFIRM","ORDER_CREATE","EVALUATION","ANCHOR","CHAIN_VERIFY")) {
            Map<String,Object> a = new LinkedHashMap<>(); a.put("stage", st); a.put("status", "SUCCESS"); a.put("attempt", 1); a.put("attemptId", "QPA-x-" + st + "-0001"); a.put("runId", "QPR-x-" + st); list.add(a);
        }
        return list;
    }
    @Test void pendingZeroButActionableMustRunOrderCreateAndMustNotRerunSucceededStages() {
        when(repo.countActionableNewConfirmation("QDR-20261228-aabbccdd")).thenReturn(1);
        when(repo.latestAttempts("P3_A3_T", T)).thenReturn(allSuccessAttempts());
        when(repo.maxLedgerAttempt(anyString())).thenReturn(1);
        when(repo.countPendingDraft("QDR-20261228-aabbccdd")).thenReturn(0);
        when(repo.countExpiredSkips("QDR-20261228-aabbccdd")).thenReturn(0);
        when(stageExecutor.execute(eq(run), eq("ORDER_CREATE"), anyString(), anyInt(), any())).thenReturn(StageOutcome.success(Map.of("createdCount", 1)));
        when(queryService.detail("QDR-20261228-aabbccdd")).thenReturn(Map.of("dailyRun", Map.of("status", "SUCCESS")));

        service.advanceExisting("QDR-20261228-aabbccdd", "tester", "MANUAL");

        verify(stageExecutor, times(1)).execute(eq(run), eq("ORDER_CREATE"), anyString(), eq(2), any());
        verify(stageExecutor, never()).execute(any(), eq("EVALUATION"), any(), anyInt(), any());
        verify(stageExecutor, never()).execute(any(), eq("ANCHOR"), any(), anyInt(), any());
        verify(stageExecutor, never()).execute(any(), eq("CHAIN_VERIFY"), any(), anyInt(), any());
        verify(repo, times(1)).insertAttempt(anyString(), anyString(), eq(2), any(), any());
        verify(repo, times(1)).finishAttempt(anyString(), eq("SUCCESS"), isNull(), isNull(), any(), any());
        InOrder order = inOrder(stageExecutor, repo);
        order.verify(stageExecutor).execute(eq(run), eq("ORDER_CREATE"), anyString(), anyInt(), any());
        order.verify(repo).setRunStatus(eq("QDR-20261228-aabbccdd"), eq("SUCCESS"), isNull(), any());
    }
    @Test void noActionableAndNoDraftIsSuccessWithoutNewAttempt() {
        when(repo.countActionableNewConfirmation("QDR-20261228-aabbccdd")).thenReturn(0);
        when(repo.countPendingDraft("QDR-20261228-aabbccdd")).thenReturn(0);
        when(queryService.detail("QDR-20261228-aabbccdd")).thenReturn(Map.of("dailyRun", Map.of("status", "SUCCESS")));
        service.advanceExisting("QDR-20261228-aabbccdd", "tester", "MANUAL");
        verify(stageExecutor, never()).execute(any(), any(), any(), anyInt(), any());
        verify(repo).setRunStatus(eq("QDR-20261228-aabbccdd"), eq("SUCCESS"), isNull(), any());
    }
    @Test void stillDraftAndNoActionableIsNoOpWithoutAttempt() {
        when(repo.countActionableNewConfirmation("QDR-20261228-aabbccdd")).thenReturn(0);
        when(repo.countPendingDraft("QDR-20261228-aabbccdd")).thenReturn(1);
        when(queryService.detail("QDR-20261228-aabbccdd")).thenReturn(Map.of("dailyRun", Map.of("status", "WAITING_CONFIRMATION")));
        service.advanceExisting("QDR-20261228-aabbccdd", "tester", "MANUAL");
        verify(stageExecutor, never()).execute(any(), any(), any(), anyInt(), any());
        verify(repo, never()).setRunStatus(anyString(), anyString(), any(), any());
    }
}
