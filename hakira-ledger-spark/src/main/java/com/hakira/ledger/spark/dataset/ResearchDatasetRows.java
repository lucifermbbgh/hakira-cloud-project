package com.hakira.ledger.spark.dataset;

import java.math.BigDecimal;
import java.time.LocalDate;

/** DatasetVersion 三组件的行模型（字段与 market_daily_bar / market_calendar / market_index_bar 对齐）。 */
public final class ResearchDatasetRows {
    private ResearchDatasetRows() {}

    public record DailyBarRow(String code, LocalDate tradeDate, BigDecimal open, BigDecimal high,
                              BigDecimal low, BigDecimal close, BigDecimal preClose, Long volume,
                              BigDecimal amount, BigDecimal turnoverRate, String tradeStatus) {}

    public record CalendarRow(LocalDate tradeDate, LocalDate prevTradeDate, LocalDate nextTradeDate,
                              Integer isOpen) {}

    public record IndexBarRow(String indexCode, LocalDate tradeDate, BigDecimal open, BigDecimal high,
                              BigDecimal low, BigDecimal close, Long volume, BigDecimal amount) {}
}
