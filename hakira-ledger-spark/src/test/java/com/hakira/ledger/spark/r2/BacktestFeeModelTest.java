package com.hakira.ledger.spark.r2;

import com.hakira.ledger.spark.r2.engine.BacktestFeeModel;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BacktestFeeModelTest {
    private static void eq(String exp, BigDecimal act) {
        assertEquals(0, new BigDecimal(exp).compareTo(act), "expected " + exp + " got " + act);
    }

    @Test
    void defaultBuyUsesCommissionMinimumAndTransferNoStamp() {
        BacktestFeeModel f = BacktestFeeModel.defaults();
        BacktestFeeModel.Fees r = f.fees("BUY", new BigDecimal("10.0000"), 1000);
        eq("10000.00", r.amount());
        eq("5.00", r.commission()); // 2.50 -> min 5
        eq("0.00", r.stampDuty());
        eq("0.10", r.transferFee());
        eq("5.10", r.totalFees());
    }

    @Test
    void sellAddsStampAndLargeAmountUsesRate() {
        BacktestFeeModel f = BacktestFeeModel.defaults();
        BacktestFeeModel.Fees sell = f.fees("SELL", new BigDecimal("10.0000"), 100000);
        eq("1000000.00", sell.amount());
        eq("250.00", sell.commission());
        eq("500.00", sell.stampDuty());
        eq("10.00", sell.transferFee());
        eq("760.00", sell.totalFees());
        BacktestFeeModel.Fees buy = f.fees("BUY", new BigDecimal("10.0000"), 100000);
        eq("260.00", buy.totalFees());
    }

    @Test
    void zeroQtyAndParsingDefaults() {
        BacktestFeeModel.Fees z = BacktestFeeModel.defaults().fees("SELL", new BigDecimal("10"), 0);
        eq("0.00", z.amount()); eq("0.00", z.totalFees());
        Map<String, Object> m = new HashMap<>();
        m.put("commissionRate", "0.0003"); m.put("commissionMin", "6.00");
        m.put("stampDutyRate", "0.0006"); m.put("transferFeeRate", "0.00002"); m.put("lotSize", 100);
        BacktestFeeModel f = BacktestFeeModel.parse(m);
        assertEquals(0, new BigDecimal("0.0003").compareTo(f.commissionRate()));
        assertEquals(0, new BigDecimal("6.00").compareTo(f.commissionMin()));
        assertEquals(100, f.lotSize());
    }
}
