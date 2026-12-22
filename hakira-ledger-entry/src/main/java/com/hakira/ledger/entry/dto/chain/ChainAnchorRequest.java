package com.hakira.ledger.entry.dto.chain;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import java.math.BigDecimal;
import java.util.List;

/**
 * 出块锚定请求（可为空对象；缺省锚定全部未存证凭证）
 */
@Schema(description = "出块锚定请求（可为空对象；缺省锚定全部未存证凭证）")
@Data
public class ChainAnchorRequest {

    @Schema(description = "期间（yyyyMM，可选）：只锚定该期间的凭证，并追加该期间当前状态快照（PERIOD 记录）", example = "202612")
    private String period;

    @Schema(description = "是否同时锚定未存证的审计事件（AUDIT_EVENT；默认 false）", example = "false")
    private Boolean includeAudit;

    @Schema(description = "单块最多打包的记录数（每类分别限制，默认 500，最大 2000）", example = "500")
    private Integer limit;
}
