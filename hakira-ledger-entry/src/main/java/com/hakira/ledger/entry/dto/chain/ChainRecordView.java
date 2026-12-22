package com.hakira.ledger.entry.dto.chain;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;
import java.util.List;

/**
 * 存证记录（凭证/审计事件/期间快照）
 */
@Schema(description = "存证记录（凭证/审计事件/期间快照）")
@Data
public class ChainRecordView {

    @Schema(description = "记录ID（自增）", example = "1")
    private Long recordId;

    @Schema(description = "所属区块高度", example = "1")
    private Long blockHeight;

    @Schema(description = "块内序号（Merkle 叶序，0 起）", example = "0")
    private Integer recordIndex;

    @Schema(description = "记录类型：VOUCHER=凭证 / AUDIT_EVENT=审计事件 / PERIOD=期间快照", example = "VOUCHER")
    private String recordType;

    @Schema(description = "业务键：VOUCHER=entry_id；AUDIT_EVENT=log_id；PERIOD=期间@状态（如 202612@OPEN）", example = "20261215145544602773")
    private String bizKey;

    @Schema(description = "业务载荷哈希（规范化 JSON 的 SHA-256）", example = "...")
    private String payloadHash;

    @Schema(description = "叶子哈希 SHA-256(recordType|bizKey|payloadHash)", example = "...")
    private String leafHash;

    @Schema(description = "摘要说明", example = "凭证 PZ-20261215-001（2026-12-15）买入 600000 ...")
    private String summary;

    @Schema(description = "记录创建时间", example = "2026-12-22 15:10:00")
    private String createdAt;
}
