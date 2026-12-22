package com.hakira.ledger.entry.dto.chain;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;
import java.util.List;

/**
 * 存证记录证明与当前校验（Merkle 证明 + 当前账簿重算）
 */
@Schema(description = "存证记录证明与当前校验（Merkle 证明 + 当前账簿重算）")
@Data
public class ChainRecordProof {

    @Schema(description = "记录类型", example = "VOUCHER")
    private String recordType;

    @Schema(description = "业务键", example = "20261215145544602773")
    private String bizKey;

    @Schema(description = "所属区块高度", example = "1")
    private Long blockHeight;

    @Schema(description = "区块哈希", example = "...")
    private String blockHash;

    @Schema(description = "Merkle 根", example = "...")
    private String merkleRoot;

    @Schema(description = "块内序号（叶序）", example = "0")
    private Integer recordIndex;

    @Schema(description = "存证载荷哈希", example = "...")
    private String payloadHash;

    @Schema(description = "叶子哈希", example = "...")
    private String leafHash;

    @Schema(description = "存证时间", example = "2026-12-22 15:10:00")
    private String anchoredAt;

    @Schema(description = "Merkle 证明路径（兄弟节点：位置+哈希）")
    private List<MerkleStep> proof;

    @Schema(description = "Merkle 证明是否可由叶子重算到区块 Merkle 根", example = "true")
    private Boolean proofValid;

    @Schema(description = "当前账簿数据重算的载荷哈希（业务对象不存在为空）", example = "...")
    private String currentPayloadHash;

    @Schema(description = "当前重算哈希是否与存证哈希一致", example = "true")
    private Boolean currentMatches;

    @Schema(description = "校验说明", example = "存证哈希与当前账簿一致")
    private String message;
}
