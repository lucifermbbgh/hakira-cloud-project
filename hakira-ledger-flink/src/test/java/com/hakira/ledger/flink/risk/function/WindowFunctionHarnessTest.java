package com.hakira.ledger.flink.risk.function;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.ledger.RiskTestSupport;
import com.hakira.ledger.flink.risk.metrics.RiskMetrics;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.model.EvalSkip;
import com.hakira.ledger.flink.risk.rule.EventFields;
import com.hakira.ledger.flink.risk.util.RiskJson;
import com.hakira.ledger.flink.testsupport.RecordingJdbc;
import org.apache.flink.api.common.typeinfo.Types;
import org.apache.flink.api.java.functions.KeySelector;
import org.apache.flink.streaming.api.operators.KeyedProcessOperator;
import org.apache.flink.streaming.api.watermark.Watermark;
import org.apache.flink.streaming.runtime.streamrecord.StreamRecord;
import org.apache.flink.streaming.util.KeyedOneInputStreamOperatorTestHarness;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PHASE3-03 B1 窗口算子 harness：事件时间固定窗口、阈值首次达到即产出、同窗口不重复产出、
 * watermark 越过 windowEnd+lateness 清理状态、超窗迟到 → LATE_AFTER_WINDOW_CLOSED skip。
 */
class WindowFunctionHarnessTest {
    private static final ZoneId SH = ZoneId.of("Asia/Shanghai");
    private static final long T0 = LocalDateTime.of(2026, 12, 26, 10, 0, 0)
            .atZone(SH).toInstant().toEpochMilli();
    private static final long WINDOW = 300_000L;
    private static final long LATENESS = 60_000L;

    private RecordingJdbc.State db;
    private RiskRunLedger ledger;

    @BeforeEach
    void setUp() throws Exception {
        db = RecordingJdbc.install();
        db.respond(call -> { throw new AssertionError("window operators must not touch JDBC: " + call); });
        ledger = RiskTestSupport.ledger(db, "SJR-WINDOW-TEST", "LIVE");
    }

    @AfterEach
    void tearDown() { if (db != null) db.close(); }

    private static Map<String, Object> auditData(String entityId) {
        return RiskJson.map("operation", "REVERSE_ENTRY", "entityType", "JOURNAL_ENTRY", "entityId", entityId,
                "operator", "op1");
    }

    private static NormalizedEvent reversal(String eventId, String entityId, long atMs) {
        LocalDateTime t = java.time.Instant.ofEpochMilli(atMs).atZone(SH).toLocalDateTime();
        NormalizedEvent e = RiskTestSupport.event(eventId, "AUDIT.REVERSE_ENTRY", auditData(entityId), t, false);
        e.occurredAtEpochMs = atMs;
        e.occurredAt = FlinkTime.formatEpochMs(atMs);
        e.tradeDate = e.occurredAt.substring(0, 10);
        return e;
    }

