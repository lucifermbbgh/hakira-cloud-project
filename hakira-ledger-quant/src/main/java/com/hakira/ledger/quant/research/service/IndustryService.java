package com.hakira.ledger.quant.research.service;

import com.hakira.ledger.quant.research.mapper.ResearchIndustryRepository;
import com.hakira.ledger.quant.research.support.IndustryTreeBuilder;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** PHASE3-07 时点行业：快照解析/多根森林/成员（as_of_date <= T，不回落未来；warnings 为对象数组）。 */
@Service
@RequiredArgsConstructor
public class IndustryService {
    public static final String DEFAULT_STANDARD = "SW2021";
    private final ResearchIndustryRepository repo;

    public Map<String, Object> listSnapshots(String standardCode, String status, Integer limitRaw, Integer offsetRaw) {
        int limit = ResearchSupport.parseLimit(limitRaw, 20, 200);
        int offset = ResearchSupport.parseOffset(offsetRaw);
        String st = status == null || status.isBlank() ? "PUBLISHED" : status.trim();
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : repo.listSnapshots(standardCode, st, limit, offset)) items.add(snapshotSummary(r));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", items); out.put("total", repo.countSnapshots(standardCode, st));
        out.put("limit", limit); out.put("offset", offset);
        return out;
    }

    public Map<String, Object> tree(String standardCode, String asOfRaw, String snapshotId) {
        LocalDate asOf = ResearchSupport.parseDateOrNull(asOfRaw, "asOf");
        List<Map<String, Object>> standards = new ArrayList<>();
        if (snapshotId != null && !snapshotId.isBlank()) {
            Map<String, Object> snap = repo.snapshotById(snapshotId.trim());
            if (snap == null) throw ResearchSupport.bad("INDUSTRY_SNAPSHOT_NOT_FOUND", snapshotId);
            standards.add(standardEntry(snap, "EXPLICIT", asOf, null, null));
        } else if (standardCode != null && !standardCode.isBlank()) {
            String std = standardCode.trim();
            standards.add(resolveStandardEntry(std, asOf, null));
        } else {
            Map<String, Map<String, String>> meta = new TreeMap<>();
            for (Map<String, Object> r : repo.distinctSnapshotStandards()) {
                Map<String, String> m = new LinkedHashMap<>();
                m.put("name", ResearchSupport.str(r.get("standard_name"))); m.put("version", ResearchSupport.str(r.get("standard_version")));
                meta.put(ResearchSupport.str(r.get("standard_code")), m);
            }
            for (Map<String, Object> r : repo.legacyStandards()) {
                meta.putIfAbsent(ResearchSupport.str(r.get("standard_code")), Map.of(
                        "name", ResearchSupport.str(r.get("standard_name")), "version", ResearchSupport.str(r.get("standard_version"))));
            }
            for (String std : meta.keySet()) standards.add(resolveStandardEntry(std, asOf, meta.get(std)));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("asOf", asOf == null ? null : asOf.toString());
        out.put("standards", standards);
        return out;
    }

    private Map<String, Object> resolveStandardEntry(String standardCode, LocalDate asOf, Map<String, String> meta) {
        Map<String, Object> snap = repo.resolveSnapshot(standardCode, asOf);
        if (snap == null) return noSnapshotEntry(standardCode, asOf, meta);
        String resolution = asOf != null ? "EFFECTIVE_ASOF" : "LATEST";
        return standardEntry(snap, resolution, asOf, null, meta);
    }

    private Map<String, String> standardMeta(String standardCode) {
        for (Map<String, Object> r : repo.legacyStandards()) {
            if (standardCode.equals(ResearchSupport.str(r.get("standard_code")))) {
                return Map.of("name", String.valueOf(r.getOrDefault("standard_name", "")),
                        "version", String.valueOf(r.getOrDefault("standard_version", "")));
            }
        }
        return null;
    }

    private Map<String, Object> noSnapshotEntry(String standardCode, LocalDate asOf, Map<String, String> meta) {
        Map<String, String> m = meta != null ? meta : standardMeta(standardCode);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("standardCode", standardCode);
        out.put("standardName", m == null ? null : m.get("name"));
        out.put("standardVersion", m == null ? null : m.get("version"));
        out.put("snapshotId", null); out.put("snapshotAsOfDate", null);
        out.put("requestedAsOf", asOf == null ? null : asOf.toString());
        out.put("resolution", "NO_SNAPSHOT"); out.put("exactAsOfMatch", null);
        out.put("reasonCode", "INDUSTRY_SNAPSHOT_NOT_AVAILABLE");
        out.put("authority", null); out.put("isOfficial", false); out.put("isPoc", false);
        out.put("sourceName", null); out.put("sourceUrl", null); out.put("licenseRef", null); out.put("licenseNote", null);
        out.put("capturedAt", null); out.put("capturedAfterAsOf", false);
        out.put("nodeCount", 0); out.put("rootCount", 0); out.put("memberCount", 0); out.put("maxDepth", 0);
        out.put("roots", List.of()); out.put("orphans", List.of()); out.put("warnings", List.of());
        return out;
    }

    private Map<String, Object> standardEntry(Map<String, Object> snap, String resolution, LocalDate asOf,
                                              Map<String, String> meta, Map<String, String> overrideMeta) {
        Map<String, String> m = overrideMeta != null ? overrideMeta : meta;
        String snapshotId = ResearchSupport.str(snap.get("snapshot_id"));
        LocalDate snapAsOf = ResearchSupport.toLocalDate(snap.get("as_of_date"));
        LocalDate capturedDate = ResearchSupport.toLocalDate(snap.get("captured_at"));
        boolean capturedAfter = asOf != null && capturedDate != null && capturedDate.isAfter(asOf);
        IndustryTreeBuilder.Forest forest = buildForest(snap);
        List<Object> warnings = new ArrayList<>(forest.warnings);
        if (capturedAfter) {
            Map<String, Object> w = new LinkedHashMap<>();
            w.put("code", "INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF");
            w.put("capturedAt", ResearchSupport.iso(snap.get("captured_at")));
            warnings.add(w);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("standardCode", ResearchSupport.str(snap.get("standard_code")));
        out.put("standardName", m != null && m.get("name") != null ? m.get("name") : ResearchSupport.str(snap.get("standard_name")));
        out.put("standardVersion", baseMetaVersion(snap, m));
        out.put("snapshotId", snapshotId);
        out.put("snapshotAsOfDate", snapAsOf == null ? null : snapAsOf.toString());
        out.put("requestedAsOf", asOf == null ? null : asOf.toString());
        out.put("resolution", resolution);
        out.put("exactAsOfMatch", asOf == null ? null : snapAsOf != null && snapAsOf.equals(asOf));
        out.put("reasonCode", null);
        out.put("authority", ResearchSupport.str(snap.get("authority")));
        out.put("isOfficial", ResearchSupport.bool(snap.get("is_official")));
        out.put("isPoc", ResearchSupport.bool(snap.get("is_poc")));
        out.put("sourceName", ResearchSupport.str(snap.get("source_name")));
        out.put("sourceUrl", ResearchSupport.str(snap.get("source_url")));
        out.put("licenseRef", ResearchSupport.str(snap.get("license_ref")));
        out.put("licenseNote", ResearchSupport.str(snap.get("license_note")));
        out.put("capturedAt", ResearchSupport.iso(snap.get("captured_at")));
        out.put("capturedAfterAsOf", capturedAfter);
        out.put("nodeCount", forest.nodeCount); out.put("rootCount", forest.rootCount);
        out.put("memberCount", forest.memberCount); out.put("maxDepth", forest.maxDepth);
        out.put("roots", forest.roots); out.put("orphans", forest.orphans); out.put("warnings", warnings);
        return out;
    }

    private String baseMetaVersion(Map<String, Object> snap, Map<String, String> m) {
        String sv = ResearchSupport.str(snap.get("standard_version"));
        return sv != null ? sv : (m == null ? null : m.get("version"));
    }

    public IndustryTreeBuilder.Forest buildForest(Map<String, Object> snap) {
        String snapshotId = ResearchSupport.str(snap.get("snapshot_id"));
        List<IndustryTreeBuilder.Node> nodes = new ArrayList<>();
        for (Map<String, Object> n : repo.nodes(snapshotId)) {
            Integer lvl = ResearchSupport.intVal(n.get("level"));
            nodes.add(new IndustryTreeBuilder.Node(ResearchSupport.str(n.get("industry_code")),
                    ResearchSupport.str(n.get("industry_name")), lvl == null ? 0 : lvl,
                    ResearchSupport.str(n.get("parent_code"))));
        }
        Map<String, Integer> direct = new LinkedHashMap<>();
        for (Map<String, Object> c : repo.memberCounts(snapshotId)) {
            direct.put(ResearchSupport.str(c.get("industry_code")), ResearchSupport.intVal(c.get("cnt")));
        }
        return IndustryTreeBuilder.build(snapshotId, nodes, direct);
    }

    /** 供 universe 创建使用的解析：显式 snapshot 必须属于 expected standard（默认 SW2021）、PUBLISHED 且 as_of <= asOf；无快照报错（不回落）。 */
    public Map<String, Object> resolveForCreation(String standardCode, LocalDate asOf, String snapshotId) {
        String expectedStandard = standardCode == null || standardCode.isBlank() ? DEFAULT_STANDARD : standardCode.trim();
        Map<String, Object> snap;
        if (snapshotId != null && !snapshotId.isBlank()) {
            snap = repo.snapshotById(snapshotId.trim());
            if (snap == null) throw ResearchSupport.bad("INDUSTRY_SNAPSHOT_NOT_FOUND", snapshotId);
            if (!"PUBLISHED".equals(ResearchSupport.str(snap.get("status")))) {
                throw ResearchSupport.bad("INDUSTRY_SNAPSHOT_NOT_AVAILABLE", "snapshot 非 PUBLISHED: " + snapshotId);
            }
            if (!expectedStandard.equals(ResearchSupport.str(snap.get("standard_code")))) {
                throw ResearchSupport.bad("INDUSTRY_SNAPSHOT_NOT_FOUND", "snapshot standard mismatch: snapshot=" + snap.get("standard_code") + ", expected=" + expectedStandard);
            }
            LocalDate sAsOf = ResearchSupport.toLocalDate(snap.get("as_of_date"));
            if (sAsOf != null && sAsOf.isAfter(asOf)) throw ResearchSupport.bad("INDUSTRY_SNAPSHOT_FUTURE", snapshotId);
        } else {
            snap = repo.resolveSnapshot(expectedStandard, asOf);
            if (snap == null) throw ResearchSupport.bad("INDUSTRY_SNAPSHOT_NOT_AVAILABLE", "standard=" + expectedStandard + ",asOf=" + asOf);
        }
        return snap;
    }

    public Map<String, Object> members(String industryCode, String standardCode, String asOfRaw, String snapshotId,
                                       Boolean includeDescendantsRaw) {
        if (industryCode == null || industryCode.isBlank()) throw ResearchSupport.bad("INDUSTRY_CODE_NOT_FOUND", "industryCode 必填");
        String code = industryCode.trim();
        LocalDate asOf = ResearchSupport.parseDateOrNull(asOfRaw, "asOf");
        boolean includeDesc = includeDescendantsRaw == null || includeDescendantsRaw;
        String std = standardCode == null || standardCode.isBlank() ? DEFAULT_STANDARD : standardCode.trim();
        Map<String, Object> snap;
        String resolution;
        if (snapshotId != null && !snapshotId.isBlank()) {
            snap = repo.snapshotById(snapshotId.trim());
            if (snap == null) throw ResearchSupport.bad("INDUSTRY_SNAPSHOT_NOT_FOUND", snapshotId);
            resolution = "EXPLICIT";
        } else {
            snap = repo.resolveSnapshot(std, asOf);
            resolution = null;
        }
        if (snap == null) return noSnapshotMembers(std, asOf, code, includeDesc);
        LocalDate snapAsOf = ResearchSupport.toLocalDate(snap.get("as_of_date"));
        LocalDate capturedDate = ResearchSupport.toLocalDate(snap.get("captured_at"));
        boolean capturedAfter = asOf != null && capturedDate != null && capturedDate.isAfter(asOf);
        IndustryTreeBuilder.Forest forest = buildForest(snap);
        IndustryTreeBuilder.Node node = forest.nodesByCode.get(code);
        if (node == null) throw ResearchSupport.bad("INDUSTRY_CODE_NOT_FOUND", code);
        if (!forest.validCodes.contains(code)) throw ResearchSupport.bad("INDUSTRY_CODE_NOT_REACHABLE", code);
        Set<String> subtree = forest.subtreeCodes(code, includeDesc);
        List<Map<String, Object>> rawMembers = repo.members(ResearchSupport.str(snap.get("snapshot_id")), new ArrayList<>(subtree));
        List<Map<String, Object>> members = new ArrayList<>();
        for (Map<String, Object> m : rawMembers) {
            Map<String, Object> o = new LinkedHashMap<>();
            String c = ResearchSupport.str(m.get("code"));
            String ic = ResearchSupport.str(m.get("industry_code"));
            o.put("code", c); o.put("name", ResearchSupport.str(m.get("name")));
            o.put("industryCode", ic);
            IndustryTreeBuilder.Node ind = forest.nodesByCode.get(ic);
            o.put("industryName", ind == null ? null : ind.name());
            members.add(o);
        }
        List<Object> warnings = new ArrayList<>(forest.warnings);
        if (capturedAfter) {
            Map<String, Object> w = new LinkedHashMap<>();
            w.put("code", "INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF");
            w.put("capturedAt", ResearchSupport.iso(snap.get("captured_at")));
            warnings.add(w);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("standardCode", ResearchSupport.str(snap.get("standard_code")));
        out.put("standardName", ResearchSupport.str(snap.get("standard_name")));
        out.put("standardVersion", ResearchSupport.str(snap.get("standard_version")));
        out.put("snapshotId", ResearchSupport.str(snap.get("snapshot_id")));
        out.put("snapshotAsOfDate", snapAsOf == null ? null : snapAsOf.toString());
        out.put("requestedAsOf", asOf == null ? null : asOf.toString());
        out.put("resolution", resolution != null ? resolution : (asOf != null ? "EFFECTIVE_ASOF" : "LATEST"));
        out.put("exactAsOfMatch", asOf == null ? null : snapAsOf != null && snapAsOf.equals(asOf));
        out.put("reasonCode", null);
        out.put("authority", ResearchSupport.str(snap.get("authority")));
        out.put("isOfficial", ResearchSupport.bool(snap.get("is_official")));
        out.put("isPoc", ResearchSupport.bool(snap.get("is_poc")));
        out.put("sourceName", ResearchSupport.str(snap.get("source_name")));
        out.put("sourceUrl", ResearchSupport.str(snap.get("source_url")));
        out.put("licenseRef", ResearchSupport.str(snap.get("license_ref")));
        out.put("licenseNote", ResearchSupport.str(snap.get("license_note")));
        out.put("capturedAt", ResearchSupport.iso(snap.get("captured_at")));
        out.put("capturedAfterAsOf", capturedAfter);
        out.put("warnings", warnings);
        out.put("industryCode", code); out.put("industryName", node.name());
        out.put("includeDescendants", includeDesc);
        out.put("memberCount", members.size()); out.put("members", members);
        return out;
    }

    private Map<String, Object> noSnapshotMembers(String std, LocalDate asOf, String industryCode, boolean includeDesc) {
        Map<String, String> m = standardMeta(std);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("standardCode", std); out.put("standardName", m == null ? null : m.get("name"));
        out.put("standardVersion", m == null ? null : m.get("version"));
        out.put("snapshotId", null); out.put("snapshotAsOfDate", null);
        out.put("requestedAsOf", asOf == null ? null : asOf.toString());
        out.put("resolution", "NO_SNAPSHOT"); out.put("exactAsOfMatch", null);
        out.put("reasonCode", "INDUSTRY_SNAPSHOT_NOT_AVAILABLE");
        out.put("authority", null); out.put("isOfficial", false); out.put("isPoc", false);
        out.put("sourceName", null); out.put("sourceUrl", null); out.put("licenseRef", null); out.put("licenseNote", null);
        out.put("capturedAt", null); out.put("capturedAfterAsOf", false); out.put("warnings", List.of());
        out.put("industryCode", industryCode); out.put("industryName", null);
        out.put("includeDescendants", includeDesc);
        out.put("memberCount", 0); out.put("members", List.of());
        return out;
    }

    private Map<String, Object> snapshotSummary(Map<String, Object> r) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("snapshotId", ResearchSupport.str(r.get("snapshot_id")));
        o.put("standardCode", ResearchSupport.str(r.get("standard_code")));
        o.put("standardName", ResearchSupport.str(r.get("standard_name")));
        o.put("standardVersion", ResearchSupport.str(r.get("standard_version")));
        o.put("asOfDate", ResearchSupport.dateStr(r.get("as_of_date")));
        o.put("authority", ResearchSupport.str(r.get("authority")));
        o.put("isOfficial", ResearchSupport.bool(r.get("is_official")));
        o.put("isPoc", ResearchSupport.bool(r.get("is_poc")));
        o.put("sourceName", ResearchSupport.str(r.get("source_name")));
        o.put("sourceUrl", ResearchSupport.str(r.get("source_url")));
        o.put("licenseRef", ResearchSupport.str(r.get("license_ref")));
        o.put("licenseNote", ResearchSupport.str(r.get("license_note")));
        o.put("capturedAt", ResearchSupport.iso(r.get("captured_at")));
        o.put("nodeCount", ResearchSupport.intVal(r.get("node_count")));
        o.put("rootCount", ResearchSupport.intVal(r.get("root_count")));
        o.put("memberCount", ResearchSupport.intVal(r.get("member_count")));
        o.put("maxDepth", ResearchSupport.intVal(r.get("max_depth")));
        o.put("checksum", ResearchSupport.str(r.get("checksum")));
        o.put("status", ResearchSupport.str(r.get("status")));
        return o;
    }

    public List<Map<String, Object>> latestSnapshotSummaries(int limit) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : repo.listSnapshots(null, "PUBLISHED", limit, 0)) out.add(snapshotSummary(r));
        return out;
    }

    public long countSnapshots() { return repo.countSnapshots(null, "PUBLISHED"); }
}
