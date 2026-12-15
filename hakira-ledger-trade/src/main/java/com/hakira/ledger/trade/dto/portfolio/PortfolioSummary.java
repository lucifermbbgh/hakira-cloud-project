package com.hakira.ledger.trade.dto.portfolio;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * 组合列表项
 */
@Schema(description = "组合列表项")
@Data
public class PortfolioSummary {

    @Schema(description = "组合ID", example = "PF-001")
    private String portfolioId;

    @Schema(description = "组合名称", example = "模拟组合-核心")
    private String name;

    @Schema(description = "交易账户", example = "SIM-001")
    private String accountId;

    @Schema(description = "账户名称", example = "模拟账户")
    private String accountName;

    @Schema(description = "状态：ACTIVE / INACTIVE", example = "ACTIVE")
    private String status;

    @Schema(description = "说明", example = "示例组合")
    private String description;

    @Schema(description = "成分数量", example = "3")
    private Integer itemCount;
}
