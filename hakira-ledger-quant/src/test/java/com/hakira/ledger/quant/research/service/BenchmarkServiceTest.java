package com.hakira.ledger.quant.research.service;

import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.research.mapper.ResearchBenchmarkRepository;
import com.hakira.ledger.quant.research.mapper.ResearchDatasetRepository;
import com.hakira.ledger.quant.research.mapper.ResearchIndustryRepository;
import com.hakira.ledger.quant.research.support.IndustryTreeBuilder;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class BenchmarkServiceTest extends SurefireWarmupBase {
    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }

    private static Map<String, Object> dataset() {
        return row("dataset_version_id", "DSV1", "status", "PUBLISHED", "quality_status", "PASS",
                "as_of_date", java.sql.Date.valueOf("2026-12-25"), "date_from", java.sql.Date.valueOf("2026-12-20"), "checksum", "dschk");
    }

    @Test
    void indexSeriesUsesCloseToCloseAndReportsMissing() {
        ResearchBenchmarkRepository repo = mock(ResearchBenchmarkRepository.class);
        ResearchDatasetRepository dsRepo = mock(ResearchDatasetRepository.class);
        ResearchIndustryRepository indRepo = mock(ResearchIndustryRepository.class);
        IndustryService indService = mock(IndustryService.class);
        BenchmarkService svc = new BenchmarkService(repo, dsRepo, indRepo, indService);
        when(dsRepo.findVersion("DSV1")).thenReturn(dataset());
        when(repo.benchmarkByCode("IDX-000300")).thenReturn(row("benchmark_code", "IDX-000300", "benchmark_name", "沪深300",
                "benchmark_type", "INDEX", "index_code", "000300", "method_version", "INDEX_CLOSE_V1",
                "source_table", "MARKET_INDEX_BAR", "is_poc", 1, "is_official", 0, "status", "ACTIVE"));
        when(repo.openDays(LocalDate.of(2026, 12, 24), LocalDate.of(2026, 12, 25)))
                .thenReturn(List.of(LocalDate.of(2026, 12, 24), LocalDate.of(2026, 12, 25)));
        when(repo.indexBars("000300", LocalDate.of(2026, 12, 20), LocalDate.of(2026, 12, 25))).thenReturn(List.of(
                row("trade_date", java.sql.Date.valueOf("2026-12-23"), "close", new BigDecimal("100")),
                row("trade_date", java.sql.Date.valueOf("2026-12-24"), "close", new BigDecimal("110")),
                row("trade_date", java.sql.Date.valueOf("2026-12-25"), "close", new BigDecimal("99"))));
        Map<String, Object> out = svc.series("IDX-000300", "DSV1", "2026-12-24", "2026-12-25");
        List<Map<String, Object>> items = (List<Map<String, Object>>) out.get("items");
        assertEquals(2, items.size()); assertEquals("OK", items.get(0).get("status"));
        assertEquals(0, ((BigDecimal) items.get(0).get("dailyReturn")).compareTo(new BigDecimal("0.100000000000")));
        assertEquals(0, ((BigDecimal) items.get(1).get("dailyReturn")).compareTo(new BigDecimal("-0.100000000000")));
        assertEquals("INDEX_CLOSE_V1", out.get("methodVersion")); assertEquals(Boolean.TRUE, out.get("isPoc"));
    }

    @Test
    void industryEqualWeightUsesSnapshotMembersAndPreCloseEligibility() {
        ResearchBenchmarkRepository repo = mock(ResearchBenchmarkRepository.class);
        ResearchDatasetRepository dsRepo = mock(ResearchDatasetRepository.class);
        ResearchIndustryRepository indRepo = mock(ResearchIndustryRepository.class);
        IndustryService indService = mock(IndustryService.class);
        BenchmarkService svc = new BenchmarkService(repo, dsRepo, indRepo, indService);
        when(dsRepo.findVersion("DSV1")).thenReturn(dataset());
        Map<String, Object> snap = row("snapshot_id", "S1", "standard_code", "SW2021", "standard_name", "申万2021",
                "standard_version", "2021", "as_of_date", java.sql.Date.valueOf("2026-12-23"), "authority", "MANUAL_SEED",
                "is_official", 0, "is_poc", 0, "source_name", "manual", "captured_at", java.sql.Timestamp.valueOf("2026-12-23 22:07:59"),
                "status", "PUBLISHED");
        when(indRepo.listSnapshots("SW2021", "PUBLISHED", 1000, 0)).thenReturn(List.of(snap));
        List<IndustryTreeBuilder.Node> nodes = List.of(
                new IndustryTreeBuilder.Node("MED", "医药生物", 1, null),
                new IndustryTreeBuilder.Node("MED-CHEM", "化学制药", 2, "MED"));
        IndustryTreeBuilder.Forest forest = IndustryTreeBuilder.build("S1", nodes, Map.of("MED-CHEM", 2));
        when(indService.buildForest(snap)).thenReturn(forest);
        when(indRepo.members(eq("S1"), anyList())).thenReturn(List.of(
                row("code", "A", "industry_code", "MED-CHEM"), row("code", "B", "industry_code", "MED-CHEM")));
        when(repo.openDays(LocalDate.of(2026, 12, 24), LocalDate.of(2026, 12, 25)))
                .thenReturn(List.of(LocalDate.of(2026, 12, 24), LocalDate.of(2026, 12, 25)));
        when(repo.stockBarsForCodes(anyList(), any(), any())).thenReturn(List.of(
                bar("A", "2026-12-24", "11", "10", "NORMAL"), bar("B", "2026-12-24", "20", "20", "NORMAL"),
                bar("A", "2026-12-25", "12", "11", "NORMAL")));
        Map<String, Object> out = svc.industryEqualWeight("MED", "SW2021", "DSV1", null, "2026-12-24", "2026-12-25");
        List<Map<String, Object>> items = (List<Map<String, Object>>) out.get("items");
        assertEquals(2, items.size()); assertEquals("OK", items.get(0).get("status"));
        assertEquals(0, ((BigDecimal) items.get(0).get("dailyReturn")).compareTo(new BigDecimal("0.050000000000")));
        assertEquals(2, items.get(0).get("eligibleCount")); assertEquals(2, items.get(0).get("subtreeMemberCount"));
        assertEquals(1, items.get(1).get("eligibleCount")); assertEquals(2, items.get(1).get("subtreeMemberCount"));
        assertEquals(0, ((BigDecimal) items.get(1).get("coverageRatio")).compareTo(new BigDecimal("0.500000")));
        assertEquals(0, ((BigDecimal) items.get(1).get("dailyReturn")).compareTo(new BigDecimal("0.090909090909")));
        assertEquals("S1", items.get(0).get("industrySnapshotId")); assertEquals("INDUSTRY_EW_DAILY_V1", out.get("methodVersion"));
    }

    private static Map<String, Object> bar(String code, String date, String close, String preClose, String status) {
        return row("code", code, "trade_date", java.sql.Date.valueOf(date), "close", new BigDecimal(close),
                "pre_close", new BigDecimal(preClose), "trade_status", status);
    }
}
