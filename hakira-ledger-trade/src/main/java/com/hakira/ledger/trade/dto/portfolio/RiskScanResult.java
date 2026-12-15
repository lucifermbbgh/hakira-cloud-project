package com.hakira.ledger.trade.dto.portfolio;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.util.List;

/**
 * 风控扫描结果
 */
@Schema(description = "风控扫描结果")
@Data
public class RiskScanResult {

    @Schema(description = "扫描的组合数", example = "1")
    private Integer scanned;

    @Schema(description = "新创建的告警数（相同组合+标的+规则已存在 OPEN 告警时不重复创建）", example = "0")
    private Integer created;

    @Schema(description = "本次新创建的告警")
    private List<RiskAlertView> alerts;
}
