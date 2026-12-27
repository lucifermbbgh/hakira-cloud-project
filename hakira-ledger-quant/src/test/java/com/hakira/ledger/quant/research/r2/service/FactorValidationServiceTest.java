package com.hakira.ledger.quant.research.r2.service;

import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.research.mapper.ResearchAuditRepository;
import com.hakira.ledger.quant.research.r2.mapper.R2Repository;
import com.hakira.ledger.quant.research.r2.support.R2Checksums;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class FactorValidationServiceTest extends SurefireWarmupBase {
    @Mock private R2Repository repo;
    @Mock private R2GuardService guard;
    @Mock private ResearchAuditRepository audit;
    @Mock private R2WriteGuard writeGuard;
    private FactorValidationService service;
    private Map<String, Object> saved;

    private static Map<String, Object> m(Object... kv) {
        Map<String, Object> x = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) x.put((String) kv[i], kv[i + 1]); return x;
    }

    @BeforeEach
    void setUp() {
        service = new FactorValidationService(repo, guard, audit, writeGuard);
        when(repo.findPanel("FP1")).thenReturn(m("panel_id", "FP1", "metric_code", "ROC20", "metric_version", "v1",
                "definition_hash", "hash1", "input_checksum", "pchk", "dataset_version_id", "DSV1",
                "universe_snapshot_id", "US1", "date_from", Date.valueOf("2026-01-05"), "date_to", Date.valueOf("2026-12-25"),
                "status", "SUCCESS"));
        when(guard.requireDataset("DSV1")).thenReturn(m("as_of_date", Date.valueOf("2026-12-25")));
        when(guard.requireUniverse("US1")).thenReturn(m("as_of_date", Date.valueOf("2026-12-25"),
                "universe_kind", "ALL_A_SHARE", "limitations_json", "[]"));
        when(guard.industryWindow(any(), any(), any())).thenReturn(new R2GuardService.WindowSnapshot(List.of(), List.of("L1")));
        doAnswer(inv -> ((Supplier<?>) inv.getArgument(2)).get()).when(writeGuard).withNaturalKeyLock(anyString(), anyString(), any());
        when(repo.findValidationByRequestId(anyString())).thenReturn(null);
        when(repo.findReusableValidation(anyString())).thenReturn(null);
        doAnswer(inv -> { saved = new LinkedHashMap<>(inv.getArgument(0)); return 1; }).when(repo).insertValidation(anyMap());
        when(repo.findValidation(anyString())).thenAnswer(inv -> saved);
        when(repo.validationHorizons(anyString())).thenReturn(List.of());
    }

    @Test
    void createUsesDefaultsAndFrozenSnapshotLimitations() {
        Map<String, Object> r = service.create(new LinkedHashMap<>(Map.of("panelId", "FP1")), "alice");
        assertEquals("REQUESTED", r.get("status"));
        assertEquals(List.of(1, 2, 3, 5, 10, 20), r.get("horizons"));
        assertEquals(5, r.get("quantileCount"));
        assertEquals(20, r.get("minObs"));
        assertEquals(20, r.get("minDates"));
        String expected = R2Checksums.factorValidationInput("FP1", "pchk", "ROC20", "v1", "hash1",
                LocalDate.of(2026, 1, 5), LocalDate.of(2026, 12, 25), List.of(1, 2, 3, 5, 10, 20), 5, 20, 20);
        assertEquals(expected, r.get("inputChecksum"));
        @SuppressWarnings("unchecked") List<String> limitations = (List<String>) r.get("limitations");
        assertTrue(limitations.contains("L1"));
        assertTrue(limitations.contains("FACTOR_VALIDATION_DESCRIPTIVE_ONLY"));
        assertEquals(List.of(), r.get("warnings"));
        verify(writeGuard).withNaturalKeyLock(eq("fv"), eq(expected), any());
        verify(audit).insertAudit(eq("QUANT_FACTOR_VALIDATION_REQUEST"), eq("alice"), eq("FACTOR_VALIDATION"), anyString(), anyString());
    }

    @Test
    void reproduceOfCreatesNewObjectEvenForSameChecksum() {
        Map<String, Object> r1 = service.create(new LinkedHashMap<>(Map.of("panelId", "FP1")), "alice");
        saved.put("status", "SUCCESS");
        String oldId = String.valueOf(r1.get("validationId"));
        Map<String, Object> body = new LinkedHashMap<>(); body.put("panelId", "FP1"); body.put("reproduceOf", oldId);
        Map<String, Object> r2 = service.create(body, "bob");
        assertNotEquals(oldId, r2.get("validationId"));
        assertEquals(oldId, r2.get("reproduceOf"));
        assertEquals(r1.get("inputChecksum"), r2.get("inputChecksum"));
        verify(repo, times(2)).insertValidation(anyMap());
    }

    @Test
    void invalidHorizonRejectedBeforeInsert() {
        BizException e = assertThrows(BizException.class, () -> service.create(
                new LinkedHashMap<>(Map.of("panelId", "FP1", "horizons", List.of(0))), "alice"));
        assertTrue(e.getMessage().contains("INVALID_HORIZONS"));
        verify(repo, never()).insertValidation(anyMap());
    }
}
