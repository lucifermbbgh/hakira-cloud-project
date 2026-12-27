package com.hakira.ledger.spark.r2.engine;

import com.hakira.ledger.spark.r2.support.R2JobException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-08 FactorPanel 网格引擎（与 3-07 FactorBatchService + FactorCalculator 同序同判定）。 */
public final class FactorPanelEngine {
    private FactorPanelEngine() {}

    public record Bar(LocalDate tradeDate, BigDecimal close, BigDecimal amount) {}

    public record PanelValue(LocalDate tradeDate, String code, BigDecimal value, String valueStatus,
                             String reasonCode, List<String> anomalyFlags) {}

    public record Outcome(List<PanelValue> values, long okCount, long missingCount, long invalidCount,
                          long anomalyCount, Map<String, Integer> reasonCounts, Map<String, Object> stats) {}

    public static final String NO_BAR_ON_T = "NO_BAR_ON_T";
    public static final String INVALID_CLOSE_ON_T = "INVALID_CLOSE_ON_T";
    public static final String INSUFFICIENT_HISTORY = "INSUFFICIENT_HISTORY";
    public static final String FORMULA_NOT_AVAILABLE = "FORMULA_NOT_AVAILABLE";
    public static final String NON_FINITE_VALUE = "NON_FINITE_VALUE";

    public static final List<String> REASONS = List.of(NO_BAR_ON_T, INVALID_CLOSE_ON_T,
            INSUFFICIENT_HISTORY, FORMULA_NOT_AVAILABLE, NON_FINITE_VALUE);

