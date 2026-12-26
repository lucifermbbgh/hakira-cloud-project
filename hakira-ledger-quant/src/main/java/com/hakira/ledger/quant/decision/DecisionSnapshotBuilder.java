package com.hakira.ledger.quant.decision;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.mapper.QuantMetricMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE3-06 A2 决策输入快照（规则定义/指标元数据/因子 trace/候选/约束/计算）。 */
@Service
@RequiredArgsConstructor
public class DecisionSnapshotBuilder {

    public static final String SCHEMA = "a2-snapshot-v1";
    public static final String ROUNDING_NOTE = "contributionPoints=100×weight×percentile/Σweight; contributionShare=weight×percentile/Σ(weight×percentile); percentile 来自已存 detail（4位），与记录的 score 可能有 ≤0.01 分舍入差；不反改 score。";

    private final ObjectMapper objectMapper;
    private final QuantMetricMapper metricMapper;

    public Map<String, Object> buildRule(String decisionId, Map<String, Object> decision, List<Map<String, Object>> items,
                                         Map<String, Object> run, List<Map<String, Object>> allResults,
                                         Map<String, Object> rule, List<Map<String, Object>> ruleItems,
                                         List<Map<String, Object>> metrics, String operator, String captureStage) {
        LocalDateTime dataCutoff = toDateTime(decision.get("dataCutoff"));
        LocalDate decisionDate = DecisionSupport.dateOf(decision.get("decisionDate"));
        Map<String, Map<String, Object>> itemByCode = new LinkedHashMap<>();
        for (Map<String, Object> it : items) itemByCode.put(String.valueOf(it.get("code")), it);
        String runRuleId = DecisionSupport.str(run.get("ruleId"));
        Object runRuleVersion = run.get("ruleVersion");
        boolean ruleDefComplete = rule != null && eqNum(rule.get("version"), runRuleVersion);
        List<Object> unknowns = new ArrayList<>();
        List<String> ruleWarnings = new ArrayList<>();

        Map<String, Object> ruleObj = new LinkedHashMap<>();
        ruleObj.put("ruleId", runRuleId);
        ruleObj.put("ruleVersion", runRuleVersion);
        ruleObj.put("currentVersion", rule != null ? rule.get("version") : null);
        ruleObj.put("definitionComplete", ruleDefComplete);
        if (ruleDefComplete) {
            ruleObj.put("ruleName", rule.get("ruleName"));
            ruleObj.put("ruleType", rule.get("ruleType")); ruleObj.put("logicOp", rule.get("logicOp"));
            ruleObj.put("industryCode", rule.get("industryCode")); ruleObj.put("topN", rule.get("topN"));
            ruleObj.put("description", rule.get("description")); ruleObj.put("status", rule.get("status"));
            List<Map<String, Object>> its = new ArrayList<>();
            for (Map<String, Object> ri : ruleItems == null ? List.<Map<String, Object>>of() : ruleItems) {
                Map<String, Object> one = new LinkedHashMap<>();
                one.put("seq", ri.get("seq")); one.put("metricCode", ri.get("metricCode")); one.put("operator", ri.get("operator"));
                one.put("threshold1", ri.get("threshold1")); one.put("threshold2", ri.get("threshold2")); one.put("weight", ri.get("weight"));
                its.add(one);
            }
            ruleObj.put("items", its);
            ruleObj.put("warnings", ruleWarnings);
        } else {
            ruleObj.put("items", List.of());
            if (rule == null) {
                ruleWarnings.add("RULE_MISSING");
                unknowns.add(unknown("rule.definition", "RULE_MISSING", "quant_rule 不存在"));
            } else {
                ruleWarnings.add("RULE_VERSION_MISMATCH");
                unknowns.add(unknown("rule.definition", "RULE_VERSION_MISMATCH",
                        "run=v" + runRuleVersion + ", current=v" + rule.get("version")));
            }
            ruleObj.put("warnings", ruleWarnings);
        }

        Set<String> metricCodes = new LinkedHashSet<>();
        if (ruleDefComplete) for (Map<String, Object> ri : ruleItems == null ? List.<Map<String, Object>>of() : ruleItems) {
            if (ri.get("metricCode") != null) metricCodes.add(String.valueOf(ri.get("metricCode")));
        }
        for (Map<String, Object> r : allResults) {
            Object det = parseDetail(r.get("detailJson"));
            for (Map<String, Object> di : DecisionSupport.mapList(DecisionSupport.map(det).get("items"))) {
                if (di.get("metricCode") != null) metricCodes.add(String.valueOf(di.get("metricCode")));
            }
        }
        List<Map<String, Object>> metricRows = new ArrayList<>();
        for (Map<String, Object> m : metrics == null ? List.<Map<String, Object>>of() : metrics) {
            if (metricCodes.isEmpty() || metricCodes.contains(String.valueOf(m.get("metricCode")))) metricRows.add(new LinkedHashMap<>(m));
        }
        unknowns.add(unknown("metrics.definition", "METRIC_DEFINITION_VERSION_UNVERIFIED",
                "quant_metric 无历史版本；快照仅存创建时当前行"));

        List<Map<String, Object>> factorTrace = new ArrayList<>();
        List<Map<String, Object>> candidates = new ArrayList<>();
        String ruleType = rule == null ? null : DecisionSupport.str(rule.get("ruleType"));
        for (Map<String, Object> r : allResults) {
            String code = String.valueOf(r.get("code"));
            Map<String, Object> picked = itemByCode.get(code);
            boolean selected = picked != null;
            int trig = DecisionSupport.flag(r.get("triggered")) ? 1 : 0;
            Map<String, Object> cand = new LinkedHashMap<>();
            cand.put("code", code); cand.put("name", r.get("name")); cand.put("rankNo", r.get("rankNo"));
            cand.put("score", r.get("score")); cand.put("triggered", trig == 1); cand.put("selected", selected);
            boolean orderable = selected && picked.get("plannedQty") != null && DecisionSupport.num(picked.get("plannedQty")) > 0;
            cand.put("orderable", orderable);
            String reasonCode = selected ? "SELECTED" : (trig == 1 ? "BEYOND_MAX_ITEMS" : "NOT_TRIGGERED");
            String reason = selected ? (orderable ? null : "plannedQty=0，无法委托")
                    : (trig == 1 ? "triggered=1 但超出 maxItems 截取" : "未触发（triggered=0）");
            cand.put("reasonCode", reasonCode); cand.put("reason", reason);
            candidates.add(cand);

            Object detRaw = parseDetail(r.get("detailJson"));
            Map<String, Object> detail = DecisionSupport.map(detRaw);
            List<Map<String, Object>> ditem = DecisionSupport.mapList(detail.get("items"));
            Map<String, Object> ft = new LinkedHashMap<>();
            ft.put("code", code); ft.put("name", r.get("name")); ft.put("selected", selected);
            ft.put("rankNo", r.get("rankNo")); ft.put("score", r.get("score")); ft.put("triggered", trig == 1);
            List<Map<String, Object>> fitems = new ArrayList<>();
            boolean scoreDetail = false;
            for (Map<String, Object> di : ditem) if (di.containsKey("percentile")) scoreDetail = true;
            double sumW = 0, sumWP = 0;
            for (Map<String, Object> di : ditem) {
                if (di.get("weight") instanceof Number) sumW += ((Number) di.get("weight")).doubleValue();
                if (di.get("weight") instanceof Number && di.get("percentile") instanceof Number) {
                    sumWP += ((Number) di.get("weight")).doubleValue() * ((Number) di.get("percentile")).doubleValue();
                }
            }
            boolean complete = !ditem.isEmpty();
            for (Map<String, Object> di : ditem) {
                Map<String, Object> fi = new LinkedHashMap<>();
                fi.put("metricCode", di.get("metricCode"));
                Object rawValue = di.containsKey("value") ? di.get("value") : di.get("rawValue");
                fi.put("rawValue", rawValue);
                if (rawValue == null) complete = false;
                if (scoreDetail) {
                    Object p = di.get("percentile"); Object w = di.get("weight");
                    fi.put("percentile", p); fi.put("direction", di.get("direction")); fi.put("weight", w);
                    Double cp = null, cs = null;
                    if (w instanceof Number && p instanceof Number) {
                        double wd = ((Number) w).doubleValue(), pd = ((Number) p).doubleValue();
                        if (sumW != 0) cp = round6(100.0 * wd * pd / sumW);
                        if (sumWP != 0) cs = round6(wd * pd / sumWP);
                    }
                    fi.put("contributionPoints", cp); fi.put("contributionShare", cs);
                    fi.put("pass", null); fi.put("operator", null); fi.put("threshold1", null); fi.put("threshold2", null);
                } else {
                    fi.put("percentile", null); fi.put("direction", null); fi.put("weight", null);
                    fi.put("contributionPoints", null); fi.put("contributionShare", null);
                    fi.put("pass", di.get("pass")); fi.put("operator", di.get("operator"));
                    fi.put("threshold1", di.get("threshold1")); fi.put("threshold2", di.get("threshold2"));
                }
                fitems.add(fi);
            }
            if (ditem.isEmpty()) complete = false;
            ft.put("items", fitems);
            String status = complete ? (ditem.isEmpty() ? "UNKNOWN" : "COMPLETE") : "PARTIAL";
            ft.put("traceStatus", status);
            if (!scoreDetail) ft.put("notApplicable", "TRIGGER_NO_SCORE");
            factorTrace.add(ft);
            if (!complete) unknowns.add(unknown("factorTrace." + code, "DETAIL_INCOMPLETE", "run detail 缺项"));
        }

        Map<String, Object> universe = new LinkedHashMap<>();
        universe.put("type", "RULE_RUN"); universe.put("industryCode", run.get("industryCode"));
        universe.put("size", run.get("universeSize")); universe.put("runId", run.get("runId"));
        List<String> allCodes = new ArrayList<>(); for (Map<String, Object> r : allResults) allCodes.add(String.valueOf(r.get("code")));
        universe.put("codes", allCodes); universe.put("note", null);
        if (run.get("universeSize") instanceof Number && ((Number) run.get("universeSize")).intValue() != allCodes.size()) {
            unknowns.add(unknown("universe", "RUN_RESULT_INCOMPLETE", "结果数 " + allCodes.size() + " != universeSize " + run.get("universeSize")));
        }

        Map<String, Object> constraints = new LinkedHashMap<>();
        BigDecimal budget = dec(decision.get("totalBudget"));
        Object targetWeight = items.isEmpty() ? null : items.get(0).get("targetWeight");
        constraints.put("totalBudget", budget); constraints.put("maxItems", decision.get("maxItems"));
        constraints.put("targetWeightFormula", "min(round(0.95 / N, 4, HALF_UP), 0.10)");
        constraints.put("targetWeight", targetWeight); constraints.put("budgetUseRatio", 0.95);
        constraints.put("perItemWeightCap", 0.10); constraints.put("lotSize", 100);
        constraints.put("referencePriceBasis", "market_daily_bar.close@decisionDate");
        constraints.put("executionPolicy", "NEXT_OPEN"); constraints.put("tif", "DAY"); constraints.put("formalOrderType", "MARKET");
        constraints.put("exitPolicy", parsePolicy(decision.get("exitPolicyJson")));

        List<Map<String, Object>> calc = new ArrayList<>();
        for (Map<String, Object> it : items) {
            BigDecimal ref = dec(it.get("referencePrice")); BigDecimal tw = dec(it.get("targetWeight"));
            BigDecimal targetAmount = budget != null && tw != null ? budget.multiply(tw).setScale(2, RoundingMode.HALF_UP) : null;
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("code", it.get("code")); c.put("targetWeight", tw); c.put("targetAmount", targetAmount);
            c.put("referencePrice", ref); c.put("plannedQty", it.get("plannedQty")); c.put("estimatedAmount", it.get("estimatedAmount"));
            c.put("formula", "targetAmount=round(totalBudget×targetWeight,2); plannedQty=floor(targetAmount/(referencePrice×lotSize))×lotSize");
            Map<String, Object> inputs = new LinkedHashMap<>(); inputs.put("totalBudget", budget); inputs.put("targetWeight", tw);
            inputs.put("referencePrice", ref); inputs.put("lotSize", 100); c.put("inputs", inputs);
            c.put("rounding", "targetAmount HALF_UP 2dp; qty DOWN to lot"); calc.add(c);
        }

        List<Map<String, Object>> sourceRefs = new ArrayList<>();
        List<Object> roundedUnknowns = new ArrayList<>(unknowns);
        return assemble(decisionId, decision, captureStage, dataCutoff, universe, ruleObj, metricRows, false,
                factorTrace, candidates, constraints, calc, sourceRefs, roundedUnknowns, null, operator);
    }

