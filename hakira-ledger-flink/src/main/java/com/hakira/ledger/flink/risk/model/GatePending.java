package com.hakira.ledger.flink.risk.model;

import java.io.Serializable;

/** CommitVisibilityGateFunction 状态：eventId -> 待确认提交可见的 AUDIT.TRADE_BOOKED。 */
public class GatePending implements Serializable {
    private static final long serialVersionUID = 1L;
    public String entryId;
    public String eventId;
    public String occurredAt;
    public String publishedAt;
    public String receivedAt;
    public long occurredAtEpochMs;
    public boolean lateArrival;
    public int attempt;
    public long deadlineMs;
    public String eventType = "AUDIT.TRADE_BOOKED";
}