    private static Map<String, Object> fillData(String accountId, String fillId, String amount) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("fillId", fillId); d.put("orderId", "ORD-" + fillId); d.put("accountId", accountId);
        d.put("code", "600000"); d.put("side", "BUY"); d.put("price", "10"); d.put("qty", "1");
        d.put("amount", amount); d.put("tradeDate", "2026-12-26");
        return d;
    }

    private static NormalizedEvent fill(String eventId, String accountId, String amount, long atMs) {
        LocalDateTime t = java.time.Instant.ofEpochMilli(atMs).atZone(SH).toLocalDateTime();
        NormalizedEvent e = RiskTestSupport.event(eventId, "ORDER_FILLED", fillData(accountId, "F-" + eventId, amount), t, false);
        e.occurredAtEpochMs = atMs;
        e.occurredAt = FlinkTime.formatEpochMs(atMs);
        e.tradeDate = e.occurredAt.substring(0, 10);
        return e;
    }

    private static List<EvalSkip> skips(KeyedOneInputStreamOperatorTestHarness<String, NormalizedEvent, AlertHit> h) {
        List<EvalSkip> out = new ArrayList<>();
        java.util.concurrent.ConcurrentLinkedQueue<StreamRecord<EvalSkip>> q = h.getSideOutput(RiskTags.SKIP_TAG);
        if (q != null) for (StreamRecord<EvalSkip> r : q) out.add(r.getValue());
        return out;
    }

    @Test
    void multiReversalWindowFiresOnceAtThresholdThenCleansStateAtWindowEndPlusLatenessAndSkipsLateEvents() throws Exception {
        KeyedProcessOperator<String, NormalizedEvent, AlertHit> op =
                new KeyedProcessOperator<>(new MultiReversalWindowFunction(ledger, new RiskMetrics()));
        KeySelector<NormalizedEvent, String> key = e -> EventFields.text(RiskJson.parseData(e.dataJson), "entityId");
        KeyedOneInputStreamOperatorTestHarness<String, NormalizedEvent, AlertHit> h =
                new KeyedOneInputStreamOperatorTestHarness<>(op, key, Types.STRING);
        h.open();

        h.processElement(reversal("EVT-R1", "JE-1", T0 + 1000), T0 + 1000);
        assertTrue(h.extractOutputValues().isEmpty());
        // same eventId redelivery must not reach threshold 2
        h.processElement(reversal("EVT-R1", "JE-1", T0 + 2000), T0 + 2000);
        assertTrue(h.extractOutputValues().isEmpty(), "same eventId must not count twice");

        h.processElement(reversal("EVT-R2", "JE-1", T0 + 3000), T0 + 3000);
        List<AlertHit> hits = h.extractOutputValues();
        assertEquals(1, hits.size(), "threshold reached at the second distinct eventId");
        AlertHit hit = hits.get(0);
        assertEquals("MULTI_REVERSAL_5M", hit.ruleCode);
        assertEquals("MULTI_REVERSAL_5M@1.0|WIN:JE-1:" + T0, hit.occurrenceKey);
        assertEquals("MULTI_REVERSAL_5M@1.0|JOURNAL_ENTRY:JE-1", hit.dedupeKey());
        assertEquals(FlinkTime.formatEpochMs(T0), hit.windowStart);
        assertEquals(FlinkTime.formatEpochMs(T0 + WINDOW), hit.windowEnd);
        assertEquals(List.of("EVT-R1", "EVT-R2"), hit.sourceEventIds);
        assertEquals(2, ((Number) RiskJson.parseData(hit.actualJson).get("count")).intValue());
        assertEquals("2026-12-26 10:00:03.000", hit.occurredAt, "occurred_at = threshold-crossing event");

        // further events in the same window: update aggregate but never produce a second occurrence
        h.processElement(reversal("EVT-R3", "JE-1", T0 + 4000), T0 + 4000);
        assertEquals(1, h.extractOutputValues().size());
        // late but still inside allowed lateness: counted, still no second hit
        h.processWatermark(new Watermark(T0 + WINDOW + LATENESS - 1));
        h.processElement(reversal("EVT-R4", "JE-1", T0 + 5000), T0 + 5000);
        assertEquals(1, h.extractOutputValues().size());
        assertTrue(skips(h).isEmpty());

        // watermark reaches windowEnd + lateness -> event-time timer removes the window Agg
        h.processWatermark(new Watermark(T0 + WINDOW + LATENESS));
        // event for the closed window must not reopen it: no hit, one LATE_AFTER_WINDOW_CLOSED skip
        h.processElement(reversal("EVT-LATE", "JE-1", T0 + 10_000), T0 + 10_000);
        assertEquals(1, h.extractOutputValues().size(), "late event after close must not create/re-fire window");
        List<EvalSkip> s = skips(h);
        assertEquals(1, s.size());
        assertEquals("MULTI_REVERSAL_5M", s.get(0).ruleCode);
        assertEquals("EVT-LATE", s.get(0).eventId);
        assertEquals("LATE_AFTER_WINDOW_CLOSED", s.get(0).reasonCode);
        assertEquals(FlinkTime.formatEpochMs(T0), s.get(0).windowStart);
        assertEquals(FlinkTime.formatEpochMs(T0 + WINDOW), s.get(0).windowEnd);
        assertEquals("AUDIT.REVERSE_ENTRY", s.get(0).eventType);

        // the same late eventId is not added to the old window, and a brand-new window is independent
        h.processWatermark(new Watermark(T0 + WINDOW + LATENESS + 1));
        h.processElement(reversal("EVT-N1", "JE-1", T0 + WINDOW + 1000), T0 + WINDOW + 1000);
        h.processElement(reversal("EVT-N2", "JE-1", T0 + WINDOW + 2000), T0 + WINDOW + 2000);
        hits = h.extractOutputValues();
        assertEquals(2, hits.size());
        assertEquals("MULTI_REVERSAL_5M@1.0|WIN:JE-1:" + (T0 + WINDOW), hits.get(1).occurrenceKey);
        assertEquals(FlinkTime.formatEpochMs(T0 + WINDOW), hits.get(1).windowStart);
        assertEquals(1, skips(h).size());
        h.close();
    }

    @Test
    void accountWindowEmitsTradeBurstAtTenAndDailyAmountAtThresholdInSameKeyedOperator() throws Exception {
        KeyedProcessOperator<String, NormalizedEvent, AlertHit> op =
                new KeyedProcessOperator<>(new AccountWindowFunction(ledger, new RiskMetrics()));
        KeySelector<NormalizedEvent, String> key = e -> EventFields.text(RiskJson.parseData(e.dataJson), "accountId");
        KeyedOneInputStreamOperatorTestHarness<String, NormalizedEvent, AlertHit> h =
                new KeyedOneInputStreamOperatorTestHarness<>(op, key, Types.STRING);
        h.open();

        for (int i = 1; i <= 9; i++) {
            h.processElement(fill("EVT-A" + i, "ACC-1", "100", T0 + i * 1000L), T0 + i * 1000L);
        }
        assertTrue(h.extractOutputValues().isEmpty(), "9 fills below TRADE_BURST_1M threshold 10");
        h.processElement(fill("EVT-A10", "ACC-1", "100", T0 + 10_000L), T0 + 10_000L);
        List<AlertHit> hits = h.extractOutputValues();
        assertEquals(1, hits.size());
        AlertHit burst = hits.get(0);
        assertEquals("TRADE_BURST_1M", burst.ruleCode);
        assertEquals("TRADE_BURST_1M@1.0|WIN:ACC-1:" + T0, burst.occurrenceKey);
        assertEquals("2026-12-26 10:00:10.000", burst.occurredAt);

        // same eventId redelivery must not change burst count; amount accumulated so far = 1000
        h.processElement(fill("EVT-A10", "ACC-1", "100", T0 + 10_000L), T0 + 10_000L);
        h.processElement(fill("EVT-A11", "ACC-1", "4999000", T0 + 11_000L), T0 + 11_000L);
        hits = h.extractOutputValues();
        assertEquals(2, hits.size(), "daily amount threshold reached at 5,000,000");
        AlertHit daily = hits.get(1);
        assertEquals("ACCOUNT_DAILY_AMOUNT", daily.ruleCode);
        assertEquals("ACCOUNT_DAILY_AMOUNT@1.0|WIN:ACC-1:2026-12-26", daily.occurrenceKey);
        assertEquals("5000000", RiskJson.parseData(daily.actualJson).get("amountSum"));
        assertEquals("5000000.00", daily.occurredAt == null ? null : new java.math.BigDecimal(
                String.valueOf(RiskJson.parseData(daily.actualJson).get("amountSum"))).setScale(2).toPlainString());
        assertEquals("5000000", RiskJson.parseData(daily.actualImpactJson).get("amount"));
        assertNotNull(daily.windowStart);
        assertEquals("2026-12-26 00:00:00.000", daily.windowStart);
        assertEquals("2026-12-27 00:00:00.000", daily.windowEnd);
        // no more hits from repeated eventId after both rules fired
        h.processElement(fill("EVT-A11", "ACC-1", "4999000", T0 + 11_000L), T0 + 11_000L);
        assertEquals(2, h.extractOutputValues().size());
        h.close();
    }
}
