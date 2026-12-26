package com.hakira.ledger.flink.risk.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.hakira.ledger.flink.risk.util.RiskJson;

import java.io.Serializable;

/** 窗口定义 window_json 的解析结果（固定 tumbling；1m/5m 或按 tradeDate 的 1d）。 */
public class WindowSpec implements Serializable {
    private static final long serialVersionUID = 1L;

    public String kind = "TUMBLING";
    public String window;
    public boolean byTradeDate;
    public long latenessMs;
    public long windowMs;

    public static WindowSpec fromJson(String json) {
        JsonNode n = RiskJson.readTree(json);
        if (n == null) throw new IllegalArgumentException("window_json is missing");
        WindowSpec s = new WindowSpec();
        s.kind = n.path("kind").asText("TUMBLING");
        s.window = n.path("window").asText(null);
        s.byTradeDate = "tradeDate".equals(n.path("by").asText(null));
        s.latenessMs = n.path("latenessMs").asLong(0L);
        s.windowMs = parseWindowMs(s.window);
        return s;
    }

    public static long parseWindowMs(String w) {
        if (w == null) throw new IllegalArgumentException("window is missing");
        switch (w) {
            case "1m": return 60_000L;
            case "5m": return 300_000L;
            case "1d": return 86_400_000L;
            default: throw new IllegalArgumentException("unsupported window: " + w);
        }
    }
}
