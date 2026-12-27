package com.hakira.ledger.spark.dataset;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 详设 v1.2 §4.4：7 条质量规则、HIGH→FAIL/MEDIUM→WARN、80% 边界、空 pre_close 非非法。 */
class ResearchDatasetQualityRulesTest {
    private static final LocalDate T = LocalDate.parse("2026-12-25");
    private static final LocalDate FROM = LocalDate.parse("2026-01-05");
    private static final LocalDate BUILD_DAY = LocalDate.parse("2026-12-27");

    private static ResearchDatasetQualityRules.Facts facts(Integer asOfIsOpen, long calendarRows,
            int openDays, long stockBars, long barDatesNotOpen, long invalidFields,
            int daysWithoutStockBar, int coverageDropDays, int mismatches) {
        return new ResearchDatasetQualityRules.Facts(T, FROM, T, BUILD_DAY, asOfIsOpen, calendarRows,
                openDays, stockBars, barDatesNotOpen, invalidFields, daysWithoutStockBar,
                coverageDropDays, mismatches);
    }

    private static ResearchDatasetQualityRules.Facts happy() {
        return facts(1, 238, 238, 1200000L, 0, 0, 0, 0, 0);
    }

    private static Map<String, ResearchDatasetQualityRules.RuleResult> byCode(
            List<ResearchDatasetQualityRules.RuleResult> rules) {
        return rules.stream().collect(Collectors.toMap(ResearchDatasetQualityRules.RuleResult::ruleCode,
                Function.identity()));
    }

    @Test
    void happyPathHasSevenRulesWithExpectedSeverityOrderAndPass() {
        List<ResearchDatasetQualityRules.RuleResult> rules =
                ResearchDatasetQualityRules.evaluate(happy());
        assertEquals(List.of("RESEARCH_AS_OF_VALID", "RESEARCH_CALENDAR_PRESENT",
                "RESEARCH_BAR_DATE_IN_CALENDAR", "RESEARCH_DAILY_HAS_BARS", "RESEARCH_FIELD_VALID",
                "RESEARCH_BAR_COVERAGE_DROP", "RESEARCH_COMPONENT_COUNT_MATCH"),
                rules.stream().map(ResearchDatasetQualityRules.RuleResult::ruleCode).toList());
        for (ResearchDatasetQualityRules.RuleResult r : rules) {
            assertEquals("PASS", r.status(), r.ruleCode());
            assertEquals(0, r.failedCount(), r.ruleCode());
            assertTrue(r.detail() != null && r.detail().length() <= 1000, r.ruleCode());
        }
        assertEquals("HIGH", byCode(rules).get("RESEARCH_AS_OF_VALID").severity());
        assertEquals("HIGH", byCode(rules).get("RESEARCH_COMPONENT_COUNT_MATCH").severity());
        assertEquals("MEDIUM", byCode(rules).get("RESEARCH_BAR_COVERAGE_DROP").severity());
        assertEquals(1, byCode(rules).get("RESEARCH_AS_OF_VALID").checkedCount());
        assertEquals(3, byCode(rules).get("RESEARCH_COMPONENT_COUNT_MATCH").checkedCount());
        assertEquals(1200000L, byCode(rules).get("RESEARCH_FIELD_VALID").checkedCount());
        assertEquals(238, byCode(rules).get("RESEARCH_DAILY_HAS_BARS").checkedCount());
        assertEquals("PASS", ResearchDatasetQualityRules.overall(rules));
    }

    @Test
    void eachHighRuleFailureMakesOverallFailWithFailedCountAndDetail() {
        List<ResearchDatasetQualityRules.Facts> failing = List.of(
                facts(0, 238, 238, 1000, 0, 0, 0, 0, 0),
                facts(1, 0, 0, 1000, 0, 0, 0, 0, 0),
                facts(1, 238, 238, 1000, 5, 0, 0, 0, 0),
                facts(1, 238, 238, 1000, 0, 0, 2, 0, 0),
                facts(1, 238, 238, 1000, 0, 3, 0, 0, 0),
                facts(1, 238, 238, 1000, 0, 0, 0, 0, 1));
        List<String> expectedCodes = List.of("RESEARCH_AS_OF_VALID", "RESEARCH_CALENDAR_PRESENT",
                "RESEARCH_BAR_DATE_IN_CALENDAR", "RESEARCH_DAILY_HAS_BARS", "RESEARCH_FIELD_VALID",
                "RESEARCH_COMPONENT_COUNT_MATCH");
        for (int i = 0; i < failing.size(); i++) {
            List<ResearchDatasetQualityRules.RuleResult> rules =
                    ResearchDatasetQualityRules.evaluate(failing.get(i));
            Map<String, ResearchDatasetQualityRules.RuleResult> m = byCode(rules);
            ResearchDatasetQualityRules.RuleResult bad = m.get(expectedCodes.get(i));
            assertEquals("FAIL", bad.status(), expectedCodes.get(i));
            assertTrue(bad.failedCount() > 0, expectedCodes.get(i));
            assertTrue(bad.detail() != null && !bad.detail().isBlank(), expectedCodes.get(i));
            assertEquals("FAIL", ResearchDatasetQualityRules.overall(rules), expectedCodes.get(i));
        }
    }

    @Test
    void asOfValidFailsOnFutureOrFromAfterAsOf() {
        ResearchDatasetQualityRules.Facts future = new ResearchDatasetQualityRules.Facts(T, FROM, T,
                T.minusDays(1), 1, 1, 1, 1, 0, 0, 0, 0, 0);
        assertEquals("FAIL", byCode(ResearchDatasetQualityRules.evaluate(future))
                .get("RESEARCH_AS_OF_VALID").status());
        ResearchDatasetQualityRules.Facts fromAfter = new ResearchDatasetQualityRules.Facts(T,
                T.plusDays(1), T, BUILD_DAY, 1, 1, 1, 1, 0, 0, 0, 0, 0);
        assertEquals("FAIL", byCode(ResearchDatasetQualityRules.evaluate(fromAfter))
                .get("RESEARCH_AS_OF_VALID").status());
    }

