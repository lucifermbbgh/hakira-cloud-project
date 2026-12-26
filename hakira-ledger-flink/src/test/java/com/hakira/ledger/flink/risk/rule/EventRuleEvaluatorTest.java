package com.hakira.ledger.flink.risk.rule;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.ledger.RiskTestSupport;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.model.EvalSkip;
import com.hakira.ledger.flink.risk.util.RiskJson;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PHASE3-03 B1: STREAM-001/002、BIG_AMOUNT 阈值/边界/时区/键 + 必填字段 EVENT_FIELD_MISSING。 */
class EventRuleEvaluatorTest {
    private static final ZoneId SH = ZoneId.of("Asia/Shanghai");

    private static Map<String, Object> auditData() {
        return RiskJson.map("operation", "REVERSE_ENTRY", "entityType", "JOURNAL_ENTRY", "entityId", "JE-1",
                "operator", "tester", "detail", "rev");
    }

    private static Map<String, Object> fillData(String amount) {
        return RiskJson.map("fillId", "FILL-1", "orderId", "ORD-1", "accountId", "ACC-1", "code", "600000",
                "side", "BUY", "price", "100.0000", "qty", "12000", "amount", amount, "commission", "0",
                "stampDuty", "0", "transferFee", "0", "tradeDate", "2026-12-26");
    }

    private static LocalDateTime sh(int h, int m, int s) {
        return LocalDateTime.of(2026, 12, 26, h, m, s);
    }

    @Test
    void stream001And002ProducedForHighRiskAuditAtNight() {
        NormalizedEvent e = RiskTestSupport.event("EVT-AUD-1", "AUDIT.REVERSE_ENTRY", auditData(), sh(23, 0, 0), false);
        e.publishedAt = "2026-12-26 22:59:59.900";
        e.receivedAt = "2026-12-26 23:00:00.500";
        EventRuleEvaluator.Outcome out = EventRuleEvaluator.evaluateAudit(e, RiskJson.parseData(e.dataJson), 1000L);
        assertEquals(2, out.hits.size());
        AlertHit h1 = out.hits.stream().filter(h -> h.ruleCode.equals("STREAM-001")).findFirst().orElseThrow();
        AlertHit h2 = out.hits.stream().filter(h -> h.ruleCode.equals("STREAM-002")).findFirst().orElseThrow();
        assertEquals("JOURNAL_ENTRY", h1.subjectType);
        assertEquals("JE-1", h1.subjectId);
        assertEquals("JE-1", h1.entryId);
        assertEquals("STREAM-001@1.0|EVT:EVT-AUD-1", h1.occurrenceKey);
        assertEquals("STREAM-001@1.0|JOURNAL_ENTRY:JE-1", h1.dedupeKey());
        assertEquals("2026-12-26 22:59:59.900", h1.publishedAt);
        assertEquals("2026-12-26 23:00:00.500", h1.receivedAt);
        assertEquals("HIGH", h1.severity);
        Map<String, Object> actual1 = RiskJson.parseData(h1.actualJson);
        assertEquals("REVERSE_ENTRY", actual1.get("operation"));
        assertEquals("tester", actual1.get("operator"));
        assertEquals("rev", actual1.get("detail"));
        Map<String, Object> expected1 = RiskJson.parseData(h1.expectedJson);
        assertEquals(List.of("REVERSE_ENTRY", "VOID_ENTRY", "APPROVAL_CALLBACK"), expected1.get("operations"));
        assertNull(h1.actualImpactJson);
        assertNull(h1.potentialImpactJson);
        assertEquals("STREAM-002@1.0|EVT:EVT-AUD-1", h2.occurrenceKey);
        assertEquals("STREAM-002@1.0|JOURNAL_ENTRY:JE-1", h2.dedupeKey());
        Map<String, Object> actual2 = RiskJson.parseData(h2.actualJson);
        assertEquals(23, ((Number) actual2.get("hourSh")).intValue());
        assertTrue(h1.title.contains("REVERSE_ENTRY"));
        assertTrue(h1.title.length() <= 256);
        assertTrue(h1.summary.contains("tester"));
    }

    @Test
    void stream002ShanghaiHourBoundaries() {
        // 05:59:59 命中；06:00:00 不命中；21:59:59 不命中；22:00:00 命中
        assertStream002(sh(5, 59, 59), true);
        assertStream002(sh(6, 0, 0), false);
        assertStream002(sh(21, 59, 59), false);
        assertStream002(sh(22, 0, 0), true);
        assertStream002(sh(0, 0, 0), true);
    }

