package com.hakira.ledger.spark.b3;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class B3OptionsTest {
    @Test
    void auditOptionsAndRejectUnknownAsOf() {
        B3Options.AuditOptions o = B3Options.parseAudit(new String[]{"--tradeDate", "2026-12-25", "--triggeredBy", "tester"});
        assertEquals(LocalDate.of(2026, 12, 25), o.tradeDate()); assertEquals("tester", o.triggeredBy());
        assertThrows(IllegalArgumentException.class, () -> B3Options.parseAudit(new String[]{"--tradeDate", "2026-12-25", "--asOf", "2026-12-25T18:00:00+08:00"}));
        assertThrows(IllegalArgumentException.class, () -> B3Options.parseAudit(new String[]{"--tradeDate", "bad"}));
    }

    @Test
    void marketAsOfParsesOffsetToShanghaiAndDefaultsNull() {
        B3Options.MarketOptions o = B3Options.parseMarket(new String[]{"--tradeDate", "2026-12-25", "--asOf", "2026-12-25T10:00:00Z"});
        assertEquals(LocalDateTime.of(2026, 12, 25, 18, 0), o.asOf());
        assertEquals(LocalDateTime.of(2026, 12, 25, 18, 0), B3Time.parseAsOf("2026-12-25 18:00:00"));
        assertNull(B3Options.parseMarket(new String[]{"--tradeDate", "2026-12-25"}).asOf());
    }

    @Test
    void reconcileStrictBooleanAndTriggeredByTruncation() {
        assertTrue(B3Options.parseReconcile(new String[]{"--tradeDate", "2026-12-25", "--strict"}).strict());
        assertFalse(B3Options.parseReconcile(new String[]{"--tradeDate", "2026-12-25", "--strict=false"}).strict());
        String longUser = "x".repeat(100);
        assertEquals(64, B3Options.triggeredBy(longUser).length());
        assertFalse(B3Options.triggeredBy(null).isBlank());
        assertThrows(IllegalArgumentException.class, () -> B3Options.parseReconcile(new String[]{"--tradeDate", "2026-12-25", "--strict=maybe"}));
    }
}
