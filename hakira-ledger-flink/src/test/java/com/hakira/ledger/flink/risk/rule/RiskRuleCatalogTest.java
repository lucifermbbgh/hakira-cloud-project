package com.hakira.ledger.flink.risk.rule;

import com.hakira.ledger.flink.risk.model.AlertRuleSpec;
import com.hakira.ledger.flink.risk.model.WindowSpec;
import com.hakira.ledger.flink.testsupport.SchemaSql;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PHASE3-03 B1: 12 条规则常量与 phase41 alert_rule 种子逐字段一致 + RULE_CATALOG_MISMATCH 判定。 */
class RiskRuleCatalogTest {

    @Test
    void catalogHasTwelveMustRulesWithExpectedContract() {
        assertEquals(12, RiskRuleCatalog.size());
        assertTrue(RiskRuleCatalog.CATALOG_VERSION.equals("v1.0"));
        AlertRuleSpec big = RiskRuleCatalog.require("BIG_AMOUNT");
        assertEquals("MEDIUM", big.severity);
        assertEquals("EVENT", big.triggerType);
        assertEquals("ACCUMULATE", big.reopenPolicy);
        assertEquals(1440, big.dueMinutes);
        assertFalse(big.closeRequiresSecondReview);
        assertEquals("1.0", big.ruleVersion);
        assertEquals("1000000", big.decimalParam("amountGte").toPlainString());

        AlertRuleSpec negative = RiskRuleCatalog.require("NEGATIVE_CASH");
        assertEquals("CRITICAL", negative.severity);
        assertEquals(30, negative.dueMinutes);
        assertTrue(negative.closeRequiresSecondReview);

        AlertRuleSpec voucher = RiskRuleCatalog.require("VOUCHER_BOOKING_MISMATCH");
        assertEquals("OBSERVATION", voucher.triggerType);
        assertEquals(3000L, voucher.longParam("visibilityGraceMs", 0));
        assertEquals(List.of(2000L, 5000L, 10000L), voucher.longListParam("visibilityRetryDelaysMs"));

        WindowSpec dup = RiskRuleCatalog.require("DUPLICATE_FILL_EVENT").windowSpec();
        assertTrue(dup.byTradeDate);
        assertEquals(86_400_000L, dup.windowMs);
        assertEquals(300_000L, dup.latenessMs);
        assertEquals(60_000L, RiskRuleCatalog.require("TRADE_BURST_1M").windowSpec().windowMs);
        assertEquals(60_000L, RiskRuleCatalog.require("MULTI_REVERSAL_5M").windowSpec().latenessMs);
        assertEquals(1440, RiskRuleCatalog.require("DUPLICATE_FILL_EVENT").dedupeWindowMinutes);

        List<String> highRisk = RiskRuleCatalog.HIGH_RISK_OPS;
        assertTrue(highRisk.contains("REVERSE_ENTRY"));
        assertTrue(highRisk.contains("VOID_ENTRY"));
        assertTrue(highRisk.contains("APPROVAL_CALLBACK"));
        assertFalse(RiskRuleCatalog.isHighRiskOperation("POST_ENTRY"));
        assertFalse(RiskRuleCatalog.isHighRiskOperation(null));
    }

    @Test
    void catalogMatchesPhase41SeedRowsFieldByField() {
        String sql = SchemaSql.realtimeAlert();
        List<AlertRuleSpec> seed = parseSeed(sql);
        assertEquals(12, seed.size(), "phase41 alert_rule seed should contain 12 rows");
        for (AlertRuleSpec row : seed) {
            AlertRuleSpec spec = RiskRuleCatalog.get(row.ruleCode);
            assertNotNull(spec, "unknown seed rule " + row.ruleCode);
            assertEquals(spec.ruleVersion, row.ruleVersion);
            assertEquals(spec.ruleName, row.ruleName);
            assertEquals(spec.family, row.family);
            assertEquals(spec.legacyRuleCode, row.legacyRuleCode);
            assertEquals(spec.legacySuperseded, row.legacySuperseded, "seed legacy_superseded must be 0");
            assertEquals(spec.enabled, row.enabled);
        }
        RiskRuleCatalog.validateEnabledRules(seed); // severity/trigger/subject/params/window/dedupe/reopen/due/review/result
    }

    @Test
    void validateAcceptsExactEnabledCatalog() {
        RiskRuleCatalog.validateEnabledRules(new ArrayList<>(RiskRuleCatalog.all()));
    }

    @Test
    void validateRejectsMissingRule() {
        List<AlertRuleSpec> rows = new ArrayList<>(RiskRuleCatalog.all());
        rows.removeIf(r -> r.ruleCode.equals("TRADE_BURST_1M"));
        RuleCatalogMismatchException ex = assertThrows(RuleCatalogMismatchException.class,
                () -> RiskRuleCatalog.validateEnabledRules(rows));
        assertTrue(ex.getMessage().contains("TRADE_BURST_1M: missing enabled rule row"));
    }

    @Test
    void validateRejectsUnknownEnabledRuleAndMultipleVersions() {
        List<AlertRuleSpec> rows = new ArrayList<>(RiskRuleCatalog.all());
        AlertRuleSpec extra = RiskRuleCatalog.require("BIG_AMOUNT").copy();
        extra.ruleCode = "CROSS_PERIOD";
        rows.add(extra);
        RuleCatalogMismatchException ex = assertThrows(RuleCatalogMismatchException.class,
                () -> RiskRuleCatalog.validateEnabledRules(rows));
        assertTrue(ex.getMessage().contains("CROSS_PERIOD: enabled rule is not implemented"));

        List<AlertRuleSpec> dup = new ArrayList<>(RiskRuleCatalog.all());
        AlertRuleSpec second = RiskRuleCatalog.require("STREAM-001").copy();
        second.ruleVersion = "1.1";
        dup.add(second);
        RuleCatalogMismatchException ex2 = assertThrows(RuleCatalogMismatchException.class,
                () -> RiskRuleCatalog.validateEnabledRules(dup));
        assertTrue(ex2.getMessage().contains("STREAM-001") && ex2.getMessage().contains("multiple enabled"));
    }

