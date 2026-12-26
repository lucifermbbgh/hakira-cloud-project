package com.hakira.ledger.trade.service;

import com.hakira.common.exception.BizException;
import com.hakira.ledger.trade.dto.FillEventRequest;
import com.hakira.ledger.trade.dto.order.OrderAmendRequest;
import com.hakira.ledger.trade.dto.order.OrderCreateRequest;
import com.hakira.ledger.trade.dto.portfolio.RiskCheckRequest;
import com.hakira.ledger.trade.dto.portfolio.RiskCheckResponse;
import com.hakira.ledger.trade.dto.portfolio.Violation;
import com.hakira.ledger.trade.mapper.PortfolioMapper;
import com.hakira.ledger.trade.mapper.TradeMapper;
import com.hakira.ledger.trade.mapper.TradeOrderMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * PHASE3-01 模拟执行口径单测（Mockito，不访问数据库）：
 * NEXT_OPEN 创建校验 / 下一交易日 / execute 当日边界与同日额度幂等 / 当日末 EXPIRED /
 * 每笔 ORDER_FILLED ops / trade_time 09:30 / amend 风控。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TradeOrderServiceConventionTest {

    private static final LocalDate SIGNAL = LocalDate.of(2026, 12, 25);
    private static final LocalDate EXEC = LocalDate.of(2026, 12, 28);

    @Mock private TradeOrderMapper orderMapper;
    @Mock private TradeMapper tradeMapper;
    @Mock private TradeBookingService tradeBookingService;
    @Mock private PortfolioRiskService portfolioRiskService;
    @Mock private TradeOpsService tradeOpsService;
    @Mock private PortfolioMapper portfolioMapper;

    @InjectMocks private TradeOrderService service;

    // ==================== helpers ====================

    private static RiskCheckResponse allow() {
        RiskCheckResponse r = new RiskCheckResponse();
        r.setAllowed(true);
        return r;
    }

    private static RiskCheckResponse deny() {
        RiskCheckResponse r = new RiskCheckResponse();
        r.setAllowed(false);
        Violation v = new Violation();
        v.setRuleType("MAX_ORDER_AMOUNT");
        v.setMessage("单笔委托金额超过上限");
        r.setViolations(List.of(v));
        return r;
    }

    private static Map<String, Object> instrument() {
        Map<String, Object> inst = new LinkedHashMap<>();
        inst.put("lotSize", 100);
        inst.put("tradable", 1);
        inst.put("commissionRate", new BigDecimal("0.00025"));
        inst.put("commissionMin", new BigDecimal("5.00"));
        inst.put("stampDutyRate", BigDecimal.ZERO);
        inst.put("transferFeeRate", BigDecimal.ZERO);
        return inst;
    }

    private static Map<String, Object> bar(long volume) {
        Map<String, Object> bar = new LinkedHashMap<>();
        bar.put("open", new BigDecimal("10.00"));
        bar.put("high", new BigDecimal("10.50"));
        bar.put("low", new BigDecimal("9.80"));
        bar.put("close", new BigDecimal("10.20"));
        bar.put("tradeStatus", "NORMAL");
        bar.put("volume", volume);
        return bar;
    }

    private static OrderCreateRequest nextOpenRequest() {
        OrderCreateRequest req = new OrderCreateRequest();
        req.setAccountId("SIM-001");
        req.setPortfolioId("PF-PAPER");
        req.setCode("600036");
        req.setSide("BUY");
        req.setQty(100);
        req.setOrderType("MARKET");
        req.setExecutionPolicy("NEXT_OPEN");
        req.setSignalDate("2026-12-25");
        return req;
    }

    private void stubAccountInstrument() {
        when(tradeMapper.selectAccount("SIM-001")).thenAnswer(inv -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("account_id", "SIM-001");
            m.put("cash_total", new BigDecimal("1000000.00"));
            return m;
        });
        when(orderMapper.selectInstrument("600036")).thenAnswer(inv -> instrument());
    }

    private void stubDetail() {
        when(orderMapper.selectOrder(anyString())).thenAnswer(inv -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("orderId", inv.getArgument(0));
            row.put("status", "NEW");
            return row;
        });
        when(orderMapper.selectOrderFills(anyString())).thenReturn(new ArrayList<>());
    }

    private void stubNextOpenLookup() {
        when(orderMapper.selectCalendarIsOpen(SIGNAL)).thenReturn(1);
        when(orderMapper.selectNextTradingDate(SIGNAL)).thenReturn(EXEC);
        when(portfolioMapper.selectPortfolio("PF-PAPER")).thenAnswer(inv -> {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("portfolioId", "PF-PAPER");
            p.put("accountId", "SIM-001");
            return p;
        });
        when(portfolioRiskService.check(eq("PF-PAPER"), any(RiskCheckRequest.class))).thenReturn(allow());
    }

    private void stubOrderRow(Map<String, Object> row) {
        when(orderMapper.selectOrder(anyString())).thenAnswer(inv -> new LinkedHashMap<>(row));
        when(orderMapper.selectOrderFills(anyString())).thenReturn(new ArrayList<>());
    }

    private void verifyNeverInserted() {
        verify(orderMapper, never()).insertNewOrder(any(), any(), any(), any(), any(), any(), anyInt(),
                any(), any(), any(), any(), any(), any(), any(), any());
    }

    private static Map<String, Object> limitOrderRow(BigDecimal price, int qty, boolean withPortfolio) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("orderId", "ORD-LIMIT-1");
        row.put("accountId", "SIM-001");
        row.put("code", "600036");
        row.put("side", "BUY");
        row.put("orderType", "LIMIT");
        row.put("price", price);
        row.put("qty", qty);
        row.put("filledQty", 0);
        row.put("filledAmount", new BigDecimal("0.00"));
        row.put("status", "NEW");
        row.put("portfolioId", withPortfolio ? "PF-PAPER" : null);
        row.put("tif", "DAY");
        row.put("executionPolicy", withPortfolio ? "NEXT_OPEN" : null);
        row.put("signalDate", withPortfolio ? SIGNAL : null);
        return row;
    }

    private static Map<String, Object> openNextOpen(String orderId, int qty, int filledQty) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("orderId", orderId);
        o.put("accountId", "SIM-001");
        o.put("code", "600036");
        o.put("side", "BUY");
        o.put("orderType", "MARKET");
        o.put("price", null);
        o.put("qty", qty);
        o.put("filledQty", filledQty);
        o.put("filledAmount", new BigDecimal("0.00"));
        o.put("tif", "DAY");
        o.put("portfolioId", "PF-PAPER");
        o.put("executionPolicy", "NEXT_OPEN");
        o.put("signalDate", SIGNAL);
        o.put("tradeDate", EXEC);
        return o;
    }

    private void stubExecuteBasics(Map<String, Object> order, long volume) {
        when(orderMapper.selectCalendarIsOpen(EXEC)).thenReturn(1);
        when(orderMapper.selectOpenOrders(EXEC, "SIM-001")).thenReturn(List.of(order));
        when(orderMapper.selectDailyBar("600036", EXEC)).thenAnswer(inv -> bar(volume));
        when(orderMapper.selectInstrument("600036")).thenAnswer(inv -> instrument());
        when(tradeMapper.selectAccount("SIM-001")).thenAnswer(inv -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("cash_total", new BigDecimal("1000000.00"));
            return m;
        });
        when(portfolioRiskService.check(eq("PF-PAPER"), any(RiskCheckRequest.class))).thenReturn(allow());
        when(orderMapper.sumFillQtyOnDate(anyString(), eq(EXEC))).thenReturn(0);
        when(orderMapper.countOrderFills(anyString())).thenReturn(0);
        when(tradeBookingService.book(any(FillEventRequest.class), anyString(), any(LocalDateTime.class)))
                .thenReturn(new LinkedHashMap<>(Map.of("entryId", "E-1", "voucherNo", "PZ-1")));
        when(orderMapper.selectNextOpenOrdersToExpire(EXEC, "SIM-001")).thenReturn(new ArrayList<>());
        when(orderMapper.selectDayOrdersToExpire(EXEC, "SIM-001")).thenReturn(new ArrayList<>());
        when(orderMapper.expireNextOpenOrders(eq(EXEC), anyString(), eq("SIM-001"))).thenReturn(0);
        when(orderMapper.expireDayOrders(eq(EXEC), anyString(), eq("SIM-001"))).thenReturn(0);
    }

    // ==================== create ====================

    @Test
    void nextOpenCreateSuccessWritesPolicyAndSignalDate() {
        stubAccountInstrument();
        stubNextOpenLookup();
        stubDetail();
        OrderCreateRequest req = nextOpenRequest(); // tif 未传 → NEXT_OPEN 缺省 DAY
        Map<String, Object> result = service.create(req, "tester");
        assertTrue(String.valueOf(result.get("orderId")).startsWith("ORD-"));
        verify(orderMapper).insertNewOrder(anyString(), eq("SIM-001"), eq("600036"), eq("BUY"), eq("MARKET"),
                isNull(), eq(100), eq(EXEC), eq("MANUAL"), isNull(), eq("DAY"), eq("PF-PAPER"), eq("tester"),
                eq("NEXT_OPEN"), eq(SIGNAL));
        ArgumentCaptor<String> detailCap = ArgumentCaptor.forClass(String.class);
        verify(tradeOpsService).log(eq("tester"), eq("ORDER_CREATED"), eq("TRADE_ORDER"), anyString(),
                detailCap.capture());
        assertTrue(detailCap.getValue().contains("executionPolicy=NEXT_OPEN"), detailCap.getValue());
        assertTrue(detailCap.getValue().contains("signalDate=2026-12-25"), detailCap.getValue());
    }

    @Test
    void nextOpenCreateAcceptsMatchingTradeDate() {
        stubAccountInstrument();
        stubNextOpenLookup();
        stubDetail();
        OrderCreateRequest req = nextOpenRequest();
        req.setTradeDate("2026-12-28");
        service.create(req, "tester");
        verify(orderMapper).insertNewOrder(anyString(), eq("SIM-001"), eq("600036"), eq("BUY"), eq("MARKET"),
                isNull(), eq(100), eq(EXEC), eq("MANUAL"), isNull(), eq("DAY"), eq("PF-PAPER"), eq("tester"),
                eq("NEXT_OPEN"), eq(SIGNAL));
    }

    @Test
    void nextOpenRejectsUnknownExecutionPolicy() {
        OrderCreateRequest req = nextOpenRequest();
        req.setExecutionPolicy("CLOSE");
        BizException ex = assertThrows(BizException.class, () -> service.create(req, "tester"));
        assertTrue(ex.getMessage().contains("executionPolicy 只支持 NEXT_OPEN"), ex.getMessage());
    }

    @Test
    void nextOpenRequiresSignalDate() {
        stubAccountInstrument();
        OrderCreateRequest req = nextOpenRequest();
        req.setSignalDate(null);
        BizException ex = assertThrows(BizException.class, () -> service.create(req, "tester"));
        assertTrue(ex.getMessage().contains("executionPolicy=NEXT_OPEN 时 signalDate 必填"), ex.getMessage());
    }

    @Test
    void nextOpenRejectsBadSignalDateFormat() {
        stubAccountInstrument();
        OrderCreateRequest req = nextOpenRequest();
        req.setSignalDate("2026/12/25");
        BizException ex = assertThrows(BizException.class, () -> service.create(req, "tester"));
        assertTrue(ex.getMessage().contains("signalDate 格式应为 yyyy-MM-dd"), ex.getMessage());
    }

    @Test
    void nextOpenRejectsNonTradingSignalDate() {
        stubAccountInstrument();
        when(orderMapper.selectCalendarIsOpen(SIGNAL)).thenReturn(0);
        OrderCreateRequest req = nextOpenRequest();
        BizException ex = assertThrows(BizException.class, () -> service.create(req, "tester"));
        assertTrue(ex.getMessage().contains("signalDate 不是交易日"), ex.getMessage());
        verifyNeverInserted();
    }

    @Test
    void nextOpenRejectsWhenNoNextTradingDay() {
        stubAccountInstrument();
        when(orderMapper.selectCalendarIsOpen(SIGNAL)).thenReturn(1);
        when(orderMapper.selectNextTradingDate(SIGNAL)).thenReturn(null);
        OrderCreateRequest req = nextOpenRequest();
        BizException ex = assertThrows(BizException.class, () -> service.create(req, "tester"));
        assertTrue(ex.getMessage().contains("signalDate 之后没有下一交易日"), ex.getMessage());
        verifyNeverInserted();
    }

    @Test
    void nextOpenRejectsTradeDateMismatch() {
        stubAccountInstrument();
        stubNextOpenLookup();
        OrderCreateRequest req = nextOpenRequest();
        req.setTradeDate("2026-12-29");
        BizException ex = assertThrows(BizException.class, () -> service.create(req, "tester"));
        assertTrue(ex.getMessage().contains("tradeDate 必须等于信号日下一交易日: 2026-12-28"), ex.getMessage());
        verifyNeverInserted();
    }

    @Test
    void nextOpenRejectsGtc() {
        stubAccountInstrument();
        stubNextOpenLookup();
        OrderCreateRequest req = nextOpenRequest();
        req.setTif("GTC");
        BizException ex = assertThrows(BizException.class, () -> service.create(req, "tester"));
        assertTrue(ex.getMessage().contains("executionPolicy=NEXT_OPEN 仅支持 tif=DAY"), ex.getMessage());
        verifyNeverInserted();
    }

    @Test
    void nextOpenRequiresPortfolioId() {
        stubAccountInstrument();
        stubNextOpenLookup();
        OrderCreateRequest req = nextOpenRequest();
        req.setPortfolioId(null);
        BizException ex = assertThrows(BizException.class, () -> service.create(req, "tester"));
        assertTrue(ex.getMessage().contains("executionPolicy=NEXT_OPEN 必须提供 portfolioId"), ex.getMessage());
        verifyNeverInserted();
    }

    @Test
    void nextOpenRejectsPortfolioBelongingToAnotherAccount() {
        stubAccountInstrument();
        when(orderMapper.selectCalendarIsOpen(SIGNAL)).thenReturn(1);
        when(orderMapper.selectNextTradingDate(SIGNAL)).thenReturn(EXEC);
        when(portfolioMapper.selectPortfolio("PF-PAPER")).thenReturn(new LinkedHashMap<>(Map.of("accountId", "SIM-999")));
        OrderCreateRequest req = nextOpenRequest();
        BizException ex = assertThrows(BizException.class, () -> service.create(req, "tester"));
        assertTrue(ex.getMessage().contains("portfolioId 不属于该 account"), ex.getMessage());
        verifyNeverInserted();
    }

    @Test
    void nextOpenRiskDeniedDoesNotInsertOrder() {
        stubAccountInstrument();
        stubNextOpenLookup();
        when(portfolioRiskService.check(eq("PF-PAPER"), any(RiskCheckRequest.class))).thenReturn(deny());
        OrderCreateRequest req = nextOpenRequest();
        BizException ex = assertThrows(BizException.class, () -> service.create(req, "tester"));
        assertTrue(ex.getMessage().contains("风控试算未通过"), ex.getMessage());
        verifyNeverInserted();
    }

    @Test
    void legacyRejectsOrphanSignalDate() {
        stubAccountInstrument();
        OrderCreateRequest req = nextOpenRequest();
        req.setExecutionPolicy(null);
        BizException ex = assertThrows(BizException.class, () -> service.create(req, "tester"));
        assertTrue(ex.getMessage().contains("signalDate 只能用于 executionPolicy=NEXT_OPEN"), ex.getMessage());
        verifyNeverInserted();
    }

    @Test
    void legacyCreateStillWorksWithoutPolicy() {
        stubAccountInstrument();
        stubDetail();
        when(orderMapper.selectCalendarIsOpen(LocalDate.of(2026, 12, 24))).thenReturn(1);
        OrderCreateRequest req = nextOpenRequest();
        req.setExecutionPolicy(null);
        req.setSignalDate(null);
        req.setPortfolioId(null);
        req.setTradeDate("2026-12-24");
        req.setTif(null);
        service.create(req, "tester");
        verify(orderMapper).insertNewOrder(anyString(), eq("SIM-001"), eq("600036"), eq("BUY"), eq("MARKET"),
                isNull(), eq(100), eq(LocalDate.of(2026, 12, 24)), eq("MANUAL"), isNull(), eq("GTC"), isNull(),
                eq("tester"), isNull(), isNull());
        verify(portfolioRiskService, never()).check(anyString(), any(RiskCheckRequest.class));
    }

    // ==================== execute ====================

    @Test
    void executeNextOpenMarketFillsAtOpenWith0930TradeTimeAndOps() {
        String orderId = "ORD-P301-1";
        stubExecuteBasics(openNextOpen(orderId, 1000, 0), 1_000_000L);
        Map<String, Object> result = service.execute("2026-12-28", "SIM-001", "tester", new BigDecimal("0.10"));
        assertEquals(1, result.get("filledCount"));
        assertEquals(0, result.get("expiredCount"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> filled = (List<Map<String, Object>>) result.get("filled");
        assertEquals("FILLED", filled.get(0).get("status"));
        ArgumentCaptor<FillEventRequest> fillCap = ArgumentCaptor.forClass(FillEventRequest.class);
        verify(tradeBookingService).book(fillCap.capture(), eq("tester"),
                eq(LocalDateTime.of(2026, 12, 28, 9, 30)));
        FillEventRequest fill = fillCap.getValue();
        assertEquals("FILL-" + orderId + "-1", fill.getFillId());
        assertEquals(1000, fill.getQty());
        assertEquals(0, new BigDecimal("10.00").compareTo(fill.getPrice()));
        assertEquals(0, new BigDecimal("10000.00").compareTo(fill.getAmount()));
        assertEquals(0, new BigDecimal("5.00").compareTo(fill.getCommission()));
        assertEquals("2026-12-28", fill.getTradeDate());
        ArgumentCaptor<BigDecimal> avgCap = ArgumentCaptor.forClass(BigDecimal.class);
        verify(orderMapper).updateOrderFill(eq(orderId), eq(1000), eq(new BigDecimal("10000.00")),
                avgCap.capture(), eq("FILLED"), isNull());
        assertEquals(0, new BigDecimal("10.000000").compareTo(avgCap.getValue()));
        verify(orderMapper).sumFillQtyOnDate(orderId, EXEC);
        ArgumentCaptor<String> detailCap = ArgumentCaptor.forClass(String.class);
        verify(tradeOpsService).log(eq("tester"), eq("ORDER_FILLED"), eq("TRADE_ORDER"), eq(orderId),
                detailCap.capture());
        assertTrue(detailCap.getValue().contains("fillId=FILL-" + orderId + "-1"), detailCap.getValue());
        assertTrue(detailCap.getValue().contains("qty=1000"), detailCap.getValue());
        assertTrue(detailCap.getValue().contains("price=10.00"), detailCap.getValue());
        assertTrue(detailCap.getValue().contains("amount=10000.00"), detailCap.getValue());
        assertTrue(detailCap.getValue().contains("fees=5.00"), detailCap.getValue());
        assertTrue(detailCap.getValue().contains("newStatus=FILLED"), detailCap.getValue());
        verify(orderMapper).expireNextOpenOrders(eq(EXEC), anyString(), eq("SIM-001"));
        verify(orderMapper).expireDayOrders(eq(EXEC), anyString(), eq("SIM-001"));
    }

    @Test
    void executeNextOpenSameDayQuotaExhaustedIsSkipped() {
        String orderId = "ORD-P301-2";
        // volume 20000 × 0.10 / 100 = 20 手 → cap=2000；当日已成交 2000 → 额度用尽
        stubExecuteBasics(openNextOpen(orderId, 1000, 0), 20_000L);
        when(orderMapper.sumFillQtyOnDate(orderId, EXEC)).thenReturn(2000);
        Map<String, Object> result = service.execute("2026-12-28", "SIM-001", "tester", new BigDecimal("0.10"));
        assertEquals(0, result.get("filledCount"));
        assertEquals(1, result.get("skippedCount"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> skipped = (List<Map<String, Object>>) result.get("skipped");
        assertTrue(String.valueOf(skipped.get(0).get("reason")).contains("当日参与率额度已用尽"),
                String.valueOf(skipped.get(0).get("reason")));
        verify(tradeBookingService, never()).book(any(FillEventRequest.class), anyString(), any(LocalDateTime.class));
        verify(orderMapper, never()).updateOrderFill(anyString(), anyInt(), any(), any(), anyString(), any());
        verify(orderMapper).expireNextOpenOrders(eq(EXEC), anyString(), eq("SIM-001"));
    }

    @Test
    void executeNextOpenPartialFillRespectsSameDayQuotaAndExpires() {
        String orderId = "ORD-P301-3";
        // cap=2000，当日已成交 1500 → 本次最多 500；剩余 500 当日末 EXPIRED
        stubExecuteBasics(openNextOpen(orderId, 1000, 0), 20_000L);
        when(orderMapper.sumFillQtyOnDate(orderId, EXEC)).thenReturn(1500);
        Map<String, Object> exp = new LinkedHashMap<>();
        exp.put("orderId", orderId);
        exp.put("code", "600036");
        exp.put("side", "BUY");
        exp.put("qty", 1000);
        exp.put("executionPolicy", "NEXT_OPEN");
        when(orderMapper.selectNextOpenOrdersToExpire(EXEC, "SIM-001")).thenReturn(List.of(exp));
        Map<String, Object> result = service.execute("2026-12-28", "SIM-001", "tester", new BigDecimal("0.10"));
        assertEquals(1, result.get("filledCount"));
        assertEquals(1, result.get("expiredCount"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> filled = (List<Map<String, Object>>) result.get("filled");
        assertEquals("PARTIALLY_FILLED", filled.get(0).get("status"));
        ArgumentCaptor<FillEventRequest> fillCap = ArgumentCaptor.forClass(FillEventRequest.class);
        verify(tradeBookingService).book(fillCap.capture(), eq("tester"),
                eq(LocalDateTime.of(2026, 12, 28, 9, 30)));
        assertEquals(500, fillCap.getValue().getQty());
        assertEquals(0, new BigDecimal("5000.00").compareTo(fillCap.getValue().getAmount()));
        verify(orderMapper).updateOrderFill(eq(orderId), eq(500), eq(new BigDecimal("5000.00")), any(),
                eq("PARTIALLY_FILLED"), isNull());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> expired = (List<Map<String, Object>>) result.get("expired");
        assertEquals(orderId, expired.get(0).get("orderId"));
        assertTrue(String.valueOf(expired.get(0).get("reason")).contains("NEXT_OPEN"),
                String.valueOf(expired.get(0).get("reason")));
    }

    @Test
    void executeEndOfDayExpiresNextOpenRemainderAndLegacyDay() {
        String orderId = "ORD-P301-4";
        Map<String, Object> order = openNextOpen(orderId, 1000, 0);
        stubExecuteBasics(order, 20_000L);
        when(orderMapper.selectDailyBar("600036", EXEC)).thenReturn(null); // 无行情 → skipped
        Map<String, Object> expNext = new LinkedHashMap<>();
        expNext.put("orderId", orderId);
        expNext.put("code", "600036");
        expNext.put("side", "BUY");
        expNext.put("qty", 1000);
        expNext.put("executionPolicy", "NEXT_OPEN");
        Map<String, Object> expLegacy = new LinkedHashMap<>();
        expLegacy.put("orderId", "ORD-LEGACY-1");
        expLegacy.put("code", "600036");
        expLegacy.put("side", "BUY");
        expLegacy.put("qty", 100);
        expLegacy.put("tif", "DAY");
        when(orderMapper.selectNextOpenOrdersToExpire(EXEC, "SIM-001")).thenReturn(List.of(expNext));
        when(orderMapper.selectDayOrdersToExpire(EXEC, "SIM-001")).thenReturn(List.of(expLegacy));
        Map<String, Object> result = service.execute("2026-12-28", "SIM-001", "tester", new BigDecimal("0.10"));
        assertEquals(1, result.get("skippedCount"));
        assertEquals(2, result.get("expiredCount"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> expired = (List<Map<String, Object>>) result.get("expired");
        assertEquals(orderId, expired.get(0).get("orderId"));
        assertTrue(String.valueOf(expired.get(0).get("reason")).contains("NEXT_OPEN"), String.valueOf(expired.get(0)));
        assertEquals("ORD-LEGACY-1", expired.get(1).get("orderId"));
        ArgumentCaptor<String> reasonCap = ArgumentCaptor.forClass(String.class);
        verify(orderMapper).expireNextOpenOrders(eq(EXEC), reasonCap.capture(), eq("SIM-001"));
        assertTrue(reasonCap.getValue().contains("NEXT_OPEN"), reasonCap.getValue());
        verify(orderMapper).expireDayOrders(EXEC, "当日有效未成交（DAY）", "SIM-001");
        verify(orderMapper, never()).sumFillQtyOnDate(anyString(), any());
    }

    @Test
    void executeExpiryUpdatesAreScopedToRequestedAccount() {
        stubExecuteBasics(openNextOpen("ORD-SCOPED-1", 1000, 0), 20_000L);
        when(orderMapper.selectDailyBar("600036", EXEC)).thenReturn(null);
        service.execute("2026-12-28", "SIM-001", "tester", new BigDecimal("0.10"));
        verify(orderMapper).expireNextOpenOrders(eq(EXEC), anyString(), eq("SIM-001"));
        verify(orderMapper).expireDayOrders(eq(EXEC), anyString(), eq("SIM-001"));
        verify(orderMapper, never()).expireNextOpenOrders(eq(EXEC), anyString(), isNull());
        verify(orderMapper, never()).expireDayOrders(eq(EXEC), anyString(), isNull());
    }

    @Test
    void executeWithoutAccountFilterKeepsGlobalExpiryWithNullAccountId() {
        when(orderMapper.selectCalendarIsOpen(EXEC)).thenReturn(1);
        when(orderMapper.selectOpenOrders(EXEC, null)).thenReturn(new ArrayList<>());
        when(orderMapper.selectNextOpenOrdersToExpire(EXEC, null)).thenReturn(new ArrayList<>());
        when(orderMapper.selectDayOrdersToExpire(EXEC, null)).thenReturn(new ArrayList<>());
        when(orderMapper.expireNextOpenOrders(eq(EXEC), anyString(), isNull())).thenReturn(0);
        when(orderMapper.expireDayOrders(eq(EXEC), anyString(), isNull())).thenReturn(0);
        Map<String, Object> result = service.execute("2026-12-28", "  ", "tester", new BigDecimal("0.10"));
        assertEquals(0, result.get("scanned"));
        verify(orderMapper).expireNextOpenOrders(eq(EXEC), anyString(), isNull());
        verify(orderMapper).expireDayOrders(eq(EXEC), anyString(), isNull());
        verify(orderMapper).selectNextOpenOrdersToExpire(EXEC, null);
        verify(orderMapper).selectDayOrdersToExpire(EXEC, null);
    }

    // ==================== amend ====================

    @Test
    void amendRiskRejectedDoesNotUpdate() {
        stubOrderRow(limitOrderRow(new BigDecimal("10.0000"), 1000, true));
        when(portfolioRiskService.check(eq("PF-PAPER"), any(RiskCheckRequest.class))).thenReturn(deny());
        OrderAmendRequest req = new OrderAmendRequest();
        req.setPrice(new BigDecimal("10.5"));
        req.setQty(1200);
        BizException ex = assertThrows(BizException.class, () -> service.amend("ORD-LIMIT-1", req, "tester"));
        assertTrue(ex.getMessage().contains("风控试算未通过"), ex.getMessage());
        verify(orderMapper, never()).updateOrderPrice(anyString(), any());
        verify(orderMapper, never()).updateOrderQty(anyString(), anyInt());
        ArgumentCaptor<RiskCheckRequest> checkCap = ArgumentCaptor.forClass(RiskCheckRequest.class);
        verify(portfolioRiskService).check(eq("PF-PAPER"), checkCap.capture());
        assertEquals(1200, checkCap.getValue().getQty());
        assertEquals(0, new BigDecimal("10.5000").compareTo(checkCap.getValue().getPrice()));
    }

    @Test
    void amendRiskAllowedUpdatesPriceAndQty() {
        stubOrderRow(limitOrderRow(new BigDecimal("10.0000"), 1000, true));
        stubAccountInstrument();
        when(portfolioRiskService.check(eq("PF-PAPER"), any(RiskCheckRequest.class))).thenReturn(allow());
        OrderAmendRequest req = new OrderAmendRequest();
        req.setPrice(new BigDecimal("10.5"));
        req.setQty(1200);
        service.amend("ORD-LIMIT-1", req, "tester");
        ArgumentCaptor<RiskCheckRequest> checkCap = ArgumentCaptor.forClass(RiskCheckRequest.class);
        verify(portfolioRiskService).check(eq("PF-PAPER"), checkCap.capture());
        assertEquals(1200, checkCap.getValue().getQty());
        assertEquals(0, new BigDecimal("10.5000").compareTo(checkCap.getValue().getPrice()));
        verify(orderMapper).updateOrderPrice("ORD-LIMIT-1", new BigDecimal("10.5000"));
        verify(orderMapper).updateOrderQty("ORD-LIMIT-1", 1200);
        verify(tradeOpsService).log(eq("tester"), eq("ORDER_AMENDED"), eq("TRADE_ORDER"), eq("ORD-LIMIT-1"), anyString());
    }

    @Test
    void amendPriceOnlyKeepsExistingQtyForRiskCheck() {
        stubOrderRow(limitOrderRow(new BigDecimal("10.0000"), 1000, true));
        when(portfolioRiskService.check(eq("PF-PAPER"), any(RiskCheckRequest.class))).thenReturn(allow());
        OrderAmendRequest req = new OrderAmendRequest();
        req.setPrice(new BigDecimal("9.5"));
        service.amend("ORD-LIMIT-1", req, "tester");
        ArgumentCaptor<RiskCheckRequest> checkCap = ArgumentCaptor.forClass(RiskCheckRequest.class);
        verify(portfolioRiskService).check(eq("PF-PAPER"), checkCap.capture());
        assertEquals(1000, checkCap.getValue().getQty());
        assertEquals(0, new BigDecimal("9.5000").compareTo(checkCap.getValue().getPrice()));
        verify(orderMapper).updateOrderPrice("ORD-LIMIT-1", new BigDecimal("9.5000"));
        verify(orderMapper, never()).updateOrderQty(anyString(), anyInt());
    }

    @Test
    void amendWithoutPortfolioKeepsLegacyNoRiskCheck() {
        stubOrderRow(limitOrderRow(new BigDecimal("10.0000"), 1000, false));
        OrderAmendRequest req = new OrderAmendRequest();
        req.setPrice(new BigDecimal("9.5"));
        service.amend("ORD-LIMIT-1", req, "tester");
        verify(portfolioRiskService, never()).check(anyString(), any());
        verify(orderMapper).updateOrderPrice("ORD-LIMIT-1", new BigDecimal("9.5000"));
    }

    @Test
    void amendMarketQtyOnlyPassesNullPriceToRiskCheck() {
        Map<String, Object> row = limitOrderRow(null, 1000, true);
        row.put("orderType", "MARKET");
        stubOrderRow(row);
        stubAccountInstrument();
        when(portfolioRiskService.check(eq("PF-PAPER"), any(RiskCheckRequest.class))).thenReturn(allow());
        OrderAmendRequest req = new OrderAmendRequest();
        req.setQty(500);
        service.amend("ORD-LIMIT-1", req, "tester");
        ArgumentCaptor<RiskCheckRequest> checkCap = ArgumentCaptor.forClass(RiskCheckRequest.class);
        verify(portfolioRiskService).check(eq("PF-PAPER"), checkCap.capture());
        assertEquals(500, checkCap.getValue().getQty());
        assertNull(checkCap.getValue().getPrice());
        verify(orderMapper).updateOrderQty("ORD-LIMIT-1", 500);
        verify(orderMapper, never()).updateOrderPrice(anyString(), any());
    }
}
