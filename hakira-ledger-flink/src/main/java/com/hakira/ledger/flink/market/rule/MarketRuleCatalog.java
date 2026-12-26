package com.hakira.ledger.flink.market.rule;

import com.hakira.ledger.flink.risk.model.AlertRuleSpec;
import com.hakira.ledger.flink.risk.rule.RuleCatalogMismatchException;
import com.hakira.ledger.flink.risk.util.RiskJson;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * PHASE3-04 B2 规则目录 v1.0（6 条 MARKET_QUOTE；与 phase42 alert_rule 种子逐字段一致）。
 * 启动校验只看 enabled=1 AND family='MARKET_QUOTE'；缺行/多行/字段不一致 → RULE_CATALOG_MISMATCH。
 */
public final class MarketRuleCatalog {
    public static final String CATALOG_VERSION = "phase3-04-v1.0.0";
    public static final String FAMILY = "MARKET_QUOTE";

    private static final Map<String, AlertRuleSpec> RULES;

    static {
        Map<String, AlertRuleSpec> m = new LinkedHashMap<>();
        add(m, spec("WATCH_PRICE_THRESHOLD", "关注价阈值触发", "MEDIUM", "SECURITY",
                "{\"thresholdSource\":\"WATCH_ITEM\",\"belowField\":\"alertBelowPrice\",\"aboveField\":\"alertAbovePrice\"}",
                240, "REOPEN", 1440));
        add(m, spec("QUOTE_DAILY_MOVE", "日内大幅波动", "MEDIUM", "SECURITY",
                "{\"changePctAbsGte\":\"5.0\",\"watchItemOverrideField\":\"changePctAbs\"}",
                240, "REOPEN", 1440));
        add(m, spec("QUOTE_LIMIT_REACHED", "触及涨跌停", "HIGH", "SECURITY",
                "{\"priceEpsilon\":\"0.0001\"}", 240, "REOPEN", 240));
        add(m, spec("POSITION_COST_BREAK", "跌破持仓成本线", "MEDIUM", "POSITION",
                "{\"requireQtyGt\":0}", 1440, "REOPEN", 1440));
        add(m, spec("POSITION_STOP_LOSS", "触及持仓止损线", "HIGH", "POSITION",
                "{\"thresholdSource\":\"PORTFOLIO_EFFECTIVE_STOP_LOSS\",\"mergePolicy\":\"EARLIEST_TRIGGER\"}",
                1440, "REOPEN", 240));
        add(m, spec("POSITION_TAKE_PROFIT", "触及持仓止盈线", "MEDIUM", "POSITION",
                "{\"thresholdSource\":\"PORTFOLIO_EFFECTIVE_TAKE_PROFIT\",\"mergePolicy\":\"EARLIEST_TRIGGER\"}",
                1440, "REOPEN", 1440));
        RULES = java.util.Collections.unmodifiableMap(m);
    }

    private MarketRuleCatalog() {}

    private static void add(Map<String, AlertRuleSpec> m, AlertRuleSpec s) { m.put(s.ruleCode, s); }

    private static AlertRuleSpec spec(String code, String name, String severity, String subjectType,
                                      String paramsJson, int dedupeMinutes, String reopenPolicy, int dueMinutes) {
        AlertRuleSpec s = new AlertRuleSpec();
        s.ruleCode = code; s.ruleVersion = "1.0"; s.ruleName = name; s.family = FAMILY; s.severity = severity;
        s.triggerType = "EVENT"; s.subjectType = subjectType; s.paramsJson = paramsJson; s.windowJson = null;
        s.dedupeWindowMinutes = dedupeMinutes; s.reopenPolicy = reopenPolicy; s.dueMinutes = dueMinutes;
        s.closeRequiresResult = true; s.closeRequiresSecondReview = false;
        s.legacyRuleCode = null; s.legacySuperseded = false; s.enabled = true;
        return s;
    }

