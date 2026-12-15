package com.hakira.ledger.trade.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;

/**
 * 成交事件（ORDER_FILLED 的 data 部分）
 */
@Data
@Schema(description = "成交事件请求体（POST /trade/fills）")
public class FillEventRequest {

    @Schema(description = "事件 ID（事件化重放用，当前可为空）", example = "EVT-20260106-0001")
    private String eventId;

    @Schema(description = "成交 ID（幂等键：重复投递返回原凭证）", example = "FILL-20260106-000001")
    private String fillId;

    @Schema(description = "委托 ID", example = "ORD-20260105-000001")
    private String orderId;

    @Schema(description = "账户 ID", example = "SIM-001")
    private String accountId;

    @Schema(description = "标的代码", example = "600000")
    private String code;

    @Schema(description = "方向：BUY=买入 / SELL=卖出", example = "BUY")
    private String side;

    @Schema(description = "成交价格（元）", example = "9.90")
    private BigDecimal price;

    @Schema(description = "成交数量（股，必须为正）", example = "1000")
    private Integer qty;

    @Schema(description = "成交金额（元）", example = "9900.00")
    private BigDecimal amount;

    @Schema(description = "佣金（元）", example = "5.00")
    private BigDecimal commission;

    @Schema(description = "印花税（元）", example = "0.00")
    private BigDecimal stampDuty;

    @Schema(description = "过户费（元）", example = "0.10")
    private BigDecimal transferFee;

    @Schema(description = "成交日期 yyyy-MM-dd", example = "2026-01-06")
    private String tradeDate;
}
