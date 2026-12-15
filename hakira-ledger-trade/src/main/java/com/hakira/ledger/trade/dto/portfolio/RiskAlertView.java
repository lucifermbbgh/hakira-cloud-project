package com.hakira.ledger.trade.dto.portfolio;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;

/**
 * 风控告警
 */
@Schema(description = "风控告警")
@Data
public class RiskAlertView {

    @Schema(description = "告警ID", example = "RA-20261216000123456789")
    private String alertId;

    @Schema(description = "组合ID", example = "PF-001")
    private String portfolioId;

    @Schema(description = "交易账户", example = "SIM-001")
    private String accountId;

    @Schema(description = "相关标的（组合级违规为空）", example = "600000")
    private String code;

    @Schema(description = "标的名称", example = "浦发银行")
    private String codeName;

    @Schema(description = "规则类型", example = "STOP_LOSS")
    private String ruleType;

    @Schema(description = "严重级别：HIGH / MEDIUM / LOW", example = "HIGH")
    private String severity;

    @Schema(description = "状态：OPEN（待处置）/ ACKED（已确认）", example = "OPEN")
    private String status;

    @Schema(description = "说明", example = "600000 浮动亏损 -9.20% 触及止损阈值 -8.00%")
    private String message;

    @Schema(description = "指标值", example = "-0.0920")
    private BigDecimal metricValue;

    @Schema(description = "阈值", example = "-0.0800")
    private BigDecimal limitValue;

    @Schema(description = "交易日", example = "2026-12-15")
    private String tradeDate;

    @Schema(description = "创建时间", example = "2026-12-16T00:30:00")
    private String createdAt;

    @Schema(description = "确认时间", example = "2026-12-16T01:00:00")
    private String ackedAt;

    @Schema(description = "确认人", example = "admin")
    private String ackedBy;
}
