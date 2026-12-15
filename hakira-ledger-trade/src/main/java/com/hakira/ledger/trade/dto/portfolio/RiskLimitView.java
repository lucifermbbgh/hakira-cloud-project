package com.hakira.ledger.trade.dto.portfolio;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;

/**
 * 组合风控限额（当前生效值）
 */
@Schema(description = "组合风控限额（当前生效值）")
@Data
public class RiskLimitView {

    @Schema(description = "单标的最大权重（0~1）", example = "0.5000")
    private BigDecimal maxSingleWeight;

    @Schema(description = "总仓位上限（0~1）", example = "0.9000")
    private BigDecimal maxTotalPosition;

    @Schema(description = "单笔委托金额上限（元）；为空表示不限", example = "50000.00")
    private BigDecimal maxOrderAmount;

    @Schema(description = "组合默认止损阈值（负值）", example = "-0.0800")
    private BigDecimal defaultStopLossPct;

    @Schema(description = "组合默认止盈阈值（正值）", example = "0.1500")
    private BigDecimal defaultTakeProfitPct;

    @Schema(description = "更新时间", example = "2026-12-16T00:30:00")
    private String updatedAt;
}
