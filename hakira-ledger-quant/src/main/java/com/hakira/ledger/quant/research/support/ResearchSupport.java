package com.hakira.ledger.quant.research.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-07 研究数据底座通用工具：稳定 reasonCode、日期/时间、canonical JSON、SHA-256、操作人。 */
public final class ResearchSupport {
    private ResearchSupport() {}

    public static final ZoneOffset SHANGHAI_OFFSET = ZoneOffset.ofHours(8);
    public static final ZoneId SHANGHAI_ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter ISO_OFFSET = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX");
    private static final DateTimeFormatter COMPACT = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final ObjectMapper CANON = new ObjectMapper().configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
    private static final SecureRandom RANDOM = new SecureRandom();

    public static BizException bad(String code, String detail) {
        return new BizException(BizErrorCode.BIZ_ERROR, code + (detail == null || detail.isBlank() ? "" : ": " + detail));
    }

    public static BizException bad(String code) { return bad(code, null); }

    public static String requireOperator(String operator) {
        if (operator == null || operator.isBlank()) throw bad("MISSING_OPERATOR", "缺少操作人 X-User-Name");
        String op = operator.trim();
        if (op.length() > 64) throw bad("MISSING_OPERATOR", "操作人过长");
        return op;
    }

    public static LocalDate parseDate(String raw, String field) {
        if (raw == null || raw.isBlank()) throw bad("INVALID_DATE_FORMAT", field + " 必填（yyyy-MM-dd）");
        try { return LocalDate.parse(raw.trim()); }
        catch (Exception e) { throw bad("INVALID_DATE_FORMAT", field + " 应为 yyyy-MM-dd"); }
    }

    public static LocalDate parseDateOrNull(String raw, String field) {
        return raw == null || raw.isBlank() ? null : parseDate(raw, field);
    }

    public static String iso(Object v) {
        if (v == null) return null;
        if (v instanceof Timestamp ts) return ts.toLocalDateTime().atOffset(SHANGHAI_OFFSET).format(ISO_OFFSET);
        if (v instanceof LocalDateTime ldt) return ldt.atOffset(SHANGHAI_OFFSET).format(ISO_OFFSET);
        if (v instanceof OffsetDateTime odt) return odt.format(ISO_OFFSET);
        if (v instanceof java.sql.Date d) return d.toLocalDate().toString();
        if (v instanceof LocalDate ld) return ld.toString();
        return String.valueOf(v);
    }

    public static String dateStr(Object v) {
        if (v == null) return null;
        if (v instanceof LocalDate ld) return ld.toString();
        if (v instanceof java.sql.Date d) return d.toLocalDate().toString();
        if (v instanceof Timestamp ts) return ts.toLocalDateTime().toLocalDate().toString();
        if (v instanceof LocalDateTime ldt) return ldt.toLocalDate().toString();
        String s = String.valueOf(v);
        return s.length() >= 10 ? s.substring(0, 10) : s;
    }

    public static LocalDate toLocalDate(Object v) {
        String s = dateStr(v);
        return s == null ? null : LocalDate.parse(s);
    }

    public static String str(Object v) {
        if (v == null) return null;
        if (v instanceof byte[] b) return new String(b, StandardCharsets.UTF_8);
        return String.valueOf(v);
    }

    public static Integer intVal(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) return n.intValue();
        try { return Integer.parseInt(String.valueOf(v)); } catch (Exception e) { return null; }
    }

    public static Long longVal(Object v) {
        if (v == null) return null;
        if (v instanceof Number n) return n.longValue();
        try { return Long.parseLong(String.valueOf(v)); } catch (Exception e) { return null; }
    }

    public static BigDecimal decVal(Object v) {
        if (v == null) return null;
        if (v instanceof BigDecimal bd) return bd;
        if (v instanceof Number n) return new BigDecimal(n.toString());
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) return null;
        try { return new BigDecimal(s); } catch (Exception e) { return null; }
    }

    public static boolean bool(Object v) {
        if (v == null) return false;
        if (v instanceof Boolean b) return b;
        if (v instanceof Number n) return n.intValue() != 0;
        String s = String.valueOf(v).trim().toLowerCase();
        return s.equals("true") || s.equals("1");
    }

    public static String compactDate(LocalDate d) { return d.format(COMPACT); }

    public static LocalDateTime nowShanghai() { return LocalDateTime.now(SHANGHAI_ZONE); }

    public static String sha256Hex(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (byte x : d) b.append(String.format("%02x", x & 0xff));
            return b.toString();
        } catch (Exception e) { throw bad("HASH_FAILED", "SHA-256 失败"); }
    }

    public static String canonicalJson(Object v) {
        try { return CANON.writeValueAsString(v); }
        catch (Exception e) { throw bad("JSON_SERIALIZE_FAILED", "canonical JSON 序列化失败"); }
    }

    public static String compactJson(Object v) {
        try { return new ObjectMapper().writeValueAsString(v); }
        catch (Exception e) { throw bad("JSON_SERIALIZE_FAILED", "JSON 序列化失败"); }
    }

    public static Object parseJson(Object raw, ObjectMapper om) {
        if (raw == null) return null;
        if (raw instanceof Map || raw instanceof List) return raw;
        String s = str(raw);
        if (s == null || s.isBlank()) return null;
        s = s.trim();
        if (s.startsWith("{") || s.startsWith("[")) {
            try { return om.readValue(s, Object.class); } catch (Exception e) { return null; }
        }
        return raw;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> map(Object v) {
        if (v instanceof Map) return (Map<String, Object>) v;
        if (v instanceof String || v instanceof byte[]) {
            Object p = parseJson(v, new ObjectMapper());
            if (p instanceof Map) return (Map<String, Object>) p;
        }
        return new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    public static List<Object> list(Object v) {
        if (v instanceof List) return (List<Object>) v;
        if (v instanceof String || v instanceof byte[]) {
            Object p = parseJson(v, new ObjectMapper());
            if (p instanceof List) return (List<Object>) p;
        }
        return new ArrayList<>();
    }

    public static List<String> stringList(Object v) {
        List<String> out = new ArrayList<>();
        for (Object o : list(v)) if (o != null) out.add(String.valueOf(o));
        return out;
    }

    public static String randomHex12() {
        byte[] b = new byte[6];
        RANDOM.nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }

    public static int parseLimit(Integer raw, int def, int max) {
        if (raw == null) return def;
        if (raw < 1 || raw > max) throw bad("INVALID_LIMIT", "limit 应在 1.." + max);
        return raw;
    }

    public static int parseOffset(Integer raw) {
        if (raw == null) return 0;
        if (raw < 0) throw bad("INVALID_OFFSET", "offset 不能为负");
        return raw;
    }

    public static String trimToNull(String s) { return s == null || s.isBlank() ? null : s.trim(); }
}