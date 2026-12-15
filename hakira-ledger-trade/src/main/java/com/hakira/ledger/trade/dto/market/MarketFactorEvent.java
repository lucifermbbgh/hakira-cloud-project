package com.hakira.ledger.trade.dto.market;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 复权因子变更点（内部查询用，来自 market_adjust_factor）。
 */
@Data
@Schema(description = "复权因子变更点")
public class MarketFactorEvent {

    @Schema(description = "变更生效日", example = "2024-07-18")
    private LocalDate tradeDate;

    @Schema(description = "乘以后复权因子（股票）；ETF 恒为 1", example = "16.1182559331")
    private BigDecimal factor;

    @Schema(description = "累计分红（ETF）", example = "0.669")
    private BigDecimal cumDividend;

    @Schema(description = "原因：EX_RIGHTS / DIVIDEND", example = "EX_RIGHTS")
    private String reason;
}
