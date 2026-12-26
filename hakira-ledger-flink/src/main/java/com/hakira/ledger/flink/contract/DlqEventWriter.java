package com.hakira.ledger.flink.contract;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

/**
 * PHASE3-02/03/04 B0/B2 共用 DLQ 写入（stream_dlq_event）。
 * 语义同 B0 StreamDlqJdbcSink：INSERT ... ON DUPLICATE KEY UPDATE last_seen_at/ingest_run_id/reason_detail
 * （永不回退 status；只更新最近信息）。B2 另用 write() 精确区分“新增行/已存在”，不依赖 affectedRows
 * （Connector/J 默认 CLIENT_FOUND_ROWS 会让 no-op upsert 返回 1）。
 */
public final class DlqEventWriter {
    private DlqEventWriter() {}

    static final String UPSERT_SQL = "INSERT INTO stream_dlq_event (topic, partition_no, kafka_offset, event_id, reason_code, "
            + "reason_detail, payload_hash, raw_payload, ingest_run_id) VALUES (?,?,?,?,?,?,?,?,?) "
            + "ON DUPLICATE KEY UPDATE last_seen_at=CURRENT_TIMESTAMP(3), ingest_run_id=VALUES(ingest_run_id), reason_detail=VALUES(reason_detail)";
    static final String INSERT_SQL = "INSERT INTO stream_dlq_event (topic, partition_no, kafka_offset, event_id, reason_code, "
            + "reason_detail, payload_hash, raw_payload, ingest_run_id) VALUES (?,?,?,?,?,?,?,?,?)";
    static final String UPDATE_SQL = "UPDATE stream_dlq_event SET last_seen_at=CURRENT_TIMESTAMP(3), ingest_run_id=?, reason_detail=? "
            + "WHERE topic=? AND partition_no=? AND kafka_offset=? AND reason_code=?";

    static String truncateDetail(String detail) {
        if (detail == null) return null;
        return detail.length() > 1000 ? detail.substring(0, 1000) : detail;
    }

    private static void bind(PreparedStatement ps, String topic, int partition, long offset, String eventId,
                             String reasonCode, String reasonDetail, String payloadHash, String rawPayload,
                             String ingestRunId) throws SQLException {
        ps.setString(1, topic);
        ps.setInt(2, partition);
        ps.setLong(3, offset);
        ps.setString(4, eventId);
        ps.setString(5, reasonCode);
        ps.setString(6, truncateDetail(reasonDetail));
        ps.setString(7, payloadHash);
        ps.setString(8, rawPayload);
        ps.setString(9, ingestRunId);
    }

    /** B0 兼容入口：完全保持原 upsert SQL 语义与计数口径（返回 affectedRows）。 */
    public static int writeUpsert(Connection conn, String topic, int partition, long offset, String eventId,
                                  String reasonCode, String reasonDetail, String payloadHash, String rawPayload,
                                  String ingestRunId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(UPSERT_SQL)) {
            bind(ps, topic, partition, offset, eventId, reasonCode, reasonDetail, payloadHash, rawPayload, ingestRunId);
            return ps.executeUpdate();
        }
    }

    /**
     * B2 入口：普通 INSERT（新增 → true）；仅吸收 duplicate-key(1062) 后执行同语义 UPDATE（已存在 → false）。
     * 其它 SQLException 一律抛出。返回是否新插入（用于 B2 dlqCount 精确计数）。
     */
    public static boolean write(Connection conn, String topic, int partition, long offset, String eventId,
                                String reasonCode, String reasonDetail, String payloadHash, String rawPayload,
                                String ingestRunId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(INSERT_SQL)) {
            bind(ps, topic, partition, offset, eventId, reasonCode, reasonDetail, payloadHash, rawPayload, ingestRunId);
            ps.executeUpdate();
            return true;
        } catch (SQLException e) {
            if (e.getErrorCode() != 1062) throw e;
        }
        try (PreparedStatement ps = conn.prepareStatement(UPDATE_SQL)) {
            ps.setString(1, ingestRunId);
            ps.setString(2, truncateDetail(reasonDetail));
            ps.setString(3, topic);
            ps.setInt(4, partition);
            ps.setLong(5, offset);
            ps.setString(6, reasonCode);
            ps.executeUpdate();
        }
        return false;
    }
}
