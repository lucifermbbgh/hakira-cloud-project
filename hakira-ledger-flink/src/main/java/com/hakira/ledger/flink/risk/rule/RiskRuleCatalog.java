package com.hakira.ledger.flink.risk.rule;

import com.hakira.ledger.flink.risk.model.AlertRuleSpec;
import com.hakira.ledger.flink.risk.util.RiskJson;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * PHASE3-03 B1 规则目录 v1.0（12 条 MUST；与 file/phase41_realtime_alert.sql 的 alert_rule 种子逐字段一致）。
 * 已被引用的版本不可修改；变更走新 rule_version 行。
 */
public final class RiskRuleCatalog {
    public static final String CATALOG_VERSION = "v1.0";
    /** C1：B1 的四个 family；alert_rule 与 B2 MARKET_QUOTE 并存，loader 按此过滤。 */
    public static final java.util.Set<String> B1_FAMILIES = java.util.Collections.unmodifiableSet(
            new java.util.LinkedHashSet<>(java.util.Arrays.asList("AUDIT_STREAM", "TRADE_FLOW", "CASH_RISK", "FREQUENCY")));
    public static final List<String> HIGH_RISK_OPS =
            Collections.unmodifiableList(java.util.Arrays.asList("REVERSE_ENTRY", "VOID_ENTRY", "APPROVAL_CALLBACK"));

    private static final Map<String, AlertRuleSpec> RULES;

    static {
        Map<String, AlertRuleSpec> m = new LinkedHashMap<>();
        add(m, spec("STREAM-001", "1.0", "高危操作实时审计", "AUDIT_STREAM", "HIGH", "EVENT", "JOURNAL_ENTRY",
                "{\"operations\":[\"REVERSE_ENTRY\",\"VOID_ENTRY\",\"APPROVAL_CALLBACK\"]}", null,
                60, "REOPEN", 240, true, true, "STREAM-001"));
        add(m, spec("STREAM-002", "1.0", "非工作时间高危操作", "AUDIT_STREAM", "HIGH", "EVENT", "JOURNAL_ENTRY",
                "{\"operations\":[\"REVERSE_ENTRY\",\"VOID_ENTRY\",\"APPROVAL_CALLBACK\"],\"workStartHour\":6,\"workEndHour\":22}", null,
                60, "REOPEN", 240, true, true, "STREAM-002"));
        add(m, spec("BIG_AMOUNT", "1.0", "大额成交", "TRADE_FLOW", "MEDIUM", "EVENT", "TRADE_FILL",
                "{\"amountGte\":\"1000000\"}", null, 60, "ACCUMULATE", 1440, true, false, "BIG_AMOUNT"));
        add(m, spec("FILL_WITHOUT_VOUCHER", "1.0", "成交无凭证", "TRADE_FLOW", "HIGH", "GRACE_TIMER", "TRADE_FILL",
                "{\"graceMs\":120000}", null, 60, "REOPEN", 240, true, true, "FILL_WITHOUT_VOUCHER"));
        add(m, spec("NEGATIVE_CASH", "1.0", "账户现金为负", "CASH_RISK", "CRITICAL", "OBSERVATION", "TRADE_ACCOUNT",
                "{\"cashBelow\":\"0\"}", null, 60, "REOPEN", 30, true, true, "NEGATIVE_CASH"));
        add(m, spec("ORDER_FILL_CHAIN_INVALID", "1.0", "委托-成交链路不一致", "TRADE_FLOW", "HIGH", "OBSERVATION", "TRADE_FILL",
                "{\"amountTolerance\":\"0.01\"}", null, 60, "REOPEN", 240, true, true, null));
        add(m, spec("VOUCHER_BOOKING_MISMATCH", "1.0", "凭证金额与成交不一致", "TRADE_FLOW", "HIGH", "OBSERVATION", "JOURNAL_ENTRY",
                "{\"amountTolerance\":\"0.01\",\"visibilityGraceMs\":3000,\"visibilityRetryDelaysMs\":[2000,5000,10000]}", null,
                60, "REOPEN", 240, true, true, null));
        add(m, spec("DUPLICATE_FILL_EVENT", "1.0", "同一成交重复事件", "TRADE_FLOW", "HIGH", "WINDOW", "TRADE_FILL",
                "{\"threshold\":2}", "{\"kind\":\"TUMBLING\",\"window\":\"1d\",\"by\":\"tradeDate\",\"latenessMs\":300000}",
                1440, "REOPEN", 240, true, true, null));
        add(m, spec("MULTI_REVERSAL_5M", "1.0", "短期多次冲销", "FREQUENCY", "HIGH", "WINDOW", "JOURNAL_ENTRY",
                "{\"threshold\":2,\"operations\":[\"REVERSE_ENTRY\"]}", "{\"kind\":\"TUMBLING\",\"window\":\"5m\",\"latenessMs\":60000}",
                60, "REOPEN", 240, true, true, null));
        add(m, spec("HIGH_RISK_OPS_5M", "1.0", "高危操作频次异常", "FREQUENCY", "HIGH", "WINDOW", "OPERATOR",
                "{\"threshold\":5,\"operations\":[\"REVERSE_ENTRY\",\"VOID_ENTRY\",\"APPROVAL_CALLBACK\"]}",
                "{\"kind\":\"TUMBLING\",\"window\":\"5m\",\"latenessMs\":60000}", 60, "REOPEN", 240, true, true, null));
        add(m, spec("TRADE_BURST_1M", "1.0", "成交频次异常", "FREQUENCY", "MEDIUM", "WINDOW", "TRADE_ACCOUNT",
                "{\"threshold\":10}", "{\"kind\":\"TUMBLING\",\"window\":\"1m\",\"latenessMs\":60000}",
                60, "ACCUMULATE", 1440, true, false, null));
        add(m, spec("ACCOUNT_DAILY_AMOUNT", "1.0", "账户日累计成交额超限", "FREQUENCY", "MEDIUM", "WINDOW", "TRADE_ACCOUNT",
                "{\"amountGte\":\"5000000\"}", "{\"kind\":\"TUMBLING\",\"window\":\"1d\",\"by\":\"tradeDate\",\"latenessMs\":300000}",
                1440, "ACCUMULATE", 1440, true, false, null));
        RULES = Collections.unmodifiableMap(m);
    }

