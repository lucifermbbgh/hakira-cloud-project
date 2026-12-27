package com.hakira.ledger.quant.research.support;

import java.math.BigDecimal;
import java.math.MathContext;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE3-07 Universe 过滤（确定性顺序；每个代码只记第一个排除原因）。 */
public final class UniverseFilterEngine {
    private UniverseFilterEngine() {}

    public record Instrument(String code, String name, String market, String board, String assetType) {}

    public record Filters(boolean requireBarOnT, Set<String> excludeTradeStatuses, Set<String> markets,
                          Set<String> boards, BigDecimal minAvgAmount20) {}

    public record Result(List<Map<String, Object>> items, Map<String, Integer> excludedSummary,
                         int baseCount, int codeCount, int excludedCount) {}

    public static final List<String> REASONS = List.of(
            "NOT_IN_INSTRUMENT", "NOT_STOCK_ASSET", "MARKET_FILTER", "BOARD_FILTER",
            "NO_BAR_ON_T", "TRADE_STATUS_EXCLUDED", "INSUFFICIENT_HISTORY_FOR_AMOUNT20", "MIN_AVG_AMOUNT20");

    public static Result apply(List<String> baseCodes, Map<String, Instrument> instruments,
                               Map<String, String> memberIndustry, Set<String> barOnTCodes,
                               Map<String, String> tradeStatusOnT,
                               Map<String, Map<LocalDate, BigDecimal>> amounts20,
                               List<LocalDate> days20, Filters filters) {
        if (filters.minAvgAmount20() != null && (days20 == null || days20.size() != 20)) {
            throw ResearchSupport.bad("FILTER_LOOKBACK_INSUFFICIENT", "minAvgAmount20 需要 20 个开市日");
        }
        Map<String, Integer> summary = new LinkedHashMap<>();
        for (String r : REASONS) summary.put(r, 0);
        List<Map<String, Object>> items = new ArrayList<>();
        List<String> sortedCodes = new ArrayList<>(new java.util.TreeSet<>(baseCodes));
        for (String code : sortedCodes) {
            Instrument inst = instruments.get(code);
            String reason = null;
            if (inst == null) reason = "NOT_IN_INSTRUMENT";
            else if (!"STOCK".equals(inst.assetType())) reason = "NOT_STOCK_ASSET";
            else if (filters.markets() != null && !filters.markets().isEmpty() && !filters.markets().contains(inst.market())) reason = "MARKET_FILTER";
            else if (filters.boards() != null && !filters.boards().isEmpty() && !filters.boards().contains(inst.board())) reason = "BOARD_FILTER";
            else if (filters.requireBarOnT() && !barOnTCodes.contains(code)) reason = "NO_BAR_ON_T";
            else if (barOnTCodes.contains(code) && filters.excludeTradeStatuses() != null
                    && !filters.excludeTradeStatuses().isEmpty()) {
                String tsVal = tradeStatusOnT.get(code);
                if (tsVal != null && filters.excludeTradeStatuses().contains(tsVal)) reason = "TRADE_STATUS_EXCLUDED";
            }
            if (reason == null && filters.minAvgAmount20() != null) {
                Map<LocalDate, BigDecimal> am = amounts20 == null ? null : amounts20.get(code);
                boolean ok = am != null;
                if (ok) for (LocalDate d : days20) { if (am.get(d) == null) { ok = false; break; } }
                if (!ok) reason = "INSUFFICIENT_HISTORY_FOR_AMOUNT20";
                else {
                    BigDecimal sum = BigDecimal.ZERO;
                    for (LocalDate d : days20) sum = sum.add(am.get(d));
                    BigDecimal avg = sum.divide(BigDecimal.valueOf(20), MathContext.DECIMAL128);
                    if (avg.compareTo(filters.minAvgAmount20()) < 0) reason = "MIN_AVG_AMOUNT20";
                }
            }
            if (reason != null) { summary.merge(reason, 1, Integer::sum); continue; }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("code", code);
            item.put("name", inst.name());
            item.put("market", inst.market());
            item.put("board", inst.board());
            item.put("industryCode", memberIndustry == null ? null : memberIndustry.get(code));
            items.add(item);
        }
        int excluded = sortedCodes.size() - items.size();
        int sum = summary.values().stream().mapToInt(Integer::intValue).sum();
        if (sum != excluded) throw new IllegalStateException("universe excluded summary mismatch");
        return new Result(items, summary, sortedCodes.size(), items.size(), excluded);
    }
}