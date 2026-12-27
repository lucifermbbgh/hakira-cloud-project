package com.hakira.ledger.spark.r2.support;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** R2 one-shot 作业参数：--<idKey> <id> [--triggeredBy who]（未知/缺失 → IllegalArgumentException → exit 2）。 */
public final class R2JobArgs {
    private final String id;
    private final String triggeredBy;

    private R2JobArgs(String id, String triggeredBy) {
        this.id = id;
        this.triggeredBy = triggeredBy;
    }

    public String id() { return id; }
    public String triggeredBy() { return triggeredBy; }

    public static R2JobArgs parse(String[] args, String idKey) {
        Set<String> allowed = Set.of(idKey, "triggeredBy");
        Map<String, String> opts = new HashMap<>();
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
            if (!allowed.contains(key)) throw new IllegalArgumentException("未知参数: --" + key);
            String v = inline;
            if (v == null) {
                if (i + 1 >= args.length) throw new IllegalArgumentException("缺少参数值: --" + key);
                v = args[++i];
            }
            opts.put(key, v);
        }
        String id = opts.get(idKey);
        if (id == null || id.isBlank()) throw new IllegalArgumentException("--" + idKey + " 必填");
        id = id.trim();
        if (id.length() > 48) throw new IllegalArgumentException("--" + idKey + " 过长");
        String trig = opts.get("triggeredBy");
        if (trig == null || trig.isBlank()) {
            trig = System.getenv("USER");
            if (trig == null || trig.isBlank()) trig = System.getenv("SUDO_USER");
            if (trig == null || trig.isBlank()) trig = "ops";
        }
        trig = trig.trim();
        if (trig.length() > 64) trig = trig.substring(0, 64);
        return new R2JobArgs(id, trig);
    }
}
