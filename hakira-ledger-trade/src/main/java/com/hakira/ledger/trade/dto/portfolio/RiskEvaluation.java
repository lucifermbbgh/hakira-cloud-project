package com.hakira.ledger.trade.dto.portfolio;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;
import java.util.List;

/**
 * 组合当前风控评估（限额/止损/止盈）
 */
@Schema(description = "组合当前风控评估（限额/止损/止盈）")
@Data
public class RiskEvaluation {

    @Schema(description = "组合ID", example = "PF-001")
    private String portfolioId;

    @Schema(description = "评估结论：OK（无违规）/ WARN（存在违规）", example = "OK")
    private String status;

    @Schema(description = "总权益", example = "199476.81")
    private BigDecimal equity;

    @Schema(description = "持仓市值", example = "14690.00")
    private BigDecimal positionValue;

    @Schema(description = "总仓位（持仓市值/总权益）", example = "0.0736")
    private BigDecimal totalPositionRatio;

    @Schema(description = "总仓位上限", example = "0.9000")
    private BigDecimal maxTotalPosition;

    @Schema(description = "单标的最大权重", example = "0.5000")
    private BigDecimal maxSingleWeight;

    @Schema(description = "违规项：MAX_SINGLE_WEIGHT / MAX_TOTAL_POSITION / STOP_LOSS / TAKE_PROFIT")
    private List<Violation> violations;

    @Schema(description = "评估口径说明", example = "权重 = 持仓市值/总权益；止损/止盈按 (最新收盘价-costPrice)/costPrice 与生效阈值比较")
    private String valuationNote;
}
