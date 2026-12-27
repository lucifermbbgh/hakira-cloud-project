package com.hakira.ledger.spark.r2;

import com.hakira.ledger.spark.r2.engine.ForwardReturnCalculator;
import com.hakira.ledger.spark.r2.engine.QuantileCalculator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class QuantileCalculatorTest {
    private static ForwardReturnCalculator.Sample s(String code, String value, double r) {
        return new ForwardReturnCalculator.Sample(code, new BigDecimal(value), r);
    }

    @Test
    void groupsUseFloorIndexTimesQOverNAndEqualWeightMean() {
        List<ForwardReturnCalculator.Sample> list = new ArrayList<>();
        for (int i = 1; i <= 5; i++) list.add(s("C" + i, String.valueOf(i), i * 0.01));
        QuantileCalculator.Result r = QuantileCalculator.compute(list, 2);
        assertEquals(new BigDecimal("0.02000000"), r.quantileReturns().get(0));
        assertEquals(new BigDecimal("0.04500000"), r.quantileReturns().get(1));
        assertEquals(new BigDecimal("0.04500000"), r.topReturn());
        assertEquals(new BigDecimal("0.02000000"), r.bottomReturn());
        assertEquals(new BigDecimal("0.02500000"), r.longShortReturn());
    }

    @Test
    void tiesAreBrokenByCodeAscending() {
        List<ForwardReturnCalculator.Sample> list = List.of(
                s("D", "1", 0.04), s("B", "1", 0.02), s("C", "1", 0.03), s("A", "1", 0.01));
        QuantileCalculator.Result r = QuantileCalculator.compute(list, 2);
        assertEquals(new BigDecimal("0.01500000"), r.quantileReturns().get(0));
        assertEquals(new BigDecimal("0.03500000"), r.quantileReturns().get(1));
    }

    @Test
    void insufficientSampleReturnsNull() {
        assertNull(QuantileCalculator.compute(List.of(s("A", "1", 0.1), s("B", "2", 0.2)), 5));
    }
}
