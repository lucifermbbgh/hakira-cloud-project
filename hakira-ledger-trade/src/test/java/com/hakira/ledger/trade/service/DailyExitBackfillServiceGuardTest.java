package com.hakira.ledger.trade.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.trade.mapper.DailyExitBackfillMapper;
import com.hakira.ledger.trade.mapper.TradeMapper;
import com.hakira.ledger.trade.mapper.TradeOrderMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** PHASE3-18: SIM-QTEST-03 is the allowed IT-services second-round account; 04/05 stay rejected. */
class DailyExitBackfillServiceGuardTest {
    private static Map<String,Object> run(String account) {
        Map<String,Object> r = new LinkedHashMap<>();
        r.put("runId", "R-ACC");
        r.put("status", "DONE");
        r.put("accountId", account);
        r.put("parentDecisionId", "P-ACC");
        r.put("exitDecisionId", "E-ACC");
        r.put("tradeDate", "2026-01-06");
        return r;
    }

    private static DailyExitBackfillService service(DailyExitBackfillMapper backfill, TradeOrderMapper orders) {
        return new DailyExitBackfillService(backfill, mock(TradeMapper.class), orders,
                mock(TradeBookingService.class), mock(TradeOpsService.class), new ObjectMapper());
    }

    private static Map<String,Object> body() {
        Map<String,Object> b = new LinkedHashMap<>();
        b.put("runId", "R-ACC");
        b.put("confirm", "EXECUTE_DAILY_BACKFILL");
        b.put("reason", "PHASE3-18 daily-exit guard unit test");
        return b;
    }

    @Test
    void allowsSimQtest03PastGuard() {
        DailyExitBackfillMapper backfill = mock(DailyExitBackfillMapper.class);
        TradeOrderMapper orders = mock(TradeOrderMapper.class);
        when(backfill.selectRun("R-ACC")).thenReturn(run("SIM-QTEST-03"));
        when(orders.selectCalendarIsOpen(LocalDate.of(2026, 1, 6))).thenReturn(1);
        when(backfill.selectParentDecision("P-ACC")).thenReturn(null);
        BizException ex = assertThrows(BizException.class, () -> service(backfill, orders).execute(body(), "tester"));
        assertTrue(ex.getMessage().contains("父买入决策不存在"), ex.getMessage());
        assertFalse(ex.getMessage().contains("只可回补"), ex.getMessage());
    }

    @Test
    void rejects04And05Still() {
        for (String denied : new String[]{"SIM-QTEST-04", "SIM-QTEST-05"}) {
            DailyExitBackfillMapper backfill = mock(DailyExitBackfillMapper.class);
            TradeOrderMapper orders = mock(TradeOrderMapper.class);
            when(backfill.selectRun("R-ACC")).thenReturn(run(denied));
            BizException ex = assertThrows(BizException.class, () -> service(backfill, orders).execute(body(), "tester"));
            assertTrue(ex.getMessage().contains("只可回补"), ex.getMessage());
            verifyNoInteractions(orders);
        }
    }
}
