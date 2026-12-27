package com.hakira.ledger.quant.research.r2.support;

import com.hakira.ledger.quant.research.support.ResearchSupport;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** PHASE3-08 R2 canonical JSON（v1.3 规则）：键升序、无空白、固定转义、数值规范；与 Spark 侧严格一致。 */
public final class R2CanonicalJson {
    private R2CanonicalJson() {}

    public static String canonical(Object value) {
        StringBuilder sb = new StringBuilder();
        write(value, sb);
        return sb.toString();
    }

    public static String sha256(Object value) { return ResearchSupport.sha256Hex(canonical(value)); }

    private static void write(Object v, StringBuilder sb) {
        if (v == null) { sb.append("null"); return; }
        if (v instanceof String s) { writeString(s, sb); return; }
        if (v instanceof Boolean b) { sb.append(b ? "true" : "false"); return; }
        if (v instanceof BigDecimal bd) { sb.append(decimal(bd)); return; }
        if (v instanceof BigInteger || v instanceof Integer || v instanceof Long || v instanceof Short || v instanceof Byte) {
            sb.append(v.toString()); return;
        }
        if (v instanceof Number n) { sb.append(decimal(BigDecimal.valueOf(n.doubleValue()))); return; }
        if (v instanceof Map<?, ?> m) {
            List<Map.Entry<?, ?>> entries = new ArrayList<>(m.entrySet());
            entries.sort(Comparator.comparing(e -> String.valueOf(e.getKey())));
            sb.append('{');
            for (int i = 0; i < entries.size(); i++) {
                if (i > 0) sb.append(',');
                Map.Entry<?, ?> e = entries.get(i);
                writeString(String.valueOf(e.getKey()), sb);
                sb.append(':');
                write(e.getValue(), sb);
            }
            sb.append('}');
            return;
        }
        if (v instanceof Collection<?> c) {
            sb.append('[');
            boolean first = true;
            for (Object o : c) { if (!first) sb.append(','); first = false; write(o, sb); }
            sb.append(']');
            return;
        }
        throw ResearchSupport.bad("JSON_SERIALIZE_FAILED", "R2 canonical JSON 不支持类型: " + v.getClass().getName());
    }

    /** 规范化十进制文本：stripTrailingZeros().toPlainString()，零统一为 0，无科学计数。 */
    public static String decimal(BigDecimal bd) {
        if (bd == null) return null;
        BigDecimal b = bd.stripTrailingZeros();
        if (b.compareTo(BigDecimal.ZERO) == 0) return "0";
        if (b.scale() < 0) b = b.setScale(0);
        return b.toPlainString();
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
                default -> { if (c < 0x20) sb.append(String.format("\\u%04x", (int) c)); else sb.append(c); }
            }
        }
        sb.append('"');
    }
}
