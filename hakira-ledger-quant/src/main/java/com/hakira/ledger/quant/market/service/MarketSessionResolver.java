package com.hakira.ledger.quant.market.service;

import com.hakira.ledger.quant.market.mapper.MarketSummaryMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.Map;

/** PHASE3-04 B2 交易日历会话阶段（Asia/Shanghai；日历未覆盖 → UNKNOWN，不猜交易日）。 */
@Service
@RequiredArgsConstructor
public class MarketSessionResolver {
    private final MarketSummaryMapper summaryMapper;

    public Map<String, Object> resolve(LocalDateTime at) {
        LocalDate max = summaryMapper.selectCalendarMaxDate();
        LocalDate today = at.toLocalDate();
        Map<String, Object> out = new LinkedHashMap<>();
        if (max == null || today.isAfter(max)) {
            out.put("sessionPhase", "UNKNOWN");
            out.put("calendarCovered", false);
            return out;
        }
        out.put("calendarCovered", true);
        Integer isOpen = summaryMapper.selectCalendarIsOpen(today);
        if (isOpen == null || isOpen == 0) {
            out.put("sessionPhase", "NON_TRADING_DAY");
            return out;
        }
        LocalTime t = at.toLocalTime();
        String phase;
        if (t.isBefore(LocalTime.of(9, 30))) phase = "PRE_OPEN";
        else if (t.isBefore(LocalTime.of(11, 30))) phase = "OPEN";
        else if (t.isBefore(LocalTime.of(13, 0))) phase = "BREAK";
        else if (t.isBefore(LocalTime.of(15, 0))) phase = "OPEN";
        else phase = "AFTER_CLOSE";
        out.put("sessionPhase", phase);
        return out;
    }
}
