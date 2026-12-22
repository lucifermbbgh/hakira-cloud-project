package com.hakira.ledger.entry.dto.chain;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;
import java.util.List;

/**
 * 区块详情（区块头 + 块内记录）
 */
@Schema(description = "区块详情（区块头 + 块内记录）")
@Data
public class ChainBlockDetail {

    @Schema(description = "区块")
    private ChainBlockView block;

    @Schema(description = "块内记录（按 recordIndex 升序）")
    private List<ChainRecordView> records;
}
