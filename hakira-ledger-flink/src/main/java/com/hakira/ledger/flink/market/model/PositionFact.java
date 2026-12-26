package com.hakira.ledger.flink.market.model;

import java.io.Serializable;
import java.math.BigDecimal;

/** 持仓事实（只读查询 trade_position；qty_total>0 的行）。 */
public class PositionFact implements Serializable {
    private static final long serialVersionUID = 1L;
    public String accountId;
    public String code;
    public BigDecimal qtyTotal;
    public BigDecimal qtyAvailable;
    public BigDecimal costPrice;

    public PositionFact() {}

    public PositionFact(String accountId, String code, BigDecimal qtyTotal, BigDecimal qtyAvailable, BigDecimal costPrice) {
        this.accountId = accountId; this.code = code; this.qtyTotal = qtyTotal;
        this.qtyAvailable = qtyAvailable; this.costPrice = costPrice;
    }
}
