package com.hakira.ledger.quant.market.mapper;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** PHASE3-04 B2 行情快照只读（asOf 以 visible_at ≤ asOf 过滤；snapshot 选取 quote_time DESC, visible_at DESC, event_id DESC）。 */
@Repository
@RequiredArgsConstructor
public class MarketQuoteMapper {
    private final JdbcTemplate jdbcTemplate;

    private static final String SNAPSHOT_COLS =
            "event_id AS eventId, code, trade_date AS tradeDate, price, prev_close AS prevClose, change_pct AS changePct, "
            + "volume, amount, high, low, limit_up AS limitUp, limit_down AS limitDown, halted, quote_time AS quoteTime, "
            + "fetched_at AS fetchedAt, source, is_poc AS isPoc, stale, stale_reason AS staleReason, "
            + "quote_age_ms_at_fetch AS quoteAgeMsAtFetch, received_at AS receivedAt, visible_at AS visibleAt, "
            + "is_replay AS isReplay, run_id AS runId";

    public Map<String, Object> selectLatestSnapshot(String code, LocalDateTime asOf) {
        String sql = "SELECT " + SNAPSHOT_COLS + " FROM market_quote_snapshot WHERE code = ?"
                + (asOf != null ? " AND visible_at <= ?" : "")
                + " ORDER BY quote_time DESC, visible_at DESC, event_id DESC LIMIT 1";
        List<Map<String, Object>> rows = asOf != null
                ? jdbcTemplate.queryForList(sql, code, asOf)
                : jdbcTemplate.queryForList(sql, code);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public Map<String, Object> selectSnapshotByEventId(String eventId, LocalDateTime asOf) {
        String sql = "SELECT " + SNAPSHOT_COLS + " FROM market_quote_snapshot WHERE event_id = ?"
                + (asOf != null ? " AND visible_at <= ?" : "");
        List<Map<String, Object>> rows = asOf != null
                ? jdbcTemplate.queryForList(sql, eventId, asOf)
                : jdbcTemplate.queryForList(sql, eventId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public Map<String, Object> selectCanonicalEvent(String eventId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT event_id AS eventId, event_type AS eventType, source, occurred_at AS occurredAt, "
                + "received_at AS receivedAt, visible_at AS visibleAt, topic, partition_no AS partitionNo, "
                + "kafka_offset AS kafkaOffset FROM stream_event_record WHERE event_id = ?", eventId);
        return rows.isEmpty() ? null : rows.get(0);
    }
}
