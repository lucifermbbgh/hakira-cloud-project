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
import org.apache.flink.api.common.state.MapState;
import org.apache.flink.streaming.api.operators.KeyedProcessOperator;
import org.apache.flink.streaming.runtime.streamrecord.StreamRecord;
import org.apache.flink.streaming.util.KeyedOneInputStreamOperatorTestHarness;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * PHASE3-03 B1 FillGraceFunction（Flink operator harness）：
 * processing-time timer = now + graceMs；到点无 link → Hit(TIMER:sourceEventId)；有 link → 无 hit；
 * 同 fillId 多 eventId 各自 timer；查询异常 → LOOKUP_FAILED；处理完后 state 清理。
 */
class FillGraceFunctionTest {
    private RecordingJdbc.State db;
    private RiskRunLedger ledger;
    private GraceDb handler;

    @BeforeEach
    void setUp() throws Exception {
        db = RecordingJdbc.install();
        handler = new GraceDb();
        db.respond(handler);
        ledger = RiskTestSupport.ledger(db, "SJR-GRACE-TEST", "LIVE");
    }

    @AfterEach
    void tearDown() { if (db != null) db.close(); }

    static class GraceDb implements RecordingJdbc.Handler {
        boolean linkPresent = false;
        boolean throwOnLink = false;
        boolean throwOnLog = false;
        int linkQueries = 0;
        int logQueries = 0;

        @Override
        public RecordingJdbc.Reply handle(RecordingJdbc.Call c) throws SQLException {
            String s = c.oneLineSql();
            if (s.startsWith("SELECT fill_id, entry_id, voucher_no, create_time FROM trade_voucher_link")) {
                if (throwOnLink) throw new SQLException("link db down", "08001", 0);
                linkQueries++;
                return linkPresent ? RecordingJdbc.Reply.rows(new Object[]{"FILL-1", "JE-1", "V-1",
                        "2026-12-26 14:00:00.000"}) : RecordingJdbc.Reply.rows();
            }
            if (s.startsWith("SELECT status, entry_id, voucher_no, error_msg FROM event_consume_log")) {
                if (throwOnLog) throw new SQLException("consume log down", "08001", 0);
                logQueries++;
                return RecordingJdbc.Reply.rows(new Object[]{"FAILED", null, null, "boom"});
            }
            throw new AssertionError("unexpected SQL: " + c);
        }
    }

    private static Map<String, Object> fillData() {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("fillId", "FILL-1"); d.put("orderId", "ORD-1"); d.put("accountId", "ACC-1");
        d.put("code", "600000"); d.put("side", "BUY"); d.put("price", "100"); d.put("qty", "10");
        d.put("amount", "1000"); d.put("commission", "1"); d.put("stampDuty", "2"); d.put("transferFee", "1");
        d.put("tradeDate", "2026-12-26");
        return d;
    }

    private static NormalizedEvent filled(String eventId, int minute) {
        return RiskTestSupport.event(eventId, "ORDER_FILLED", fillData(),
                LocalDateTime.of(2026, 12, 26, 14, minute, 0), false);
    }

    private KeyedOneInputStreamOperatorTestHarness<String, NormalizedEvent, AlertHit> newHarness() throws Exception {
        Connection conn = DriverManager.getConnection(db.url, "u", "p");
        RiskObservationDao dao = new RiskObservationDao(conn);
        KeyedProcessOperator<String, NormalizedEvent, AlertHit> op =
                new KeyedProcessOperator<>(new FillGraceFunction(ledger, new RiskMetrics(), dao));
        KeySelector<NormalizedEvent, String> key = e -> EventFields.text(RiskJson.parseData(e.dataJson), "fillId");
        return new KeyedOneInputStreamOperatorTestHarness<>(op, key, Types.STRING);
    }

    private static List<EvalSkip> skips(KeyedOneInputStreamOperatorTestHarness<String, NormalizedEvent, AlertHit> h) {
        List<EvalSkip> out = new ArrayList<>();
        java.util.concurrent.ConcurrentLinkedQueue<StreamRecord<EvalSkip>> q = h.getSideOutput(RiskTags.SKIP_TAG);
        if (q != null) for (StreamRecord<EvalSkip> r : q) out.add(r.getValue());
        return out;
    }

    @Test
    void graceTimerFiresAtNowPlusGraceAndEmitsHitWhenLinkMissing() throws Exception {
        KeyedOneInputStreamOperatorTestHarness<String, NormalizedEvent, AlertHit> h = newHarness();
        h.open();
        h.setProcessingTime(0L);
        h.processElement(filled("EVT-G1", 30), 0L);

        h.setProcessingTime(119999L);
        assertEquals(0, handler.linkQueries, "grace not elapsed yet");
        assertTrue(h.extractOutputValues().isEmpty());

        h.setProcessingTime(120000L);
        assertEquals(1, handler.linkQueries);
        assertEquals(1, handler.logQueries);
        List<AlertHit> hits = h.extractOutputValues();
        assertEquals(1, hits.size());
        AlertHit hit = hits.get(0);
        assertEquals("FILL_WITHOUT_VOUCHER", hit.ruleCode);
        assertEquals("HIGH", hit.severity);
        assertEquals("FILL_WITHOUT_VOUCHER@1.0|TIMER:EVT-G1", hit.occurrenceKey);
        assertEquals("FILL_WITHOUT_VOUCHER@1.0|TRADE_FILL:FILL-1", hit.dedupeKey());
        assertEquals("FILL-1", hit.subjectId);
        assertEquals("FILL-1", hit.fillId);
        assertEquals("ACC-1", hit.accountId);
        assertEquals("2026-12-26 14:30:00.000", hit.occurredAt);
        assertEquals(List.of("EVT-G1"), hit.sourceEventIds);
        Map<String, Object> actual = RiskJson.parseData(hit.actualJson);
        assertEquals(false, actual.get("linkFound"));
        assertEquals("FAILED", actual.get("consumeLogStatus"));
        assertEquals("1000", actual.get("amount"));
        assertEquals("4", actual.get("fees"));
        assertEquals("1004", RiskJson.parseData(hit.potentialImpactJson).get("amount"));
        assertEquals("UNBOOKED_AMOUNT", RiskJson.parseData(hit.potentialImpactJson).get("type"));
        assertNull(hit.actualImpactJson);
        assertEquals("{\"voucherLink\":\"MISSING_AFTER_120000ms\"}", hit.expectedJson);
        List<Map<String, Object>> lookups = (List<Map<String, Object>>) RiskJson.parseData(hit.observedJson).get("lookups");
        assertEquals(2, lookups.size());
        assertEquals(false, ((Map<?, ?>) lookups.get(0).get("values")).get("found"));
        assertEquals("FAILED", ((Map<?, ?>) lookups.get(1).get("values")).get("status"));

        h.setProcessingTime(300000L);
        assertEquals(1, h.extractOutputValues().size(), "pending entry removed -> no second hit");
        assertEquals(1, handler.linkQueries);
        h.close();
    }

