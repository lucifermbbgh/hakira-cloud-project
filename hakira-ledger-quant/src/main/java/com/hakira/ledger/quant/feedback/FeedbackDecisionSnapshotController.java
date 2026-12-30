package com.hakira.ledger.quant.feedback;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.quant.decision.DecisionSupport;
import com.hakira.ledger.quant.security.QuantPermission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** PHASE3-16: idempotent backfill of decision feedbackUse snapshots; does not change decisions or rules. */
@Tag(name = "量化决策反馈快照", description = "PHASE3-16 decision feedbackUse snapshot (validation gated; no APPLIED)")
@RestController
@RequestMapping("/quant/feedback/decision-snapshots")
@RequiredArgsConstructor
public class FeedbackDecisionSnapshotController {
    private final FeedbackDecisionSnapshotService service;

    @Operation(summary = "幂等回填/补建 BUY 决策 feedbackUse 快照", description = "只插入缺失快照，不改已有快照、不改决策/规则/订单；当前验证门禁只允许 OBSERVED_ONLY / NOT_APPLICABLE；需要 QUANT_MANAGE + X-User-Name")
    @PostMapping("/backfill")
    public Result<Map<String, Object>> backfill(
            @RequestParam(value = "accountId", required = false) String accountId,
            @RequestHeader(value = "X-User-Name", required = false) String operator,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_MANAGE");
        return Result.returnSuccess(service.backfillMissing(accountId, DecisionSupport.requireOperator(operator)));
    }
}