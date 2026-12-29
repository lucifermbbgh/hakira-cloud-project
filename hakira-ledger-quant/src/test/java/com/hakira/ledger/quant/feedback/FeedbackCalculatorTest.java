package com.hakira.ledger.quant.feedback;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class FeedbackCalculatorTest {
    private static LocalDate d(String s) { return LocalDate.parse(s); }
    private static FeedbackCalculator.Outcome o(String id, String date, String pnl, String buy, String fees, String reason) {
        return new FeedbackCalculator.Outcome(id, d(date), new BigDecimal(pnl), new BigDecimal(buy), new BigDecimal(fees), reason);
    }
    private static void eq(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), "expected " + expected + ", got " + actual);
    }

    private final List<LocalDate> dates = List.of(d("2026-12-01"), d("2026-12-02"), d("2026-12-03"), d("2026-12-04"),
            d("2026-12-07"), d("2026-12-08"), d("2026-12-09"), d("2026-12-10"));
    private final List<FeedbackCalculator.Outcome> outcomes = List.of(
            o("R1", "2026-12-01", "10", "100", "5", "MANUAL"),
            o("R2", "2026-12-03", "-20", "200", "10", "STOP_LOSS"),
            o("R3", "2026-12-04", "20", "200", "10", "MANUAL"),
            o("R4", "2026-12-09", "-10", "100", "5", "STOP_LOSS"),
            o("R5", "2026-12-10", "-5", "50", "2", "MANUAL"));

    @Test void window3UsesLastThreeTradingDatesAndExcludesEarlierReviews() {
        List<FeedbackCalculator.Outcome> selected = FeedbackCalculator.selectWindow(outcomes, dates, d("2026-12-10"), 3);
        assertEquals(List.of("R4", "R5"), selected.stream().map(FeedbackCalculator.Outcome::reviewId).toList());
        Map<String, BigDecimal> m = FeedbackCalculator.calculate(selected, dates, d("2026-12-10"));
        assertEquals(0, new BigDecimal("2").compareTo(m.get("reviewCount")));
        assertEquals(0, BigDecimal.ZERO.compareTo(m.get("winRate")));
        eq("-15", m.get("netPnl"));
        eq("-0.09554140", m.get("netReturn"));
        assertEquals(0, BigDecimal.ZERO.compareTo(m.get("profitFactor")));
        assertNull(m.get("avgWin"));
        eq("-7.5", m.get("avgLoss"));
        eq("2", m.get("lossStreak"));
        eq("1", m.get("stopLossCount"));
        eq("0.5", m.get("pctStopped"));
        eq("0", m.get("daysSinceLastLoss"));
    }

    @Test void window5AndAll20MetricsAreComputed() {
        Map<String, BigDecimal> m = FeedbackCalculator.calculate(
                FeedbackCalculator.selectWindow(outcomes, dates, d("2026-12-10"), 5), dates, d("2026-12-10"));
        assertEquals(0, new BigDecimal("3").compareTo(m.get("reviewCount")));
        eq("0.33333333", m.get("winRate"));
        eq("5", m.get("netPnl"));
        eq("0.01362398", m.get("netReturn"));
        eq("1.33333333", m.get("profitFactor"));
        eq("20", m.get("avgWin"));
        eq("-7.5", m.get("avgLoss"));
        eq("2", m.get("lossStreak"));
        eq("1", m.get("stopLossCount"));
        eq("0.33333333", m.get("pctStopped"));
    }

    @Test void asOfAfterLossCountsTradingDaysAndWindowBoundaryIsInclusive() {
        List<FeedbackCalculator.Outcome> selected = FeedbackCalculator.selectWindow(outcomes, dates, d("2026-12-09"), 4);
        assertEquals(List.of("R3", "R4"), selected.stream().map(FeedbackCalculator.Outcome::reviewId).toList());
        Map<String, BigDecimal> m = FeedbackCalculator.calculate(selected, dates, d("2026-12-09"));
        assertEquals(0, new BigDecimal("2").compareTo(m.get("reviewCount")));
        eq("0", m.get("daysSinceLastLoss"));
        Map<String, BigDecimal> later = FeedbackCalculator.calculate(outcomes, dates, d("2026-12-10"));
        eq("0", later.get("daysSinceLastLoss"));
    }

    @Test void emptySampleReturnsNullMetricsNotZeroWinRate() {
        Map<String, BigDecimal> m = FeedbackCalculator.calculate(List.of(), dates, d("2026-12-10"));
        for (FeedbackCalculator.MetricDef def : FeedbackCalculator.METRICS) assertNull(m.get(def.key()));
        assertNull(FeedbackCalculator.calculate(List.of(o("R6", "2026-12-10", "-1", "100", "5", "STOP_LOSS")),
                dates, d("2026-12-10")).get("avgWin"));
    }
}
