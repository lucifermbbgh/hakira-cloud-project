package com.hakira.ledger.trade.dto.market;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 采集任务记录（PHASE2-05）。
 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "行情采集任务记录")
public class MarketJobItem {

    @Schema(description = "任务 ID", example = "6988")
    private Long jobId;

    @Schema(description = "任务类型：CALENDAR / INSTRUMENT / DAILY / MINUTE / INDEX", example = "DAILY")
    private String jobType;

    @Schema(description = "数据截止交易日（日线按标的）", example = "2026-12-15")
    private LocalDate dataDate;

    @Schema(description = "任务状态：RUNNING / SUCCESS / FAILED", example = "SUCCESS")
    private String status;

    @Schema(description = "批次号（对应原始快照与质量报告）", example = "DAY-20261215104629-600000")
    private String batchId;

    @Schema(description = "按标的采集时的标的代码", example = "600000")
    private String targetCode;

    @Schema(description = "标的/指数中文名称（股票/ETF 取 market_instrument，指数取 market_index）", example = "浦发银行")
    private String targetName;

    @Schema(description = "源返回行数", example = "2191")
    private Integer fetchedRows;

    @Schema(description = "写入/覆盖行数", example = "2171")
    private Integer insertedRows;

    @Schema(description = "开始时间", example = "2026-12-15T10:44:01")
    private LocalDateTime startedAt;

    @Schema(description = "结束时间", example = "2026-12-15T10:44:02")
    private LocalDateTime finishedAt;

    @Schema(description = "失败原因（成功时为空串）", example = "")
    private String errorMsg;
}