    public Map<String, Object> buildManual(String decisionId, Map<String, Object> decision, List<Map<String, Object>> items,
                                           List<Map<String, Object>> sourceRefs, String operator, String captureStage) {
        LocalDateTime dataCutoff = toDateTime(decision.get("dataCutoff"));
        List<String> codes = new ArrayList<>(); for (Map<String, Object> it : items) codes.add(String.valueOf(it.get("code")));
        Map<String, Object> universe = new LinkedHashMap<>();
        universe.put("type", "MANUAL_ITEMS"); universe.put("industryCode", null); universe.put("size", items.size());
        universe.put("runId", null); universe.put("codes", codes); universe.put("note", null);
        List<Map<String, Object>> candidates = new ArrayList<>();
        for (Map<String, Object> it : items) {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("code", it.get("code")); c.put("name", it.get("name")); c.put("rankNo", it.get("rankNo"));
            c.put("score", it.get("score")); c.put("triggered", true); c.put("selected", true);
            c.put("orderable", it.get("plannedQty") != null && DecisionSupport.num(it.get("plannedQty")) > 0);
            c.put("reasonCode", "SELECTED"); c.put("reason", null); candidates.add(c);
        }
        BigDecimal budget = dec(decision.get("totalBudget"));
        Map<String, Object> constraints = new LinkedHashMap<>();
        constraints.put("totalBudget", budget); constraints.put("maxItems", null); constraints.put("targetWeightFormula", "MANUAL_REQUEST");
        constraints.put("weightFormula", "MANUAL_REQUEST");
        constraints.put("budgetUseRatio", null); constraints.put("perItemWeightCap", null); constraints.put("lotSize", null);
        constraints.put("referencePriceBasis", "market_daily_bar.close@decisionDate");
        constraints.put("executionPolicy", "NEXT_OPEN"); constraints.put("tif", "DAY"); constraints.put("formalOrderType", "MARKET");
        constraints.put("exitPolicy", parsePolicy(decision.get("exitPolicyJson")));
        List<Map<String, Object>> calc = new ArrayList<>();
        for (Map<String, Object> it : items) {
            Map<String, Object> c = new LinkedHashMap<>();
            c.put("code", it.get("code")); c.put("targetWeight", it.get("targetWeight")); c.put("referencePrice", it.get("referencePrice"));
            c.put("plannedQty", it.get("plannedQty")); c.put("estimatedAmount", it.get("estimatedAmount"));
            c.put("formula", "manual plannedQty/targetWeight; validate lot and totalBudget");
            Map<String, Object> inputs = new LinkedHashMap<>(); inputs.put("totalBudget", budget); inputs.put("targetWeight", it.get("targetWeight"));
            inputs.put("referencePrice", it.get("referencePrice")); inputs.put("plannedQty", it.get("plannedQty")); c.put("inputs", inputs);
            calc.add(c);
        }
        List<Object> unknowns = new ArrayList<>();
        return assemble(decisionId, decision, captureStage, dataCutoff, universe, null, new ArrayList<>(), true,
                new ArrayList<>(), candidates, constraints, calc,
                sourceRefs == null ? new ArrayList<>() : sourceRefs, unknowns, "MANUAL_DECISION", operator);
    }

