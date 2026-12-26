package com.hakira.ledger.flink.sink;

import com.hakira.ledger.flink.ledger.StreamRunLedger;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.testsupport.RecordingJdbc;
import com.hakira.ledger.flink.testsupport.SchemaSql;
import org.apache.flink.configuration.Configuration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PHASE3-02 B0: StreamEventJdbcSink 幂等归类（新插入 / 同 hash 重复 / 异 hash 冲突 DLQ）。 */
class StreamEventJdbcSinkTest {

    private RecordingJdbc.State db;
    private StreamRunLedger ledger;
    private StreamEventJdbcSink sink;

    @BeforeEach
    void setUp() throws Exception {
        db = RecordingJdbc.install();
        ledger = newLedger(db, "SJR-1", "LIVE");
        sink = new StreamEventJdbcSink(ledger);
        sink.open(new Configuration());
    }

    @AfterEach
    void tearDown() throws Exception {
        if (sink != null) sink.close();
        if (db != null) db.close();
    }

    private static StreamRunLedger newLedger(RecordingJdbc.State db, String runId, String runMode) throws Exception {
        Constructor<StreamRunLedger> ctor = StreamRunLedger.class.getDeclaredConstructor(
                String.class, String.class, String.class, String.class, String.class);
        ctor.setAccessible(true);
        return ctor.newInstance(db.url, "tester", "secret", runId, runMode);
    }

    private static NormalizedEvent event(String eventId, String hash, String rawPayload, long offset) {
        NormalizedEvent e = new NormalizedEvent();
        e.eventId = eventId;
        e.eventType = "ORDER_FILLED";
        e.source = "unit-test";
        e.schemaVersion = "1.0";
        e.eventIdOrigin = "ENVELOPE";
        e.topic = "trade-events";
        e.partitionNo = 0;
        e.kafkaOffset = offset;
        e.occurredAtEpochMs = 1798519200000L;
        e.occurredAt = "2026-12-28 10:00:00.000";
        e.publishedAt = "2026-12-28 10:00:01.000";
        e.receivedAt = "2026-12-28 10:00:02.000";
        e.tradeDate = "2026-12-28";
        e.subject = "subject-1";
        e.correlationId = "corr-1";
        e.rawPayloadHash = hash;
        e.rawPayload = rawPayload;
        e.dataJson = "{\"tradeDate\":\"2026-12-28\"}";
        return e;
    }

    private static SQLException duplicateKey() {
        return new SQLException("Duplicate entry for key", "23000", 1062);
    }

    /** ledger.addCounts 写入 stream_job_run 的增量参数顺序：input/output/duplicate/late/dlq/runId。 */
    private List<RecordingJdbc.Call> countCalls() {
        return db.callsContaining("input_count=input_count+?");
    }

    private boolean modifiesCanonical(RecordingJdbc.Call c) {
        String s = c.sql.trim().toLowerCase();
        return (s.startsWith("update") || s.startsWith("delete")) && s.contains("stream_event_record");
    }

    private long countTotal(int argIndex) {
        long sum = 0;
        for (RecordingJdbc.Call c : countCalls()) sum += ((Number) c.args.get(argIndex)).longValue();
        return sum;
    }

    @Test
    void insertsCanonicalEventAndCountsOutput() throws Exception {
        NormalizedEvent e = event("E-1", "hash-1", "{\"a\":1}", 100L);

        sink.invoke(e, null);

        RecordingJdbc.Call c = db.onlyCallContaining("INSERT INTO stream_event_record");
        assertEquals(21, c.args.size());
        assertEquals("E-1", c.args.get(0));
        assertEquals("ORDER_FILLED", c.args.get(1));
        assertEquals("unit-test", c.args.get(2));
        assertEquals("1.0", c.args.get(3));
        assertEquals("ENVELOPE", c.args.get(4));
        assertEquals("trade-events", c.args.get(5));
        assertEquals(0, c.args.get(6));
        assertEquals(100L, c.args.get(7));
        assertEquals(e.occurredAt, c.args.get(8));
        assertEquals(e.publishedAt, c.args.get(9));
        assertEquals(e.receivedAt, c.args.get(10));
        assertNotNull(c.args.get(11), "visible_at 必须写入当前时间");
        assertEquals("2026-12-28", c.args.get(12));
        assertEquals(0, c.args.get(13), "late_arrival=0");
        assertEquals(0, c.args.get(14), "LIVE 的 is_replay=0");
        assertEquals("subject-1", c.args.get(15));
        assertEquals("corr-1", c.args.get(16));
        assertEquals("hash-1", c.args.get(17));
        assertEquals(e.rawPayload, c.args.get(18));
        assertEquals(e.dataJson, c.args.get(19));
        assertEquals("SJR-1", c.args.get(20));

        List<RecordingJdbc.Call> counts = countCalls();
        assertEquals(1, counts.size());
        assertEquals(List.of(0L, 1L, 0L, 0L, 0L, "SJR-1"), counts.get(0).args, "新插入 output+1");
        assertTrue(db.callsContaining("stream_dlq_event").isEmpty());
        assertTrue(db.callsContaining("SELECT raw_payload_hash").isEmpty());
    }

