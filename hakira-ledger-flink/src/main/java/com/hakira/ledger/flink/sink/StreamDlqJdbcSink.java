package com.hakira.ledger.flink.sink;

import com.hakira.ledger.flink.ledger.StreamRunLedger;
import com.hakira.ledger.flink.model.DlqRecord;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.streaming.api.functions.sink.RichSinkFunction;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;

/** DLQ side output 写 stream_dlq_event（同坐标同原因 upsert last_seen）。 */
public class StreamDlqJdbcSink extends RichSinkFunction<DlqRecord> {
    private static final long serialVersionUID = 1L;
    private static final String DLQ_SQL = "INSERT INTO stream_dlq_event (topic, partition_no, kafka_offset, event_id, reason_code, "
            + "reason_detail, payload_hash, raw_payload, ingest_run_id) VALUES (?,?,?,?,?,?,?,?,?) "
            + "ON DUPLICATE KEY UPDATE last_seen_at=CURRENT_TIMESTAMP(3), ingest_run_id=VALUES(ingest_run_id), reason_detail=VALUES(reason_detail)";

    private final StreamRunLedger ledger;
    private transient Connection conn;
    private transient PreparedStatement insertDlq;

    public StreamDlqJdbcSink(StreamRunLedger ledger) { this.ledger = ledger; }

    @Override
    public void open(Configuration parameters) throws Exception {
        conn = DriverManager.getConnection(ledger.getJdbcUrl(), ledger.getJdbcUser(), ledger.getJdbcPassword());
        conn.setAutoCommit(true);
        insertDlq = conn.prepareStatement(DLQ_SQL);
    }

    @Override
    public void invoke(DlqRecord d, Context context) throws Exception {
        insertDlq.setString(1, d.topic);
        insertDlq.setInt(2, d.partitionNo);
        insertDlq.setLong(3, d.kafkaOffset);
        insertDlq.setString(4, d.eventId);
        insertDlq.setString(5, d.reasonCode);
        insertDlq.setString(6, d.reasonDetail);
        insertDlq.setString(7, d.payloadHash);
        insertDlq.setString(8, d.rawPayload);
        insertDlq.setString(9, ledger.getRunId());
        insertDlq.executeUpdate();
        ledger.addCounts(0, 0, 0, 0, 1);
    }

    @Override
    public void close() throws Exception {
        if (insertDlq != null) { try { insertDlq.close(); } catch (Exception ignored) {} }
        if (conn != null) { try { conn.close(); } catch (Exception ignored) {} }
        super.close();
    }
}
