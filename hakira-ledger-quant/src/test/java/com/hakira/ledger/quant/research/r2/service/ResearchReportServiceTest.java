package com.hakira.ledger.quant.research.r2.service;

import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.research.mapper.ResearchAuditRepository;
import com.hakira.ledger.quant.research.mapper.ResearchDatasetRepository;
import com.hakira.ledger.quant.research.r2.mapper.R2Repository;
import com.hakira.ledger.quant.research.r2.support.R2CanonicalJson;
import com.hakira.ledger.quant.research.r2.support.R2WriteGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.sql.Date;
import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ResearchReportServiceTest extends SurefireWarmupBase {
    @Mock private R2Repository repo;
    @Mock private ResearchDatasetRepository datasetRepo;
    @Mock private ResearchAuditRepository audit;
    @Mock private R2WriteGuard writeGuard;
    private ResearchReportService service;
    private final AtomicReference<Map<String, Object>> storedRef = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        service = new ResearchReportService(repo, datasetRepo, audit, writeGuard);
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("experiment_id", "EXP-1"); e.put("experiment_group_id", "EXP-1"); e.put("version_no", 1);
        e.put("status", "REGISTERED"); e.put("schema_version", "r2-experiment-v1"); e.put("title", "T1");
        e.put("hypothesis", "H1"); e.put("falsification_condition", "F1"); e.put("primary_metric", "EXCESS_RETURN");
        e.put("success_criteria_json", "{\"operator\":\">=\",\"threshold\":\"0\"}"); e.put("min_samples", 30);
        e.put("sample_unit", "DECISION_CYCLE"); e.put("window_start_date", Date.valueOf("2027-01-05"));
        e.put("window_end_date", Date.valueOf("2027-06-30")); e.put("dataset_version_id", "DSV1");
        e.put("universe_snapshot_id", "US1"); e.put("strategy_version_id", "SV1");
        e.put("warnings_json", "[{\"code\":\"INDUSTRY_SNAPSHOT_NON_OFFICIAL\"}]");
        e.put("limitations_json", "[\"SURVIVORSHIP_BIAS_RISK\"]");
        e.put("spec_json", "{\"exclusionRules\":{},\"stoppingRules\":{},\"autoConfirmAllowed\":false}");
        e.put("definition_hash", "defhash"); e.put("registered_by", "alice");
        e.put("registered_at", Timestamp.valueOf("2026-12-27 10:00:00"));
        when(repo.findExperiment("EXP-1")).thenReturn(e);
        Map<String, Object> ds = new LinkedHashMap<>(); ds.put("as_of_date", Date.valueOf("2026-12-25"));
        when(datasetRepo.findVersion("DSV1")).thenReturn(ds);
        when(repo.findReportByRefHash(anyString(), anyString(), anyString())).thenAnswer(inv -> storedRef.get());
        doAnswer(inv -> { storedRef.set(inv.getArgument(0)); return 1; }).when(repo).insertReport(anyMap());
        when(repo.findReport(anyString())).thenAnswer(inv -> storedRef.get());
        doAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get()).when(writeGuard).inTransaction(any());
    }

    private Map<String, Object> body() { return new LinkedHashMap<>(Map.of("reportType", "EXPERIMENT_REGISTRATION", "refId", "EXP-1")); }

    @Test
    void reportIsDescriptiveOnlyAndIdempotentByHash() {
        Map<String, Object> r1 = service.create(body(), "alice");
        assertEquals(false, r1.get("reused"));
        @SuppressWarnings("unchecked") Map<String, Object> payload = (Map<String, Object>) r1.get("payload");
        @SuppressWarnings("unchecked") Map<String, Object> conclusion = (Map<String, Object>) payload.get("conclusion");
        assertEquals("DESCRIPTIVE_ONLY", conclusion.get("level"));
        assertEquals(null, conclusion.get("verdict"));
        assertEquals("NOT_EVALUATED", payload.get("evaluationStatus"));
        @SuppressWarnings("unchecked") List<Map<String, Object>> warnings = (List<Map<String, Object>>) payload.get("warnings");
        assertTrue(warnings.stream().anyMatch(w -> "INDUSTRY_SNAPSHOT_NON_OFFICIAL".equals(w.get("code"))));
        @SuppressWarnings("unchecked") List<String> limits = (List<String>) payload.get("limitations");
        assertTrue(limits.contains("SURVIVORSHIP_BIAS_RISK"));
        String canonical = R2CanonicalJson.canonical(payload);
        String md = String.valueOf(r1.get("markdown"));
        assertFalse(canonical.contains("验证通过"));
        assertFalse(canonical.contains("策略有效"));
        assertFalse(md.contains("验证通过"));
        assertFalse(md.contains("策略有效"));
        assertTrue(md.contains("DESCRIPTIVE_ONLY"));

        Map<String, Object> r2 = service.create(body(), "alice");
        assertEquals(true, r2.get("reused"));
        assertEquals(r1.get("reportHash"), r2.get("reportHash"));
        verify(repo, times(1)).insertReport(anyMap());
    }

    @Test
    void missingRefRejected() {
        when(repo.findExperiment("NOPE")).thenReturn(null);
        BizException e = assertThrows(BizException.class, () -> service.create(
                new LinkedHashMap<>(Map.of("reportType", "EXPERIMENT_REGISTRATION", "refId", "NOPE")), "alice"));
        assertTrue(e.getMessage().contains("REPORT_REF_NOT_FOUND"), String.valueOf(e.getMessage()));
    }
}
