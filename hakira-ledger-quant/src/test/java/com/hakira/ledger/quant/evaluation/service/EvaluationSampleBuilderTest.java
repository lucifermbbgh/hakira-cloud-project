package com.hakira.ledger.quant.evaluation.service;

import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.evaluation.EvaluationFixtures;
import com.hakira.ledger.quant.evaluation.model.EvaluationInputs;
import com.hakira.ledger.quant.evaluation.model.EvaluationPlan;
import com.hakira.ledger.quant.evaluation.model.EvaluationSample;
import com.hakira.ledger.quant.evaluation.model.SampleBuildResult;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class EvaluationSampleBuilderTest extends SurefireWarmupBase {
    private final EvaluationSampleBuilder builder = new EvaluationSampleBuilder();

    private SampleBuildResult build(EvaluationPlan p, String asOf, EvaluationInputs in) {
        return builder.build(p, LocalDate.parse(asOf), in, EvaluationFixtures::nextTradingDay);
    }

    private EvaluationInputs base() {
        EvaluationInputs in = new EvaluationInputs();
        in.decisions.add(EvaluationFixtures.decision("D1", "2026-01-07", "RULE"));
        in.snapshots.put("D1", EvaluationFixtures.snapshot("2026-01-07 20:00:00"));
        in.orders.add(EvaluationFixtures.order("O1", "D1", "BUY", "2026-01-07", "2026-01-08",
                "2026-01-07 20:05:00", "2026-01-08 10:00:00", "FILLED", 100, 100));
        in.fills.add(EvaluationFixtures.fill("F1", "O1", "D1", "2026-01-08", "2026-01-08 09:30:00", 100));
        in.reviews.add(EvaluationFixtures.review("R1", "D1", "2026-01-15"));
        return in;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> m(Object o) { return (Map<String, Object>) o; }
    private static int i(Object o) { return ((Number) o).intValue(); }

    @Test
    void baseFixtureIsFormalReviewedAndCountsReconcile() {
        EvaluationPlan p = EvaluationFixtures.plan();
        SampleBuildResult r = build(p, "2026-01-20", base());
        assertEquals(1, r.samples.size());
        EvaluationSample s = r.samples.get(0);
        assertEquals("REVIEWED", s.disposition);
        assertTrue(s.formalEligible, "formal reasons: " + s.formalReasons);
        assertTrue(s.inFormalSample);
        assertTrue(s.inMetric);
        assertEquals(new BigDecimal("0.018000"), s.netReturn);
        Map<String, Object> c = r.counts;
        assertEquals(1, i(c.get("linkedCount")));
        assertEquals(1, i(c.get("frameCount")));
        assertEquals(1, i(c.get("sampleCount")));
        assertEquals(1, i(c.get("formalSampleCount")));
        assertEquals(1, i(c.get("reviewedCount")));
        assertEquals(0, i(c.get("excludedCount")));
        assertEquals(0, i(c.get("nonFormalCount")));
        assertEquals("FILLED", m(c.get("orderOutcomes")).get("filled") == null ? null : "FILLED");
        assertEquals(1, i(m(c.get("orderOutcomes")).get("filled")));
        assertEquals(1, i(m(c.get("orderOutcomes")).get("total")));
        assertIdentities(c);
        // per-source counts
        Map<String, Object> rule = m(r.countsBySource.get("RULE"));
        Map<String, Object> manual = m(r.countsBySource.get("MANUAL"));
        assertEquals(1, i(rule.get("sampleCount")));
        assertEquals(0, i(manual.get("sampleCount")));
        assertEquals(0, i(manual.get("linkedCount")));
    }

    @Test
    void frameDueNotConfirmedOutOfFrameCountsAndIdentities() {
        EvaluationPlan p = EvaluationFixtures.plan();
        EvaluationInputs in = new EvaluationInputs();
        in.decisions.add(EvaluationFixtures.decision("BEFORE_REG", "2026-01-05", "RULE")); // before registered
        Map<String, Object> d2 = EvaluationFixtures.decision("DUE_OK", "2026-01-19", "RULE");
        in.decisions.add(d2);
        in.decisions.add(EvaluationFixtures.decision("PENDING_DUE", "2026-01-20", "RULE")); // next=01-21 > asOf
        Map<String, Object> d4 = EvaluationFixtures.decision("NOT_CONFIRMED", "2026-01-07", "RULE");
        d4.put("confirmed_at", null);
        in.decisions.add(d4);
        in.decisions.add(EvaluationFixtures.decision("AFTER_WINDOW", "2026-01-21", "RULE"));
        in.decisions.add(EvaluationFixtures.decision("MANUAL_DUE", "2026-01-08", "MANUAL"));
        SampleBuildResult r = build(p, "2026-01-20", in);
        Map<String, Object> c = r.counts;
        assertEquals(6, i(c.get("linkedCount")));
        assertEquals(4, i(c.get("frameCount")));      // DUE_OK, PENDING_DUE, NOT_CONFIRMED, MANUAL_DUE
        assertEquals(1, i(c.get("pendingDueCount")));
        assertEquals(1, i(c.get("notConfirmedCount")));
        assertEquals(2, i(c.get("sampleCount")));
        assertEquals(2, i(c.get("outOfFrameCount")));
        assertEquals(2, r.samples.size());
        assertEquals(List.of("DUE_OK", "MANUAL_DUE"), r.samples.stream().map(s -> s.decisionId).toList());
        assertIdentities(c);
        Map<String, Object> manual = m(r.countsBySource.get("MANUAL"));
        assertEquals(1, i(manual.get("sampleCount")));
        assertEquals(1, i(manual.get("frameCount")));
        Map<String, Object> rule = m(r.countsBySource.get("RULE"));
        assertEquals(1, i(rule.get("sampleCount")));
        assertEquals(3, i(rule.get("frameCount")));
        for (String k : List.of("linkedCount", "frameCount", "pendingDueCount", "notConfirmedCount", "sampleCount",
                "excludedCount", "afterExclusionCount", "nonFormalCount", "formalSampleCount", "reviewedCount",
                "openCount", "noTradeCount", "cancelledCount", "outOfFrameCount")) {
            assertEquals(i(c.get(k)), i(rule.get(k)) + i(manual.get(k)), k);
        }
    }

    @Test
    void reviewAfterAsOfIsOpenReviewPendingAndExcludedFromObs() {
        EvaluationPlan p = EvaluationFixtures.plan();
        EvaluationInputs in = base();
        // asOf 2026-01-10: order filled on 01-08; review dated 01-15 > asOf
        SampleBuildResult r = build(p, "2026-01-10", in);
        EvaluationSample s = r.samples.get(0);
        assertEquals("OPEN", s.disposition);
        assertEquals("REVIEW_PENDING", s.dispositionReason);
        assertFalse(s.inMetric);
        assertNull(s.netReturn);
        assertTrue(r.warnings.stream().anyMatch(w -> "REVIEWS_AFTER_ASOF_EXCLUDED".equals(w.get("code"))));
    }

    @Test
    void asOfOrderStatusDerivationCases() {
        LocalDateTime asOfEnd = EvaluationFixtures.ldt("2026-01-20 23:59:59");
        Map<String, BigDecimal> filled = new LinkedHashMap<>();
        filled.put("O1", new BigDecimal("100"));
        Map<String, LocalDateTime> cancel = new LinkedHashMap<>();
        Map<LocalDate, LocalDateTime> exec = new LinkedHashMap<>();
        Map<String, Object> o = EvaluationFixtures.order("O1", "D1", "BUY", "2026-01-07", "2026-01-08",
                "2026-01-07 20:05:00", "2026-01-08 10:00:00", "FILLED", 100, 100);
        assertEquals("FILLED", EvaluationSampleBuilder.asOfOrderStatus(o, filled, cancel, exec, asOfEnd, null));

        // updated_at > asOfEnd + asOf fills = full → FILLED
        o.put("updated_at", "2026-01-21 10:00:00");
        assertEquals("FILLED", EvaluationSampleBuilder.asOfOrderStatus(o, filled, cancel, exec, asOfEnd, null));
        // asOf fills 0, no event, current FILLED after asOf → NEW (not FILLED)
        assertEquals("NEW", EvaluationSampleBuilder.asOfOrderStatus(o, Map.of(), cancel, exec, asOfEnd, null));
        // asOf fills 40 → PARTIALLY_FILLED
        assertEquals("PARTIALLY_FILLED", EvaluationSampleBuilder.asOfOrderStatus(o, Map.of("O1", new BigDecimal("40")), cancel, exec, asOfEnd, null));
        // ORDER_CANCELLED event (≤asOfEnd) → CANCELLED
        cancel.put("O1", EvaluationFixtures.ldt("2026-01-09 10:00:00"));
        assertEquals("CANCELLED", EvaluationSampleBuilder.asOfOrderStatus(o, Map.of(), cancel, exec, asOfEnd, null));
        cancel.clear();
        // EXPIRED via ORDER_EXECUTED ≤ asOfEnd for trade_date
        o.put("status", "EXPIRED");
        exec.put(LocalDate.parse("2026-01-08"), EvaluationFixtures.ldt("2026-01-08 15:05:00"));
        assertEquals("EXPIRED", EvaluationSampleBuilder.asOfOrderStatus(o, Map.of(), cancel, exec, asOfEnd, null));
        // REJECTED similarly
        o.put("status", "REJECTED");
        assertEquals("REJECTED", EvaluationSampleBuilder.asOfOrderStatus(o, Map.of(), cancel, exec, asOfEnd, null));
        // no executed event → remains NEW/PARTIALLY_FILLED
        exec.clear();
        assertEquals("NEW", EvaluationSampleBuilder.asOfOrderStatus(o, Map.of(), cancel, exec, asOfEnd, null));
        // updated_at ≤ asOfEnd + mismatch filledAsOf != filled_qty → INCONSISTENT
        Map<String, Object> o2 = EvaluationFixtures.order("O2", "D1", "BUY", "2026-01-07", "2026-01-08",
                "2026-01-07 20:05:00", "2026-01-08 10:00:00", "FILLED", 100, 100);
        int[] mm = new int[]{0};
        assertEquals("INCONSISTENT", EvaluationSampleBuilder.asOfOrderStatus(o2, Map.of(), cancel, exec, asOfEnd, mm));
        assertEquals(1, mm[0]);
    }

    @Test
    void futureFillDoesNotCountAsFillAsOfAndKeepsOpenActive() {
        EvaluationPlan p = EvaluationFixtures.plan();
        EvaluationInputs in = base();
        in.fills.clear();
        in.fills.add(EvaluationFixtures.fill("F1", "O1", "D1", "2026-01-16", "2026-01-16 09:30:00", 100));
        EvaluationSample s = build(p, "2026-01-10", in).samples.get(0);
        // current order FILLED(updated_at 01-08 10:00 <= asOfEnd 01-10) but filled_qty=100 vs asOf fills 0 → INCONSISTENT → OPEN
        assertEquals("OPEN", s.disposition);
        assertEquals("ORDERS_ACTIVE", s.dispositionReason);
        assertFalse(s.formalEligible == false && s.inMetric);
    }

    @Test
    void exclusionRulesAreAppliedWithoutDeletingSamples() {
        EvaluationPlan p = EvaluationFixtures.plan();
        EvaluationInputs in = base();
        in.decisions.get(0).put("backfill", 1);
        SampleBuildResult r = build(p, "2026-01-20", in);
        EvaluationSample s = r.samples.get(0);
        assertTrue(s.excluded);
        assertTrue(s.exclusionReasons.contains("BACKFILL"));
        assertEquals(1, i(r.counts.get("sampleCount")));
        assertEquals(1, i(r.counts.get("excludedCount")));
        assertEquals(1, i(m(r.counts.get("excludedByReason")).get("BACKFILL")));
        assertFalse(s.inFormalSample);
        assertIdentities(r.counts);

        // excludeCancelled
        EvaluationPlan p2 = EvaluationFixtures.plan();
        EvaluationInputs in2 = new EvaluationInputs();
        Map<String, Object> c = EvaluationFixtures.decision("C1", "2026-01-07", "RULE");
        c.put("status", "CANCELLED"); c.put("cancelled_at", "2026-01-08 10:00:00");
        in2.decisions.add(c);
        SampleBuildResult r2 = build(p2, "2026-01-20", in2);
        assertEquals("CANCELLED", r2.samples.get(0).disposition);
        assertTrue(r2.samples.get(0).excluded);
        assertTrue(r2.samples.get(0).exclusionReasons.contains("CANCELLED"));
        assertEquals(1, i(m(r2.counts.get("excludedByReason")).get("CANCELLED")));

        // manual override: latest audit DEVIATION; excludeManualOverride=false → not excluded but flag set
        EvaluationInputs in3 = base();
        in3.audits.add(EvaluationFixtures.audit("D1", 1, "OK", "2026-01-10 10:00:00"));
        in3.audits.add(EvaluationFixtures.audit("D1", 2, "DEVIATION", "2026-01-11 10:00:00"));
        SampleBuildResult r3 = build(EvaluationFixtures.plan(), "2026-01-20", in3);
        assertFalse(r3.samples.get(0).excluded, "默认 excludeManualOverride=false 不排除");
        assertTrue(r3.samples.get(0).manualOverrideFlag);
        EvaluationPlan p4 = EvaluationFixtures.plan(); p4.excludeManualOverride = true;
        SampleBuildResult r4 = build(p4, "2026-01-20", in3);
        assertTrue(r4.samples.get(0).excluded);
        assertTrue(r4.samples.get(0).exclusionReasons.contains("MANUAL_OVERRIDE"));
        // audit created after asOf must not count
        EvaluationInputs in5 = base();
        in5.audits.add(EvaluationFixtures.audit("D1", 2, "DEVIATION", "2026-01-21 10:00:00"));
        SampleBuildResult r5 = build(p4, "2026-01-20", in5);
        assertFalse(r5.samples.get(0).excluded);
    }

    @Test
    void formalEligibilityNegativeReasons() {
        EvaluationPlan p = EvaluationFixtures.plan();
        // each negative mutation on a fresh base fixture
        assertReason(p, in -> in.decisions.get(0).put("data_cutoff", "2026-01-08 00:00:00"), "DATA_CUTOFF_AFTER_DECISION_DAY");
        assertReason(p, in -> { Map<String, Object> sn = EvaluationFixtures.snapshot("2026-01-07 20:00:00"); sn.put("capture_stage", "BACKFILL"); in.snapshots.put("D1", sn); }, "SNAPSHOT_NOT_CREATE");
        assertReason(p, in -> in.snapshots.get("D1").put("frozen_at", "2026-01-21 00:00:00"), "SNAPSHOT_FROZEN_AFTER_ASOF");
        assertReason(p, in -> in.snapshots.get("D1").put("frozen_at", null), "SNAPSHOT_NOT_FROZEN");
        assertReason(p, in -> in.snapshots.remove("D1"), "SNAPSHOT_MISSING");
        assertReason(p, in -> in.decisions.get(0).put("confirmed_at", "2026-01-08 10:00:00"), "CONFIRMED_AFTER_EXECUTION_OPEN");
        assertReason(p, in -> in.orders.get(0).put("execution_policy", null), "ORDER_POLICY_NOT_NEXT_OPEN");
        assertReason(p, in -> in.orders.get(0).put("order_type", "LIMIT"), "ORDER_TYPE_NOT_MARKET");
        assertReason(p, in -> in.orders.get(0).put("tif", "GTC"), "ORDER_TIF_NOT_DAY");
        assertReason(p, in -> in.orders.get(0).put("signal_date", null), "ORDER_SIGNAL_DATE_MISSING");
        assertReason(p, in -> in.orders.get(0).put("trade_date", "2026-01-09"), "ORDER_TRADE_DATE_MISMATCH");
        assertReason(p, in -> in.orders.get(0).put("create_time", "2026-01-08 10:00:00"), "ORDER_CREATED_AFTER_EXECUTION_OPEN");
        assertReason(p, in -> in.orders.get(0).put("create_time", null), "ORDER_CREATED_AFTER_EXECUTION_OPEN");
        assertReason(p, in -> { in.orders.get(0).put("signal_date", "2026-01-08"); in.orders.get(0).put("trade_date", "2026-01-09"); }, "BUY_SIGNAL_DATE_MISMATCH");
        // data_cutoff missing
        assertReason(p, in -> in.decisions.get(0).put("data_cutoff", null), "DATA_CUTOFF_MISSING");

        // no-order NO_TRADE with F1..F4 valid is formal eligible
        EvaluationInputs noOrder = base();
        noOrder.orders.clear(); noOrder.fills.clear(); noOrder.reviews.clear();
        SampleBuildResult nr = build(p, "2026-01-20", noOrder);
        EvaluationSample ns = nr.samples.get(0);
        assertEquals("NO_TRADE", ns.disposition);
        assertEquals("NO_LINKED_ORDERS", ns.dispositionReason);
        assertTrue(ns.formalEligible, "reasons: " + ns.formalReasons);
        assertTrue(ns.inFormalSample);
        assertEquals(1, i(nr.counts.get("formalSampleCount")));
    }

    private void assertReason(EvaluationPlan p, java.util.function.Consumer<EvaluationInputs> mut, String expected) {
        EvaluationInputs in = base();
        mut.accept(in);
        SampleBuildResult r = build(p, "2026-01-20", in);
        EvaluationSample s = r.samples.get(0);
        assertTrue(s.formalReasons.contains(expected), "expected " + expected + " got " + s.formalReasons);
        assertFalse(s.formalEligible);
        assertFalse(s.inFormalSample);
        assertIdentities(r.counts);
    }

    @Test
    void crossDayConfirmAndFrozenAsOfCutoff() {
        EvaluationPlan p = EvaluationFixtures.plan();
        EvaluationInputs in = base();
        in.decisions.get(0).put("confirmed_at", "2026-01-09 20:00:00");
        in.snapshots.get("D1").put("frozen_at", "2026-01-09 20:00:00");
        // asOf 2026-01-08: due (exec 01-08) but confirmed_at > asOfEnd → notConfirmed, not in denominator
        SampleBuildResult r = build(p, "2026-01-08", in);
        assertEquals(1, i(r.counts.get("notConfirmedCount")));
        assertEquals(0, i(r.counts.get("sampleCount")));
        assertEquals(0, r.samples.size());
        // asOf 2026-01-09: enters sample but F-04 fails (confirmed after executionOpen 01-08 09:30)
        SampleBuildResult r2 = build(p, "2026-01-09", in);
        assertEquals(1, i(r2.counts.get("sampleCount")));
        EvaluationSample s = r2.samples.get(0);
        assertTrue(s.formalReasons.contains("CONFIRMED_AFTER_EXECUTION_OPEN"), "reasons: " + s.formalReasons);
        // inconsistent fixture: confirmed_at <= asOfEnd but frozen_at > asOfEnd → SNAPSHOT_FROZEN_AFTER_ASOF
        EvaluationInputs in2 = base();
        in2.snapshots.get("D1").put("frozen_at", "2026-01-21 00:00:00");
        SampleBuildResult r3 = build(p, "2026-01-20", in2);
        assertTrue(r3.samples.get(0).formalReasons.contains("SNAPSHOT_FROZEN_AFTER_ASOF"));
    }

    private static void assertIdentities(Map<String, Object> c) {
        int frame = i(c.get("frameCount"));
        assertEquals(frame, i(c.get("pendingDueCount")) + i(c.get("notConfirmedCount")) + i(c.get("sampleCount")));
        assertEquals(i(c.get("sampleCount")), i(c.get("excludedCount")) + i(c.get("afterExclusionCount")));
        assertEquals(i(c.get("afterExclusionCount")), i(c.get("nonFormalCount")) + i(c.get("formalSampleCount")));
        assertEquals(i(c.get("formalSampleCount")), i(c.get("reviewedCount")) + i(c.get("openCount"))
                + i(c.get("noTradeCount")) + i(c.get("cancelledCount")));
        assertEquals(i(c.get("linkedCount")) - i(c.get("frameCount")), i(c.get("outOfFrameCount")));
        assertTrue(i(c.get("reviewedCount")) <= i(c.get("formalSampleCount")));
        assertTrue(i(c.get("formalSampleCount")) <= i(c.get("sampleCount")));
        int es = 0; for (Object v : m(c.get("excludedByReason")).values()) es += i(v);
        assertEquals(i(c.get("excludedCount")), es);
        int nfs = 0; for (Object v : m(c.get("nonFormalByReason")).values()) nfs += i(v);
        assertEquals(i(c.get("nonFormalCount")), nfs);
    }
}
