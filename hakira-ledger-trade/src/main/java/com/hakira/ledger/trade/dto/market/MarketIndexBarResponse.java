package com.hakira.ledger.trade.dto.market;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 指数日线查询响应（PHASE2-05）。
 */
@Data
@Schema(description = "指数日线查询结果")
public class MarketIndexBarResponse {

    @Schema(description = "指数代码", example = "000300")
    private String code;

    @Schema(description = "指数名称（来自 market_index；未知为空）", example = "沪深300")
    private String name;

    @Schema(description = "指数日线列表（按交易日升序）")
    private List<MarketIndexBarItem> items;
}
