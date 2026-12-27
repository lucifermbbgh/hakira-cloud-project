package com.hakira.ledger.quant.automation.support;

import com.hakira.ledger.quant.research.support.ResearchSupport;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** A3 时间边界：Asia/Shanghai；09:30 开盘；asOfEnd 23:59:59.999。 */
public final class A3Time {
    private A3Time() {}
    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    public static final LocalTime OPEN = LocalTime.of(9, 30);
    public static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX");
    public static LocalDate today(Clock c) { return LocalDate.now(c); }
    public static LocalDateTime now(Clock c) { return LocalDateTime.now(c); }
    public static LocalDateTime atOpen(LocalDate date) { return LocalDateTime.of(date, OPEN); }
    public static LocalDateTime asOfEnd(LocalDate asOfDate) { return asOfDate.atTime(23, 59, 59, 999_000_000); }
    public static String iso(LocalDateTime t) { return t == null ? null : t.atZone(ZONE).toOffsetDateTime().format(ISO); }
    public static String date(LocalDate d) { return d == null ? null : d.toString(); }
    public static LocalDate parseDate(String s, String field) { return ResearchSupport.parseDate(s, field); }
}
