package com.hakira.ledger.quant.feedback;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FeedbackGatePreviewServiceTest {
    @Test
    void lossStreakCutoffIsInclusiveAndNullNeverBlocks() {
        assertFalse(FeedbackGatePreviewService.isBlocked(null, 2));
        assertFalse(FeedbackGatePreviewService.isBlocked(BigDecimal.ZERO, 2));
        assertFalse(FeedbackGatePreviewService.isBlocked(BigDecimal.ONE, 2));
        assertTrue(FeedbackGatePreviewService.isBlocked(BigDecimal.valueOf(2), 2));
        assertTrue(FeedbackGatePreviewService.isBlocked(BigDecimal.valueOf(3), 2));
        assertTrue(FeedbackGatePreviewService.isBlocked(BigDecimal.ZERO, 0));
    }
}
