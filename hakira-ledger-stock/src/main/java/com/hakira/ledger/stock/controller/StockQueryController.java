package com.hakira.ledger.stock.controller;

import com.hakira.common.pojo.common.PageResult;
import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.stock.mapper.StockMovementMapper;
import com.hakira.ledger.stock.pojo.StockMovement;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 库存查询接口（分页）
 *
 * @author hakiraKafka
 */
@RestController
@RequestMapping("/stock")
@RequiredArgsConstructor
public class StockQueryController {

    private final StockMovementMapper stockMovementMapper;

    /** 库存流水（分页，可按物料/日期过滤） */
    @GetMapping("/movements")
    public Result<PageResult<StockMovement>> movements(
            @RequestParam(value = "itemCode", required = false) String itemCode,
            @RequestParam(value = "fromDate", required = false) String fromDate,
            @RequestParam(value = "toDate", required = false) String toDate,
            @RequestParam(value = "page", defaultValue = "1") int page,
            @RequestParam(value = "size", defaultValue = "20") int size) {
        int p = Math.max(page, 1);
        int s = Math.min(Math.max(size, 1), 200);
        int offset = (p - 1) * s;
        long total = stockMovementMapper.countSearch(itemCode, fromDate, toDate);
        List<StockMovement> items = total == 0
                ? List.of()
                : stockMovementMapper.searchPage(itemCode, fromDate, toDate, offset, s);
        return Result.returnSuccess(PageResult.of(items, total, p, s));
    }
}
