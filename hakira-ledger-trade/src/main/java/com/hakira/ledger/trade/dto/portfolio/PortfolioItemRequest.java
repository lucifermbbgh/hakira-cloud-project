package com.hakira.ledger.trade.dto.portfolio;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;

/**
 * 组合成分（目标权重与止损/止盈阈值）
 */
@Schema(description = "组合成分（目标权重与止损/止盈阈值）")
@Data
public class PortfolioItemRequest {

    @Schema(description = "标的代码（须在行情标的或交易标的字典中存在）", example = "600000", requiredMode = Schema.RequiredMode.REQUIRED)
    private String code;

    @Schema(description = "目标权重（0~1）；同一组合全部成分合计不得超过总仓位上限", example = "0.4000")
    private BigDecimal targetWeight;

    @Schema(description = "止损阈值（负值，-1~0）；为空则用组合默认值", example = "-0.0800")
    private BigDecimal stopLossPct;

    @Schema(description = "止盈阈值（正值）；为空则用组合默认值", example = "0.1500")
    private BigDecimal takeProfitPct;
}
