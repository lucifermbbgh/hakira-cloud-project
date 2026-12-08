package com.hakira.ledger.trade.dto;

import lombok.Data;

import java.math.BigDecimal;

/**
 * 成交事件（ORDER_FILLED 的 data 部分）
 */
@Data
public class FillEventRequest {
    private String eventId;
    private String fillId;
    private String orderId;
    private String accountId;
    private String code;
    private String side;        // BUY / SELL
    private BigDecimal price;
    private Integer qty;
    private BigDecimal amount;
    private BigDecimal commission;
    private BigDecimal stampDuty;
    private BigDecimal transferFee;
    private String tradeDate;   // yyyy-MM-dd
}
