package com.hakira.ledger.quant.research.controller;

import com.hakira.common.exception.BizException;
import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.research.dto.FactorBatchRequest;
import com.hakira.ledger.quant.research.dto.UniverseCreateRequest;
import com.hakira.ledger.quant.research.service.BenchmarkService;
import com.hakira.ledger.quant.research.service.DatasetQueryService;
import com.hakira.ledger.quant.research.service.FactorBatchService;
import com.hakira.ledger.quant.research.service.FactorCatalogService;
import com.hakira.ledger.quant.research.service.IndustryService;
import com.hakira.ledger.quant.research.service.ResearchOverviewService;
import com.hakira.ledger.quant.research.service.UniverseService;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ResearchControllerTest extends SurefireWarmupBase {
    @Test
    void permissionsAndOperatorChecks() {
        IndustryService is = mock(IndustryService.class);
        DatasetQueryService ds = mock(DatasetQueryService.class);
        UniverseService us = mock(UniverseService.class);
        FactorCatalogService fc = mock(FactorCatalogService.class);
        FactorBatchService fb = mock(FactorBatchService.class);
        BenchmarkService bm = mock(BenchmarkService.class);
        ResearchOverviewService ov = mock(ResearchOverviewService.class);
        ResearchController c = new ResearchController(is, ds, us, fc, fb, bm, ov);
        when(ov.overview()).thenReturn(Map.of("counts", Map.of()));
        assertThrows(BizException.class, () -> c.overview(null));
        assertThrows(BizException.class, () -> c.overview("QUANT_MANAGE"));
        assertEquals(0, c.overview("QUANT_VIEW").getResultCode());
        verify(ov).overview();

        UniverseCreateRequest r = new UniverseCreateRequest();
        when(us.create(eq(r), eq("alice"))).thenReturn(Map.of("reused", false));
        assertThrows(BizException.class, () -> c.createUniverse(r, "alice", "QUANT_VIEW"));
        assertThrows(BizException.class, () -> c.createUniverse(r, " ", "QUANT_MANAGE"));
        Result<Map<String, Object>> ok = c.createUniverse(r, "alice", "QUANT_MANAGE");
        assertEquals(0, ok.getResultCode()); verify(us).create(r, "alice");

        FactorBatchRequest fr = new FactorBatchRequest();
        when(fb.createBatches(eq(fr), eq("bob"))).thenReturn(Map.of("batches", java.util.List.of()));
        assertThrows(BizException.class, () -> c.createFactorBatches(fr, "bob", null));
        assertThrows(BizException.class, () -> c.createFactorBatches(fr, null, "QUANT_MANAGE"));
        assertEquals(0, c.createFactorBatches(fr, "bob", "QUANT_MANAGE").getResultCode());
        verify(fb).createBatches(fr, "bob");

        assertThrows(BizException.class, () -> c.tree(null, null, null, "QUANT_MANAGE"));
        assertThrows(BizException.class, () -> c.factors(null));
    }
}
