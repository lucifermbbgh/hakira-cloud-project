package com.hakira.ledger.quant.research.r2.controller;

import com.hakira.common.exception.BizException;
import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.research.r2.service.BacktestService;
import com.hakira.ledger.quant.research.r2.service.ExperimentService;
import com.hakira.ledger.quant.research.r2.service.FactorCorrelationService;
import com.hakira.ledger.quant.research.r2.service.FactorPanelService;
import com.hakira.ledger.quant.research.r2.service.FactorValidationService;
import com.hakira.ledger.quant.research.r2.service.ResearchReportService;
import com.hakira.ledger.quant.research.r2.service.StrategyService;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class R2ControllerTest extends SurefireWarmupBase {
    @Test
    void readNeedsQuantViewAndWriteNeedsManagePlusOperator() {
        FactorPanelService ps = mock(FactorPanelService.class);
        FactorValidationService vs = mock(FactorValidationService.class);
        FactorCorrelationService cs = mock(FactorCorrelationService.class);
        StrategyService ss = mock(StrategyService.class);
        BacktestService bs = mock(BacktestService.class);
        ExperimentService es = mock(ExperimentService.class);
        ResearchReportService rs = mock(ResearchReportService.class);
        R2Controller c = new R2Controller(ps, vs, cs, ss, bs, es, rs);

        assertThrows(BizException.class, () -> c.getPanel("FP1", null));
        assertThrows(BizException.class, () -> c.getPanel("FP1", "QUANT_MANAGE"));
        when(ps.get("FP1")).thenReturn(Map.of("panelId", "FP1"));
        Result<Map<String, Object>> ok = c.getPanel("FP1", "QUANT_VIEW");
        assertEquals(0, ok.getResultCode());

        Map<String, Object> body = new LinkedHashMap<>();
        assertThrows(BizException.class, () -> c.createStrategy(body, null, "alice"));
        assertThrows(BizException.class, () -> c.createStrategy(body, "QUANT_VIEW", "alice"));
        assertThrows(BizException.class, () -> c.createStrategy(body, "QUANT_MANAGE", "   "));
        assertThrows(BizException.class, () -> c.createStrategy(body, "QUANT_MANAGE", null));
        when(ss.create(same(body), eq("alice"))).thenReturn(Map.of("strategyVersionId", "SV1"));
        assertEquals(0, c.createStrategy(body, "QUANT_MANAGE", " alice ").getResultCode());
        verify(ss).create(body, "alice");
    }
}
