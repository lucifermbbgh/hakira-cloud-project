package com.hakira.ledger.quant.research.r2.service;

import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.research.mapper.ResearchAuditRepository;
import com.hakira.ledger.quant.research.mapper.ResearchFactorRepository;
import com.hakira.ledger.quant.research.r2.mapper.R2Repository;
import com.hakira.ledger.quant.research.r2.support.R2CanonicalJson;
import com.hakira.ledger.quant.research.r2.support.R2Checksums;
import com.hakira.ledger.quant.research.r2.support.R2WriteGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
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
class BacktestServiceTest extends SurefireWarmupBase {
    @Mock private R2Repository repo;
    @Mock private R2GuardService guard;
    @Mock private R2ReferenceService referenceService;
    @Mock private ResearchFactorRepository factorRepo;
    @Mock private ResearchAuditRepository audit;
    @Mock private R2WriteGuard writeGuard;
    private BacktestService service;
    private Map<String, Object> saved;
    private String strategyHash;

    private static Map<String, Object> m(Object... kv) {
        Map<String, Object> x = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) x.put((String) kv[i], kv[i + 1]); return x;
    }

    @BeforeEach
    void setUp() {
        service = new BacktestService(repo, guard, referenceService, factorRepo, audit, writeGuard);
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("schemaVersion", "strategy-spec-v1"); spec.put("strategyName", "S"); spec.put("description", null);
        spec.put("ruleType", "SCORE"); spec.put("logicOp", null); spec.put("topN", 1); spec.put("weighting", "EQUAL_WEIGHT");
        spec.put("executionPolicy", "NEXT_OPEN");
        spec.put("items", List.of(m("metricCode", "ROC20", "metricVersion", "v1", "direction", "HIGHER", "weight", "1")));
        spec.put("rebalance", m("frequency", "DAILY", "n", null));
        spec.put("exitPolicy", m("stopLossPct", null, "takeProfitPct", null, "maxHoldDays", null));
        strategyHash = R2CanonicalJson.sha256(spec);
        when(repo.findStrategy("SV1")).thenReturn(m("strategy_version_id", "SV1", "status", "ACTIVE",
                "definition_hash", strategyHash, "spec_json", R2CanonicalJson.canonical(spec)));
        when(guard.requireDataset("DSV1")).thenReturn(m("checksum", "dschk", "date_from", Date.valueOf("2025-01-02"), "as_of_date", Date.valueOf("2025-12-25")));
        when(guard.requireUniverse("US1")).thenReturn(m("checksum", "uschk", "as_of_date", Date.valueOf("2025-12-25"),
                "universe_kind", "ALL_A_SHARE", "limitations_json", "[]"));
        when(guard.industryWindow(any(), any(), any())).thenReturn(new R2GuardService.WindowSnapshot(List.of(), List.of("L1")));
        when(repo.isTradingDay(any())).thenReturn(true);
        when(repo.findPanel("FP1")).thenReturn(m("panel_id", "FP1", "metric_code", "ROC20", "metric_version", "v1",
                "definition_hash", "hash1", "dataset_version_id", "DSV1", "universe_snapshot_id", "US1",
                "date_from", Date.valueOf("2025-01-02"), "date_to", Date.valueOf("2025-12-25"), "status", "SUCCESS",
                "input_checksum", "pchk1"));
        when(factorRepo.findMetricVersion("ROC20", "v1")).thenReturn(m("definition_hash", "hash1"));
        when(referenceService.normalizeBenchmark(isNull(), eq(true))).thenReturn(m("benchmarkCode", "IDX-000300",
                "methodVersion", "INDEX_CLOSE_V1", "params", m("indexCode", "000300")));
        when(repo.universeItemExists("US1", "600000")).thenReturn(true);
        when(repo.closeOn("600000", LocalDate.of(2025, 1, 2))).thenReturn(new BigDecimal("10.00"));
        doAnswer(inv -> ((Supplier<?>) inv.getArgument(2)).get()).when(writeGuard).withNaturalKeyLock(anyString(), anyString(), any());
        when(repo.findBacktestByRequestId(anyString())).thenReturn(null);
        when(repo.findReusableBacktest(anyString())).thenReturn(null);
        doAnswer(inv -> { saved = new LinkedHashMap<>(inv.getArgument(0)); return 1; }).when(repo).insertBacktest(anyMap());
        when(repo.findBacktest(anyString())).thenAnswer(inv -> saved);
    }

    private Map<String, Object> body() {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("strategyVersionId", "SV1"); b.put("datasetVersionId", "DSV1"); b.put("universeSnapshotId", "US1");
        b.put("factorPanelIds", List.of("FP1")); b.put("startDate", "2025-01-02"); b.put("endDate", "2025-12-25");
        b.put("initialPortfolioState", m("cash", "1000000.00", "positions", List.of(m("code", "600000", "qty", 1000, "avgCost", "10.000000"))));
        b.put("participationRate", 0.10);
        b.put("feeModel", m("commissionRate", "0.00025", "commissionMin", "5.00", "stampDutyRate", "0.0005", "transferFeeRate", "0.00001"));
        b.put("requestId", "bt-req-1");
        return b;
    }

    @Test
    void validBacktestComputesCanonicalChecksumAndInitialEquity() {
        Map<String, Object> r = service.create(body(), "alice");
        assertEquals("REQUESTED", r.get("status"));
        assertEquals(false, r.get("reused"));
        assertEquals("1010000.00", String.valueOf(saved.get("initial_equity")));
        String expected = R2Checksums.backtestInput("SV1", strategyHash, "DSV1", "dschk", "US1", "uschk",
                List.of(R2Checksums.panelRef("FP1", "pchk1")), LocalDate.of(2025, 1, 2), LocalDate.of(2025, 12, 25),
                "IDX-000300", "INDEX_CLOSE_V1", "{\"indexCode\":\"000300\"}",
                "{\"cash\":\"1000000.00\",\"positions\":[{\"avgCost\":\"10.000000\",\"code\":\"600000\",\"qty\":1000}]}",
                "0.1", "{\"commissionMin\":\"5.00\",\"commissionRate\":\"0.000250\",\"lotSize\":100,\"model\":\"RESEARCH_FEE_V1\",\"stampDutyRate\":\"0.000500\",\"transferFeeRate\":\"0.000010\"}",
                "NEXT_OPEN", "MARKET", "DAY", "spark-backtest-v1");
        assertEquals(expected, saved.get("input_checksum"));
        assertEquals(expected, r.get("inputChecksum"));
        assertEquals(List.of("L1"), r.get("limitations"));
        assertEquals(List.of(), r.get("warnings"));
        verify(writeGuard).withNaturalKeyLock(eq("bt"), eq(expected), any());
        verify(audit).insertAudit(eq("QUANT_BACKTEST_REQUEST"), eq("alice"), eq("BACKTEST"), anyString(), anyString());
    }

    @Test
    void unknownTopLevelFieldRejected() {
        Map<String, Object> b = body(); b.put("bogus", true);
        BizException e = assertThrows(BizException.class, () -> service.create(b, "alice"));
        assertTrue(e.getMessage().contains("INVALID_BACKTEST_REQUEST"));
        verify(repo, never()).insertBacktest(anyMap());
    }

    @Test
    void duplicatePanelIdsRejected() {
        Map<String, Object> b = body(); b.put("factorPanelIds", List.of("FP1", "FP1"));
        BizException e = assertThrows(BizException.class, () -> service.create(b, "alice"));
        assertTrue(e.getMessage().contains("FACTOR_PANEL_SET_MISMATCH"));
        verify(repo, never()).insertBacktest(anyMap());
    }

    @Test
    void invalidParticipationRejected() {
        Map<String, Object> b = body(); b.put("participationRate", 1.5);
        BizException e = assertThrows(BizException.class, () -> service.create(b, "alice"));
        assertTrue(e.getMessage().contains("INVALID_PARTICIPATION_RATE"));
    }
}
