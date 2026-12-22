package com.hakira.ledger.entry.dto.chain;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;
import java.util.List;

/**
 * 全量存证校验结果
 */
@Schema(description = "全量存证校验结果")
@Data
public class ChainVerifyResult {

    @Schema(description = "总体是否有效：哈希链完整且无哈希不一致（未存证项不算失效）", example = "true")
    private Boolean valid;

    @Schema(description = "哈希链完整性：区块哈希/前驱哈希/Merkle 根/记录数", example = "true")
    private Boolean chainValid;

    @Schema(description = "区块数", example = "1")
    private Integer blockCount;

    @Schema(description = "存证记录总数", example = "256")
    private Integer recordCount;

    @Schema(description = "已存证凭证数", example = "119")
    private Integer voucherRecords;

    @Schema(description = "凭证哈希匹配数", example = "119")
    private Integer matchedVouchers;

    @Schema(description = "凭证哈希不一致数", example = "0")
    private Integer mismatchedVouchers;

    @Schema(description = "已存证审计事件数", example = "136")
    private Integer auditRecords;

    @Schema(description = "审计事件哈希匹配数", example = "136")
    private Integer matchedAudit;

    @Schema(description = "审计事件哈希不一致数", example = "0")
    private Integer mismatchedAudit;

    @Schema(description = "期间快照记录数", example = "1")
    private Integer periodRecords;

    @Schema(description = "当前期间状态已存证数", example = "1")
    private Integer periodsAnchoredCurrent;

    @Schema(description = "期间快照哈希匹配数", example = "1")
    private Integer matchedPeriods;

    @Schema(description = "期间快照哈希不一致数", example = "0")
    private Integer mismatchedPeriods;

    @Schema(description = "当前状态尚未存证的期间（period@status）", example = "[\"202612@OPEN\"]")
    private List<String> unanchoredPeriods;

    @Schema(description = "尚未存证的凭证数", example = "0")
    private Long unanchoredVouchers;

    @Schema(description = "尚未存证的审计事件数", example = "0")
    private Long unanchoredAuditEvents;

    @Schema(description = "不一致/损坏问题明细（为空表示全部匹配）")
    private List<ChainIssue> issues;

    @Schema(description = "校验时间", example = "2026-12-22 15:10:05")
    private String checkedAt;
}
