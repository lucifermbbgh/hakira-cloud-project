package com.hakira.ledger.quant.feedback;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.quant.decision.DecisionSupport;
import com.hakira.ledger.quant.security.QuantPermission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@Tag(name = "量化交易反馈", description = "PHASE3-12 交易反馈指标（as-of；STOCK/INDUSTRY；20D）")
@RestController
@RequestMapping("/quant/feedback")
@RequiredArgsConstructor
public class FeedbackController {
    private final FeedbackService service;

    @Operation(summary = "反馈指标汇总", description = "scopeType=STOCK|INDUSTRY, scopeId, asOf=yyyy-MM-dd, window=20；返回样本数、sourceReviewIds/sourceDigest、metrics（样本不足为 null）")
    @GetMapping("/summary")
    public Result<Map<String, Object>> summary(
            @RequestParam(value="accountId", required=false) String accountId,
            @RequestParam("scopeType") String scopeType,
            @RequestParam("scopeId") String scopeId,
            @RequestParam(value="asOf", required=false) String asOf,
            @RequestParam(value="window", defaultValue="20") Integer window) {
        return Result.returnSuccess(service.summary(accountId, scopeType, scopeId, asOf, window));
    }

    @Operation(summary = "反馈指标来源复盘", description = "返回构成当前 as-of 反馈指标的源 review（reviewId/decisionId/reviewDate/匹配后的 netPnl/win 等）")
    @GetMapping("/reviews")
    public Result<Map<String, Object>> reviews(
            @RequestParam(value="accountId", required=false) String accountId,
            @RequestParam("scopeType") String scopeType,
            @RequestParam("scopeId") String scopeId,
            @RequestParam(value="asOf", required=false) String asOf,
            @RequestParam(value="window", defaultValue="20") Integer window) {
        return Result.returnSuccess(service.reviews(accountId, scopeType, scopeId, asOf, window));
    }

    @Operation(summary = "重建反馈指标（内部）", description = "从 SIM-QTEST-01 已闭合 review 重建 STOCK/INDUSTRY 反馈指标；不写规则/决策/交易；需 QUANT_MANAGE + X-User-Name")
    @PostMapping("/rebuild")
    public Result<Map<String, Object>> rebuild(
            @RequestParam(value="accountId", required=false) String accountId,
            @RequestParam(value="window", defaultValue="20") Integer window,
            @RequestParam(value="fromDate", required=false) String fromDate,
            @RequestParam(value="toDate", required=false) String toDate,
            @RequestHeader(value="X-User-Name", required=false) String operator,
            @RequestHeader(value="X-User-Roles", required=false) String roles) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return Result.returnSuccess(service.rebuild(accountId, window, fromDate, toDate, DecisionSupport.requireOperator(operator)));
    }
}
