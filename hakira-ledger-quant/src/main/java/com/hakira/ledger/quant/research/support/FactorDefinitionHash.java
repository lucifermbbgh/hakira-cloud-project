package com.hakira.ledger.quant.research.support;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** FACTOR_DEF_V1 canonical（与详细设计 §6.1 一致；不包含 description）。 */
public final class FactorDefinitionHash {
    private FactorDefinitionHash() {}
    private static final ObjectMapper OM = new ObjectMapper();

    public static String canonical(Map<String, Object> m) {
        List<String> deps = new ArrayList<>(ResearchSupport.stringList(m.get("dependencies_json")));
        deps = new ArrayList<>(new java.util.TreeSet<>(deps));
        String depJson;
        try { depJson = OM.writeValueAsString(deps); }
        catch (Exception e) { throw ResearchSupport.bad("JSON_SERIALIZE_FAILED", "dependencies 序列化失败"); }
        List<String> lines = new ArrayList<>();
        lines.add("FACTOR_DEF_V1");
        lines.add("metricCode=" + nz(m.get("metric_code")));
        lines.add("version=" + nz(m.get("version")));
        lines.add("metricName=" + nz(m.get("metric_name")));
        lines.add("category=" + nz(m.get("category")));
        lines.add("unit=" + nz(m.get("unit")));
        lines.add("direction=" + nz(m.get("direction")));
        lines.add("formula=" + nz(m.get("formula")));
        lines.add("windowDays=" + num(m.get("window_days")));
        lines.add("minHistoryBars=" + num(m.get("min_history_bars")));
        lines.add("dataSource=" + nz(m.get("data_source")));
        lines.add("dependencies=" + depJson);
        return String.join("\n", lines) + "\n";
    }

    public static String hash(Map<String, Object> m) { return ResearchSupport.sha256Hex(canonical(m)); }

    private static String nz(Object v) {
        String s = ResearchSupport.str(v);
        return s == null ? "" : s;
    }

    private static String num(Object v) {
        if (v == null) return "";
        if (v instanceof java.math.BigDecimal bd) return bd.stripTrailingZeros().toPlainString();
        return String.valueOf(v);
    }
}