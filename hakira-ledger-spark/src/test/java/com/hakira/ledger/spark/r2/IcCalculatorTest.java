package com.hakira.ledger.spark.r2;

import com.hakira.ledger.spark.r2.engine.IcCalculator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IcCalculatorTest {
    @Test
    void pearsonKnownValuesAndPerfectCorrelation() {
        assertEquals(0.8, IcCalculator.pearson(new double[]{1, 2, 3, 4}, new double[]{1, 3, 2, 4}), 1e-12);
        assertEquals(1.0, IcCalculator.pearson(new double[]{1, 2, 3, 4, 5}, new double[]{2, 4, 6, 8, 10}), 1e-12);
        assertEquals(-1.0, IcCalculator.pearson(new double[]{1, 2, 3, 4, 5}, new double[]{10, 8, 6, 4, 2}), 1e-12);
        assertNull(IcCalculator.pearson(new double[]{1, 1, 1}, new double[]{1, 2, 3}));
        assertNull(IcCalculator.pearson(new double[]{1, 2}, new double[]{1}));
        assertNull(IcCalculator.pearson(new double[]{1}, new double[]{2}));
    }

    @Test
    void spearmanUsesAverageRanksForTies() {
        double[] ranks = IcCalculator.averageRanks(new double[]{1, 2, 2, 3});
        assertEquals(1.0, ranks[0], 0);
        assertEquals(2.5, ranks[1], 0);
        assertEquals(2.5, ranks[2], 0);
        assertEquals(4.0, ranks[3], 0);
        Double s = IcCalculator.spearman(new double[]{1, 2, 2, 3}, new double[]{1, 2, 3, 4});
        assertEquals(0.94868330, IcCalculator.round(s, 8).doubleValue(), 1e-12);
        assertEquals(-1.0, IcCalculator.spearman(new double[]{5, 4, 3}, new double[]{1, 2, 3}), 1e-12);
        assertNull(IcCalculator.spearman(new double[]{2, 2, 2}, new double[]{1, 2, 3}));
    }

    @Test
    void roundingNullAndZero() {
        assertNull(IcCalculator.round((Double) null, 8));
        assertNull(IcCalculator.round(Double.NaN, 8));
        assertEquals(new BigDecimal("0.00000000"), IcCalculator.round(0.0, 8));
        assertEquals(8, IcCalculator.round(0.8, 8).scale());
    }
}