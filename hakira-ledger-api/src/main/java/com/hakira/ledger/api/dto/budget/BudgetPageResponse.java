package com.hakira.ledger.api.dto.budget;

import lombok.Data;

import java.math.BigDecimal;
import java.util.List;

/**
 * 预算执行/差异分页响应（PHASE1-15）。
 * 合计口径为“过滤后全量”，不是当前页合计。
 */
@Data
public class BudgetPageResponse {
    private String period;
    private int page;
    private int size;
    private int total;
    private BigDecimal totalBudget;
    private BigDecimal totalActual;
    private BigDecimal totalVariance;
    private List<BudgetItem> items;
}
