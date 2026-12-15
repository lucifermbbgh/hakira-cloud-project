package com.hakira.ledger.trade.dto.portfolio;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;
import java.util.List;

/**
 * 委托前风控检查结果（不落库）
 */
@Schema(description = "委托前风控检查结果（不落库）")
@Data
public class RiskCheckResponse {

    @Schema(description = "是否允许通过：violations 为空即 true", example = "true")
    private Boolean allowed;

    @Schema(description = "标的代码", example = "600000")
    private String code;

    @Schema(description = "方向", example = "BUY")
    private String side;

    @Schema(description = "数量", example = "1000")
    private Integer qty;

    @Schema(description = "委托价格（未传时取最新收盘价）", example = "10.31")
    private BigDecimal price;

    @Schema(description = "委托金额 = price × qty", example = "10310.00")
    private BigDecimal orderAmount;

    @Schema(description = "委托后该标的权重（买入时估算）", example = "0.1034")
    private BigDecimal singleWeightAfter;

    @Schema(description = "委托后总仓位（买入时估算）", example = "0.0482")
    private BigDecimal totalPositionAfter;

    @Schema(description = "违规项（为空表示通过）")
    private List<Violation> violations;
}
