package com.hakira.ledger.quant.market.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.market.mapper.MarketAnnouncementMapper;
import com.hakira.ledger.quant.market.mapper.MarketSummaryMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** PHASE3-04 B2 MarketSummaryService：watchlist/quotes/sourceHealth/alerts/announcements + POC 字段扫描。 */
class MarketSummaryServiceTest extends SurefireWarmupBase {
    private static final String ROLES = "ALERT_VIEW";
    private MarketWatchlistService watchlist;
    private MarketQuoteService quoteService;
    private MarketSummaryMapper summaryMapper;
    private MarketAnnouncementMapper announcementMapper;
    private MarketSessionResolver sessionResolver;
    private MarketSummaryService service;

    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    @BeforeEach
    void setUp() {
        watchlist = mock(MarketWatchlistService.class);
        quoteService = mock(MarketQuoteService.class);
        summaryMapper = mock(MarketSummaryMapper.class);
        announcementMapper = mock(MarketAnnouncementMapper.class);
        sessionResolver = mock(MarketSessionResolver.class);
        Clock clock = Clock.fixed(Instant.parse("2026-12-28T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
        service = new MarketSummaryService(watchlist, quoteService, summaryMapper, announcementMapper,
                sessionResolver, new ObjectMapper(), clock);
        when(sessionResolver.resolve(any())).thenReturn(row("sessionPhase", "OPEN", "calendarCovered", true));
    }

    @SuppressWarnings("unchecked")
    @Test
    void summaryAggregatesAllSectionsAndPocFields() {
        Map<String, Object> it600 = new LinkedHashMap<>();
        it600.put("code", "600000"); it600.put("market", "SSE"); it600.put("assetType", "STOCK");
        it600.put("holdings", List.of(row("accountId", "SIM-001"))); it600.put("manual", row("enabled", true));
        Map<String, Object> it510 = new LinkedHashMap<>();
        it510.put("code", "510300"); it510.put("market", "SSE"); it510.put("assetType", "ETF");
        it510.put("holdings", List.of()); it510.put("manual", row("enabled", true));
        when(watchlist.effectiveItems()).thenReturn(List.of(it600, it510));
        when(quoteService.itemsForRef(any(), isNull())).thenReturn(List.of(
                row("code", "600000", "snapshot", row("price", "9.7500"), "stale", false, "freshness", "FRESH"),
                row("code", "510300", "snapshot", null, "stale", false, "freshness", "NO_SNAPSHOT_TODAY")));
        when(summaryMapper.listSourceStates()).thenReturn(List.of(
                row("sourceKey", "EASTMONEY_PUSH2_QUOTE", "degraded", 1, "degradedSince", java.sql.Timestamp.valueOf("2026-12-28 09:50:00"),
                        "lastErrorCode", "E_QUOTE", "lastErrorMsg", "timeout", "consecutiveFailures", 3,
                        "lastOkMetaJson", "{\"codesOk\":8}"),
                row("sourceKey", "CNINFO_ANNOUNCEMENT", "degraded", 0, "consecutiveFailures", 0)));
        when(summaryMapper.listMarketFamilyAlerts()).thenReturn(List.of(
                row("status", "OPEN", "severity", "HIGH", "dueAt", LocalDateTime.of(2026, 12, 28, 9, 0)),
                row("status", "RESOLVED", "severity", "MEDIUM", "dueAt", LocalDateTime.of(2026, 12, 28, 9, 0)),
                row("status", "OPEN", "severity", "MEDIUM", "dueAt", LocalDateTime.of(2026, 12, 28, 11, 0))));
        when(announcementMapper.countByReviewStatus()).thenReturn(List.of(
                row("reviewStatus", "PENDING_REVIEW", "cnt", 2L),
                row("reviewStatus", "REVIEWED", "cnt", 1L),
                row("reviewStatus", "NOT_LINKED", "cnt", 3L)));

        Map<String, Object> data = service.summary(ROLES);
        assertEquals("2026-12-28T10:00:00.000+08:00", data.get("generatedAt"));
        assertEquals("OPEN", data.get("sessionPhase"));
        assertEquals("EASTMONEY_PUSH2+CNINFO", data.get("source"));
        assertEquals(true, data.get("isPoc"));
        assertNotNull(data.get("notice"));
        Map<String, Object> wl = (Map<String, Object>) data.get("watchlist");
        assertEquals(1, wl.get("holdingCodes"));
        assertEquals(2, wl.get("manualCodes"));
        assertEquals(2, wl.get("effectiveCodes"));
        Map<String, Object> q = (Map<String, Object>) data.get("quotes");
        assertEquals(1, q.get("withSnapshot"));
        assertEquals(0, q.get("stale"));
        assertEquals(1, q.get("noSnapshotToday"));
        assertEquals(0, q.get("noData"));
        Map<String, Object> sh = (Map<String, Object>) data.get("sourceHealth");
        Map<String, Object> sq = (Map<String, Object>) sh.get("quotes");
        assertEquals(true, sq.get("degraded"));
        assertEquals("E_QUOTE", sq.get("lastErrorCode"));
        assertEquals("timeout", sq.get("lastErrorMsg"));
        assertEquals(3, sq.get("consecutiveFailures"));
        assertEquals(8, ((Map<?, ?>) sq.get("lastOkMeta")).get("codesOk"));
        Map<String, Object> al = (Map<String, Object>) data.get("alerts");
        assertEquals(2, al.get("active"));
        assertEquals(1, al.get("overdue"));
        assertEquals(1, ((Map<?, ?>) al.get("bySeverity")).get("HIGH"));
        Map<String, Object> ann = (Map<String, Object>) data.get("announcements");
        assertEquals(2L, ann.get("pendingReview"));
        assertEquals(1L, ann.get("reviewed"));
        assertEquals(0L, ann.get("misassociated"));
        assertEquals(3L, ann.get("notLinked"));
        assertEquals("STOCK_ONLY", ((Map<?, ?>) ann.get("coverage")).get("mode"));
        assertEquals(List.of("510300"), ann.get("uncoveredCodes"));
        assertThrows(com.hakira.common.exception.BizException.class, () -> service.summary("QUANT_VIEW"));
    }

    @Test
    void emptyDatabaseDoesNotThrow() {
        when(watchlist.effectiveItems()).thenReturn(List.of());
        when(quoteService.itemsForRef(any(), isNull())).thenReturn(List.of());
        when(summaryMapper.listSourceStates()).thenReturn(List.of());
        when(summaryMapper.listMarketFamilyAlerts()).thenReturn(List.of());
        when(announcementMapper.countByReviewStatus()).thenReturn(List.of());
        Map<String, Object> data = service.summary(ROLES);
        assertEquals(0, ((Map<?, ?>) data.get("watchlist")).get("effectiveCodes"));
        assertEquals(0, ((Map<?, ?>) data.get("alerts")).get("active"));
        assertEquals(0L, ((Map<?, ?>) data.get("announcements")).get("pendingReview"));
        Map<String, Object> sq = (Map<String, Object>) ((Map<String, Object>) data.get("sourceHealth")).get("quotes");
        assertEquals(false, sq.get("degraded"));
        assertEquals(false, sq.get("present"));
        assertNull(sq.get("lastOkMeta"));
    }
}
