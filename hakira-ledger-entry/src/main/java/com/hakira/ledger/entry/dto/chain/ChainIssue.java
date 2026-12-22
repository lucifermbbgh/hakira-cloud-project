package com.hakira.ledger.entry.dto.chain;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;
import java.util.List;

/**
 * 存证校验问题项（哈希链或数据不一致）
 */
@Schema(description = "存证校验问题项（哈希链或数据不一致）")
@Data
public class ChainIssue {

    @Schema(description = "问题类型：PREV_HASH / BLOCK_HASH / MERKLE_ROOT / ITEM_COUNT / VOUCHER_MISMATCH / VOUCHER_MISSING / AUDIT_MISMATCH / AUDIT_MISSING / PERIOD_MISMATCH", example = "VOUCHER_MISMATCH")
    private String type;

    @Schema(description = "相关区块高度（若有）", example = "1")
    private Long blockHeight;

    @Schema(description = "记录类型（若有）", example = "VOUCHER")
    private String recordType;

    @Schema(description = "业务键（若有）", example = "20261215145544602773")
    private String bizKey;

    @Schema(description = "问题说明", example = "凭证数据与存证哈希不一致（可能被修改）")
    private String message;

    @Schema(description = "存证哈希/期望值", example = "...")
    private String anchoredHash;

    @Schema(description = "当前重算值/实际值", example = "...")
    private String currentHash;
}
