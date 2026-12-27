package com.hakira.ledger.spark.r2;

import com.hakira.ledger.spark.r2.engine.StrategySignalEvaluator;
import com.hakira.ledger.spark.r2.engine.StrategySignalEvaluator.Item;
import com.hakira.ledger.spark.r2.engine.StrategySignalEvaluator.Rebalance;
import com.hakira.ledger.spark.r2.engine.StrategySignalEvaluator.Selected;
import com.hakira.ledger.spark.r2.engine.StrategySignalEvaluator.StrategySpec;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StrategySignalEvaluatorTest {
    private static final List<String> CODES = List.of("A", "B", "C", "D");

    private static Item scoreItem(String metric, String dir, String weight) {
        return new Item(metric, "v1", dir, new BigDecimal(weight), null, null, null);
    }

    private static StrategySpec scoreSpec(String weighting, int topN, List<Item> items) {
        return new StrategySpec("SCORE", null, topN, weighting, items,
                new Rebalance("DAILY", null),
                new StrategySignalEvaluator.ExitPolicy(null, null, null));
    }

    private static Map<String, BigDecimal> values(String... v) {
        Map<String, BigDecimal> m = new LinkedHashMap<>();
        for (int i = 0; i < CODES.size() && i < v.length; i++) {
            if (v[i] != null) m.put(CODES.get(i), new BigDecimal(v[i]));
        }
        return m;
    }

    @Test
    void scorePercentileDirectionAndTieBreakByCode() {
        Map<String, Map<String, BigDecimal>> vals = Map.of("M@v1", values("10", "20", "30", "40"));
        StrategySignalEvaluator.Selection sel = StrategySignalEvaluator.evaluate(
                scoreSpec("EQUAL_WEIGHT", 2, List.of(scoreItem("M", "HIGHER", "1.0"))), CODES, vals);
        assertEquals(List.of("D", "C"), sel.selected().stream().map(Selected::code).toList());
        assertEquals("87.50", sel.selected().get(0).score().toPlainString());
        assertEquals("62.50", sel.selected().get(1).score().toPlainString());
        assertEquals("0.50000000", sel.selected().get(0).weight().toPlainString());
        assertEquals(1, sel.selected().get(0).rankNo());

        StrategySignalEvaluator.Selection lower = StrategySignalEvaluator.evaluate(
                scoreSpec("EQUAL_WEIGHT", 2, List.of(scoreItem("M", "LOWER", "1.0"))), CODES, vals);
        assertEquals(List.of("A", "B"), lower.selected().stream().map(Selected::code).toList());
        assertEquals("87.50", lower.selected().get(0).score().toPlainString());

        StrategySignalEvaluator.Selection neutral = StrategySignalEvaluator.evaluate(
                scoreSpec("EQUAL_WEIGHT", 4, List.of(scoreItem("M", "NEUTRAL", "1.0"))),
                CODES, Map.of("M@v1", values("50", "0", "100", "25")));
        assertEquals("100.00", neutral.selected().get(0).score().toPlainString()); // A value 50
        assertEquals("0.00", neutral.selected().get(2).score().toPlainString()); // C value 100

        StrategySignalEvaluator.Selection tie = StrategySignalEvaluator.evaluate(
                scoreSpec("EQUAL_WEIGHT", 2, List.of(scoreItem("M", "HIGHER", "1.0"))), CODES,
                Map.of("M@v1", values("10", "10", "10", "10")));
        assertEquals(List.of("A", "B"), tie.selected().stream().map(Selected::code).toList());
        assertEquals("50.00", tie.selected().get(0).score().toPlainString());
    }

    @Test
    void missingValueGetsZeroAndZeroProportionalSumReturnsEmptyWithWarning() {
        Map<String, Map<String, BigDecimal>> vals = Map.of("M@v1", values("10", null, "30", "40"));
        StrategySignalEvaluator.Selection sel = StrategySignalEvaluator.evaluate(
                scoreSpec("EQUAL_WEIGHT", 4, List.of(scoreItem("M", "HIGHER", "1.0"))), CODES, vals);
        Selected b = sel.selected().stream().filter(s -> s.code().equals("B")).findFirst().orElseThrow();
        assertEquals("0.00", b.score().toPlainString());

        StrategySignalEvaluator.Selection empty = StrategySignalEvaluator.evaluate(
                scoreSpec("SCORE_PROPORTIONAL", 2, List.of(scoreItem("M", "HIGHER", "1.0"))), CODES,
                Map.of("M@v1", new LinkedHashMap<>()));
        assertTrue(empty.selected().isEmpty());
        assertEquals("WEIGHTING_SUM_ZERO", empty.warnings().get(0).get("code"));
    }

    @Test
    void scoreProportionalWeightsUseRoundedScores() {
        Map<String, Map<String, BigDecimal>> vals = Map.of("M@v1", values("10", "20", null, null));
        StrategySignalEvaluator.Selection sel = StrategySignalEvaluator.evaluate(
                scoreSpec("SCORE_PROPORTIONAL", 2, List.of(scoreItem("M", "HIGHER", "1.0"))), CODES, vals);
        // percentiles .25/.75 -> scores 25.00/75.00 -> weights .25/.75
        assertEquals("0.75000000", sel.selected().get(0).weight().toPlainString());
        assertEquals("0.25000000", sel.selected().get(1).weight().toPlainString());
        assertEquals("B", sel.selected().get(0).code());
        assertEquals("A", sel.selected().get(1).code());
    }

    @Test
    void triggerAndOrBetweenAndTopNTruncationWarning() {
        StrategySpec trigger = new StrategySpec("TRIGGER", "AND", 1, "EQUAL_WEIGHT",
                List.of(new Item("M", "v1", null, null, "BETWEEN", new BigDecimal("10"), new BigDecimal("30")),
                        new Item("M2", "v1", null, null, ">", new BigDecimal("15"), null)),
                new Rebalance("DAILY", null),
                new StrategySignalEvaluator.ExitPolicy(null, null, null));
        Map<String, Map<String, BigDecimal>> vals = new LinkedHashMap<>();
        vals.put("M@v1", values("10", "20", "30", "40"));
        vals.put("M2@v1", values("10", "20", "25", "50"));
        StrategySignalEvaluator.Selection sel = StrategySignalEvaluator.evaluate(trigger, CODES, vals);
        assertEquals(List.of("B"), sel.selected().stream().map(Selected::code).toList());
        assertEquals("TRIGGER_TOP_N_TRUNCATED", sel.warnings().get(0).get("code"));
        assertEquals("1.00000000", sel.selected().get(0).weight().toPlainString());
        assertNull(sel.selected().get(0).score());

        StrategySpec or = new StrategySpec("TRIGGER", "OR", 5, "EQUAL_WEIGHT",
                List.of(new Item("M", "v1", null, null, "<", new BigDecimal("15"), null),
                        new Item("M", "v1", null, null, ">", new BigDecimal("45"), null)),
                new Rebalance("DAILY", null),
                new StrategySignalEvaluator.ExitPolicy(null, null, null));
        StrategySignalEvaluator.Selection o = StrategySignalEvaluator.evaluate(or, CODES,
                Map.of("M@v1", values("10", "50", "30", "40")));
        assertEquals(List.of("A", "B"), o.selected().stream().map(Selected::code).toList());
        assertEquals("0.50000000", o.selected().get(0).weight().toPlainString());
        assertTrue(o.warnings().isEmpty());
    }

    @Test
    void parseSpecHandlesQuantFrozenShapeAndRebalanceAnchor() {
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("ruleType", "SCORE"); spec.put("topN", 10); spec.put("weighting", "EQUAL_WEIGHT");
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("metricCode", "ROC20"); item.put("metricVersion", "v1");
        item.put("direction", "HIGHER"); item.put("weight", "1.0");
        spec.put("items", List.of(item));
        Map<String, Object> reb = new LinkedHashMap<>();
        reb.put("frequency", "EVERY_N_DAYS"); reb.put("n", 3);
        spec.put("rebalance", reb);
        Map<String, Object> ex = new LinkedHashMap<>();
        ex.put("stopLossPct", "0.1"); ex.put("takeProfitPct", null); ex.put("maxHoldDays", 5);
        spec.put("exitPolicy", ex);
        StrategySpec parsed = StrategySignalEvaluator.parseSpec(spec);
        assertEquals("SCORE", parsed.ruleType());
        assertEquals(10, parsed.topN());
        assertEquals(new BigDecimal("1.0"), parsed.items().get(0).weight());
        assertEquals(new BigDecimal("0.1"), parsed.exitPolicy().stopLossPct());
        assertEquals(5, parsed.exitPolicy().maxHoldDays());
        assertTrue(parsed.rebalance().isRebalanceDay(0));
        assertTrue(parsed.rebalance().isRebalanceDay(3));
        assertTrue(!parsed.rebalance().isRebalanceDay(1));
    }

    @Test
    void sameMetricCodeDifferentVersionsAreSeparateKeysZeroOverwrite() {
        List<Item> items = List.of(
                new Item("X", "v1", "HIGHER", new BigDecimal("3.0"), null, null, null),
                new Item("X", "v2", "HIGHER", new BigDecimal("1.0"), null, null, null));
        StrategySpec spec = new StrategySpec("SCORE", null, 4, "EQUAL_WEIGHT", items,
                new Rebalance("DAILY", null), new StrategySignalEvaluator.ExitPolicy(null, null, null));
        Map<String, Map<String, BigDecimal>> vals = new LinkedHashMap<>();
        vals.put(StrategySignalEvaluator.metricKey("X", "v1"), values("1", "2", "3", "4"));
        vals.put(StrategySignalEvaluator.metricKey("X", "v2"), values("4", "3", "2", "1"));
        StrategySignalEvaluator.Selection sel = StrategySignalEvaluator.evaluate(spec, CODES, vals);
        assertEquals(List.of("D", "C", "B", "A"), sel.selected().stream().map(Selected::code).toList());
        assertEquals("68.75", sel.selected().get(0).score().toPlainString());
        assertEquals("56.25", sel.selected().get(1).score().toPlainString());
        assertEquals("43.75", sel.selected().get(2).score().toPlainString());
        assertEquals("31.25", sel.selected().get(3).score().toPlainString());
        assertEquals("X@v1", StrategySignalEvaluator.metricKey(items.get(0)));
        assertEquals("X@v2", StrategySignalEvaluator.metricKey(items.get(1)));
        // 若同 code 多版本被覆盖（旧 bug 只用 v2），顺序会是 A,B,C,D / 87.50,62.50,37.50,12.50。
        assertEquals(4, sel.selected().size());
    }
}
