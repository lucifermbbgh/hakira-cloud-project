package com.hakira.ledger.trade.dto.portfolio;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.util.List;

/**
 * 创建组合请求（可同时设置成分与风控限额）
 */
@Schema(description = "创建组合请求（可同时设置成分与风控限额）")
@Data
public class PortfolioCreateRequest {

    @Schema(description = "组合名称（同一账户下唯一）", example = "模拟组合-核心", requiredMode = Schema.RequiredMode.REQUIRED)
    private String name;

    @Schema(description = "交易账户（默认 SIM-001；须已存在）", example = "SIM-001")
    private String accountId;

    @Schema(description = "组合说明", example = "600000 40% / 510300 30% / 000001 20%")
    private String description;

    @Schema(description = "组合成分（可空，之后用 PUT /trade/portfolio/{portfolioId}/items 设置）")
    private List<PortfolioItemRequest> items;

    @Schema(description = "风控限额（可空；默认单标的 50%、总仓位 100%、单笔不限、不启用止盈止损）")
    private RiskLimitRequest riskLimit;
}