    private void assertStream002(LocalDateTime t, boolean expectNightHit) {
        NormalizedEvent e = RiskTestSupport.event("EVT-TZ", "AUDIT.VOID_ENTRY", auditData(), t, false);
        EventRuleEvaluator.Outcome out = EventRuleEvaluator.evaluateAudit(e, RiskJson.parseData(e.dataJson), 1000L);
        assertEquals(1, out.hits.stream().filter(h -> h.ruleCode.equals("STREAM-001")).count());
        assertEquals(expectNightHit ? 1 : 0,
                out.hits.stream().filter(h -> h.ruleCode.equals("STREAM-002")).count(), "at " + t);
    }

    @Test
    void auditNonHighRiskAndNonAuditEventsDoNotTriggerStreamRules() {
        NormalizedEvent post = RiskTestSupport.event("EVT-2", "AUDIT.POST_ENTRY",
                RiskJson.map("operation", "POST_ENTRY", "entityType", "JOURNAL_ENTRY", "entityId", "JE-2", "operator", "t"));
        assertTrue(EventRuleEvaluator.evaluateAudit(post, RiskJson.parseData(post.dataJson), 1000L).hits.isEmpty());
        NormalizedEvent fill = RiskTestSupport.event("EVT-3", "ORDER_FILLED", fillData("1000000.00"));
        assertTrue(EventRuleEvaluator.evaluateAudit(fill, RiskJson.parseData(fill.dataJson), 1000L).hits.isEmpty());
    }

    @Test
    void bigAmountBoundaryAndExpectedContract() {
        NormalizedEvent below = RiskTestSupport.event("EVT-B1", "ORDER_FILLED", fillData("999999.99"));
        assertTrue(EventRuleEvaluator.evaluateOrderFilled(below, RiskJson.parseData(below.dataJson), 5000L).hits.isEmpty());

        NormalizedEvent hit = RiskTestSupport.event("EVT-B2", "ORDER_FILLED", fillData("1000000.00"), sh(14, 31, 2), true);
        hit.publishedAt = "2026-12-26 14:31:02.300";
        hit.receivedAt = "2026-12-26 14:31:02.510";
        EventRuleEvaluator.Outcome out = EventRuleEvaluator.evaluateOrderFilled(hit, RiskJson.parseData(hit.dataJson), 5000L);
        assertEquals(1, out.hits.size());
        AlertHit h = out.hits.get(0);
        assertEquals("BIG_AMOUNT", h.ruleCode);
        assertEquals("TRADE_FILL", h.subjectType);
        assertEquals("FILL-1", h.subjectId);
        assertEquals("BIG_AMOUNT@1.0|EVT:EVT-B2", h.occurrenceKey);
        assertEquals("BIG_AMOUNT@1.0|TRADE_FILL:FILL-1", h.dedupeKey());
        assertEquals("ACC-1", h.accountId);
        assertEquals("ORD-1", h.orderId);
        assertEquals("600000", h.code);
        assertTrue(h.isReplay);
        assertEquals("2026-12-26 14:31:02.300", h.publishedAt);
        assertEquals("2026-12-26 14:31:02.510", h.receivedAt);
        assertEquals(FlinkTime.formatEpochMs(5000L), h.detectedAt, "detectedAt = Flink processing time");
        Map<String, Object> expected = RiskJson.parseData(h.expectedJson);
        assertEquals("1000000", expected.get("threshold"));
        assertEquals(">=", expected.get("comparator"));
        assertFalse(expected.containsKey("amountLt"));
        assertFalse(h.expectedJson.contains("amountLt"));
        Map<String, Object> actual = RiskJson.parseData(h.actualJson);
        assertEquals("1000000.00", actual.get("amount"));
        assertEquals("600000", actual.get("code"));
        assertEquals("BUY", actual.get("side"));
        Map<String, Object> impact = RiskJson.parseData(h.actualImpactJson);
        assertEquals("EXPOSURE", impact.get("type"));
        assertEquals("1000000.00", impact.get("amount"));
        assertNull(h.potentialImpactJson);
        Map<String, Object> observed = RiskJson.parseData(h.observedJson);
        assertEquals("1000000", ((Map<?, ?>) observed.get("expected")).get("threshold"));
        assertTrue(((List<?>) observed.get("lookups")).isEmpty());
        assertNull(observed.get("window"));
    }

