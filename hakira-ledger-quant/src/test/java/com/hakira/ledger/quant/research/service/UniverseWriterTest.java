package com.hakira.ledger.quant.research.service;

import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.research.mapper.ResearchAuditRepository;
import com.hakira.ledger.quant.research.mapper.ResearchUniverseRepository;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class UniverseWriterTest extends SurefireWarmupBase {
    @Test
    void writesHeaderItemsLineageAndAuditInOneCall() {
        ResearchUniverseRepository repo = mock(ResearchUniverseRepository.class);
        ResearchAuditRepository audit = mock(ResearchAuditRepository.class);
        UniverseWriter writer = new UniverseWriter(repo, audit);
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("universe_snapshot_id", "US-1"); header.put("dataset_version_id", "DSV1"); header.put("industry_snapshot_id", "S1");
        List<Map<String, Object>> items = List.of(Map.of("code", "A"));
        writer.writeNew(header, items, "alice", "detail");
        verify(repo).insertHeader(header);
        verify(repo).insertItems("US-1", items);
        verify(audit).insertLineage("UNIVERSE_SNAPSHOT", "US-1", "DATASET_VERSION", "DSV1", "DERIVED_FROM", "RESEARCH_UNIVERSE_BUILD", null);
        verify(audit).insertLineage("UNIVERSE_SNAPSHOT", "US-1", "INDUSTRY_SNAPSHOT", "S1", "DERIVED_FROM", "RESEARCH_UNIVERSE_BUILD", null);
        verify(audit).insertAudit("QUANT_UNIVERSE_CREATE", "alice", "UNIVERSE_SNAPSHOT", "US-1", "detail");
    }
}
