package com.hakira.ledger.flink.risk.model;

import java.io.Serializable;

/** FillGraceFunction 状态：eventId -> 未到期 ORDER_FILLED。 */
public class PendingFill implements Serializable {
    private static final long serialVersionUID = 1L;
    public String eventId;
    public String fillId;
    public String occurredAt;
    public String publishedAt;
    public String receivedAt;
    public long occurredAtEpochMs;
    public String tradeDate;
    public String accountId;
    public String code;
    public String side;
    public String amount;
    public String fees;
    public long deadlineMs;
}