    public static List<AlertRuleSpec> all() {
        List<AlertRuleSpec> out = new ArrayList<>();
        for (AlertRuleSpec s : RULES.values()) out.add(s.copy());
        return out;
    }

    public static AlertRuleSpec get(String ruleCode) { return RULES.get(ruleCode); }

    public static AlertRuleSpec require(String ruleCode) {
        AlertRuleSpec s = RULES.get(ruleCode);
        if (s == null) throw new IllegalArgumentException("unknown market rule: " + ruleCode);
        return s;
    }

    public static int size() { return RULES.size(); }

    public static void validateEnabledRules(List<AlertRuleSpec> marketRows) {
        List<String> problems = new ArrayList<>();
        Map<String, AlertRuleSpec> seen = new LinkedHashMap<>();
        if (marketRows == null) marketRows = java.util.Collections.emptyList();
        for (AlertRuleSpec row : marketRows) {
            if (row == null || row.ruleCode == null) { problems.add("null rule row"); continue; }
            if (seen.put(row.ruleCode, row) != null) { problems.add(row.ruleCode + ": multiple enabled rows/versions in alert_rule"); continue; }
            AlertRuleSpec expected = RULES.get(row.ruleCode);
            if (expected == null) { problems.add(row.ruleCode + ": enabled MARKET_QUOTE rule not implemented by MarketRuleCatalog " + CATALOG_VERSION); continue; }
            if (!Objects.equals(expected.ruleVersion, row.ruleVersion)) problems.add(row.ruleCode + ": rule_version db=" + row.ruleVersion + " code=" + expected.ruleVersion);
            if (!Objects.equals(expected.family, row.family)) problems.add(row.ruleCode + ": family db=" + row.family + " code=" + expected.family);
            if (!Objects.equals(expected.severity, row.severity)) problems.add(row.ruleCode + ": severity db=" + row.severity + " code=" + expected.severity);
            if (!Objects.equals(expected.triggerType, row.triggerType)) problems.add(row.ruleCode + ": trigger_type db=" + row.triggerType + " code=" + expected.triggerType);
            if (!Objects.equals(expected.subjectType, row.subjectType)) problems.add(row.ruleCode + ": subject_type db=" + row.subjectType + " code=" + expected.subjectType);
            if (expected.dedupeWindowMinutes != row.dedupeWindowMinutes) problems.add(row.ruleCode + ": dedupe_window_minutes db=" + row.dedupeWindowMinutes + " code=" + expected.dedupeWindowMinutes);
            if (!Objects.equals(expected.reopenPolicy, row.reopenPolicy)) problems.add(row.ruleCode + ": reopen_policy db=" + row.reopenPolicy + " code=" + expected.reopenPolicy);
            if (expected.dueMinutes != row.dueMinutes) problems.add(row.ruleCode + ": due_minutes db=" + row.dueMinutes + " code=" + expected.dueMinutes);
            if (expected.closeRequiresResult != row.closeRequiresResult) problems.add(row.ruleCode + ": close_requires_result db=" + row.closeRequiresResult + " code=" + expected.closeRequiresResult);
            if (expected.closeRequiresSecondReview != row.closeRequiresSecondReview) problems.add(row.ruleCode + ": close_requires_second_review db=" + row.closeRequiresSecondReview + " code=" + expected.closeRequiresSecondReview);
            if (!RiskJson.jsonEquals(expected.paramsJson, row.paramsJson)) problems.add(row.ruleCode + ": params_json db=" + row.paramsJson + " code=" + expected.paramsJson);
            if (!RiskJson.jsonEquals(expected.windowJson, row.windowJson)) problems.add(row.ruleCode + ": window_json db=" + row.windowJson + " code=" + expected.windowJson);
        }
        for (AlertRuleSpec expected : RULES.values()) {
            if (!seen.containsKey(expected.ruleCode)) problems.add(expected.ruleCode + ": missing enabled MARKET_QUOTE rule row in alert_rule");
        }
        if (!problems.isEmpty()) throw new RuleCatalogMismatchException(String.join("; ", problems));
    }
}