    private RiskRuleCatalog() {}

    private static void add(Map<String, AlertRuleSpec> m, AlertRuleSpec s) { m.put(s.ruleCode, s); }

    private static AlertRuleSpec spec(String code, String version, String name, String family, String severity,
                                      String trigger, String subjectType, String paramsJson, String windowJson,
                                      int dedupeMinutes, String reopenPolicy, int dueMinutes,
                                      boolean closeRequiresResult, boolean closeRequiresSecondReview, String legacyCode) {
        AlertRuleSpec s = new AlertRuleSpec();
        s.ruleCode = code;
        s.ruleVersion = version;
        s.ruleName = name;
        s.family = family;
        s.severity = severity;
        s.triggerType = trigger;
        s.subjectType = subjectType;
        s.paramsJson = paramsJson;
        s.windowJson = windowJson;
        s.dedupeWindowMinutes = dedupeMinutes;
        s.reopenPolicy = reopenPolicy;
        s.dueMinutes = dueMinutes;
        s.closeRequiresResult = closeRequiresResult;
        s.closeRequiresSecondReview = closeRequiresSecondReview;
        s.legacyRuleCode = legacyCode;
        s.legacySuperseded = false;
        s.enabled = true;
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
        if (s == null) throw new IllegalArgumentException("unknown rule: " + ruleCode);
        return s;
    }

    public static int size() { return RULES.size(); }

    public static boolean isHighRiskOperation(String operation) {
        return operation != null && HIGH_RISK_OPS.contains(operation);
    }

    /**
     * 启动时校验：DB 中 enabled=1 的规则必须与代码常量一一对应且字段一致；
     * 缺行、多行（未知 rule_code / 同 code 多版本）、字段不一致都抛 RuleCatalogMismatchException。
     */
    public static void validateEnabledRules(List<AlertRuleSpec> enabledRows) {
        List<String> problems = new ArrayList<>();
        Map<String, AlertRuleSpec> seen = new LinkedHashMap<>();
        if (enabledRows == null) enabledRows = Collections.emptyList();
        for (AlertRuleSpec row : enabledRows) {
            if (row == null || row.ruleCode == null) {
                problems.add("null rule row");
                continue;
            }
            AlertRuleSpec prev = seen.put(row.ruleCode, row);
            if (prev != null) {
                problems.add(row.ruleCode + ": multiple enabled rows/versions in alert_rule");
                continue;
            }
            AlertRuleSpec expected = RULES.get(row.ruleCode);
            if (expected == null) {
                problems.add(row.ruleCode + ": enabled rule is not implemented by RiskRuleCatalog " + CATALOG_VERSION);
                continue;
            }
            if (!Objects.equals(expected.ruleVersion, row.ruleVersion)) {
                problems.add(row.ruleCode + ": rule_version db=" + row.ruleVersion + " code=" + expected.ruleVersion);
            }
            cmp(problems, row.ruleCode, "severity", expected.severity, row.severity);
            cmp(problems, row.ruleCode, "trigger_type", expected.triggerType, row.triggerType);
            cmp(problems, row.ruleCode, "subject_type", expected.subjectType, row.subjectType);
            cmp(problems, row.ruleCode, "dedupe_window_minutes", String.valueOf(expected.dedupeWindowMinutes), String.valueOf(row.dedupeWindowMinutes));
            cmp(problems, row.ruleCode, "reopen_policy", expected.reopenPolicy, row.reopenPolicy);
            cmp(problems, row.ruleCode, "due_minutes", String.valueOf(expected.dueMinutes), String.valueOf(row.dueMinutes));
            cmp(problems, row.ruleCode, "close_requires_result", String.valueOf(expected.closeRequiresResult), String.valueOf(row.closeRequiresResult));
            cmp(problems, row.ruleCode, "close_requires_second_review", String.valueOf(expected.closeRequiresSecondReview), String.valueOf(row.closeRequiresSecondReview));
            if (!RiskJson.jsonEquals(expected.paramsJson, row.paramsJson)) {
                problems.add(row.ruleCode + ": params_json db=" + row.paramsJson + " code=" + expected.paramsJson);
            }
            if (!RiskJson.jsonEquals(expected.windowJson, row.windowJson)) {
                problems.add(row.ruleCode + ": window_json db=" + row.windowJson + " code=" + expected.windowJson);
            }
        }
        for (AlertRuleSpec expected : RULES.values()) {
            if (!seen.containsKey(expected.ruleCode)) {
                problems.add(expected.ruleCode + ": missing enabled rule row in alert_rule");
            }
        }
        if (!problems.isEmpty()) {
            throw new RuleCatalogMismatchException(String.join("; ", problems));
        }
    }

    private static void cmp(List<String> problems, String code, String field, String expected, String actual) {
        if (!Objects.equals(expected, actual)) {
            problems.add(code + ": " + field + " db=" + actual + " code=" + expected);
        }
    }
}