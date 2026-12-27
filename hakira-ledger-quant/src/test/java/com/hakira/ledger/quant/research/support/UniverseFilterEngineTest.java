package com.hakira.ledger.quant.research.support;

import com.hakira.ledger.quant.SurefireWarmupBase;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class UniverseFilterEngineTest extends SurefireWarmupBase {
    private static UniverseFilterEngine.Instrument inst(String code, String market, String board, String asset) {
        return new UniverseFilterEngine.Instrument(code, "N" + code, market, board, asset);
    }

    @Test
    void filtersInFixedOrderAndSummaryAddsUp() {
        Map<String, UniverseFilterEngine.Instrument> instruments = new LinkedHashMap<>();
        instruments.put("A", inst("A", "SSE", "主板", "STOCK"));
        instruments.put("B", inst("B", "SZSE", "创业板", "STOCK"));
        instruments.put("C", inst("C", "SSE", "主板", "STOCK"));
        instruments.put("D", inst("D", "SSE", "主板", "STOCK"));
        instruments.put("F", inst("F", "SSE", "主板", "ETF"));
        Set<String> bar = Set.of("A", "B", "C", "F");
        Map<String, String> ts = Map.of("A", "NORMAL", "B", "SUSPENDED", "C", "LIMIT_UP", "F", "NORMAL");
        UniverseFilterEngine.Filters f = new UniverseFilterEngine.Filters(true, Set.of("SUSPENDED"), null, null, null);
        UniverseFilterEngine.Result r = UniverseFilterEngine.apply(List.of("A", "B", "C", "D", "E", "F"), instruments,
                Map.of(), bar, ts, null, null, f);
        assertEquals(6, r.baseCount()); assertEquals(2, r.codeCount()); assertEquals(4, r.excludedCount());
        assertEquals(1, r.excludedSummary().get("NOT_IN_INSTRUMENT"));
        assertEquals(1, r.excludedSummary().get("NOT_STOCK_ASSET"));
        assertEquals(1, r.excludedSummary().get("NO_BAR_ON_T"));
        assertEquals(1, r.excludedSummary().get("TRADE_STATUS_EXCLUDED"));
        assertEquals(List.of("A", "C"), r.items().stream().map(i -> i.get("code")).toList());
        int sum = r.excludedSummary().values().stream().mapToInt(Integer::intValue).sum();
        assertEquals(r.excludedCount(), sum);
    }

    @Test
    void marketBoardAndMinAvgAmountFilters() {
        Map<String, UniverseFilterEngine.Instrument> instruments = new LinkedHashMap<>();
        instruments.put("A", inst("A", "SSE", "主板", "STOCK"));
        instruments.put("B", inst("B", "SZSE", "创业板", "STOCK"));
        LocalDate base = LocalDate.of(2026, 1, 1);
        List<LocalDate> days = new ArrayList<>();
        for (int i = 0; i < 20; i++) days.add(base.plusDays(i));
        Map<LocalDate, BigDecimal> aAmt = new LinkedHashMap<>();
        for (LocalDate d : days) aAmt.put(d, BigDecimal.valueOf(60));
        Map<LocalDate, BigDecimal> bAmt = new LinkedHashMap<>();
        for (int i = 0; i < 20; i++) bAmt.put(days.get(i), i == 19 ? null : BigDecimal.valueOf(100));
        UniverseFilterEngine.Filters f = new UniverseFilterEngine.Filters(false, Set.of(), null, Set.of("主板"), BigDecimal.valueOf(50));
        UniverseFilterEngine.Result r = UniverseFilterEngine.apply(List.of("A", "B"), instruments, Map.of(),
                Set.of(), Map.of(), Map.of("A", aAmt, "B", bAmt), days, f);
        assertEquals(1, r.codeCount()); assertEquals("A", r.items().get(0).get("code"));
        assertEquals(1, r.excludedSummary().get("BOARD_FILTER"));
        UniverseFilterEngine.Filters f2 = new UniverseFilterEngine.Filters(false, Set.of(), null, null, BigDecimal.valueOf(50));
        UniverseFilterEngine.Result r2 = UniverseFilterEngine.apply(List.of("A", "B"), instruments, Map.of(),
                Set.of(), Map.of(), Map.of("A", aAmt, "B", bAmt), days, f2);
        assertEquals(1, r2.excludedSummary().get("INSUFFICIENT_HISTORY_FOR_AMOUNT20"));
        UniverseFilterEngine.Filters f3 = new UniverseFilterEngine.Filters(false, Set.of(), null, null, BigDecimal.valueOf(70));
        UniverseFilterEngine.Result r3 = UniverseFilterEngine.apply(List.of("A"), instruments, Map.of(),
                Set.of(), Map.of(), Map.of("A", aAmt), days, f3);
        assertEquals(1, r3.excludedSummary().get("MIN_AVG_AMOUNT20"));
    }
}
