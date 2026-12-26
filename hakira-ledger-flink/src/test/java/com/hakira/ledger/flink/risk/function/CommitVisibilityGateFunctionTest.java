package com.hakira.ledger.flink.risk.function;

import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.ledger.RiskTestSupport;
import com.hakira.ledger.flink.risk.metrics.RiskMetrics;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.model.EvalSkip;
import com.hakira.ledger.flink.risk.rule.EventFields;
import com.hakira.ledger.flink.risk.rule.RiskObservationDao;
import com.hakira.ledger.flink.risk.util.RiskJson;
import com.hakira.ledger.flink.testsupport.RecordingJdbc;
import org.apache.flink.api.common.typeinfo.Types;
import org.apache.flink.api.java.functions.KeySelector;
import org.apache.flink.streaming.api.operators.KeyedProcessOperator;
import org.apache.flink.streaming.runtime.streamrecord.StreamRecord;
import org.apache.flink.streaming.util.KeyedOneInputStreamOperatorTestHarness;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PHASE3-03 B1 CommitVisibilityGateFunction（Flink operator harness）：
 * audit 已发但 journal_entry 尚未提交可见 → 不产生 Hit；重试内可见 → 正常评估命中；
 * 耗尽 → 单个 LOOKUP_NOT_VISIBLE skip；查询异常 → LOOKUP_FAILED；同 entry 多 eventId 各自 pending。
 */
class CommitVisibilityGateFunctionTest {
    private RecordingJdbc.State db;
    private RiskRunLedger ledger;
    private GateDb handler;

    @BeforeEach
    void setUp() throws Exception {
        db = RecordingJdbc.install();
        handler = new GateDb();
        db.respond(handler);
        ledger = RiskTestSupport.ledger(db, "SJR-GATE-TEST", "LIVE");
    }

    @AfterEach
    void tearDown() { if (db != null) db.close(); }

    static class GateDb implements RecordingJdbc.Handler {
        String mode = "never"; // immediate | after | never
        boolean fail = false;
        boolean balanced = false;
        int checks = 0;

        @Override
        public RecordingJdbc.Reply handle(RecordingJdbc.Call c) throws SQLException {
            String s = c.oneLineSql();
            if (s.startsWith("SELECT 1 FROM journal_entry WHERE")) {
                if (fail) throw new SQLException("db down", "08001", 0);
                checks++;
                boolean visible = "immediate".equals(mode) || ("after".equals(mode) && checks >= 2);
                return visible ? RecordingJdbc.Reply.rows(new Object[]{1}) : RecordingJdbc.Reply.rows();
            }
            if (s.startsWith("SELECT entry_id, entry_date")) {
                if (balanced) {
                    return RecordingJdbc.Reply.rows(new Object[]{"JE-1", "2026-12-26", "V-1",
                            new BigDecimal("1000"), new BigDecimal("1000"), "POSTED"});
                }
                return RecordingJdbc.Reply.rows(new Object[]{"JE-1", "2026-12-26", "V-1",
                        new BigDecimal("1100"), new BigDecimal("1000"), "POSTED"});
            }
            if (s.startsWith("SELECT COALESCE(SUM(debit_amount)")) {
                return RecordingJdbc.Reply.rows(balanced
                        ? new Object[]{new BigDecimal("1000"), new BigDecimal("1000"), 2L}
                        : new Object[]{new BigDecimal("1000"), new BigDecimal("1000"), 2L});
            }
            if (s.startsWith("SELECT fill_id, entry_id")) {
                return RecordingJdbc.Reply.rows(); // no link -> amount sub-check skipped (balanced case has no reasons)
            }
            throw new AssertionError("unexpected SQL: " + c);
        }
    }

    private static NormalizedEvent booked(String eventId) {
        return RiskTestSupport.event(eventId, "AUDIT.TRADE_BOOKED",
                RiskJson.map("operation", "TRADE_BOOKED", "entityType", "JOURNAL_ENTRY", "entityId", "JE-1",
                        "operator", "tester"),
                LocalDateTime.of(2026, 12, 26, 14, 30, 0), false);
    }

