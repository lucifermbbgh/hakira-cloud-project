package com.hakira.ledger.quant.feedback;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.quant.security.QuantPermission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@Tag(name = "PHASE3-12 反馈闸门 shadow 预览", description = "只读；阈值仅 shadow，不是生产规则")
@RestController
@RequestMapping("/quant/feedback")
@RequiredArgsConstructor
public class FeedbackGatePreviewController {
    private final FeedbackGatePreviewService service;

    @Operation(summary = "反馈闸门只读 shadow 预览", description = "指定 ruleId/date 的 TopN 候选，读取 as-of date 的反馈指标并按 lossStreakThreshold 判断 wouldBlock；后续 review 结果仅回顾，不生成决策/订单")
    @GetMapping("/gate-preview")
    public Result<Map<String, Object>> preview(
            @RequestParam(value = "accountId", required = false) String accountId,
            @RequestParam("ruleId") String ruleId,
            @RequestParam("date") String date,
            @RequestParam(value = "window", defaultValue = "20") Integer window,
            @RequestParam(value = "lossStreakThreshold", required = false) Integer lossStreakThreshold,
            @RequestParam(value = "outcomeAsOf", required = false) String outcomeAsOf,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_VIEW");
        return Result.returnSuccess(service.preview(accountId, ruleId, date, window, lossStreakThreshold, outcomeAsOf));
    }
}