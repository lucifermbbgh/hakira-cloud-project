package com.hakira.ledger.flink.market.model;

import java.io.Serializable;
import java.math.BigDecimal;

/** 账户的持仓阈值候选（组合默认 + 组合项覆盖；accountId 已作用域到该账户）。 */
public class PortfolioThresholdRow implements Serializable {
    private static final long serialVersionUID = 1L;
    public String portfolioId;
    public BigDecimal defaultStopLossPct;
    public BigDecimal defaultTakeProfitPct;
    public BigDecimal itemStopLossPct;
    public BigDecimal itemTakeProfitPct;
    public boolean itemEnabled;

    public PortfolioThresholdRow() {}

    public PortfolioThresholdRow(String portfolioId, BigDecimal defaultStopLossPct, BigDecimal defaultTakeProfitPct,
                                 BigDecimal itemStopLossPct, BigDecimal itemTakeProfitPct, boolean itemEnabled) {
        this.portfolioId = portfolioId; this.defaultStopLossPct = defaultStopLossPct; this.defaultTakeProfitPct = defaultTakeProfitPct;
        this.itemStopLossPct = itemStopLossPct; this.itemTakeProfitPct = itemTakeProfitPct; this.itemEnabled = itemEnabled;
    }
}
