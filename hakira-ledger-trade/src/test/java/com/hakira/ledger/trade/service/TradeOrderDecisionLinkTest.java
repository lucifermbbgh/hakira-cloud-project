package com.hakira.ledger.trade.service;

import com.hakira.common.exception.BizException;
import com.hakira.ledger.trade.dto.order.OrderCreateRequest;
import com.hakira.ledger.trade.dto.portfolio.RiskCheckRequest;
import com.hakira.ledger.trade.dto.portfolio.RiskCheckResponse;
import com.hakira.ledger.trade.mapper.DecisionLinkMapper;
import com.hakira.ledger.trade.mapper.PortfolioMapper;
import com.hakira.ledger.trade.mapper.TradeMapper;
import com.hakira.ledger.trade.mapper.TradeOrderMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** PHASE3-06 A2 委托显式 decisionId 绑定：成功路径 + 已撤部分成交占用 CASE。 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TradeOrderDecisionLinkTest {
    @Mock private TradeOrderMapper orderMapper;
    @Mock private TradeMapper tradeMapper;
    @Mock private TradeBookingService tradeBookingService;
    @Mock private PortfolioRiskService portfolioRiskService;
    @Mock private TradeOpsService tradeOpsService;
    @Mock private PortfolioMapper portfolioMapper;
    @Mock private DecisionLinkMapper decisionLinkMapper;
    @InjectMocks private TradeOrderService service;

    private static final LocalDate SIGNAL = LocalDate.of(2026, 12, 25);
    private static final LocalDate EXEC = LocalDate.of(2026, 12, 28);

    private static Map<String, Object> m(Object... kv) {
        Map<String, Object> x = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) x.put((String) kv[i], kv[i + 1]);
        return x;
    }

    private static RiskCheckResponse allow() {
        RiskCheckResponse r = new RiskCheckResponse(); r.setAllowed(true); return r;
    }

    private OrderCreateRequest req(int qty) {
        OrderCreateRequest r = new OrderCreateRequest();
        r.setAccountId("SIM-001"); r.setPortfolioId("PF-1"); r.setCode("600036"); r.setSide("BUY");
        r.setQty(qty); r.setOrderType("MARKET"); r.setExecutionPolicy("NEXT_OPEN");
        r.setSignalDate(SIGNAL.toString()); r.setTif("DAY"); r.setDecisionId("QD-1");
        return r;
    }

    private void baseLink() {
        when(decisionLinkMapper.selectDecisionForUpdate("QD-1")).thenReturn(m(
                "decisionId", "QD-1", "accountId", "SIM-001", "decisionDate", SIGNAL,
                "status", "CONFIRMED", "source", "RULE"));
        when(decisionLinkMapper.selectItem("QD-1", "600036")).thenReturn(m("code", "600036", "plannedQty", 300));
        when(decisionLinkMapper.lockLinkedOrders("QD-1")).thenReturn(List.of());
        when(decisionLinkMapper.lockLinkedBuyFillRows("QD-1", "600036")).thenReturn(List.of());
    }

    @BeforeEach
    void setUp() {
        when(tradeMapper.selectAccount("SIM-001")).thenReturn(m("accountId", "SIM-001"));
        when(orderMapper.selectInstrument("600036")).thenReturn(m("lotSize", 100, "tradable", 1));
        when(orderMapper.selectCalendarIsOpen(SIGNAL)).thenReturn(1);
        when(orderMapper.selectNextTradingDate(SIGNAL)).thenReturn(EXEC);
        when(portfolioMapper.selectPortfolio("PF-1")).thenReturn(m("accountId", "SIM-001"));
        when(portfolioRiskService.check(eq("PF-1"), any(RiskCheckRequest.class))).thenReturn(allow());
        when(orderMapper.insertNewOrderWithDecision(anyString(), eq("SIM-001"), eq("600036"), eq("BUY"), eq("MARKET"),
                isNull(), anyInt(), eq(EXEC), eq("MANUAL"), isNull(), eq("DAY"), eq("PF-1"), eq("alice"), eq("NEXT_OPEN"),
                eq(SIGNAL), eq("QD-1"))).thenReturn(1);
        when(orderMapper.selectOrder(anyString())).thenReturn(m("orderId", "ORD-NEW", "code", "600036", "decisionId", "QD-1"));
        when(orderMapper.selectOrderFills(anyString())).thenReturn(List.of());
    }

    @Test
    void createWithDecisionIdPersistsLinkAndAudits() {
        baseLink();
        Map<String, Object> out = service.create(req(200), "alice");
        assertEquals("QD-1", out.get("decisionId"));
        verify(orderMapper).insertNewOrderWithDecision(anyString(), eq("SIM-001"), eq("600036"), eq("BUY"), eq("MARKET"),
                isNull(), eq(200), eq(EXEC), eq("MANUAL"), isNull(), eq("DAY"), eq("PF-1"), eq("alice"), eq("NEXT_OPEN"),
                eq(SIGNAL), eq("QD-1"));
        verify(orderMapper, never()).insertNewOrder(anyString(), anyString(), anyString(), anyString(), anyString(), any(), anyInt(),
                any(), anyString(), any(), anyString(), any(), anyString(), any(), any());
        verify(tradeMapper).insertAudit(eq("DECISION_ORDER_BOUND"), eq("alice"), eq("TRADE_ORDER"), anyString(), contains("decisionId=QD-1"));
        ArgumentCaptor<String> detail = ArgumentCaptor.forClass(String.class);
        verify(tradeOpsService).log(eq("alice"), eq("ORDER_CREATED"), eq("TRADE_ORDER"), anyString(), detail.capture());
        assertTrue(detail.getValue().contains("decisionId=QD-1"));
    }

    @Test
    void cancelledPartiallyFilledOrderStillOccupiesItsFilledQty() {
        baseLink();
        when(decisionLinkMapper.lockLinkedOrders("QD-1")).thenReturn(List.of(
                m("orderId", "ORD-OLD", "code", "600036", "side", "BUY", "qty", 300, "filledQty", 100, "status", "CANCELLED")));
        BizException e = assertThrows(BizException.class, () -> service.create(req(300), "alice"));
        assertTrue(e.getMessage().contains("超出决策计划数量"), e.getMessage());
        verify(orderMapper, never()).insertNewOrderWithDecision(anyString(), anyString(), anyString(), anyString(), anyString(), any(), anyInt(),
                any(), anyString(), any(), anyString(), any(), anyString(), any(), any(), anyString());
        service.create(req(200), "alice");
        verify(orderMapper).insertNewOrderWithDecision(anyString(), eq("SIM-001"), eq("600036"), eq("BUY"), eq("MARKET"),
                isNull(), eq(200), eq(EXEC), eq("MANUAL"), isNull(), eq("DAY"), eq("PF-1"), eq("alice"), eq("NEXT_OPEN"),
                eq(SIGNAL), eq("QD-1"));
    }

    @Test
    void decisionAccountMismatchRejectedBeforeInsert() {
        baseLink();
        when(decisionLinkMapper.selectDecisionForUpdate("QD-1")).thenReturn(m(
                "decisionId", "QD-1", "accountId", "SIM-999", "decisionDate", SIGNAL, "status", "CONFIRMED", "source", "RULE"));
        BizException e = assertThrows(BizException.class, () -> service.create(req(100), "alice"));
        assertTrue(e.getMessage().contains("账户与决策不一致"), e.getMessage());
        verify(orderMapper, never()).insertNewOrderWithDecision(anyString(), anyString(), anyString(), anyString(), anyString(), any(), anyInt(),
                any(), anyString(), any(), anyString(), any(), anyString(), any(), any(), anyString());
    }
}
