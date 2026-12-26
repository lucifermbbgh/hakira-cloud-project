package com.hakira.ledger.trade.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.ledger.trade.dto.FillEventRequest;
import com.hakira.ledger.trade.mapper.TradeEventMapper;
import com.hakira.ledger.trade.mapper.TradeMapper;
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
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** PHASE3-01：TradeBookingService.book(req, op, tradeTime) 重载 —— 缺省 15:00 兼容，委托链传 09:30。 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TradeBookingServiceTradeTimeTest {

    @Mock private TradeMapper tradeMapper;
    @Mock private TradeEventMapper tradeEventMapper;
    @Mock private ObjectMapper objectMapper;
    @Mock private PortfolioRiskService portfolioRiskService;
    @InjectMocks private TradeBookingService service;

    private static FillEventRequest fill() {
        FillEventRequest req = new FillEventRequest();
        req.setFillId("FILL-T-1");
        req.setOrderId("ORD-T-1");
        req.setAccountId("SIM-001");
        req.setCode("600036");
        req.setSide("BUY");
        req.setPrice(new BigDecimal("10.00"));
        req.setQty(100);
        req.setAmount(new BigDecimal("1000.00"));
        req.setCommission(new BigDecimal("5.00"));
        req.setStampDuty(BigDecimal.ZERO);
        req.setTransferFee(BigDecimal.ZERO);
        req.setTradeDate("2026-12-28");
        return req;
    }

    private void stubBooking() throws Exception {
        when(tradeMapper.selectLink("FILL-T-1")).thenReturn(null);
        when(tradeMapper.countFill("FILL-T-1")).thenReturn(0);
        when(tradeMapper.selectPeriodStatus("202612")).thenReturn("OPEN");
        when(tradeMapper.selectPosition("SIM-001", "600036")).thenReturn(null);
        when(tradeMapper.selectAccount("SIM-001")).thenAnswer(inv -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("cash_total", new BigDecimal("100000.00"));
            return m;
        });
        when(objectMapper.writeValueAsString(any())).thenReturn("{}");
        when(portfolioRiskService.onFill("SIM-001")).thenReturn(0);
    }

    private LocalDateTime captureTradeTime() {
        ArgumentCaptor<LocalDateTime> cap = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(tradeMapper).insertFill(eq("FILL-T-1"), eq("ORD-T-1"), eq("SIM-001"), eq("600036"), eq("BUY"),
                any(), anyInt(), any(), any(), any(), any(), any(), eq(LocalDate.of(2026, 12, 28)), cap.capture());
        return cap.getValue();
    }

    @Test
    void twoArgLegacyBookDefaultsTo1500() throws Exception {
        stubBooking();
        Map<String, Object> result = service.book(fill(), "tester");
        assertFalse(Boolean.TRUE.equals(result.get("duplicate")));
        assertEquals(LocalDateTime.of(2026, 12, 28, 15, 0), captureTradeTime());
    }

    @Test
    void threeArgBookUsesGiven0930() throws Exception {
        stubBooking();
        service.book(fill(), "tester", LocalDateTime.of(2026, 12, 28, 9, 30));
        assertEquals(LocalDateTime.of(2026, 12, 28, 9, 30), captureTradeTime());
    }

    @Test
    void duplicateFillStillReturnsLinkBeforeTradeTimeHandling() throws Exception {
        when(tradeMapper.selectLink("FILL-T-1")).thenReturn(Map.of("entryId", "E-9", "voucherNo", "PZ-9"));
        Map<String, Object> result = service.book(fill(), "tester", LocalDateTime.of(2026, 12, 28, 9, 30));
        assertEquals(true, result.get("duplicate"));
        assertEquals("E-9", result.get("entryId"));
        verify(tradeMapper, org.mockito.Mockito.never()).insertFill(anyString(), anyString(), anyString(), anyString(),
                anyString(), any(), anyInt(), any(), any(), any(), any(), any(), any(), any());
    }
}
