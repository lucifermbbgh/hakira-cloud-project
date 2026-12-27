package com.hakira.ledger.spark.dataset;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** ResearchDatasetBuildJob 参数解析（严格：未知选项/非法日期 → IllegalArgumentException → 退出 2）。 */
public final class ResearchDatasetBuildOptions {
    private final LocalDate asOf;
    private final LocalDate from;
    private final String triggeredBy;

    public ResearchDatasetBuildOptions(LocalDate asOf, LocalDate from, String triggeredBy) {
        this.asOf = asOf;
        this.from = from == null ? ResearchDatasetConstants.DEFAULT_FROM : from;
        this.triggeredBy = triggeredBy == null || triggeredBy.isBlank() ? defaultTriggeredBy() : clip(triggeredBy.trim());
    }

    public LocalDate asOf() { return asOf; }
    public LocalDate from() { return from; }
    public String triggeredBy() { return triggeredBy; }

    public static ResearchDatasetBuildOptions parse(String[] args) {
        Map<String, String> o = new HashMap<>();
        Set<String> valueOpts = Set.of("asOf", "from", "triggeredBy");
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if (a == null || !a.startsWith("--") || a.length() <= 2) {
                throw new IllegalArgumentException("未知参数: " + a);
            }
            String body = a.substring(2);
            String key = body;
            String inline = null;
            int eq = body.indexOf('=');
            if (eq >= 0) { key = body.substring(0, eq); inline = body.substring(eq + 1); }
            if (!valueOpts.contains(key)) throw new IllegalArgumentException("未知参数: --" + key);
            String v = inline;
            if (v == null) {
                if (i + 1 >= args.length) throw new IllegalArgumentException("缺少参数值: --" + key);
                v = args[++i];
            }
            o.put(key, v);
        }
        if (!o.containsKey("asOf")) throw new IllegalArgumentException("--asOf 必填（yyyy-MM-dd）");
        LocalDate asOf = parseDate(o.get("asOf"), "--asOf");
        LocalDate from = o.containsKey("from") ? parseDate(o.get("from"), "--from") : ResearchDatasetConstants.DEFAULT_FROM;
        if (from.isAfter(asOf)) throw new IllegalArgumentException("--from 不能晚于 --asOf");
        return new ResearchDatasetBuildOptions(asOf, from, o.get("triggeredBy"));
    }

    public static LocalDate parseDate(String raw, String flag) {
        if (raw == null || raw.trim().isEmpty()) throw new IllegalArgumentException(flag + " 不能为空（yyyy-MM-dd）");
        try {
            return LocalDate.parse(raw.trim(), DateTimeFormatter.ISO_LOCAL_DATE);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(flag + " 必须为 yyyy-MM-dd: " + raw);
        }
    }

    private static String defaultTriggeredBy() {
        String v = System.getenv("USER");
        if (v == null || v.isBlank()) v = System.getenv("SUDO_USER");
        if (v == null || v.isBlank()) v = "ops";
        return clip(v.trim());
    }

    private static String clip(String s) {
        return s.length() > 64 ? s.substring(0, 64) : s;
    }
}
