package com.hakira.ledger.spark.job;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DailyQualityRulesTest {
    private static final LocalDate T = LocalDate.parse("2026-12-28");
    private static final LocalDateTime AS_OF = LocalDateTime.parse("2026-12-28T18:00:00");
    private static final LocalDateTime NOW = LocalDateTime.parse("2026-12-28T19:00:00");

    private static DailyQualityRules.QualityResult find(List<DailyQualityRules.QualityResult> rs, String code) {
        return rs.stream().filter(r -> r.ruleCode.equals(code)).findFirst().orElseThrow();
    }

    @Test
    void emptyDayFailsHasEvents() {
        List<DailyQualityRules.QualityResult> rs = DailyQualityRules.evaluate(0, 0, 0, false, null, "cs", AS_OF, T, NOW);
        assertEquals("FAIL", find(rs, "DAILY_HAS_EVENTS").status);
        assertEquals("FAIL", DailyQualityRules.overall(rs));
    }

    @Test
    void lateOnlyWarnsAndDlqFails() {
        List<DailyQualityRules.QualityResult> warn = DailyQualityRules.evaluate(3, 1, 0, false, null, "cs", AS_OF, T, NOW);
        assertEquals("WARN", find(warn, "DAILY_LATE_EVENTS").status);
        assertEquals("WARN", DailyQualityRules.overall(warn));
        List<DailyQualityRules.QualityResult> fail = DailyQualityRules.evaluate(3, 0, 1, false, null, "cs", AS_OF, T, NOW);
        assertEquals("FAIL", find(fail, "DAILY_DLQ_OPEN").status);
        assertEquals("FAIL", DailyQualityRules.overall(fail));
    }

    @Test
    void checksumMismatchOnlyForExistingPublished() {
        List<DailyQualityRules.QualityResult> mismatch = DailyQualityRules.evaluate(3, 0, 0, true, "old", "new", AS_OF, T, NOW);
        assertEquals("FAIL", find(mismatch, "SNAPSHOT_CHECKSUM_REPRODUCIBLE").status);
        List<DailyQualityRules.QualityResult> same = DailyQualityRules.evaluate(3, 0, 0, true, "same", "same", AS_OF, T, NOW);
        assertEquals("PASS", find(same, "SNAPSHOT_CHECKSUM_REPRODUCIBLE").status);
        List<DailyQualityRules.QualityResult> absent = DailyQualityRules.evaluate(3, 0, 0, false, null, "new", AS_OF, T, NOW);
        assertEquals("PASS", find(absent, "SNAPSHOT_CHECKSUM_REPRODUCIBLE").status);
    }

    @Test
    void asOfRangeUses60SecondTolerance() {
        LocalDateTime justAfter = NOW.plusSeconds(60);
        assertEquals("PASS", find(DailyQualityRules.evaluate(1, 0, 0, false, null, "cs", justAfter, T, NOW), "AS_OF_RANGE_VALID").status);
        LocalDateTime tooFar = NOW.plusSeconds(61);
        assertEquals("FAIL", find(DailyQualityRules.evaluate(1, 0, 0, false, null, "cs", tooFar, T, NOW), "AS_OF_RANGE_VALID").status);
        LocalDateTime beforeDay = T.atStartOfDay().minusNanos(1000);
        assertEquals("FAIL", find(DailyQualityRules.evaluate(1, 0, 0, false, null, "cs", beforeDay, T, NOW), "AS_OF_RANGE_VALID").status);
    }
}
