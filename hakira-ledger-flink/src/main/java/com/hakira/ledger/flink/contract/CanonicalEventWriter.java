package com.hakira.ledger.flink.contract;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.model.NormalizedEvent;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * PHASE3-02/04 共用 canonical 写入（stream_event_record，只插不改；PK event_id + (topic,partition,offset) 唯一）。
 * 行为与 B0 StreamEventJdbcSink 完全一致：新插 / 同 hash duplicate / 否则以 EVENT_ID_CONFLICT 写 DLQ 并保留原行。
 */
public final class CanonicalEventWriter {
    private CanonicalEventWriter() {}

    public static final class Result {
        public final boolean inserted;
        public final boolean duplicate;
        public final boolean conflictDlq;

        private Result(boolean inserted, boolean duplicate, boolean conflictDlq) {
            this.inserted = inserted;
            this.duplicate = duplicate;
            this.conflictDlq = conflictDlq;
        }

        public static Result inserted() { return new Result(true, false, false); }
        public static Result duplicate() { return new Result(false, true, false); }
        public static Result conflict() { return new Result(false, false, true); }
    }

    static final String INSERT_SQL = "INSERT INTO stream_event_record (event_id, event_type, source, schema_version, "
            + "event_id_origin, topic, partition_no, kafka_offset, occurred_at, published_at, received_at, visible_at, trade_date, "
            + "late_arrival, is_replay, subject, correlation_id, raw_payload_hash, raw_payload, data_json, ingest_run_id) "
            + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";

    public static Result write(Connection conn, NormalizedEvent e, String ingestRunId, boolean isReplay) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(INSERT_SQL)) {
            ps.setString(1, e.eventId);
            ps.setString(2, e.eventType);
            ps.setString(3, e.source);
            ps.setString(4, e.schemaVersion);
            ps.setString(5, e.eventIdOrigin);
            ps.setString(6, e.topic);
            ps.setInt(7, e.partitionNo);
            ps.setLong(8, e.kafkaOffset);
            ps.setString(9, e.occurredAt);
            ps.setString(10, e.publishedAt);
            ps.setString(11, e.receivedAt);
            ps.setString(12, FlinkTime.nowDb());
            ps.setString(13, e.tradeDate);
            ps.setInt(14, e.lateArrival ? 1 : 0);
            ps.setInt(15, isReplay ? 1 : 0);
            ps.setString(16, e.subject);
            ps.setString(17, e.correlationId);
            ps.setString(18, e.rawPayloadHash);
            ps.setString(19, e.rawPayload);
            ps.setString(20, e.dataJson);
            ps.setString(21, ingestRunId);
            ps.executeUpdate();
            return Result.inserted();
        } catch (SQLException ex) {
            if (!isDuplicate(ex)) throw ex;
        }
        String existingHash = null;
        boolean exists = false;
        try (PreparedStatement ps = conn.prepareStatement("SELECT raw_payload_hash FROM stream_event_record WHERE event_id=?")) {
            ps.setString(1, e.eventId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) { exists = true; existingHash = rs.getString(1); }
            }
        }
        if (!exists) {
            DlqEventWriter.writeUpsert(conn, e.topic, e.partitionNo, e.kafkaOffset, e.eventId, "EVENT_ID_CONFLICT",
                    "coordinate conflict: (topic, partition, offset) already exists",
                    e.rawPayloadHash, e.rawPayload, ingestRunId);
            return Result.conflict();
        }
        if (e.rawPayloadHash != null && e.rawPayloadHash.equals(existingHash)) return Result.duplicate();
        DlqEventWriter.writeUpsert(conn, e.topic, e.partitionNo, e.kafkaOffset, e.eventId, "EVENT_ID_CONFLICT",
                "existingHash=" + existingHash + " newHash=" + e.rawPayloadHash,
                e.rawPayloadHash, e.rawPayload, ingestRunId);
        return Result.conflict();
    }

    private static boolean isDuplicate(SQLException e) {
        return e.getErrorCode() == 1062 || "23000".equals(e.getSQLState());
    }
}