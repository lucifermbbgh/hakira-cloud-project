package com.hakira.ledger.quant.research.support;

import com.hakira.ledger.quant.SurefireWarmupBase;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class IndustryTreeBuilderTest extends SurefireWarmupBase {
    private static IndustryTreeBuilder.Node n(String code, String name, int level, String parent) {
        return new IndustryTreeBuilder.Node(code, name, level, parent);
    }

    @Test
    void multiRootRecursiveWithCounts() {
        List<IndustryTreeBuilder.Node> nodes = List.of(
                n("MED", "医药生物", 1, null),
                n("MED-CHEM", "化学制药", 2, "MED"),
                n("MED-TCM", "中药", 2, "MED"),
                n("BANK", "银行", 1, null),
                n("BANK-BIG", "国有大型银行", 2, "BANK"),
                n("BANK-BIG-III", "国有大型银行Ⅲ", 3, "BANK-BIG"));
        Map<String, Integer> direct = new LinkedHashMap<>();
        direct.put("MED-CHEM", 15); direct.put("MED-TCM", 13); direct.put("BANK-BIG-III", 6);
        IndustryTreeBuilder.Forest f = IndustryTreeBuilder.build("SNAP1", nodes, direct);
        assertEquals(2, f.rootCount); assertEquals(3, f.maxDepth); assertEquals(6, f.nodeCount);
        assertEquals(34, f.memberCount); assertTrue(f.warnings.isEmpty()); assertTrue(f.orphans.isEmpty());
        Map<String, Object> med = f.roots.stream().map(x -> (Map<String, Object>) x).filter(x -> "MED".equals(x.get("industryCode"))).findFirst().orElseThrow();
        assertEquals(28, med.get("subtreeMemberCount"));
        assertEquals(2, ((List<?>) med.get("children")).size());
        assertEquals("SNAP1:MED", med.get("nodeKey"));
        Map<String, Object> bank = f.roots.stream().map(x -> (Map<String, Object>) x).filter(x -> "BANK".equals(x.get("industryCode"))).findFirst().orElseThrow();
        assertEquals(6, bank.get("subtreeMemberCount"));
        assertTrue(f.subtreeCodes("MED", true).containsAll(List.of("MED", "MED-CHEM", "MED-TCM")));
        assertEquals(1, f.subtreeCodes("MED", false).size());
    }

    @Test
    void orphanWithChildrenAllGoToOrphansAndAreFlat() {
        List<IndustryTreeBuilder.Node> nodes = List.of(
                n("ROOT", "根", 1, null),
                n("X", "孤儿", 2, "MISSING-PARENT"),
                n("Y", "孤儿子", 3, "X"));
        IndustryTreeBuilder.Forest f = IndustryTreeBuilder.build("S", nodes, Map.of("ROOT", 1, "X", 2, "Y", 3));
        assertEquals(1, f.rootCount); assertEquals(2, f.orphans.size());
        List<String> orphanCodes = new ArrayList<>();
        for (Map<String, Object> o : f.orphans) {
            orphanCodes.add((String) o.get("industryCode"));
            assertFalse(o.containsKey("children")); assertFalse(o.containsKey("subtreeMemberCount"));
        }
        assertEquals(List.of("X", "Y"), orphanCodes);
        Map<String, Object> ow = f.warnings.stream().filter(w -> "INDUSTRY_TREE_ORPHAN".equals(w.get("code"))).findFirst().orElseThrow();
        assertEquals(2, ow.get("orphanCount")); assertEquals(2, ((List<?>) ow.get("nodeKeys")).size());
    }

    @Test
    void rootlessPureCycleReportsCycleWarningAndOrphansNodes() {
        List<IndustryTreeBuilder.Node> nodes = List.of(
                n("C1", "环1", 1, "C2"), n("C2", "环2", 1, "C1"), n("D", "环下游", 2, "C1"));
        IndustryTreeBuilder.Forest f = IndustryTreeBuilder.build("S", nodes, Map.of());
        assertEquals(0, f.rootCount); assertTrue(f.roots.isEmpty());
        assertEquals(3, f.orphans.size());
        Map<String, Object> cw = f.warnings.stream().filter(w -> "INDUSTRY_TREE_CYCLE".equals(w.get("code"))).findFirst().orElseThrow();
        assertEquals(List.of("S:C1", "S:C2"), cw.get("nodeKeys"));
        assertTrue(f.validCodes.isEmpty());
    }

    @Test
    void warningsAlwaysUseObjectShapeWithCodeAndNodeKeys() {
        List<IndustryTreeBuilder.Node> nodes = List.of(
                n("R", "根", 1, null), n("C1", "环1", 2, "C2"), n("C2", "环2", 3, "C1"), n("D", "下游", 4, "C1"));
        IndustryTreeBuilder.Forest f = IndustryTreeBuilder.build("S", nodes, Map.of("R", 1));
        assertEquals(1, f.rootCount);
        assertEquals(3, f.orphans.size());
        assertFalse(f.warnings.isEmpty());
        for (Map<String, Object> w : f.warnings) {
            assertTrue(w.get("code") instanceof String);
            assertTrue(w.get("nodeKeys") instanceof List);
        }
        assertTrue(f.warnings.stream().anyMatch(w -> "INDUSTRY_TREE_CYCLE".equals(w.get("code"))));
    }
}