    private KeyedOneInputStreamOperatorTestHarness<String, NormalizedEvent, AlertHit> newHarness() throws Exception {
        Connection conn = DriverManager.getConnection(db.url, "u", "p");
        RiskObservationDao dao = new RiskObservationDao(conn);
        KeyedProcessOperator<String, NormalizedEvent, AlertHit> op =
                new KeyedProcessOperator<>(new CommitVisibilityGateFunction(ledger, new RiskMetrics(), dao));
        KeySelector<NormalizedEvent, String> key = e -> EventFields.text(RiskJson.parseData(e.dataJson), "entityId");
        return new KeyedOneInputStreamOperatorTestHarness<>(op, key, Types.STRING);
    }

    private static List<EvalSkip> skips(KeyedOneInputStreamOperatorTestHarness<String, NormalizedEvent, AlertHit> h) {
        List<EvalSkip> out = new ArrayList<>();
        java.util.concurrent.ConcurrentLinkedQueue<StreamRecord<EvalSkip>> q = h.getSideOutput(RiskTags.SKIP_TAG);
        if (q != null) for (StreamRecord<EvalSkip> r : q) out.add(r.getValue());
        return out;
    }

    @Test
    void invisibleAtGraceThenVisibleWithinRetryWindowProducesHitOnlyAfterVisibility() throws Exception {
        handler.mode = "after";
        KeyedOneInputStreamOperatorTestHarness<String, NormalizedEvent, AlertHit> h = newHarness();
        h.open();
        h.setProcessingTime(0L);
        h.processElement(booked("EVT-V1"), 0L);

        h.setProcessingTime(2999L);
        assertEquals(0, handler.checks, "no DB check before processing-time grace");
        assertTrue(h.extractOutputValues().isEmpty());

        h.setProcessingTime(3000L);
        assertEquals(1, handler.checks, "first check at grace");
        assertTrue(h.extractOutputValues().isEmpty(), "not visible yet -> no hit, no VOUCHER_NOT_FOUND");
        assertTrue(skips(h).isEmpty());

        h.setProcessingTime(4999L);
        assertEquals(1, handler.checks, "next retry is 2000ms later");
        assertTrue(h.extractOutputValues().isEmpty());

        h.setProcessingTime(5000L);
        assertEquals(2, handler.checks);
        List<AlertHit> hits = h.extractOutputValues();
        assertEquals(1, hits.size(), "committed journal found at retry -> evaluated once");
        AlertHit hit = hits.get(0);
        assertEquals("VOUCHER_BOOKING_MISMATCH", hit.ruleCode);
        assertEquals("HIGH", hit.severity);
        assertEquals("JOURNAL_ENTRY:JE-1", hit.subjectType + ":" + hit.subjectId);
        assertEquals("VOUCHER_BOOKING_MISMATCH@1.0|EVT:EVT-V1", hit.occurrenceKey);
        assertEquals("VOUCHER_BOOKING_MISMATCH@1.0|JOURNAL_ENTRY:JE-1", hit.dedupeKey());
        assertEquals(List.of("NOT_BALANCED", "LINE_SUM_MISMATCH"),
                RiskJson.parseData(hit.actualJson).get("reasonCodes"));
        assertNotNull(hit.detectedAt);
        assertTrue(skips(h).isEmpty());

        h.setProcessingTime(20000L);
        assertEquals(1, h.extractOutputValues().size(), "timer entry removed after evaluation");
        h.close();
    }

