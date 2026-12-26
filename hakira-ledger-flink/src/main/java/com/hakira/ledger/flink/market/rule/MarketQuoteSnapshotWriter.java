package com.hakira.ledger.flink.market.rule;

import com.hakira.ledger.flink.market.model.QuoteData;
import com.hakira.ledger.flink.model.NormalizedEvent;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;

/**
 * market_quote_snapshot 只插不改（PK event_id 幂等）。用普通 INSERT + 仅吸收 1062 区分新插入/重复
 * （不依赖 ON DUPLICATE KEY affectedRows：Connector/J 默认 CLIENT_FOUND_ROWS 下 no-op 也返回 1）。
 */
public final class MarketQuoteSnapshotWriter {
    private MarketQuoteSnapshotWriter() {}

    static final String INSERT_SQL = "INSERT INTO market_quote_snapshot "
            + "(event_id, code, trade_date, price, prev_close, change_pct, volume, amount, high, low, limit_up, limit_down, halted, "
            + "quote_time, fetched_at, source, is_poc, stale, stale_reason, quote_age_ms_at_fetch, received_at, visible_at, is_replay, run_id) "
            + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";

    /** @return true=新插入；false=已存在(event_id PK duplicate，已吸收)。其它 SQLException 抛出。 */
    public static boolean write(Connection conn, NormalizedEvent ev, QuoteData q, String nowDb,
                                boolean isReplay, String runId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(INSERT_SQL)) {
            ps.setString(1, ev.eventId);
            ps.setString(2, q.code);
            ps.setString(3, q.tradeDate);
            setDecimal(ps, 4, q.price);
            setDecimal(ps, 5, q.prevClose);
            setDecimal(ps, 6, q.changePct);
            if (q.volume == null) ps.setNull(7, Types.BIGINT); else ps.setLong(7, q.volume);
            setDecimal(ps, 8, q.amount);
            setDecimal(ps, 9, q.high);
            setDecimal(ps, 10, q.low);
            setDecimal(ps, 11, q.limitUp);
            setDecimal(ps, 12, q.limitDown);
            if (q.halted == null) ps.setNull(13, Types.TINYINT); else ps.setInt(13, q.halted ? 1 : 0);
            ps.setString(14, q.quoteTimeDb);
            ps.setString(15, q.fetchedAtDb);
            ps.setString(16, q.source);
            ps.setInt(17, 1);
            ps.setInt(18, q.stale ? 1 : 0);
            ps.setString(19, q.staleReason);
            ps.setLong(20, q.fetchedAtEpochMs - q.quoteTimeEpochMs);
            ps.setString(21, ev.receivedAt);
            ps.setString(22, nowDb);
            ps.setInt(23, isReplay ? 1 : 0);
            ps.setString(24, runId);
            ps.executeUpdate();
            return true;
        } catch (SQLException e) {
            if (e.getErrorCode() == 1062) return false;
            throw e;
        }
    }

    private static void setDecimal(PreparedStatement ps, int idx, java.math.BigDecimal v) throws SQLException {
        if (v == null) ps.setNull(idx, Types.DECIMAL); else ps.setBigDecimal(idx, v);
    }
}
