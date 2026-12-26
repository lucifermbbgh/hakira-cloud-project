package com.hakira.ledger.flink.job;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** PHASE3-02 B0：统一 Asia/Shanghai 时间格式（DB datetime(3)）。 */
public final class FlinkTime {
    public static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    public static final DateTimeFormatter DB_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    private FlinkTime() {}

    public static String format(Instant instant) {
        return DB_FMT.format(instant.atZone(SHANGHAI).toLocalDateTime());
    }

    public static String formatEpochMs(long epochMs) {
        return format(Instant.ofEpochMilli(epochMs));
    }

    public static String nowDb() {
        return DB_FMT.format(LocalDateTime.now(SHANGHAI));
    }

    public static LocalDateTime parse(String s) {
        return LocalDateTime.parse(s, DB_FMT);
    }

    public static LocalDate parseDate(String s) {
        return LocalDate.parse(s);
    }
}
