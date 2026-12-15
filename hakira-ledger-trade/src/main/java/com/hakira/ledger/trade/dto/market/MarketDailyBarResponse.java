package com.hakira.ledger.trade.dto.market;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * 日线查询响应（PHASE2-05）。
 */
@Data
@Schema(description = "日线查询结果")
public class MarketDailyBarResponse {

    @Schema(description = "标的代码", example = "600000")
    private String code;

    @Schema(description = "标的名称（来自 market_instrument；未知标的为空）", example = "浦发银行")
    private String name;

    @Schema(description = "复权方式：none=不复权 / qfq=前复权 / hfq=后复权", example = "hfq")
    private String adjust;

    @Schema(description = "日线列表（按交易日升序）")
    private List<MarketDailyBarItem> items;
}
