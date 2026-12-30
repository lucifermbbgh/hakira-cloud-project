package com.hakira.ledger.quant.human.posttrade;

import com.hakira.common.exception.BizException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HumanPostTradeContractTest {
    @Test
    void requiresQuantViewPermission() {
        HumanPostTradeService svc = mock(HumanPostTradeService.class);
        HumanPostTradeController c = new HumanPostTradeController(svc);
        assertThrows(BizException.class, () -> c.view("SIM-QTEST-01", null, null, null));
        when(svc.view("SIM-QTEST-01", null, null)).thenReturn(Map.of("schemaVersion", "human-posttrade-v1"));
        assertEquals("human-posttrade-v1", c.view("SIM-QTEST-01", null, null, "QUANT_VIEW").getData().get("schemaVersion"));
    }
}
