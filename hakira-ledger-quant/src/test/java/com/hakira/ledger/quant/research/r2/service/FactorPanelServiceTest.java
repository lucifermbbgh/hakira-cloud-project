package com.hakira.ledger.quant.research.r2.service;

import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.research.mapper.ResearchAuditRepository;
import com.hakira.ledger.quant.research.mapper.ResearchFactorRepository;
import com.hakira.ledger.quant.research.r2.mapper.R2Repository;
import com.hakira.ledger.quant.research.r2.support.R2Checksums;
import com.hakira.ledger.quant.research.r2.support.R2Config;
import com.hakira.ledger.quant.research.r2.support.R2WriteGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.sql.Date;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class FactorPanelServiceTest extends SurefireWarmupBase {
    @Mock private R2Repository repo;
    @Mock private R2GuardService guard;
    @Mock private ResearchFactorRepository factorRepo;
    @Mock private ResearchAuditRepository audit;
    @Mock private R2WriteGuard writeGuard;
    private FactorPanelService service;
    private Map<String, Object> saved;

    private static Map<String, Object> m(Object... kv) {
        Map<String, Object> x = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) x.put((String) kv[i], kv[i + 1]);
        return x;
    }

    @BeforeEach
    void setUp() {
        service = new FactorPanelService(repo, guard, factorRepo, audit, writeGuard, new R2Config());
        Map<String, Object> ds = m("checksum", "dschk", "date_from", Date.valueOf("2026-01-05"), "as_of_date", Date.valueOf("2026-12-25"), "quality_status", "PASS", "status", "PUBLISHED");
        Map<String, Object> us = m("universe_kind", "ALL_A_SHARE", "checksum", "uschk", "as_of_date", Date.valueOf("2026-12-25"), "code_count", 100, "limitations_json", "[\"SURVIVORSHIP_BIAS_RISK\"]", "status", "PUBLISHED");
        when(guard.requireDataset("DSV1")).thenReturn(ds);
        when(guard.requireUniverse("US1")).thenReturn(us);
        when(guard.industryWindow(any(), any(), any())).thenReturn(new R2GuardService.WindowSnapshot(List.of(), List.of("UNIVERSE_FROZEN_AT_ASOF")));
        when(repo.isTradingDay(any())).thenReturn(true);
        when(repo.findCurrentMetric("ROC20")).thenReturn(m("metric_code", "ROC20", "metric_name", "ROC20Name", "version", "v1", "definition_hash", "hash1", "direction", "HIGHER"));
        when(factorRepo.findMetricVersion("ROC20", "v1")).thenReturn(m("definition_hash", "hash1", "metric_name", "ROC20Name", "direction", "HIGHER"));
        doAnswer(inv -> ((Supplier<?>) inv.getArgument(2)).get()).when(writeGuard).withNaturalKeyLock(anyString(), anyString(), any());
        when(repo.findReusablePanel(anyString())).thenReturn(null);
        doAnswer(inv -> { saved = new LinkedHashMap<>(inv.getArgument(0)); return 1; }).when(repo).insertPanel(anyMap());
        when(repo.findPanel(anyString())).thenAnswer(inv -> saved);
    }

    private Map<String, Object> body() {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("datasetVersionId", "DSV1"); b.put("universeSnapshotId", "US1");
        b.put("metricCodes", List.of("ROC20")); b.put("dateFrom", "2026-01-05"); b.put("dateTo", "2026-12-25");
        return b;
    }

    @Test
    void createComputesChecksumFreezesWarningsAndLocksNaturalKey() {
        Map<String, Object> res = service.create(body(), "alice");
        List<?> panels = (List<?>) res.get("panels");
        assertEquals(1, panels.size());
        @SuppressWarnings("unchecked") Map<String, Object> p = (Map<String, Object>) panels.get(0);
        assertEquals("REQUESTED", p.get("status"));
        assertEquals("ROC20", p.get("metricCode"));
        assertEquals(false, p.get("reused"));
        String expected = R2Checksums.factorPanelInput("ROC20", "v1", "hash1", "DSV1", "dschk", "US1", "uschk",
                LocalDate.of(2026, 1, 5), LocalDate.of(2026, 12, 25));
        assertEquals(expected, p.get("inputChecksum"));
        assertEquals(List.of(), p.get("warnings"));
        assertEquals(List.of("UNIVERSE_FROZEN_AT_ASOF"), p.get("limitations"));
        verify(writeGuard).withNaturalKeyLock(eq("fp"), eq(expected), any());
        verify(audit).insertAudit(eq("QUANT_FACTOR_PANEL_REQUEST"), eq("alice"), eq("FACTOR_PANEL"), anyString(), anyString());
        verify(repo, times(1)).insertPanel(anyMap());
    }

    @Test
    void sameChecksumReusesExistingPanel() {
        service.create(body(), "alice");
        when(repo.findReusablePanel(anyString())).thenReturn(saved);
        Map<String, Object> res = service.create(body(), "alice");
        @SuppressWarnings("unchecked") Map<String, Object> p = (Map<String, Object>) ((List<?>) res.get("panels")).get(0);
        assertEquals(true, p.get("reused"));
        verify(repo, times(1)).insertPanel(anyMap());
    }

    @Test
    void unknownFieldRejectedBeforeInsert() {
        Map<String, Object> b = body(); b.put("bogus", 1);
        BizException e = assertThrows(BizException.class, () -> service.create(b, "alice"));
        assertTrue(e.getMessage().contains("INVALID_FACTOR_PANEL_REQUEST"));
        verify(repo, never()).insertPanel(anyMap());
    }

    @Test
    void tooLargeUniverseRejected() {
        when(guard.requireUniverse("US1")).thenReturn(m("universe_kind", "ALL_A_SHARE", "checksum", "uschk",
                "as_of_date", Date.valueOf("2026-12-25"), "code_count", 7000, "limitations_json", "[]", "status", "PUBLISHED"));
        BizException e = assertThrows(BizException.class, () -> service.create(body(), "alice"));
        assertTrue(e.getMessage().contains("FACTOR_PANEL_TOO_LARGE"));
    }
}