    @Test
    void replayModeAndLateFlagAreBoundAsTinyints() throws Exception {
        sink.close();
        sink = new StreamEventJdbcSink(newLedger(db, "SJR-1", "REPLAY"));
        sink.open(new Configuration());
        NormalizedEvent e = event("E-1", "hash-1", "{}", 100L);
        e.lateArrival = true;

        sink.invoke(e, null);

        RecordingJdbc.Call c = db.onlyCallContaining("INSERT INTO stream_event_record");
        assertEquals(1, c.args.get(13), "late_arrival=1");
        assertEquals(1, c.args.get(14), "REPLAY 的 is_replay=1");
    }

    @Test
    void duplicateEventWithSameHashCountsDuplicateWithoutDlqOrRewrite() throws Exception {
        db.respond(call -> {
            if (call.sql.contains("INSERT INTO stream_event_record")) throw duplicateKey();
            if (call.sql.contains("SELECT raw_payload_hash")) return RecordingJdbc.Reply.rows(new Object[]{"hash-1"});
            return RecordingJdbc.Reply.update(1);
        });

        sink.invoke(event("E-1", "hash-1", "{\"a\":1}", 100L), null);

        assertEquals(1, db.callsContaining("INSERT INTO stream_event_record").size());
        RecordingJdbc.Call select = db.onlyCallContaining("SELECT raw_payload_hash");
        assertEquals(List.of("E-1"), select.args);
        assertTrue(db.callsContaining("INSERT INTO stream_dlq_event").isEmpty());
        List<RecordingJdbc.Call> counts = countCalls();
        assertEquals(1, counts.size());
        assertEquals(List.of(0L, 0L, 1L, 0L, 0L, "SJR-1"), counts.get(0).args, "同 hash duplicate+1 且不写 DLQ");
        assertTrue(db.calls().stream().noneMatch(this::modifiesCanonical),
                "canonical 只插不改：重复事件不得 UPDATE/DELETE 原行");
    }

    @Test
    void sameEventIdDifferentHashGoesToDlqWithEventIdConflict() throws Exception {
        db.respond(call -> {
            if (call.sql.contains("INSERT INTO stream_event_record")) throw duplicateKey();
            if (call.sql.contains("SELECT raw_payload_hash")) return RecordingJdbc.Reply.rows(new Object[]{"hash-old"});
            return RecordingJdbc.Reply.update(1);
        });
        NormalizedEvent e = event("E-1", "hash-new", "{\"changed\":true}", 101L);

        sink.invoke(e, null);

        RecordingJdbc.Call dlq = db.onlyCallContaining("INSERT INTO stream_dlq_event");
        assertEquals(9, dlq.args.size());
        assertEquals("trade-events", dlq.args.get(0));
        assertEquals(0, dlq.args.get(1));
        assertEquals(101L, dlq.args.get(2));
        assertEquals("E-1", dlq.args.get(3));
        assertEquals("EVENT_ID_CONFLICT", dlq.args.get(4));
        assertEquals("existingHash=hash-old newHash=hash-new", dlq.args.get(5));
        assertEquals("hash-new", dlq.args.get(6));
        assertEquals(e.rawPayload, dlq.args.get(7));
        assertEquals("SJR-1", dlq.args.get(8));
        assertTrue(dlq.sql.contains("ON DUPLICATE KEY UPDATE"), "冲突 DLQ 写入复用 upsert SQL");
        List<RecordingJdbc.Call> counts = countCalls();
        assertEquals(1, counts.size());
        assertEquals(List.of(0L, 0L, 0L, 0L, 1L, "SJR-1"), counts.get(0).args, "异 hash 冲突 dlq+1");
        assertTrue(db.calls().stream().noneMatch(this::modifiesCanonical),
                "异 hash 冲突不得改动 canonical 原行");
    }

