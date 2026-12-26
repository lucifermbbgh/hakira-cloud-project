package com.hakira.ledger.trade.dto.order;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 创建委托请求（PHASE2-10）
 */
@Schema(description = "创建委托请求（PHASE2-10 委托管理）")
@Data
public class OrderCreateRequest {

    @Schema(description = "模拟账户 ID（默认 SIM-001）", example = "SIM-001")
    private String accountId;

    @Schema(description = "风控组合 ID（可选；传入则在创建前做委托前风控试算，不通过拒绝创建）", example = "PF-PAPER")
    private String portfolioId;

    @Schema(description = "标的代码", example = "510300", requiredMode = Schema.RequiredMode.REQUIRED)
    private String code;

    @Schema(description = "方向：BUY / SELL", example = "BUY", requiredMode = Schema.RequiredMode.REQUIRED)
    private String side;

    @Schema(description = "数量（须为正且是最小交易单位整数倍）", example = "100", requiredMode = Schema.RequiredMode.REQUIRED)
    private Integer qty;

    @Schema(description = "委托类型：MARKET 市价单（默认）/ LIMIT 限价单；市价单按执行日开盘价成交", example = "MARKET")
    private String orderType;

    @Schema(description = "限价（orderType=LIMIT 时必填）", example = "4.00")
    private BigDecimal price;

    @Schema(description = "有效期：GTC 撤销前有效（默认）/ DAY 当日有效", example = "GTC")
    private String tif;

    @Schema(description = "策略名称（可选；非空时来源记为 STRATEGY）", example = "etf_momentum")
    private String strategy;

    @Schema(description = "委托交易日 yyyy-MM-dd（默认今天；撮合按该日开盘/限价触达）", example = "2026-12-14")
    private String tradeDate;

    @Schema(description = "执行时机（PHASE3-01）：NEXT_OPEN=信号日下一交易日开盘成交（只支持该值）；空=legacy 既有行为（tradeDate 即执行日，tif 默认 GTC，portfolioId 可选）", example = "NEXT_OPEN")
    private String executionPolicy;

    @Schema(description = "信号日 T yyyy-MM-dd（executionPolicy=NEXT_OPEN 时必填，须为交易日；后端按 market_calendar 计算下一交易日作为执行日）", example = "2026-12-25")
    private String signalDate;

    @Schema(description = "PHASE3-06 A2 显式关联的量化决策 ID（可选；仅创建时写入，之后不可改；须 CONFIRMED）", example = "QD-...")
    private String decisionId;
}
