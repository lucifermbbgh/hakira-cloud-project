package com.hakira.ledger.quant.research.r2.service;

import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.research.r2.mapper.R2Repository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ExperimentGuardTest extends SurefireWarmupBase {
    @Mock private R2Repository repo;
    private static final LocalDate DEC = LocalDate.of(2026, 12, 27);

    private Map<String, Object> row(String status, String ts) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("experiment_id", "E1"); m.put("status", status);
        m.put("registered_at", Timestamp.valueOf(ts));
        return m;
    }

    @Test
    void blankExperimentIdIsNoop() {
        ExperimentGuard g = new ExperimentGuard(repo);
        g.check(null, DEC); g.check("   ", DEC);
        verifyNoInteractions(repo);
    }

    @Test
    void missingExperimentRejected() {
        when(repo.findExperiment("E1")).thenReturn(null);
        BizException e = assertThrows(BizException.class, () -> new ExperimentGuard(repo).check("E1", DEC));
        assertTrue(e.getMessage().contains("EXPERIMENT_NOT_FOUND"));
    }

    @Test
    void nonRegisteredRejected() {
        when(repo.findExperiment("E1")).thenReturn(row("DRAFT", "2026-12-27 00:00:00"));
        BizException e = assertThrows(BizException.class, () -> new ExperimentGuard(repo).check("E1", DEC));
        assertTrue(e.getMessage().contains("EXPERIMENT_NOT_REGISTERED"));
    }

    @Test
    void decisionBeforeRegistrationRejected() {
        when(repo.findExperiment("E1")).thenReturn(row("REGISTERED", "2026-12-27 00:00:00"));
        BizException e = assertThrows(BizException.class, () -> new ExperimentGuard(repo).check("E1", LocalDate.of(2026, 12, 26)));
        assertTrue(e.getMessage().contains("EXPERIMENT_NOT_YET_REGISTERED"));
    }

    @Test
    void registeredOnSameDayPasses() {
        when(repo.findExperiment("E1")).thenReturn(row("REGISTERED", "2026-12-27 00:00:00"));
        assertDoesNotThrow(() -> new ExperimentGuard(repo).check("E1", DEC));
    }
}
