package com.hakira.ledger.quant.b3.controller;

import com.hakira.common.exception.BizException;
import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.b3.service.B3DailyQueryService;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class B3DailyControllerTest extends SurefireWarmupBase {
    @Test
    void requiresQuantViewAndDelegatesRead() {
        B3DailyQueryService service = mock(B3DailyQueryService.class);
        B3DailyController controller = new B3DailyController(service);
        when(service.overview("2026-12-25")).thenReturn(Map.of("tradeDate", "2026-12-25"));
        BizException ex = assertThrows(BizException.class, () -> controller.overview("2026-12-25", "QUANT_MANAGE"));
        assertTrue(ex.getMessage().contains("QUANT_VIEW"));
        Result<Map<String, Object>> ok = controller.overview("2026-12-25", "QUANT_VIEW,QUANT_MANAGE");
        assertEquals(0, ok.getResultCode()); assertEquals("2026-12-25", ok.getData().get("tradeDate"));
        verify(service).overview("2026-12-25");
        assertThrows(BizException.class, () -> controller.findings("2026-12-25", null, null, null, null, null, null));
        assertThrows(BizException.class, () -> controller.marketDaily("SNP", null, null, null));
        assertThrows(BizException.class, () -> controller.reconcileSummary("2026-12-25", null, null));
        assertThrows(BizException.class, () -> controller.reconcileDiffs("2026-12-25", null, null, null, null, null, null));
    }
}
