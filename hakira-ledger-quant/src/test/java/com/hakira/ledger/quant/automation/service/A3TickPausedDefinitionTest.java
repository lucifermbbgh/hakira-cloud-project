package com.hakira.ledger.quant.automation.service;

import com.hakira.ledger.quant.automation.mapper.AutomationMapper;
import com.hakira.ledger.quant.automation.support.A3Lock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** review blocking 1：tick 必须遍历 PAUSED 定义的既有未终态 run，但不为 PAUSED 建新 run。 */
@ExtendWith(MockitoExtension.class)
class A3TickPausedDefinitionTest {
    @Mock AutomationMapper repo;
    @Mock DailyRunService runService;
    @Mock DailyPipelineDefService defService;
    @Mock A3Lock lock;
    Clock clock = Clock.fixed(Instant.parse("2026-12-29T00:00:00Z"), ZoneId.of("Asia/Shanghai"));

    @Test void pausedDefUnresolvedRunIsAdvancedButNoNewRunCreated() {
        Map<String,Object> def = new LinkedHashMap<>(); def.put("pipelineDefinitionId","P3_A3_PAUSED"); def.put("status","PAUSED");
        when(repo.listExpiredWaiting(any())).thenReturn(List.of());
        when(repo.listAllPipelines()).thenReturn(List.of(def));
        when(repo.listUnresolvedRuns("P3_A3_PAUSED")).thenReturn(List.of(Map.of("dailyRunId", "R1", "status", "WAITING_CONFIRMATION", "tradeDate", LocalDate.of(2026,12,28))));
        when(runService.advanceExisting("R1", "op", "SCHEDULE")).thenReturn(Map.of("dailyRun", Map.of("status", "SUCCESS")));
        when(repo.map(any())).thenAnswer(i -> i.getArgument(0) instanceof Map ? i.getArgument(0) : new LinkedHashMap<>());
        DailyTickService tick = new DailyTickService(repo, runService, defService, lock, clock);
        Map<String,Object> out = tick.tick(null, "op");
        @SuppressWarnings("unchecked") List<Map<String,Object>> results = (List<Map<String,Object>>) out.get("results");
        assertEquals(1, results.size());
        assertEquals("ADVANCED", results.get(0).get("outcome"));
        assertEquals("R1", results.get(0).get("dailyRunId"));
        verify(runService).advanceExisting("R1", "op", "SCHEDULE");
        verify(runService, never()).readinessPrecheck(any(), any());
        verify(runService, never()).ensureAndAdvance(any(), any(), any());
        verify(repo, never()).findNormalRun(anyString(), any());
    }
}
