package com.hakira.ledger.quant.automation.service;

import com.hakira.ledger.quant.automation.mapper.AutomationMapper;
import com.hakira.ledger.quant.automation.support.A3Lock;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** review blocking 1：PAUSED 不得阻断既有 run；只在新 run 创建时要求 ACTIVE。 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class A3PausedDefinitionTest {
    @Mock AutomationMapper repo;
    @Mock DailyPipelineDefService defService;
    @Mock DailyStageExecutor stageExecutor;
    @Mock DailyQueryService queryService;
    @Mock DailyReplayService replayService;
    @Mock A3Lock lock;
    @Mock A3Lock.Acquired acquired;
    DailyRunService service;
    Clock clock = Clock.fixed(Instant.parse("2026-12-29T00:00:00Z"), ZoneId.of("Asia/Shanghai"));
    LocalDate T = LocalDate.of(2026, 12, 28);
    Map<String,Object> def = new LinkedHashMap<>();
    Map<String,Object> run = new LinkedHashMap<>();

    @BeforeEach void setUp() {
        service = new DailyRunService(repo, defService, stageExecutor, queryService, replayService, lock, clock, "OFF");
        def.put("pipelineDefinitionId", "P3_A3_PAUSED"); def.put("status", "PAUSED"); def.put("versionNo", 1); def.put("definitionHash", "h"); def.put("definitionJson", "{}");
        run.put("dailyRunId", "QDR-20261228-aabbccdd"); run.put("pipelineDefinitionId", "P3_A3_PAUSED"); run.put("ledgerPipelineDefinitionId", "P3_A3_PAUSED");
        run.put("tradeDate", T); run.put("executionDate", LocalDate.of(2026,12,29)); run.put("runMode", "NORMAL"); run.put("status", "WAITING_CONFIRMATION");
        run.put("formalDeadlineAt", LocalDateTime.of(2026,12,29,9,30));
        when(lock.acquire(anyString(), any())).thenReturn(acquired);
        when(repo.findPipeline("P3_A3_PAUSED")).thenReturn(def);
        when(repo.ldOf(any())).thenAnswer(i -> i.getArgument(0) instanceof LocalDate d ? d : null);
        when(repo.ldtOf(any())).thenAnswer(i -> i.getArgument(0) instanceof LocalDateTime d ? d : null);
    }
    private Map<String,Object> body() { Map<String,Object> b = new LinkedHashMap<>(); b.put("pipelineDefinitionId","P3_A3_PAUSED"); b.put("tradeDate","2026-12-28"); b.put("runMode","NORMAL"); return b; }

    @Test void pausedDefinitionAllowsEnsureAdvanceOfExistingRun() {
        when(repo.findNormalRun("P3_A3_PAUSED", T)).thenReturn(run);
        when(repo.findRun("QDR-20261228-aabbccdd")).thenReturn(run);
        when(repo.runningAttempts("P3_A3_PAUSED", T)).thenReturn(List.of());
        when(repo.countActionableNewConfirmation("QDR-20261228-aabbccdd")).thenReturn(0);
        when(repo.countPendingDraft("QDR-20261228-aabbccdd")).thenReturn(0);
        when(queryService.detail("QDR-20261228-aabbccdd")).thenReturn(Map.of("dailyRun", Map.of("status", "SUCCESS")));
        Map<String,Object> out = service.ensureAndAdvance(body(), "op", "MANUAL");
        assertNotNull(out);
        verify(repo, never()).insertRun(any());
        verify(stageExecutor, never()).execute(any(), any(), any(), anyInt(), any());
        verify(repo).setRunStatus(eq("QDR-20261228-aabbccdd"), eq("SUCCESS"), isNull(), any());
    }
    @Test void pausedDefinitionStillBlocksBrandNewRun() {
        when(repo.findNormalRun("P3_A3_PAUSED", T)).thenReturn(null);
        RuntimeException e = assertThrows(RuntimeException.class, () -> service.ensureAndAdvance(body(), "op", "MANUAL"));
        assertTrue(String.valueOf(e.getMessage()).contains("DAILY_PIPELINE_NOT_ACTIVE"), e.getMessage());
        verify(repo, never()).insertRun(any());
    }
}
