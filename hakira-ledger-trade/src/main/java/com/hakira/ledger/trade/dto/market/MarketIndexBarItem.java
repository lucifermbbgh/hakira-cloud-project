package com.hakira.ledger.trade.dto.market;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 指数日线条目（PHASE2-05）。
 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "指数日线条目（不复权）")
public class MarketIndexBarItem {

    @Schema(description = "指数代码（6 位）：000001 上证指数、399001 深证成指、399006 创业板指、000300 沪深300、000905 中证500、000852 中证1000、000688 科创50、000016 上证50", example = "000300")
    private String indexCode;

    @Schema(description = "交易日", example = "2024-12-02")
    private LocalDate tradeDate;

    @Schema(description = "开盘点位", example = "3909.70")
    private BigDecimal open;

    @Schema(description = "最高点位", example = "3955.12")
    private BigDecimal high;

    @Schema(description = "最低点位", example = "3902.17")
    private BigDecimal low;

    @Schema(description = "收盘点位", example = "3947.63")
    private BigDecimal close;

    @Schema(description = "成交量（沿用数据源口径）", example = "19728978400")
    private Long volume;

    @Schema(description = "成交额（元）", example = "368591200000")
    private BigDecimal amount;

    @Schema(description = "采集批次号", example = "IDX-20261215144549-000300")
    private String batchId;
}
