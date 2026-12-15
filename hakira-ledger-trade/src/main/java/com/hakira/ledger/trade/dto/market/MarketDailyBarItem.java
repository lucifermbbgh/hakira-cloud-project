package com.hakira.ledger.trade.dto.market;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 日线行情条目（PHASE2-05）。复权时 open/high/low/close/preClose 按 adjust 口径换算。
 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "日线行情条目（价格默认未复权；adjust=qfq/hfq 时为已复权价）")
public class MarketDailyBarItem {

    @Schema(description = "标的代码", example = "600000")
    private String code;

    @Schema(description = "交易日", example = "2024-12-02")
    private LocalDate tradeDate;

    @Schema(description = "开盘价（元）", example = "9.4500")
    private BigDecimal open;

    @Schema(description = "最高价（元）", example = "9.5000")
    private BigDecimal high;

    @Schema(description = "最低价（元）", example = "9.3700")
    private BigDecimal low;

    @Schema(description = "收盘价（元）", example = "9.4900")
    private BigDecimal close;

    @Schema(description = "前收盘价（元）：上一未复权收盘；除权除息日按复权因子折算", example = "9.4600")
    private BigDecimal preClose;

    @Schema(description = "成交量（股）", example = "46604260")
    private Long volume;

    @Schema(description = "成交额（元）", example = "440070881.00")
    private BigDecimal amount;

    @Schema(description = "换手率（百分比）；ETF 或数据源未提供时为空", example = "0.158776")
    private BigDecimal turnoverRate;

    @Schema(description = "交易状态：NORMAL / LIMIT_UP（涨停）/ LIMIT_DOWN（跌停）；停牌日无数据行", example = "NORMAL")
    private String tradeStatus;

    @Schema(description = "本次查询生效的乘以后复权因子（仅股票、adjust≠none 时返回；按日期向前生效）", example = "16.1182559331")
    private BigDecimal adjustFactor;

    @Schema(description = "截至查询日的累计分红（仅 ETF、adjust≠none 时返回；加法复权用）", example = "0.669")
    private BigDecimal cumDividend;

    @Schema(description = "采集批次号（原始快照可追溯）", example = "DAY-20261215104356-600000")
    private String batchId;
}
