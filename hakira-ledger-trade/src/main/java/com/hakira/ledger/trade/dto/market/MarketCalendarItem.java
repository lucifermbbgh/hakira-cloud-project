package com.hakira.ledger.trade.dto.market;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;

/**
 * 交易日历条目（PHASE2-05）。
 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "交易日历条目")
public class MarketCalendarItem {

    @Schema(description = "交易日", example = "2026-12-01")
    private LocalDate tradeDate;

    @Schema(description = "上一交易日", example = "2026-11-30")
    private LocalDate prevTradeDate;

    @Schema(description = "下一交易日", example = "2026-12-02")
    private LocalDate nextTradeDate;

    @Schema(description = "是否开市：1=交易日", example = "1")
    private Integer isOpen;
}
