package com.hakira.ledger.flink.market.rule;

import com.hakira.ledger.flink.risk.model.AlertRuleSpec;
import com.hakira.ledger.flink.risk.rule.RiskRuleCatalog;
import com.hakira.ledger.flink.risk.rule.RuleCatalogMismatchException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** B2 §2.9/§5.6：6 条 MARKET_QUOTE 规则常量、seed 期望值、缺/多/字段不一致校验。 */
class MarketRuleCatalogTest {

    @Test
    void catalogHasSixMarketRulesWithSeedContract() {
        assertEquals(6, MarketRuleCatalog.size());
        Set<String> codes = new HashSet<>();
        for (AlertRuleSpec s : MarketRuleCatalog.all()) {
            codes.add(s.ruleCode);
            assertEquals("1.0", s.ruleVersion);
            assertEquals("MARKET_QUOTE", s.family);
            assertEquals("EVENT", s.triggerType);
            assertTrue(s.enabled);
            assertEquals(null, s.windowJson);
            assertEquals(null, s.legacyRuleCode);
            assertFalse(s.legacySuperseded);
            assertTrue(s.closeRequiresResult);
            assertFalse(s.closeRequiresSecondReview);
        }
        assertEquals(Set.of("WATCH_PRICE_THRESHOLD", "QUOTE_DAILY_MOVE", "QUOTE_LIMIT_REACHED",
                "POSITION_COST_BREAK", "POSITION_STOP_LOSS", "POSITION_TAKE_PROFIT"), codes);

        AlertRuleSpec w = MarketRuleCatalog.require("WATCH_PRICE_THRESHOLD");
        assertEquals("MEDIUM", w.severity);
        assertEquals(240, w.dedupeWindowMinutes);
        assertEquals("REOPEN", w.reopenPolicy);
        assertEquals(1440, w.dueMinutes);
        assertEquals("SECURITY", w.subjectType);
        assertEquals("{\"thresholdSource\":\"WATCH_ITEM\",\"belowField\":\"alertBelowPrice\",\"aboveField\":\"alertAbovePrice\"}", w.paramsJson);

        AlertRuleSpec d = MarketRuleCatalog.require("QUOTE_DAILY_MOVE");
        assertEquals("5.0", d.decimalParam("changePctAbsGte").toPlainString());
        assertEquals(240, d.dedupeWindowMinutes);

        AlertRuleSpec lim = MarketRuleCatalog.require("QUOTE_LIMIT_REACHED");
        assertEquals("HIGH", lim.severity);
        assertEquals("0.0001", lim.decimalParam("priceEpsilon").toPlainString());
        assertEquals(240, lim.dueMinutes);

        AlertRuleSpec cost = MarketRuleCatalog.require("POSITION_COST_BREAK");
        assertEquals("POSITION", cost.subjectType);
        assertEquals(1440, cost.dedupeWindowMinutes);
        assertEquals(0, cost.intParam("requireQtyGt", -1));

        AlertRuleSpec stop = MarketRuleCatalog.require("POSITION_STOP_LOSS");
        assertEquals("HIGH", stop.severity);
        assertEquals("PORTFOLIO_EFFECTIVE_STOP_LOSS", stop.stringParam("thresholdSource"));
        assertEquals("EARLIEST_TRIGGER", stop.stringParam("mergePolicy"));
        assertEquals(240, stop.dueMinutes);

        AlertRuleSpec take = MarketRuleCatalog.require("POSITION_TAKE_PROFIT");
        assertEquals("MEDIUM", take.severity);
        assertEquals("PORTFOLIO_EFFECTIVE_TAKE_PROFIT", take.stringParam("thresholdSource"));
        assertEquals(1440, take.dueMinutes);
    }

    @Test
    void validateAcceptsExactSixRulesAndRejectsMissingUnknownAndMismatch() {
        MarketRuleCatalog.validateEnabledRules(MarketRuleCatalog.all());

        List<AlertRuleSpec> missing = new ArrayList<>(MarketRuleCatalog.all());
        missing.removeIf(r -> r.ruleCode.equals("QUOTE_LIMIT_REACHED"));
        assertThrows(RuleCatalogMismatchException.class, () -> MarketRuleCatalog.validateEnabledRules(missing));

        List<AlertRuleSpec> extra = new ArrayList<>(MarketRuleCatalog.all());
        AlertRuleSpec ex = MarketRuleCatalog.require("QUOTE_LIMIT_REACHED").copy();
        ex.ruleCode = "UNKNOWN_MARKET_RULE";
        extra.add(ex);
        RuleCatalogMismatchException e1 = assertThrows(RuleCatalogMismatchException.class,
                () -> MarketRuleCatalog.validateEnabledRules(extra));
        assertTrue(e1.getMessage().contains("UNKNOWN_MARKET_RULE"));

        List<AlertRuleSpec> bad = new ArrayList<>(MarketRuleCatalog.all());
        AlertRuleSpec target = bad.get(0);
        target.severity = "LOW";
        RuleCatalogMismatchException e2 = assertThrows(RuleCatalogMismatchException.class,
                () -> MarketRuleCatalog.validateEnabledRules(bad));
        assertTrue(e2.getMessage().contains("severity"));

        List<AlertRuleSpec> badParam = new ArrayList<>(MarketRuleCatalog.all());
        badParam.get(1).paramsJson = "{\"changePctAbsGte\":\"6.0\"}";
        assertThrows(RuleCatalogMismatchException.class, () -> MarketRuleCatalog.validateEnabledRules(badParam));

        List<AlertRuleSpec> badWindow = new ArrayList<>(MarketRuleCatalog.all());
        badWindow.get(2).windowJson = "{\"kind\":\"TUMBLING\"}";
        assertThrows(RuleCatalogMismatchException.class, () -> MarketRuleCatalog.validateEnabledRules(badWindow));
    }

