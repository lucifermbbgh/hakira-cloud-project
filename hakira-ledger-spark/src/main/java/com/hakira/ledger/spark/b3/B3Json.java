package com.hakira.ledger.spark.b3;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.util.LinkedHashMap;
import java.util.Map;

/** B3 JSON helper：普通 JSON 与校验用 canonical JSON。 */
public final class B3Json {
    private B3Json() {}

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final ObjectMapper CANON = new ObjectMapper().configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    public static String write(Object value) {
        try { return MAPPER.writeValueAsString(value); }
        catch (Exception e) { throw new IllegalStateException("JSON write failed: " + e.getMessage(), e); }
    }

    public static Map<String, Object> readMap(String json) {
        if (json == null || json.isBlank()) return new LinkedHashMap<>();
        try { return MAPPER.readValue(json, new TypeReference<LinkedHashMap<String, Object>>() {}); }
        catch (Exception e) { throw new IllegalStateException("JSON object parse failed: " + e.getMessage(), e); }
    }

    public static com.fasterxml.jackson.databind.JsonNode readTree(String json) {
        try { return MAPPER.readTree(json == null ? "{}" : json); }
        catch (Exception e) { throw new IllegalStateException("JSON parse failed: " + e.getMessage(), e); }
    }

    /** 键递归按字典序、紧凑无空白；数组顺序由调用方按规范先排好。 */
    public static String canonical(Object value) {
        try { return CANON.writeValueAsString(value); }
        catch (Exception e) { throw new IllegalStateException("canonical JSON write failed: " + e.getMessage(), e); }
    }
}
