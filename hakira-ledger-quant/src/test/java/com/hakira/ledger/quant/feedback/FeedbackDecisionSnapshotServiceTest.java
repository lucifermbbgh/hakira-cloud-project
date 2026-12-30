package com.hakira.ledger.quant.feedback;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Date;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class FeedbackDecisionSnapshotServiceTest {
    @Test
    void viewReturnsSnapshotStateAndReason() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of(Map.of(
                "feedback_use", "OBSERVED_ONLY",
                "reason_text", "反馈因子验证为证据不足",
                "as_of_date", Date.valueOf("2026-12-28"),
                "validation_status", "INSUFFICIENT")));
        FeedbackDecisionSnapshotService svc = new FeedbackDecisionSnapshotService(jdbc, new ObjectMapper());
        Map<String,Object> v = svc.view("QD-TEST");
        assertEquals("OBSERVED_ONLY", v.get("state"));
        assertEquals("仅观察，未用于本次买入判断", v.get("stateText"));
        assertTrue(String.valueOf(v.get("reason")).contains("证据不足"));
        assertEquals("2026-12-28", v.get("asOfDate"));
    }

    @Test
    void ensureForDecisionIsIdempotentWhenSnapshotExists() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any())).thenReturn(1);
        FeedbackDecisionSnapshotService svc = new FeedbackDecisionSnapshotService(jdbc, new ObjectMapper());
        int n = svc.ensureForDecision("QD-TEST", "SIM-QTEST-01", "QR-MED", 1,
                java.time.LocalDate.of(2026, 12, 28), "alice");
        assertEquals(0, n);
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    @Test
    void currentValidationInsufficientResolvesObservedOnly() {
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        when(jdbc.queryForList(anyString(), any(Object[].class))).thenReturn(List.of(Map.of(
                "validation_id", "VL-1",
                "metric_code", "FB_WIN_RATE_20D",
                "sample_status", "INSUFFICIENT",
                "status", "SUCCESS",
                "date_from", Date.valueOf("2026-12-07"),
                "date_to", Date.valueOf("2026-12-29"),
                "created_at", new java.sql.Timestamp(System.currentTimeMillis()))));
        when(jdbc.queryForObject(anyString(), eq(Integer.class), any())).thenReturn(0);
        when(jdbc.update(anyString(), any(Object[].class))).thenReturn(1);
        FeedbackDecisionSnapshotService svc = new FeedbackDecisionSnapshotService(jdbc, new ObjectMapper());
        int n = svc.ensureForDecision("QD-TEST", "SIM-QTEST-01", "QR-MED", 1,
                java.time.LocalDate.of(2026, 12, 28), "alice");
        assertEquals(1, n);
    }
}
