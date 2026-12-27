package com.hakira.ledger.quant.research.support;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** PHASE3-07 多根树：全图 SCC 环检测 + roots 可达性；所有不可达节点进独立扁平 IndustryOrphanNode[]；warnings 为对象数组。 */
public final class IndustryTreeBuilder {
    private IndustryTreeBuilder() {}

    public record Node(String code, String name, int level, String parentCode) {}

    public static final class Forest {
        public final List<Map<String, Object>> roots;
        public final List<Map<String, Object>> orphans;
        public final List<Map<String, Object>> warnings;
        public final Map<String, Node> nodesByCode;
        public final Set<String> validCodes;
        public final Map<String, List<String>> validChildren;
        public final int nodeCount;
        public final int rootCount;
        public final int maxDepth;
        public final int memberCount;

        Forest(List<Map<String, Object>> roots, List<Map<String, Object>> orphans, List<Map<String, Object>> warnings,
               Map<String, Node> nodesByCode, Set<String> validCodes, Map<String, List<String>> validChildren,
               int nodeCount, int rootCount, int maxDepth, int memberCount) {
            this.roots = roots; this.orphans = orphans; this.warnings = warnings;
            this.nodesByCode = nodesByCode; this.validCodes = validCodes; this.validChildren = validChildren;
            this.nodeCount = nodeCount; this.rootCount = rootCount; this.maxDepth = maxDepth; this.memberCount = memberCount;
        }

        public Set<String> subtreeCodes(String code, boolean includeDescendants) {
            if (!validCodes.contains(code)) return Set.of();
            if (!includeDescendants) return Set.of(code);
            Set<String> out = new LinkedHashSet<>();
            Deque<String> st = new ArrayDeque<>(); st.push(code);
            while (!st.isEmpty()) {
                String c = st.pop();
                if (!out.add(c)) continue;
                for (String ch : validChildren.getOrDefault(c, List.of())) st.push(ch);
            }
            return out;
        }
    }

    private record NodeInfo(Node node, int direct) {}

