package com.hakira.ledger.spark.job;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

/** DAILY_STREAM_CLOSE 参数：--tradeDate 必填；--asOf 默认启动时刻（Asia/Shanghai，毫秒）。 */
public class DailyStreamCloseOptions {
    public static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    public LocalDate tradeDate;
    public LocalDateTime asOf;
    public String triggeredBy = "ops";
    public String runMode = "NORMAL";

    public static DailyStreamCloseOptions parse(String[] args) {
        DailyStreamCloseOptions o = new DailyStreamCloseOptions();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a == null || !a.startsWith("--")) throw new IllegalArgumentException("Unexpected argument: " + a);
            String key;
            String val;
            int eq = a.indexOf((char) 61);
            if (eq > 0) {
                key = a.substring(2, eq);
                val = a.substring(eq + 1);
            } else {
                key = a.substring(2);
                if (i + 1 >= args.length) throw new IllegalArgumentException("Missing value for --" + key);
                val = args[++i];
            }
            switch (key) {
                case "tradeDate": o.tradeDate = LocalDate.parse(val.trim()); break;
                case "asOf": o.asOf = parseAsOf(val); break;
                case "triggeredBy": o.triggeredBy = val; break;
                case "runMode": o.runMode = val.trim().toUpperCase(Locale.ROOT); break;
                default: throw new IllegalArgumentException("Unknown option: --" + key);
            }
        }
        if (o.tradeDate == null) throw new IllegalArgumentException("--tradeDate is required (yyyy-MM-dd)");
        if (o.asOf == null) o.asOf = LocalDateTime.now(SHANGHAI).truncatedTo(ChronoUnit.MILLIS);
        if (!"NORMAL".equals(o.runMode) && !"BACKFILL".equals(o.runMode)) {
            throw new IllegalArgumentException("--runMode must be NORMAL or BACKFILL");
        }
        if (o.triggeredBy == null || o.triggeredBy.isBlank()) o.triggeredBy = "ops";
        if (o.triggeredBy.length() > 64) o.triggeredBy = o.triggeredBy.substring(0, 64);
        return o;
    }

    static LocalDateTime parseAsOf(String s) {
        String v = s.trim().replace(" ", "T");
        if (v.length() == 16) v = v + ":00";
        try {
            return LocalDateTime.parse(v).truncatedTo(ChronoUnit.MILLIS);
        } catch (Exception e) {
            throw new IllegalArgumentException("--asOf must be like 2026-12-28T18:00:00 (Asia/Shanghai): " + s);
        }
    }
}
