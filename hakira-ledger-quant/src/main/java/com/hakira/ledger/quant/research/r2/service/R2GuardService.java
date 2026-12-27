package com.hakira.ledger.quant.research.r2.service;

import com.hakira.ledger.quant.research.mapper.ResearchDatasetRepository;
import com.hakira.ledger.quant.research.mapper.ResearchUniverseRepository;
import com.hakira.ledger.quant.research.r2.mapper.R2Repository;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-08 R2 共用守卫：3-07 输入校验、§3.0 INDUSTRY 窗口守卫、warnings/limitations 快照（创建时冻结）。 */
@Service
@RequiredArgsConstructor
public class R2GuardService {
    private final ResearchDatasetRepository datasetRepo;
    private final ResearchUniverseRepository universeRepo;
    private final R2Repository repo;

    public record WindowSnapshot(List<Map<String, Object>> warnings, List<String> limitations) {}

    public Map<String, Object> requireDataset(String id) {
        if (id == null || id.isBlank()) throw ResearchSupport.bad("DATASET_VERSION_NOT_FOUND", "datasetVersionId 必填");
        Map<String, Object> ds = datasetRepo.findVersion(id);
        if (ds == null) throw ResearchSupport.bad("DATASET_VERSION_NOT_FOUND", id);
        if (!"PUBLISHED".equals(ResearchSupport.str(ds.get("status")))
                || "FAIL".equals(ResearchSupport.str(ds.get("quality_status")))) {
            throw ResearchSupport.bad("DATASET_VERSION_NOT_PUBLISHED", id);
        }
        return ds;
    }

    public Map<String, Object> requireUniverse(String id) {
        if (id == null || id.isBlank()) throw ResearchSupport.bad("UNIVERSE_SNAPSHOT_NOT_FOUND", "universeSnapshotId 必填");
        Map<String, Object> u = universeRepo.findById(id);
        if (u == null) throw ResearchSupport.bad("UNIVERSE_SNAPSHOT_NOT_FOUND", id);
        if (!"PUBLISHED".equals(ResearchSupport.str(u.get("status")))) {
            throw ResearchSupport.bad("UNIVERSE_SNAPSHOT_NOT_PUBLISHED", id);
        }
        return u;
    }

    private static void addUnique(List<String> list, String v) {
        if (v != null && !list.contains(v)) list.add(v);
    }

    /** §3.0 共用窗口守卫：ALL_A_SHARE 通过；INDUSTRY 要求快照 as_of≤winFrom 且窗口内无更晚 PUBLISHED 快照。 */
    public WindowSnapshot industryWindow(Map<String, Object> universe, LocalDate winFrom, LocalDate winTo) {
        String kind = ResearchSupport.str(universe.get("universe_kind"));
        List<String> limitations = new ArrayList<>(ResearchSupport.stringList(universe.get("limitations_json")));
        List<Map<String, Object>> warnings = new ArrayList<>();
        if ("ALL_A_SHARE".equals(kind)) {
            addUnique(limitations, "SURVIVORSHIP_BIAS_RISK");
            addUnique(limitations, "UNIVERSE_FROZEN_AT_ASOF");
            return new WindowSnapshot(warnings, limitations);
        }
        if (!"INDUSTRY".equals(kind)) throw ResearchSupport.bad("UNIVERSE_KIND_NOT_SUPPORTED", String.valueOf(kind));
        String snapId = ResearchSupport.str(universe.get("industry_snapshot_id"));
        if (snapId == null || snapId.isBlank()) throw ResearchSupport.bad("INDUSTRY_SNAPSHOT_NOT_FOUND", "universe.industrySnapshotId 为空");
        Map<String, Object> snap = repo.findIndustrySnapshot(snapId);
        if (snap == null) throw ResearchSupport.bad("INDUSTRY_SNAPSHOT_NOT_FOUND", snapId);
        if (!"PUBLISHED".equals(ResearchSupport.str(snap.get("status")))) {
            throw ResearchSupport.bad("INDUSTRY_SNAPSHOT_NOT_EFFECTIVE_AT_WINDOW_START", "industry snapshot 非 PUBLISHED: " + snapId);
        }
        LocalDate snapAsOf = ResearchSupport.toLocalDate(snap.get("as_of_date"));
        if (snapAsOf == null || snapAsOf.isAfter(winFrom)) {
            throw ResearchSupport.bad("INDUSTRY_SNAPSHOT_NOT_EFFECTIVE_AT_WINDOW_START",
                    "snapshot.asOf=" + snapAsOf + " > winFrom=" + winFrom);
        }
        String standard = ResearchSupport.str(snap.get("standard_code"));
        if (repo.existsLaterIndustrySnapshot(standard, snapAsOf, winTo)) {
            throw ResearchSupport.bad("INDUSTRY_SNAPSHOT_CHANGES_IN_WINDOW",
                    "standard=" + standard + " after=" + snapAsOf + " to=" + winTo);
        }
        boolean official = ResearchSupport.bool(snap.get("is_official")) && "LICENSED_OFFICIAL".equals(ResearchSupport.str(snap.get("authority")));
        if (!official) {
            Map<String, Object> w = new LinkedHashMap<>(); w.put("code", "INDUSTRY_SNAPSHOT_NON_OFFICIAL"); warnings.add(w);
            addUnique(limitations, "INDUSTRY_SNAPSHOT_NON_OFFICIAL");
        }
        Object cap = snap.get("captured_at");
        if (cap != null) {
            LocalDate capDate = ResearchSupport.toLocalDate(cap);
            if (capDate != null && capDate.isAfter(winFrom)) {
                Map<String, Object> w = new LinkedHashMap<>();
                w.put("code", "INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF");
                w.put("capturedAt", ResearchSupport.iso(cap));
                warnings.add(w);
            }
        }
        return new WindowSnapshot(warnings, limitations);
    }

