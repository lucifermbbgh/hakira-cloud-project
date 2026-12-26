package com.hakira.ledger.spark.b3;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MarketQualityRulesTest {
    private static final LocalDate T = LocalDate.of(2026, 12, 25);
    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 12, 25, 18, 0);
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 25, 18, 5);
    private static final LocalDateTime QT = LocalDateTime.of(2026, 12, 25, 14, 55);

    private static MarketQuoteRow quote(String code, String eventId, BigDecimal price, BigDecimal high,
                                       BigDecimal low, LocalDateTime qt, LocalDateTime ft, Long volume,
                                       LocalDate td, boolean stale) {
        return new MarketQuoteRow(eventId, code, td, price, new BigDecimal("9.80"), new BigDecimal("1.0"),
                volume, new BigDecimal("1000.00"), high, low, new BigDecimal("11.00"), new BigDecimal("9.00"),
                0, qt, ft, ft, "EASTMONEY_PUSH2", true, stale, null, false);
    }

    private static MarketQuoteRow good(String code, String eventId, boolean stale) {
        return quote(code, eventId, new BigDecimal("10.00"), new BigDecimal("10.20"), new BigDecimal("9.90"),
                QT, QT.plusSeconds(5), 100L, T, stale);
    }

    private static MarketQualityFacts facts(List<MarketQuoteRow> slice, List<MarketQuoteRow> selected,
                                           List<String> missing, int scopeCount, boolean existingPublished,
                                           boolean metadataMatches, String existingChecksum, String checksum,
                                           MarketSourceState sourceState, LocalDateTime asOf) {
        return new MarketQualityFacts(T, asOf, NOW, scopeCount, slice, selected, missing,
                existingPublished, metadataMatches, existingChecksum, checksum, sourceState);
    }

    private static MarketQualityFacts goodFacts() {
        MarketQuoteRow q = good("600000", "E1", false);
        return facts(List.of(q), List.of(q), List.of(), 1, false, false, null, "new-sum",
                new MarketSourceState(false, null, null), AS_OF);
    }

    @Test
    void sevenRulesAllPassForValidFacts() {
        List<MarketQualityResult> rs = MarketQualityRules.evaluate(goodFacts());
        assertEquals(List.of("MARKET_AS_OF_VALID", "MARKET_HAS_QUOTES", "MARKET_SCOPE_COVERAGE",
                "MARKET_FIELD_VALID", "MARKET_STALE_PRESENT", "MARKET_SOURCE_DEGRADED",
                "MARKET_SNAPSHOT_REPRODUCIBLE"), rs.stream().map(MarketQualityResult::ruleCode).toList());
        assertTrue(rs.stream().allMatch(r -> "PASS".equals(r.status())));
        assertEquals("PASS", MarketQualityRules.overall(rs));
        assertNotNull(rs.get(0).toMap().get("checkedCount"));
    }

    @Test
    void asOfRangeAndEmptyQuotesAreFail() {
        MarketQuoteRow q = good("600000", "E1", false);
        List<MarketQualityResult> early = MarketQualityRules.evaluate(facts(List.of(q), List.of(q), List.of(), 1,
                false, false, null, "sum", new MarketSourceState(false, null, null), T.atStartOfDay().minusSeconds(1)));
        assertEquals("FAIL", early.get(0).status()); assertEquals("FAIL", MarketQualityRules.overall(early));
        List<MarketQualityResult> empty = MarketQualityRules.evaluate(facts(List.of(), List.of(), List.of("600000"), 1,
                false, false, null, "sum", new MarketSourceState(false, null, null), AS_OF));
        assertEquals("FAIL", empty.get(1).status()); assertEquals(1, empty.get(2).failedCount());
    }

    @Test
    void invalidFieldsAndNullPriceSemantics() {
        MarketQuoteRow q = good("600000", "E1", false);
        assertNull(MarketQualityRules.firstInvalidReason(q));
        MarketQuoteRow nullPrice = quote("600000", "E1", null, null, null, QT, QT.plusSeconds(5), 100L, T, false);
        assertNull(MarketQualityRules.firstInvalidReason(nullPrice));
        MarketQuoteRow zero = quote("600000", "E1", BigDecimal.ZERO, new BigDecimal("10.20"), new BigDecimal("9.90"),
                QT, QT.plusSeconds(5), 100L, T, false);
        assertEquals("price_not_positive", MarketQualityRules.firstInvalidReason(zero));
        MarketQuoteRow badHighLow = quote("600000", "E1", new BigDecimal("10.00"), new BigDecimal("9.00"), new BigDecimal("9.90"),
                QT, QT.plusSeconds(5), 100L, T, false);
        assertEquals("high_lt_low", MarketQualityRules.firstInvalidReason(badHighLow));
        MarketQuoteRow outside = quote("600000", "E1", new BigDecimal("10.50"), new BigDecimal("10.20"), new BigDecimal("9.90"),
                QT, QT.plusSeconds(5), 100L, T, false);
        assertEquals("price_outside_high_low", MarketQualityRules.firstInvalidReason(outside));
        MarketQuoteRow badDate = quote("600000", "E1", new BigDecimal("10.00"), new BigDecimal("10.20"), new BigDecimal("9.90"),
                QT, QT.plusSeconds(5), 100L, T.plusDays(1), false);
        assertEquals("trade_date_not_quote_date", MarketQualityRules.firstInvalidReason(badDate));
        MarketQuoteRow badFetch = quote("600000", "E1", new BigDecimal("10.00"), new BigDecimal("10.20"), new BigDecimal("9.90"),
                QT, QT.minusSeconds(61), 100L, T, false);
        assertEquals("quote_time_after_fetch", MarketQualityRules.firstInvalidReason(badFetch));
    }

    @Test
    void staleCoverageAndSourceAreWarnNotFail() {
        MarketQuoteRow q = good("600000", "E1", true);
        MarketQualityFacts f = facts(List.of(q), List.of(q), List.of("510300"), 2, false, false, null, "sum",
                new MarketSourceState(true, "2026-12-25T18:00:00.000+08:00", "TIMEOUT"), AS_OF);
        List<MarketQualityResult> rs = MarketQualityRules.evaluate(f);
        assertEquals("WARN", rs.get(2).status()); assertEquals("WARN", rs.get(4).status()); assertEquals("WARN", rs.get(5).status());
        assertEquals("WARN", MarketQualityRules.overall(rs));
        MarketQualityFacts missingSource = facts(List.of(q), List.of(q), List.of(), 1, false, false, null, "sum", null, AS_OF);
        List<MarketQualityResult> rs2 = MarketQualityRules.evaluate(missingSource);
        assertEquals("WARN", rs2.get(5).status()); assertTrue(rs2.get(5).detail().contains("stateMissing"));
    }

    @Test
    void reproducibleOnlyWhenPublishedMetadataMatchesAndChecksumDiffers() {
        MarketQuoteRow q = good("600000", "E1", false);
        MarketQualityFacts diff = facts(List.of(q), List.of(q), List.of(), 1, true, true, "old", "new",
                new MarketSourceState(false, null, null), AS_OF);
        List<MarketQualityResult> rs = MarketQualityRules.evaluate(diff);
        assertEquals("FAIL", rs.get(6).status()); assertEquals("FAIL", MarketQualityRules.overall(rs));
        MarketQualityFacts metaMismatch = facts(List.of(q), List.of(q), List.of(), 1, true, false, "old", "new",
                new MarketSourceState(false, null, null), AS_OF);
        assertEquals("PASS", MarketQualityRules.evaluate(metaMismatch).get(6).status());
        MarketQualityFacts same = facts(List.of(q), List.of(q), List.of(), 1, true, true, "new", "new",
                new MarketSourceState(false, null, null), AS_OF);
        assertEquals("PASS", MarketQualityRules.evaluate(same).get(6).status());
        assertFalse(MarketQualityRules.evaluate(diff).stream().allMatch(r -> "PASS".equals(r.status())));
    }
}
