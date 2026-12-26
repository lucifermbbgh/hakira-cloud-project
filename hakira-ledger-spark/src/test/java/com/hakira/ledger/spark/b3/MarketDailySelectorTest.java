package com.hakira.ledger.spark.b3;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MarketDailySelectorTest {
    private static final LocalDate T = LocalDate.of(2026, 12, 25);
    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 12, 25, 18, 0);

    private static MarketQuoteRow quote(String code, String eventId, LocalDateTime quoteTime, LocalDateTime visibleAt) {
        return quote(code, eventId, quoteTime, visibleAt, false);
    }

    private static MarketQuoteRow quote(String code, String eventId, LocalDateTime quoteTime, LocalDateTime visibleAt, boolean stale) {
        return new MarketQuoteRow(eventId, code, quoteTime.toLocalDate(), new BigDecimal("10.00"),
                new BigDecimal("9.80"), new BigDecimal("1.0"), 100L, new BigDecimal("1000.00"),
                new BigDecimal("10.20"), new BigDecimal("9.90"), new BigDecimal("11.00"), new BigDecimal("9.00"),
                0, quoteTime, quoteTime.plusSeconds(5), visibleAt, "EASTMONEY_PUSH2", true, stale, null, false);
    }

    @Test
    void selectLatestIsDeterministicByQuoteTimeThenVisibleThenEventId() {
        LocalDateTime qt = LocalDateTime.of(2026, 12, 25, 15, 0);
        MarketQuoteRow a = quote("600000", "E-A", qt, qt.plusSeconds(2));
        MarketQuoteRow b = quote("600000", "E-B", qt, qt.plusSeconds(1));
        MarketQuoteRow c = quote("600000", "E-C", qt.plusSeconds(1), qt.plusSeconds(3));
        MarketQuoteRow d = quote("600000", "E-D", qt, qt.plusSeconds(2));
        List<MarketQuoteRow> sel = MarketDailySelector.selectLatest(List.of(a, b, c, d));
        assertEquals(1, sel.size()); assertEquals("E-C", sel.get(0).eventId());

        MarketQuoteRow e = quote("600000", "E-Z", qt.plusSeconds(1), qt.plusSeconds(3));
        assertEquals("E-Z", MarketDailySelector.selectLatest(List.of(c, e)).get(0).eventId());
    }

    @Test
    void inScopeAndMissingCodesAreSorted() {
        List<MarketQuoteRow> rows = List.of(quote("600000", "E1", AS_OF, AS_OF),
                quote("510300", "E2", AS_OF, AS_OF), quote("000001", "E3", AS_OF, AS_OF));
        List<MarketQuoteRow> scoped = MarketDailySelector.inScope(rows, List.of("600000", "510300"));
        assertEquals(2, scoped.size());
        List<MarketQuoteRow> sel = MarketDailySelector.selectLatest(scoped);
        assertEquals(List.of("510300", "600000"), sel.stream().map(MarketQuoteRow::code).toList());
        assertEquals(List.of("000001", "159915"),
                MarketDailySelector.missingCodes(List.of("000001", "159915", "510300"), sel));
    }

    @Test
    void checksumV2CoversScopeMissingSelectedAndVersions() {
        MarketQuoteRow q = quote("600000", "E1", AS_OF, AS_OF);
        String base = MarketDailySelector.checksum(T, AS_OF, List.of("600000"), List.of(), List.of(q));
        assertNotNull(base); assertEquals(64, base.length()); assertTrue(base.matches("[0-9a-f]{64}"));
        assertEquals(base, MarketDailySelector.checksum(T, AS_OF, List.of("600000"), List.of(), List.of(q)));

        String scopeAdded = MarketDailySelector.checksum(T, AS_OF, List.of("600000", "510300"), List.of("510300"), List.of(q));
        assertNotEquals(base, scopeAdded, "selected 不变但 scope/missing 变必须改变 checksum");
        String missingChanged = MarketDailySelector.checksum(T, AS_OF, List.of("600000"), List.of("510300"), List.of(q));
        assertNotEquals(base, missingChanged);
        String dateChanged = MarketDailySelector.checksum(T.plusDays(1), AS_OF, List.of("600000"), List.of(), List.of(q));
        assertNotEquals(base, dateChanged);
        String asOfChanged = MarketDailySelector.checksum(T, AS_OF.plusSeconds(1), List.of("600000"), List.of(), List.of(q));
        assertNotEquals(base, asOfChanged);
    }

    @Test
    void metadataMatchesComparesScopeListsAndVersions() {
        Map<String, Object> refs = MarketDailySelector.sourceRefs(T, AS_OF,
                LocalDateTime.of(2026, 12, 25, 18, 5), List.of("600000", "510300"), List.of());
        assertTrue(MarketDailySelector.metadataMatches(refs, List.of("510300", "600000"), List.of()));
        assertFalse(MarketDailySelector.metadataMatches(refs, List.of("600000"), List.of("510300")));
        Map<String, Object> oldVersion = new LinkedHashMap<>(refs);
        oldVersion.put("checksumVersion", "OLD");
        assertFalse(MarketDailySelector.metadataMatches(oldVersion, List.of("510300", "600000"), List.of()));
        Map<String, Object> noList = new LinkedHashMap<>(refs); noList.remove("scopeCodes");
        assertFalse(MarketDailySelector.metadataMatches(noList, List.of("510300", "600000"), List.of()));
        assertFalse(MarketDailySelector.metadataMatches(null, List.of("600000"), List.of()));
    }

    @Test
    void sourceRefsCarriesDisplayMetadataAndSnapshotIdLengthIsBounded() {
        Map<String, Object> refs = MarketDailySelector.sourceRefs(T, AS_OF,
                LocalDateTime.of(2026, 12, 25, 18, 5), List.of("600000"), List.of("510300"));
        assertEquals(B3Constants.CHECKSUM_VERSION, refs.get("checksumVersion"));
        assertEquals(B3Constants.QUALITY_RULES_VERSION, refs.get("qualityRulesVersion"));
        assertEquals("WATCH_UNIVERSE", refs.get("coverageScope")); assertEquals(Boolean.TRUE, refs.get("notFullMarket"));
        assertEquals("2026-12-25T18:05:00.000+08:00", refs.get("scopeCapturedAt"));
        String sid = MarketDailySelector.snapshotId(T, AS_OF);
        assertTrue(sid.startsWith("SNP-MARKET_QUOTE_DAILY-20261225-")); assertTrue(sid.length() <= 48);
    }
}
