package com.hakira.ledger.spark.b3;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** B3 命令行参数解析（严格：未知选项/非法值均 IllegalArgumentException → 退出 2）。 */
public final class B3Options {
    private B3Options() {}

    public record AuditOptions(LocalDate tradeDate, String triggeredBy) {}
    public record MarketOptions(LocalDate tradeDate, LocalDateTime asOf, String triggeredBy) {}
    public record ReconcileOptions(LocalDate tradeDate, String triggeredBy, boolean strict) {}

    public static AuditOptions parseAudit(String[] args) {
        Map<String, String> o = parse(args, Set.of("tradeDate", "triggeredBy"), Set.of());
        return new AuditOptions(B3Time.parseDate(o.get("tradeDate")), triggeredBy(o.get("triggeredBy")));
    }

    public static MarketOptions parseMarket(String[] args) {
        Map<String, String> o = parse(args, Set.of("tradeDate", "asOf", "triggeredBy"), Set.of());
        LocalDate td = B3Time.parseDate(o.get("tradeDate"));
        LocalDateTime asOf = o.containsKey("asOf") ? B3Time.parseAsOf(o.get("asOf")) : null;
        return new MarketOptions(td, asOf, triggeredBy(o.get("triggeredBy")));
    }

    public static ReconcileOptions parseReconcile(String[] args) {
        Map<String, String> o = parse(args, Set.of("tradeDate", "triggeredBy"), Set.of("strict"));
        return new ReconcileOptions(B3Time.parseDate(o.get("tradeDate")), triggeredBy(o.get("triggeredBy")), bool(o.get("strict")));
    }

    private static Map<String, String> parse(String[] args, Set<String> valueOpts, Set<String> boolOpts) {
        Map<String, String> out = new HashMap<>();
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a == null || !a.startsWith("--") || a.length() <= 2) throw new IllegalArgumentException("未知参数: " + a);
            String body = a.substring(2);
            String key = body;
            String inline = null;
            int eq = body.indexOf('=');
            if (eq >= 0) { key = body.substring(0, eq); inline = body.substring(eq + 1); }
            if (boolOpts.contains(key)) {
                out.put(key, inline == null ? "true" : inline);
            } else if (valueOpts.contains(key)) {
                String v = inline;
                if (v == null) {
                    if (i + 1 >= args.length) throw new IllegalArgumentException("缺少参数值: --" + key);
                    v = args[++i];
                }
                out.put(key, v);
            } else {
                throw new IllegalArgumentException("未知参数: --" + key);
            }
        }
        return out;
    }

    public static boolean bool(String raw) {
        if (raw == null) return false;
        String v = raw.trim().toLowerCase(java.util.Locale.ROOT);
        if (v.equals("true") || v.equals("1") || v.equals("yes")) return true;
        if (v.equals("false") || v.equals("0") || v.equals("no")) return false;
        throw new IllegalArgumentException("布尔参数非法: " + raw);
    }

    public static String triggeredBy(String raw) {
        String v = raw;
        if (v == null || v.isBlank()) {
            v = System.getenv("USER");
            if (v == null || v.isBlank()) v = System.getenv("SUDO_USER");
            if (v == null || v.isBlank()) v = "ops";
        }
        v = v.trim();
        return v.length() > 64 ? v.substring(0, 64) : v;
    }
}
