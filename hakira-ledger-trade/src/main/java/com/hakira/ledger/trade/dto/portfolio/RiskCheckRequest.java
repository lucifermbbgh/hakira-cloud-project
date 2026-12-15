package com.hakira.ledger.trade.dto.portfolio;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;

/**
 * 委托前风控检查请求（不落库，试算）
 */
@Schema(description = "委托前风控检查请求（不落库，试算）")
@Data
public class RiskCheckRequest {

    @Schema(description = "标的代码", example = "600000", requiredMode = Schema.RequiredMode.REQUIRED)
    private String code;

    @Schema(description = "方向：BUY / SELL", example = "BUY", requiredMode = Schema.RequiredMode.REQUIRED)
    private String side;

    @Schema(description = "数量（须为正，且为最小交易单位整数倍）", example = "1000", requiredMode = Schema.RequiredMode.REQUIRED)
    private Integer qty;

    @Schema(description = "价格；为空时取最新收盘价", example = "10.31")
    private BigDecimal price;
}
