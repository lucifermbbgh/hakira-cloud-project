package com.hakira.ledger.flink.market.job;

import com.hakira.ledger.flink.risk.model.AlertRuleSpec;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** 读取 alert_rule 中 family='MARKET_QUOTE' 的启用行，供 MarketRuleCatalog 启动校验。 */
public final class MarketRuleCatalogLoader {
    private MarketRuleCatalogLoader() {}

    private static final String SQL = "SELECT rule_code, rule_version, rule_name, family, severity, trigger_type, subject_type, "
            + "params_json, window_json, dedupe_window_minutes, reopen_policy, due_minutes, close_requires_result, "
            + "close_requires_second_review, legacy_rule_code, legacy_superseded, enabled FROM alert_rule "
            + "WHERE enabled=1 AND family='MARKET_QUOTE'";

    public static List<AlertRuleSpec> loadEnabled(Connection c) throws SQLException {
        List<AlertRuleSpec> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement(SQL); ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                AlertRuleSpec s = new AlertRuleSpec();
                s.ruleCode = rs.getString(1);
                s.ruleVersion = rs.getString(2);
                s.ruleName = rs.getString(3);
                s.family = rs.getString(4);
                s.severity = rs.getString(5);
                s.triggerType = rs.getString(6);
                s.subjectType = rs.getString(7);
                s.paramsJson = rs.getString(8);
                s.windowJson = rs.getString(9);
                s.dedupeWindowMinutes = rs.getInt(10);
                s.reopenPolicy = rs.getString(11);
                s.dueMinutes = rs.getInt(12);
                s.closeRequiresResult = rs.getInt(13) != 0;
                s.closeRequiresSecondReview = rs.getInt(14) != 0;
                s.legacyRuleCode = rs.getString(15);
                s.legacySuperseded = rs.getInt(16) != 0;
                s.enabled = rs.getInt(17) != 0;
                out.add(s);
            }
        }
        return out;
    }
}
