package com.hakira.ledger.trade.dto.portfolio;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;

/**
 * 组合风控限额（设置/更新）
 */
@Schema(description = "组合风控限额（设置/更新）")
@Data
public class RiskLimitRequest {

    @Schema(description = "单标的最大权重（0~1，如 0.5=50%）；任一成分目标权重不得超过该值", example = "0.5000")
    private BigDecimal maxSingleWeight;

    @Schema(description = "总仓位上限（0~1，持仓市值/总权益）；成分目标权重合计不得超过该值", example = "0.9000")
    private BigDecimal maxTotalPosition;

    @Schema(description = "单笔委托金额上限（元）；为空表示不限", example = "50000.00")
    private BigDecimal maxOrderAmount;

    @Schema(description = "组合默认止损阈值（负值，如 -0.08=-8%）；为空表示不做止损检查", example = "-0.0800")
    private BigDecimal defaultStopLossPct;

    @Schema(description = "组合默认止盈阈值（正值，如 0.15=15%）；为空表示不做止盈检查", example = "0.1500")
    private BigDecimal defaultTakeProfitPct;
}
