package com.hakira.ledger.flink.sink;

import com.hakira.ledger.flink.ledger.StreamRunLedger;
import com.hakira.ledger.flink.model.DlqRecord;
import com.hakira.ledger.flink.testsupport.RecordingJdbc;
import com.hakira.ledger.flink.testsupport.SchemaSql;
import org.apache.flink.configuration.Configuration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PHASE3-02 B0: StreamDlqJdbcSink 9 列绑定与 DLQ upsert 语义。 */
class StreamDlqJdbcSinkTest {

    private RecordingJdbc.State db;
    private StreamRunLedger ledger;
    private StreamDlqJdbcSink sink;

    @BeforeEach
    void setUp() throws Exception {
        db = RecordingJdbc.install();
        Constructor<StreamRunLedger> ctor = StreamRunLedger.class.getDeclaredConstructor(
                String.class, String.class, String.class, String.class, String.class);
        ctor.setAccessible(true);
        ledger = ctor.newInstance(db.url, "tester", "secret", "SJR-9", "LIVE");
        sink = new StreamDlqJdbcSink(ledger);
        sink.open(new Configuration());
    }

    @AfterEach
    void tearDown() throws Exception {
        if (sink != null) sink.close();
        if (db != null) db.close();
    }

    private static DlqRecord record(String reason, String detail, long offset) {
        DlqRecord d = new DlqRecord();
        d.topic = "trade-events";
        d.partitionNo = 2;
        d.kafkaOffset = offset;
        d.eventId = "E-bad";
        d.reasonCode = reason;
        d.reasonDetail = detail;
        d.payloadHash = "hash-bad";
        d.rawPayload = "{bad-json";
        return d;
    }

    private List<RecordingJdbc.Call> countCalls() {
        return db.callsContaining("input_count=input_count+?");
    }

    @Test
    void bindsAllNineColumnsAndCountsDlq() throws Exception {
        sink.invoke(record("JSON_INVALID", "malformed json", 77L), null);

        RecordingJdbc.Call call = db.onlyCallContaining("INSERT INTO stream_dlq_event");
        assertEquals(9, call.args.size());
        assertEquals("trade-events", call.args.get(0));
        assertEquals(2, call.args.get(1));
        assertEquals(77L, call.args.get(2));
        assertEquals("E-bad", call.args.get(3));
        assertEquals("JSON_INVALID", call.args.get(4));
        assertEquals("malformed json", call.args.get(5));
        assertEquals("hash-bad", call.args.get(6));
        assertEquals("{bad-json", call.args.get(7));
        assertEquals("SJR-9", call.args.get(8));
        List<RecordingJdbc.Call> counts = countCalls();
        assertEquals(1, counts.size());
        assertEquals(List.of(0L, 0L, 0L, 0L, 1L, "SJR-9"), counts.get(0).args, "DLQ 计数 +1");
    }

    @Test
    void upsertOnlyRefreshesLastSeenReasonDetailAndRunButNeverStatus() throws Exception {
        sink.invoke(record("JSON_INVALID", "first", 10L), null);
        sink.invoke(record("JSON_INVALID", "second", 10L), null);

        List<RecordingJdbc.Call> calls = db.callsContaining("INSERT INTO stream_dlq_event");
        assertEquals(2, calls.size());
        String sql = calls.get(0).oneLineSql();
        assertTrue(sql.contains("ON DUPLICATE KEY UPDATE last_seen_at=CURRENT_TIMESTAMP(3)"), sql);
        assertTrue(sql.contains("ingest_run_id=VALUES(ingest_run_id)"), sql);
        assertTrue(sql.contains("reason_detail=VALUES(reason_detail)"), sql);
        String updatePart = sql.substring(sql.indexOf("ON DUPLICATE KEY UPDATE"));
        assertFalse(updatePart.contains("status="), "upsert 不得把 RESOLVED 行回退为 OPEN: " + updatePart);
        assertEquals("second", calls.get(1).args.get(5), "同坐标重放只刷新 last_seen/reason_detail，不新增行");
        assertEquals(10L, calls.get(1).args.get(2));
        List<RecordingJdbc.Call> counts = countCalls();
        assertEquals(2, counts.size());
        for (RecordingJdbc.Call c : counts) {
            assertEquals(List.of(0L, 0L, 0L, 0L, 1L, "SJR-9"), c.args);
        }
    }

    @Test
    void schemaUniqueKeyMatchesUpsertCoordinateAndReason() {
        String schema = SchemaSql.streamPlatform();
        assertTrue(schema.contains("UNIQUE KEY uk_stream_dlq (topic, partition_no, kafka_offset, reason_code)"),
                "uk_stream_dlq 必须覆盖 upsert 的四列坐标，才能保证同坐标同原因不增行");
        assertTrue(schema.contains("resolved_at     datetime(3)  NULL"),
                "as-of 质量依赖 resolved_at 还原历史 OPEN 状态");
    }
}
