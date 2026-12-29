package com.hakira.ledger.quant.tca;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class TcaCalculatorTest {
    @Test void buyHigherPriceIsAdverse() {
        assertEquals(new BigDecimal("100.0000"), TcaCalculator.slippageBps("BUY", new BigDecimal("10.10"), new BigDecimal("10.00")));
        assertEquals(new BigDecimal("-100.0000"), TcaCalculator.slippageBps("BUY", new BigDecimal("9.90"), new BigDecimal("10.00")));
    }

    @Test void sellLowerPriceIsAdverse() {
        assertEquals(new BigDecimal("100.0000"), TcaCalculator.slippageBps("SELL", new BigDecimal("9.90"), new BigDecimal("10.00")));
        assertEquals(new BigDecimal("-100.0000"), TcaCalculator.slippageBps("SELL", new BigDecimal("10.10"), new BigDecimal("10.00")));
    }

    @Test void noBenchmarkMeansNullNotZero() {
        assertNull(TcaCalculator.slippageBps("NEXT_OPEN", new BigDecimal("10.00"), null));
        assertNull(TcaCalculator.slippageBps("SELL", null, new BigDecimal("10.00")));
        assertNull(TcaCalculator.slippageBps("SELL", new BigDecimal("10.00"), BigDecimal.ZERO));
        assertNull(TcaCalculator.shortfallAmount("BUY", new BigDecimal("10.00"), null, 100));
    }

    @Test void shortfallIsSignedSideAwareMoney() {
        assertEquals(new BigDecimal("10.00"), TcaCalculator.shortfallAmount("BUY", new BigDecimal("10.10"), new BigDecimal("10.00"), 100));
        assertEquals(new BigDecimal("10.00"), TcaCalculator.shortfallAmount("SELL", new BigDecimal("9.90"), new BigDecimal("10.00"), 100));
        assertEquals(new BigDecimal("-10.00"), TcaCalculator.shortfallAmount("SELL", new BigDecimal("10.10"), new BigDecimal("10.00"), 100));
    }

    @Test void weightedBpsUsesBenchmarkNotional() {
        assertEquals(new BigDecimal("10.0000"), TcaCalculator.weightedBps(new BigDecimal("100.00"), new BigDecimal("100000.00")));
        assertNull(TcaCalculator.weightedBps(BigDecimal.ZERO, BigDecimal.ZERO));
        assertEquals(new BigDecimal("0.50000000"), TcaCalculator.ratio(5, 10));
        assertNull(TcaCalculator.ratio(5, 0));
    }
}
