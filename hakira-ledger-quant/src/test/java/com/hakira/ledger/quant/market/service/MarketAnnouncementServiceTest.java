package com.hakira.ledger.quant.market.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.market.mapper.MarketAnnouncementMapper;
import com.hakira.ledger.quant.market.mapper.MarketQuoteMapper;
import com.hakira.ledger.quant.market.mapper.MarketWatchlistMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** PHASE3-04 B2 MarketAnnouncementService：默认排除 NOT_LINKED、详情 links/quoteContext/actions、POC 字段、无情绪字段扫描。 */
class MarketAnnouncementServiceTest extends SurefireWarmupBase {
    private static final String ROLES = "ALERT_VIEW,WATCHLIST_MANAGE,ANNOUNCEMENT_REVIEW";
    private MarketAnnouncementMapper mapper;
    private MarketWatchlistMapper watchlistMapper;
    private MarketQuoteMapper quoteMapper;
    private MarketWatchlistService watchlistService;
    private MarketSessionResolver sessionResolver;
    private MarketAnnouncementService service;

    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    private static Map<String, Object> ann() {
        return row("announcementKey", "ANN-abc", "source", "CNINFO", "sourceAnnouncementId", "1224905574",
                "title", "关于股份回购的公告", "url", "http://www.cninfo.com.cn/new/disclosure/detail?id=1",
                "pdfUrl", null, "publishedAt", LocalDateTime.of(2026, 12, 25, 0, 0),
                "publishedAtPrecision", "DATE", "category", "REGULATORY", "categoryMethod", "KEYWORD_V1",
                "categoryRuleVersion", "1.0", "excerpt", null, "codesJson", "[\"600000\",\"510300\",\"999999\"]",
                "firstFetchedAt", LocalDateTime.of(2026, 12, 27, 9, 0, 1),
                "firstVisibleAt", LocalDateTime.of(2026, 12, 27, 9, 0, 2),
                "latestFetchedAt", LocalDateTime.of(2026, 12, 27, 9, 0, 1),
                "latestContentHash", "a".repeat(64), "latestRevisionNo", 1, "latestEventId", "ANN-1",
                "reviewStatus", "PENDING_REVIEW", "pendingSince", LocalDateTime.of(2026, 12, 27, 9, 0, 2),
                "reviewedBy", null, "reviewedAt", null, "reviewNote", null);
    }

    private static Map<String, Object> link(String code, String status, String role) {
        return row("announcementKey", "ANN-abc", "code", code, "linkStatus", status, "linkRole", role,
                "holdingsJson", "[{\"accountId\":\"SIM-001\",\"qtyTotal\":600,\"costPrice\":\"10.580000\"}]",
                "watchJson", null, "why", "持有：SIM-001 600 股", "linkedAt", LocalDateTime.of(2026, 12, 27, 9, 0, 2),
                "misassociatedBy", null, "misassociatedAt", null, "misassociatedReason", null,
                "name", "浦发银行", "market", "SSE", "assetType", "STOCK");
    }

