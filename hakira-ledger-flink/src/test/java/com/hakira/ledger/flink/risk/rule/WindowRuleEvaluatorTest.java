package com.hakira.ledger.flink.risk.rule;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.ledger.RiskTestSupport;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.model.AlertRuleSpec;
import com.hakira.ledger.flink.risk.model.WindowAgg;
import com.hakira.ledger.flink.risk.model.WindowSpec;
import com.hakira.ledger.flink.risk.util.RiskJson;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PHASE3-03 B1: 窗口边界、阈值、eventId 聚合幂等、seenEventIds 上限、observed.window。 */
class WindowRuleEvaluatorTest {

    private static Map<String, Object> fillData(String accountId, String fillId, String amount) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("fillId", fillId); d.put("orderId", "ORD-" + fillId); d.put("accountId", accountId);
        d.put("code", "600000"); d.put("side", "BUY"); d.put("price", "10"); d.put("qty", "1");
        d.put("amount", amount); d.put("tradeDate", "2026-12-26");
        return d;
    }

    private static Map<String, Object> auditData(String op, String entityId, String operator) {
        return RiskJson.map("operation", op, "entityType", "JOURNAL_ENTRY", "entityId", entityId, "operator", operator);
    }

    @Test
    void minuteWindowBoundsFloorToEpochAndDailyWindowUsesShanghaiNaturalDay() {
        WindowSpec burst = RiskRuleCatalog.require("TRADE_BURST_1M").windowSpec();
        LocalDateTime t = LocalDateTime.of(2026, 12, 26, 14, 31, 2);
        NormalizedEvent e = RiskTestSupport.event("E", "ORDER_FILLED", fillData("ACC", "F", "1"), t, false);
        WindowRuleEvaluator.Bounds b = WindowRuleEvaluator.bounds(RiskRuleCatalog.require("TRADE_BURST_1M"), burst, e);
        long expectedStart = LocalDateTime.of(2026, 12, 26, 14, 31, 0).atZone(FlinkTime.SHANGHAI).toInstant().toEpochMilli();
        assertEquals(expectedStart, b.startMs);
        assertEquals(expectedStart + 60_000L, b.endMs);
        assertEquals(String.valueOf(expectedStart), b.key);

        WindowSpec multi = RiskRuleCatalog.require("MULTI_REVERSAL_5M").windowSpec();
        NormalizedEvent e2 = RiskTestSupport.event("E2", "AUDIT.REVERSE_ENTRY", auditData("REVERSE_ENTRY", "JE-1", "op"),
                LocalDateTime.of(2026, 12, 26, 10, 3, 10), false);
        WindowRuleEvaluator.Bounds b2 = WindowRuleEvaluator.bounds(RiskRuleCatalog.require("MULTI_REVERSAL_5M"), multi, e2);
        long fiveStart = LocalDateTime.of(2026, 12, 26, 10, 0, 0).atZone(FlinkTime.SHANGHAI).toInstant().toEpochMilli();
        assertEquals(fiveStart, b2.startMs);
        assertEquals(fiveStart + 300_000L, b2.endMs);

        WindowSpec daily = RiskRuleCatalog.require("DUPLICATE_FILL_EVENT").windowSpec();
        WindowRuleEvaluator.Bounds b3 = WindowRuleEvaluator.bounds(RiskRuleCatalog.require("DUPLICATE_FILL_EVENT"), daily, e);
        long dayStart = LocalDate.of(2026, 12, 26).atStartOfDay(FlinkTime.SHANGHAI).toInstant().toEpochMilli();
        assertEquals(dayStart, b3.startMs);
        assertEquals(dayStart + 86_400_000L, b3.endMs);
        assertEquals("2026-12-26", b3.key);
    }

    @Test
    void duplicateFillWindowCountsDistinctEventIdsAndIsIdempotentPerEventId() {
        AlertRuleSpec rule = RiskRuleCatalog.require("DUPLICATE_FILL_EVENT");
        WindowSpec spec = rule.windowSpec();
        NormalizedEvent e1 = RiskTestSupport.event("EVT-1", "ORDER_FILLED", fillData("ACC-1", "FILL-1", "100"));
        WindowRuleEvaluator.Bounds b = WindowRuleEvaluator.bounds(rule, spec, e1);
        WindowAgg agg = new WindowAgg(b.startMs, b.endMs, b.key);

        assertEquals(WindowAgg.OfferOutcome.ADDED, agg.accept("EVT-1", new BigDecimal("100")));
        assertEquals(1, agg.count);
        assertFalse(WindowRuleEvaluator.thresholdReached(rule, agg));

        assertEquals(WindowAgg.OfferOutcome.DUPLICATE, agg.accept("EVT-1", new BigDecimal("100")));
        assertEquals(1, agg.count, "same eventId redelivery must not increase count");
        assertEquals("100", agg.amountSum);
        assertEquals(1, agg.seenEventIds.size());
        assertFalse(WindowRuleEvaluator.thresholdReached(rule, agg));

        NormalizedEvent e2 = RiskTestSupport.event("EVT-2", "ORDER_FILLED", fillData("ACC-1", "FILL-1", "100"));
        assertEquals(WindowAgg.OfferOutcome.ADDED, agg.accept("EVT-2", new BigDecimal("100")));
        assertEquals(2, agg.count);
        assertEquals(2, agg.seenEventIds.size());
        assertTrue(WindowRuleEvaluator.thresholdReached(rule, agg));

        agg.fired = true;
        AlertHit hit = WindowRuleEvaluator.buildHit(rule, spec, e2, RiskJson.parseData(e2.dataJson), agg, 123L);
        assertEquals("DUPLICATE_FILL_EVENT@1.0|WIN:FILL-1:2026-12-26", hit.occurrenceKey);
        assertEquals("DUPLICATE_FILL_EVENT@1.0|TRADE_FILL:FILL-1", hit.dedupeKey());
        assertEquals("TRADE_FILL", hit.subjectType);
        assertEquals("FILL-1", hit.subjectId);
        assertEquals("FILL-1", hit.fillId);
        assertEquals(List.of("EVT-1", "EVT-2"), hit.sourceEventIds);
        assertEquals(FlinkTime.formatEpochMs(b.startMs), hit.windowStart);
        assertEquals(FlinkTime.formatEpochMs(b.endMs), hit.windowEnd);
        assertEquals("2026-12-26 14:30:00.000", hit.occurredAt);
        Map<String, Object> expected = RiskJson.parseData(hit.expectedJson);
        assertEquals("2", expected.get("threshold"));
        assertEquals("1d", expected.get("window"));
        Map<String, Object> actual = RiskJson.parseData(hit.actualJson);
        assertEquals(2, ((Number) actual.get("count")).intValue());
        assertEquals(2, ((Number) actual.get("distinctEventIds")).intValue());
        assertEquals("200", actual.get("amountSum"));
        Map<String, Object> observed = RiskJson.parseData(hit.observedJson);
        Map<String, Object> window = (Map<String, Object>) observed.get("window");
        assertEquals(2, ((Number) window.get("count")).intValue());
        assertEquals(2, ((Number) window.get("distinctEventIds")).intValue());
        assertEquals(2, ((Number) window.get("sourceEventCount")).intValue());
        assertEquals(FlinkTime.formatEpochMs(b.startMs), window.get("from"));
        assertNull(hit.actualImpactJson);
        assertNull(hit.potentialImpactJson);
    }

    @Test
    void multiReversalWindowThresholdTwoAndNoNewHitAfterFired() {
        AlertRuleSpec rule = RiskRuleCatalog.require("MULTI_REVERSAL_5M");
        WindowSpec spec = rule.windowSpec();
        NormalizedEvent e1 = RiskTestSupport.event("EVT-R1", "AUDIT.REVERSE_ENTRY", auditData("REVERSE_ENTRY", "JE-1", "op"),
                LocalDateTime.of(2026, 12, 26, 10, 1, 0), false);
        WindowRuleEvaluator.Bounds b = WindowRuleEvaluator.bounds(rule, spec, e1);
        WindowAgg agg = new WindowAgg(b.startMs, b.endMs, b.key);
        agg.accept(e1.eventId, null);
        assertEquals(1, agg.count);
        assertFalse(WindowRuleEvaluator.thresholdReached(rule, agg));
        NormalizedEvent e2 = RiskTestSupport.event("EVT-R2", "AUDIT.REVERSE_ENTRY", auditData("REVERSE_ENTRY", "JE-1", "op"),
                LocalDateTime.of(2026, 12, 26, 10, 2, 0), false);
        agg.accept(e2.eventId, null);
        assertTrue(WindowRuleEvaluator.thresholdReached(rule, agg));
        AlertHit hit = WindowRuleEvaluator.buildHit(rule, spec, e2, RiskJson.parseData(e2.dataJson), agg, 1L);
        assertEquals("MULTI_REVERSAL_5M@1.0|WIN:JE-1:" + b.startMs, hit.occurrenceKey);
        assertEquals("JOURNAL_ENTRY", hit.subjectType);
        assertEquals("JE-1", hit.entryId);
        assertEquals("5m", ((Map<?, ?>) RiskJson.parseData(hit.expectedJson)).get("window"));
        assertEquals("2", ((Map<?, ?>) RiskJson.parseData(hit.expectedJson)).get("threshold"));

        // 达到阈值后 fired=true，后续同窗口事件只更新聚合，不再产生第二个 hit（fired 不变）
        agg.fired = true;
        NormalizedEvent e3 = RiskTestSupport.event("EVT-R3", "AUDIT.REVERSE_ENTRY", auditData("REVERSE_ENTRY", "JE-1", "op"),
                LocalDateTime.of(2026, 12, 26, 10, 3, 0), false);
        agg.accept(e3.eventId, null);
        assertEquals(3, agg.count);
        assertTrue(agg.fired);
        assertEquals(1, WindowRuleEvaluator.buildHit(rule, spec, e2, RiskJson.parseData(e2.dataJson), agg, 1L)
                .occurrenceKey.equals(hit.occurrenceKey) ? 1 : 0, "same window yields same occurrenceKey");
    }

    @Test
    void highRiskOpsWindowThresholdFive() {
        AlertRuleSpec rule = RiskRuleCatalog.require("HIGH_RISK_OPS_5M");
        WindowSpec spec = rule.windowSpec();
        NormalizedEvent first = RiskTestSupport.event("EVT-O0", "AUDIT.REVERSE_ENTRY", auditData("REVERSE_ENTRY", "JE-1", "op1"));
        WindowRuleEvaluator.Bounds b = WindowRuleEvaluator.bounds(rule, spec, first);
        WindowAgg agg = new WindowAgg(b.startMs, b.endMs, b.key);
        for (int i = 1; i <= 4; i++) {
            agg.accept("EVT-O" + i, null);
            assertFalse(WindowRuleEvaluator.thresholdReached(rule, agg), "count " + i);
        }
        agg.accept("EVT-O5", null);
        assertTrue(WindowRuleEvaluator.thresholdReached(rule, agg));
        AlertHit hit = WindowRuleEvaluator.buildHit(rule, spec, first, RiskJson.parseData(first.dataJson), agg, 1L);
        assertEquals("HIGH_RISK_OPS_5M", hit.ruleCode);
        assertEquals("OPERATOR", hit.subjectType);
        assertEquals("op1", hit.subjectId);
        assertEquals("HIGH_RISK_OPS_5M@1.0|WIN:op1:" + b.startMs, hit.occurrenceKey);
    }

    @Test
    void tradeBurstWindowThresholdTenAndEventIdIdempotency() {
        AlertRuleSpec rule = RiskRuleCatalog.require("TRADE_BURST_1M");
        WindowSpec spec = rule.windowSpec();
        NormalizedEvent e0 = RiskTestSupport.event("EVT-T0", "ORDER_FILLED", fillData("ACC-1", "F-0", "100"));
        WindowRuleEvaluator.Bounds b = WindowRuleEvaluator.bounds(rule, spec, e0);
        WindowAgg agg = new WindowAgg(b.startMs, b.endMs, b.key);
        for (int i = 1; i <= 9; i++) {
            agg.accept("EVT-T" + i, new BigDecimal("100"));
            assertFalse(WindowRuleEvaluator.thresholdReached(rule, agg));
        }
        // duplicate eventId before threshold: no count change
        assertEquals(WindowAgg.OfferOutcome.DUPLICATE, agg.accept("EVT-T1", new BigDecimal("100")));
        assertEquals(9, agg.count);
        agg.accept("EVT-T10", new BigDecimal("100"));
        assertTrue(WindowRuleEvaluator.thresholdReached(rule, agg));
        AlertHit hit = WindowRuleEvaluator.buildHit(rule, spec, e0, RiskJson.parseData(e0.dataJson), agg, 1L);
        assertEquals("TRADE_BURST_1M", hit.ruleCode);
        assertEquals("TRADE_ACCOUNT", hit.subjectType);
        assertEquals("ACC-1", hit.subjectId);
        assertEquals("ACC-1", hit.accountId);
        assertEquals(10, ((Number) RiskJson.parseData(hit.actualJson).get("count")).intValue());
        assertEquals("10", ((Map<?, ?>) RiskJson.parseData(hit.expectedJson)).get("threshold"));
    }

    @Test
    void accountDailyAmountThresholdAndExposureImpact() {
        AlertRuleSpec rule = RiskRuleCatalog.require("ACCOUNT_DAILY_AMOUNT");
        WindowSpec spec = rule.windowSpec();
        NormalizedEvent e = RiskTestSupport.event("EVT-A1", "ORDER_FILLED", fillData("ACC-9", "F-1", "2500000"));
        WindowRuleEvaluator.Bounds b = WindowRuleEvaluator.bounds(rule, spec, e);
        WindowAgg agg = new WindowAgg(b.startMs, b.endMs, b.key);
        agg.accept("EVT-A1", new BigDecimal("2500000"));
        agg.accept("EVT-A2", new BigDecimal("2499999.99"));
        assertEquals("4999999.99", agg.amountSum);
        assertFalse(WindowRuleEvaluator.thresholdReached(rule, agg));
        agg.accept("EVT-A3", new BigDecimal("0.01"));
        assertEquals("5000000.00", agg.amountSum);
        assertTrue(WindowRuleEvaluator.thresholdReached(rule, agg));
        AlertHit hit = WindowRuleEvaluator.buildHit(rule, spec, e, RiskJson.parseData(e.dataJson), agg, 1L);
        assertEquals("ACCOUNT_DAILY_AMOUNT@1.0|WIN:ACC-9:2026-12-26", hit.occurrenceKey);
        Map<String, Object> actual = RiskJson.parseData(hit.actualJson);
        assertEquals("5000000.00", actual.get("amountSum"));
        assertEquals("5000000", ((Map<?, ?>) RiskJson.parseData(hit.expectedJson)).get("amountGte"));
        assertEquals("5000000.00", RiskJson.parseData(hit.actualImpactJson).get("amount"));
        assertEquals("EXPOSURE", RiskJson.parseData(hit.actualImpactJson).get("type"));
        assertNull(hit.potentialImpactJson);
        assertEquals("5000000.00", ((Map<?, ?>) RiskJson.parseData(hit.observedJson).get("window")).get("amountSum"));
    }

    @Test
    void seenEventIdsCapIsFiveThousandAndTruncationIsReported() {
        WindowAgg agg = new WindowAgg(0L, 60_000L, "0");
        for (int i = 0; i < WindowAgg.MAX_SEEN_EVENT_IDS; i++) {
            assertEquals(WindowAgg.OfferOutcome.ADDED, agg.accept("E" + i, BigDecimal.ONE), "i=" + i);
        }
        assertEquals(5000, agg.count);
        assertFalse(agg.truncated);
        assertEquals(WindowAgg.OfferOutcome.TRUNCATED, agg.accept("E-5001", BigDecimal.ONE));
        assertTrue(agg.truncated);
        assertEquals(5000, agg.count, "events beyond cap do not change aggregate");
        assertEquals(5000, agg.seenEventIds.size());
        assertEquals(WindowAgg.OfferOutcome.TRUNCATED, agg.accept("E-5002", BigDecimal.ONE));
    }

    @Test
    void windowHitSourceEventIdsCappedAt200ButCountsKeepActualTotals() {
        AlertRuleSpec rule = RiskRuleCatalog.require("HIGH_RISK_OPS_5M");
        WindowSpec spec = rule.windowSpec();
        NormalizedEvent e = RiskTestSupport.event("EVT-LAST", "AUDIT.VOID_ENTRY", auditData("VOID_ENTRY", "JE-1", "op"),
                LocalDateTime.of(2026, 12, 26, 10, 30, 0), false);
        WindowRuleEvaluator.Bounds b = WindowRuleEvaluator.bounds(rule, spec, e);
        WindowAgg agg = new WindowAgg(b.startMs, b.endMs, b.key);
        for (int i = 0; i < 250; i++) agg.accept("EVT-" + i, null);
        AlertHit hit = WindowRuleEvaluator.buildHit(rule, spec, e, RiskJson.parseData(e.dataJson), agg, 1L);
        assertEquals(200, hit.sourceEventIds.size());
        Map<String, Object> window = (Map<String, Object>) RiskJson.parseData(hit.observedJson).get("window");
        assertEquals(250, ((Number) window.get("sourceEventCount")).intValue());
        assertEquals(250, ((Number) window.get("distinctEventIds")).intValue());
        assertEquals(250, ((Number) window.get("count")).intValue());
    }

    @Test
    void matchesAndKeysAreRuleSpecificAndMissingFieldsDoNotMatch() {
        NormalizedEvent audit = RiskTestSupport.event("EVT-1", "AUDIT.REVERSE_ENTRY", auditData("REVERSE_ENTRY", "JE-1", "op1"));
        Map<String, Object> ad = RiskJson.parseData(audit.dataJson);
        assertTrue(WindowRuleEvaluator.matches(RiskRuleCatalog.require("MULTI_REVERSAL_5M"), audit, ad));
        assertTrue(WindowRuleEvaluator.matches(RiskRuleCatalog.require("HIGH_RISK_OPS_5M"), audit, ad));
        assertFalse(WindowRuleEvaluator.matches(RiskRuleCatalog.require("TRADE_BURST_1M"), audit, ad));
        assertFalse(WindowRuleEvaluator.matches(RiskRuleCatalog.require("DUPLICATE_FILL_EVENT"), audit, ad));
        assertEquals("JE-1", WindowRuleEvaluator.keyValue(RiskRuleCatalog.require("MULTI_REVERSAL_5M"), audit, ad));
        assertEquals("op1", WindowRuleEvaluator.keyValue(RiskRuleCatalog.require("HIGH_RISK_OPS_5M"), audit, ad));

        NormalizedEvent lowRisk = RiskTestSupport.event("EVT-2", "AUDIT.POST_ENTRY", auditData("POST_ENTRY", "JE-1", "op1"));
        assertFalse(WindowRuleEvaluator.matches(RiskRuleCatalog.require("HIGH_RISK_OPS_5M"), lowRisk,
                RiskJson.parseData(lowRisk.dataJson)));

        NormalizedEvent fill = RiskTestSupport.event("EVT-3", "ORDER_FILLED", fillData("ACC-1", "F-1", "10"));
        Map<String, Object> fd = RiskJson.parseData(fill.dataJson);
        assertTrue(WindowRuleEvaluator.matches(RiskRuleCatalog.require("TRADE_BURST_1M"), fill, fd));
        assertTrue(WindowRuleEvaluator.matches(RiskRuleCatalog.require("ACCOUNT_DAILY_AMOUNT"), fill, fd));
        assertTrue(WindowRuleEvaluator.matches(RiskRuleCatalog.require("DUPLICATE_FILL_EVENT"), fill, fd));
        assertEquals("ACC-1", WindowRuleEvaluator.keyValue(RiskRuleCatalog.require("TRADE_BURST_1M"), fill, fd));
        assertEquals("F-1", WindowRuleEvaluator.keyValue(RiskRuleCatalog.require("DUPLICATE_FILL_EVENT"), fill, fd));
        Map<String, Object> badAmount = fillData("ACC-1", "F-1", "oops");
        assertFalse(WindowRuleEvaluator.matches(RiskRuleCatalog.require("ACCOUNT_DAILY_AMOUNT"), fill, badAmount));
    }

    @Test
    void lateAndReplayFlagsPropagateToWindowHit() {
        AlertRuleSpec rule = RiskRuleCatalog.require("TRADE_BURST_1M");
        NormalizedEvent e = RiskTestSupport.event("EVT-X", "ORDER_FILLED", fillData("ACC-1", "F-1", "10"),
                LocalDateTime.of(2026, 12, 26, 14, 30, 0), true);
        e.lateArrival = true;
        WindowSpec spec = rule.windowSpec();
        WindowRuleEvaluator.Bounds b = WindowRuleEvaluator.bounds(rule, spec, e);
        WindowAgg agg = new WindowAgg(b.startMs, b.endMs, b.key);
        agg.accept(e.eventId, new BigDecimal("10"));
        AlertHit hit = WindowRuleEvaluator.buildHit(rule, spec, e, RiskJson.parseData(e.dataJson), agg, 1L);
        assertTrue(hit.lateArrival);
        assertTrue(hit.isReplay);
        assertNotNull(hit.windowStart);
    }
}
