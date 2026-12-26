package com.hakira.ledger.quant.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** PHASE3-06 A2 手工决策创建请求。 */
@Data
@Schema(description = "PHASE3-06 A2 手工决策创建请求")
public class QuantDecisionManualCreateRequest {
    private String accountId;
    private String decisionDate;
    private String dataCutoff;
    private BigDecimal totalBudget;
    private Map<String, Object> exitPolicy;
    private String note;
    private String experimentId;
    private Boolean backfill;
    private String backfillReason;
    private List<Item> items;
    private DecisionMemoRequest memo;
    private List<SourceRef> sourceRefs;

    @Data
    public static class Item {
        private String code;
        private Integer plannedQty;
        private BigDecimal targetWeight;
        private String note;
    }

    @Data
    public static class SourceRef {
        private String type;
        private String id;
    }
}