    @BeforeEach
    void setUp() {
        mapper = mock(MarketAnnouncementMapper.class);
        watchlistMapper = mock(MarketWatchlistMapper.class);
        quoteMapper = mock(MarketQuoteMapper.class);
        watchlistService = mock(MarketWatchlistService.class);
        sessionResolver = mock(MarketSessionResolver.class);
        Clock clock = Clock.fixed(Instant.parse("2026-12-27T02:00:00Z"), ZoneId.of("Asia/Shanghai"));
        service = new MarketAnnouncementService(mapper, watchlistMapper, quoteMapper, watchlistService,
                sessionResolver, new ObjectMapper(), clock);
        when(sessionResolver.resolve(any())).thenReturn(row("sessionPhase", "NON_TRADING_DAY", "calendarCovered", true));
        when(watchlistService.effectiveItems()).thenReturn(List.of());
        when(watchlistMapper.listInstruments()).thenReturn(List.of(
                row("code", "600000", "name", "浦发银行", "market", "SSE", "assetType", "STOCK")));
        when(watchlistMapper.countActiveManual("600000")).thenReturn(0);
        when(mapper.listLinks("ANN-abc")).thenReturn(List.of(link("600000", "ACTIVE", "HOLDING"),
                link("510300", "MISASSOCIATED", "WATCHLIST")));
        when(quoteMapper.selectLatestSnapshot("600000", null)).thenReturn(row("eventId", "MQ-1", "code", "600000",
                "tradeDate", java.time.LocalDate.of(2026, 12, 25), "price", new BigDecimal("10.9000"),
                "prevClose", new BigDecimal("10.8100"), "changePct", new BigDecimal("0.8300"), "volume", 100L,
                "amount", new BigDecimal("1.00"), "high", new BigDecimal("11.00"), "low", new BigDecimal("10.81"),
                "limitUp", new BigDecimal("11.89"), "limitDown", new BigDecimal("9.73"), "halted", null,
                "quoteTime", LocalDateTime.of(2026, 12, 25, 16, 11, 51),
                "fetchedAt", LocalDateTime.of(2026, 12, 25, 16, 12, 2), "source", "EASTMONEY_PUSH2", "isPoc", 1,
                "stale", 0, "staleReason", null, "visibleAt", LocalDateTime.of(2026, 12, 25, 16, 12, 3),
                "receivedAt", LocalDateTime.of(2026, 12, 25, 16, 12, 2), "isReplay", 0));
        when(mapper.listReviewActions("ANN-abc")).thenReturn(List.of());
        when(mapper.listRevisions("ANN-abc")).thenReturn(List.of());
    }

