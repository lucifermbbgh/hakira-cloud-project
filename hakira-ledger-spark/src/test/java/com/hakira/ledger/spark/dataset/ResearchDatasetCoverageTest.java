package com.hakira.ledger.spark.dataset;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 详设 v1.2 §4.4 逐日覆盖：80% 边界、FAIL/WARN/PASS、summary 与 indexCoverage。 */
class ResearchDatasetCoverageTest {
    private static LocalDate d(int day) { return LocalDate.of(2026, 12, day); }

    @Test
    void boundariesStatusDetailSummaryAndIndexCoverage() {
        List<LocalDate> open = List.of(d(21), d(22), d(23), d(24), d(25));
        Map<LocalDate, Long> rows = new HashMap<>();
        Map<LocalDate, Integer> codes = new HashMap<>();
        Map<LocalDate, Integer> invalid = new HashMap<>();
        rows.put(d(21), 100L); codes.put(d(21), 100);
        rows.put(d(22), 80L); codes.put(d(22), 80); invalid.put(d(22), 1);
        rows.put(d(23), 63L); codes.put(d(23), 63);
        rows.put(d(24), 0L); codes.put(d(24), 0);
        rows.put(d(25), 50L); codes.put(d(25), 50); invalid.put(d(25), 2);
        Map<String, ResearchDatasetCoverage.IndexCoverage> idx = new LinkedHashMap<>();
        idx.put("000688", new ResearchDatasetCoverage.IndexCoverage("000688", 2, d(21), d(22)));
        idx.put("000300", new ResearchDatasetCoverage.IndexCoverage("000300", 5, d(21), d(25)));

        ResearchDatasetCoverage.Result r = ResearchDatasetCoverage.compute(open, rows, codes, invalid,
                200, idx);
        assertEquals(5, r.days().size());
        assertEquals("PASS", r.days().get(0).status()); // 首日无 prev
        assertEquals("PASS", r.days().get(1).status()); // 80 = 80% 边界不降级
        assertEquals("WARN", r.days().get(2).status()); // 63 < 64
        assertEquals("FAIL", r.days().get(3).status()); // 无 bar
        assertEquals("PASS", r.days().get(4).status()); // prev=0 不再触发降级
        assertEquals(1, r.warnDayCount());
        assertEquals(1, r.failDayCount());
        assertEquals(1, r.daysWithoutStockBar());
        assertEquals(5, r.tradeDayCount());

        assertEquals(new BigDecimal("0.500000"), r.days().get(0).coverageRatio());
        assertEquals(new BigDecimal("0.400000"), r.days().get(1).coverageRatio());
        assertEquals(new BigDecimal("0.315000"), r.days().get(2).coverageRatio());
        assertEquals(new BigDecimal("0.000000"), r.days().get(3).coverageRatio());
        assertEquals(1, r.days().get(1).invalidRowCount());
        assertEquals(2, r.days().get(4).invalidRowCount());
        assertEquals(200, r.days().get(0).referenceCodeCount());
        assertNull(r.days().get(0).detail().get("prevCodeCount"));
        assertEquals(100, r.days().get(1).detail().get("prevCodeCount"));
        assertEquals(80, r.days().get(2).detail().get("prevCodeCount"));
        assertEquals(63, r.days().get(3).detail().get("prevCodeCount"));
        assertEquals(0, r.days().get(4).detail().get("prevCodeCount"));
        assertEquals("CURRENT_INSTRUMENT_TABLE_SURVIVORSHIP_BIASED",
                r.days().get(0).detail().get("referenceBasis"));
        assertEquals("coverage vs current instrument table, not historical listing count",
                r.days().get(0).detail().get("asOfNote"));

        Map<String, Object> s = r.summary();
        assertEquals(5, s.get("tradeDayCount"));
        assertEquals(1, s.get("daysWithoutStockBar"));
        assertEquals(1, s.get("warnDayCount"));
        assertEquals(1, s.get("failDayCount"));
        assertEquals(200, s.get("referenceCodeCount"));
        assertEquals("CURRENT_INSTRUMENT_TABLE_SURVIVORSHIP_BIASED", s.get("referenceBasis"));
        assertEquals(0, s.get("minCodeCount"));
        assertEquals(100, s.get("maxCodeCount"));
        @SuppressWarnings("unchecked")
        Map<String, Object> indexCoverage = (Map<String, Object>) s.get("indexCoverage");
        assertEquals(List.of("000300", "000688"), List.copyOf(indexCoverage.keySet()));
        @SuppressWarnings("unchecked")
        Map<String, Object> i300 = (Map<String, Object>) indexCoverage.get("000300");
        assertEquals(5L, i300.get("rowCount"));
        assertEquals("2026-12-21", i300.get("firstDate"));
        assertEquals("2026-12-25", i300.get("lastDate"));
    }

    @Test
    void exactEightyPercentBoundaryIsPassAndJustBelowIsWarn() {
        List<LocalDate> open = List.of(d(21), d(22), d(23));
        Map<LocalDate, Long> rows = Map.of(d(21), 5L, d(22), 4L, d(23), 3L);
        Map<LocalDate, Integer> codes = Map.of(d(21), 5, d(22), 4, d(23), 3);
        ResearchDatasetCoverage.Result r = ResearchDatasetCoverage.compute(open, rows, codes,
                new HashMap<>(), 10, new HashMap<>());
        assertEquals("PASS", r.days().get(1).status()); // 4 = 80% * 5
        assertEquals("WARN", r.days().get(2).status()); // 3 < 80% * 4 = 3.2
    }

    @Test
    void emptyOpenDaysAndZeroReferenceYieldNulls() {
        ResearchDatasetCoverage.Result empty = ResearchDatasetCoverage.compute(List.of(),
                new HashMap<>(), new HashMap<>(), new HashMap<>(), 0, new HashMap<>());
        assertTrue(empty.days().isEmpty());
        assertEquals(0, empty.tradeDayCount());
        assertNull(empty.summary().get("minCodeCount"));
        assertNull(empty.summary().get("maxCodeCount"));
        assertEquals(0, empty.summary().get("referenceCodeCount"));
        ResearchDatasetCoverage.Result zeroRef = ResearchDatasetCoverage.compute(List.of(d(21)),
                Map.of(d(21), 1L), Map.of(d(21), 1), new HashMap<>(), 0, new HashMap<>());
        assertNull(zeroRef.days().get(0).coverageRatio());
        assertEquals(0, zeroRef.days().get(0).referenceCodeCount());
    }
}