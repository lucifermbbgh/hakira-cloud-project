package com.hakira.ledger.flink.market.function;

import com.hakira.ledger.flink.contract.EventEnvelopeNormalizer;
import com.hakira.ledger.flink.market.metrics.MarketMetrics;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.model.RawKafkaRecord;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.ledger.RiskTestSupport;
import com.hakira.ledger.flink.testsupport.RecordingJdbc;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.util.Collector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** B2 ingest 三态：insert / duplicate 继续下游；EVENT_ID_CONFLICT 写 DLQ 后必须 return（不再发往下游）。 */
class MarketIngestFunctionTest {
    private RecordingJdbc.State db;
    private RiskRunLedger ledger;
    private MarketMetrics metrics;
    private MarketIngestFunction fn;
    private String mode = "INSERT";
    private String existingHash;

    @BeforeEach
    void setUp() throws Exception {
        db = RecordingJdbc.install();
        ledger = RiskTestSupport.ledger(db, "SJR-B2-INGEST-TEST", "LIVE");
        metrics = new MarketMetrics();
        Field f = MarketMetrics.class.getDeclaredField("lastFlushMs");
        f.setAccessible(true);
        f.setLong(metrics, System.currentTimeMillis());
        fn = new MarketIngestFunction(ledger, new EventEnvelopeNormalizer(), metrics);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (fn != null) fn.close();
        if (db != null) db.close();
    }

    static final class Collect implements Collector<NormalizedEvent> {
        final List<NormalizedEvent> out = new ArrayList<>();
        @Override public void collect(NormalizedEvent record) { out.add(record); }
        @Override public void close() { }
    }

    private static String payload(String eventId, String type) {
        return "{\"eventId\":\"" + eventId + "\",\"type\":\"" + type + "\",\"source\":\"watchlist-collector\","
                + "\"schemaVersion\":\"1.0\",\"occurredAt\":\"2026-12-27T00:30:00.000+08:00\","
                + "\"data\":{\"code\":\"600000\"}}";
    }

    private static RawKafkaRecord raw(String text) {
        return new RawKafkaRecord("market-quote", 0, 7L, System.currentTimeMillis(), text.getBytes(StandardCharsets.UTF_8));
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest(bytes)) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private void install() {
        db.respond(call -> {
            String s = call.oneLineSql();
            if (s.startsWith("UPDATE stream_job_run")) return RecordingJdbc.Reply.update(1);
            if (s.startsWith("INSERT INTO stream_event_record")) {
                if ("INSERT".equals(mode)) return RecordingJdbc.Reply.update(1);
                throw new SQLException("Duplicate entry for key PRIMARY", "23000", 1062);
            }
            if (s.startsWith("SELECT raw_payload_hash FROM stream_event_record WHERE event_id=?")) {
                return RecordingJdbc.Reply.rows(new Object[]{existingHash});
            }
            if (s.startsWith("INSERT INTO stream_dlq_event")) return RecordingJdbc.Reply.update(1);
            throw new AssertionError("unexpected SQL: " + s);
        });
    }

    @Test
    void insertedContinuesDownstreamAndCountsCanonicalInserted() throws Exception {
        mode = "INSERT"; install();
        fn.open(new Configuration());
        String text = payload("EVT-ING-1", "MARKET.QUOTE_SNAPSHOT");
        Collect c = new Collect();
        fn.processElement(raw(text), null, c);
        assertEquals(1, c.out.size());
        assertEquals("EVT-ING-1", c.out.get(0).eventId);
        assertTrue(db.callsContaining("INSERT INTO stream_dlq_event").isEmpty());
        assertEquals(1, metrics.pendingCanonicalInserted());
        assertEquals(0, metrics.pendingCanonicalDuplicates());
        assertEquals(0, metrics.pendingDlq());
        assertEquals(1, metrics.pendingInput());
    }

    @Test
    void duplicateSameHashStillContinuesDownstreamButNoSecondCanonicalRow() throws Exception {
        mode = "DUPLICATE"; install();
        fn.open(new Configuration());
        String text = payload("EVT-ING-1", "MARKET.QUOTE_SNAPSHOT");
        existingHash = sha256Hex(text.getBytes(StandardCharsets.UTF_8));
        Collect c = new Collect();
        fn.processElement(raw(text), null, c);
        assertEquals(1, c.out.size(), "canonical duplicate 不禁用评估（仍应发往下游）");
        assertTrue(db.callsContaining("INSERT INTO stream_dlq_event").isEmpty());
        assertEquals(0, metrics.pendingCanonicalInserted());
        assertEquals(1, metrics.pendingCanonicalDuplicates());
        assertEquals(0, metrics.pendingDlq());
    }

    @Test
    void conflictWritesDlqAndStopsBeforeDownstream() throws Exception {
        mode = "CONFLICT"; install();
        fn.open(new Configuration());
        String text = payload("EVT-ING-1", "MARKET.QUOTE_SNAPSHOT");
        String ourHash = sha256Hex(text.getBytes(StandardCharsets.UTF_8));
        existingHash = "f".repeat(64);
        Collect c = new Collect();
        fn.processElement(raw(text), null, c);
        assertEquals(0, c.out.size(), "EVENT_ID_CONFLICT must NOT be emitted downstream (no snapshot/alert/announcement)");
        RecordingJdbc.Call dlq = db.onlyCallContaining("INSERT INTO stream_dlq_event");
        assertEquals("EVENT_ID_CONFLICT", dlq.arg(5));
        assertEquals("existingHash=" + existingHash + " newHash=" + ourHash, dlq.arg(6));
        assertEquals(1, metrics.pendingDlq());
        assertEquals(0, metrics.pendingCanonicalInserted());
        assertEquals(0, metrics.pendingCanonicalDuplicates());
        assertEquals(1, metrics.pendingInput());
    }

    @Test
    void unsupportedEventTypeWritesDlqAndDoesNotEmit() throws Exception {
        install();
        db.respond(call -> {
            String s = call.oneLineSql();
            if (s.startsWith("UPDATE stream_job_run")) return RecordingJdbc.Reply.update(1);
            if (s.startsWith("INSERT INTO stream_dlq_event")) return RecordingJdbc.Reply.update(1);
            throw new AssertionError("unexpected SQL: " + s);
        });
        fn.open(new Configuration());
        Collect c = new Collect();
        fn.processElement(raw(payload("EVT-ING-2", "ORDER_FILLED")), null, c);
        assertTrue(c.out.isEmpty());
        RecordingJdbc.Call dlq = db.onlyCallContaining("INSERT INTO stream_dlq_event");
        assertEquals("EVENT_TYPE_UNSUPPORTED", dlq.arg(5));
        assertEquals(1, metrics.pendingDlq());
        assertTrue(db.callsContaining("INSERT INTO stream_event_record").isEmpty());
    }
}
