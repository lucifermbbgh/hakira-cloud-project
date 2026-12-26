package com.hakira.ledger.quant.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/** PHASE3-06 A2 决策说明书（a2-memo-v1）请求；DRAFT 全量替换，确认冻结。 */
@Data
@Schema(description = "PHASE3-06 决策说明书请求")
public class DecisionMemoRequest {
    private String question;
    private String thesis;
    private List<String> assumptions;
    private List<String> evidence;
    private List<String> invalidation;
    private List<Alternative> alternatives;
    private List<String> risks;
    private String note;

    @Data
    public static class Alternative {
        private String code;
        private String reason;
    }
}
