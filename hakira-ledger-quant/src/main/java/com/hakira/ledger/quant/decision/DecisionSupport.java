package com.hakira.ledger.quant.decision;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.alert.support.AlertTime;
import com.hakira.ledger.quant.mapper.QuantDecisionMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-06 A2 决策闭环通用工具（canonical JSON/SHA-256、时间、类型归一化）。 */
public final class DecisionSupport {
    private DecisionSupport() {}

    private static final ObjectMapper CANON = new ObjectMapper()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    public static String json(ObjectMapper om, Object v) {
        try { return om.writeValueAsString(v); }
        catch (Exception e) { throw new BizException(BizErrorCode.BIZ_ERROR, "JSON 序列化失败"); }
    }

    public static Object parseJson(ObjectMapper om, String s) {
        if (s == null || s.isBlank()) return null;
        try { return om.readValue(s, Object.class); } catch (Exception e) { return null; }
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> map(Object v) {
        return v instanceof Map ? (Map<String, Object>) v : new LinkedHashMap<>();
    }

    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> mapList(Object v) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (v instanceof List) for (Object o : (List<Object>) v) if (o instanceof Map) out.add((Map<String, Object>) o);
        return out;
    }

    public static String canonicalJson(Object v) {
        try { return CANON.writeValueAsString(v); }
        catch (Exception e) { throw new BizException(BizErrorCode.BIZ_ERROR, "canonical JSON 序列化失败"); }
    }

    public static String sha256Hex(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (byte x : d) b.append(String.format("%02x", x & 0xff));
            return b.toString();
        } catch (Exception e) { throw new BizException(BizErrorCode.BIZ_ERROR, "SHA-256 失败"); }
    }

    public static String hashCanonical(Object v) { return sha256Hex(canonicalJson(v)); }

    public static String iso(LocalDateTime t) { return AlertTime.iso(t); }

    public static LocalDateTime now(Clock clock) { return LocalDateTime.now(clock); }

    public static LocalDate today(Clock clock) { return LocalDate.now(clock); }

    public static String requireOperator(String operator) {
        String op = trimToNull(operator);
        if (op == null) throw new BizException(BizErrorCode.BIZ_ERROR, "缺少操作人（X-User-Name）");
        return op;
    }

    public static String trimToNull(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    public static boolean flag(Object o) {
        if (o instanceof Boolean) return (Boolean) o;
        if (o instanceof Number) return ((Number) o).intValue() != 0;
        return false;
    }

    public static double num(Object o) { return o == null ? 0d : ((Number) o).doubleValue(); }

    public static BigDecimal dec(Object o) {
        if (o == null) return null;
        if (o instanceof BigDecimal) return (BigDecimal) o;
        return new BigDecimal(String.valueOf(o));
    }

    public static String str(Object o) { return o == null ? null : String.valueOf(o); }

    public static String upperOrNull(String s) { return s == null || s.isBlank() ? null : s.trim().toUpperCase(); }

    public static LocalDate dateOf(Object o) {
        if (o == null) throw new BizException(BizErrorCode.BIZ_ERROR, "缺少日期");
        String s = String.valueOf(o);
        if (s.length() >= 10) s = s.substring(0, 10);
        try { return LocalDate.parse(s); }
        catch (Exception e) { throw new BizException(BizErrorCode.BIZ_ERROR, "日期格式错误: " + o); }
    }

    public static List<String> stringList(Object v) {
        List<String> out = new ArrayList<>();
        if (v instanceof List) for (Object o : (List<?>) v) if (o != null) out.add(String.valueOf(o));
        return out;
    }

    public static List<String> trimmedStrings(List<String> v) {
        List<String> out = new ArrayList<>();
        if (v == null) return out;
        for (String s : v) if (s != null && !s.isBlank()) out.add(s.trim());
        return out;
    }

    public static void audit(QuantDecisionMapper mapper, ObjectMapper om, String operation, String operator,
                             String entityId, Object detail) {
        String d = null;
        try { d = om.writeValueAsString(detail == null ? new LinkedHashMap<>() : detail); }
        catch (Exception e) { d = "{}"; }
        if (d.length() > 500) d = d.substring(0, 500);
        mapper.insertAuditLog(operation, operator, entityId, d);
    }

    public static Map<String, Object> reviewView(ObjectMapper om, Map<String, Object> review) {
        if (review == null) return null;
        Map<String, Object> out = new LinkedHashMap<>(review);
        Object raw = out.remove("detailJson");
        if (raw != null) out.put("detail", parseJson(om, String.valueOf(raw)));
        return out;
    }
}
