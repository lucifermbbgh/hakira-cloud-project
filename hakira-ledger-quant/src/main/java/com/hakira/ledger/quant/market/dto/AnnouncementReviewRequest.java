package com.hakira.ledger.quant.market.dto;

import lombok.Data;

/** POST /quant/market/announcements/{announcementKey}/review-actions 请求体。 */
@Data
public class AnnouncementReviewRequest {
    private String action;
    private String requestId;
    private String code;
    private String reason;
    private String note;
}
