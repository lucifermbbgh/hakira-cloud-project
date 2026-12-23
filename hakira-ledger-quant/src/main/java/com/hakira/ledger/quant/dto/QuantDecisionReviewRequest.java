package com.hakira.ledger.quant.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/** PHASE2-19 复盘请求：reviewDate 空=最新行情日；exitReason/followUp 传枚举。 */
@Data
@Schema(description = "PHASE2-19 复盘请求")
public class QuantDecisionReviewRequest {
    @Schema(description = "复盘日 yyyy-MM-dd（空=最新日线）", example = "2026-12-23")
    private String reviewDate;
    @Schema(description = "退出原因：TAKE_PROFIT_NET / STOP_LOSS / TIME_EXIT / MANUAL（默认 MANUAL）", example = "TIME_EXIT")
    private String exitReason;
    @Schema(description = "后续观点：BULLISH / HOLD / BEARISH / NO_ACTION（仅留痕，不做空）", example = "HOLD")
    private String followUp;
    @Schema(description = "后续观点说明", example = "趋势仍在，但等回踩再考虑")
    private String followUpNote;
}
