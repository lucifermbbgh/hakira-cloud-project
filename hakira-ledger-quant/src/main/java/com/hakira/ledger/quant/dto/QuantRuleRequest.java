package com.hakira.ledger.quant.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/** PHASE2-18 量化规则创建/更新请求。 */
@Data
@Schema(description = "PHASE2-18 量化规则请求（TRIGGER=触发式 / SCORE=评分式）")
public class QuantRuleRequest {
    @Schema(description = "规则 ID（创建可空，后端生成；更新用 path）", example = "QR-MED-SCORE-V1")
    private String ruleId;
    @Schema(description = "规则名称", example = "医药趋势质量评分 v0.1")
    private String ruleName;
    @Schema(description = "规则类型：TRIGGER / SCORE", example = "SCORE")
    private String ruleType;
    @Schema(description = "触发式逻辑 AND / OR（默认 AND）", example = "AND")
    private String logicOp;
    @Schema(description = "行业节点 code；SW21-MED = 医药生物 L1 全部二级；也可指定某个二级", example = "SW21-MED")
    private String industryCode;
    @Schema(description = "说明")
    private String description;
    @Schema(description = "评分式取 TopN（默认 10）", example = "10")
    private Integer topN;
    @Schema(description = "DRAFT / ACTIVE（默认 DRAFT）", example = "DRAFT")
    private String status;
    @Schema(description = "规则项：触发条件 或 评分权重")
    private List<QuantRuleItemRequest> items;
}
