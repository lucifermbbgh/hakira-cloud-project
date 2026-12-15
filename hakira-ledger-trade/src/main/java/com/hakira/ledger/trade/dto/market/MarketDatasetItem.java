package com.hakira.ledger.trade.dto.market;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 数据集批次记录（PHASE2-05）。
 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "行情数据集批次")
public class MarketDatasetItem {

    @Schema(description = "数据集 ID", example = "5")
    private Long datasetId;

    @Schema(description = "数据类型：DAILY / MINUTE / INDEX", example = "DAILY")
    private String dataType;

    @Schema(description = "数据起始日", example = "2018-01-02")
    private LocalDate dateFrom;

    @Schema(description = "数据截止日", example = "2026-12-15")
    private LocalDate dateTo;

    @Schema(description = "写入/覆盖行数", example = "10869022")
    private Long rowCount;

    @Schema(description = "质量状态：PENDING / PASS / WARN / FAIL", example = "WARN")
    private String qualityStatus;

    @Schema(description = "运行批次号（DAY-时间戳）", example = "DAY-20261215104629")
    private String batchId;

    @Schema(description = "创建时间", example = "2026-12-15T10:46:29")
    private LocalDateTime createdAt;
}
