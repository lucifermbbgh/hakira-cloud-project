package com.hakira.ledger.quant.research.service;

import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.research.dto.FactorBatchRequest;
import com.hakira.ledger.quant.research.mapper.ResearchDatasetRepository;
import com.hakira.ledger.quant.research.mapper.ResearchFactorRepository;
import com.hakira.ledger.quant.research.mapper.ResearchUniverseRepository;
import com.hakira.ledger.quant.research.support.FactorDefinitionHash;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class FactorBatchServiceTest extends SurefireWarmupBase {
    @Mock private ResearchFactorRepository factorRepo;
    @Mock private ResearchUniverseRepository universeRepo;
    @Mock private ResearchDatasetRepository datasetRepo;
    @Mock private FactorBatchWriter writer;
    private FactorBatchService service;
    private Map<String, Object> metric;
    private Map<String, Object> version;

    @BeforeEach
    void setUp() {
        service = new FactorBatchService(factorRepo, universeRepo, datasetRepo, writer);
        metric = new LinkedHashMap<>();
        metric.put("metric_code", "MA20"); metric.put("version", "v1"); metric.put("metric_name", "20日均线");
        metric.put("category", "趋势"); metric.put("unit", "CNY"); metric.put("direction", "HIGHER");
        metric.put("formula", "avg(close,20)"); metric.put("window_days", 20); metric.put("min_history_bars", 20);
        metric.put("data_source", "MARKET_DAILY_BAR"); metric.put("dependencies_json", "[\"market_daily_bar.close\"]");
        metric.put("description", "20日均线"); metric.put("status", "ACTIVE");
        String h = FactorDefinitionHash.hash(metric);
        metric.put("definition_hash", h);
        version = new LinkedHashMap<>(metric); version.put("definition_hash", h); version.put("created_by", "seed");
    }

    private Map<String, Object> dataset() {
        Map<String, Object> ds = new LinkedHashMap<>();
        ds.put("dataset_version_id", "DSV1"); ds.put("status", "PUBLISHED"); ds.put("quality_status", "PASS");
        ds.put("as_of_date", java.sql.Date.valueOf("2026-12-25")); ds.put("date_from", java.sql.Date.valueOf("2026-01-05"));
        ds.put("checksum", "dschk");
        return ds;
    }

    private void stubBase(List<Map<String, Object>> bars) {
        Map<String, Object> u = new LinkedHashMap<>();
        u.put("universe_snapshot_id", "US1"); u.put("universe_kind", "ALL_A_SHARE");
        u.put("as_of_date", java.sql.Date.valueOf("2026-12-25")); u.put("dataset_version_id", "DSV1");
        u.put("checksum", "uschk"); u.put("code_count", 1); u.put("status", "PUBLISHED");
        when(universeRepo.findById("US1")).thenReturn(u);
        when(universeRepo.itemCodes("US1")).thenReturn(List.of("600276"));
        when(datasetRepo.findVersion("DSV1")).thenReturn(dataset());
        when(factorRepo.findMetric("MA20")).thenReturn(metric);
        when(factorRepo.findMetricVersion("MA20", "v1")).thenReturn(version);
        when(factorRepo.barsForCodes(anyList(), any(), any())).thenReturn(bars);
        when(factorRepo.findReusableBatch(anyString(), anyString(), anyString(), any(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(null);
        when(writer.writeSuccessIfAbsent(anyMap(), anyList(), eq("alice"))).thenAnswer(inv -> {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("row", inv.getArgument(0)); out.put("reused", false); return out;
        });
    }

    private static List<Map<String, Object>> bars(int count) {
        List<Map<String, Object>> bars = new ArrayList<>();
        LocalDate start = LocalDate.of(2026, 12, 25).minusDays(count - 1);
        for (int i = 0; i < count; i++) {
            Map<String, Object> b = new LinkedHashMap<>();
            b.put("code", "600276"); b.put("trade_date", start.plusDays(i));
            b.put("close", BigDecimal.valueOf(10 + i)); b.put("amount", BigDecimal.valueOf(1000));
            bars.add(b);
        }
        return bars;
    }

    private FactorBatchRequest req() {
        FactorBatchRequest r = new FactorBatchRequest(); r.setUniverseSnapshotId("US1"); r.setMetricCodes(List.of("MA20")); return r;
    }

    @Test
    void createsOkValueGridForFrozenUniverse() {
        stubBase(bars(25));
        Map<String, Object> out = service.createBatches(req(), "alice");
        List<Map<String, Object>> batches = (List<Map<String, Object>>) out.get("batches");
        assertEquals(1, batches.size());
        Map<String, Object> b = batches.get(0);
        assertEquals("SUCCESS", b.get("status")); assertEquals("MA20", b.get("metricCode"));
        assertEquals(1, b.get("universeSize")); assertEquals(1, b.get("valueCount")); assertEquals(0, b.get("missingCount"));
        assertEquals(0, ((BigDecimal) b.get("coverageRatio")).compareTo(BigDecimal.ONE)); assertEquals(Boolean.FALSE, b.get("reused"));
        ArgumentCaptor<Map<String, Object>> rowCap = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<List<Map<String, Object>>> valCap = ArgumentCaptor.forClass(List.class);
        verify(writer).writeSuccessIfAbsent(rowCap.capture(), valCap.capture(), eq("alice"));
        Map<String, Object> row = rowCap.getValue();
        assertEquals("quant-factor-v1", row.get("engine_version")); assertEquals("SUCCESS", row.get("status"));
        assertEquals(64, String.valueOf(row.get("input_checksum")).length());
        assertEquals(64, String.valueOf(row.get("definition_hash")).length());
        List<Map<String, Object>> values = valCap.getValue();
        assertEquals(1, values.size()); assertEquals("OK", values.get(0).get("valueStatus"));
        assertEquals(0, ((BigDecimal) values.get(0).get("value")).compareTo(new BigDecimal("24.500000")));
        assertEquals("24.500000", ((BigDecimal) values.get(0).get("value")).toPlainString());
        verify(factorRepo, never()).insertBatch(any());
    }

    @Test
    void missingHistoryYieldsMissingRowWithoutZeroFill() {
        stubBase(bars(5));
        Map<String, Object> out = service.createBatches(req(), "alice");
        Map<String, Object> b = ((List<Map<String, Object>>) out.get("batches")).get(0);
        assertEquals("SUCCESS", b.get("status")); assertEquals(0, b.get("valueCount")); assertEquals(1, b.get("missingCount"));
        ArgumentCaptor<List<Map<String, Object>>> valCap = ArgumentCaptor.forClass(List.class);
        verify(writer).writeSuccessIfAbsent(anyMap(), valCap.capture(), eq("alice"));
        Map<String, Object> v = valCap.getValue().get(0);
        assertEquals("MISSING", v.get("valueStatus")); assertEquals("INSUFFICIENT_HISTORY", v.get("reasonCode")); assertNull(v.get("value"));
    }

    @Test
    void reusesExistingSuccessBatchWithoutCallingWriter() {
        stubBase(List.of());
        Map<String, Object> existing = new LinkedHashMap<>();
        existing.put("batch_id", "FB-OLD"); existing.put("metric_code", "MA20"); existing.put("metric_version", "v1");
        existing.put("definition_hash", metric.get("definition_hash")); existing.put("trade_date", java.sql.Date.valueOf("2026-12-25"));
        existing.put("dataset_version_id", "DSV1"); existing.put("universe_snapshot_id", "US1");
        existing.put("engine_version", "quant-factor-v1"); existing.put("input_checksum", "x");
        existing.put("universe_size", 1); existing.put("value_count", 1); existing.put("missing_count", 0);
        existing.put("invalid_count", 0); existing.put("anomaly_count", 0); existing.put("coverage_ratio", BigDecimal.ONE);
        existing.put("status", "SUCCESS"); existing.put("created_at", java.sql.Timestamp.valueOf("2026-12-25 18:00:00"));
        when(factorRepo.findReusableBatch(anyString(), anyString(), anyString(), any(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(existing);
        Map<String, Object> out = service.createBatches(req(), "alice");
        Map<String, Object> b = ((List<Map<String, Object>>) out.get("batches")).get(0);
        assertEquals("FB-OLD", b.get("batchId")); assertEquals(Boolean.TRUE, b.get("reused"));
        verify(writer, never()).writeSuccessIfAbsent(anyMap(), anyList(), anyString());
    }

    @Test
    void rejectsEmptyUniverseAndTooLargeAndUnknownMetric() {
        when(universeRepo.findById("US0")).thenReturn(null);
        FactorBatchRequest r0 = new FactorBatchRequest(); r0.setUniverseSnapshotId("US0");
        BizException e0 = assertThrows(BizException.class, () -> service.createBatches(r0, "alice"));
        assertTrue(e0.getMessage().contains("UNIVERSE_SNAPSHOT_NOT_FOUND"));

        stubBase(List.of());
        when(universeRepo.itemCodes("US1")).thenReturn(List.of());
        BizException e1 = assertThrows(BizException.class, () -> service.createBatches(req(), "alice"));
        assertTrue(e1.getMessage().contains("EMPTY_UNIVERSE"));
    }
}
