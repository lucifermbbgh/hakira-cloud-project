package com.hakira.ledger.entry.dto.chain;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;
import java.util.List;

/**
 * Merkle 证明步骤
 */
@Schema(description = "Merkle 证明步骤")
@Data
public class MerkleStep {

    @Schema(description = "兄弟节点位置：LEFT=兄弟在左（当前在右）/ RIGHT=兄弟在右（当前在左）", example = "RIGHT")
    private String position;

    @Schema(description = "兄弟节点哈希（SHA-256 hex）", example = "3f1a...")
    private String hash;
}
