package com.hakira.ledger.entry.dto.chain;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;
import java.util.List;

/**
 * 存证区块（哈希链节点）
 */
@Schema(description = "存证区块（哈希链节点）")
@Data
public class ChainBlockView {

    @Schema(description = "区块高度", example = "1")
    private Long height;

    @Schema(description = "区块哈希", example = "...")
    private String blockHash;

    @Schema(description = "前块哈希", example = "0000...")
    private String prevHash;

    @Schema(description = "Merkle 根", example = "...")
    private String merkleRoot;

    @Schema(description = "区块类型：VOUCHER / AUDIT_EVENT / PERIOD / MIXED", example = "MIXED")
    private String anchorType;

    @Schema(description = "期间（可选）", example = "202612")
    private String period;

    @Schema(description = "记录数", example = "256")
    private Integer itemCount;

    @Schema(description = "备注", example = "VOUCHER=119, AUDIT_EVENT=136, PERIOD=1")
    private String note;

    @Schema(description = "出块时间", example = "2026-12-22 15:10:00")
    private String createdAt;
}
