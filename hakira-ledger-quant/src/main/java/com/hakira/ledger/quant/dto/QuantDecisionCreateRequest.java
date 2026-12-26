package com.hakira.ledger.quant.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Map;

/** PHASE2-19 从一次 quant_rule_run 生成决策卡的请求。 */
@Data
@Schema(description = "PHASE2-19 决策卡创建请求：runId + 账户 + 总预算")
public class QuantDecisionCreateRequest {
    @Schema(description = "quant_rule_run 的 runId", example = "QRUN-20261223221053891405")
    private String runId;
    @Schema(description = "账户 ID", example = "SIM-001")
    private String accountId;
    @Schema(description = "总预算（元）", example = "100000")
    private BigDecimal totalBudget;
    @Schema(description = "最多取多少只，默认 10", example = "10")
    private Integer maxItems;
    @Schema(description = "退出政策；默认 {takeProfitNetPct:0.005, stopLossPct:0.03, ...}")
    private Map<String, Object> exitPolicy;
    @Schema(description = "决策备注/理由")
    private String note;
    @Schema(description = "预留实验 ID（≤40；A2 只存）")
    private String experimentId;
    @Schema(description = "显式回溯补录（历史 run.tradeDate!=today 必须 true）")
    private Boolean backfill;
    @Schema(description = "回溯原因（backfill=true 时 1..500 必填）")
    private String backfillReason;
}
