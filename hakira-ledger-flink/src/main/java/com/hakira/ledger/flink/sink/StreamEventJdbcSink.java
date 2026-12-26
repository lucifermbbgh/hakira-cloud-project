package com.hakira.ledger.flink.sink;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.ledger.StreamRunLedger;
import com.hakira.ledger.flink.model.NormalizedEvent;
import org.apache.flink.api.common.state.CheckpointListener;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.streaming.api.functions.sink.RichSinkFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/** 幂等写入 stream_event_record：新插入/同 hash 重复/同 id 不同 hash 进 DLQ。 */
public class StreamEventJdbcSink extends RichSinkFunction<NormalizedEvent> implements CheckpointListener {
    private static final long serialVersionUID = 1L;
    private static final Logger LOG = LoggerFactory.getLogger(StreamEventJdbcSink.class);
    private static final String INSERT_SQL = "INSERT INTO stream_event_record (event_id, event_type, source, schema_version, "
            + "event_id_origin, topic, partition_no, kafka_offset, occurred_at, published_at, received_at, visible_at, trade_date, "
            + "late_arrival, is_replay, subject, correlation_id, raw_payload_hash, raw_payload, data_json, ingest_run_id) "
            + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
    private static final String DLQ_SQL = "INSERT INTO stream_dlq_event (topic, partition_no, kafka_offset, event_id, reason_code, "
            + "reason_detail, payload_hash, raw_payload, ingest_run_id) VALUES (?,?,?,?,?,?,?,?,?) "
            + "ON DUPLICATE KEY UPDATE last_seen_at=CURRENT_TIMESTAMP(3), ingest_run_id=VALUES(ingest_run_id), reason_detail=VALUES(reason_detail)";

    private final StreamRunLedger ledger;
    private transient Connection conn;
    private transient PreparedStatement insert;
    private transient PreparedStatement selectHash;
    private transient PreparedStatement insertDlq;

    public StreamEventJdbcSink(StreamRunLedger ledger) { this.ledger = ledger; }

    @Override
    public void open(Configuration parameters) throws Exception {
        conn = DriverManager.getConnection(ledger.getJdbcUrl(), ledger.getJdbcUser(), ledger.getJdbcPassword());
        conn.setAutoCommit(true);
        insert = conn.prepareStatement(INSERT_SQL);
        selectHash = conn.prepareStatement("SELECT raw_payload_hash FROM stream_event_record WHERE event_id=?");
        insertDlq = conn.prepareStatement(DLQ_SQL);
    }

    @Override
    public void invoke(NormalizedEvent e, Context context) throws Exception {
        try {
            bindInsert(e);
            insert.executeUpdate();
            ledger.addCounts(0, 1, 0, 0, 0);
            return;
        } catch (SQLException ex) {
            if (!isDup(ex)) throw ex;
            String existingHash = null;
            boolean exists = false;
            selectHash.setString(1, e.eventId);
            try (ResultSet rs = selectHash.executeQuery()) {
                if (rs.next()) { exists = true; existingHash = rs.getString(1); }
            }
            if (!exists) {
                writeConflict(e, null, "coordinate conflict: (topic, partition, offset) already exists");
                ledger.addCounts(0, 0, 0, 0, 1);
                return;
            }
            if (e.rawPayloadHash != null && e.rawPayloadHash.equals(existingHash)) {
                ledger.addCounts(0, 0, 1, 0, 0);
                return;
            }
            writeConflict(e, existingHash, "existingHash=" + existingHash + " newHash=" + e.rawPayloadHash);
            ledger.addCounts(0, 0, 0, 0, 1);
        }
    }

    private void bindInsert(NormalizedEvent e) throws SQLException {
        insert.setString(1, e.eventId);
        insert.setString(2, e.eventType);
        insert.setString(3, e.source);
        insert.setString(4, e.schemaVersion);
        insert.setString(5, e.eventIdOrigin);
        insert.setString(6, e.topic);
        insert.setInt(7, e.partitionNo);
        insert.setLong(8, e.kafkaOffset);
        insert.setString(9, e.occurredAt);
        insert.setString(10, e.publishedAt);
        insert.setString(11, e.receivedAt);
        insert.setString(12, FlinkTime.nowDb());
        insert.setString(13, e.tradeDate);
        insert.setInt(14, e.lateArrival ? 1 : 0);
        insert.setInt(15, "REPLAY".equals(ledger.getRunMode()) ? 1 : 0);
        insert.setString(16, e.subject);
        insert.setString(17, e.correlationId);
        insert.setString(18, e.rawPayloadHash);
        insert.setString(19, e.rawPayload);
        insert.setString(20, e.dataJson);
        insert.setString(21, ledger.getRunId());
    }

    private void writeConflict(NormalizedEvent e, String existingHash, String detail) throws SQLException {
        insertDlq.setString(1, e.topic);
        insertDlq.setInt(2, e.partitionNo);
        insertDlq.setLong(3, e.kafkaOffset);
        insertDlq.setString(4, e.eventId);
        insertDlq.setString(5, "EVENT_ID_CONFLICT");
        insertDlq.setString(6, detail.length() > 1000 ? detail.substring(0, 1000) : detail);
        insertDlq.setString(7, e.rawPayloadHash);
        insertDlq.setString(8, e.rawPayload);
        insertDlq.setString(9, ledger.getRunId());
        insertDlq.executeUpdate();
    }

    private static boolean isDup(SQLException e) {
        return e.getErrorCode() == 1062 || "23000".equals(e.getSQLState());
    }

    @Override
    public void notifyCheckpointComplete(long checkpointId) {
        try {
            ledger.checkpoint(checkpointId, null);
        } catch (Exception ex) {
            LOG.error("ledger checkpoint update failed: checkpointId={}, error={}", checkpointId, ex.getMessage());
        }
    }

    @Override
    public void close() throws Exception {
        closeQuietly(insertDlq);
        closeQuietly(selectHash);
        closeQuietly(insert);
        if (conn != null) { try { conn.close(); } catch (Exception ignored) {} }
        super.close();
    }

    private static void closeQuietly(AutoCloseable c) {
        if (c != null) { try { c.close(); } catch (Exception ignored) {} }
    }
}
