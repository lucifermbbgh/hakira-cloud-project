package com.hakira.ledger.spark.b3;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;

/** 交易日历守卫：覆盖内无开市行 = 非交易日；超出日历覆盖/未来日 = FAILED；不能把未覆盖当 SKIPPED。 */
public final class B3CalendarGuard {
    private B3CalendarGuard() {}

    public enum Status { OPEN, NON_TRADING, NOT_COVERED, FUTURE }
    public record Snapshot(int rowCount, LocalDate maxTradeDate, Integer tradeDateIsOpen) {}
    public record Result(Status status, String errorCode, String message) {
        public boolean isOpen() { return status == Status.OPEN; }
        public boolean isSkipped() { return status == Status.NON_TRADING; }
        public boolean isFailed() { return status == Status.NOT_COVERED || status == Status.FUTURE; }
    }

    public static Result evaluate(LocalDate tradeDate, LocalDate today, Snapshot s) {
        if (tradeDate.isAfter(today)) {
            return new Result(Status.FUTURE, B3Constants.ERROR_TRADE_DATE_IN_FUTURE,
                    "tradeDate=" + tradeDate + " is after today=" + today);
        }
        if (s.rowCount() == 0) {
            return new Result(Status.NOT_COVERED, B3Constants.ERROR_CALENDAR_NOT_COVERED,
                    "market_calendar has no coverage rows");
        }
        if (s.tradeDateIsOpen() != null) {
            if (s.tradeDateIsOpen() == 1) return new Result(Status.OPEN, null, "open trading day");
            return new Result(Status.NON_TRADING, B3Constants.ERROR_NON_TRADING_DAY, "is_open=0 for " + tradeDate);
        }
        if (s.maxTradeDate() == null || tradeDate.isAfter(s.maxTradeDate())) {
            return new Result(Status.NOT_COVERED, B3Constants.ERROR_CALENDAR_NOT_COVERED,
                    "tradeDate=" + tradeDate + " exceeds market_calendar max=" + s.maxTradeDate());
        }
        return new Result(Status.NON_TRADING, B3Constants.ERROR_NON_TRADING_DAY,
                "no calendar row and within covered range: " + tradeDate);
    }

    public static Result check(Connection c, LocalDate tradeDate, LocalDate today) throws SQLException {
        int count = 0;
        LocalDate max = null;
        Integer tOpen = null;
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COUNT(*), MAX(trade_date), MAX(CASE WHEN trade_date=? THEN is_open END) FROM market_calendar")) {
            ps.setString(1, tradeDate.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    count = rs.getInt(1);
                    java.sql.Date maxDate = rs.getDate(2);
                    max = maxDate == null ? null : maxDate.toLocalDate();
                    int v = rs.getInt(3);
                    tOpen = rs.wasNull() ? null : v;
                }
            }
        }
        return evaluate(tradeDate, today, new Snapshot(count, max, tOpen));
    }
}
