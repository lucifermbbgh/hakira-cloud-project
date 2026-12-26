package com.hakira.ledger.flink.risk.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.hakira.ledger.flink.risk.util.RiskJson;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** alert_rule 一行（规则版本不可变；Flink 启动时与代码常量逐字段比对）。 */
public class AlertRuleSpec implements Serializable {
    private static final long serialVersionUID = 1L;

    public String ruleCode;
    public String ruleVersion;
    public String ruleName;
    public String family;
    public String severity;
    public String triggerType;
    public String subjectType;
    public String paramsJson;
    public String windowJson;
    public int dedupeWindowMinutes;
    public String reopenPolicy;
    public int dueMinutes;
    public boolean closeRequiresResult = true;
    public boolean closeRequiresSecondReview;
    public String legacyRuleCode;
    public boolean legacySuperseded;
    public boolean enabled = true;

    public AlertRuleSpec() {}

    public AlertRuleSpec copy() {
        AlertRuleSpec r = new AlertRuleSpec();
        r.ruleCode = ruleCode; r.ruleVersion = ruleVersion; r.ruleName = ruleName; r.family = family;
        r.severity = severity; r.triggerType = triggerType; r.subjectType = subjectType;
        r.paramsJson = paramsJson; r.windowJson = windowJson; r.dedupeWindowMinutes = dedupeWindowMinutes;
        r.reopenPolicy = reopenPolicy; r.dueMinutes = dueMinutes; r.closeRequiresResult = closeRequiresResult;
        r.closeRequiresSecondReview = closeRequiresSecondReview; r.legacyRuleCode = legacyRuleCode;
        r.legacySuperseded = legacySuperseded; r.enabled = enabled;
        return r;
    }

    public JsonNode paramsNode() {
        JsonNode n = RiskJson.readTree(paramsJson);
        return n == null ? RiskJson.mapper().createObjectNode() : n;
    }

    public JsonNode windowNode() { return RiskJson.readTree(windowJson); }

    public String stringParam(String name) {
        JsonNode n = paramsNode().get(name);
        return n == null || n.isNull() ? null : n.asText();
    }

    public int intParam(String name, int def) {
        JsonNode n = paramsNode().get(name);
        return n == null || n.isNull() ? def : n.asInt(def);
    }

    public long longParam(String name, long def) {
        JsonNode n = paramsNode().get(name);
        return n == null || n.isNull() ? def : n.asLong(def);
    }

    public BigDecimal decimalParam(String name) {
        String s = stringParam(name);
        return s == null ? null : new BigDecimal(s);
    }

    public List<String> stringListParam(String name) {
        List<String> out = new ArrayList<>();
        JsonNode n = paramsNode().get(name);
        if (n != null && n.isArray()) for (JsonNode x : n) out.add(x.asText());
        return out;
    }

    public List<Long> longListParam(String name) {
        List<Long> out = new ArrayList<>();
        JsonNode n = paramsNode().get(name);
        if (n != null && n.isArray()) for (JsonNode x : n) out.add(x.asLong());
        return out;
    }

    public WindowSpec windowSpec() {
        if (!"WINDOW".equals(triggerType)) return null;
        return WindowSpec.fromJson(windowJson);
    }
}
