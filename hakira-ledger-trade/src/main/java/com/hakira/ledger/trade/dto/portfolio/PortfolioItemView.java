package com.hakira.ledger.trade.dto.portfolio;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;

/**
 * 组合成分视图：目标权重 vs 当前持仓与止盈止损状态
 */
@Schema(description = "组合成分视图：目标权重 vs 当前持仓与止盈止损状态")
@Data
public class PortfolioItemView {

    @Schema(description = "标的代码", example = "600000")
    private String code;

    @Schema(description = "标的名称", example = "浦发银行")
    private String name;

    @Schema(description = "目标权重（0~1；非成分持仓为空）", example = "0.4000")
    private BigDecimal targetWeight;

    @Schema(description = "当前权重（持仓市值/总权益，0~1）", example = "0.0518")
    private BigDecimal currentWeight;

    @Schema(description = "当前持仓数量", example = "1000")
    private Integer quantity;

    @Schema(description = "当前可卖数量（T+1 可用，trade_position.qty_available）", example = "1000")
    private Integer qtyAvailable;

    @Schema(description = "持仓成本单价", example = "9.215000")
    private BigDecimal costPrice;

    @Schema(description = "当前价格：最新日线收盘价，无行情时取持仓最后价；无价格为空", example = "10.3100")
    private BigDecimal price;

    @Schema(description = "持仓市值（数量×当前价格）", example = "10310.00")
    private BigDecimal marketValue;

    @Schema(description = "浮动盈亏比例（(price-costPrice)/costPrice；无持仓为空）", example = "0.1188")
    private BigDecimal pnlPct;

    @Schema(description = "生效止损阈值（成分优先，否则组合默认；负值）", example = "-0.0800")
    private BigDecimal stopLossPct;

    @Schema(description = "生效止盈阈值（成分优先，否则组合默认；正值）", example = "0.1500")
    private BigDecimal takeProfitPct;

    @Schema(description = "是否触发止损（pnlPct ≤ 止损阈值）", example = "false")
    private Boolean stopLossTriggered;

    @Schema(description = "是否触发止盈（pnlPct ≥ 止盈阈值）", example = "false")
    private Boolean takeProfitTriggered;
}
