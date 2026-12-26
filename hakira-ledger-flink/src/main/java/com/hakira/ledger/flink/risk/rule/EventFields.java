package com.hakira.ledger.flink.risk.rule;

import com.hakira.ledger.flink.model.NormalizedEvent;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 事件 data.* 的公共解析（BigDecimal 字符串解析；operation/operator 约定）。 */
public final class EventFields {
    private EventFields() {}

    public static String text(Map<String, Object> data, String key) {
        if (data == null) return null;
        Object v = data.get(key);
        if (v == null) return null;
        String s;
        if (v instanceof Number) s = new BigDecimal(v.toString()).toPlainString();
        else s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s;
    }

    public static BigDecimal decimal(Map<String, Object> data, String key) {
        if (data == null) return null;
        Object v = data.get(key);
        if (v == null) return null;
        try {
            if (v instanceof BigDecimal) return (BigDecimal) v;
            if (v instanceof Number) return new BigDecimal(v.toString());
            String s = String.valueOf(v).trim();
            if (s.isEmpty()) return null;
            return new BigDecimal(s);
        } catch (Exception e) {
            return null;
        }
    }

    public static boolean isAudit(NormalizedEvent e) {
        return e.eventType != null && e.eventType.startsWith("AUDIT.");
    }

    /** data.operation 优先；缺失用 eventType 去掉 AUDIT. 前缀回退。 */
    public static String auditOperation(NormalizedEvent e, Map<String, Object> data) {
        String op = text(data, "operation");
        if (op != null) return op;
        if (e.eventType != null && e.eventType.startsWith("AUDIT.") && e.eventType.length() > 6) {
            return e.eventType.substring(6);
        }
        return null;
    }

    /** 缺失按 system（与旧 AuditStreamConsumer 一致）。 */
    public static String operator(Map<String, Object> data) {
        String op = text(data, "operator");
        return op == null ? "system" : op;
    }

    public static BigDecimal sumFees(Map<String, Object> data) {
        BigDecimal sum = BigDecimal.ZERO;
        for (String f : new String[]{"commission", "stampDuty", "transferFee"}) {
            BigDecimal d = decimal(data, f);
            if (d != null) sum = sum.add(d);
        }
        return sum;
    }

    public static List<String> missing(Map<String, Object> data, NormalizedEvent e, List<String> textFields, List<String> decimalFields) {
        List<String> missing = new ArrayList<>();
        for (String f : textFields) if (text(data, f) == null) missing.add(f);
        for (String f : decimalFields) if (decimal(data, f) == null) missing.add(f);
        return missing;
    }

    public static boolean validTradeDate(String td) {
        if (td == null) return false;
        if (!td.matches("\\d{4}-\\d{2}-\\d{2}")) return false;
        try { java.time.LocalDate.parse(td); return true; } catch (Exception e) { return false; }
    }
}
