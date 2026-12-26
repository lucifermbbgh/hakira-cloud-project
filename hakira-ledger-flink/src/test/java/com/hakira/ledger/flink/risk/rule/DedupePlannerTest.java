package com.hakira.ledger.flink.risk.rule;

import com.hakira.ledger.flink.risk.model.AlertRuleSpec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PHASE3-03 B1: DedupePlanner 纯函数（抑制优先/活跃累计/终态重开/累计/新 cycle/边界）。 */
class DedupePlannerTest {
    private static final long NOW = 1_800_000_000_000L;
    private static final long MIN = 60_000L;

    private static DedupePlanner.Latest latest(String status, int cycle, long lastSeenMs) {
        return new DedupePlanner.Latest("ALT-1", status, cycle, lastSeenMs, 2, 1);
    }

    @Test
    void noLatestAndNoSuppressionCreatesNewCycleOne() {
        DedupePlanner.Decision d = DedupePlanner.decide(null, null, RiskRuleCatalog.require("STREAM-001"), NOW);
        assertEquals(DedupePlanner.Kind.NEW, d.kind);
        assertNull(d.alertId);
        assertEquals(1, d.cycleNo);
        assertEquals(1, d.nextOccurrenceCount);
        assertEquals(0, d.nextReopenCount);
    }

    @Test
    void activeAlertAccumulatesWithoutStatusChangeForAllNonTerminalStatuses() {
        for (String status : new String[]{"OPEN", "ACKNOWLEDGED", "IN_PROGRESS", "PENDING_REVIEW"}) {
            DedupePlanner.Decision d = DedupePlanner.decide(latest(status, 1, NOW - 10 * MIN), null,
                    RiskRuleCatalog.require("STREAM-001"), NOW);
            assertEquals(DedupePlanner.Kind.ACCUMULATE_ACTIVE, d.kind, status);
            assertEquals("ALT-1", d.alertId);
            assertEquals(3, d.nextOccurrenceCount);
            assertEquals(1, d.nextReopenCount);
            assertEquals(status, d.previousStatus);
        }
    }

    @Test
    void terminalWithinWindowReopensForHighRulesAndAccumulatesForMediumRules() {
        DedupePlanner.Decision r = DedupePlanner.decide(latest("RESOLVED", 1, NOW - 59 * MIN), null,
                RiskRuleCatalog.require("STREAM-001"), NOW);
        assertEquals(DedupePlanner.Kind.REOPEN, r.kind);
        assertEquals("ALT-1", r.alertId);
        assertEquals(2, r.nextReopenCount);
        assertEquals(3, r.nextOccurrenceCount);
        assertEquals("RESOLVED", r.previousStatus);

        DedupePlanner.Decision a = DedupePlanner.decide(latest("RESOLVED", 1, NOW - 59 * MIN), null,
                RiskRuleCatalog.require("BIG_AMOUNT"), NOW);
        assertEquals(DedupePlanner.Kind.ACCUMULATE_TERMINAL, a.kind);
        assertEquals("ALT-1", a.alertId);
        assertEquals(1, a.nextReopenCount);
        assertEquals(3, a.nextOccurrenceCount);
    }

    @Test
    void terminalOutsideDedupeWindowCreatesNextCycle() {
        for (String status : new String[]{"RESOLVED", "FALSE_POSITIVE", "DUPLICATE", "OVERRIDDEN"}) {
            DedupePlanner.Decision d = DedupePlanner.decide(latest(status, 4, NOW - 61 * MIN), null,
                    RiskRuleCatalog.require("STREAM-001"), NOW);
            assertEquals(DedupePlanner.Kind.NEW, d.kind, status);
            assertEquals(5, d.cycleNo);
            assertNull(d.alertId);
            assertEquals(1, d.nextOccurrenceCount);
        }
    }

    @Test
    void dedupeWindowBoundaryIsInclusiveAtExactlyWindowMs() {
        AlertRuleSpec rule = RiskRuleCatalog.require("STREAM-001"); // 60m
        DedupePlanner.Decision at = DedupePlanner.decide(latest("RESOLVED", 1, NOW - 60 * MIN), null, rule, NOW);
        assertEquals(DedupePlanner.Kind.REOPEN, at.kind, "== window => still inside");
        DedupePlanner.Decision past = DedupePlanner.decide(latest("RESOLVED", 1, NOW - 60 * MIN - 1), null, rule, NOW);
        assertEquals(DedupePlanner.Kind.NEW, past.kind, "+1ms => new cycle");
        assertEquals(2, past.cycleNo);
    }

    @Test
    void suppressionHasHighestPriorityRegardlessOfAlertStatus() {
        DedupePlanner.Suppression sup = new DedupePlanner.Suppression("ASP-1", NOW + 300_000L);
        for (String status : new String[]{"OPEN", "ACKNOWLEDGED", "IN_PROGRESS", "PENDING_REVIEW",
                "RESOLVED", "FALSE_POSITIVE", "DUPLICATE", "OVERRIDDEN"}) {
            DedupePlanner.Decision d = DedupePlanner.decide(latest(status, 1, NOW - 10 * MIN), sup,
                    RiskRuleCatalog.require("STREAM-001"), NOW);
            assertEquals(DedupePlanner.Kind.SUPPRESSED, d.kind, status);
            assertEquals("ALT-1", d.alertId);
            assertEquals(3, d.nextOccurrenceCount, "suppressed hits still count occurrence");
            assertEquals(1, d.nextReopenCount);
        }
    }

    @Test
    void suppressionWithNoLatestIsTreatedAsNoSuppressionAndCreatesNew() {
        DedupePlanner.Suppression sup = new DedupePlanner.Suppression("ASP-1", NOW + 300_000L);
        DedupePlanner.Decision d = DedupePlanner.decide(null, sup, RiskRuleCatalog.require("STREAM-001"), NOW);
        assertEquals(DedupePlanner.Kind.NEW, d.kind);
        assertEquals(1, d.cycleNo);
    }

    @Test
    void terminalStatusPredicate() {
        assertTrue(DedupePlanner.isTerminal("RESOLVED"));
        assertTrue(DedupePlanner.isTerminal("FALSE_POSITIVE"));
        assertTrue(DedupePlanner.isTerminal("DUPLICATE"));
        assertTrue(DedupePlanner.isTerminal("OVERRIDDEN"));
        assertFalse(DedupePlanner.isTerminal("OPEN"));
        assertFalse(DedupePlanner.isTerminal("ACKNOWLEDGED"));
        assertFalse(DedupePlanner.isTerminal("IN_PROGRESS"));
        assertFalse(DedupePlanner.isTerminal("PENDING_REVIEW"));
    }
}
