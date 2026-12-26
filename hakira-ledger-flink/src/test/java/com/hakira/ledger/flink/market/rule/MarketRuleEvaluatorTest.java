package com.hakira.ledger.flink.market.rule;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.market.MarketTestSupport;
import com.hakira.ledger.flink.market.model.PositionFact;
import com.hakira.ledger.flink.market.model.QuoteData;
import com.hakira.ledger.flink.market.model.QuoteFacts;
import com.hakira.ledger.flink.market.model.ScopeFacts;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.util.RiskJson;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** §5 六条 MARKET_QUOTE 规则：阈值边界、来源覆盖、持仓成本/止损/止盈、skip 条件、observed.threshold、occurrenceKey 桶。 */
class MarketRuleEvaluatorTest {

    private static AlertHit onlyHit(MarketRuleEvaluator.EvalResult r, String rule) {
        return r.hits.stream().filter(h -> h.ruleCode.equals(rule)).findFirst().orElse(null);
    }

    @Test
    void watchPriceThresholdBoundariesAndExpectedContract() {
        QuoteData q = MarketTestSupport.quote("9.80", "0", "11.00", "9.00");
        ScopeFacts s = MarketTestSupport.scope();
        s.manual = true;
        s.manualBelowPrice = new BigDecimal("9.80");
        s.manualAbovePrice = new BigDecimal("10.20");
        MarketRuleEvaluator.EvalResult r = MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, s, null, null));
        AlertHit h = onlyHit(r, "WATCH_PRICE_THRESHOLD");
        assertNotNull(h, "price == below must hit");
        assertEquals("SECURITY", h.subjectType);
        assertEquals("600000", h.subjectId);
        assertNull(h.accountId);
        assertEquals("MEDIUM", h.severity);
        assertEquals(MarketBucketKey.occurrenceKey("WATCH_PRICE_THRESHOLD", "1.0", "600000",
                MarketBucketKey.bucket(MarketTestSupport.epoch(), 240).startEpochSec), h.occurrenceKey);
        assertEquals("2026-12-28 08:00:00.000", h.windowStart);
        assertEquals("2026-12-28 12:00:00.000", h.windowEnd);
        assertEquals("2026-12-28 10:30:00.000", h.occurredAt);
        assertEquals(List.of("EVT-Q-1"), h.sourceEventIds);
        Map<String, Object> expected = RiskJson.parseData(h.expectedJson);
        assertEquals("9.8000", expected.get("alertBelowPrice"));
        assertEquals("10.2000", expected.get("alertAbovePrice"));
        assertEquals("price<=alertBelowPrice", expected.get("comparator"));
        Map<String, Object> actual = RiskJson.parseData(h.actualJson);
        assertEquals("9.8000", actual.get("price"));
        assertEquals("BELOW", actual.get("hitSide"));
        Map<String, Object> obs = RiskJson.parseData(h.observedJson);
        assertEquals("MARKET_QUOTE", obs.get("domain"));
        assertEquals("WATCH_PRICE_THRESHOLD", obs.get("ruleCode"));
        Map<String, Object> thr = (Map<String, Object>) obs.get("threshold");
        assertEquals("BELOW", thr.get("hitSide"));
        assertEquals(true, thr.get("belowHit"));
        assertEquals(false, thr.get("aboveHit"));
        Map<String, Object> sc = (Map<String, Object>) obs.get("scope");
        assertEquals(Boolean.TRUE, sc.get("manual"), "scope.manual must stay boolean");
        Map<String, Object> mth = (Map<String, Object>) sc.get("manualThresholds");
        assertEquals("9.8000", mth.get("alertBelowPrice"));
        assertEquals("10.2000", mth.get("alertAbovePrice"));
        assertTrue(sc.containsKey("inScope") && sc.containsKey("holding") && sc.containsKey("holdingAccounts"));

        q.price = new BigDecimal("9.81");
        assertNull(onlyHit(MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, s, null, null)), "WATCH_PRICE_THRESHOLD"));

        q.price = new BigDecimal("10.20");
        AlertHit h2 = onlyHit(MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, s, null, null)), "WATCH_PRICE_THRESHOLD");
        assertNotNull(h2, "price == above must hit");
        assertEquals("ABOVE", RiskJson.parseData(h2.actualJson).get("hitSide"));
        assertEquals("price>=alertAbovePrice", RiskJson.parseData(h2.expectedJson).get("comparator"));

        // 无手工阈值：不命中也不 skip
        ScopeFacts plain = MarketTestSupport.scope();
        MarketRuleEvaluator.EvalResult none = MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, plain, null, null));
        assertNull(onlyHit(none, "WATCH_PRICE_THRESHOLD"));
        assertTrue(none.skips.stream().noneMatch(sk -> sk.ruleCode.equals("WATCH_PRICE_THRESHOLD")));
    }

    @Test
    void dailyMoveDefaultAndWatchOverrideThresholds() {
        QuoteData q = MarketTestSupport.quote("10.50", "5.0", "11.00", "9.00");
        MarketRuleEvaluator.EvalResult r = MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, MarketTestSupport.scope(), null, null));
        AlertHit h = onlyHit(r, "QUOTE_DAILY_MOVE");
        assertNotNull(h, "abs(changePct)==5.0 hits");
        Map<String, Object> expected = RiskJson.parseData(h.expectedJson);
        assertEquals("5.0", expected.get("changePctAbsGte"));
        assertEquals("RULE_DEFAULT", expected.get("source"));
        assertEquals(">=", expected.get("comparator"));
        assertEquals("UP", RiskJson.parseData(h.actualJson).get("direction"));
        Map<String, Object> dsc = (Map<String, Object>) RiskJson.parseData(h.observedJson).get("scope");
        assertEquals(Boolean.FALSE, dsc.get("manual"));
        assertNull(dsc.get("manualThresholds"), "manual=false -> manualThresholds=null per design scopeAtEval example");

        q.changePct = new BigDecimal("4.9999");
        assertNull(onlyHit(MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, MarketTestSupport.scope(), null, null)), "QUOTE_DAILY_MOVE"));

        q.changePct = new BigDecimal("-5.0");
        AlertHit down = onlyHit(MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, MarketTestSupport.scope(), null, null)), "QUOTE_DAILY_MOVE");
        assertNotNull(down);
        assertEquals("DOWN", RiskJson.parseData(down.actualJson).get("direction"));

        ScopeFacts manual = MarketTestSupport.scope();
        manual.manual = true; manual.manualChangePctAbs = new BigDecimal("3.5");
        q.changePct = new BigDecimal("3.5");
        AlertHit over = onlyHit(MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, manual, null, null)), "QUOTE_DAILY_MOVE");
        assertNotNull(over);
        Map<String, Object> exp2 = RiskJson.parseData(over.expectedJson);
        assertEquals("3.5", exp2.get("changePctAbsGte"));
        assertEquals("WATCH_ITEM", exp2.get("source"));
        assertEquals("3.5000", ((Map<?, ?>) RiskJson.parseData(over.observedJson).get("threshold")).get("watchItemChangePctAbs"));

        q.changePct = null;
        MarketRuleEvaluator.EvalResult skip = MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, MarketTestSupport.scope(), null, null));
        assertTrue(skip.skips.stream().anyMatch(sk -> sk.ruleCode.equals("QUOTE_DAILY_MOVE") && sk.reasonCode.equals("QUOTE_CHANGE_PCT_MISSING")));
    }

    @Test
    void limitReachedWithEpsilonAndUnknownSkip() {
        QuoteData q = MarketTestSupport.quote("10.9999", "0", "11.0000", "9.0000");
        AlertHit h = onlyHit(MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, MarketTestSupport.scope(), null, null)), "QUOTE_LIMIT_REACHED");
        assertNotNull(h, "price >= limitUp - epsilon hits");
        assertEquals("HIGH", h.severity);
        assertEquals("LIMIT_UP", RiskJson.parseData(h.actualJson).get("hit"));
        assertEquals("0.0001", RiskJson.parseData(h.expectedJson).get("priceEpsilon"));

        q.price = new BigDecimal("10.9998");
        assertNull(onlyHit(MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, MarketTestSupport.scope(), null, null)), "QUOTE_LIMIT_REACHED"));
        q.price = new BigDecimal("9.0001");
        AlertHit dn = onlyHit(MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, MarketTestSupport.scope(), null, null)), "QUOTE_LIMIT_REACHED");
        assertNotNull(dn);
        assertEquals("LIMIT_DOWN", RiskJson.parseData(dn.actualJson).get("hit"));

        AssertBothUp: {
            q.price = new BigDecimal("11.0000");
            q.limitDown = new BigDecimal("11.0000"); // abnormal: both hold -> LIMIT_UP
            AlertHit both = onlyHit(MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, MarketTestSupport.scope(), null, null)), "QUOTE_LIMIT_REACHED");
            assertNotNull(both);
            assertEquals("LIMIT_UP", RiskJson.parseData(both.actualJson).get("hit"));
            break AssertBothUp;
        }

        q.limitUp = null; q.limitDown = null;
        MarketRuleEvaluator.EvalResult sk = MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, MarketTestSupport.scope(), null, null));
        assertTrue(sk.skips.stream().anyMatch(x -> x.ruleCode.equals("QUOTE_LIMIT_REACHED") && x.reasonCode.equals("QUOTE_LIMIT_UNKNOWN")));
    }

    @Test
    void nullPriceProducesSixPriceMissingSkipsAndNoHits() {
        QuoteData q = MarketTestSupport.quote(null, "0", "11.00", "9.00");
        MarketRuleEvaluator.EvalResult r = MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, MarketTestSupport.scope(), null, null));
        assertTrue(r.hits.isEmpty());
        assertEquals(6, r.skips.size());
        assertTrue(r.skips.stream().allMatch(s -> s.reasonCode.equals("QUOTE_PRICE_MISSING")));
    }

    @Test
    void outOfScopeFactsProduceNothing() {
        QuoteData q = MarketTestSupport.quote("9.00", "-10.0", "11.00", "9.00");
        ScopeFacts s = MarketTestSupport.scope();
        s.inScope = false;
        MarketRuleEvaluator.EvalResult r = MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, s, null, null));
        assertTrue(r.hits.isEmpty());
        assertTrue(r.skips.isEmpty());
    }

    private Map<String, QuoteFacts.AccountThresholds> stopThresholds(String pct) {
        Map<String, QuoteFacts.AccountThresholds> th = new LinkedHashMap<>();
        QuoteFacts.AccountThresholds at = new QuoteFacts.AccountThresholds();
        at.stopLoss = PositionThresholdResolver.resolveStopLoss(List.of(
                MarketTestSupport.row("PF-PAPER", pct, "0.20", pct, null, true),
                MarketTestSupport.row("PF-002", "-0.08", "0.15", null, null, false)));
        th.put("ACC-1", at);
        return th;
    }

    @Test
    void positionCostBreakHitAndImpactFormula() {
        QuoteData q = MarketTestSupport.quote("9.90", "-6.4", "11.00", "9.00");
        List<PositionFact> ps = List.of(MarketTestSupport.position("ACC-1", "600000", "600", "10.58"));
        MarketRuleEvaluator.EvalResult r = MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, MarketTestSupport.scope(), ps, null));
        AlertHit h = onlyHit(r, "POSITION_COST_BREAK");
        assertNotNull(h);
        assertEquals("POSITION", h.subjectType);
        assertEquals("ACC-1:600000", h.subjectId);
        assertEquals("ACC-1", h.accountId);
        assertEquals("600000", h.code);
        assertEquals("MEDIUM", h.severity);
        Map<String, Object> expected = RiskJson.parseData(h.expectedJson);
        assertEquals("10.580000", expected.get("costPrice"));
        assertEquals("price<costPrice", expected.get("comparator"));
        Map<String, Object> actual = RiskJson.parseData(h.actualJson);
        assertEquals("9.9000", actual.get("price"));
        assertEquals("-408.00", actual.get("unrealizedPnlAmount"));
        assertEquals("-0.06427", actual.get("unrealizedPnlPct"), "ratio 口径（非百分数）");
        Map<String, Object> impact = RiskJson.parseData(h.actualImpactJson);
        assertEquals("UNREALIZED_PNL_ESTIMATE", impact.get("type"));
        assertEquals("-408.00", impact.get("amount"));
        assertEquals("(price-costPrice)*qtyTotal", impact.get("formula"));
        assertEquals("按快照价估算的浮动盈亏（未计费用，非已实现）", impact.get("description"));
        Map<String, Object> psc = (Map<String, Object>) RiskJson.parseData(h.observedJson).get("scope");
        assertEquals(Boolean.FALSE, psc.get("manual"));
        assertNull(psc.get("manualThresholds"));
        assertEquals(true, impact.get("estimated"));
        Map<String, Object> obs = RiskJson.parseData(h.observedJson);
        assertEquals(1, ((List<?>) obs.get("positions")).size());
        assertEquals("10.580000", ((Map<?, ?>) ((List<?>) obs.get("positions")).get(0)).get("costPrice"));

        q.price = new BigDecimal("10.58");
        assertNull(onlyHit(MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, MarketTestSupport.scope(), ps, null)), "POSITION_COST_BREAK"));
        q.price = new BigDecimal("10.59");
        assertNull(onlyHit(MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, MarketTestSupport.scope(), ps, null)), "POSITION_COST_BREAK"));
    }

    @Test
    void stopLossUsesResolvedEffectiveThresholdAndEmitsCandidates() {
        QuoteData q = MarketTestSupport.quote("9.94", "-6.4", "11.00", "9.00");
        List<PositionFact> ps = List.of(MarketTestSupport.position("ACC-1", "600000", "600", "10.58"));
        Map<String, QuoteFacts.AccountThresholds> th = stopThresholds("-0.06");
        MarketRuleEvaluator.EvalResult r = MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, MarketTestSupport.scope(), ps, th));
        AlertHit h = onlyHit(r, "POSITION_STOP_LOSS");
        assertNotNull(h, "price 9.94 <= 10.58*(1-0.06)=9.9452");
        assertEquals("HIGH", h.severity);
        Map<String, Object> expected = RiskJson.parseData(h.expectedJson);
        assertEquals("-0.0600", expected.get("effectiveStopLossPct"));
        assertEquals("9.9452", expected.get("thresholdPrice"));
        assertEquals("PF-PAPER", expected.get("selectedPortfolioId"));
        assertEquals("EARLIEST_TRIGGER", expected.get("mergePolicy"));
        assertEquals("price<=thresholdPrice", expected.get("comparator"));
        Map<String, Object> thr = (Map<String, Object>) RiskJson.parseData(h.observedJson).get("threshold");
        assertEquals(2, ((List<?>) thr.get("candidates")).size());
        assertEquals("-0.0800", ((Map<?, ?>) ((List<?>) thr.get("candidates")).get(0)).get("pct"));
        assertEquals("DEFAULT", ((Map<?, ?>) ((List<?>) thr.get("candidates")).get(0)).get("source"));

        q.price = new BigDecimal("9.9453");
        assertNull(onlyHit(MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, MarketTestSupport.scope(), ps, th)), "POSITION_STOP_LOSS"));
        q.price = new BigDecimal("9.9452");
        assertNotNull(onlyHit(MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, MarketTestSupport.scope(), ps, th)), "POSITION_STOP_LOSS"));
    }

    @Test
    void takeProfitUsesSmallestPositivePct() {
        QuoteData q = MarketTestSupport.quote("11.64", "10.0", "12.50", "9.00");
        List<PositionFact> ps = List.of(MarketTestSupport.position("ACC-1", "600000", "600", "10.58"));
        Map<String, QuoteFacts.AccountThresholds> th = new LinkedHashMap<>();
        QuoteFacts.AccountThresholds at = new QuoteFacts.AccountThresholds();
        at.takeProfit = PositionThresholdResolver.resolveTakeProfit(List.of(
                MarketTestSupport.row("PF-2", "-0.05", "0.15", null, null, false),
                MarketTestSupport.row("PF-1", "-0.05", "0.20", null, "0.10", true)));
        th.put("ACC-1", at);
        MarketRuleEvaluator.EvalResult r = MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, MarketTestSupport.scope(), ps, th));
        AlertHit h = onlyHit(r, "POSITION_TAKE_PROFIT");
        assertNotNull(h, "threshold = 10.58*1.10 = 11.638");
        Map<String, Object> expected = RiskJson.parseData(h.expectedJson);
        assertEquals("0.1000", expected.get("effectiveTakeProfitPct"));
        assertEquals("11.6380", expected.get("thresholdPrice"));
        assertEquals("PF-1", expected.get("selectedPortfolioId"));
        assertEquals("price>=thresholdPrice", expected.get("comparator"));
        q.price = new BigDecimal("11.6379");
        assertNull(onlyHit(MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, MarketTestSupport.scope(), ps, th)), "POSITION_TAKE_PROFIT"));
    }

    @Test
    void invalidPositionFieldsProduceThreeSkips() {
        QuoteData q = MarketTestSupport.quote("9.90", "-1.0", "11.00", "9.00");
        List<PositionFact> ps = new ArrayList<>();
        ps.add(MarketTestSupport.position("ACC-1", "600000", "600", "0"));
        MarketRuleEvaluator.EvalResult r = MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, MarketTestSupport.scope(), ps, null));
        assertTrue(r.hits.isEmpty());
        assertEquals(3, r.skips.size());
        assertTrue(r.skips.stream().allMatch(s -> s.reasonCode.equals("POSITION_FIELDS_INVALID")));
        assertTrue(r.skips.stream().allMatch(s -> s.detail.contains("ACC-1:600000")));
    }

    @Test
    void positionRulesUseTheirOwnDailyDedupeBucket() {
        QuoteData q = MarketTestSupport.quote("9.90", "-6.4", "11.00", "9.00");
        List<PositionFact> ps = List.of(MarketTestSupport.position("ACC-1", "600000", "600", "10.58"));
        MarketRuleEvaluator.EvalResult r = MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, MarketTestSupport.scope(), ps, null));
        AlertHit h = onlyHit(r, "POSITION_COST_BREAK");
        assertNotNull(h);
        long dayStartSec = java.time.LocalDate.of(2026, 12, 28).atStartOfDay(java.time.ZoneId.of("Asia/Shanghai"))
                .toInstant().getEpochSecond();
        assertEquals("POSITION_COST_BREAK@1.0|QB:ACC-1:600000:" + dayStartSec, h.occurrenceKey);
        assertEquals("2026-12-28 00:00:00.000", h.windowStart);
        assertEquals("2026-12-29 00:00:00.000", h.windowEnd);
        assertEquals(1440, ((Number) ((Map<?, ?>) RiskJson.parseData(h.observedJson).get("bucket")).get("minutes")).intValue());
        AlertHit sec = onlyHit(r, "QUOTE_DAILY_MOVE");
        if (sec != null) {
            assertEquals("2026-12-28 08:00:00.000", sec.windowStart, "security rules use 240m bucket");
        }
    }

    @Test
    void repeatedEvaluationIsDeterministicForBucketKey() {
        QuoteData q = MarketTestSupport.quote("9.90", "-6.4", "11.00", "9.00");
        List<PositionFact> ps = List.of(MarketTestSupport.position("ACC-1", "600000", "600", "10.58"));
        MarketRuleEvaluator.EvalResult a = MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, MarketTestSupport.scope(), ps, null));
        MarketRuleEvaluator.EvalResult b = MarketRuleEvaluator.evaluate(MarketTestSupport.facts(q, MarketTestSupport.scope(), ps, null));
        assertEquals(a.hits.size(), b.hits.size());
        for (int i = 0; i < a.hits.size(); i++) assertEquals(a.hits.get(i).occurrenceKey, b.hits.get(i).occurrenceKey);
        assertFalse(a.hits.isEmpty());
    }
}