    private static void keyScan(Object o, Set<String> keys) {
        if (o instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                keys.add(String.valueOf(e.getKey()));
                keyScan(e.getValue(), keys);
            }
        } else if (o instanceof List<?> l) {
            for (Object x : l) keyScan(x, keys);
        }
    }

    @SuppressWarnings("unchecked")
    @Test
    void listDefaultsExcludeUnlinkedAndBuildsLinkCounts() {
        when(mapper.countAnnouncements(anyList(), isNull(), isNull(), isNull())).thenReturn(1L);
        when(mapper.listAnnouncements(anyList(), isNull(), isNull(), isNull(), eq(20), eq(0)))
                .thenReturn(List.of(ann()));
        Map<String, Object> data = service.list(null, null, null, null, null, null, null, ROLES);
        assertEquals("CNINFO", data.get("source"));
        assertEquals(true, data.get("isPoc"));
        assertNotNull(data.get("notice"));
        assertEquals(1L, data.get("total"));
        Map<String, Object> it = ((List<Map<String, Object>>) data.get("items")).get(0);
        assertEquals("ANN-abc", it.get("announcementKey"));
        assertEquals(1, it.get("revisionNo"));
        assertEquals("PENDING_REVIEW", it.get("reviewStatus"));
        assertEquals(List.of("600000", "510300", "999999"), it.get("codes"));
        assertEquals(1, it.get("linkCount"));
        assertEquals(List.of("600000"), it.get("linkedCodes"));
        org.mockito.ArgumentCaptor<List<String>> cap = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(mapper).countAnnouncements(cap.capture(), isNull(), isNull(), isNull());
        assertEquals(List.of("PENDING_REVIEW", "REVIEWED", "MISASSOCIATED"), cap.getValue());

        when(mapper.countAnnouncements(anyList(), isNull(), isNull(), isNull())).thenReturn(0L);
        when(mapper.listAnnouncements(anyList(), isNull(), isNull(), isNull(), eq(20), eq(0))).thenReturn(List.of());
        service.list(null, null, null, null, "true", null, null, ROLES);
        verify(mapper, org.mockito.Mockito.times(2)).countAnnouncements(cap.capture(), isNull(), isNull(), isNull());
        assertTrue(cap.getValue().contains("NOT_LINKED"));
        assertThrows(BizException.class, () -> service.list("NOPE", null, null, null, null, null, null, ROLES));
        assertThrows(BizException.class, () -> service.list(null, null, null, null, null, 101, 0, ROLES));
        assertThrows(BizException.class, () -> service.list(null, null, null, null, null, 20, -1, ROLES));
        assertThrows(BizException.class, () -> service.list(null, null, null, null, null, null, null, "QUANT_VIEW"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void detailHasLinksQuoteContextActionsAndNoSentimentFields() {
        when(mapper.selectAnnouncement("ANN-abc")).thenReturn(ann());
        Map<String, Object> data = service.detail("ANN-abc", ROLES);
        assertEquals("ANN-abc", data.get("announcementKey"));
        assertEquals("CNINFO", data.get("source"));
        assertEquals(true, data.get("isPoc"));
        assertNotNull(data.get("notice"));
        assertEquals(List.of("600000", "510300", "999999"), data.get("codes"));
        assertEquals(List.of("510300", "999999"), data.get("unmappedCodes"));
        List<Map<String, Object>> links = (List<Map<String, Object>>) data.get("links");
        assertEquals(2, links.size());
        assertEquals("HOLDING", links.get(0).get("linkRole"));
        assertEquals(1, ((List<?>) links.get(0).get("holdings")).size());
        assertEquals("MISASSOCIATED", links.get(1).get("linkStatus"));
        assertEquals(0, ((List<?>) data.get("inferences")).size());
        assertNotNull(data.get("inferenceNotice"));
        Map<String, Object> ev = (Map<String, Object>) data.get("evidence");
        assertNull(ev.get("sectorComparison"));
        assertEquals(2, ((List<?>) ev.get("quoteContext")).size());
        Map<String, Object> qc = ((List<Map<String, Object>>) ev.get("quoteContext")).get(0);
        assertNotNull(qc.get("snapshot"));
        assertEquals("CLOSED_MARKET", qc.get("freshness"));
        List<Map<String, Object>> actions = (List<Map<String, Object>>) data.get("actions");
        Map<String, Object> byAction = new LinkedHashMap<>();
        for (Map<String, Object> a : actions) byAction.put((String) a.get("action"), a);
        assertEquals(true, ((Map<String, Object>) byAction.get("OPEN_ORIGINAL")).get("allowed"));
        assertEquals(true, ((Map<String, Object>) byAction.get("MARK_REVIEWED")).get("allowed"));
        assertEquals(true, ((Map<String, Object>) byAction.get("MARK_MISASSOCIATED")).get("allowed"));
        assertEquals(true, ((Map<String, Object>) byAction.get("ADD_TO_WATCHLIST")).get("allowed"));
        assertEquals(false, ((Map<String, Object>) byAction.get("CREATE_DECISION_DRAFT")).get("allowed"));
        assertFalse(byAction.containsKey("REOPEN_REVIEW"));
        Set<String> keys = new HashSet<>();
        keyScan(data, keys);
        assertFalse(keys.contains("sentimentScore"));
        assertFalse(keys.contains("targetPrice"));
        assertFalse(keys.contains("forecast"));
        when(mapper.selectAnnouncement("ANN-none")).thenReturn(null);
        assertThrows(BizException.class, () -> service.detail("ANN-none", ROLES));
    }

    @SuppressWarnings("unchecked")
    @Test
    void summaryCountsAndCoverage() {
        when(mapper.countByReviewStatus()).thenReturn(List.of(
                row("reviewStatus", "PENDING_REVIEW", "cnt", 2L),
                row("reviewStatus", "REVIEWED", "cnt", 1L),
                row("reviewStatus", "MISASSOCIATED", "cnt", 0L),
                row("reviewStatus", "NOT_LINKED", "cnt", 5L)));
        Map<String, Object> stock = new LinkedHashMap<>();
        stock.put("code", "600000"); stock.put("market", "SSE"); stock.put("assetType", "STOCK");
        Map<String, Object> etf = new LinkedHashMap<>();
        etf.put("code", "510300"); etf.put("market", "SSE"); etf.put("assetType", "ETF");
        when(watchlistService.effectiveItems()).thenReturn(List.of(stock, etf));
        Map<String, Object> data = service.summary(ROLES);
        assertEquals("CNINFO", data.get("source"));
        assertEquals(true, data.get("isPoc"));
        assertNotNull(data.get("notice"));
        assertEquals(2L, data.get("pendingReview"));
        assertEquals(1L, data.get("reviewed"));
        assertEquals(0L, data.get("misassociated"));
        assertEquals(5L, data.get("notLinked"));
        assertEquals("STOCK_ONLY", ((Map<?, ?>) data.get("coverage")).get("mode"));
        assertEquals(List.of("510300"), ((List<?>) ((Map<?, ?>) data.get("coverage")).get("uncoveredCodes")));
    }
}
