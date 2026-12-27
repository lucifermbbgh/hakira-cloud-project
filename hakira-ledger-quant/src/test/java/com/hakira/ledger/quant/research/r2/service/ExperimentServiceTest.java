package com.hakira.ledger.quant.research.r2.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.research.mapper.ResearchAuditRepository;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ExperimentServiceTest extends SurefireWarmupBase {
    @Mock private R2Repository repo;
    @Mock private R2GuardService guard;
    @Mock private R2ReferenceService referenceService;
    @Mock private ResearchAuditRepository audit;
    @Mock private R2WriteGuard writeGuard;
    private ExperimentService service;
    private Map<String, Object> saved;

    private static Map<String, Object> m(Object... kv) {
        Map<String, Object> x = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) x.put((String) kv[i], kv[i + 1]); return x;
    }

    @BeforeEach
    void setUp() {
        service = new ExperimentService(repo, guard, referenceService, audit, writeGuard);
        when(guard.requireDataset("DSV1")).thenReturn(m("as_of_date", Date.valueOf("2026-12-25")));
        when(guard.requireUniverse("US1")).thenReturn(m("as_of_date", Date.valueOf("2026-12-25"),
                "universe_kind", "ALL_A_SHARE", "limitations_json", "[]"));
        when(repo.findStrategy("SV1")).thenReturn(m("status", "ACTIVE"));
        when(referenceService.normalizeBenchmark(isNull(), eq(false))).thenReturn(null);
        when(guard.experimentSnapshot(any(), any(), any())).thenReturn(new R2GuardService.WindowSnapshot(List.of(), List.of("L1")));
        doAnswer(inv -> ((Supplier<?>) inv.getArgument(2)).get()).when(writeGuard).withNaturalKeyLock(anyString(), anyString(), any());
        when(repo.findExperimentByRequestId(anyString())).thenReturn(null);
        when(repo.findExperimentByDefinitionHash(anyString())).thenReturn(null);
        when(repo.findExperimentByGroupAndHash(anyString(), anyString())).thenReturn(null);
        doAnswer(inv -> { saved = new LinkedHashMap<>(inv.getArgument(0)); return 1; }).when(repo).insertExperiment(anyMap());
        when(repo.findExperiment(anyString())).thenAnswer(inv -> saved);
        when(repo.countExperimentDecisions(anyString())).thenReturn(0L);
    }

    private Map<String, Object> body() {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("title", "T1"); b.put("hypothesis", "H1"); b.put("falsificationCondition", "F1");
        b.put("windowStartDate", "2027-01-05"); b.put("windowEndDate", "2027-06-30");
        b.put("datasetVersionId", "DSV1"); b.put("universeSnapshotId", "US1"); b.put("strategyVersionId", "SV1");
        b.put("primaryMetric", "EXCESS_RETURN"); b.put("successCriteria", m("operator", ">=", "threshold", 0));
        b.put("minSamples", 30); b.put("sampleUnit", "DECISION_CYCLE");
        return b;
    }

    @Test
    void registersImmutableExperimentWithCanonicalSpec() throws Exception {
        Map<String, Object> r = service.create(body(), "alice");
        assertEquals("REGISTERED", r.get("status"));
        assertEquals(false, r.get("reused"));
        @SuppressWarnings("unchecked") Map<String, Object> spec = new ObjectMapper().readValue(String.valueOf(saved.get("spec_json")), Map.class);
        assertEquals(saved.get("definition_hash"), R2CanonicalJson.sha256(spec));
        assertEquals("r2-experiment-v1", spec.get("schemaVersion"));
        assertEquals("2027-01-05", ((Map<?, ?>) spec.get("window")).get("startDate"));
        assertEquals("0", ((Map<?, ?>) spec.get("successCriteria")).get("threshold"));
        assertEquals(true, ((Map<?, ?>) spec.get("exclusionRules")).get("excludeBackfill"));
        assertEquals("L1", ((List<?>) r.get("limitations")).get(0));
        assertTrue(((List<?>) r.get("warnings")).isEmpty());
        verify(audit).insertAudit(eq("QUANT_EXPERIMENT_REGISTER"), eq("alice"), eq("EXPERIMENT"), anyString(), anyString());
        verify(writeGuard).withNaturalKeyLock(eq("ex"), eq(String.valueOf(saved.get("definition_hash"))), any());
    }

    @Test
    void minSamplesFloorRejectedAndRecommendedWarns() {
        Map<String, Object> b = body(); b.put("minSamples", 19);
        BizException e = assertThrows(BizException.class, () -> service.create(b, "alice"));
        assertTrue(e.getMessage().contains("MIN_SAMPLES_BELOW_FLOOR"));
        verify(repo, never()).insertExperiment(anyMap());

        Map<String, Object> b2 = body(); b2.put("minSamples", 20);
        Map<String, Object> r = service.create(b2, "alice");
        assertTrue(((List<?>) r.get("warnings")).stream().anyMatch(o -> "MIN_SAMPLES_BELOW_RECOMMENDED".equals(((Map<?, ?>) o).get("code"))));
    }

    @Test
    void unknownExclusionRuleRejected() {
        Map<String, Object> b = body(); b.put("exclusionRules", m("bogus", true));
        BizException e = assertThrows(BizException.class, () -> service.create(b, "alice"));
        assertTrue(e.getMessage().contains("UNSUPPORTED_EXCLUSION_RULE:bogus"));
        verify(repo, never()).insertExperiment(anyMap());
    }

    @Test
    void newVersionKeepsGroupAndIncrementsVersion() {
        Map<String, Object> old = service.create(body(), "alice");
        String oldId = String.valueOf(old.get("experimentId"));
        Map<String, Object> b2 = body(); b2.put("title", "T2");
        when(repo.maxExperimentVersion(anyString())).thenReturn(1);
        Map<String, Object> v2 = service.newVersion(oldId, b2, "bob");
        assertEquals(2, v2.get("versionNo"));
        assertEquals(oldId, v2.get("experimentGroupId"));
        assertEquals(oldId, v2.get("previousExperimentId"));
        assertNotEquals(oldId, v2.get("experimentId"));
        verify(audit).insertAudit(eq("QUANT_EXPERIMENT_NEW_VERSION"), eq("bob"), eq("EXPERIMENT"), anyString(), anyString());

        String newHash = String.valueOf(v2.get("definitionHash"));
        when(repo.findExperimentByGroupAndHash(anyString(), eq(newHash))).thenReturn(saved);
        BizException e = assertThrows(BizException.class, () -> service.newVersion(oldId, b2, "bob"));
        assertTrue(e.getMessage().contains("IDENTICAL_EXPERIMENT_DEFINITION"));
        verify(repo, times(2)).insertExperiment(anyMap());
    }
}
