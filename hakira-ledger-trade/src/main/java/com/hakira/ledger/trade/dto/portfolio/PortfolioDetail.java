package com.hakira.ledger.trade.dto.portfolio;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;
import java.util.List;

/**
 * 组合详情：目标权重、当前持仓、现金/权益与风控校验结果
 */
@Schema(description = "组合详情：目标权重、当前持仓、现金/权益与风控校验结果")
@Data
public class PortfolioDetail {

    @Schema(description = "组合ID", example = "PF-001")
    private String portfolioId;

    @Schema(description = "组合名称", example = "模拟组合-核心")
    private String name;

    @Schema(description = "交易账户", example = "SIM-001")
    private String accountId;

    @Schema(description = "状态", example = "ACTIVE")
    private String status;

    @Schema(description = "说明")
    private String description;

    @Schema(description = "账户现金（cash_total）", example = "184786.81")
    private BigDecimal cash;

    @Schema(description = "可用现金（cash_available）", example = "184786.81")
    private BigDecimal cashAvailable;

    @Schema(description = "持仓市值合计", example = "14690.00")
    private BigDecimal positionValue;

    @Schema(description = "总权益 = 现金 + 持仓市值", example = "199476.81")
    private BigDecimal equity;

    @Schema(description = "当前总仓位（持仓市值/总权益）", example = "0.0736")
    private BigDecimal totalPositionRatio;

    @Schema(description = "成分目标权重合计", example = "0.9000")
    private BigDecimal totalTargetWeight;

    @Schema(description = "成分（按目标权重/代码排序）：目标权重与当前持仓对照")
    private List<PortfolioItemView> items;

    @Schema(description = "组合外持仓（账户持有但不在成分中的标的）")
    private List<PortfolioItemView> otherPositions;

    @Schema(description = "当前生效风控限额")
    private RiskLimitView riskLimit;

    @Schema(description = "当前风控违规项（单标的超限/总仓位超限/止损/止盈）")
    private List<Violation> violations;
}
