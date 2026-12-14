package com.hakira.ledger.entry.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.entry.mapper.AccountSubjectMapper;
import com.hakira.ledger.entry.mapper.AuxiliaryMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 字典接口：科目 / 辅助核算（供前端下拉，PHASE-20 可视化前置）
 *
 * @author hakiraKafka
 */
@RestController
@RequiredArgsConstructor
public class MetaController {

    private final AccountSubjectMapper accountSubjectMapper;
    private final AuxiliaryMapper auxiliaryMapper;

    /** 科目字典 */
    @GetMapping("/subject/list")
    public Result<List<Map<String, Object>>> subjects() {
        return Result.returnSuccess(accountSubjectMapper.selectAll());
    }

    /** 辅助核算维度（含维度值） */
    @GetMapping("/aux/dimensions")
    public Result<List<Map<String, Object>>> dimensions() {
        List<Map<String, Object>> dims = auxiliaryMapper.selectDimensions();
        Map<String, List<Map<String, Object>>> valuesByDim = auxiliaryMapper.selectValues().stream()
                .collect(Collectors.groupingBy(v -> String.valueOf(v.get("dimension_code"))));
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> dim : dims) {
            Map<String, Object> item = new LinkedHashMap<>(dim);
            item.put("values", valuesByDim.getOrDefault(String.valueOf(dim.get("dimension_code")), List.of()));
            result.add(item);
        }
        return Result.returnSuccess(result);
    }
}
