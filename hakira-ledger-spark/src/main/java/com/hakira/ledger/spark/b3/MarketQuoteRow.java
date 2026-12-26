package com.hakira.ledger.spark.b3;

import org.apache.spark.sql.Row;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** B2 market_quote_snapshot 的一行（供 B3 日终质量/快照选择）。 */
public record MarketQuoteRow(String eventId, String code, LocalDate tradeDate, BigDecimal price,
                             BigDecimal prevClose, BigDecimal changePct, Long volume, BigDecimal amount,
                             BigDecimal high, BigDecimal low, BigDecimal limitUp, BigDecimal limitDown,
                             Integer halted, LocalDateTime quoteTime, LocalDateTime fetchedAt,
                             LocalDateTime visibleAt, String source, boolean isPoc, boolean stale,
                             String staleReason, boolean isReplay) {

    public static MarketQuoteRow fromRow(Row r) {
        return new MarketQuoteRow(
                str(r, "event_id"), str(r, "code"), date(r, "trade_date"),
                dec(r, "price"), dec(r, "prev_close"), dec(r, "change_pct"), longNum(r, "volume"),
                dec(r, "amount"), dec(r, "high"), dec(r, "low"), dec(r, "limit_up"), dec(r, "limit_down"),
                intNum(r, "halted"), ts(r, "quote_time"), ts(r, "fetched_at"), ts(r, "visible_at"),
                str(r, "source"), bool(r, "is_poc"), bool(r, "stale"), str(r, "stale_reason"),
                bool(r, "is_replay"));
    }

    private static String str(Row r, String c) { Object o = r.getAs(c); return o == null ? null : String.valueOf(o); }
    private static BigDecimal dec(Row r, String c) {
        Object o = r.getAs(c);
        if (o == null) return null;
        if (o instanceof BigDecimal) return (BigDecimal) o;
        return new BigDecimal(String.valueOf(o));
    }
    private static Long longNum(Row r, String c) {
        Object o = r.getAs(c); return o == null ? null : ((Number) o).longValue();
    }
    private static Integer intNum(Row r, String c) {
        Object o = r.getAs(c); return o == null ? null : (o instanceof Boolean ? ((Boolean) o ? 1 : 0) : ((Number) o).intValue());
    }
    private static boolean bool(Row r, String c) {
        Object o = r.getAs(c);
        if (o == null) return false;
        if (o instanceof Boolean) return (Boolean) o;
        return ((Number) o).intValue() != 0;
    }
    private static LocalDate date(Row r, String c) {
        Object o = r.getAs(c);
        if (o == null) return null;
        if (o instanceof Date) return ((Date) o).toLocalDate();
        if (o instanceof LocalDate) return (LocalDate) o;
        return LocalDate.parse(String.valueOf(o));
    }
    private static LocalDateTime ts(Row r, String c) {
        Object o = r.getAs(c);
        if (o == null) return null;
        if (o instanceof Timestamp) return ((Timestamp) o).toLocalDateTime();
        if (o instanceof LocalDateTime) return (LocalDateTime) o;
        return LocalDateTime.parse(String.valueOf(o).replace(' ', 'T'));
    }
}
