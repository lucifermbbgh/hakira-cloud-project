package com.hakira.ledger.spark.r2;

import com.hakira.ledger.spark.r2.engine.FactorAnomaly;
import com.hakira.ledger.spark.r2.engine.FactorFormulaPort;
import com.hakira.ledger.spark.r2.engine.FactorPanelEngine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** FactorPanel 网格、五个原因枚举、窗口/未来隔离与异常标记。 */
class FactorPanelEngineTest {
    private static final LocalDate END = LocalDate.parse("2026-12-25");
    private static final List<String> CODES = List.of("600000", "600001");

    private static List<LocalDate> dates() {
        List<LocalDate> ds = new ArrayList<>();
        for (int i = 24; i >= 0; i--) ds.add(END.minusDays(i));
        return ds;
    }

    private static Map<String, List<FactorPanelEngine.Bar>> bars() {
        List<LocalDate> all = dates();
        Map<String, List<FactorPanelEngine.Bar>> out = new LinkedHashMap<>();
        for (int ci = 0; ci < CODES.size(); ci++) {
            List<FactorPanelEngine.Bar> bs = new ArrayList<>();
            for (int i = 0; i < all.size(); i++) {
                BigDecimal close = (ci == 0 ? new BigDecimal("10") : new BigDecimal("20"))
                        .add(new BigDecimal("0.1").multiply(BigDecimal.valueOf(i)))
                        .setScale(4, RoundingMode.HALF_UP);
                BigDecimal amount = BigDecimal.valueOf(1_000_000L + 1000L * i);
                bs.add(new FactorPanelEngine.Bar(all.get(i), close, amount));
            }
            out.put(CODES.get(ci), bs);
        }
        return out;
    }

    @Test
    void gridIsCompleteAndOkValuesMatchFormula() {
        List<LocalDate> all = dates();
        List<LocalDate> tradeDates = all.subList(22, 25);
        FactorPanelEngine.Outcome o = FactorPanelEngine.compute(CODES, tradeDates, bars(),
                all.get(0), END, "ROC20", 21);
        assertEquals(6, o.values().size());
        assertEquals(6, o.okCount());
        assertEquals(0, o.missingCount());
        assertEquals(0, o.invalidCount());
        assertEquals(0, o.anomalyCount());
        assertEquals(0, o.reasonCounts().get("NO_BAR_ON_T"));
        assertEquals(5, o.reasonCounts().size());
        LocalDate t = tradeDates.get(2);
        List<FactorFormulaPort.FormulaBar> fb = new ArrayList<>();
        for (FactorPanelEngine.Bar b : bars().get("600000")) {
            if (!b.tradeDate().isAfter(t)) fb.add(new FactorFormulaPort.FormulaBar(b.close(), b.amount()));
        }
        BigDecimal expected = BigDecimal.valueOf(FactorFormulaPort.value("ROC20", fb))
                .setScale(6, RoundingMode.HALF_UP);
        BigDecimal actual = null;
        for (FactorPanelEngine.PanelValue v : o.values()) {
            assertEquals("OK", v.valueStatus());
            assertNull(v.reasonCode());
            assertTrue(v.anomalyFlags() == null);
            if (v.tradeDate().equals(t) && v.code().equals("600000")) actual = v.value();
        }
        assertEquals(expected, actual);
        assertTrue(o.stats().containsKey("formulaEngineVersion"));
        assertTrue(o.stats().containsKey("anomalyRuleVersion"));
        assertTrue(o.stats().containsKey("anomalyThreshold"));
        assertTrue(o.stats().containsKey("anomalyCount"));
    }