    /** Experiment 登记快照：给 backtestRunId 取其冻结；否则（未给）按 §3.0 同 warning 公式含 capturedAfterAsOf。 */
    public WindowSnapshot experimentSnapshot(Map<String, Object> universe, LocalDate windowStart, Map<String, Object> backtest) {
        if (backtest != null) {
            List<Map<String, Object>> w = warningList(backtest.get("warnings_json"));
            List<String> l = ResearchSupport.stringList(backtest.get("limitations_json"));
            return new WindowSnapshot(w, l);
        }
        String kind = ResearchSupport.str(universe.get("universe_kind"));
        List<String> limitations = new ArrayList<>(ResearchSupport.stringList(universe.get("limitations_json")));
        List<Map<String, Object>> warnings = new ArrayList<>();
        if ("ALL_A_SHARE".equals(kind)) {
            addUnique(limitations, "SURVIVORSHIP_BIAS_RISK");
            addUnique(limitations, "UNIVERSE_FROZEN_AT_ASOF");
            return new WindowSnapshot(warnings, limitations);
        }
        if (!"INDUSTRY".equals(kind)) throw ResearchSupport.bad("UNIVERSE_KIND_NOT_SUPPORTED", String.valueOf(kind));
        String snapId = ResearchSupport.str(universe.get("industry_snapshot_id"));
        Map<String, Object> snap = snapId == null ? null : repo.findIndustrySnapshot(snapId);
        if (snap == null) throw ResearchSupport.bad("INDUSTRY_SNAPSHOT_NOT_FOUND", String.valueOf(snapId));
        boolean official = ResearchSupport.bool(snap.get("is_official")) && "LICENSED_OFFICIAL".equals(ResearchSupport.str(snap.get("authority")));
        if (!official) {
            Map<String, Object> w = new LinkedHashMap<>(); w.put("code", "INDUSTRY_SNAPSHOT_NON_OFFICIAL"); warnings.add(w);
            addUnique(limitations, "INDUSTRY_SNAPSHOT_NON_OFFICIAL");
        }
        Object cap = snap.get("captured_at");
        if (cap != null) {
            LocalDate capDate = ResearchSupport.toLocalDate(cap);
            if (capDate != null && capDate.isAfter(windowStart)) {
                Map<String, Object> w = new LinkedHashMap<>();
                w.put("code", "INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF");
                w.put("capturedAt", ResearchSupport.iso(cap));
                warnings.add(w);
            }
        }
        return new WindowSnapshot(warnings, limitations);
    }

    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> warningList(Object raw) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object o : ResearchSupport.list(raw)) {
            if (o instanceof Map<?, ?> m) out.add(new LinkedHashMap<>((Map<String, Object>) m));
        }
        return out;
    }
}
