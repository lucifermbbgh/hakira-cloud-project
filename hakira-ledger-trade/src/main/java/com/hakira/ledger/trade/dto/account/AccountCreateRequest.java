package com.hakira.ledger.trade.dto.account;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;

/** 交易账户开户请求（PHASE2-12） */
@Schema(description = "交易账户开户请求（PHASE2-12）：创建 trade_account 并写 ACCOUNT_OPENED 事件 → 开户凭证 借 1002 / 贷 4001")
@Data
public class AccountCreateRequest {

    @Schema(description = "账户 ID（3-32 位字母数字/下划线/连字符）", example = "SIM-STRAT-01", requiredMode = Schema.RequiredMode.REQUIRED)
    private String accountId;

    @Schema(description = "账户名称", example = "策略模拟盘-动量一号", requiredMode = Schema.RequiredMode.REQUIRED)
    private String name;

    @Schema(description = "初始资金（>0，元）", example = "100000.00", requiredMode = Schema.RequiredMode.REQUIRED)
    private BigDecimal initialCash;
}
