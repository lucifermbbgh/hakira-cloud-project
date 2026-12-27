package com.hakira.ledger.spark.dataset;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** PHASE3-07 逐交易日覆盖与 coverage_summary_json（详设 v1.2 §4.4）。 */
public final class ResearchDatasetCoverage {
    private ResearchDatasetCoverage() {}

    public record DailyCoverage(LocalDate tradeDate, long rowCount, int codeCount,
                                Integer referenceCodeCount, BigDecimal coverageRatio,
                                int invalidRowCount, String status, Map<String, Object> detail) {}

    public record IndexCoverage(String indexCode, long rowCount, LocalDate firstDate, LocalDate lastDate) {}

    public record Result(List<DailyCoverage> days, Map<String, Object> summary, int tradeDayCount,
                         int daysWithoutStockBar, int warnDayCount, int failDayCount) {}

    public static Result compute(List<LocalDate> openDays, Map<LocalDate, Long> rowCounts,
                                 Map<LocalDate, Integer> codeCounts,
                                 Map<LocalDate, Integer> invalidCounts, int referenceCodeCount,
                                 Map<String, IndexCoverage> indexCoverage) {
        List<LocalDate> days = new ArrayList<>(openDays);
        Collections.sort(days);
        List<DailyCoverage> out = new ArrayList<>();
        Integer prevCodeCount = null;
        int warnDayCount = 0;
        int failDayCount = 0;
        int daysWithoutStockBar = 0;
        Integer minCodeCount = null;
        Integer maxCodeCount = null;
        for (LocalDate d : days) {
            long rowCount = rowCounts.getOrDefault(d, 0L);
            int codeCount = codeCounts.getOrDefault(d, 0);
            int invalidCount = invalidCounts.getOrDefault(d, 0);
            String status;
            if (rowCount == 0) {
                status = ResearchDatasetQualityRules.FAIL;
                failDayCount++;
                daysWithoutStockBar++;
            } else if (prevCodeCount != null && codeCount * 10L < prevCodeCount * 8L) {
                status = ResearchDatasetQualityRules.WARN;
                warnDayCount++;
            } else {
                status = ResearchDatasetQualityRules.PASS;
            }
            BigDecimal ratio = referenceCodeCount <= 0 ? null
                    : BigDecimal.valueOf(codeCount)
                            .divide(BigDecimal.valueOf(referenceCodeCount), 6, RoundingMode.HALF_UP);
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("referenceBasis", ResearchDatasetConstants.REFERENCE_BASIS);
            detail.put("prevCodeCount", prevCodeCount);
            detail.put("asOfNote", ResearchDatasetConstants.COVERAGE_ASOF_NOTE);
            out.add(new DailyCoverage(d, rowCount, codeCount, referenceCodeCount, ratio,
                    invalidCount, status, detail));
            prevCodeCount = codeCount;
            if (minCodeCount == null || codeCount < minCodeCount) minCodeCount = codeCount;
            if (maxCodeCount == null || codeCount > maxCodeCount) maxCodeCount = codeCount;
        }

        Map<String, Object> indexMap = new LinkedHashMap<>();
        Map<String, IndexCoverage> sortedIndexes = new TreeMap<>(
                indexCoverage == null ? Collections.emptyMap() : indexCoverage);
        for (IndexCoverage ic : sortedIndexes.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("rowCount", ic.rowCount());
            m.put("firstDate", ic.firstDate() == null ? null : ic.firstDate().toString());
            m.put("lastDate", ic.lastDate() == null ? null : ic.lastDate().toString());
            indexMap.put(ic.indexCode(), m);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("tradeDayCount", days.size());
        summary.put("daysWithoutStockBar", daysWithoutStockBar);
        summary.put("warnDayCount", warnDayCount);
        summary.put("failDayCount", failDayCount);
        summary.put("referenceCodeCount", referenceCodeCount);
        summary.put("referenceBasis", ResearchDatasetConstants.REFERENCE_BASIS);
        summary.put("minCodeCount", minCodeCount);
        summary.put("maxCodeCount", maxCodeCount);
        summary.put("indexCoverage", indexMap);
        return new Result(out, summary, days.size(), daysWithoutStockBar, warnDayCount, failDayCount);
    }
}