    @Test
    void missingBarInvalidCloseInsufficientHistoryAndFormulaNotAvailable() {
        List<LocalDate> all = dates();
        List<LocalDate> tradeDates = all.subList(22, 25);
        LocalDate t3 = tradeDates.get(2);
        Map<String, List<FactorPanelEngine.Bar>> bs = bars();
        // A: no bar on t3 -> NO_BAR_ON_T
        bs.get("600000").remove(bs.get("600000").size() - 1);
        // B: close null on t3 -> INVALID_CLOSE_ON_T
        List<FactorPanelEngine.Bar> bBars = bs.get("600001");
        FactorPanelEngine.Bar last = bBars.get(bBars.size() - 1);
        bBars.set(bBars.size() - 1, new FactorPanelEngine.Bar(last.tradeDate(), null, last.amount()));
        FactorPanelEngine.Outcome o = FactorPanelEngine.compute(CODES, tradeDates, bs,
                all.get(0), END, "ROC20", 21);
        assertEquals(6, o.values().size());
        for (FactorPanelEngine.PanelValue v : o.values()) {
            if (v.tradeDate().equals(t3) && v.code().equals("600000")) {
                assertEquals("MISSING", v.valueStatus()); assertEquals("NO_BAR_ON_T", v.reasonCode());
            }
            if (v.tradeDate().equals(t3) && v.code().equals("600001")) {
                assertEquals("INVALID", v.valueStatus()); assertEquals("INVALID_CLOSE_ON_T", v.reasonCode());
            }
        }
        assertEquals(1, o.reasonCounts().get("NO_BAR_ON_T"));
        assertEquals(1, o.reasonCounts().get("INVALID_CLOSE_ON_T"));

        FactorPanelEngine.Outcome shortHist = FactorPanelEngine.compute(CODES, tradeDates, bars(),
                all.get(0), END, "ROC20", 30);
        assertEquals(6, shortHist.missingCount());
        assertEquals(6, shortHist.reasonCounts().get("INSUFFICIENT_HISTORY"));

        FactorPanelEngine.Outcome noFormula = FactorPanelEngine.compute(CODES, tradeDates, bars(),
                all.get(0), END, "NO_SUCH_METRIC", 0);
        assertEquals(6, noFormula.missingCount());
        assertEquals(6, noFormula.reasonCounts().get("FORMULA_NOT_AVAILABLE"));

        // dataset.date_from 收紧窗口：只剩 5 天 < 21
        FactorPanelEngine.Outcome clipped = FactorPanelEngine.compute(CODES, tradeDates, bars(),
                all.get(20), END, "ROC20", 21);
        assertEquals(6, clipped.missingCount());
        assertEquals(6, clipped.reasonCounts().get("INSUFFICIENT_HISTORY"));
    }

    @Test
    void futureBarsDoNotAffectEarlierDates() {
        List<LocalDate> all = dates();
        List<LocalDate> tradeDates = all.subList(22, 25);
        Map<String, List<FactorPanelEngine.Bar>> bs = bars();
        FactorPanelEngine.Outcome before = FactorPanelEngine.compute(CODES, tradeDates, bs,
                all.get(0), END, "ROC20", 21);
        for (String c : CODES) {
            List<FactorPanelEngine.Bar> list = bs.get(c);
            for (int k = 1; k <= 3; k++) {
                list.add(new FactorPanelEngine.Bar(END.plusDays(k), new BigDecimal("999.0000"),
                        new BigDecimal("1000000")));
            }
        }
        FactorPanelEngine.Outcome after = FactorPanelEngine.compute(CODES, tradeDates, bs,
                all.get(0), END, "ROC20", 21);
        assertEquals(before.okCount(), after.okCount());
        for (int i = 0; i < before.values().size(); i++) {
            assertEquals(before.values().get(i).value(), after.values().get(i).value());
        }
    }

    @Test
    void anomalyDetectorFlagsOnlyOutliersAndNeverChangesValue() {
        Map<String, BigDecimal> values = new LinkedHashMap<>();
        values.put("A", new BigDecimal("1.000000"));
        values.put("B", new BigDecimal("2.000000"));
        values.put("C", new BigDecimal("3.000000"));
        values.put("D", new BigDecimal("4.000000"));
        values.put("E", new BigDecimal("100.000000"));
        FactorAnomaly.Outcome o = FactorAnomaly.detect(values);
        assertEquals(List.of("EXTREME_ROBUST_Z"), o.flags().get("E"));
        assertEquals(1, o.flags().size());
        assertEquals("ROBUST_Z_8_V1", o.stats().get("anomalyRuleVersion"));
        assertEquals(8.0, o.stats().get("threshold"));
        assertEquals(values.get("E"), new BigDecimal("100.000000"));
        // n<5 不标
        Map<String, BigDecimal> four = new LinkedHashMap<>(values);
        four.remove("A");
        assertTrue(FactorAnomaly.detect(four).flags().isEmpty());
        // MAD=0 不标
        Map<String, BigDecimal> flat = new LinkedHashMap<>();
        for (String c : List.of("A", "B", "C", "D", "E")) flat.put(c, new BigDecimal("10.000000"));
        assertTrue(FactorAnomaly.detect(flat).flags().isEmpty());
    }
}