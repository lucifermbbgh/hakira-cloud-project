package com.hakira.ledger.flink.risk.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.LinkedHashMap;
import java.util.Map;

/** PHASE3-03 B1 JSON helpers (data parsing / deterministic compare / map builders). */
public final class RiskJson {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private RiskJson() {}

    public static ObjectMapper mapper() { return MAPPER; }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseData(String json) {
        if (json == null || json.isBlank()) return new LinkedHashMap<>();
        try {
            Object v = MAPPER.readValue(json, Object.class);
            if (v instanceof Map) return new LinkedHashMap<>((Map<String, Object>) v);
            return new LinkedHashMap<>();
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    public static String toJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalArgumentException("cannot serialize JSON: " + e.getMessage(), e);
        }
    }

    public static JsonNode readTree(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            JsonNode n = MAPPER.readTree(json);
            return n == null || n.isNull() ? null : n;
        } catch (Exception e) {
            return null;
        }
    }

    /** Compares two JSON texts structurally (ignores key order/whitespace); null/blank/"null" are equivalent to absent. */
    public static boolean jsonEquals(String a, String b) {
        JsonNode na = readTree(a);
        JsonNode nb = readTree(b);
        if (na == null && nb == null) return true;
        if (na == null) na = NullNode.getInstance();
        if (nb == null) nb = NullNode.getInstance();
        return na.equals(nb);
    }

    public static ObjectNode objectNode(String json) {
        JsonNode n = readTree(json);
        if (n instanceof ObjectNode) return (ObjectNode) n;
        return MAPPER.createObjectNode();
    }

    public static String truncate(String s, int max) {
        if (s == null) return null;
        return s.length() > max ? s.substring(0, max) : s;
    }

    public static Map<String, Object> map(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) m.put(String.valueOf(kv[i]), kv[i + 1]);
        return m;
    }
}
