package com.hakira.ledger.quant.research.r2.support;

import com.hakira.ledger.quant.research.support.ResearchSupport;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE3-08 R2 请求 Map 读取/校验小工具（未知字段拒绝、必填、类型）。 */
public final class R2Req {
    private R2Req() {}

    public static Map<String, Object> body(Map<String, Object> body, String code) {
        if (body == null) throw ResearchSupport.bad(code, "请求体必填");
        return body;
    }

    public static void onlyKeys(Map<String, Object> body, String code, String... allowed) {
        if (body == null) return;
        Set<String> ok = Set.of(allowed);
        for (String k : body.keySet()) if (!ok.contains(k)) throw ResearchSupport.bad(code, "未知字段: " + k);
    }

    public static String optStr(Map<String, Object> body, String key) {
        Object v = body == null ? null : body.get(key);
        if (v == null) return null;
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }

    public static String reqStr(Map<String, Object> body, String key, String code) {
        String s = optStr(body, key);
        if (s == null) throw ResearchSupport.bad(code, key + " 必填");
        return s;
    }

    public static LocalDate optDate(Map<String, Object> body, String key) {
        String s = optStr(body, key);
        return s == null ? null : ResearchSupport.parseDate(s, key);
    }

    public static LocalDate reqDate(Map<String, Object> body, String key, String code) {
        String s = reqStr(body, key, code);
        return ResearchSupport.parseDate(s, key);
    }

    public static Integer intOrNull(Object v) { return ResearchSupport.intVal(v); }

    public static int reqInt(Map<String, Object> body, String key, String code) {
        Integer n = ResearchSupport.intVal(body == null ? null : body.get(key));
        if (n == null) throw ResearchSupport.bad(code, key + " 必须为整数");
        return n;
    }

    public static int intOrDefault(Map<String, Object> body, String key, int def, String code) {
        if (body == null || body.get(key) == null) return def;
        Integer n = ResearchSupport.intVal(body.get(key));
        if (n == null) throw ResearchSupport.bad(code, key + " 必须为整数");
        return n;
    }

    public static BigDecimal decOrNull(Object v) {
        if (v == null) return null;
        BigDecimal d = ResearchSupport.decVal(v);
        if (d == null) throw ResearchSupport.bad("INVALID_NUMBER", "不是合法数字: " + v);
        return d;
    }

    public static BigDecimal optDec(Map<String, Object> body, String key) {
        return decOrNull(body == null ? null : body.get(key));
    }

    public static Boolean optBool(Map<String, Object> body, String key) {
        Object v = body == null ? null : body.get(key);
        if (v == null) return null;
        if (v instanceof Boolean b) return b;
        String s = String.valueOf(v).trim();
        if ("true".equalsIgnoreCase(s)) return true;
        if ("false".equalsIgnoreCase(s)) return false;
        throw ResearchSupport.bad("INVALID_BOOLEAN", key + " 必须为布尔");
    }

    public static List<Object> listOrNull(Object v) {
        if (v == null) return null;
        if (!(v instanceof List)) throw ResearchSupport.bad("INVALID_REQUEST", "期望数组字段");
        List<Object> out = new ArrayList<>();
        for (Object o : (List<?>) v) out.add(o);
        return out;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> mapOrNull(Object v) {
        if (v == null) return null;
        if (!(v instanceof Map)) throw ResearchSupport.bad("INVALID_REQUEST", "期望对象字段");
        return (Map<String, Object>) v;
    }

    public static String compact(LocalDate d) { return ResearchSupport.compactDate(d); }
    public static String todayCompact() { return ResearchSupport.compactDate(ResearchSupport.nowShanghai().toLocalDate()); }
}
