package com.hakira.ledger.quant.alert.dto;

import lombok.Data;

/** PHASE3-03 B1 POST /quant/realtime/alerts/{alertId}/dispositions 请求体（未知字段忽略）。 */
@Data
public class DispositionRequest {
    private String action;
    private String requestId;
    private String note;
    private String owner;
    private String closeResult;
    private String reason;
    private String basis;
    private String duplicateOfAlertId;
    private String suppressedUntil;
    private String suppressionId;
    private String reviewDecision;
    private String reviewNote;
}
