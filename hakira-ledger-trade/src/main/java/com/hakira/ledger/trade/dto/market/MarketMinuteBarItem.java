package com.hakira.ledger.trade.dto.market;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;

/**
 * 分钟线条目（PHASE2-05）。
 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "分钟线行情条目")
public class MarketMinuteBarItem {

    @Schema(description = "标的代码", example = "600000")
    private String code;

    @Schema(description = "交易日", example = "2026-12-15")
    private LocalDate tradeDate;

    @Schema(description = "K 线结束时间（HH:MM:SS，5 分钟线为 09:35、09:40…15:00）", example = "14:50:00")
    private LocalTime barTime;

    @Schema(description = "周期（分钟）：1/5/15/30/60", example = "5")
    private Integer intervalMin;

    @Schema(description = "开盘价（元）", example = "10.3600")
    private BigDecimal open;

    @Schema(description = "最高价（元）", example = "10.3600")
    private BigDecimal high;

    @Schema(description = "最低价（元）", example = "10.3300")
    private BigDecimal low;

    @Schema(description = "收盘价（元）", example = "10.3400")
    private BigDecimal close;

    @Schema(description = "成交量（股）", example = "548300")
    private Long volume;

    @Schema(description = "成交额（元）", example = "5671886.01")
    private BigDecimal amount;

    @Schema(description = "采集批次号", example = "MIN-20261215144606-600000")
    private String batchId;
}
