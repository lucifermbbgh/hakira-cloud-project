package com.hakira.ledger.spark.r2.engine;

import com.hakira.ledger.spark.r2.support.R2JobException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;

/** 回测会计单一聚合顺序与舍入：逐仓 round2 → Σ → equity=cash+positionValue。 */
public final class BacktestAccounting {
    private BacktestAccounting() {}

    public static final BigDecimal ZERO2 = new BigDecimal("0.00");
    public static final BigDecimal ZERO10 = new BigDecimal("0.0000000000");

    public static BigDecimal round(BigDecimal v, int scale) {
        if (v == null) return null;
        return v.setScale(scale, RoundingMode.HALF_UP);
    }

    public static BigDecimal money(BigDecimal v) { return round(v, 2); }

    public static BigDecimal marketValue(int qty, BigDecimal price) {
        return price.multiply(BigDecimal.valueOf(qty)).setScale(2, RoundingMode.HALF_UP);
    }

    public static BigDecimal sumMarketValues(Collection<BigDecimal> values) {
        BigDecimal s = ZERO2;
        for (BigDecimal v : values) s = s.add(v);
        return s.setScale(2, RoundingMode.HALF_UP);
    }

    public static BigDecimal equity(BigDecimal cash, BigDecimal positionValue) {
        return cash.add(positionValue).setScale(2, RoundingMode.HALF_UP);
    }

    /** 买入后平均成本含买入费用：round6((旧qty×旧avgCost + amount + fees)/newQty)。 */
    public static BigDecimal averageCost(int oldQty, BigDecimal oldAvgCost, BigDecimal amount,
                                         BigDecimal fees, int newQty) {
        if (newQty <= 0) throw new R2JobException("BACKTEST_ACCOUNTING_INVARIANT_FAILED", "newQty<=0");
        BigDecimal total = BigDecimal.ZERO;
        if (oldQty > 0 && oldAvgCost != null) {
            total = total.add(oldAvgCost.multiply(BigDecimal.valueOf(oldQty)));
        }
        total = total.add(amount).add(fees == null ? BigDecimal.ZERO : fees);
        return total.divide(BigDecimal.valueOf(newQty), 6, RoundingMode.HALF_UP);
    }

    public static void require(boolean cond, String message) {
        if (!cond) throw new R2JobException("BACKTEST_ACCOUNTING_INVARIANT_FAILED", message);
    }
}
