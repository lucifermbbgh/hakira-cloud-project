package com.hakira.ledger.trade.dto.order;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;

/** 改单请求（PHASE2-12）：仅 NEW / PARTIALLY_FILLED 可改；qty 必须大于已成交数量。 */
@Schema(description = "改单请求（PHASE2-12）")
@Data
public class OrderAmendRequest {

    @Schema(description = "新的限价（仅 LIMIT 可改），正数", example = "4.01")
    private BigDecimal price;

    @Schema(description = "新的委托数量（须为 lot 倍数且 > filled_qty）", example = "200")
    private Integer qty;

    @Schema(description = "仅用于检测非法改绑：decisionId 只能在创建时设置，非空将返回 1000")
    private String decisionId;
}
