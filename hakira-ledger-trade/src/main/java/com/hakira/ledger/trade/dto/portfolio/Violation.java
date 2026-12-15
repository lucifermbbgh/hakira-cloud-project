package com.hakira.ledger.trade.dto.portfolio;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;

/**
 * 风控违规项
 */
@Schema(description = "风控违规项")
@Data
public class Violation {

    @Schema(description = "规则类型：MAX_SINGLE_WEIGHT 单标的超限 / MAX_TOTAL_POSITION 总仓位超限 / MAX_ORDER_AMOUNT 单笔委托超限 / STOP_LOSS 止损 / TAKE_PROFIT 止盈 / INSUFFICIENT_CASH 现金不足 / INSUFFICIENT_POSITION 持仓不足", example = "MAX_SINGLE_WEIGHT")
    private String ruleType;

    @Schema(description = "严重级别：HIGH / MEDIUM / LOW", example = "HIGH")
    private String severity;

    @Schema(description = "相关标的代码（组合级违规为空）", example = "600000")
    private String code;

    @Schema(description = "中文说明", example = "单标的权重 52.30% 超过上限 50.00%")
    private String message;

    @Schema(description = "指标值（比例 0~1，或金额）", example = "0.5230")
    private BigDecimal metricValue;

    @Schema(description = "阈值（比例或金额）", example = "0.5000")
    private BigDecimal limitValue;
}
