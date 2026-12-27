package com.hakira.ledger.quant.evaluation.service;

import com.hakira.ledger.quant.evaluation.model.EvaluationSample;
import com.hakira.ledger.quant.evaluation.support.EvaluationSupport;
import com.hakira.ledger.quant.research.r2.support.R2CanonicalJson;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** PHASE3-09 reportHash / sampleDigest / 确定性 markdown（由 payload 渲染）。 */
public final class EvaluationReportHasher {
    private EvaluationReportHasher() {}

    public static String sampleDigest(List<EvaluationSample> samples) {
        List<EvaluationSample> sorted = new ArrayList<>(samples);
        sorted.sort(Comparator.comparing(s -> s.decisionId, Comparator.nullsLast(String::compareTo)));
        List<Map<String, Object>> rows = new ArrayList<>();
        for (EvaluationSample s : sorted) rows.add(s.toDigestMap());
        return R2CanonicalJson.sha256(rows);
    }

    public static String reportHash(Map<String, Object> payload) {
        return R2CanonicalJson.sha256(payload);
    }

    private static String t(Object v) { return v == null ? "—" : String.valueOf(v); }

    private static String v(Map<String, Object> m, String key) {
        return m == null ? "—" : t(m.get(key));
    }

    @SuppressWarnings("unchecked")
    public static String markdown(Map<String, Object> payload, String reportId) {
        StringBuilder sb = new StringBuilder();
        Map<String, Object> exp = (Map<String, Object>) payload.getOrDefault("experiment", Map.of());
        sb.append("# PHASE3-09 评估报告 · ").append(v(exp, "title")).append("\n\n");
        sb.append("- experimentId: ").append(t(payload.get("experimentId"))).append("\n");
        sb.append("- ruleVersion: ").append(t(payload.get("ruleVersion"))).append("\n");
        sb.append("- asOfDate: ").append(t(payload.get("asOfDate"))).append("\n");
        sb.append("- 实验定义哈希: ").append(t(payload.get("experimentDefinitionHash"))).append("\n\n");
        sb.append("## 1. 结论等级\n\n");
        sb.append("**").append(t(payload.get("conclusionLevel"))).append("**  ·  sampleStatus: ")
                .append(t(payload.get("sampleStatus"))).append("  ·  verdict: ").append(t(payload.get("verdict"))).append("\n\n");
        sb.append("- blockingReasons: ").append(joinList(payload.get("blockingReasons"))).append("\n");
        sb.append("- verdictReason: ").append(t(payload.get("verdictReason"))).append("\n\n");

        sb.append("## 2. 预登记实验（冻结）\n\n");
        sb.append("- 主指标 / 成功标准 / minSamples: ").append(t(payload.get("primaryMetric"))).append(" ")
                .append(v(payload.get("successCriteria") instanceof Map<?, ?> sc ? cast(sc) : Map.of(), "operator")).append(" ")
                .append(v(payload.get("successCriteria") instanceof Map<?, ?> sc2 ? cast(sc2) : Map.of(), "threshold")).append(" / ")
                .append(t(payload.get("minSamples"))).append("\n");
        sb.append("- 窗口: ").append(v(exp, "windowStartDate")).append(" ~ ").append(v(exp, "windowEndDate"))
                .append("（effectiveWindowEnd: ").append(v(exp, "effectiveWindowEnd")).append("；windowClosed: ")
                .append(t(payload.get("windowClosed"))).append("）\n");
        sb.append("- datasetVersionId / universeSnapshotId / strategyVersionId / backtestRunId: ")
                .append(v(payload.get("refs") instanceof Map<?, ?> r ? cast(r) : Map.of(), "datasetVersionId")).append(" / ")
                .append(v(payload.get("refs") instanceof Map<?, ?> r2 ? cast(r2) : Map.of(), "universeSnapshotId")).append(" / ")
                .append(v(payload.get("refs") instanceof Map<?, ?> r3 ? cast(r3) : Map.of(), "strategyVersionId")).append(" / ")
                .append(v(payload.get("refs") instanceof Map<?, ?> r4 ? cast(r4) : Map.of(), "backtestRunId")).append("\n\n");

        sb.append("## 3. 样本口径（分母 = 预登记且到评价时点的决策周期）\n\n| 项 | 数量 |\n|---|---|\n");
        Map<String, Object> counts = payload.get("counts") instanceof Map<?, ?> cm ? cast(cm) : Map.of();
        for (String k : List.of("linkedCount", "frameCount", "pendingDueCount", "notConfirmedCount", "sampleCount",
                "excludedCount", "afterExclusionCount", "nonFormalCount", "formalSampleCount", "reviewedCount",
                "openCount", "noTradeCount", "cancelledCount", "outOfFrameCount")) {
            sb.append("| ").append(k).append(" | ").append(v(counts, k)).append(" |\n");
        }
        sb.append("\n");

        sb.append("## 4. 评估指标（EVAL_STD_V1；scope=REVIEWED_CYCLES）\n\n| 指标 | 值 | 观察数 |\n|---|---|---|\n");
        Map<String, Object> metrics = payload.get("metrics") instanceof Map<?, ?> mm ? cast(mm) : Map.of();
        Map<String, Object> obs = metrics.get("observations") instanceof Map<?, ?> om ? cast(om) : Map.of();
        for (String k : EvaluationSupport.METRIC_KEYS) {
            sb.append("| ").append(k).append(" | ").append(v(metrics, k)).append(" | ").append(v(obs, k)).append(" |\n");
        }
        sb.append("\n");

        sb.append("## 5. 停止规则\n\n");
        Map<String, Object> st = payload.get("stopping") instanceof Map<?, ?> sm ? cast(sm) : Map.of();
        sb.append("- fired: ").append(v(st, "fired")).append("; triggered: ").append(joinList(st.get("triggered"))).append("\n");
        sb.append("- maxDrawdown: ").append(v(st, "maxDrawdown")).append("; observedLossStreak: ")
                .append(v(st, "observedLossStreak")).append("; effectiveWindowEnd: ").append(v(st, "effectiveWindowEnd")).append("\n\n");

        sb.append("## 6. 人工 vs 规则公平对照（描述性）\n\n");
        Map<String, Object> cmp = payload.get("comparison") instanceof Map<?, ?> mp ? cast(mp) : Map.of();
        sb.append("- status: ").append(v(cmp, "status")).append("; comparable: ").append(v(cmp, "comparable")).append("\n");
        Map<String, Object> pairing = cmp.get("pairing") instanceof Map<?, ?> pm ? cast(pm) : Map.of();
        sb.append("- eligiblePairCount: ").append(v(pairing, "eligiblePairCount")).append("; meanNetReturnDiff: ")
                .append(v(pairing, "meanNetReturnDiff")).append("; meanExcessReturnDiff: ")
                .append(v(pairing, "meanExcessReturnDiff")).append("; manualWins/ruleWins/ties: ")
                .append(v(pairing, "manualWins")).append("/").append(v(pairing, "ruleWins")).append("/")
                .append(v(pairing, "ties")).append("\n");
        sb.append("- ").append(joinList(cmp.get("notes"))).append("\n\n");

        sb.append("## 7. 限制与警告\n\n");
        sb.append("- limitations: ").append(joinList(payload.get("limitations"))).append("\n");
        sb.append("- warnings: ").append(warnings(payload.get("warnings"))).append("\n\n");

        sb.append("## 8. 追溯\n\n");
        sb.append("- refs: ").append(payload.get("refs") == null ? "—" : EvaluationSupport.toJson(payload.get("refs"))).append("\n");
        sb.append("- samples: GET /quant/research/evaluations/").append(t(reportId))
                .append("/samples（逐 decisionId 可跳 Decision 360）\n\n");

        sb.append("## 免责声明\n\n").append(t(payload.get("disclaimer"))).append("\n");
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Map<?, ?> m) {
        Map<String, Object> o = new java.util.LinkedHashMap<>();
        for (Map.Entry<?, ?> e : m.entrySet()) o.put(String.valueOf(e.getKey()), e.getValue());
        return o;
    }

    private static String joinList(Object o) {
        if (o instanceof List<?> l) {
            if (l.isEmpty()) return "—";
            List<String> s = new ArrayList<>();
            for (Object x : l) s.add(String.valueOf(x));
            return String.join(", ", s);
        }
        return t(o);
    }

    private static String warnings(Object o) {
        if (o instanceof List<?> l) {
            if (l.isEmpty()) return "—";
            List<String> s = new ArrayList<>();
            for (Object x : l) {
                if (x instanceof Map<?, ?> m) {
                    Object code = m.get("code");
                    Object count = m.get("count");
                    Object message = m.get("message");
                    Object capturedAt = m.get("capturedAt");
                    StringBuilder w = new StringBuilder(String.valueOf(code));
                    if (message != null && !String.valueOf(message).isBlank()) w.append(": ").append(message);
                    if (capturedAt != null && !String.valueOf(capturedAt).isBlank()) w.append(" @").append(capturedAt);
                    if (count != null) w.append("(").append(count).append(")");
                    s.add(w.toString());
                } else s.add(String.valueOf(x));
            }
            return String.join(", ", s);
        }
        return t(o);
    }
}