    @Test
    void mediumCoverageDropIsWarnNotFail() {
        List<ResearchDatasetQualityRules.RuleResult> rules =
                ResearchDatasetQualityRules.evaluate(facts(1, 238, 238, 1000, 0, 0, 0, 2, 0));
        Map<String, ResearchDatasetQualityRules.RuleResult> m = byCode(rules);
        assertEquals("WARN", m.get("RESEARCH_BAR_COVERAGE_DROP").status());
        assertEquals(2, m.get("RESEARCH_BAR_COVERAGE_DROP").failedCount());
        assertEquals("PASS", m.get("RESEARCH_FIELD_VALID").status());
        assertEquals("WARN", ResearchDatasetQualityRules.overall(rules));
        // 组件级：WARN 只影响 daily，calendar/index 仍 PASS（与示例一致）
        assertEquals("WARN", ResearchDatasetQualityRules.componentQuality("MARKET_DAILY_BAR", rules));
        assertEquals("PASS", ResearchDatasetQualityRules.componentQuality("MARKET_CALENDAR", rules));
        assertEquals("PASS", ResearchDatasetQualityRules.componentQuality("MARKET_INDEX_BAR", rules));
    }

    @Test
    void noStockBarsAtAllFailsDailyHasBarsEvenWhenNoOpenDays() {
        List<ResearchDatasetQualityRules.RuleResult> rules =
                ResearchDatasetQualityRules.evaluate(facts(0, 1, 0, 0, 0, 0, 0, 0, 0));
        Map<String, ResearchDatasetQualityRules.RuleResult> m = byCode(rules);
        assertEquals("FAIL", m.get("RESEARCH_DAILY_HAS_BARS").status());
        assertEquals(1, m.get("RESEARCH_DAILY_HAS_BARS").failedCount());
        assertEquals(1, m.get("RESEARCH_DAILY_HAS_BARS").checkedCount());
        assertEquals("FAIL", ResearchDatasetQualityRules.overall(rules));
    }

    @Test
    void fieldValidPredicateIncludesExactToleranceAndNullPreClose() {
        ResearchDatasetQualityRules.Facts base = happy();
        // pre_close NULL 不算非法（dev 有 24016 行 NULL）
        assertTrue(ResearchDatasetQualityRules.isValidField(row("600000", "10.0000", "11.0000",
                "9.0000", "10.0000", null, 100L, "1000.00")));
        // close/high/low 可空，不自动非法
        assertTrue(ResearchDatasetQualityRules.isValidField(row("600000", null, null, null, null,
                null, null, null)));
        assertTrue(ResearchDatasetQualityRules.isValidField(row("600000", "10.0000", "11.0000",
                "9.0000", "11.0001", "9.0000", 0L, "0.00"))); // 上界容差内
        assertTrue(ResearchDatasetQualityRules.isValidField(row("600000", "10.0000", "11.0000",
                "9.0000", "8.9999", "9.0000", 0L, "0.00"))); // 下界容差内
        assertFalse(ResearchDatasetQualityRules.isValidField(row("600000", "10.0000", "11.0000",
                "9.0000", "11.0002", "9.0000", 0L, "0.00")));
        assertFalse(ResearchDatasetQualityRules.isValidField(row("600000", "10.0000", "8.0000",
                "9.0000", "9.0000", "9.0000", 0L, "0.00"))); // high<low
        assertFalse(ResearchDatasetQualityRules.isValidField(row("600000", "10.0000", "11.0000",
                "9.0000", "0.0000", "9.0000", 0L, "0.00"))); // close<=0
        assertFalse(ResearchDatasetQualityRules.isValidField(row("600000", "10.0000", "11.0000",
                "9.0000", "10.0000", "0.0000", 0L, "0.00"))); // pre_close<=0
        assertFalse(ResearchDatasetQualityRules.isValidField(row("600000", "10.0000", "11.0000",
                "9.0000", "10.0000", "9.0000", -1L, "0.00"))); // volume<0
        assertFalse(ResearchDatasetQualityRules.isValidField(row("600000", "10.0000", "11.0000",
                "9.0000", "10.0000", "9.0000", 0L, "-0.01"))); // amount<0
        assertFalse(ResearchDatasetQualityRules.isValidField(row(null, "10.0000", "11.0000",
                "9.0000", "10.0000", "9.0000", 0L, "0.00"))); // code null
        ResearchDatasetRows.DailyBarRow noDate = new ResearchDatasetRows.DailyBarRow("600000", null,
                new BigDecimal("10.0000"), new BigDecimal("11.0000"), new BigDecimal("9.0000"),
                new BigDecimal("10.0000"), new BigDecimal("9.0000"), 0L, new BigDecimal("0.00"),
                null, "NORMAL");
        assertFalse(ResearchDatasetQualityRules.isValidField(noDate));
    }

    private static ResearchDatasetRows.DailyBarRow row(String code, String open, String high, String low,
            String close, String preClose, Long volume, String amount) {
        return new ResearchDatasetRows.DailyBarRow(code, T,
                open == null ? null : new BigDecimal(open), high == null ? null : new BigDecimal(high),
                low == null ? null : new BigDecimal(low), close == null ? null : new BigDecimal(close),
                preClose == null ? null : new BigDecimal(preClose), volume,
                amount == null ? null : new BigDecimal(amount), null, "NORMAL");
    }
}
