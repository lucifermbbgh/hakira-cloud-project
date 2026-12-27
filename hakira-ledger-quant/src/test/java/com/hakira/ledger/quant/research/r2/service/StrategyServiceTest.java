package com.hakira.ledger.quant.research.r2.service;

import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.research.mapper.ResearchAuditRepository;
import com.hakira.ledger.quant.research.mapper.ResearchFactorRepository;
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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StrategyServiceTest extends SurefireWarmupBase {
    @Mock private R2Repository repo;
    @Mock private ResearchFactorRepository factorRepo;
    @Mock private ResearchAuditRepository audit;
    @Mock private R2WriteGuard writeGuard;
    private StrategyService service;
    private Map<String, Object> saved;

    private static Map<String, Object> m(Object... kv) {
        Map<String, Object> x = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) x.put((String) kv[i], kv[i + 1]); return x;
    }

    @BeforeEach
    void setUp() {
        service = new StrategyService(repo, factorRepo, audit, writeGuard);
        when(factorRepo.findMetricVersion("ROC20", "v1")).thenReturn(m("definition_hash", "hash1", "direction", "HIGHER", "metric_name", "ROC20Name"));
        doAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get()).when(writeGuard).inTransaction(any());
        when(repo.findStrategyByHash(anyString())).thenReturn(null);
        doAnswer(inv -> { saved = new LinkedHashMap<>(inv.getArgument(0)); return 1; }).when(repo).insertStrategy(anyMap());
        when(repo.findStrategy(anyString())).thenAnswer(inv -> saved);
    }

    private Map<String, Object> scoreBody() {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("strategyName", "S1"); b.put("ruleType", "SCORE"); b.put("topN", 2); b.put("weighting", "EQUAL_WEIGHT");
        b.put("items", List.of(m("metricCode", "ROC20", "metricVersion", "v1", "weight", 1)));
        b.put("rebalance", m("frequency", "EVERY_N_DAYS", "n", 3));
        b.put("exitPolicy", m("stopLossPct", 0.05));
        return b;
    }

    @Test
    void createsCanonicalSpecAndDefinitionHash() throws Exception {
        Map<String, Object> r = service.create(scoreBody(), "alice");
        assertEquals(false, r.get("reused"));
        assertEquals("ACTIVE", r.get("status"));
        assertEquals(1, r.get("versionNo"));
        String specJson = String.valueOf(saved.get("spec_json"));
        @SuppressWarnings("unchecked") Map<String, Object> spec = new com.fasterxml.jackson.databind.ObjectMapper().readValue(specJson, Map.class);
        assertEquals(saved.get("definition_hash"), R2CanonicalJson.sha256(spec));
        @SuppressWarnings("unchecked") Map<String, Object> item = (Map<String, Object>) ((List<?>) spec.get("items")).get(0);
        assertEquals("HIGHER", item.get("direction"));
        assertEquals("1", item.get("weight"));
        assertEquals("NEXT_OPEN", spec.get("executionPolicy"));
        @SuppressWarnings("unchecked") Map<String, Object> ex = (Map<String, Object>) spec.get("exitPolicy");
        assertEquals("0.05", ex.get("stopLossPct"));
        verify(audit).insertAudit(eq("QUANT_STRATEGY_CREATE"), eq("alice"), eq("STRATEGY_VERSION"), anyString(), anyString());
    }

    @Test
    void sameDefinitionIsReusedWithoutSecondInsert() {
        Map<String, Object> r1 = service.create(scoreBody(), "alice");
        when(repo.findStrategyByHash(anyString())).thenReturn(saved);
        Map<String, Object> r2 = service.create(scoreBody(), "alice");
        assertEquals(true, r2.get("reused"));
        assertEquals(r1.get("definitionHash"), r2.get("definitionHash"));
        verify(repo, times(1)).insertStrategy(anyMap());
    }

    @Test
    void triggerWithScoreProportionalRejected() {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("strategyName", "T1"); b.put("ruleType", "TRIGGER"); b.put("topN", 2); b.put("weighting", "SCORE_PROPORTIONAL");
        BizException e = assertThrows(BizException.class, () -> service.create(b, "alice"));
        assertTrue(e.getMessage().contains("INVALID_WEIGHTING"));
    }
}