    private Map<String, Object> assemble(String decisionId, Map<String, Object> decision, String captureStage,
            LocalDateTime dataCutoff, Object universe, Object rule, Object metrics, boolean metricsComplete,
            Object factorTrace, Object candidates, Object constraints, Object calculation, Object sourceRefs,
            Object unknowns, String factorNotApplicable, String operator) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("schemaVersion", SCHEMA); payload.put("captureStage", captureStage);
        payload.put("dataCutoff", DecisionSupport.iso(dataCutoff)); payload.put("universe", universe);
        payload.put("rule", rule); payload.put("metrics", metrics); payload.put("metricsDefinitionComplete", metricsComplete);
        payload.put("factorTrace", factorTrace); payload.put("candidates", candidates); payload.put("constraints", constraints);
        payload.put("calculation", calculation); payload.put("sourceRefs", sourceRefs); payload.put("unknowns", unknowns);
        payload.put("roundingNote", ROUNDING_NOTE);
        if (factorNotApplicable != null) payload.put("factorTraceNotApplicable", factorNotApplicable);
        String hash = DecisionSupport.hashCanonical(payload);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("decisionId", decisionId); row.put("schemaVersion", SCHEMA); row.put("captureStage", captureStage);
        row.put("dataCutoff", dataCutoff);
        row.put("universeJson", DecisionSupport.json(objectMapper, universe));
        row.put("ruleJson", rule == null ? null : DecisionSupport.json(objectMapper, rule));
        row.put("metricsJson", DecisionSupport.json(objectMapper, metrics));
        row.put("metricsDefinitionComplete", metricsComplete ? 1 : 0);
        row.put("factorTraceJson", DecisionSupport.json(objectMapper, factorTrace));
        row.put("candidatesJson", DecisionSupport.json(objectMapper, candidates));
        row.put("constraintsJson", DecisionSupport.json(objectMapper, constraints));
        row.put("calculationJson", DecisionSupport.json(objectMapper, calculation));
        row.put("sourceRefsJson", DecisionSupport.json(objectMapper, sourceRefs));
        row.put("unknownsJson", DecisionSupport.json(objectMapper, unknowns));
        row.put("snapshotHash", hash); row.put("createdBy", operator);
        return row;
    }

    private Object parseDetail(Object raw) {
        if (raw == null) return null;
        if (raw instanceof Map || raw instanceof List) return raw;
        return DecisionSupport.parseJson(objectMapper, String.valueOf(raw));
    }

    private Object parsePolicy(Object raw) {
        if (raw == null) return null;
        if (raw instanceof Map) return raw;
        return DecisionSupport.parseJson(objectMapper, String.valueOf(raw));
    }

    private Map<String, Object> unknown(String field, String reason, String detail) {
        Map<String, Object> m = new LinkedHashMap<>(); m.put("field", field); m.put("reason", reason); m.put("detail", detail); return m;
    }

    private LocalDateTime toDateTime(Object v) {
        try { return com.hakira.ledger.quant.alert.support.AlertTime.toLdt(v); }
        catch (Exception e) { return null; }
    }

    private boolean eqNum(Object a, Object b) {
        if (a == null || b == null) return false;
        try { return dec(a).compareTo(dec(b)) == 0; } catch (Exception e) { return String.valueOf(a).equals(String.valueOf(b)); }
    }

    private BigDecimal dec(Object o) { return DecisionSupport.dec(o); }
    private double round6(double v) { return BigDecimal.valueOf(v).setScale(6, RoundingMode.HALF_UP).doubleValue(); }
}
