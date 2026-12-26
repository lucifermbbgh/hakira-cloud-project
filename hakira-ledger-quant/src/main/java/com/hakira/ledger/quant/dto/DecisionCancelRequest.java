package com.hakira.ledger.quant.dto;

import lombok.Data;

/** PHASE3-06 A2 取消决策请求（DRAFT 可空；CONFIRMED 取消必须 reason）。 */
@Data
public class DecisionCancelRequest {
    private String reason;
}
