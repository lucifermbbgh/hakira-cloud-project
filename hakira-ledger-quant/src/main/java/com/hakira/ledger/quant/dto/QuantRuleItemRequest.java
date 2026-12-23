package com.hakira.ledger.quant.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;

/** 规则项：TRIGGER 用 operator/threshold1(+threshold2)，SCORE 用 weight。 */
@Data
@Schema(description = "PHASE2-18 量化规则项")
public class QuantRuleItemRequest {
    @Schema(description = "指标 code（quant_metric）", example = "RSI14")
    private String metricCode;
    @Schema(description = "触发运算符：> >= < <= BETWEEN", example = "<")
    private String operator;
    @Schema(description = "阈值 1（TRIGGER）", example = "70")
    private BigDecimal threshold1;
    @Schema(description = "阈值 2（BETWEEN 用）", example = "80")
    private BigDecimal threshold2;
    @Schema(description = "评分权重（SCORE）", example = "30")
    private BigDecimal weight;
}
