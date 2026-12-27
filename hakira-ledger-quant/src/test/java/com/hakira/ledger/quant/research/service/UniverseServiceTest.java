package com.hakira.ledger.quant.research.service;

import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.research.dto.UniverseCreateRequest;
import com.hakira.ledger.quant.research.mapper.ResearchDatasetRepository;
import com.hakira.ledger.quant.research.mapper.ResearchIndustryRepository;
import com.hakira.ledger.quant.research.mapper.ResearchUniverseRepository;
import com.hakira.ledger.quant.research.support.IndustryTreeBuilder;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DuplicateKeyException;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class UniverseServiceTest extends SurefireWarmupBase {
    @Mock private ResearchUniverseRepository repo;
    @Mock private ResearchDatasetRepository datasetRepo;
    @Mock private ResearchIndustryRepository industryRepo;
    @Mock private IndustryService industryService;
    @Mock private UniverseWriter writer;
    @InjectMocks private UniverseService service;

    private Map<String, Object> dataset() {
        Map<String, Object> ds = new LinkedHashMap<>();
        ds.put("dataset_version_id", "DSV1"); ds.put("status", "PUBLISHED"); ds.put("quality_status", "PASS");
        ds.put("as_of_date", java.sql.Date.valueOf("2026-12-25")); ds.put("date_from", java.sql.Date.valueOf("2026-01-05"));
        ds.put("checksum", "dschk"); ds.put("as_of_time", java.sql.Timestamp.valueOf("2026-12-25 18:00:00"));
        return ds;
    }

    private void stubAllMarket() {
        when(datasetRepo.findVersion("DSV1")).thenReturn(dataset());
        when(repo.allInstruments()).thenReturn(List.of(
                Map.of("code", "A", "name", "甲", "market", "SSE", "board", "主板", "asset_type", "STOCK"),
                Map.of("code", "B", "name", "乙", "market", "SZSE", "board", "创业板", "asset_type", "STOCK")));
        when(repo.barsForDate(LocalDate.of(2026, 12, 25))).thenReturn(List.of(Map.of("code", "A", "trade_status", "NORMAL")));
    }

    private UniverseCreateRequest req() {
        UniverseCreateRequest r = new UniverseCreateRequest();
        r.setUniverseKind("ALL_A_SHARE"); r.setAsOfDate("2026-12-25"); r.setDatasetVersionId("DSV1");
        return r;
    }

    private Map<String, Object> existingRow() {
        Map<String, Object> existing = new LinkedHashMap<>();
        existing.put("universe_snapshot_id", "US-OLD"); existing.put("universe_kind", "ALL_A_SHARE");
        existing.put("as_of_date", java.sql.Date.valueOf("2026-12-25")); existing.put("dataset_version_id", "DSV1");
        existing.put("filters_json", "{\"boards\":null,\"excludeTradeStatuses\":[],\"markets\":null,\"minAvgAmount20\":null,\"requireBarOnT\":true}");
        existing.put("checksum", "x"); existing.put("checksum_version", "UNIVERSE_V1");
        existing.put("base_count", 2); existing.put("code_count", 1); existing.put("excluded_count", 1);
        existing.put("excluded_summary_json", "{}"); existing.put("limitations_json", "[]"); existing.put("status", "PUBLISHED");
        existing.put("created_by", "bob"); existing.put("created_at", java.sql.Timestamp.valueOf("2026-12-25 18:00:00"));
        existing.put("frozen_at", java.sql.Timestamp.valueOf("2026-12-25 18:00:00"));
        return existing;
    }

    @Test
    void createsFrozenUniverseWithDeterministicChecksumAndExclusion() {
        stubAllMarket();
        when(repo.findByChecksum(anyString())).thenReturn(null);
        Map<String, Object> out = service.create(req(), "alice");
        assertEquals("ALL_A_SHARE", out.get("universeKind")); assertEquals(1, out.get("codeCount"));
        assertEquals(2, out.get("baseCount")); assertEquals(1, out.get("excludedCount"));
        Map<String, Object> ex = (Map<String, Object>) out.get("excludedSummary");
        assertEquals(1, ex.get("NO_BAR_ON_T"));
        assertEquals(out.get("frozenAt"), out.get("createdAt")); assertEquals(Boolean.FALSE, out.get("reused"));
        assertTrue(((List<?>) out.get("limitations")).contains("SURVIVORSHIP_BIAS_RISK"));
        assertTrue(((List<?>) out.get("limitations")).contains("DAILY_BAR_NO_VISIBLE_AT"));
        ArgumentCaptor<Map<String, Object>> cap = ArgumentCaptor.forClass(Map.class);
        ArgumentCaptor<List<Map<String, Object>>> itemsCap = ArgumentCaptor.forClass(List.class);
        verify(writer).writeNew(cap.capture(), itemsCap.capture(), eq("alice"), anyString());
        Map<String, Object> row = cap.getValue();
        assertNotNull(out.get("frozenAt")); assertEquals(row.get("frozen_at"), row.get("created_at"));
        assertEquals("{\"boards\":null,\"excludeTradeStatuses\":[],\"markets\":null,\"minAvgAmount20\":null,\"requireBarOnT\":true}", row.get("filters_json"));
        String expected = "UNIVERSE_V1\nuniverseKind=ALL_A_SHARE\nasOfDate=2026-12-25\ndatasetVersionId=DSV1\nindustrySnapshotId=\nindustryCode=\nincludeDescendants=1\nfilters=" + row.get("filters_json") + "\ncode|A\n";
        assertEquals(ResearchSupport.sha256Hex(expected), row.get("checksum"));
        assertEquals("US-20261225-" + ResearchSupport.sha256Hex(expected).substring(0, 12), out.get("universeSnapshotId"));
        assertEquals(1, itemsCap.getValue().size()); assertEquals("A", itemsCap.getValue().get(0).get("code"));
        verify(repo, never()).insertHeader(any());
    }

    @Test
    void reuseReturnsExistingWithoutWrites() {
        stubAllMarket();
        Map<String, Object> existing = existingRow();
        when(repo.findByChecksum(anyString())).thenReturn(existing);
        Map<String, Object> out = service.create(req(), "alice");
        assertEquals(Boolean.TRUE, out.get("reused")); assertEquals("US-OLD", out.get("universeSnapshotId"));
        verify(writer, never()).writeNew(anyMap(), anyList(), anyString(), anyString());
        verify(repo, never()).insertHeader(any()); verify(repo, never()).insertItems(anyString(), any());
    }

    @Test
    void duplicateKeyFallsBackToReReadAndReusedTrue() {
        stubAllMarket();
        Map<String, Object> existing = existingRow();
        when(repo.findByChecksum(anyString())).thenReturn(null, existing);
        doThrow(new DuplicateKeyException("uk_universe_snapshot_checksum")).when(writer)
                .writeNew(anyMap(), anyList(), eq("alice"), anyString());
        Map<String, Object> out = service.create(req(), "alice");
        assertEquals(Boolean.TRUE, out.get("reused")); assertEquals("US-OLD", out.get("universeSnapshotId"));
        verify(writer, times(1)).writeNew(anyMap(), anyList(), eq("alice"), anyString());
        verify(repo, times(2)).findByChecksum(anyString());
    }

    @Test
    void industryUniverseUsesSnapshotMemberCodesNotTreeNodeCodes() {
        stubAllMarket();
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("snapshot_id", "S1"); snap.put("standard_code", "SW2021"); snap.put("as_of_date", java.sql.Date.valueOf("2026-12-23"));
        snap.put("authority", "MANUAL_SEED"); snap.put("is_official", 0); snap.put("is_poc", 0);
        snap.put("license_note", "非官方人工种子"); snap.put("captured_at", java.sql.Timestamp.valueOf("2026-12-23 22:07:59"));
        snap.put("source_name", "manual_seed");
        when(industryService.resolveForCreation(null, LocalDate.of(2026, 12, 25), null)).thenReturn(snap);
        var forest = IndustryTreeBuilder.build("S1",
                List.of(new IndustryTreeBuilder.Node("MED", "医药生物", 1, null)), Map.of("MED", 2));
        when(industryService.buildForest(snap)).thenReturn(forest);
        when(industryRepo.members(eq("S1"), anyList())).thenReturn(List.of(
                Map.of("code", "A", "industry_code", "MED"), Map.of("code", "B", "industry_code", "MED")));
        when(industryRepo.snapshotById("S1")).thenReturn(snap);
        when(repo.findByChecksum(anyString())).thenReturn(null);
        when(repo.barsForDate(LocalDate.of(2026, 12, 25))).thenReturn(List.of(
                Map.of("code", "A", "trade_status", "NORMAL"), Map.of("code", "B", "trade_status", "NORMAL")));
        UniverseCreateRequest r = new UniverseCreateRequest();
        r.setUniverseKind("INDUSTRY"); r.setAsOfDate("2026-12-25"); r.setDatasetVersionId("DSV1"); r.setIndustryCode("MED");
        Map<String, Object> out = service.create(r, "alice");
        assertEquals(2, out.get("codeCount")); assertEquals("S1", out.get("industrySnapshotId"));
        Map<String, Object> ind = (Map<String, Object>) out.get("industry");
        assertEquals("MANUAL_SEED", ind.get("authority")); assertEquals(Boolean.FALSE, ind.get("isOfficial"));
        assertTrue(((List<?>) out.get("limitations")).contains("INDUSTRY_SNAPSHOT_NON_OFFICIAL"));
        ArgumentCaptor<List<Map<String, Object>>> itemsCap = ArgumentCaptor.forClass(List.class);
        verify(writer).writeNew(anyMap(), itemsCap.capture(), eq("alice"), anyString());
        assertEquals(List.of("A", "B"), itemsCap.getValue().stream().map(i -> i.get("code")).toList());
        assertEquals("MED", itemsCap.getValue().get(0).get("industryCode"));
    }

    @Test
    void industryCreationRejectsCrossStandardAndUnpublishedExplicitSnapshots() {
        when(datasetRepo.findVersion("DSV1")).thenReturn(dataset());
        Map<String, Object> published = new LinkedHashMap<>();
        published.put("snapshot_id", "S9"); published.put("standard_code", "SW2021");
        published.put("status", "PUBLISHED"); published.put("as_of_date", java.sql.Date.valueOf("2026-12-23"));
        when(industryRepo.snapshotById("S9")).thenReturn(published);
        Map<String, Object> draft = new LinkedHashMap<>(published);
        draft.put("snapshot_id", "S8"); draft.put("status", "DRAFT");
        when(industryRepo.snapshotById("S8")).thenReturn(draft);
        UniverseService real = new UniverseService(repo, datasetRepo, industryRepo, new IndustryService(industryRepo), writer);
        UniverseCreateRequest cross = new UniverseCreateRequest();
        cross.setUniverseKind("INDUSTRY"); cross.setAsOfDate("2026-12-25"); cross.setDatasetVersionId("DSV1");
        cross.setIndustryCode("MED"); cross.setStandardCode("SW2030"); cross.setIndustrySnapshotId("S9");
        BizException ex = assertThrows(BizException.class, () -> real.create(cross, "alice"));
        assertTrue(ex.getMessage().contains("INDUSTRY_SNAPSHOT_NOT_FOUND"));
        UniverseCreateRequest unpublished = new UniverseCreateRequest();
        unpublished.setUniverseKind("INDUSTRY"); unpublished.setAsOfDate("2026-12-25"); unpublished.setDatasetVersionId("DSV1");
        unpublished.setIndustryCode("MED"); unpublished.setIndustrySnapshotId("S8");
        BizException ex2 = assertThrows(BizException.class, () -> real.create(unpublished, "alice"));
        assertTrue(ex2.getMessage().contains("INDUSTRY_SNAPSHOT_NOT_AVAILABLE"));
        verify(writer, never()).writeNew(anyMap(), anyList(), anyString(), anyString());
    }

    @Test
    void rejectsUnsupportedFilterAndAsofMismatch() {
        stubAllMarket();
        UniverseCreateRequest r = req(); r.setFilters(Map.of("minListDays", 20));
        BizException ex = assertThrows(BizException.class, () -> service.create(r, "alice"));
        assertTrue(ex.getMessage().contains("UNSUPPORTED_FILTER:minListDays"));
        verify(writer, never()).writeNew(anyMap(), anyList(), anyString(), anyString());
        UniverseCreateRequest r2 = req(); r2.setAsOfDate("2026-12-24");
        BizException ex2 = assertThrows(BizException.class, () -> service.create(r2, "alice"));
        assertTrue(ex2.getMessage().contains("UNIVERSE_ASOF_MISMATCH"));
    }
}
