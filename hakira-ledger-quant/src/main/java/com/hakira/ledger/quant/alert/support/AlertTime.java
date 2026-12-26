package com.hakira.ledger.quant.alert.support;

import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/** PHASE3-03 B1：Asia/Shanghai 时间工具（ISO-8601 带 +08:00）。 */
public final class AlertTime {
    private AlertTime() {}

    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    public static final ZoneOffset OFFSET = ZoneOffset.ofHours(8);
    private static final DateTimeFormatter OUT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX");
    private static final DateTimeFormatter[] LOCAL_IN = new DateTimeFormatter[] {
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    };

    public static LocalDateTime now() { return LocalDateTime.now(ZONE); }

    public static String iso(LocalDateTime t) { return t == null ? null : t.atOffset(OFFSET).format(OUT); }

    /** 将 JDBC / JSON 读出的时间值统一格式化为 ISO-8601 带 +08:00；null 保持 null（不伪造）。 */
    public static String iso(Object v) {
        if (v == null) return null;
        if (v instanceof Timestamp) return iso(((Timestamp) v).toLocalDateTime());
        if (v instanceof LocalDateTime) return iso((LocalDateTime) v);
        if (v instanceof Date) return ((Date) v).toLocalDate().toString();
        if (v instanceof LocalDate) return v.toString();
        return String.valueOf(v);
    }

    public static LocalDateTime toLdt(Object v) {
        if (v == null) return null;
        if (v instanceof Timestamp) return ((Timestamp) v).toLocalDateTime();
        if (v instanceof LocalDateTime) return (LocalDateTime) v;
        if (v instanceof LocalDate) return ((LocalDate) v).atStartOfDay();
        if (v instanceof Date) return ((Date) v).toLocalDate().atStartOfDay();
        if (v instanceof OffsetDateTime) return ((OffsetDateTime) v).atZoneSameInstant(ZONE).toLocalDateTime();
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) return null;
        return parse(s);
    }

    public static LocalDateTime parse(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String s = raw.trim();
        try { return OffsetDateTime.parse(s).atZoneSameInstant(ZONE).toLocalDateTime(); } catch (Exception ignored) {}
        try { return LocalDateTime.parse(s); } catch (Exception ignored) {}
        for (DateTimeFormatter f : LOCAL_IN) {
            try { return LocalDateTime.parse(s, f); } catch (Exception ignored) {}
        }
        try { return LocalDate.parse(s).atStartOfDay(); } catch (Exception ignored) {}
        throw new BizException(BizErrorCode.BIZ_ERROR, "时间格式错误: " + raw);
    }

    /** asOf 校验：可解析，且不得晚于当前时间 + 60s。 */
    public static LocalDateTime parseAsOf(String raw, LocalDateTime now) {
        LocalDateTime t = parse(raw);
        if (t != null && t.isAfter(now.plusSeconds(60))) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "asOf 不能晚于当前时间 + 60s");
        }
        return t;
    }

    public static boolean isBeforeOrEqual(LocalDateTime a, LocalDateTime b) {
        return a != null && b != null && !a.isAfter(b);
    }
}
