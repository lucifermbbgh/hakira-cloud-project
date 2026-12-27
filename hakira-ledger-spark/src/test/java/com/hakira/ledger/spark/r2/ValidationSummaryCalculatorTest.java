package com.hakira.ledger.spark.r2;

import com.hakira.ledger.spark.r2.engine.ValidationSummaryCalculator;
import com.hakira.ledger.spark.r2.engine.ValidationSummaryCalculator.DailyResult;
import com.hakira.ledger.spark.r2.engine.ValidationSummaryCalculator.HorizonResult;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ValidationSummaryCalculatorTest {
    private static final LocalDate D1 = LocalDate.parse("2026-12-21");
    private static final LocalDate D2 = LocalDate.parse("2026-12-22");
    private static final LocalDate D3 = LocalDate.parse("2026-12-23");
    private static final LocalDate D4 = LocalDate.parse("2026-12-24");

    private static BigDecimal bd(String s) { return s == null ? null : new BigDecimal(s); }

    private static DailyResult day(LocalDate d, int h, int n, String ic, String ric, String reason,
                                   List<BigDecimal> qr, String top, String bottom, String ls) {
        return new DailyResult(d, h, D1, D1, n, bd(ic), bd(ric), reason, qr,
                bd(top), bd(bottom), bd(ls));
    }

    private static List<DailyResult> fixture() {
        List<DailyResult> ds = new ArrayList<>();
        ds.add(day(D1, 1, 10, "0.10", "0.05", null,
                List.of(new BigDecimal("0.01"), new BigDecimal("0.03")), "0.03", "0.01", "0.02"));
        ds.add(day(D2, 1, 10, "-0.20", "-0.10", null,
                List.of(new BigDecimal("0.02"), new BigDecimal("0.04")), "0.04", "0.02", "0.02"));
        ds.add(day(D3, 1, 15, "0.30", "0.20", null, null, null, null, null));
        ds.add(day(D4, 1, 20, "0.40", "0.30", null, null, null, null, null));
        ds.add(day(D1, 2, 5, null, null, "NO_FORWARD_WINDOW", null, null, null, null));
        ds.add(day(D2, 2, 8, null, null, "NO_FORWARD_WINDOW", null, null, null, null));
        return ds;
    }

    @Test
    void horizonSummaryMatchesIndependentHandCalculation() {
        ValidationSummaryCalculator.Summary s = ValidationSummaryCalculator.summarize(
                "input", List.of(1, 2), fixture(), 4);
        HorizonResult h1 = s.horizons().get(0);
        assertEquals(4, h1.nDates());
        assertEquals(55L, h1.nObs());
        assertEquals(2, h1.nDatesQuantile());
        assertEquals("0.15000000", h1.meanIc().toPlainString());
        assertEquals("0.20000000", h1.medianIc().toPlainString());
        assertEquals("0.26457513", h1.stdIc().toPlainString());
        assertEquals("0.56694671", h1.icir().toPlainString());
        assertEquals("0.750000", h1.positiveIcRatio().toPlainString());
        assertEquals(2, h1.quantileMeanReturns().size());
        assertEquals("0.01500000", h1.quantileMeanReturns().get(0).toPlainString());
        assertEquals("0.03500000", h1.quantileMeanReturns().get(1).toPlainString());
        assertEquals("0.03500000", h1.meanTopReturn().toPlainString());
        assertEquals("0.01500000", h1.meanBottomReturn().toPlainString());
        assertEquals("0.02000000", h1.meanLongShortReturn().toPlainString());
        assertEquals("ADEQUATE", h1.sampleStatus());
        assertTrue(h1.reasons().isEmpty());

        HorizonResult h2 = s.horizons().get(1);
        assertEquals(0, h2.nDates());
        assertEquals(0L, h2.nObs());
        assertNull(h2.meanIc()); assertNull(h2.stdIc()); assertNull(h2.icir());
        assertEquals("INSUFFICIENT", h2.sampleStatus());
        assertEquals(2, h2.reasons().get("NO_FORWARD_WINDOW"));
        assertEquals("INSUFFICIENT", s.sampleStatus());
        assertEquals(1, s.warnings().size());
        assertEquals("INSUFFICIENT_SAMPLE", s.warnings().get(0).get("code"));
        assertEquals(2, s.warnings().get(0).get("horizonDays"));
    }

    @Test
    void medianAndStdHandleEvenCountsAndInsufficientMinDates() {
        ValidationSummaryCalculator.Summary s = ValidationSummaryCalculator.summarize(
                "input", List.of(1), fixture().subList(0, 4), 10);
        assertEquals(1, s.warnings().size());
        assertEquals("INSUFFICIENT", s.sampleStatus());
        assertEquals("0.20000000", s.horizons().get(0).medianIc().toPlainString());
    }

    @Test
    void resultHashIsStableAndDependsOnInputChecksumAndValues() {
        ValidationSummaryCalculator.Summary a = ValidationSummaryCalculator.summarize(
                "input-1", List.of(1, 2), fixture(), 4);
        ValidationSummaryCalculator.Summary b = ValidationSummaryCalculator.summarize(
                "input-1", List.of(2, 1), fixture(), 4);
        ValidationSummaryCalculator.Summary c = ValidationSummaryCalculator.summarize(
                "input-2", List.of(1, 2), fixture(), 4);
        assertEquals(a.resultHash(), b.resultHash());
        assertNotEquals(a.resultHash(), c.resultHash());
        assertEquals(64, a.resultHash().length());
    }
}