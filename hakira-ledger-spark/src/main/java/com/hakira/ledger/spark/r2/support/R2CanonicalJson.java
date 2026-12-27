package com.hakira.ledger.spark.r2.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * PHASE3-08 R2 canonical JSON（与 quant R2CanonicalJson 同一规则）：
 * UTF-8 无空白；object key 按 Java String.compareTo 升序；array 保序；仅转义 JSON 必需字符；
 * 整数原样十进制；BigDecimal/Float/Double 走 BigDecimal.valueOf(double).stripTrailingZeros().toPlainString()。
 */
public final class R2CanonicalJson {
    private R2CanonicalJson() {}

    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static String canonicalJson(String json) {
        if (json == null) return "null";
        try {
            return canonicalNode(MAPPER.readTree(json));
        } catch (Exception e) {
            throw new IllegalArgumentException("invalid JSON: " + e.getMessage(), e);
        }
    }

    public static String canonicalNode(JsonNode node) {
        StringBuilder sb = new StringBuilder();
        writeNode(node, sb);
        return sb.toString();
    }

    /** 对普通 Java 结构（Map/List/String/Number/Boolean/null，或 JsonNode）做 canonical JSON。 */
    public static String canonical(Object value) {
        StringBuilder sb = new StringBuilder();
        writeValue(value, sb);
        return sb.toString();
    }

    private static void writeValue(Object v, StringBuilder sb) {
        if (v == null) { sb.append("null"); return; }
        if (v instanceof String s) { writeString(s, sb); return; }
        if (v instanceof Boolean b) { sb.append(b ? "true" : "false"); return; }
        if (v instanceof JsonNode n) { writeNode(n, sb); return; }
        if (v instanceof BigDecimal bd) { sb.append(decimal(bd)); return; }
        if (v instanceof java.math.BigInteger || v instanceof Integer || v instanceof Long
                || v instanceof Short || v instanceof Byte) { sb.append(v.toString()); return; }
        if (v instanceof Number n) { sb.append(decimal(BigDecimal.valueOf(n.doubleValue()))); return; }
        if (v instanceof Map<?, ?> m) {
            List<Map.Entry<?, ?>> entries = new ArrayList<>(m.entrySet());
            entries.sort(Comparator.comparing(e -> String.valueOf(e.getKey())));
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : entries) {
                if (!first) sb.append(',');
                first = false;
                writeString(String.valueOf(e.getKey()), sb);
                sb.append(':');
                writeValue(e.getValue(), sb);
            }
            sb.append('}');
            return;
        }
        if (v instanceof Iterable<?> it) {
            sb.append('[');
            boolean first = true;
            for (Object x : it) {
                if (!first) sb.append(',');
                first = false;
                writeValue(x, sb);
            }
            sb.append(']');
            return;
        }
        if (v instanceof Object[] arr) {
            sb.append('[');
            for (int i = 0; i < arr.length; i++) { if (i > 0) sb.append(','); writeValue(arr[i], sb); }
            sb.append(']');
            return;
        }
        writeString(String.valueOf(v), sb);
    }

    private static void writeNode(JsonNode n, StringBuilder sb) {
        if (n == null || n.isNull() || n.isMissingNode()) { sb.append("null"); return; }
        if (n.isObject()) {
            List<String> names = new ArrayList<>();
            n.fieldNames().forEachRemaining(names::add);
            names.sort(String::compareTo);
            sb.append('{');
            for (int i = 0; i < names.size(); i++) {
                if (i > 0) sb.append(',');
                writeString(names.get(i), sb);
                sb.append(':');
                writeNode(n.get(names.get(i)), sb);
            }
            sb.append('}');
            return;
        }
        if (n.isArray()) {
            sb.append('[');
            for (int i = 0; i < n.size(); i++) { if (i > 0) sb.append(','); writeNode(n.get(i), sb); }
            sb.append(']');
            return;
        }
        if (n.isTextual()) { writeString(n.textValue(), sb); return; }
        if (n.isBoolean()) { sb.append(n.booleanValue() ? "true" : "false"); return; }
        if (n.isIntegralNumber()) { sb.append(n.bigIntegerValue().toString()); return; }
        if (n.isNumber()) { writeDouble(n.doubleValue(), sb); return; }
        writeString(n.asText(), sb);
    }

    /** 规范化十进制文本：stripTrailingZeros().toPlainString()，零统一为 0，无科学计数（同 quant）。 */
    public static String decimal(BigDecimal bd) {
        if (bd == null) return null;
        BigDecimal b = bd.stripTrailingZeros();
        if (b.compareTo(BigDecimal.ZERO) == 0) return "0";
        if (b.scale() < 0) b = b.setScale(0);
        return b.toPlainString();
    }

    private static void writeDouble(double d, StringBuilder sb) {
        if (Double.isNaN(d) || Double.isInfinite(d)) {
            throw new IllegalArgumentException("non-finite number in canonical JSON");
        }
        if (d == 0.0) { sb.append('0'); return; }
        sb.append(BigDecimal.valueOf(d).stripTrailingZeros().toPlainString());
    }

    private static void writeString(String s, StringBuilder sb) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
    }
}