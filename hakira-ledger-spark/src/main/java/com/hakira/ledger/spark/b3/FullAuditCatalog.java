package com.hakira.ledger.spark.b3;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** B3 全量审计固定 8 条目录（v1.1）：3 条 RECONCILE_ONLY + 5 条 DAILY_ANOMALY；不读 audit_rule.enabled。 */
public final class FullAuditCatalog {
    private FullAuditCatalog() {}

    public static final String DAILY_ANOMALY = "DAILY_ANOMALY";
    public static final String RECONCILE_ONLY = "RECONCILE_ONLY";

    public record Rule(String ruleCode, String ruleVersion, String ruleName, String severity,
                       String deliveryClass, String subjectType) {}

    public static final List<Rule> RULES = List.of(
            new Rule("BIG_AMOUNT", "1.0", "大额成交", "MEDIUM", RECONCILE_ONLY, "TRADE_FILL"),
            new Rule("FILL_WITHOUT_VOUCHER", "1.0", "成交无凭证", "HIGH", RECONCILE_ONLY, "TRADE_FILL"),
            new Rule("NEGATIVE_CASH", "1.0", "账户现金为负", "CRITICAL", RECONCILE_ONLY, "TRADE_ACCOUNT"),
            new Rule("VOUCHER_WITHOUT_FILL", "1.0", "凭证无成交", "HIGH", DAILY_ANOMALY, "TRADE_VOUCHER_LINK"),
            new Rule("CROSS_PERIOD", "1.0", "成交与凭证跨期", "MEDIUM", DAILY_ANOMALY, "TRADE_FILL"),
            new Rule("DUPLICATE_VOUCHER", "1.0", "凭证号重复", "HIGH", DAILY_ANOMALY, "JOURNAL_ENTRY"),
            new Rule("COST_MISMATCH", "1.0", "持仓成本与账簿不符", "HIGH", DAILY_ANOMALY, "GLOBAL"),
            new Rule("CASH_MISMATCH", "2.0", "账户现金与账簿不符", "HIGH", DAILY_ANOMALY, "TRADE_ACCOUNT")
    );

    private static final Map<String, Rule> BY_CODE = new LinkedHashMap<>();
    static { for (Rule r : RULES) BY_CODE.put(r.ruleCode(), r); }

    public static Rule get(String ruleCode) {
        Rule r = BY_CODE.get(ruleCode);
        if (r == null) throw new IllegalArgumentException("unknown audit rule: " + ruleCode);
        return r;
    }

    public static int orderOf(String ruleCode) {
        for (int i = 0; i < RULES.size(); i++) if (RULES.get(i).ruleCode().equals(ruleCode)) return i;
        return 999;
    }
}
