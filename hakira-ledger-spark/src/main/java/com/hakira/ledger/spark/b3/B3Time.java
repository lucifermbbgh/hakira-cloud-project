package com.hakira.ledger.spark.b3;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

/** B3 时间工具：DB 存 Asia/Shanghai 本地时间，API/metrics 输出带 +08:00。 */
public final class B3Time {
    private B3Time() {}

    public static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    public static final DateTimeFormatter DB_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
    public static final DateTimeFormatter YMD = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter ISO_OFFSET = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX");

    public static LocalDateTime now() {
        return LocalDateTime.now(SHANGHAI).truncatedTo(ChronoUnit.MILLIS);
    }

    public static LocalDate today() { return LocalDate.now(SHANGHAI); }

    public static String db(LocalDateTime dt) { return dt == null ? null : dt.format(DB_FMT); }

    public static String iso(LocalDateTime dt) {
        if (dt == null) return null;
        return dt.atOffset(ZoneOffset.ofHours(8)).format(ISO_OFFSET);
    }

    public static long epochMillis(LocalDateTime dt) {
        return dt.atZone(SHANGHAI).toInstant().toEpochMilli();
    }

    public static LocalDate parseDate(String raw) {
        if (raw == null || raw.trim().isEmpty()) throw new IllegalArgumentException("--tradeDate 必填（yyyy-MM-dd）");
        try {
            return LocalDate.parse(raw.trim(), DateTimeFormatter.ISO_LOCAL_DATE);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("--tradeDate 必须为 yyyy-MM-dd: " + raw);
        }
    }

    public static LocalDateTime parseAsOf(String raw) {
        if (raw == null || raw.trim().isEmpty()) throw new IllegalArgumentException("--asOf 不能为空");
        String s = raw.trim();
        try {
            OffsetDateTime odt = OffsetDateTime.parse(s);
            return odt.atZoneSameInstant(SHANGHAI).toLocalDateTime().truncatedTo(ChronoUnit.MILLIS);
        } catch (DateTimeParseException ignored) {
            // fall through: local date-time interpreted in Asia/Shanghai
        }
        try {
            String local = s.contains(" ") ? s.replace(' ', 'T') : s;
            return LocalDateTime.parse(local, DateTimeFormatter.ISO_LOCAL_DATE_TIME).truncatedTo(ChronoUnit.MILLIS);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("--asOf 不是合法时间（ISO-8601）: " + raw);
        }
    }

    public static LocalDateTime fromTimestamp(Timestamp ts) {
        return ts == null ? null : ts.toLocalDateTime().truncatedTo(ChronoUnit.MILLIS);
    }

    public static LocalDate fromDate(java.sql.Date d) { return d == null ? null : d.toLocalDate(); }
}
