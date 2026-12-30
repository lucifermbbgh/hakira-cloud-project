package com.hakira.ledger.quant.human;

import com.hakira.common.exception.BizException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class HumanDecisionBriefContractTest {
    @Test
    void briefAndGlossaryRequireQuantView() {
        HumanDecisionBriefService svc = mock(HumanDecisionBriefService.class);
        HumanDecisionBriefController c = new HumanDecisionBriefController(svc);
        assertThrows(BizException.class, () -> c.brief("QD-1", null, null));
        assertThrows(BizException.class, () -> c.glossary("TRADE_ORDER"));
        when(svc.brief("QD-1", null)).thenReturn(Map.of("title", "测试"));
        when(svc.glossary()).thenReturn(Map.of("version", "HUMAN_VIEW_BOOK_V1"));
        assertEquals("测试", c.brief("QD-1", null, "QUANT_VIEW").getData().get("title"));
        assertEquals("HUMAN_VIEW_BOOK_V1", c.glossary("QUANT_VIEW").getData().get("version"));
    }
}
