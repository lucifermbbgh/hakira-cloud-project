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
class FactorCorrelationServiceTest extends SurefireWarmupBase {
    @Mock private R2Repository repo;
    @Mock private ResearchAuditRepository audit;
    @Mock private R2WriteGuard writeGuard;
    private FactorCorrelationService service;
    private Map<String, Object> saved;

    private static Map<String, Object> m(Object... kv) {
        Map<String, Object> x = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) x.put((String) kv[i], kv[i + 1]); return x;
    }

    private Map<String, Object> panel(String id, String code, String ver, String hash, String chk, String from) {
        return m("panel_id", id, "metric_code", code, "metric_version", ver, "definition_hash", hash,
                "input_checksum", chk, "dataset_version_id", "DSV1", "universe_snapshot_id", "US1",
                "date_from", Date.valueOf(from), "date_to", Date.valueOf("2026-12-25"), "status", "SUCCESS",
                "warnings_json", "[{\"code\":\"W1\"},{\"code\":\"W2\"}]", "limitations_json", "[\"L1\"]");
    }

    @BeforeEach
    void setUp() {
        service = new FactorCorrelationService(repo, audit, writeGuard);
        when(repo.findPanel("FP1")).thenReturn(panel("FP1", "ROC20", "v1", "h1", "achk", "2026-01-05"));
        when(repo.findPanel("FP2")).thenReturn(panel("FP2", "MOM20", "v1", "h2", "bchk", "2026-02-01"));
        doAnswer(inv -> ((Supplier<?>) inv.getArgument(2)).get()).when(writeGuard).withNaturalKeyLock(anyString(), anyString(), any());
        when(repo.findCorrelationByRequestId(anyString())).thenReturn(null);
        when(repo.findReusableCorrelation(anyString())).thenReturn(null);
        doAnswer(inv -> { saved = new LinkedHashMap<>(inv.getArgument(0)); return 1; }).when(repo).insertCorrelation(anyMap());
        when(repo.findCorrelation(anyString())).thenAnswer(inv -> saved);
    }

    @Test
    void createIntersectsDatesMergesWarningsAndChecksum() {
        Map<String, Object> body = new LinkedHashMap<>(); body.put("panelAId", "FP1"); body.put("panelBId", "FP2");
        Map<String, Object> r = service.create(body, "alice");
        assertEquals("REQUESTED", r.get("status"));
        assertEquals("2026-02-01", r.get("dateFrom"));
        assertEquals("2026-12-25", r.get("dateTo"));
        assertEquals("SPEARMAN", r.get("method"));
        String expected = R2Checksums.factorCorrelationInput("FP1", "achk", "FP2", "bchk",
                LocalDate.of(2026, 2, 1), LocalDate.of(2026, 12, 25), "SPEARMAN", 20, 20);
        assertEquals(expected, r.get("inputChecksum"));
        assertEquals(2, ((List<?>) r.get("warnings")).size());
        assertEquals(List.of("L1"), r.get("limitations"));
        verify(writeGuard).withNaturalKeyLock(eq("fc"), eq(expected), any());
        verify(audit).insertAudit(eq("QUANT_FACTOR_CORRELATION_REQUEST"), eq("alice"), eq("FACTOR_CORRELATION"), anyString(), anyString());
    }

    @Test
    void panelDatasetMismatchRejected() {
        Map<String, Object> p2 = panel("FP2", "MOM20", "v1", "h2", "bchk", "2026-02-01");
        p2.put("dataset_version_id", "DSV-OTHER");
        when(repo.findPanel("FP2")).thenReturn(p2);
        Map<String, Object> body = new LinkedHashMap<>(); body.put("panelAId", "FP1"); body.put("panelBId", "FP2");
        BizException e = assertThrows(BizException.class, () -> service.create(body, "alice"));
        assertTrue(e.getMessage().contains("FACTOR_CORRELATION_PANEL_MISMATCH"));
    }
}
