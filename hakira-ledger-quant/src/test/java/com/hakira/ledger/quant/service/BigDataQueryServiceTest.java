package com.hakira.ledger.quant.service;

import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.security.QuantPermission;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BigDataQueryServiceTest {
    @Test
    void clampLimitDefaultsAndBounds() {
        assertEquals(20, BigDataQueryService.clampLimit(null));
        assertEquals(1, BigDataQueryService.clampLimit(0));
        assertEquals(1, BigDataQueryService.clampLimit(-5));
        assertEquals(100, BigDataQueryService.clampLimit(500));
        assertEquals(30, BigDataQueryService.clampLimit(30));
    }

    @Test
    void quantViewRequired() {
        assertDoesNotThrow(() -> QuantPermission.require("QUANT_VIEW,QUANT_MANAGE", "QUANT_VIEW"));
        BizException ex = assertThrows(BizException.class, () -> QuantPermission.require("QUANT_MANAGE", "QUANT_VIEW"));
        assertTrue(ex.getMessage().contains("QUANT_VIEW"));
        assertThrows(BizException.class, () -> QuantPermission.require(null, "QUANT_VIEW"));
    }
}