    @Test
    void validateRejectsEveryMismatchedField() {
        assertMismatch(r -> r.severity = "LOW", "severity");
        assertMismatch(r -> r.triggerType = "OBSERVATION", "trigger_type");
        assertMismatch(r -> r.subjectType = "OPERATOR", "subject_type");
        assertMismatch(r -> r.paramsJson = "{\"amountGte\":\"2000000\"}", "params_json");
        assertMismatch(r -> r.windowJson = "{\"kind\":\"TUMBLING\",\"window\":\"5m\",\"latenessMs\":60000}", "window_json");
        assertMismatch(r -> r.dedupeWindowMinutes = 30, "dedupe_window_minutes");
        assertMismatch(r -> r.reopenPolicy = "REOPEN", "reopen_policy");
        assertMismatch(r -> r.dueMinutes = 60, "due_minutes");
        assertMismatch(r -> r.closeRequiresSecondReview = true, "close_requires_second_review");
        assertMismatch(r -> r.closeRequiresResult = false, "close_requires_result");
        assertMismatch(r -> r.ruleVersion = "1.1", "rule_version");
    }

    private void assertMismatch(java.util.function.Consumer<AlertRuleSpec> mutate, String token) {
        List<AlertRuleSpec> rows = new ArrayList<>(RiskRuleCatalog.all());
        AlertRuleSpec target = rows.stream().filter(r -> r.ruleCode.equals("BIG_AMOUNT")).findFirst().orElseThrow();
        mutate.accept(target);
        RuleCatalogMismatchException ex = assertThrows(RuleCatalogMismatchException.class,
                () -> RiskRuleCatalog.validateEnabledRules(rows));
        assertTrue(ex.getMessage().contains(token), "message should mention " + token + " but was: " + ex.getMessage());
        assertTrue(ex.getMessage().contains("BIG_AMOUNT"));
    }

    @Test
    void validateIgnoresJsonWhitespaceAndKeyOrder() {
        List<AlertRuleSpec> rows = new ArrayList<>(RiskRuleCatalog.all());
        AlertRuleSpec voucher = rows.stream().filter(r -> r.ruleCode.equals("VOUCHER_BOOKING_MISMATCH")).findFirst().orElseThrow();
        voucher.paramsJson = "{ \"visibilityRetryDelaysMs\": [2000, 5000, 10000], \"visibilityGraceMs\": 3000, \"amountTolerance\": \"0.01\" }";
        RiskRuleCatalog.validateEnabledRules(rows);
    }

    /** 解析 phase41 INSERT IGNORE INTO alert_rule ... VALUES 中的 12 个元组（仅测试用，不连 DB）。 */
    private static List<AlertRuleSpec> parseSeed(String sql) {
        int ins = sql.indexOf("INSERT IGNORE INTO alert_rule");
        assertTrue(ins >= 0, "phase41 seed INSERT not found");
        int values = sql.indexOf("VALUES", ins);
        String rest = sql.substring(values + 6);
        List<AlertRuleSpec> out = new ArrayList<>();
        int i = 0;
        while (i < rest.length()) {
            int open = rest.indexOf('(', i);
            if (open < 0) break;
            List<String> fields = new ArrayList<>();
            StringBuilder cur = new StringBuilder();
            boolean inStr = false;
            int j = open + 1;
            boolean closed = false;
            for (; j < rest.length(); j++) {
                char ch = rest.charAt(j);
                if (inStr) {
                    if (ch == '\'') {
                        if (j + 1 < rest.length() && rest.charAt(j + 1) == '\'') {
                            cur.append('\'');
                            j++;
                        } else {
                            inStr = false;
                        }
                    } else {
                        cur.append(ch);
                    }
                } else if (ch == '\'') {
                    inStr = true;
                } else if (ch == ',') {
                    fields.add(cur.toString().trim());
                    cur.setLength(0);
                } else if (ch == ')') {
                    fields.add(cur.toString().trim());
                    closed = true;
                    break;
                } else {
                    cur.append(ch);
                }
            }
            i = j + 1;
            if (!closed) break;
            if (fields.size() < 17) continue; // 18 columns incl. effective_from
            AlertRuleSpec s = new AlertRuleSpec();
            s.ruleCode = fields.get(0);
            s.ruleVersion = fields.get(1);
            s.ruleName = fields.get(2);
            s.family = fields.get(3);
            s.severity = fields.get(4);
            s.triggerType = fields.get(5);
            s.subjectType = fields.get(6);
            s.paramsJson = "NULL".equals(fields.get(7)) ? null : fields.get(7);
            s.windowJson = "NULL".equals(fields.get(8)) ? null : fields.get(8);
            s.dedupeWindowMinutes = Integer.parseInt(fields.get(9));
            s.reopenPolicy = fields.get(10);
            s.dueMinutes = Integer.parseInt(fields.get(11));
            s.closeRequiresResult = "1".equals(fields.get(12));
            s.closeRequiresSecondReview = "1".equals(fields.get(13));
            s.legacyRuleCode = "NULL".equals(fields.get(14)) ? null : fields.get(14);
            s.legacySuperseded = "1".equals(fields.get(15));
            s.enabled = "1".equals(fields.get(16));
            out.add(s);
            int semi = rest.indexOf(';', i);
            int comma = rest.indexOf(',', i);
            if (semi >= 0 && (comma < 0 || semi < comma)) break;
        }
        return out;
    }
}
