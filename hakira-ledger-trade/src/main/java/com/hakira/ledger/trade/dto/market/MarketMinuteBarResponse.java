package com.hakira.ledger.trade.dto.market;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.util.List;

/**
 * 分钟线查询响应（PHASE2-05）。
 */
@Data
@Schema(description = "分钟线查询结果")
public class MarketMinuteBarResponse {

    @Schema(description = "标的代码", example = "600000")
    private String code;

    @Schema(description = "标的名称（来自 market_instrument；未知标的为空）", example = "浦发银行")
    private String name;

    @Schema(description = "实际查询的交易日（未传 tradeDate 时取该标的该周期最近有数据的交易日；无数据为空）", example = "2026-12-15")
    private LocalDate tradeDate;

    @Schema(description = "周期（分钟）", example = "5")
    private Integer interval;

    @Schema(description = "分钟线列表（按 barTime 升序）")
    private List<MarketMinuteBarItem> items;
}
