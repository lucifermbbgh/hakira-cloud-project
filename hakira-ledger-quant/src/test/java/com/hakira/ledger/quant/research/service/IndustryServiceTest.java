package com.hakira.ledger.quant.research.service;

import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.SurefireWarmupBase;
import com.hakira.ledger.quant.research.mapper.ResearchIndustryRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class IndustryServiceTest extends SurefireWarmupBase {
    @Mock private ResearchIndustryRepository repo;
    @InjectMocks private IndustryService service;

    private static Map<String, Object> snap(String id, LocalDate asOf, LocalDateTime captured) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("snapshot_id", id); s.put("standard_code", "SW2021"); s.put("standard_name", "申万行业分类（2021版）");
        s.put("standard_version", "2021"); s.put("as_of_date", java.sql.Date.valueOf(asOf));
        s.put("authority", "MANUAL_SEED"); s.put("is_official", 0); s.put("is_poc", 0);
        s.put("source_name", "manual_seed_sw2021_v0"); s.put("source_url", null); s.put("license_ref", null);
        s.put("license_note", "非官方人工种子"); s.put("captured_at", java.sql.Timestamp.valueOf(captured));
        s.put("node_count", 2); s.put("root_count", 1); s.put("member_count", 2); s.put("max_depth", 2);
        s.put("checksum", "h"); s.put("checksum_version", "IND_SNAPSHOT_V1"); s.put("status", "PUBLISHED");
        return s;
    }

    private static Map<String, Object> nrow(String code, String name, int level, String parent) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("industry_code", code); m.put("industry_name", name); m.put("level", level); m.put("parent_code", parent);
        return m;
    }

    private static List<Map<String, Object>> nodes() {
        return List.of(nrow("SW21-MED", "医药生物", 1, null), nrow("SW21-MED-CHEM", "化学制药", 2, "SW21-MED"));
    }

    @Test
    void treeEffectiveAsOfResolvesSnapshotWithoutFuture() {
        Map<String, Object> s = snap("S1", LocalDate.of(2026, 12, 23), LocalDateTime.of(2026, 12, 23, 22, 7, 59));
        when(repo.resolveSnapshot("SW2021", LocalDate.of(2026, 12, 25))).thenReturn(s);
        when(repo.nodes("S1")).thenReturn(nodes());
        when(repo.memberCounts("S1")).thenReturn(List.of(Map.of("industry_code", "SW21-MED-CHEM", "cnt", 2)));
        Map<String, Object> out = service.tree("SW2021", "2026-12-25", null);
        List<Map<String, Object>> standards = (List<Map<String, Object>>) out.get("standards");
        Map<String, Object> e = standards.get(0);
        assertEquals("EFFECTIVE_ASOF", e.get("resolution")); assertEquals("2026-12-23", e.get("snapshotAsOfDate"));
        assertFalse((Boolean) e.get("exactAsOfMatch")); assertFalse((Boolean) e.get("capturedAfterAsOf"));
        assertEquals(1, ((List<?>) e.get("roots")).size()); assertEquals(2, e.get("memberCount"));
        assertTrue(((List<?>) e.get("warnings")).isEmpty());
    }

    @Test
    void capturedAfterAsOfWarningIsObjectArray() {
        Map<String, Object> s = snap("S2", LocalDate.of(2026, 12, 26), LocalDateTime.of(2026, 12, 27, 0, 30));
        when(repo.resolveSnapshot("SW2021", LocalDate.of(2026, 12, 26))).thenReturn(s);
        when(repo.nodes("S2")).thenReturn(nodes());
        when(repo.memberCounts("S2")).thenReturn(List.of());
        Map<String, Object> out = service.tree("SW2021", "2026-12-26", null);
        Map<String, Object> e = ((List<Map<String, Object>>) out.get("standards")).get(0);
        assertTrue((Boolean) e.get("capturedAfterAsOf"));
        List<Map<String, Object>> warnings = (List<Map<String, Object>>) e.get("warnings");
        assertEquals("INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF", warnings.get(0).get("code"));
        assertNotNull(warnings.get(0).get("capturedAt"));
    }

    @Test
    void membersNoSnapshotAndUnreachableNode() {
        when(repo.resolveSnapshot("SW2021", LocalDate.of(2026, 12, 22))).thenReturn(null);
        Map<String, Object> out = service.members("SW21-MED", "SW2021", "2026-12-22", null, true);
        assertEquals("NO_SNAPSHOT", out.get("resolution"));
        assertEquals("INDUSTRY_SNAPSHOT_NOT_AVAILABLE", out.get("reasonCode"));
        assertTrue(((List<?>) out.get("members")).isEmpty());

        Map<String, Object> cyc = snap("S3", LocalDate.of(2026, 12, 23), LocalDateTime.of(2026, 12, 23, 22, 7, 59));
        when(repo.resolveSnapshot("SW2021", LocalDate.of(2026, 12, 25))).thenReturn(cyc);
        when(repo.nodes("S3")).thenReturn(List.of(
                Map.of("industry_code", "C1", "industry_name", "环1", "level", 1, "parent_code", "C2"),
                Map.of("industry_code", "C2", "industry_name", "环2", "level", 1, "parent_code", "C1")));
        when(repo.memberCounts("S3")).thenReturn(List.of());
        BizException ex = assertThrows(BizException.class, () -> service.members("C1", "SW2021", "2026-12-25", null, true));
        assertTrue(ex.getMessage().contains("INDUSTRY_CODE_NOT_REACHABLE"));
        BizException ex2 = assertThrows(BizException.class, () -> service.members("NOPE", "SW2021", "2026-12-25", null, true));
        assertTrue(ex2.getMessage().contains("INDUSTRY_CODE_NOT_FOUND"));
    }

    @Test
    void resolveForCreationRejectsCrossStandardAndUnpublishedExplicitSnapshot() {
        Map<String, Object> s = snap("S9", LocalDate.of(2026, 12, 23), LocalDateTime.of(2026, 12, 23, 22, 7, 59));
        when(repo.snapshotById("S9")).thenReturn(s);
        assertSame(s, service.resolveForCreation(null, LocalDate.of(2026, 12, 25), "S9"));
        BizException cross = assertThrows(BizException.class,
                () -> service.resolveForCreation("SW2030", LocalDate.of(2026, 12, 25), "S9"));
        assertTrue(cross.getMessage().contains("INDUSTRY_SNAPSHOT_NOT_FOUND"));
        Map<String, Object> other = snap("S7", LocalDate.of(2026, 12, 23), LocalDateTime.of(2026, 12, 23, 22, 7, 59));
        other.put("standard_code", "OTHER");
        when(repo.snapshotById("S7")).thenReturn(other);
        BizException defaultCross = assertThrows(BizException.class,
                () -> service.resolveForCreation(null, LocalDate.of(2026, 12, 25), "S7"));
        assertTrue(defaultCross.getMessage().contains("INDUSTRY_SNAPSHOT_NOT_FOUND"));
        Map<String, Object> draft = snap("S8", LocalDate.of(2026, 12, 23), LocalDateTime.of(2026, 12, 23, 22, 7, 59));
        draft.put("status", "DRAFT");
        when(repo.snapshotById("S8")).thenReturn(draft);
        BizException unpublished = assertThrows(BizException.class,
                () -> service.resolveForCreation("SW2021", LocalDate.of(2026, 12, 25), "S8"));
        assertTrue(unpublished.getMessage().contains("INDUSTRY_SNAPSHOT_NOT_AVAILABLE"));
    }


    @Test
    void listSnapshotsDefaultsToPublished() {
        when(repo.listSnapshots(null, "PUBLISHED", 20, 0)).thenReturn(List.of());
        when(repo.countSnapshots(null, "PUBLISHED")).thenReturn(0L);
        Map<String, Object> out = service.listSnapshots(null, null, null, null);
        assertEquals(0L, out.get("total")); assertEquals(20, out.get("limit")); assertEquals(0, out.get("offset"));
        verify(repo).listSnapshots(null, "PUBLISHED", 20, 0);
        verify(repo).countSnapshots(null, "PUBLISHED");
    }
}
