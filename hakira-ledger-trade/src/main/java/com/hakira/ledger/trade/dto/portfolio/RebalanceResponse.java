package com.hakira.ledger.trade.dto.portfolio;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;
import java.util.List;

/**
 * 组合再平衡建议（按目标权重与最新价，按手取整）
 */
@Schema(description = "组合再平衡建议（按目标权重与最新价，按手取整）")
@Data
public class RebalanceResponse {

    @Schema(description = "组合ID", example = "PF-001")
    private String portfolioId;

    @Schema(description = "总权益（现金 + 持仓市值）", example = "199476.81")
    private BigDecimal equity;

    @Schema(description = "账户现金", example = "184786.81")
    private BigDecimal cash;

    @Schema(description = "成分目标权重合计", example = "0.9000")
    private BigDecimal totalTargetWeight;

    @Schema(description = "建议买入金额合计（估算，未计费用）", example = "80000.00")
    private BigDecimal buyAmount;

    @Schema(description = "建议卖出金额合计（估算，未计费用）", example = "0.00")
    private BigDecimal sellAmount;

    @Schema(description = "剩余现金（现金 − 买入金额；为负表示需减仓）", example = "104786.81")
    private BigDecimal remainingCash;

    @Schema(description = "调仓建议（仅列 targetQty 与当前持仓不一致的标的；side：BUY/SELL）")
    private List<Suggestion> suggestions;

    @Data
    @Schema(description = "单条调仓建议")
    public static class Suggestion {
        @Schema(description = "标的代码", example = "600000")
        private String code;

        @Schema(description = "标的名称", example = "浦发银行")
        private String name;

        @Schema(description = "最新价格", example = "10.3100")
        private BigDecimal price;

        @Schema(description = "当前持仓数量", example = "1000")
        private Integer currentQty;

        @Schema(description = "目标权重（0~1）", example = "0.4000")
        private BigDecimal targetWeight;

        @Schema(description = "目标持仓数量（按手取整）", example = "7700")
        private Integer targetQty;

        @Schema(description = "建议调仓数量 = targetQty − currentQty（正买负卖）", example = "6700")
        private Integer deltaQty;

        @Schema(description = "方向：BUY / SELL", example = "BUY")
        private String side;

        @Schema(description = "预计成交金额（|deltaQty|×price，未计费用）", example = "69077.00")
        private BigDecimal amount;
    }
}