    @Test
    void missingOrderFilledFieldsEmitPerRuleSkipsButDoNotBlockOtherRules() {
        Map<String, Object> d = fillData("1000000.00");
        d.remove("accountId");
        NormalizedEvent e = RiskTestSupport.event("EVT-M1", "ORDER_FILLED", d);
        List<EvalSkip> skips = EventRuleEvaluator.validateOrderFilledFields(e, RiskJson.parseData(e.dataJson), 1000L);
        Map<String, EvalSkip> byRule = new java.util.HashMap<>();
        for (EvalSkip s : skips) byRule.put(s.ruleCode, s);
        assertTrue(byRule.containsKey("NEGATIVE_CASH"));
        assertTrue(byRule.get("NEGATIVE_CASH").detail.contains("accountId"));
        assertTrue(byRule.containsKey("ORDER_FILL_CHAIN_INVALID"));
        assertTrue(byRule.containsKey("ACCOUNT_DAILY_AMOUNT"));
        assertFalse(byRule.containsKey("BIG_AMOUNT"), "BIG_AMOUNT can still be evaluated without accountId");
        assertEquals("EVENT_FIELD_MISSING", byRule.get("NEGATIVE_CASH").reasonCode);
        assertEquals("1.0", byRule.get("NEGATIVE_CASH").ruleVersion);
        assertEquals("EVT-M1", byRule.get("NEGATIVE_CASH").eventId);
        // BIG_AMOUNT still hits
        assertEquals(1, EventRuleEvaluator.evaluateOrderFilled(e, RiskJson.parseData(e.dataJson), 1000L).hits.size());

        Map<String, Object> d2 = fillData("not-a-number");
        NormalizedEvent e2 = RiskTestSupport.event("EVT-M2", "ORDER_FILLED", d2);
        Map<String, EvalSkip> byRule2 = new java.util.HashMap<>();
        for (EvalSkip s : EventRuleEvaluator.validateOrderFilledFields(e2, RiskJson.parseData(e2.dataJson), 1000L)) {
            byRule2.put(s.ruleCode, s);
        }
        assertTrue(byRule2.containsKey("BIG_AMOUNT"));
        assertTrue(byRule2.get("BIG_AMOUNT").detail.contains("amount"));
    }

    @Test
    void missingAuditFieldsEmitStreamAndWindowSkips() {
        Map<String, Object> d = RiskJson.map("operation", "REVERSE_ENTRY", "operator", "tester");
        NormalizedEvent e = RiskTestSupport.event("EVT-M3", "AUDIT.REVERSE_ENTRY", d);
        List<EvalSkip> skips = EventRuleEvaluator.validateAuditFields(e, RiskJson.parseData(e.dataJson), 1000L);
        assertTrue(skips.stream().anyMatch(s -> s.ruleCode.equals("STREAM-001") && s.detail.contains("entityId")
                && s.detail.contains("entityType")));
        assertTrue(skips.stream().anyMatch(s -> s.ruleCode.equals("STREAM-002")));
        assertTrue(skips.stream().anyMatch(s -> s.ruleCode.equals("MULTI_REVERSAL_5M")));
        assertTrue(EventRuleEvaluator.evaluateAudit(e, RiskJson.parseData(e.dataJson), 1000L).hits.isEmpty());

        NormalizedEvent booked = RiskTestSupport.event("EVT-M4", "AUDIT.TRADE_BOOKED",
                RiskJson.map("operation", "TRADE_BOOKED", "operator", "tester"));
        List<EvalSkip> bookedSkips = EventRuleEvaluator.validateAuditFields(booked, RiskJson.parseData(booked.dataJson), 1000L);
        assertTrue(bookedSkips.stream().anyMatch(s -> s.ruleCode.equals("VOUCHER_BOOKING_MISMATCH")
                && "EVENT_FIELD_MISSING".equals(s.reasonCode)));
    }

    @Test
    void operatorDefaultsToSystemWhenMissing() {
        Map<String, Object> d = auditData();
        d.remove("operator");
        NormalizedEvent e = RiskTestSupport.event("EVT-OP", "AUDIT.REVERSE_ENTRY", d);
        EventRuleEvaluator.Outcome out = EventRuleEvaluator.evaluateAudit(e, RiskJson.parseData(e.dataJson), 1000L);
        AlertHit h = out.hits.stream().filter(x -> x.ruleCode.equals("STREAM-001")).findFirst().orElseThrow();
        assertEquals("system", RiskJson.parseData(h.actualJson).get("operator"));
    }
}