    @Test
    void neverVisibleExhaustsGraceAndRetriesThenEmitsSingleLookupNotVisibleSkip() throws Exception {
        handler.mode = "never";
        KeyedOneInputStreamOperatorTestHarness<String, NormalizedEvent, AlertHit> h = newHarness();
        h.open();
        h.setProcessingTime(0L);
        h.processElement(booked("EVT-V2"), 0L);

        h.setProcessingTime(3000L);
        assertEquals(1, handler.checks);
        h.setProcessingTime(5000L);
        assertEquals(2, handler.checks, "retry delay 2000ms");
        h.setProcessingTime(10000L);
        assertEquals(3, handler.checks, "retry delay 5000ms");
        h.setProcessingTime(19999L);
        assertEquals(3, handler.checks);
        assertTrue(h.extractOutputValues().isEmpty());
        assertTrue(skips(h).isEmpty());

        h.setProcessingTime(20000L);
        assertEquals(4, handler.checks, "retry delay 10000ms -> final check at 20s");
        assertTrue(h.extractOutputValues().isEmpty(), "LOOKUP_NOT_VISIBLE is never a Hit (no VOUCHER_NOT_FOUND alert)");
        List<EvalSkip> s = skips(h);
        assertEquals(1, s.size());
        assertEquals("VOUCHER_BOOKING_MISMATCH", s.get(0).ruleCode);
        assertEquals("EVT-V2", s.get(0).eventId);
        assertEquals("LOOKUP_NOT_VISIBLE", s.get(0).reasonCode);
        assertTrue(s.get(0).detail.contains("JE-1"));
        assertEquals("AUDIT.TRADE_BOOKED", s.get(0).eventType);
        assertEquals("2026-12-26 14:30:00.000", s.get(0).occurredAt);

        h.setProcessingTime(60000L);
        assertEquals(4, handler.checks, "no further retries after exhaustion");
        assertEquals(1, skips(h).size());
        h.close();
    }

    @Test
    void visibilityQueryExceptionEmitsLookupFailedAndStopsRetrying() throws Exception {
        handler.fail = true;
        KeyedOneInputStreamOperatorTestHarness<String, NormalizedEvent, AlertHit> h = newHarness();
        h.open();
        h.setProcessingTime(0L);
        h.processElement(booked("EVT-V3"), 0L);
        h.setProcessingTime(3000L);
        assertEquals(0, handler.checks);
        assertTrue(h.extractOutputValues().isEmpty());
        List<EvalSkip> s = skips(h);
        assertEquals(1, s.size());
        assertEquals("LOOKUP_FAILED", s.get(0).reasonCode);
        assertTrue(s.get(0).detail.contains("db down"));
        h.setProcessingTime(60000L);
        assertEquals(1, skips(h).size());
        h.close();
    }

    @Test
    void multipleEventIdsForSameEntryArePendingIndependently() throws Exception {
        handler.mode = "immediate";
        KeyedOneInputStreamOperatorTestHarness<String, NormalizedEvent, AlertHit> h = newHarness();
        h.open();
        h.setProcessingTime(0L);
        h.processElement(booked("EVT-A"), 0L);
        h.processElement(booked("EVT-B"), 0L);
        h.setProcessingTime(3000L);
        List<AlertHit> hits = h.extractOutputValues();
        assertEquals(2, hits.size());
        List<String> keys = new ArrayList<>();
        for (AlertHit hit : hits) keys.add(hit.occurrenceKey);
        assertTrue(keys.contains("VOUCHER_BOOKING_MISMATCH@1.0|EVT:EVT-A"));
        assertTrue(keys.contains("VOUCHER_BOOKING_MISMATCH@1.0|EVT:EVT-B"));
        assertEquals(2, handler.checks);
        h.close();
    }

    @Test
    void duplicateEventIdRedeliveryOverwritesPendingAndEvaluatesOnce() throws Exception {
        handler.mode = "immediate";
        KeyedOneInputStreamOperatorTestHarness<String, NormalizedEvent, AlertHit> h = newHarness();
        h.open();
        h.setProcessingTime(0L);
        h.processElement(booked("EVT-DUP"), 0L);
        h.processElement(booked("EVT-DUP"), 0L);
        h.setProcessingTime(3000L);
        assertEquals(1, h.extractOutputValues().size(), "same eventId pending overwritten, single evaluation");
        assertEquals(1, handler.checks);
        h.close();
    }

    @Test
    void visibleButBalancedVoucherProducesNoHitAndNoSkip() throws Exception {
        handler.mode = "immediate";
        handler.balanced = true;
        KeyedOneInputStreamOperatorTestHarness<String, NormalizedEvent, AlertHit> h = newHarness();
        h.open();
        h.setProcessingTime(0L);
        h.processElement(booked("EVT-V4"), 0L);
        h.setProcessingTime(3000L);
        assertEquals(1, handler.checks);
        assertTrue(h.extractOutputValues().isEmpty());
        assertTrue(skips(h).isEmpty());
        h.close();
    }
}
