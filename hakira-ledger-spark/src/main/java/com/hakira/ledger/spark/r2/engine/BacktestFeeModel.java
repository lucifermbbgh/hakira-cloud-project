package com.hakira.ledger.spark.r2.engine;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

/** RESEARCH_FEE_V1：amount=round2(price×qty)；commission=max(round2(amount×rate),min)；stamp 仅 SELL；transfer 双向。 */
public final class BacktestFeeModel {
    public static final String MODEL = "RESEARCH_FEE_V1";
    private static final BigDecimal ZERO2 = new BigDecimal("0.00");

    private final BigDecimal commissionRate;
    private final BigDecimal commissionMin;
    private final BigDecimal stampDutyRate;
    private final BigDecimal transferFeeRate;
    private final int lotSize;

    public BacktestFeeModel(BigDecimal commissionRate, BigDecimal commissionMin,
                            BigDecimal stampDutyRate, BigDecimal transferFeeRate, int lotSize) {
        this.commissionRate = commissionRate;
        this.commissionMin = commissionMin;
        this.stampDutyRate = stampDutyRate;
        this.transferFeeRate = transferFeeRate;
        this.lotSize = lotSize;
    }

    public BigDecimal commissionRate() { return commissionRate; }
    public BigDecimal commissionMin() { return commissionMin; }
    public BigDecimal stampDutyRate() { return stampDutyRate; }
    public BigDecimal transferFeeRate() { return transferFeeRate; }
    public int lotSize() { return lotSize; }

    public static BacktestFeeModel defaults() {
        return new BacktestFeeModel(new BigDecimal("0.00025"), new BigDecimal("5.00"),
                new BigDecimal("0.0005"), new BigDecimal("0.00001"), 100);
    }

    public static BacktestFeeModel parse(Map<String, Object> m) {
        BacktestFeeModel d = defaults();
        if (m == null) return d;
        BigDecimal cr = dec(m.get("commissionRate"), d.commissionRate);
        BigDecimal cm = dec(m.get("commissionMin"), d.commissionMin);
        BigDecimal sr = dec(m.get("stampDutyRate"), d.stampDutyRate);
        BigDecimal tr = dec(m.get("transferFeeRate"), d.transferFeeRate);
        int lot = 100;
        Object lv = m.get("lotSize");
        if (lv instanceof Number n) lot = n.intValue();
        else if (lv != null) lot = Integer.parseInt(String.valueOf(lv));
        return new BacktestFeeModel(cr, cm, sr, tr, lot);
    }

    public record Fees(BigDecimal amount, BigDecimal commission, BigDecimal stampDuty,
                       BigDecimal transferFee, BigDecimal totalFees) {}

    public Fees fees(String side, BigDecimal price, int filledQty) {
        if (filledQty <= 0) return new Fees(ZERO2, ZERO2, ZERO2, ZERO2, ZERO2);
        BigDecimal qty = BigDecimal.valueOf(filledQty);
        BigDecimal amount = price.multiply(qty).setScale(2, RoundingMode.HALF_UP);
        BigDecimal commission = amount.multiply(commissionRate).setScale(2, RoundingMode.HALF_UP);
        if (commission.compareTo(commissionMin) < 0) commission = commissionMin.setScale(2, RoundingMode.HALF_UP);
        BigDecimal stamp = "SELL".equals(side)
                ? amount.multiply(stampDutyRate).setScale(2, RoundingMode.HALF_UP) : ZERO2;
        BigDecimal transfer = amount.multiply(transferFeeRate).setScale(2, RoundingMode.HALF_UP);
        BigDecimal total = commission.add(stamp).add(transfer);
        return new Fees(amount, commission, stamp, transfer, total);
    }

    private static BigDecimal dec(Object v, BigDecimal def) {
        if (v == null) return def;
        if (v instanceof BigDecimal bd) return bd;
        return new BigDecimal(String.valueOf(v));
    }
}
