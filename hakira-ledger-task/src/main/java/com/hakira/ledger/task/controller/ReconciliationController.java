package com.hakira.ledger.task.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.task.service.ReconciliationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 批处理对账接口（PHASE-03）
 */
@RestController
@RequestMapping("/task/reconciliation")
@Slf4j
@RequiredArgsConstructor
public class ReconciliationController {

    private final ReconciliationService reconciliationService;

    /** 手动触发一次对账 */
    @PostMapping("/run")
    public Result<Map<String, Object>> runNow() {
        return Result.returnSuccess(reconciliationService.run());
    }

    /** 最近对账运行记录 */
    @GetMapping("/runs")
    public Result<List<Map<String, Object>>> runs() {
        return Result.returnSuccess(reconciliationService.runs());
    }

    /** 对账规则结果；不传 runId 取最近一次 */
    @GetMapping("/results")
    public Result<List<Map<String, Object>>> results(
            @RequestParam(value = "runId", required = false) String runId) {
        return Result.returnSuccess(reconciliationService.results(runId));
    }
}
