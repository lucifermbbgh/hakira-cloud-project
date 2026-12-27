package com.hakira.ledger.spark.dataset;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 详设 v1.2 §4.1：--asOf 必填、--from 默认 2018-01-02、日期格式错/未知项 → 退出 2。 */
class ResearchDatasetBuildOptionsTest {
    @Test
    void defaultsApplyWhenOnlyAsOfGiven() {
        ResearchDatasetBuildOptions o = ResearchDatasetBuildOptions.parse(
                new String[]{"--asOf", "2026-12-25"});
        assertEquals(LocalDate.parse("2026-12-25"), o.asOf());
        assertEquals(LocalDate.parse("2018-01-02"), o.from());
        assertTrue(o.triggeredBy() != null && !o.triggeredBy().isBlank());
        assertEquals(ResearchDatasetConstants.DEFAULT_FROM, o.from());
    }

    @Test
    void parsesInlineValuesAndTriggeredBy() {
        ResearchDatasetBuildOptions o = ResearchDatasetBuildOptions.parse(new String[]{
                "--asOf=2026-12-25", "--from=2026-01-05", "--triggeredBy", "qa"});
        assertEquals(LocalDate.parse("2026-12-25"), o.asOf());
        assertEquals(LocalDate.parse("2026-01-05"), o.from());
        assertEquals("qa", o.triggeredBy());
    }

    @Test
    void missingAsOfOrBadDateFormatOrUnknownOptionOrFromAfterAsOfAreIllegalArguments() {
        assertThrows(IllegalArgumentException.class, () ->
                ResearchDatasetBuildOptions.parse(new String[]{"--from", "2026-01-05"}));
        assertThrows(IllegalArgumentException.class, () ->
                ResearchDatasetBuildOptions.parse(new String[]{"--asOf", "20261225"}));
        assertThrows(IllegalArgumentException.class, () ->
                ResearchDatasetBuildOptions.parse(new String[]{"--asOf", "2026-12-25", "--bogus", "x"}));
        assertThrows(IllegalArgumentException.class, () ->
                ResearchDatasetBuildOptions.parse(new String[]{"--asOf", "2026-12-25", "--from"}));
        assertThrows(IllegalArgumentException.class, () ->
                ResearchDatasetBuildOptions.parse(new String[]{"--asOf", "2026-12-25", "--from", "2026-12-26"}));
        assertThrows(IllegalArgumentException.class, () ->
                ResearchDatasetBuildOptions.parse(new String[]{"--asOf"}));
    }

    @Test
    void identifierFormatsFollowDesign() {
        assertEquals("hakira:research:dataset:2026-12-25",
                ResearchDatasetConstants.lockName(LocalDate.parse("2026-12-25")));
        assertEquals("QPR-20261225-DATASET_BUILD",
                ResearchDatasetConstants.runId(LocalDate.parse("2026-12-25")));
        assertEquals("QPA-20261225-DATASET_BUILD-0001",
                ResearchDatasetConstants.attemptId(LocalDate.parse("2026-12-25"), 1));
        assertEquals("DSV-20261225-0002",
                ResearchDatasetConstants.datasetVersionId(LocalDate.parse("2026-12-25"), 2));
        assertEquals("P3_R1_RESEARCH_DATA|2026-12-25|DATASET_BUILD",
                ResearchDatasetConstants.runKey(LocalDate.parse("2026-12-25")));
    }
}