    @Test
    void existingVoucherLinkProducesNoHitButStillCleansState() throws Exception {
        handler.linkPresent = true;
        KeyedOneInputStreamOperatorTestHarness<String, NormalizedEvent, AlertHit> h = newHarness();
        h.open();
        h.setProcessingTime(0L);
        h.processElement(filled("EVT-G2", 30), 0L);
        h.setProcessingTime(120000L);
        assertEquals(1, handler.linkQueries);
        assertTrue(h.extractOutputValues().isEmpty(), "link found -> no FILL_WITHOUT_VOUCHER hit");
        assertTrue(skips(h).isEmpty());
        h.setProcessingTime(120000L + 120000L);
        assertEquals(1, handler.linkQueries);
        h.close();
    }

    @Test
    void sameFillDifferentEventIdsEachGetTheirOwnTimerAndOccurrenceKey() throws Exception {
        KeyedOneInputStreamOperatorTestHarness<String, NormalizedEvent, AlertHit> h = newHarness();
        h.open();
        h.setProcessingTime(0L);
        h.processElement(filled("EVT-G3", 30), 0L);
        h.setProcessingTime(50000L);
        h.processElement(filled("EVT-G4", 31), 50000L);
        h.setProcessingTime(120000L);
        assertEquals(1, h.extractOutputValues().size(), "only the first deadline has elapsed");
        assertEquals("FILL_WITHOUT_VOUCHER@1.0|TIMER:EVT-G3", h.extractOutputValues().get(0).occurrenceKey);
        assertEquals(1, handler.linkQueries);
        h.setProcessingTime(169999L);
        assertEquals(1, h.extractOutputValues().size());
        h.setProcessingTime(170000L);
        List<AlertHit> hits = h.extractOutputValues();
        assertEquals(2, hits.size());
        assertEquals("FILL_WITHOUT_VOUCHER@1.0|TIMER:EVT-G4", hits.get(1).occurrenceKey);
        assertEquals(List.of("EVT-G4"), hits.get(1).sourceEventIds);
        assertEquals(2, handler.linkQueries);
        h.close();
    }

    @Test
    void lookupFailureAtTimerEmitsLookupFailedSkipAndRemovesPending() throws Exception {
        handler.throwOnLink = true;
        KeyedOneInputStreamOperatorTestHarness<String, NormalizedEvent, AlertHit> h = newHarness();
        h.open();
        h.setProcessingTime(0L);
        h.processElement(filled("EVT-G5", 30), 0L);
        h.setProcessingTime(120000L);
        assertTrue(h.extractOutputValues().isEmpty(), "lookup exception must not produce a false hit");
        List<EvalSkip> s = skips(h);
        assertEquals(1, s.size());
        assertEquals("FILL_WITHOUT_VOUCHER", s.get(0).ruleCode);
        assertEquals("LOOKUP_FAILED", s.get(0).reasonCode);
        assertTrue(s.get(0).detail.contains("link db down"));
        assertEquals("EVT-G5", s.get(0).eventId);
        h.setProcessingTime(400000L);
        assertEquals(1, skips(h).size(), "state removed after skip; no retry until replay");
        h.close();
    }

    @Test
    void duplicateEventIdBeforeDeadlineIsEvaluatedOnce() throws Exception {
        KeyedOneInputStreamOperatorTestHarness<String, NormalizedEvent, AlertHit> h = newHarness();
        h.open();
        h.setProcessingTime(0L);
        h.processElement(filled("EVT-G6", 30), 0L);
        h.processElement(filled("EVT-G6", 30), 0L);
        h.setProcessingTime(120000L);
        assertEquals(1, h.extractOutputValues().size());
        assertEquals(1, handler.linkQueries, "pending MapState keyed by eventId overwrites; timer fires once");
        h.close();
    }

    @Test
    void consumeLogLookupExceptionAlsoProducesLookupFailedSkip() throws Exception {
        handler.throwOnLog = true;
        KeyedOneInputStreamOperatorTestHarness<String, NormalizedEvent, AlertHit> h = newHarness();
        h.open();
        h.setProcessingTime(0L);
        h.processElement(filled("EVT-G7", 30), 0L);
        h.setProcessingTime(120000L);
        assertTrue(h.extractOutputValues().isEmpty());
        List<EvalSkip> s = skips(h);
        assertEquals(1, s.size());
        assertEquals("LOOKUP_FAILED", s.get(0).reasonCode);
        assertTrue(s.get(0).detail.contains("consume log down"));
        h.close();
    }
}
