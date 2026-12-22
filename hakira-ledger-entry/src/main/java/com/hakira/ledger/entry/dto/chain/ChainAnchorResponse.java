package com.hakira.ledger.entry.dto.chain;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;
import java.util.List;

/**
 * 出块锚定结果（新区块 + 块内记录）
 */
@Schema(description = "出块锚定结果（新区块 + 块内记录）")
@Data
public class ChainAnchorResponse {

    @Schema(description = "区块高度（从 1 起连续）", example = "1")
    private Long height;

    @Schema(description = "区块哈希", example = "...")
    private String blockHash;

    @Schema(description = "前块哈希（创世块为 64 个 0）", example = "...")
    private String prevHash;

    @Schema(description = "Merkle 根", example = "...")
    private String merkleRoot;

    @Schema(description = "区块类型：VOUCHER / AUDIT_EVENT / PERIOD / MIXED", example = "MIXED")
    private String anchorType;

    @Schema(description = "请求指定的期间（未指定为空）", example = "202612")
    private String period;

    @Schema(description = "本块记录总数", example = "256")
    private Integer itemCount;

    @Schema(description = "备注（记录类型计数）", example = "VOUCHER=119, AUDIT_EVENT=136, PERIOD=1")
    private String note;

    @Schema(description = "出块时间", example = "2026-12-22 15:10:00")
    private String createdAt;

    @Schema(description = "凭证记录数", example = "119")
    private Integer voucherCount;

    @Schema(description = "审计事件记录数", example = "136")
    private Integer auditCount;

    @Schema(description = "期间快照记录数", example = "1")
    private Integer periodCount;

    @Schema(description = "块内记录（按 recordIndex 升序）")
    private List<ChainRecordView> records;
}
