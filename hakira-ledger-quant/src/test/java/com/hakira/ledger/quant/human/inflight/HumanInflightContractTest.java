package com.hakira.ledger.quant.human.inflight;

import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.human.HumanGlossary;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HumanInflightContractTest {
    @Test
    void glossaryHasChineseOutcomesAndActions() {
        assertTrue(HumanGlossary.outcome("UNFILLED_LIMIT_DOWN").label().contains("跌停"));
        assertTrue(HumanGlossary.outcome("AMBIGUOUS_BAR").label().contains("同分钟"));
        assertTrue(HumanGlossary.action("HOLD").label().contains("继续观察"));
        assertNotEquals("UNFILLED_LIMIT_DOWN", HumanGlossary.outcome("UNFILLED_LIMIT_DOWN").label());
    }

    @Test
    void requiresQuantViewAndDelegates() {
        HumanInflightService svc = mock(HumanInflightService.class);
        HumanInflightController c = new HumanInflightController(svc);
        assertThrows(BizException.class, () -> c.list("SIM-QTEST-01", null, 1, 20, null));
        assertThrows(BizException.class, () -> c.detail("QD-1", null, null, "TRADE_ORDER"));
        when(svc.list("SIM-QTEST-01", null, 1, 20)).thenReturn(Map.of("schemaVersion", "human-inflight-v1"));
        when(svc.detail("QD-1", null, null)).thenReturn(Map.of("stage", "in"));
        assertEquals("human-inflight-v1", c.list("SIM-QTEST-01", null, 1, 20, "QUANT_VIEW").getData().get("schemaVersion"));
        assertEquals("in", c.detail("QD-1", null, null, "QUANT_VIEW").getData().get("stage"));
    }
}
