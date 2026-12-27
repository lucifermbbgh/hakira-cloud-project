package com.hakira.ledger.quant.automation.gate;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** 日历读端口（由 Repository 实现/注入；测试可实现固定日历）。 */
public interface CalendarPort {
    /** 下一个开市日；无则 null。 */
    LocalDate nextTradingDay(LocalDate d);
    /** nextTradingDay(d) 09:30；无则 null。 */
    LocalDateTime executionOpen(LocalDate d);
}
