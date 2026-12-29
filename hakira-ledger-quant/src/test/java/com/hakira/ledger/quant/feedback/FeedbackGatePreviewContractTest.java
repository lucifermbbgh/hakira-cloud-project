package com.hakira.ledger.quant.feedback;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class FeedbackGatePreviewContractTest {
    @Test
    void sourceIsReadOnlyAndDeclaresShadowOnly() throws Exception {
        String s = java.nio.file.Files.readString(java.nio.file.Path.of("src/main/java/com/hakira/ledger/quant/feedback/FeedbackGatePreviewService.java"));
        assertTrue(s.contains("shadowOnly"));
        assertTrue(s.contains("productionPolicy"));
        assertTrue(s.contains("RETROSPECTIVE_OUTCOMES"));
        assertTrue(s.contains("quant_decision_review"));
        assertTrue(!s.contains("INSERT ") && !s.contains("UPDATE ") && !s.contains("DELETE "));
    }
}