    @Test
    void b1CatalogRemainsValidAndFamiliesDisjoint() {
        RiskRuleCatalog.validateEnabledRules(RiskRuleCatalog.all());
        assertEquals(12, RiskRuleCatalog.size());
        assertTrue(RiskRuleCatalog.B1_FAMILIES.contains("TRADE_FLOW"));
        assertTrue(RiskRuleCatalog.B1_FAMILIES.contains("AUDIT_STREAM"));
        assertTrue(RiskRuleCatalog.B1_FAMILIES.contains("CASH_RISK"));
        assertTrue(RiskRuleCatalog.B1_FAMILIES.contains("FREQUENCY"));
        assertFalse(RiskRuleCatalog.B1_FAMILIES.contains("MARKET_QUOTE"));
        // C1 模拟：混合 18 行后按 family 过滤 B1 的 12 行 → B1 校验仍通过；不按 family 过滤 → 多出规则报 mismatch
        List<AlertRuleSpec> mixed = new ArrayList<>(RiskRuleCatalog.all());
        mixed.addAll(MarketRuleCatalog.all());
        List<AlertRuleSpec> b1Only = new ArrayList<>();
        for (AlertRuleSpec s : mixed) if (RiskRuleCatalog.B1_FAMILIES.contains(s.family)) b1Only.add(s);
        assertEquals(12, b1Only.size());
        RiskRuleCatalog.validateEnabledRules(b1Only);
        assertThrows(RuleCatalogMismatchException.class, () -> RiskRuleCatalog.validateEnabledRules(mixed));
        assertNotNull(MarketRuleCatalog.get("POSITION_STOP_LOSS"));
    }
    @Test
    void catalogMatchesPhase42SeedRowsFieldByField() throws Exception {
        java.nio.file.Path path = null;
        for (java.nio.file.Path c : new java.nio.file.Path[]{
                java.nio.file.Path.of("..", "file", "phase42_market_watch_announcement.sql"),
                java.nio.file.Path.of("file", "phase42_market_watch_announcement.sql")}) {
            if (java.nio.file.Files.isRegularFile(c)) { path = c; break; }
        }
        org.junit.jupiter.api.Assumptions.assumeTrue(path != null, "phase42 SQL not present");
        String sql = java.nio.file.Files.readString(path);
        int ins = sql.indexOf("INSERT IGNORE INTO alert_rule");
        java.util.List<AlertRuleSpec> rows = new java.util.ArrayList<>();
        String rest = sql.substring(sql.indexOf("VALUES", ins) + 6);
        int i = 0;
        while (i < rest.length()) {
            int open = rest.indexOf('(', i);
            if (open < 0) break;
            java.util.List<String> f = new java.util.ArrayList<>();
            StringBuilder cur = new StringBuilder();
            boolean inStr = false, closed = false;
            int j = open + 1;
            for (; j < rest.length(); j++) {
                char ch = rest.charAt(j);
                if (inStr) {
                    if (ch == '\'') { if (j + 1 < rest.length() && rest.charAt(j + 1) == '\'') { cur.append('\''); j++; } else inStr = false; }
                    else cur.append(ch);
                } else if (ch == '\'') inStr = true;
                else if (ch == ',') { f.add(cur.toString().trim()); cur.setLength(0); }
                else if (ch == ')') { f.add(cur.toString().trim()); closed = true; break; }
                else cur.append(ch);
            }
            i = j + 1;
            if (!closed) break;
            if (f.size() >= 17) {
                AlertRuleSpec s = new AlertRuleSpec();
                s.ruleCode = f.get(0); s.ruleVersion = f.get(1); s.ruleName = f.get(2); s.family = f.get(3);
                s.severity = f.get(4); s.triggerType = f.get(5); s.subjectType = f.get(6);
                s.paramsJson = "NULL".equals(f.get(7)) ? null : f.get(7);
                s.windowJson = "NULL".equals(f.get(8)) ? null : f.get(8);
                s.dedupeWindowMinutes = Integer.parseInt(f.get(9));
                s.reopenPolicy = f.get(10); s.dueMinutes = Integer.parseInt(f.get(11));
                s.closeRequiresResult = "1".equals(f.get(12)); s.closeRequiresSecondReview = "1".equals(f.get(13));
                s.legacyRuleCode = "NULL".equals(f.get(14)) ? null : f.get(14);
                s.legacySuperseded = "1".equals(f.get(15)); s.enabled = "1".equals(f.get(16));
                if ("MARKET_QUOTE".equals(s.family)) rows.add(s);
            }
            int semi = rest.indexOf(';', i), comma = rest.indexOf(',', i);
            if (semi >= 0 && (comma < 0 || semi < comma)) break;
        }
        assertEquals(6, rows.size(), "phase42 alert_rule MARKET_QUOTE seed should have 6 rows");
        for (AlertRuleSpec row : rows) {
            AlertRuleSpec spec = MarketRuleCatalog.get(row.ruleCode);
            assertNotNull(spec);
            assertEquals(spec.ruleName, row.ruleName);
            assertEquals(spec.legacyRuleCode, row.legacyRuleCode);
            assertFalse(row.legacySuperseded);
            assertTrue(row.enabled);
        }
        MarketRuleCatalog.validateEnabledRules(rows);
    }
}
