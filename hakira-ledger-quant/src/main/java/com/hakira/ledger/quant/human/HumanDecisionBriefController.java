package com.hakira.ledger.quant.human;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.quant.security.QuantPermission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** PHASE3-13: read-only human pre-trade brief and glossary. No write endpoints. */
@Tag(name = "PHASE3-13 人类事前评价", description = "只读：BUY 决策 Human Brief、中文术语字典（HUMAN_VIEW_BOOK_V1）")
@RestController
@RequestMapping("/quant/human")
@RequiredArgsConstructor
public class HumanDecisionBriefController {
    private final HumanDecisionBriefService service;

    @Operation(summary = "BUY 决策人类事前简报",
            description = "只读；需要 QUANT_VIEW。返回中文结论/理由/风险/动作/可信度/反馈经验使用情况/证据；原始 code 只在 technicalDetails")
    @GetMapping("/decisions/{decisionId}/brief")
    public Result<Map<String, Object>> brief(@PathVariable("decisionId") String decisionId,
            @org.springframework.web.bind.annotation.RequestParam(value = "focusCode", required = false) String focusCode,
            @RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_VIEW");
        return Result.returnSuccess(service.brief(decisionId, focusCode));
    }

    @Operation(summary = "人类评价术语字典", description = "只读；需要 QUANT_VIEW。返回 HUMAN_VIEW_BOOK_V1 的指标、规则、状态、退出原因等中文术语")
    @GetMapping("/glossary")
    public Result<Map<String, Object>> glossary(@RequestHeader(value = "X-User-Roles", required = false) String roles) {
        QuantPermission.require(roles, "QUANT_VIEW");
        return Result.returnSuccess(service.glossary());
    }
}
