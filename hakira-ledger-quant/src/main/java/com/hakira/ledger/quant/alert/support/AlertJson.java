package com.hakira.ledger.quant.alert.support;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-03 B1：JSON 列读写辅助（MySQL JSON 列经 JdbcTemplate 读回为 String）。 */
public final class AlertJson {
    private AlertJson() {}

    public static Object parse(Object raw, ObjectMapper om) {
        if (raw == null) return null;
        try {
            if (raw instanceof byte[] b) return om.readValue(new String(b, StandardCharsets.UTF_8), Object.class);
            if (raw instanceof String s) {
                if (s.isBlank()) return null;
                return om.readValue(s, Object.class);
            }
            return raw;
        } catch (Exception e) {
            return raw;
        }
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> asMap(Object raw, ObjectMapper om) {
        Object o = parse(raw, om);
        if (o instanceof Map) return (Map<String, Object>) o;
        return null;
    }

    public static List<Object> asList(Object raw, ObjectMapper om) {
        Object o = parse(raw, om);
        if (o instanceof List) {
            List<Object> out = new ArrayList<>();
            for (Object it : (List<?>) o) out.add(it);
            return out;
        }
        return new ArrayList<>();
    }

    public static String write(Object value, ObjectMapper om) {
        try { return om.writeValueAsString(value); }
        catch (Exception e) { throw new IllegalStateException("JSON 序列化失败: " + e.getMessage(), e); }
    }

    public static Map<String, Object> copyMap(Map<String, Object> src) {
        return src == null ? new LinkedHashMap<>() : new LinkedHashMap<>(src);
    }
}