    public static Forest build(String snapshotId, List<Node> inputNodes, Map<String, Integer> directCounts) {
        Map<String, Node> byCode = new LinkedHashMap<>();
        List<Node> sorted = new ArrayList<>(inputNodes);
        sorted.sort(Comparator.comparing(Node::code));
        for (Node n : sorted) byCode.putIfAbsent(n.code(), n);

        Map<String, List<String>> childAll = new HashMap<>();
        for (String c : byCode.keySet()) childAll.put(c, new ArrayList<>());
        for (Node n : byCode.values()) {
            if (n.parentCode() != null && byCode.containsKey(n.parentCode())) {
                childAll.get(n.parentCode()).add(n.code());
            }
        }
        for (List<String> l : childAll.values()) Collections.sort(l);

        // Kosaraju SCC（迭代）：所有环分量都检测，不依赖是否有根/是否从根可达
        Set<String> seen = new HashSet<>();
        List<String> order = new ArrayList<>();
        for (String start : byCode.keySet()) {
            if (seen.contains(start)) continue;
            seen.add(start);
            Map<String, Integer> idx = new HashMap<>();
            Deque<String> st = new ArrayDeque<>(); st.push(start);
            while (!st.isEmpty()) {
                String cur = st.peek();
                List<String> ch = childAll.getOrDefault(cur, List.of());
                int i = idx.getOrDefault(cur, 0);
                while (i < ch.size() && seen.contains(ch.get(i))) i++;
                if (i < ch.size()) {
                    idx.put(cur, i + 1);
                    String nxt = ch.get(i);
                    seen.add(nxt);
                    st.push(nxt);
                } else {
                    order.add(cur);
                    st.pop();
                }
            }
        }
        Map<String, List<String>> rev = new HashMap<>();
        for (String c : byCode.keySet()) rev.put(c, new ArrayList<>());
        for (Map.Entry<String, List<String>> e : childAll.entrySet()) {
            for (String ch : e.getValue()) rev.get(ch).add(e.getKey());
        }
        Map<String, Integer> compId = new HashMap<>();
        List<List<String>> cyclicComponents = new ArrayList<>();
        Set<String> cyclicCodes = new HashSet<>();
        int cid = 0;
        for (int oi = order.size() - 1; oi >= 0; oi--) {
            String start = order.get(oi);
            if (compId.containsKey(start)) continue;
            List<String> comp = new ArrayList<>();
            Deque<String> st = new ArrayDeque<>(); st.push(start); compId.put(start, cid);
            while (!st.isEmpty()) {
                String cur = st.pop(); comp.add(cur);
                for (String p : rev.getOrDefault(cur, List.of())) {
                    if (!compId.containsKey(p)) { compId.put(p, cid); st.push(p); }
                }
            }
            boolean cyclic = comp.size() > 1;
            if (!cyclic) cyclic = childAll.getOrDefault(comp.get(0), List.of()).contains(comp.get(0));
            if (cyclic) { Collections.sort(comp); cyclicComponents.add(comp); cyclicCodes.addAll(comp); }
            cid++;
        }
        cyclicComponents.sort(Comparator.comparing(c -> c.isEmpty() ? "" : c.get(0)));

        // roots 可达性（不进入环分量）
        Set<String> valid = new HashSet<>();
        Deque<String> st = new ArrayDeque<>();
        List<String> rootCodes = new ArrayList<>();
        for (Node n : byCode.values()) if (n.parentCode() == null) rootCodes.add(n.code());
        Collections.sort(rootCodes);
        for (String r : rootCodes) if (!cyclicCodes.contains(r)) st.push(r);
        while (!st.isEmpty()) {
            String c = st.pop();
            if (!valid.add(c)) continue;
            for (String ch : childAll.getOrDefault(c, List.of())) {
                if (!cyclicCodes.contains(ch)) st.push(ch);
            }
        }

        Map<String, List<String>> validChildren = new HashMap<>();
        for (String c : byCode.keySet()) validChildren.put(c, new ArrayList<>());
        for (String c : valid) {
            for (String ch : childAll.getOrDefault(c, List.of())) {
                if (valid.contains(ch)) validChildren.get(c).add(ch);
            }
            Collections.sort(validChildren.get(c));
        }

        List<Map<String, Object>> warnings = new ArrayList<>();
        for (List<String> comp : cyclicComponents) {
            Map<String, Object> w = new LinkedHashMap<>();
            w.put("code", "INDUSTRY_TREE_CYCLE");
            List<String> keys = new ArrayList<>();
            for (String c : comp) keys.add(nodeKey(snapshotId, c));
            w.put("nodeKeys", keys);
            warnings.add(w);
        }

        List<Node> orphanNodes = new ArrayList<>();
        for (Node n : byCode.values()) if (!valid.contains(n.code())) orphanNodes.add(n);
        orphanNodes.sort(Comparator.comparingInt(Node::level).thenComparing(Node::code));
        List<Map<String, Object>> orphans = new ArrayList<>();
        List<String> orphanKeys = new ArrayList<>();
        for (Node n : orphanNodes) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("nodeKey", nodeKey(snapshotId, n.code()));
            o.put("industryCode", n.code());
            o.put("industryName", n.name());
            o.put("level", n.level());
            o.put("parentCode", n.parentCode());
            o.put("directMemberCount", directCounts.getOrDefault(n.code(), 0));
            orphans.add(o);
            orphanKeys.add(nodeKey(snapshotId, n.code()));
        }
        if (!orphans.isEmpty()) {
            Collections.sort(orphanKeys);
            Map<String, Object> w = new LinkedHashMap<>();
            w.put("code", "INDUSTRY_TREE_ORPHAN");
            w.put("orphanCount", orphans.size());
            w.put("nodeKeys", orphanKeys);
            warnings.add(w);
        }

        Map<String, Map<String, Object>> treeNodes = new HashMap<>();
        List<Map<String, Object>> roots = new ArrayList<>();
        for (String r : rootCodes) if (valid.contains(r)) roots.add(buildNode(snapshotId, byCode, validChildren, directCounts, treeNodes, r));
        int maxDepth = 0;
        for (String c : valid) maxDepth = Math.max(maxDepth, byCode.get(c).level());
        int memberCount = 0; for (Integer v : directCounts.values()) if (v != null) memberCount += v;
        return new Forest(roots, orphans, warnings, byCode, valid, validChildren, byCode.size(), roots.size(), maxDepth, memberCount);
    }

    private static Map<String, Object> buildNode(String snapshotId, Map<String, Node> byCode, Map<String, List<String>> validChildren,
                                                 Map<String, Integer> directCounts, Map<String, Map<String, Object>> memo, String code) {
        Map<String, Object> cached = memo.get(code);
        if (cached != null) return cached;
        Node n = byCode.get(code);
        int direct = directCounts.getOrDefault(code, 0);
        int subtree = direct;
        List<Map<String, Object>> children = new ArrayList<>();
        for (String ch : validChildren.getOrDefault(code, List.of())) {
            Map<String, Object> cm = buildNode(snapshotId, byCode, validChildren, directCounts, memo, ch);
            children.add(cm);
            subtree += (Integer) cm.get("subtreeMemberCount");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("nodeKey", nodeKey(snapshotId, code));
        out.put("industryCode", code);
        out.put("industryName", n == null ? code : n.name());
        out.put("level", n == null ? 0 : n.level());
        out.put("parentCode", n == null ? null : n.parentCode());
        out.put("directMemberCount", direct);
        out.put("subtreeMemberCount", subtree);
        out.put("children", children);
        memo.put(code, out);
        return out;
    }

    public static String nodeKey(String snapshotId, String industryCode) { return snapshotId + ":" + industryCode; }
}