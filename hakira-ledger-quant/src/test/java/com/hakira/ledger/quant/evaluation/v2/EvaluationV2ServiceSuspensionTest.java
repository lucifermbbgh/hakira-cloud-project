package com.hakira.ledger.quant.evaluation.v2;

import com.hakira.common.exception.BizException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EvaluationV2ServiceSuspensionTest {
    private static Map<String, Object> m(Object... kv) {
        Map<String, Object> x = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) x.put(String.valueOf(kv[i]), kv[i + 1]);
        return x;
    }
    private static LocalDate ld(String s) { return LocalDate.parse(s); }
    private static Date sqlDate(String s) { return Date.valueOf(LocalDate.parse(s)); }
    private static Map<String, Object> fill(String date) {
        return m("trade_date", sqlDate(date), "code", "AAA", "side", "BUY", "qty", "100", "amount", "1000",
                "commission", "0", "stamp_duty", "0", "transfer_fee", "0");
    }
    private static Map<String, BigDecimal> closes(boolean hasClose) {
        Map<String, BigDecimal> x = new LinkedHashMap<>();
        if (hasClose) {
            x.put("AAA|2026-01-02", new BigDecimal("10.00"));
            x.put("AAA|2026-01-05", new BigDecimal("10.00"));
        }
        x.put("AAA|2026-01-07", new BigDecimal("999.00")); // future value must never be used
        return x;
    }
    private static Map<LocalDate, BigDecimal> index() {
        Map<LocalDate, BigDecimal> x = new LinkedHashMap<>();
        for (String dt : List.of("2026-01-02", "2026-01-05", "2026-01-06")) x.put(ld(dt), new BigDecimal("100"));
        return x;
    }

    private EvaluationV2Service service(EvaluationV2Repository repo) { return new EvaluationV2Service(repo); }

    private EvaluationV2Repository stubbed(boolean priorCloseExists) {
        EvaluationV2Repository repo = mock(EvaluationV2Repository.class);
        when(repo.findAccount("A")).thenReturn(m("initial_cash", 1000, "cash_total", 1000));
        when(repo.firstFillDate("A")).thenReturn(ld("2026-01-05"));
        when(repo.lastFillDate("A")).thenReturn(ld("2026-01-06"));
        when(repo.previousTradingDate(ld("2026-01-05"))).thenReturn(ld("2026-01-02"));
        when(repo.tradingDates(any(), any())).thenReturn(List.of(ld("2026-01-02"), ld("2026-01-05"), ld("2026-01-06")));
        when(repo.findBenchmark(anyString())).thenReturn(m("index_code", "IDX-000300"));
        when(repo.listFills(eq("A"), eq(ld("2026-01-06")))).thenReturn(List.of(fill("2026-01-05")));
        when(repo.dailyCloses(anyCollection(), eq(ld("2026-01-02")), eq(ld("2026-01-06")))).thenReturn(closes(priorCloseExists));
        Map<String, BigDecimal> prior = new LinkedHashMap<>();
        if (priorCloseExists) prior.put("AAA", new BigDecimal("10.00"));
        when(repo.latestClosesOnOrBefore(anyCollection(), eq(ld("2026-01-02")))).thenReturn(prior);
        when(repo.indexCloses(eq("IDX-000300"), eq(ld("2026-01-02")), eq(ld("2026-01-06")))).thenReturn(index());
        when(repo.capitalFlows(anyString(), any())).thenReturn(List.of());
        return repo;
    }

    @Test
    @SuppressWarnings("unchecked")
    void suspendedHoldingCarriesLastCloseAndIgnoresFutureClose() {
        Map<String, Object> out = service(stubbed(true)).evaluate("A", "2026-01-05", "2026-01-06", "IDX-000300", BigDecimal.ZERO);
        assertEquals("OK", out.get("status"));
        assertEquals(2, ((Number) out.get("sampleDays")).intValue());
        assertTrue(((List<String>) out.get("warnings")).contains("SUSPENDED_CLOSE_CARRIED_FORWARD"));
        assertFalse(((List<String>) out.get("warnings")).contains("MISSING_CLOSE_FOR_HELD_POSITION"));
        Map<String, Object> dq = (Map<String, Object>) out.get("dataQuality");
        assertEquals(1, ((Number) dq.get("carriedForwardCloseCount")).intValue());
        assertEquals(0, ((Number) dq.get("missingCloseCount")).intValue());
        List<Map<String, Object>> daily = (List<Map<String, Object>>) out.get("daily");
        assertEquals(1000.0, ((BigDecimal) daily.get(daily.size() - 1).get("equity")).doubleValue(), 0.0001);
    }

    @Test
    @SuppressWarnings("unchecked")
    void contributionAlreadyInInitialCashIsOpeningCapitalNotBlockingFlow() {
        EvaluationV2Repository repo = stubbed(true);
        when(repo.capitalFlows(anyString(), any())).thenReturn(List.of(m("entry_date", sqlDate("2026-01-06"), "voucher_no", "PZ-T", "entry_id", "E-T",
                "subject_code", "4001", "amount", new BigDecimal("1000"), "description", "追加资金 TEST")));
        Map<String, Object> out = service(repo).evaluate("A", "2026-01-05", "2026-01-06", "IDX-000300", BigDecimal.ZERO);
        assertEquals("OK", out.get("status"));
        List<Map<String, Object>> flows = (List<Map<String, Object>>) out.get("capitalFlows");
        assertEquals("CAPITAL_ALREADY_IN_INITIAL_CASH_NOT_NEW_FLOW", flows.get(0).get("treatment"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void missingCloseWithNoPriorCloseStillFailsInsteadOfZero() {
        Map<String, Object> out = service(stubbed(false)).evaluate("A", "2026-01-05", "2026-01-06", "IDX-000300", BigDecimal.ZERO);
        assertEquals("INSUFFICIENT_DATA", out.get("status"));
        assertTrue(((List<String>) out.get("warnings")).contains("MISSING_CLOSE_FOR_HELD_POSITION"));
        assertNull(out.get("metrics"));
        assertEquals(0, ((Number) out.get("sampleDays")).intValue());
    }

    @Test
    @SuppressWarnings("unchecked")
    void fromDateBeforeFirstFillClampsToFirstFillAndMatchesExplicitRange() {
        EvaluationV2Service svc = service(stubbed(true));
        Map<String, Object> explicit = svc.evaluate("A", "2026-01-05", "2026-01-06", "IDX-000300", BigDecimal.ZERO);
        Map<String, Object> clamped = svc.evaluate("A", "2026-01-01", "2026-01-06", "IDX-000300", BigDecimal.ZERO);

        assertEquals("OK", clamped.get("status"));
        assertEquals("2026-01-05", clamped.get("fromDate"));
        assertEquals("2026-01-01", clamped.get("requestedFromDate"));
        assertEquals(true, clamped.get("fromDateClamped"));
        assertTrue(String.valueOf(clamped.get("fromDateClampNote")).contains("首笔成交日"));
        assertTrue(((List<String>) clamped.get("warnings")).contains("FROM_DATE_CLAMPED_TO_FIRST_FILL"));
        assertFalse(((List<String>) explicit.get("warnings")).contains("FROM_DATE_CLAMPED_TO_FIRST_FILL"));
        assertEquals(explicit.get("metrics"), clamped.get("metrics"));
        assertEquals(explicit.get("daily"), clamped.get("daily"));
        assertEquals(explicit.get("sampleDays"), clamped.get("sampleDays"));
    }

    @Test
    void toBeforeFromUsesChineseBusinessMessageWithoutRawCode() {
        BizException e = assertThrows(BizException.class,
                () -> service(stubbed(true)).evaluate("A", "2026-01-05", "2026-01-02", "IDX-000300", BigDecimal.ZERO));
        assertTrue(e.getMessage().contains("评价结束日不能早于评价开始日"));
        assertFalse(e.getMessage().contains("EVAL_V2_"));
    }
}
