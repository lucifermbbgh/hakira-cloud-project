package com.hakira.ledger.quant.research.r2.service;

import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.research.mapper.ResearchDatasetRepository;
import com.hakira.ledger.quant.research.mapper.ResearchUniverseRepository;
import com.hakira.ledger.quant.research.r2.mapper.R2Repository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class R2GuardServiceTest extends SurefireWarmupBase {
    @Mock private ResearchDatasetRepository datasetRepo;
    @Mock private ResearchUniverseRepository universeRepo;
    @Mock private R2Repository repo;
    private R2GuardService guard;

    private static Map<String, Object> m(Object... kv) {
        Map<String, Object> x = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) x.put((String) kv[i], kv[i + 1]); return x;
    }

    @Test
    void allASharePassesAndInheritsLimitations() {
        guard = new R2GuardService(datasetRepo, universeRepo, repo);
        Map<String, Object> u = m("universe_kind", "ALL_A_SHARE", "limitations_json", "[\"SURVIVORSHIP_BIAS_RISK\",\"UNIVERSE_FROZEN_AT_ASOF\"]");
        R2GuardService.WindowSnapshot s = guard.industryWindow(u, LocalDate.of(2026, 1, 5), LocalDate.of(2026, 12, 25));
        assertTrue(s.warnings().isEmpty());
        assertTrue(s.limitations().contains("SURVIVORSHIP_BIAS_RISK"));
        verifyNoInteractions(repo);
    }

    @Test
    void industrySnapshotMustBeEffectiveAtWindowStart() {
        guard = new R2GuardService(datasetRepo, universeRepo, repo);
        Map<String, Object> u = m("universe_kind", "INDUSTRY", "industry_snapshot_id", "IND1", "limitations_json", "[]");
        when(repo.findIndustrySnapshot("IND1")).thenReturn(m("snapshot_id", "IND1", "standard_code", "SW21",
                "as_of_date", Date.valueOf("2026-02-01"), "authority", "LICENSED_OFFICIAL", "is_official", 1, "status", "PUBLISHED"));
        BizException e = assertThrows(BizException.class, () -> guard.industryWindow(u, LocalDate.of(2026, 1, 5), LocalDate.of(2026, 12, 25)));
        assertTrue(e.getMessage().contains("INDUSTRY_SNAPSHOT_NOT_EFFECTIVE_AT_WINDOW_START"));
    }

    @Test
    void laterPublishedSnapshotInWindowRejected() {
        guard = new R2GuardService(datasetRepo, universeRepo, repo);
        Map<String, Object> u = m("universe_kind", "INDUSTRY", "industry_snapshot_id", "IND1", "limitations_json", "[]");
        when(repo.findIndustrySnapshot("IND1")).thenReturn(m("snapshot_id", "IND1", "standard_code", "SW21",
                "as_of_date", Date.valueOf("2025-12-31"), "authority", "LICENSED_OFFICIAL", "is_official", 1, "status", "PUBLISHED"));
        when(repo.existsLaterIndustrySnapshot("SW21", LocalDate.of(2025, 12, 31), LocalDate.of(2026, 12, 25))).thenReturn(true);
        BizException e = assertThrows(BizException.class, () -> guard.industryWindow(u, LocalDate.of(2026, 1, 5), LocalDate.of(2026, 12, 25)));
        assertTrue(e.getMessage().contains("INDUSTRY_SNAPSHOT_CHANGES_IN_WINDOW"));
    }

    @Test
    void nonOfficialAndCapturedAfterAsofAreReportedAsWarnings() {
        guard = new R2GuardService(datasetRepo, universeRepo, repo);
        Map<String, Object> u = m("universe_kind", "INDUSTRY", "industry_snapshot_id", "IND1", "limitations_json", "[\"X\"]");
        when(repo.findIndustrySnapshot("IND1")).thenReturn(m("snapshot_id", "IND1", "standard_code", "SW21",
                "as_of_date", Date.valueOf("2025-12-31"), "authority", "MANUAL_SEED", "is_official", 0,
                "captured_at", Timestamp.valueOf("2026-02-01 10:00:00"), "status", "PUBLISHED"));
        R2GuardService.WindowSnapshot s = guard.industryWindow(u, LocalDate.of(2026, 1, 5), LocalDate.of(2026, 12, 25));
        assertEquals(2, s.warnings().size());
        assertEquals("INDUSTRY_SNAPSHOT_NON_OFFICIAL", s.warnings().get(0).get("code"));
        assertEquals("INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF", s.warnings().get(1).get("code"));
        assertNotNull(s.warnings().get(1).get("capturedAt"));
        assertTrue(s.limitations().contains("INDUSTRY_SNAPSHOT_NON_OFFICIAL"));
    }

    @Test
    void experimentSnapshotCopiesFrozenBacktestWarnings() {
        guard = new R2GuardService(datasetRepo, universeRepo, repo);
        Map<String, Object> bt = m("warnings_json", "[{\"code\":\"W1\"}]", "limitations_json", "[\"L1\"]");
        R2GuardService.WindowSnapshot s = guard.experimentSnapshot(m("universe_kind", "ALL_A_SHARE"),
                LocalDate.of(2027, 1, 5), bt);
        assertEquals(1, s.warnings().size()); assertEquals("W1", s.warnings().get(0).get("code"));
        assertEquals(List.of("L1"), s.limitations());
        verifyNoInteractions(repo);
    }
}
