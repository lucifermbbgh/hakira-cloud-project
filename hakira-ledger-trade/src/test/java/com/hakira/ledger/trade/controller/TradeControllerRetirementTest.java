package com.hakira.ledger.trade.controller;

import com.hakira.common.exception.BizException;
import com.hakira.ledger.trade.dto.FillEventRequest;
import com.hakira.ledger.trade.service.TradeBookingService;
import com.hakira.ledger.trade.service.TradeOpsService;
import com.hakira.ledger.trade.service.TradeOrderService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/** PHASE3-01：POST /trade/fills 退役 —— 仍校验 TRADE_ORDER，然后固定 1000 提示改用委托链。 */
class TradeControllerRetirementTest {

    private final TradeBookingService booking = mock(TradeBookingService.class);
    private final TradeOrderService orders = mock(TradeOrderService.class);
    private final TradeOpsService ops = mock(TradeOpsService.class);
    private final TradeController controller = new TradeController(booking, orders, ops);

    @Test
    void postFillsWithoutTradeOrderRoleIsRejected() {
        BizException ex = assertThrows(BizException.class,
                () -> controller.book(new FillEventRequest(), "tester", null));
        assertTrue(ex.getMessage().contains("TRADE_ORDER"), ex.getMessage());
        verifyNoInteractions(booking, orders, ops);
    }

    @Test
    void postFillsWithRoleIsDisabledWithClearMessage() {
        BizException ex = assertThrows(BizException.class,
                () -> controller.book(new FillEventRequest(), "tester", "TRADE_ORDER,OTHER"));
        assertTrue(ex.getMessage().contains("已停用"), ex.getMessage());
        assertTrue(ex.getMessage().contains("/trade/orders + /trade/orders/execute"), ex.getMessage());
        assertEquals("1000", ex.getErrorCode());
        verifyNoInteractions(booking, orders, ops);
    }
}