    @Test
    void duplicateCoordinateWithUnknownEventIdWritesCoordinateConflict() throws Exception {
        db.respond(call -> {
            if (call.sql.contains("INSERT INTO stream_event_record")) throw duplicateKey();
            if (call.sql.contains("SELECT raw_payload_hash")) return RecordingJdbc.Reply.rows();
            return RecordingJdbc.Reply.update(1);
        });

        sink.invoke(event("E-new", "hash-new", "{}", 100L), null);

        RecordingJdbc.Call dlq = db.onlyCallContaining("INSERT INTO stream_dlq_event");
        assertEquals("E-new", dlq.args.get(3));
        assertEquals("EVENT_ID_CONFLICT", dlq.args.get(4));
        assertEquals("coordinate conflict: (topic, partition, offset) already exists", dlq.args.get(5));
        assertEquals("hash-new", dlq.args.get(6));
        assertEquals(List.of(0L, 0L, 0L, 0L, 1L, "SJR-1"), countCalls().get(0).args);
    }

    @Test
    void nonDuplicateSqlFailurePropagatesAndCountsNothing() throws Exception {
        db.respond(call -> { throw new SQLException("deadlock", "40001", 1213); });

        SQLException ex = assertThrows(SQLException.class,
                () -> sink.invoke(event("E-1", "hash-1", "{}", 100L), null));

        assertEquals("40001", ex.getSQLState());
        assertTrue(countCalls().isEmpty(), "非 1062 的 SQL 错误不得计入任何计数");
        assertTrue(db.callsContaining("stream_dlq_event").isEmpty());
        assertTrue(db.callsContaining("SELECT raw_payload_hash").isEmpty());
    }

    @Test
    void repeatedDeliveryKeepsSingleCanonicalRowAndClassifiesEachRetry() throws Exception {
        Map<String, String> canonical = new HashMap<>();
        Map<String, String> coords = new HashMap<>();
        List<RecordingJdbc.Call> dlqInserts = new ArrayList<>();
        db.respond(call -> {
            if (call.sql.contains("INSERT INTO stream_event_record")) {
                String id = (String) call.args.get(0);
                String coord = call.args.get(5) + ":" + call.args.get(6) + ":" + call.args.get(7);
                if (canonical.containsKey(id) || coords.containsKey(coord)) throw duplicateKey();
                canonical.put(id, (String) call.args.get(17));
                coords.put(coord, id);
                return RecordingJdbc.Reply.update(1);
            }
            if (call.sql.contains("SELECT raw_payload_hash")) {
                String id = (String) call.arg(1);
                String hash = canonical.get(id);
                return hash == null ? RecordingJdbc.Reply.rows() : RecordingJdbc.Reply.rows(new Object[]{hash});
            }
            if (call.sql.contains("INSERT INTO stream_dlq_event")) {
                dlqInserts.add(call);
                return RecordingJdbc.Reply.update(1);
            }
            return RecordingJdbc.Reply.update(1);
        });

        sink.invoke(event("E-1", "hash-1", "{\"v\":1}", 100L), null);
        sink.invoke(event("E-1", "hash-1", "{\"v\":1}", 100L), null);
        sink.invoke(event("E-1", "hash-2", "{\"v\":2}", 101L), null);
        sink.invoke(event("E-1", "hash-1", "{\"v\":1}", 102L), null);

        assertEquals(1, canonical.size(), "canonical 只应有 1 行");
        assertEquals("hash-1", canonical.get("E-1"), "canonical 原 hash 不得被覆盖");
        assertEquals(1, dlqInserts.size());
        assertEquals("EVENT_ID_CONFLICT", dlqInserts.get(0).args.get(4));
        assertEquals(101L, dlqInserts.get(0).args.get(2));
        assertEquals(4, countCalls().size());
        assertEquals(1L, countTotal(1), "output_count 合计 1");
        assertEquals(2L, countTotal(2), "duplicate_count 合计 2");
        assertEquals(0L, countTotal(3), "late_count 合计 0");
        assertEquals(1L, countTotal(4), "dlq_count 合计 1");
    }

    @Test
    void checkpointNotificationUpdatesLedgerAndSwallowsLedgerFailure() {
        sink.notifyCheckpointComplete(42L);
        RecordingJdbc.Call c = db.onlyCallContaining("SET checkpoint_no=?");
        assertEquals(Arrays.asList(42L, "SJR-1"), c.args);
        assertFalse(c.sql.contains("watermark_at=?"));

        db.respond(call -> {
            if (call.sql.contains("SET checkpoint_no=?")) throw new SQLException("ledger down", "08001", 0);
            return RecordingJdbc.Reply.update(1);
        });
        assertDoesNotThrow(() -> sink.notifyCheckpointComplete(43L), "checkpoint 账本更新失败不得影响 sink");
    }

    @Test
    void dlqSchemaUniqueKeyBacksUpsertWithoutDuplicatingRows() {
        String schema = SchemaSql.streamPlatform();
        assertTrue(schema.contains("UNIQUE KEY uk_stream_dlq (topic, partition_no, kafka_offset, reason_code)"),
                "同坐标同 reason 的 upsert 依赖 uk_stream_dlq 唯一键");
    }
}
