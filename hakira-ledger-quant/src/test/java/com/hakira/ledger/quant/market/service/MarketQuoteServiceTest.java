package com.hakira.ledger.quant.market.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.market.mapper.MarketQuoteMapper;
import com.hakira.ledger.quant.market.mapper.MarketSummaryMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** PHASE3-04 B2 MarketQuoteService/Session：Clock 2027-01-04 UNKNOWN、freshness 边界、asOf、POC 字段扫描。 */
class MarketQuoteServiceTest extends SurefireWarmupBase {
    private static final String ROLES = "ALERT_VIEW";
    private static final ZoneId SH = ZoneId.of("Asia/Shanghai");
    private MarketWatchlistService watchlist;
    private MarketQuoteMapper quoteMapper;
    private MarketSummaryMapper summaryMapper;
    private MarketQuoteService service;

    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    private static Map<String, Object> baseItem() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", "600000"); m.put("name", "浦发银行"); m.put("market", "SSE"); m.put("assetType", "STOCK");
        m.put("inScope", true); m.put("sources", List.of("HOLDING")); m.put("holdings", List.of());
        m.put("manual", null); m.put("thresholds", row("alertBelowPrice", null));
        return m;
    }

    private static Map<String, Object> snap(LocalDate tradeDate, LocalDateTime quoteTime, int stale) {
        return row("eventId", "MQ-1", "code", "600000", "tradeDate", tradeDate,
                "price", new BigDecimal("9.7500"), "prevClose", new BigDecimal("10.5800"),
                "changePct", new BigDecimal("5.000000"), "volume", 401138L, "amount", new BigDecimal("438503617.00"),
                "high", new BigDecimal("11.0000"), "low", new BigDecimal("10.8100"),
                "limitUp", new BigDecimal("11.8900"), "limitDown", new BigDecimal("9.7300"), "halted", null,
                "quoteTime", quoteTime, "fetchedAt", quoteTime.plusSeconds(10), "source", "EASTMONEY_PUSH2",
                "isPoc", 1, "stale", stale, "staleReason", stale == 1 ? "SOURCE_MARKED_STALE" : null,
                "receivedAt", quoteTime.plusSeconds(10), "visibleAt", quoteTime.plusSeconds(11), "isReplay", 0);
    }

    private void init(Clock clock) {
        watchlist = mock(MarketWatchlistService.class);
        quoteMapper = mock(MarketQuoteMapper.class);
        summaryMapper = mock(MarketSummaryMapper.class);
        MarketSessionResolver resolver = new MarketSessionResolver(summaryMapper);
        service = new MarketQuoteService(watchlist, quoteMapper, summaryMapper, resolver, new ObjectMapper(), clock);
        when(watchlist.effectiveItems()).thenReturn(List.of(baseItem()));
        when(summaryMapper.listSourceStates()).thenReturn(List.of());
        when(summaryMapper.selectCalendarMaxDate()).thenReturn(LocalDate.of(2026, 12, 31));
    }

    @SuppressWarnings("unchecked")
    @Test
    void fixedClock20270104CalendarUncoveredGivesUnknownAndAsOfNotRejected() {
        Clock clock = Clock.fixed(Instant.parse("2027-01-04T02:00:00Z"), SH);
        init(clock);
        when(quoteMapper.selectLatestSnapshot(eq("600000"), any())).thenReturn(
                snap(LocalDate.of(2027, 1, 4), LocalDateTime.of(2027, 1, 4, 9, 59, 0), 0));
        Map<String, Object> data = service.list(null, null, "2027-01-04T10:00:00+08:00", null, null, ROLES);
        assertEquals("UNKNOWN", data.get("sessionPhase"));
        assertEquals(false, data.get("calendarCovered"));
        assertEquals("2027-01-04T10:00:00.000+08:00", data.get("asOf"));
        assertEquals("EASTMONEY_PUSH2", data.get("source"));
        assertEquals(true, data.get("isPoc"));
        assertNotNull(data.get("notice"));
        Map<String, Object> it = ((List<Map<String, Object>>) data.get("items")).get(0);
        assertEquals("UNKNOWN", it.get("freshness"));
        assertEquals("UNKNOWN", it.get("sessionPhase"));
        assertEquals(false, it.get("stale"));
        Map<String, Object> s = (Map<String, Object>) it.get("snapshot");
        assertEquals("9.7500", s.get("price"));
        assertEquals("5.0000", s.get("changePct"));
        assertEquals("438503617.00", s.get("amount"));
        assertEquals("LOT", s.get("volumeUnit"));
        assertEquals(true, s.get("isPoc"));
        assertEquals("EASTMONEY_PUSH2", s.get("source"));
        assertFalse(s.containsKey("stale") && "0".equals(s.get("stale")));
        assertNotNull(s.get("quoteTime"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void freshnessBoundariesAndStaleFilter() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-28T02:00:00Z"), SH); // 2026-12-28 10:00 Shanghai
        init(clock);
        when(summaryMapper.selectCalendarIsOpen(LocalDate.of(2026, 12, 28))).thenReturn(1);
        LocalDate d = LocalDate.of(2026, 12, 28);
        // age == 300s → FRESH（边界）
        when(quoteMapper.selectLatestSnapshot(eq("600000"), any())).thenReturn(snap(d, LocalDateTime.of(2026, 12, 28, 9, 55, 0), 0));
        Map<String, Object> data = service.list(null, null, null, null, null, ROLES);
        assertEquals("OPEN", data.get("sessionPhase"));
        Map<String, Object> it = ((List<Map<String, Object>>) data.get("items")).get(0);
        assertEquals("FRESH", it.get("freshness"));
        assertEquals(false, it.get("stale"));
        assertNull(it.get("staleReason"));
        assertEquals(300L, ((Number) it.get("dataAgeSeconds")).longValue());
        assertEquals(290L, ((Number) it.get("fetchedAgeSeconds")).longValue());
        // 301s → STALE/QUOTE_TIME_OLD
        when(quoteMapper.selectLatestSnapshot(eq("600000"), any())).thenReturn(snap(d, LocalDateTime.of(2026, 12, 28, 9, 54, 59), 0));
        data = service.list(null, null, null, null, null, ROLES);
        it = ((List<Map<String, Object>>) data.get("items")).get(0);
        assertEquals("STALE", it.get("freshness"));
        assertEquals(true, it.get("stale"));
        assertEquals("QUOTE_TIME_OLD", it.get("staleReason"));
        // stale filter
        assertEquals(1, service.list(null, "true", null, null, null, ROLES).get("total"));
        assertEquals(0, service.list(null, "false", null, null, null, ROLES).get("total"));
        // staleAtFetch → SOURCE_MARKED_STALE
        when(quoteMapper.selectLatestSnapshot(eq("600000"), any())).thenReturn(snap(d, LocalDateTime.of(2026, 12, 28, 9, 59, 59), 1));
        it = ((List<Map<String, Object>>) service.list(null, null, null, null, null, ROLES).get("items")).get(0);
        assertEquals("SOURCE_MARKED_STALE", it.get("staleReason"));
        assertEquals(true, ((Map<?, ?>) it.get("snapshot")).get("staleAtFetch"));
        // prev trading day → STALE/PREV_TRADING_DAY
        when(quoteMapper.selectLatestSnapshot(eq("600000"), any())).thenReturn(snap(LocalDate.of(2026, 12, 25), LocalDateTime.of(2026, 12, 25, 15, 0, 0), 0));
        it = ((List<Map<String, Object>>) service.list(null, null, null, null, null, ROLES).get("items")).get(0);
        assertEquals("PREV_TRADING_DAY", it.get("staleReason"));
        // OPEN + no snapshot → NO_SNAPSHOT_TODAY
        when(quoteMapper.selectLatestSnapshot(eq("600000"), any())).thenReturn(null);
        it = ((List<Map<String, Object>>) service.list(null, null, null, null, null, ROLES).get("items")).get(0);
        assertEquals("NO_SNAPSHOT_TODAY", it.get("freshness"));
        assertNull(it.get("snapshot"));
        assertNull(it.get("dataAgeSeconds"));
        // non-trading day：CLOSED_MARKET / NO_DATA
        when(summaryMapper.selectCalendarIsOpen(any())).thenReturn(null);
        when(quoteMapper.selectLatestSnapshot(eq("600000"), any())).thenReturn(snap(LocalDate.of(2026, 12, 25), LocalDateTime.of(2026, 12, 25, 15, 0, 0), 0));
        data = service.list(null, null, null, null, null, ROLES);
        assertEquals("NON_TRADING_DAY", data.get("sessionPhase"));
        it = ((List<Map<String, Object>>) data.get("items")).get(0);
        assertEquals("CLOSED_MARKET", it.get("freshness"));
        assertEquals(false, it.get("stale"));
        assertThrows(BizException.class, () -> service.list(null, "maybe", null, null, null, ROLES));
        assertThrows(BizException.class, () -> service.list(null, null, "2099-01-01T00:00:00%2B08:00", null, null, ROLES));
        assertThrows(BizException.class, () -> service.list(null, null, null, 0, null, ROLES));
        assertThrows(BizException.class, () -> service.list(null, null, null, null, -1, ROLES));
        assertThrows(BizException.class, () -> service.list("bad code!", null, null, null, null, ROLES));
        assertThrows(BizException.class, () -> service.list(null, null, null, null, null, "QUANT_VIEW"));
    }

    @Test
    void sessionResolverBoundaries() {
        MarketSummaryMapper m = mock(MarketSummaryMapper.class);
        MarketSessionResolver r = new MarketSessionResolver(m);
        when(m.selectCalendarMaxDate()).thenReturn(LocalDate.of(2026, 12, 31));
        when(m.selectCalendarIsOpen(any())).thenAnswer(inv -> {
            LocalDate d = inv.getArgument(0);
            return d.equals(LocalDate.of(2026, 12, 28)) ? 1 : null;
        });
        assertEquals("PRE_OPEN", r.resolve(LocalDateTime.of(2026, 12, 28, 9, 29, 59)).get("sessionPhase"));
        assertEquals("OPEN", r.resolve(LocalDateTime.of(2026, 12, 28, 9, 30, 0)).get("sessionPhase"));
        assertEquals("OPEN", r.resolve(LocalDateTime.of(2026, 12, 28, 11, 29, 59)).get("sessionPhase"));
        assertEquals("BREAK", r.resolve(LocalDateTime.of(2026, 12, 28, 11, 30, 0)).get("sessionPhase"));
        assertEquals("OPEN", r.resolve(LocalDateTime.of(2026, 12, 28, 13, 0, 0)).get("sessionPhase"));
        assertEquals("AFTER_CLOSE", r.resolve(LocalDateTime.of(2026, 12, 28, 15, 0, 0)).get("sessionPhase"));
        Map<String, Object> sunday = r.resolve(LocalDateTime.of(2026, 12, 27, 10, 0, 0));
        assertEquals("NON_TRADING_DAY", sunday.get("sessionPhase"));
        assertEquals(true, sunday.get("calendarCovered"));
        Map<String, Object> future = r.resolve(LocalDateTime.of(2027, 1, 4, 10, 0, 0));
        assertEquals("UNKNOWN", future.get("sessionPhase"));
        assertEquals(false, future.get("calendarCovered"));
    }
}
