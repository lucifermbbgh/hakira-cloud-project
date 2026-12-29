package com.hakira.ledger.trade.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.ledger.trade.mapper.TradeEventMapper;
import com.hakira.ledger.trade.mapper.TradeMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TradeBookingServicePnlSummaryTest {
    @Mock private TradeMapper tradeMapper;
    @Mock private TradeEventMapper tradeEventMapper;
    @Mock private ObjectMapper objectMapper;
    @Mock private PortfolioRiskService portfolioRiskService;
    @InjectMocks private TradeBookingService service;

    @Test
    void aggregatesPnlDailyNetAndFeesAndReportsActualRange() {
        Map<String,Object> r1 = new LinkedHashMap<>(); r1.put("tradeDate", "2026-12-01"); r1.put("realizedGross", new BigDecimal("0")); r1.put("fees", new BigDecimal("35.51"));
        Map<String,Object> r2 = new LinkedHashMap<>(); r2.put("tradeDate", "2026-12-07"); r2.put("realizedGross", new BigDecimal("2090.50")); r2.put("fees", new BigDecimal("211.45"));
        when(tradeMapper.pnlDaily("2026-12-01", "2026-12-17", "SIM-QTEST-01")).thenReturn(List.of(r1, r2));
        Map<String,Object> s = service.pnlSummary("2026-12-01", "2026-12-17", "SIM-QTEST-01");
        assertEquals("SIM-QTEST-01", s.get("accountId"));
        assertEquals(2, s.get("days"));
        assertEquals("2026-12-01", s.get("actualFromDate"));
        assertEquals("2026-12-07", s.get("actualToDate"));
        assertEquals(new BigDecimal("1843.54"), s.get("cumulativeNetPnl"));
        assertEquals(new BigDecimal("246.96"), s.get("cumulativeFees"));
        assertEquals(new BigDecimal("2090.50"), s.get("realizedGross"));
    }
}
