package com.hakira.ledger.quant.evaluation.controller;

import com.hakira.common.exception.BizException;
import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.evaluation.service.EvaluationReportService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class EvaluationControllerTest extends SurefireWarmupBase {
    @Mock EvaluationReportService service;
    private EvaluationController controller() { return new EvaluationController(service); }

    @Test
    void generateRequiresManageAndOperator() {
        EvaluationController c = controller();
        Map<String, Object> body = Map.of("experimentId", "E1", "asOfDate", "2026-01-20");
        assertThrows(BizException.class, () -> c.generate(body, null, "alice"));
        assertThrows(BizException.class, () -> c.generate(body, "QUANT_VIEW", "alice"));
        assertThrows(BizException.class, () -> c.generate(body, "QUANT_MANAGE", "   "));
        assertThrows(BizException.class, () -> c.generate(body, "QUANT_MANAGE", null));
        when(service.generate(eq(body), eq("alice"))).thenReturn(Map.of("reportId", "EV-1"));
        Result<Map<String, Object>> ok = c.generate(body, "QUANT_MANAGE", " alice ");
        assertEquals(0, ok.getResultCode());
        assertEquals("EV-1", ok.getData().get("reportId"));
        verify(service).generate(body, "alice");
    }

    @Test
    void readEndpointsRequireQuantView() {
        EvaluationController c = controller();
        assertThrows(BizException.class, () -> c.detail("EV-1", null));
        assertThrows(BizException.class, () -> c.list(null, null, null, null, null, null, null, null, null));
        assertThrows(BizException.class, () -> c.samples("EV-1", null, null, null, null, null, null, null, null, null));
        when(service.get("EV-1")).thenReturn(Map.of("reportId", "EV-1"));
        Result<Map<String, Object>> ok = c.detail("EV-1", "QUANT_VIEW");
        assertEquals(0, ok.getResultCode());
        assertEquals("EV-1", ok.getData().get("reportId"));
        when(service.list(eq("E1"), isNull(), isNull(), isNull(), isNull(), isNull(), eq(10), eq(0)))
                .thenReturn(Map.of("items", java.util.List.of(), "total", 0L));
        assertEquals(0, c.list("E1", null, null, null, null, null, 10, 0, "QUANT_VIEW").getResultCode());
        when(service.samples(eq("EV-1"), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), eq(50), eq(0)))
                .thenReturn(Map.of("items", java.util.List.of(), "total", 0L));
        assertEquals(0, c.samples("EV-1", null, null, null, null, null, null, 50, 0, "QUANT_VIEW").getResultCode());
    }

    @Test
    void exportWritesFileHeaders() throws Exception {
        EvaluationController c = controller();
        when(service.export("EV-1", "markdown")).thenReturn(
                new EvaluationReportService.ExportFile("text/markdown; charset=UTF-8", "evaluation-EV-1.md", "# hi"));
        MockHttpServletResponse res = new MockHttpServletResponse();
        c.export("EV-1", "markdown", "QUANT_VIEW", res);
        assertTrue(res.getContentType().startsWith("text/markdown"));
        assertTrue(res.getHeader("Content-Disposition").contains("evaluation-EV-1.md"));
        assertEquals("# hi", res.getContentAsString());
        assertThrows(BizException.class, () -> c.export("EV-1", "markdown", null, new MockHttpServletResponse()));
        when(service.export("EV-1", "csv")).thenThrow(com.hakira.ledger.quant.research.support.ResearchSupport.bad("INVALID_EXPORT_FORMAT", "csv"));
        assertThrows(BizException.class, () -> c.export("EV-1", "csv", "QUANT_VIEW", new MockHttpServletResponse()));
    }
}