    public static Outcome compute(List<String> universeCodes, List<LocalDate> tradeDates,
                                  Map<String, List<Bar>> barsByCode, LocalDate datasetDateFrom,
                                  LocalDate dateTo, String metricCode, int minHistory) {
        List<String> codes = new ArrayList<>(universeCodes);
        Collections.sort(codes);
        List<LocalDate> dates = new ArrayList<>(tradeDates);
        Collections.sort(dates);

        Map<String, List<Bar>> sortedBars = new LinkedHashMap<>();
        for (String code : codes) {
            List<Bar> bs = new ArrayList<>(barsByCode.getOrDefault(code, List.of()));
            bs.sort(java.util.Comparator.comparing(Bar::tradeDate));
            sortedBars.put(code, bs);
        }

        Map<String, Integer> reasonCounts = new LinkedHashMap<>();
        for (String r : REASONS) reasonCounts.put(r, 0);
        List<PanelValue> values = new ArrayList<>();
        long okCount = 0, missingCount = 0, invalidCount = 0, anomalyCount = 0;
        int anomalyDays = 0;

        for (LocalDate t : dates) {
            LocalDate winFrom = t.minusDays(250);
            if (datasetDateFrom != null && datasetDateFrom.isAfter(winFrom)) winFrom = datasetDateFrom;
            Map<String, BigDecimal> okValues = new LinkedHashMap<>();
            List<PanelValue> day = new ArrayList<>();
            for (String code : codes) {
                List<Bar> bs = sortedBars.get(code);
                int ti = lowerBound(bs, t);
                Bar tbar = (ti < bs.size() && bs.get(ti).tradeDate().equals(t)) ? bs.get(ti) : null;
                if (tbar == null) {
                    day.add(new PanelValue(t, code, null, "MISSING", NO_BAR_ON_T, null));
                    missingCount++;
                    reasonCounts.merge(NO_BAR_ON_T, 1, Integer::sum);
                    continue;
                }
                BigDecimal tclose = tbar.close();
                if (tclose == null || tclose.signum() <= 0) {
                    day.add(new PanelValue(t, code, null, "INVALID", INVALID_CLOSE_ON_T, null));
                    invalidCount++;
                    reasonCounts.merge(INVALID_CLOSE_ON_T, 1, Integer::sum);
                    continue;
                }
                int lo = lowerBound(bs, winFrom);
                int hi = upperBound(bs, t);
                List<Bar> slice = bs.subList(lo, hi);
                int validBars = 0;
                List<FactorFormulaPort.FormulaBar> fbars = new ArrayList<>(slice.size());
                for (Bar b : slice) {
                    if (b.close() != null && b.close().signum() > 0) {
                        validBars++;
                        fbars.add(new FactorFormulaPort.FormulaBar(b.close(), b.amount()));
                    }
                }
                if (validBars < minHistory) {
                    day.add(new PanelValue(t, code, null, "MISSING", INSUFFICIENT_HISTORY, null));
                    missingCount++;
                    reasonCounts.merge(INSUFFICIENT_HISTORY, 1, Integer::sum);
                    continue;
                }
                Double dv = FactorFormulaPort.value(metricCode, fbars);
                if (dv == null) {
                    day.add(new PanelValue(t, code, null, "MISSING", FORMULA_NOT_AVAILABLE, null));
                    missingCount++;
                    reasonCounts.merge(FORMULA_NOT_AVAILABLE, 1, Integer::sum);
                    continue;
                }
                if (!Double.isFinite(dv)) {
                    day.add(new PanelValue(t, code, null, "INVALID", NON_FINITE_VALUE, null));
                    invalidCount++;
                    reasonCounts.merge(NON_FINITE_VALUE, 1, Integer::sum);
                    continue;
                }
                BigDecimal v = BigDecimal.valueOf(dv).setScale(6, RoundingMode.HALF_UP);
                okValues.put(code, v);
                day.add(new PanelValue(t, code, v, "OK", null, null));
                okCount++;
            }
            FactorAnomaly.Outcome ano = FactorAnomaly.detect(okValues);
            if (!ano.flags().isEmpty()) {
                anomalyCount += ano.flags().size();
                anomalyDays++;
                for (int i = 0; i < day.size(); i++) {
                    PanelValue v = day.get(i);
                    if (!"OK".equals(v.valueStatus())) continue;
                    List<String> fl = ano.flags().get(v.code());
                    if (fl != null && !fl.isEmpty()) {
                        day.set(i, new PanelValue(v.tradeDate(), v.code(), v.value(), v.valueStatus(),
                                v.reasonCode(), List.copyOf(fl)));
                    }
                }
            }
            values.addAll(day);
        }

        long expected = (long) codes.size() * dates.size();
        if (values.size() != expected) {
            throw new R2JobException("PANEL_GRID_INVARIANT_FAILED",
                    "grid rows=" + values.size() + " expected=" + expected);
        }
        if (okCount + missingCount + invalidCount != expected) {
            throw new R2JobException("PANEL_GRID_INVARIANT_FAILED",
                    "ok+missing+invalid != rowCount: " + okCount + "+" + missingCount + "+" + invalidCount
                            + " vs " + expected);
        }

        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("formulaEngineVersion", "spark-factor-v1");
        stats.put("factorCalculatorParity", "quant-factor-v1");
        stats.put("anomalyRuleVersion", FactorAnomaly.RULE_VERSION);
        stats.put("anomalyThreshold", FactorAnomaly.THRESHOLD);
        stats.put("anomalyCount", anomalyCount);
        stats.put("anomalyDays", anomalyDays);
        stats.put("generatedByJob", "RESEARCH_FACTOR_PANEL");
        stats.put("minHistoryBars", minHistory);
        stats.put("windowDays", 250);
        stats.put("metricCode", metricCode);
        stats.put("dateTo", dateTo == null ? null : dateTo.toString());

        return new Outcome(values, okCount, missingCount, invalidCount, anomalyCount, reasonCounts, stats);
    }

    private static int lowerBound(List<Bar> bs, LocalDate target) {
        int lo = 0, hi = bs.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (bs.get(mid).tradeDate().isBefore(target)) lo = mid + 1; else hi = mid;
        }
        return lo;
    }

    private static int upperBound(List<Bar> bs, LocalDate target) {
        int lo = 0, hi = bs.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (bs.get(mid).tradeDate().isAfter(target)) hi = mid; else lo = mid + 1;
        }
        return lo;
    }
}
