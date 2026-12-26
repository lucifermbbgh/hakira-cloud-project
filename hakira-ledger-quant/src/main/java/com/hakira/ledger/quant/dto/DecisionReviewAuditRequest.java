package com.hakira.ledger.quant.dto;

import lombok.Data;

import java.util.List;

/** PHASE3-06 A2 复盘审核（append-only）请求。 */
@Data
public class DecisionReviewAuditRequest {
    private String reviewId;
    private String requestId;
    private String processVerdict;
    private String processNote;
    private String judgmentVerdict;
    private String judgmentBasis;
    private List<Attribution> attribution;
    private List<String> sampleLimitations;
    private List<String> nextLessons;
    private List<String> evidenceRefs;

    @Data
    public static class Attribution {
        private String code;
        private String note;
    }
}
