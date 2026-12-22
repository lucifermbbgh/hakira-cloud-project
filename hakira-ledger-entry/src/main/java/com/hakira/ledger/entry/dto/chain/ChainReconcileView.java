package com.hakira.ledger.entry.dto.chain;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;
import java.util.List;

/**
 * 链上/链下对账记录
 */
@Schema(description = "链上/链下对账记录")
@Data
public class ChainReconcileView {

    @Schema(description = "对账批次ID", example = "CR-20261222151000123456")
    private String runId;

    @Schema(description = "对账时间", example = "2026-12-22 15:10:00")
    private String runTime;

    @Schema(description = "哈希链完整性", example = "true")
    private Boolean chainValid;

    @Schema(description = "区块数", example = "1")
    private Integer blockCount;

    @Schema(description = "记录数", example = "256")
    private Integer recordCount;

    @Schema(description = "已存证凭证数", example = "119")
    private Integer anchoredVouchers;

    @Schema(description = "存证哈希与当前凭证一致数", example = "119")
    private Integer matchedVouchers;

    @Schema(description = "存证哈希与当前凭证不一致数", example = "0")
    private Integer mismatchedVouchers;

    @Schema(description = "尚未存证的凭证数（提示项，不计入 FAIL）", example = "0")
    private Integer unanchoredVouchers;

    @Schema(description = "结论：PASS / FAIL（链不完整或存在哈希不一致为 FAIL）", example = "PASS")
    private String status;

    @Schema(description = "对账说明", example = "链完整性=OK；凭证存证 119 张，匹配 119，不一致 0，未存证 0；...")
    private String detail;
}
