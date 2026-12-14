package com.hakira.ledger.entry.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.api.aging.IBadDebtService;
import com.hakira.ledger.api.dto.aging.BadDebtProvisionResponse;
import com.hakira.ledger.api.dto.aging.BadDebtRequest;
import com.hakira.ledger.api.dto.aging.BadDebtResponse;
import com.hakira.ledger.entry.mapper.BadDebtPolicyMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 坏账处理控制器
 *
 * @author hakiraKafka
 */
@RestController
@RequestMapping("/baddebt")
@Slf4j
@RequiredArgsConstructor
public class BadDebtController {

    private final IBadDebtService badDebtService;
    private final BadDebtPolicyMapper badDebtPolicyMapper;

    @PostMapping("/provision")
    public Result<BadDebtProvisionResponse> provision(@RequestParam("asOf") String asOfDate) {
        return Result.returnSuccess(badDebtService.provision(asOfDate));
    }

    @PostMapping("/writeoff")
    public Result<BadDebtResponse> writeoff(@RequestBody BadDebtRequest request) {
        return Result.returnSuccess(badDebtService.writeoff(request));
    }

    @PostMapping("/recover")
    public Result<BadDebtResponse> recover(@RequestBody BadDebtRequest request) {
        return Result.returnSuccess(badDebtService.recover(request));
    }

    /** 坏账计提政策 */
    @GetMapping("/policy")
    public Result<List<Map<String, Object>>> policy() {
        return Result.returnSuccess(badDebtPolicyMapper.selectAll());
    }

    /** 更新坏账计提政策（按账龄段） */
    @PutMapping("/policy")
    public Result<Integer> updatePolicy(@RequestBody List<Map<String, Object>> policies) {
        int count = 0;
        for (Map<String, Object> p : policies) {
            badDebtPolicyMapper.upsert(
                    String.valueOf(p.get("bucketName")),
                    ((Number) p.getOrDefault("minDays", 0)).intValue(),
                    ((Number) p.getOrDefault("maxDays", 0)).intValue(),
                    new BigDecimal(String.valueOf(p.get("rate"))),
                    ((Number) p.getOrDefault("sort", 0)).intValue(),
                    ((Number) p.getOrDefault("status", 1)).intValue());
            count++;
        }
        return Result.returnSuccess(count);
    }
}
