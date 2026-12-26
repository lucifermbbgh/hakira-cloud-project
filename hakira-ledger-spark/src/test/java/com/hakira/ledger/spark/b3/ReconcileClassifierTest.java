package com.hakira.ledger.spark.b3;

import com.hakira.ledger.spark.b3.ReconcileClassifier.EventFact;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReconcileClassifierTest {
    private static final LocalDateTime CUTOFF = LocalDateTime.of(2026, 12, 25, 18, 5);
    private static final LocalDateTime FIRST_LIVE = LocalDateTime.of(2026, 12, 25, 18, 0);
    private static final long GRACE_MS = 120000L;

    private static EventFact live(String id, int hh, int mm, int ss) {
        return new EventFact(id, LocalDateTime.of(2026, 12, 25, hh, mm, ss), false);
    }

    private static EventFact replay(String id, int hh, int mm, int ss) {
        return new EventFact(id, LocalDateTime.of(2026, 12, 25, hh, mm, ss), true);
    }

    @Test
    void pureReplayIsItsOwnReasonNotLiveTrigger() {
        ReconcileClassifier.Decision d = ReconcileClassifier.classifyBatchOnly(
                ReconcileClassifier.BIG_AMOUNT, List.of(), List.of(replay("E-REPLAY", 16, 0, 0)),
                CUTOFF, FIRST_LIVE, GRACE_MS, Set.of());
        assertEquals(ReconcileClassifier.REPLAY_ONLY_EVENT, d.reasonCode()); assertTrue(d.explained());
        assertTrue(ReconcileClassifier.explanation(d.reasonCode()).contains("replay"));
        // replay-only wins even if no LIVE start exists
        ReconcileClassifier.Decision noStart = ReconcileClassifier.classifyBatchOnly(
                ReconcileClassifier.FILL_WITHOUT_VOUCHER, List.of(), List.of(replay("E-R2", 16, 0, 0)),
                CUTOFF, null, GRACE_MS, Set.of());
        assertEquals(ReconcileClassifier.REPLAY_ONLY_EVENT, noStart.reasonCode());
    }

    @Test
    void liveJobsAndEmptyEvents() {
        assertEquals(ReconcileClassifier.STREAM_LIVE_NOT_STARTED,
                ReconcileClassifier.classifyBatchOnly(ReconcileClassifier.BIG_AMOUNT, List.of(), List.of(),
                        CUTOFF, null, GRACE_MS, Set.of()).reasonCode());
        assertEquals(ReconcileClassifier.NO_ORDER_FILLED_EVENT,
                ReconcileClassifier.classifyBatchOnly(ReconcileClassifier.BIG_AMOUNT, List.of(), List.of(),
                        CUTOFF, FIRST_LIVE, GRACE_MS, Set.of()).reasonCode());
        ReconcileClassifier.Decision cash = ReconcileClassifier.classifyBatchOnly(
                ReconcileClassifier.NEGATIVE_CASH, List.of(), List.of(), CUTOFF, FIRST_LIVE, GRACE_MS, Set.of());
        assertEquals(ReconcileClassifier.EVENT_TRIGGERED_ONLY, cash.reasonCode()); assertTrue(cash.explained());
    }

    @Test
    void beforeLiveStartWinsOverSkipAndGrace() {
        List<EventFact> before = List.of(live("E-OLD", 17, 59, 0));
        ReconcileClassifier.Decision d = ReconcileClassifier.classifyBatchOnly(
                ReconcileClassifier.FILL_WITHOUT_VOUCHER, before, List.of(), CUTOFF, FIRST_LIVE,
                GRACE_MS, Set.of("E-OLD"));
        assertEquals(ReconcileClassifier.BEFORE_LIVE_START, d.reasonCode()); assertTrue(d.explained());
    }

    @Test
    void gracePendingIsSafeLowerBoundAndOnlyForFillRule() {
        List<EventFact> withinGrace = List.of(live("E-NEW", 18, 3, 30));
        ReconcileClassifier.Decision fill = ReconcileClassifier.classifyBatchOnly(
                ReconcileClassifier.FILL_WITHOUT_VOUCHER, withinGrace, List.of(), CUTOFF, FIRST_LIVE,
                GRACE_MS, Set.of());
        assertEquals(ReconcileClassifier.GRACE_PENDING, fill.reasonCode()); assertTrue(fill.explained());
        ReconcileClassifier.Decision big = ReconcileClassifier.classifyBatchOnly(
                ReconcileClassifier.BIG_AMOUNT, withinGrace, List.of(), CUTOFF, FIRST_LIVE,
                GRACE_MS, Set.of());
        assertEquals(ReconcileClassifier.UNEXPLAINED, big.reasonCode()); assertFalse(big.explained());
    }

    @Test
    void liveSkipExplainsOnlyOutsideGraceAndNotForReplay() {
        List<EventFact> outsideGrace = List.of(live("E-OLD2", 18, 2, 59));
        ReconcileClassifier.Decision skipped = ReconcileClassifier.classifyBatchOnly(
                ReconcileClassifier.FILL_WITHOUT_VOUCHER, outsideGrace, List.of(), CUTOFF, FIRST_LIVE,
                GRACE_MS, Set.of("E-OLD2"));
        assertEquals(ReconcileClassifier.STREAM_EVAL_SKIPPED, skipped.reasonCode()); assertTrue(skipped.explained());
        assertEquals(ReconcileClassifier.UNEXPLAINED, ReconcileClassifier.classifyBatchOnly(
                ReconcileClassifier.FILL_WITHOUT_VOUCHER, outsideGrace, List.of(), CUTOFF, FIRST_LIVE,
                GRACE_MS, Set.of()).reasonCode());
        // replay is not treated as an event in liveEvents by caller contract; even if passed as replay it never gets live reasons
        assertEquals(ReconcileClassifier.REPLAY_ONLY_EVENT, ReconcileClassifier.classifyBatchOnly(
                ReconcileClassifier.BIG_AMOUNT, List.of(), List.of(replay("E-R3", 18, 4, 0)),
                CUTOFF, FIRST_LIVE, GRACE_MS, Set.of("E-R3")).reasonCode());
    }

    @Test
    void streamOnlyStatesAndOverallStatus() {
        assertEquals(ReconcileClassifier.BATCH_SUBJECT_MISSING,
                ReconcileClassifier.classifyStreamOnly(ReconcileClassifier.CurrentState.MISSING).reasonCode());
        ReconcileClassifier.Decision changed = ReconcileClassifier.classifyStreamOnly(
                ReconcileClassifier.CurrentState.PREDICATE_FALSE);
        assertEquals(ReconcileClassifier.STATE_CHANGED_AFTER_STREAM, changed.reasonCode()); assertTrue(changed.explained());
        ReconcileClassifier.Decision unknown = ReconcileClassifier.classifyStreamOnly(
                ReconcileClassifier.CurrentState.PREDICATE_TRUE);
        assertEquals(ReconcileClassifier.UNEXPLAINED, unknown.reasonCode()); assertFalse(unknown.explained());
        assertEquals("CONSISTENT", ReconcileClassifier.overallStatus(0, 0));
        assertEquals("NEEDS_REVIEW", ReconcileClassifier.overallStatus(2, 1));
        assertEquals("EXPLAINED", ReconcileClassifier.overallStatus(2, 0));
        assertEquals("NEEDS_REVIEW", ReconcileClassifier.overallStatusForAll(List.of("EXPLAINED", "NEEDS_REVIEW")));
        assertEquals("CONSISTENT", ReconcileClassifier.overallStatusForAll(List.of("CONSISTENT", "CONSISTENT")));
    }
}
