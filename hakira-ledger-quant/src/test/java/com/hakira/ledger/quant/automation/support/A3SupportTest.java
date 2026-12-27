package com.hakira.ledger.quant.automation.support;

import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import static org.junit.jupiter.api.Assertions.*;

/** A3 IDs/time/canonical/lock 名字基本契约。 */
class A3SupportTest {
    @Test void idsAndTimeFitColumns() {
        String dr = A3Ids.dailyRunId(java.time.LocalDate.of(2026,12,28));
        assertTrue(dr.matches("QDR-20261228-[0-9a-f]{8}"));
        String run = A3Ids.runId(dr, "DECISION_CREATE");
        assertTrue(run.length() <= 48 && run.startsWith("QPR-20261228-"));
        String at = A3Ids.attemptId(dr, "DECISION_CREATE", 2);
        assertTrue(at.length() <= 48 && at.endsWith("-0002"));
        assertEquals("2026-12-28T09:30:00.000+08:00", A3Time.iso(A3Time.atOpen(java.time.LocalDate.of(2026,12,28))));
    }
    @Test void canonicalIsStableAndOrderInsensitive() {
        java.util.Map<String,Object> a = new java.util.LinkedHashMap<>(); a.put("b", java.util.List.of(2,1)); a.put("a", "x");
        java.util.Map<String,Object> b = new java.util.LinkedHashMap<>(); b.put("a", "x"); b.put("b", java.util.List.of(2,1));
        assertEquals(A3Canonical.sha256(a), A3Canonical.sha256(b));
        assertEquals(64, A3Canonical.sha256(a).length());
    }
    @Test void lockNameFitsMySqlLimit() {
        String n = A3Lock.lockName("P3_A3_DAILY_DEFAULT", java.time.LocalDate.of(2026,12,28));
        assertEquals(26, n.length()); assertTrue(n.length() <= 64); assertTrue(n.startsWith("hakira:a3:"));
    }
}
