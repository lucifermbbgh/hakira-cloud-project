package com.hakira.ledger.trade.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.trade.dto.account.AccountCreateRequest;
import com.hakira.ledger.trade.service.TradeAccountService;
import com.hakira.ledger.trade.security.TradePermission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** PHASE2-12 交易账户：开户（GET /trade/accounts 列表仍在 TradeController） */
@Tag(name = "交易账户", description = "PHASE2-12 交易账户：开户（ACCOUNT_OPENED 事件 → 1002/4001 开户凭证 + TRADE_ACCOUNT 辅助维度）")
@RestController
@RequestMapping("/trade/accounts")
@RequiredArgsConstructor
public class TradeAccountController {

    private final TradeAccountService tradeAccountService;

    @Operation(summary = "交易账户开户（PHASE2-12）",
            description = "创建 trade_account（initialCash 进现金）+ TRADE_ACCOUNT 辅助值 + 写 ACCOUNT_OPENED outbox 事件；entry 消费后生成开户凭证（借 1002 / 贷 4001，带账户辅助维度）。accountId 由请求给出，唯一。")
    @PostMapping
    public Result<Map<String, Object>> create(
            @RequestBody AccountCreateRequest request,
            @Parameter(description = "操作人（X-User-Name）")
            @RequestHeader(value = "X-User-Name", required = false) String operator,
            @Parameter(description = "权限码（网关 JWT 注入 X-User-Roles，PHASE2-14）")
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        TradePermission.require(roles, "TRADE_ACCOUNT");
        return Result.returnSuccess(tradeAccountService.createAccount(request, operator == null ? "system" : operator));
    }
}
