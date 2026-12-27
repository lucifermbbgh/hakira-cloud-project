package com.hakira.ledger.quant.automation.service;

import com.hakira.ledger.quant.automation.client.EntryClient;
import com.hakira.ledger.quant.automation.client.TradeClient;
import com.hakira.ledger.quant.automation.gate.A3FormalGate;
import com.hakira.ledger.quant.automation.gate.CalendarPort;
import com.hakira.ledger.quant.automation.mapper.AutomationMapper;
import com.hakira.ledger.quant.automation.support.A3Canonical;
import com.hakira.ledger.quant.automation.support.A3Constants;
import com.hakira.ledger.quant.automation.support.A3Ids;
import com.hakira.ledger.quant.automation.support.A3Time;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE3-10 全链回放：manifest 构建/校验/不可变 replay（只读业务事实，仅写 replay）。 */
@Service
public class DailyReplayService {
    private final AutomationMapper repo;
    private final TradeClient tradeClient;
    private final EntryClient entryClient;
    private final Clock clock;
    public DailyReplayService(AutomationMapper repo, TradeClient tradeClient, EntryClient entryClient, Clock clock) {
        this.repo = repo; this.tradeClient = tradeClient; this.entryClient = entryClient; this.clock = clock;
    }

    public Map<String,Object> buildAndVerify(Map<String,Object> run, String operator) {
        String runId = str(run.get("dailyRunId")); String mode = str(run.get("runMode")); LocalDate T = repo.ldOf(run.get("tradeDate")); LocalDate E = repo.ldOf(run.get("executionDate"));
        if (E == null) E = repo.nextTradingDay(T);
        String ledger = str(run.get("ledgerPipelineDefinitionId"));
        List<Map<String,Object>> attempts = repo.latestAttempts(ledger, T);
        Map<String,Map<String,Object>> byStage = new LinkedHashMap<>();
        for (Map<String,Object> a : attempts) byStage.put(str(a.get("stage")), a);
        List<String> stageList = A3Constants.stages(mode);
        List<Map<String,Object>> stages = new ArrayList<>();
        for (String st : stageList) { if ("CHAIN_VERIFY".equals(st)) continue; Map<String,Object> a = byStage.get(st); if (a != null) { Map<String,Object> x = new LinkedHashMap<>(); x.put("stage", st); x.put("status", a.get("status")); x.put("attempt", a.get("attempt")); x.put("attemptId", a.get("attemptId")); stages.add(x); } }
        List<Map<String,Object>> actions = repo.listActions(runId);
        List<Map<String,Object>> decisions = new ArrayList<>(); List<Map<String,Object>> reports = new ArrayList<>();
        List<Map<String,Object>> issues = new ArrayList<>(); Set<String> issueKeys = new LinkedHashSet<>();
        Set<String> accounts = new LinkedHashSet<>(); for (Map<String,Object> l : lanes(run)) { Object ac = l.get("accountId"); if (ac != null) accounts.add(String.valueOf(ac)); }
        Set<String> allOrders = new LinkedHashSet<>(), allFills = new LinkedHashSet<>(), allEntries = new LinkedHashSet<>(); int formalEligible = 0, nonFormal = 0;
        int decisionCount = 0;

        // decisions from DECISION_CREATE actions
        for (Map<String,Object> a : actions) {
            if (!"DECISION_CREATE".equals(str(a.get("actionType"))) || !"SUCCESS".equals(str(a.get("status")))) continue;
            String decisionId = str(a.get("targetId")); decisionCount++;
            Map<String,Object> d = repo.findDecisionRow(decisionId);
            if (d == null) { addIssue(issues, issueKeys, "DECISION_LINK_MISMATCH", Map.of("decisionId", decisionId == null ? "" : decisionId, "message", "decision missing")); continue; }
            List<Map<String,Object>> orders = repo.listOrders(decisionId);
            List<A3FormalGate.OrderRow> orows = new ArrayList<>();
            List<String> orderIds = new ArrayList<>(), fillIds = new ArrayList<>(), entryIds = new ArrayList<>(); int vouchers = 0;
            for (Map<String,Object> o : orders) {
                orderIds.add(str(o.get("orderId"))); allOrders.add(str(o.get("orderId")));
                orows.add(new A3FormalGate.OrderRow(str(o.get("orderId")), decisionId, str(o.get("code")), str(o.get("side")), str(o.get("executionPolicy")), str(o.get("orderType")), str(o.get("tif")), repo.ldOf(o.get("signalDate")), repo.ldOf(o.get("tradeDate")), repo.ldtOf(o.get("createTime")), str(o.get("accountId"))));
                for (Map<String,Object> f : repo.jdbc().queryForList("SELECT f.fill_id AS fillId, l.entry_id AS entryId, e.entry_id AS journalEntryId FROM trade_fill f LEFT JOIN trade_voucher_link l ON l.fill_id=f.fill_id LEFT JOIN journal_entry e ON e.entry_id=l.entry_id WHERE f.order_id=?", str(o.get("orderId")))) {
                    fillIds.add(str(f.get("fillId"))); allFills.add(str(f.get("fillId")));
                    if (f.get("entryId") == null) addIssue(issues, issueKeys, "FILL_WITHOUT_VOUCHER", Map.of("fillId", str(f.get("fillId")), "orderId", str(o.get("orderId"))));
                    else { entryIds.add(str(f.get("entryId"))); allEntries.add(str(f.get("entryId"))); vouchers++; }
                    if (f.get("entryId") != null && f.get("journalEntryId") == null) addIssue(issues, issueKeys, "VOUCHER_ENTRY_MISSING", Map.of("fillId", str(f.get("fillId")), "entryId", str(f.get("entryId"))));
                }
            }
            boolean formal = false; List<String> reasons = new ArrayList<>();
            try { A3FormalGate.GateResult g = A3FormalGate.evaluate(decisionRow(d), snapshotRow(d), orows, E, E == null ? null : A3Time.asOfEnd(E), calendar()); formal = g.eligible(); reasons = g.reasons(); } catch (Exception e) { reasons = List.of("FORMAL_GATE_ERROR"); }
            if (formal) formalEligible++; else nonFormal++;
            Map<String,Object> dm = new LinkedHashMap<>();
            dm.put("decisionId", decisionId); dm.put("status", d.get("status")); dm.put("source", d.get("source")); dm.put("experimentId", d.get("experimentId")); dm.put("backfill", intVal(d.get("backfill"), 0) == 1);
            dm.put("formalEligible", formal); dm.put("formalReasons", reasons); dm.put("orderIds", orderIds); dm.put("fillIds", fillIds); dm.put("entryIds", entryIds);
            dm.put("orderCount", orderIds.size()); dm.put("fillCount", fillIds.size()); dm.put("voucherCount", entryIds.size()); decisions.add(dm);
        }
        // reports from EVALUATION actions
        for (Map<String,Object> a : actions) {
            if (!"EVALUATION".equals(str(a.get("actionType"))) || !"SUCCESS".equals(str(a.get("status")))) continue;
            Map<String,Object> det = repo.map(a.get("detailJson"));
            Map<String,Object> r = new LinkedHashMap<>();
            r.put("experimentId", a.get("subjectKey")); r.put("reportId", a.get("targetId")); r.put("reportHash", det.get("reportHash"));
            r.put("conclusionLevel", det.get("conclusionLevel")); r.put("sampleStatus", det.get("sampleStatus")); r.put("verdict", det.get("verdict")); r.put("stoppingFired", boolVal(det.get("stoppingFired"), false));
            reports.add(r);
        }

        List<Map<String,Object>> checks = new ArrayList<>(); int issueBefore = issues.size();
        boolean stagesOk = true;
        for (String st : stageList) { if ("CHAIN_VERIFY".equals(st)) continue; Map<String,Object> a = byStage.get(st); if (a == null || !"SUCCESS".equals(str(a.get("status")))) { stagesOk = false; addIssue(issues, issueKeys, "STAGE_INCOMPLETE", Map.of("stage", st, "message", a == null ? "missing" : String.valueOf(a.get("status")))); } }
        checks.add(check("STAGES_COMPLETE", stagesOk));
        boolean uniqueOk = byStage.size() == stageList.size();
        if (!uniqueOk) addIssue(issues, issueKeys, "STAGE_RUN_MISMATCH", Map.of("message", "stage count " + byStage.size() + " vs expected " + stageList.size()));
        checks.add(check("STAGE_RUNS_UNIQUE", uniqueOk));
        int decBefore = issues.size();
        for (Map<String,Object> dm : decisions) if (!orderIdsExists(dm)) addIssue(issues, issueKeys, "DECISION_LINK_MISMATCH", Map.of("decisionId", String.valueOf(dm.get("decisionId"))));
        // order action targets must exist and point to decision
        for (Map<String,Object> a : actions) {
            if (!"ORDER_CREATE".equals(str(a.get("actionType"))) || !"SUCCESS".equals(str(a.get("status")))) continue;
            Map<String,Object> detail = repo.map(a.get("detailJson")); String decisionId = str(detail.get("decisionId")); String orderId = str(a.get("targetId"));
            List<Map<String,Object>> rows = orderId == null ? new ArrayList<>() : repo.jdbc().queryForList("SELECT decision_id AS decisionId FROM trade_order WHERE order_id=?", orderId);
            if (rows.isEmpty() || decisionId == null || !decisionId.equals(str(rows.get(0).get("decisionId")))) addIssue(issues, issueKeys, "DECISION_LINK_MISMATCH", Map.of("orderId", orderId == null ? "" : orderId));
        }
        checks.add(check("DECISION_LINKS", issues.size() == decBefore));
        checks.add(check("ORDER_FILL_VOUCHER", !hasPrefix(issues, "FILL_WITHOUT_VOUCHER") && !hasPrefix(issues, "VOUCHER_ENTRY_MISSING")));
        // A3_FORMAL_GATE: A3-created orders' decisions must be formal
        boolean gateOk = true;
        for (Map<String,Object> a : actions) {
            if (!"ORDER_CREATE".equals(str(a.get("actionType"))) || !"SUCCESS".equals(str(a.get("status")))) continue;
            if (boolVal(a.get("adopted"), false)) continue;
            Map<String,Object> detail = repo.map(a.get("detailJson")); String decisionId = str(detail.get("decisionId"));
            Map<String,Object> dm = null; for (Map<String,Object> x : decisions) if (decisionId != null && decisionId.equals(str(x.get("decisionId")))) { dm = x; break; }
            if (dm == null || !boolVal(dm.get("formalEligible"), false)) { gateOk = false; addIssue(issues, issueKeys, "A3_ORDER_ON_NON_FORMAL_DECISION", Map.of("decisionId", decisionId == null ? "" : decisionId)); }
        }
        checks.add(check("A3_FORMAL_GATE", gateOk));
        boolean reconcileOk = true;
        for (String acct : accounts) {
            Map<String,Object> rec = tradeClient.reconcile(acct);
            BigDecimal cash = dec(rec.get("diffCash")), cost = dec(rec.get("diffCost")), pnl = dec(rec.get("diffPnl"));
            if (cash.signum() != 0 || cost.signum() != 0 || pnl.signum() != 0) { reconcileOk = false; addIssue(issues, issueKeys, "TRADE_RECONCILE_DIFF", Map.of("accountId", acct, "diffCash", String.valueOf(rec.get("diffCash")), "diffCost", String.valueOf(rec.get("diffCost")), "diffPnl", String.valueOf(rec.get("diffPnl")))); }
        }
        checks.add(check("TRADE_RECONCILE", reconcileOk));
        // CHAIN_VERIFY
        Map<String,Object> cv = entryClient.verifyChain();
        boolean chainOk = boolVal(cv.get("valid"), false) && boolVal(cv.get("chainValid"), false)
                && intVal(cv.get("mismatchedVouchers"), 0) == 0 && intVal(cv.get("mismatchedAudit"), 0) == 0 && intVal(cv.get("mismatchedPeriods"), 0) == 0;
        for (String entryId : allEntries) {
            try {
                Map<String,Object> p = entryClient.voucherProof(entryId);
                if (!boolVal(p.get("proofValid"), false) || !boolVal(p.get("currentMatches"), false)) { chainOk = false; addIssue(issues, issueKeys, "CHAIN_PROOF_MISMATCH", Map.of("entryId", entryId)); }
            } catch (Exception e) { chainOk = false; addIssue(issues, issueKeys, "VOUCHER_NOT_ANCHORED", Map.of("entryId", entryId)); }
        }
        checks.add(check("CHAIN_VERIFY", chainOk));
        // EVALUATION_LINKS
        boolean evalOk = true;
        for (Map<String,Object> a : actions) {
            if (!"EVALUATION".equals(str(a.get("actionType"))) || !"SUCCESS".equals(str(a.get("status")))) continue;
            Map<String,Object> det = repo.map(a.get("detailJson")); Map<String,Object> r = a.get("targetId") == null ? null : repo.findReport(str(a.get("targetId")));
            if (r == null || (det.get("reportHash") != null && !String.valueOf(det.get("reportHash")).equals(str(r.get("reportHash"))))
                    || (det.get("conclusionLevel") != null && !String.valueOf(det.get("conclusionLevel")).equals(str(r.get("conclusionLevel"))))) {
                evalOk = false; addIssue(issues, issueKeys, "EVALUATION_REPORT_MISMATCH", Map.of("reportId", str(a.get("targetId"))));
            }
        }
        checks.add(check("EVALUATION_LINKS", evalOk));
        boolean stopOk = true;
        for (Map<String,Object> a : actions) {
            if (!"EVALUATION".equals(str(a.get("actionType"))) || !"SUCCESS".equals(str(a.get("status")))) continue;
            Map<String,Object> det = repo.map(a.get("detailJson")); if (!boolVal(det.get("stoppingFired"), false)) continue;
            Map<String,Object> stop = repo.findStop(str(a.get("subjectKey")));
            if (stop == null || (a.get("targetId") != null && !String.valueOf(a.get("targetId")).equals(str(stop.get("reportId"))))) { stopOk = false; addIssue(issues, issueKeys, "STOP_ROW_MISSING", Map.of("experimentId", str(a.get("subjectKey")))); }
        }
        checks.add(check("STOP_CONSISTENCY", stopOk));

        int countsDecisions = decisionCount, countsOrders = allOrders.size(), countsFills = allFills.size(), countsVouchers = allEntries.size();
        Map<String,Object> counts = new LinkedHashMap<>();
        counts.put("decisions", countsDecisions); counts.put("orders", countsOrders); counts.put("fills", countsFills); counts.put("vouchers", countsVouchers);
        counts.put("formalEligible", formalEligible); counts.put("nonFormal", nonFormal); counts.put("reports", reports.size());
        java.util.List<Map<String,Object>> truncatedIssues = issues.size() > 200 ? new ArrayList<>(issues.subList(0, 200)) : issues;
        Map<String,Object> manifest = new LinkedHashMap<>();
        manifest.put("schemaVersion", A3Constants.SCHEMA_REPLAY);
        Map<String,Object> scope = new LinkedHashMap<>(); scope.put("dailyRunId", runId); scope.put("tradeDate", T == null ? null : T.toString()); scope.put("executionDate", E == null ? null : E.toString()); scope.put("runMode", mode); manifest.put("scope", scope);
        manifest.put("dailyRunStatus", A3Constants.MODE_BACKFILL.equals(mode) ? A3Constants.RUN_SUCCESS : (repo.countPendingDraft(runId) > 0 ? A3Constants.RUN_WAITING : A3Constants.RUN_SUCCESS));
        manifest.put("stages", stages); manifest.put("reports", reports); manifest.put("decisions", decisions); manifest.put("counts", counts); manifest.put("checks", checks); manifest.put("b3Summary", null); manifest.put("issues", truncatedIssues); manifest.put("warnings", new ArrayList<>()); manifest.put("knownLimitations", List.of("LEGACY_RULE_MEMBERS_NOT_PIT", "LEGACY_RULE_DEFINITION_NOT_HISTORIZED", "T_DAY_WAITING_MANIFEST_IS_PRE_CONFIRMATION_SNAPSHOT; T+1 run covers fills/vouchers"));
        if (issues.size() > 200) manifest.put("truncatedIssues", true);
        String hash = A3Canonical.sha256(manifest);
        Map<String,Object> replay = repo.findReplayByHash(runId, hash); boolean reused = replay != null; String replayId;
        if (replay == null) {
            replayId = A3Ids.replayId(T == null ? A3Time.today(clock) : T);
            repo.insertReplay(replayId, runId, T, A3Canonical.canonical(manifest), hash, issues.isEmpty(), issues.size(), repo.json(truncatedIssues), operator, A3Time.now(clock));
            replay = repo.findReplayByHash(runId, hash); if (replay == null) throw new IllegalStateException("replay insert not found");
            replayId = str(replay.get("replayId"));
        } else replayId = str(replay.get("replayId"));
        Map<String,Object> out = new LinkedHashMap<>();
        out.put("replayId", replayId); out.put("manifestHash", hash); out.put("valid", issues.isEmpty()); out.put("issueCount", issues.size());
        Map<String,Integer> byCode = new LinkedHashMap<>(); for (Map<String,Object> x : issues) byCode.merge(String.valueOf(x.get("code")), 1, Integer::sum); out.put("issueCountByCode", byCode);
        out.put("reused", reused); out.put("manifest", manifest); out.put("counts", counts); out.put("issues", truncatedIssues);
        return out;
    }
    private static Map<String,Object> check(String code, boolean ok) { Map<String,Object> x = new LinkedHashMap<>(); x.put("code", code); x.put("ok", ok); return x; }
    private static void addIssue(List<Map<String,Object>> issues, Set<String> seen, String code, Map<String,Object> extra) {
        String key = code + "|" + extra; if (!seen.add(key)) return;
        Map<String,Object> x = new LinkedHashMap<>(); x.put("code", code); x.putAll(extra); issues.add(x);
    }
    private static boolean hasPrefix(List<Map<String,Object>> issues, String p) { for (Map<String,Object> i : issues) if (String.valueOf(i.get("code")).startsWith(p)) return true; return false; }
    private boolean orderIdsExists(Map<String,Object> dm) {
        @SuppressWarnings("unchecked") List<String> orderIds = (List<String>) dm.get("orderIds");
        for (String oid : orderIds) { Integer n = repo.jdbc().queryForObject("SELECT COUNT(*) FROM trade_order WHERE order_id=? AND decision_id=?", Integer.class, oid, dm.get("decisionId")); if (n == null || n <= 0) return false; }
        return true;
    }
    private A3FormalGate.DecisionRow decisionRow(Map<String,Object> d) {
        return new A3FormalGate.DecisionRow(str(d.get("decisionId")), intVal(d.get("backfill"), 0), repo.ldOf(d.get("decisionDate")), repo.ldtOf(d.get("dataCutoff")), repo.ldtOf(d.get("confirmedAt")), str(d.get("ruleId")), d.get("ruleVersion") instanceof Number n ? n.intValue() : null);
    }
    private A3FormalGate.SnapshotRow snapshotRow(Map<String,Object> d) { return d.get("captureStage") == null ? null : new A3FormalGate.SnapshotRow(str(d.get("decisionId")), str(d.get("captureStage")), repo.ldtOf(d.get("frozenAt"))); }
    private CalendarPort calendar() { return new CalendarPort() { @Override public LocalDate nextTradingDay(LocalDate d) { return repo.nextTradingDay(d); } @Override public LocalDateTime executionOpen(LocalDate d) { LocalDate n = repo.nextTradingDay(d); return n == null ? null : A3Time.atOpen(n); } }; }
    private List<Map<String,Object>> lanes(Map<String,Object> run) { List<Map<String,Object>> out = new ArrayList<>(); Map<String,Object> snap = repo.map(run.get("definitionSnapshotJson")); if (snap.get("lanes") instanceof List<?> list) for (Object o : list) { Map<String,Object> l = repo.map(o); if (boolVal(l.getOrDefault("enabled", true), true)) out.add(l); } return out; }
    private static boolean boolVal(Object v, boolean d) { if (v == null) return d; if (v instanceof Boolean b) return b; return "true".equalsIgnoreCase(String.valueOf(v)) || "1".equals(String.valueOf(v)); }
    private static int intVal(Object v, int d) { if (v instanceof Number n) return n.intValue(); try { return v == null ? d : Integer.parseInt(String.valueOf(v)); } catch (Exception e) { return d; } }
    private static String str(Object v) { return v == null ? null : String.valueOf(v); }
    private static BigDecimal dec(Object v) { if (v == null) return BigDecimal.ZERO; try { return new BigDecimal(String.valueOf(v)); } catch (Exception e) { return BigDecimal.ZERO; } }
}
