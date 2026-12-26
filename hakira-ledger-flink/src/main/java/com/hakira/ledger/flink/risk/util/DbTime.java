package com.hakira.ledger.flink.risk.util;

import com.hakira.ledger.flink.job.FlinkTime;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/** DB datetime(3) parsing/formatting helpers (Asia/Shanghai). */
public final class DbTime {
    private static final DateTimeFormatter ISO_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX");
    private static final DateTimeFormatter BASE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private DbTime() {}

    public static LocalDateTime parse(String s) {
        if (s == null || s.isBlank()) return null;
        String v = s.trim();
        try { return LocalDateTime.parse(v, FlinkTime.DB_FMT); } catch (Exception ignored) {}
        try { return LocalDateTime.parse(v); } catch (Exception ignored) {}
        try { return OffsetDateTime.parse(v).atZoneSameInstant(FlinkTime.SHANGHAI).toLocalDateTime(); } catch (Exception ignored) {}
        try {
            LocalDateTime ldt = LocalDateTime.parse(v.length() >= 19 ? v.substring(0, 19) : v, BASE_FMT);
            if (v.length() > 20 && v.charAt(19) == '.') {
                String frac = v.substring(20).replaceAll("[^0-9].*$", "");
                if (!frac.isEmpty()) {
                    String ms = (frac + "000").substring(0, 3);
                    ldt = ldt.withNano(Integer.parseInt(ms) * 1_000_000);
                }
            }
            return ldt;
        } catch (Exception ignored) {}
        return null;
    }

    public static LocalDateTime read(ResultSet rs, int idx) throws SQLException {
        Object v = rs.getObject(idx);
        if (v == null) return null;
        if (v instanceof LocalDateTime) return (LocalDateTime) v;
        if (v instanceof Timestamp) return ((Timestamp) v).toLocalDateTime();
        if (v instanceof OffsetDateTime) return ((OffsetDateTime) v).atZoneSameInstant(FlinkTime.SHANGHAI).toLocalDateTime();
        if (v instanceof java.sql.Date) return ((java.sql.Date) v).toLocalDate().atStartOfDay();
        if (v instanceof LocalDate) return ((LocalDate) v).atStartOfDay();
        return parse(String.valueOf(v));
    }

    public static String readDbString(ResultSet rs, int idx) throws SQLException {
        Object v = rs.getObject(idx);
        if (v == null) return null;
        if (v instanceof String) return (String) v;
        LocalDateTime ldt = null;
        if (v instanceof LocalDateTime) ldt = (LocalDateTime) v;
        else if (v instanceof Timestamp) ldt = ((Timestamp) v).toLocalDateTime();
        else if (v instanceof java.sql.Date) return ((java.sql.Date) v).toLocalDate().toString();
        else if (v instanceof LocalDate) return v.toString();
        else ldt = parse(String.valueOf(v));
        return ldt == null ? String.valueOf(v) : FlinkTime.DB_FMT.format(ldt);
    }

    public static String format(LocalDateTime ldt) {
        return ldt == null ? null : FlinkTime.DB_FMT.format(ldt);
    }

    public static String formatEpochMs(long epochMs) {
        return FlinkTime.formatEpochMs(epochMs);
    }

    public static long toEpochMs(String db) {
        LocalDateTime ldt = parse(db);
        if (ldt == null) throw new IllegalArgumentException("invalid datetime: " + db);
        return ldt.atZone(FlinkTime.SHANGHAI).toInstant().toEpochMilli();
    }

    public static String toIso(String db) {
        LocalDateTime ldt = parse(db);
        if (ldt == null) return null;
        return ldt.atOffset(ZoneOffset.ofHours(8)).format(ISO_FMT);
    }

    public static String plusMinutes(String db, int minutes) {
        LocalDateTime ldt = parse(db);
        if (ldt == null) return null;
        return FlinkTime.DB_FMT.format(ldt.plusMinutes(minutes));
    }

    public static String nowDb() { return FlinkTime.nowDb(); }
}
