package com.hakira.ledger.quant.automation.service;

import com.hakira.ledger.quant.automation.mapper.AutomationMapper;
import com.hakira.ledger.quant.automation.support.A3Constants;
import com.hakira.ledger.quant.automation.support.A3Time;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import org.springframework.stereotype.Service;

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

/** A3 查询与只读派生：summary / detail / overview / attention / lineage / experiment status。 */
@Service
public class DailyQueryService {
    private final AutomationMapper repo;
    private final Clock clock;
    public DailyQueryService(AutomationMapper repo, Clock clock) { this.repo = repo; this.clock = clock; }

    public Map<String,Object> detail(String dailyRunId) {
        Map<String,Object> run = repo.findRun(dailyRunId);
        if (run == null) throw ResearchSupport.bad("DAILY_RUN_NOT_FOUND", dailyRunId);
        LocalDate T = repo.ldOf(run.get("tradeDate")); LocalDateTime now = A3Time.now(clock);
        Map<String,Object> out = new LinkedHashMap<>();
        Map<String,Object> dr = new LinkedHashMap<>();
        dr.put("dailyRunId", run.get("dailyRunId")); dr.put("pipelineDefinitionId", run.get("pipelineDefinitionId")); dr.put("pipelineDefVersion", run.get("pipelineDefVersion"));
        dr.put("ledgerPipelineDefinitionId", run.get("ledgerPipelineDefinitionId")); dr.put("tradeDate", date(run.get("tradeDate")));
        dr.put("executionDate", date(run.get("executionDate"))); dr.put("runMode", run.get("runMode")); dr.put("runSeq", run.get("runSeq")); dr.put("status", run.get("status"));
        dr.put("currentStage", run.get("currentStage")); dr.put("waitingReason", run.get("waitingReason")); dr.put("dataCutoff", iso(run.get("dataCutoff")));
        dr.put("formalDeadlineAt", iso(run.get("formalDeadlineAt"))); dr.put("definitionHash", run.get("definitionHash")); dr.put("triggeredBy", run.get("triggeredBy"));
        dr.put("triggerSource", run.get("triggerSource")); dr.put("backfillReason", run.get("backfillReason")); dr.put("requestId", run.get("requestId"));
        dr.put("startedAt", iso(run.get("startedAt"))); dr.put("finishedAt", iso(run.get("finishedAt"))); dr.put("createdAt", iso(run.get("createdAt"))); dr.put("updatedAt", iso(run.get("updatedAt")));
        boolean waiting = A3Constants.RUN_WAITING.equals(String.valueOf(run.get("status"))); LocalDateTime deadline = repo.ldtOf(run.get("formalDeadlineAt"));
        dr.put("confirmationWindowClosed", waiting && deadline != null && now.isAfter(deadline));
        dr.put("canRetry", A3Constants.RUN_FAILED.equals(String.valueOf(run.get("status"))));
        dr.put("canCancel", List.of(A3Constants.RUN_PENDING, A3Constants.RUN_WAITING, A3Constants.RUN_EXPIRED, A3Constants.RUN_FAILED).contains(String.valueOf(run.get("status"))));
        out.put("dailyRun", dr);
        out.put("definitionSnapshot", repo.map(run.get("definitionSnapshotJson")));
        out.put("autoConfirmPolicy", run.get("autoConfirmPolicyJson") == null ? null : repo.map(run.get("autoConfirmPolicyJson")));
        List<Map<String,Object>> stages = new ArrayList<>();
        for (Map<String,Object> a : repo.latestAttempts(String.valueOf(run.get("ledgerPipelineDefinitionId")), T)) {
            Map<String,Object> s = new LinkedHashMap<>(); s.put("stage", a.get("stage")); s.put("runId", a.get("runId")); s.put("attempt", a.get("attempt")); s.put("attemptId", a.get("attemptId")); s.put("status", a.get("status"));
            s.put("startedAt", iso(a.get("startedAt"))); s.put("finishedAt", iso(a.get("finishedAt"))); s.put("errorCode", a.get("errorCode")); s.put("errorMsg", a.get("errorMsg")); s.put("metrics", repo.map(a.get("metricsJson")));
            stages.add(s);
        }
        stages.sort(Comparator.comparing(s -> stageOrder(String.valueOf(s.get("stage")))));
        out.put("stages", stages);
        List<Map<String,Object>> pending = new ArrayList<>();
        for (Map<String,Object> d : repo.pendingDraftDecisions(dailyRunId)) { Map<String,Object> x = new LinkedHashMap<>(d); x.put("decisionDate", date(d.get("decisionDate"))); pending.add(x); }
        out.put("pendingDecisions", pending);
        List<Map<String,Object>> reports = new ArrayList<>();
        for (Map<String,Object> r : repo.latestReportsForRun(dailyRunId)) { Map<String,Object> det = repo.map(r.get("detailJson")); Map<String,Object> x = new LinkedHashMap<>(); x.put("experimentId", r.get("experimentId")); x.put("reportId", r.get("reportId")); x.put("reportHash", det.get("reportHash")); x.put("conclusionLevel", det.get("conclusionLevel")); x.put("sampleStatus", det.get("sampleStatus")); x.put("verdict", det.get("verdict")); x.put("stoppingFired", det.get("stoppingFired")); x.put("reused", det.get("reused")); reports.add(x); }
        out.put("reports", reports);
        out.put("latestReplay", replayRef(repo.latestReplay(dailyRunId)));
        int decisions = count("SELECT COUNT(*) FROM quant_daily_action WHERE daily_run_id=? AND action_type='DECISION_CREATE' AND status='SUCCESS'", dailyRunId);
        int orders = count("SELECT COUNT(*) FROM quant_daily_action WHERE daily_run_id=? AND action_type='ORDER_CREATE' AND status='SUCCESS'", dailyRunId);
        int reviews = count("SELECT COUNT(*) FROM quant_decision_review r JOIN quant_daily_action a ON a.target_id=r.decision_id AND a.target_type='DECISION' WHERE a.daily_run_id=? AND a.action_type='DECISION_CREATE' AND a.status='SUCCESS'", dailyRunId);
        int evals = count("SELECT COUNT(*) FROM quant_daily_action WHERE daily_run_id=? AND action_type='EVALUATION' AND status='SUCCESS'", dailyRunId);
        Map<String,Object> counts = new LinkedHashMap<>(); counts.put("decisions", decisions); counts.put("pendingConfirmation", repo.countPendingDraft(dailyRunId)); counts.put("orders", orders); counts.put("reviews", reviews); counts.put("evaluations", evals);
        out.put("counts", counts);
        Map<String,Object> links = new LinkedHashMap<>(); links.put("lineage", "/quant/automation/daily-runs/" + dailyRunId + "/lineage"); links.put("replays", "/quant/automation/daily-runs/" + dailyRunId + "/replays"); out.put("links", links);
        return out;
    }

    public Map<String,Object> summary(Map<String,Object> run) {
        Map<String,Object> x = new LinkedHashMap<>(); String id = String.valueOf(run.get("dailyRunId"));
        x.put("dailyRunId", id); x.put("pipelineDefinitionId", run.get("pipelineDefinitionId")); x.put("tradeDate", date(run.get("tradeDate"))); x.put("runMode", run.get("runMode"));
        x.put("status", run.get("status")); x.put("currentStage", run.get("currentStage")); x.put("waitingReason", run.get("waitingReason")); x.put("executionDate", date(run.get("executionDate")));
        x.put("formalDeadlineAt", iso(run.get("formalDeadlineAt"))); x.put("pendingConfirmationCount", repo.countPendingDraft(id));
        LocalDateTime deadline = repo.ldtOf(run.get("formalDeadlineAt")); x.put("confirmationWindowClosed", A3Constants.RUN_WAITING.equals(String.valueOf(run.get("status"))) && deadline != null && A3Time.now(clock).isAfter(deadline));
        x.put("triggeredBy", run.get("triggeredBy")); x.put("triggerSource", run.get("triggerSource")); x.put("startedAt", iso(run.get("startedAt"))); x.put("finishedAt", iso(run.get("finishedAt")));
        x.put("latestReplay", replayRef(repo.latestReplay(id)));
        return x;
    }

    public Map<String,Object> listRuns(LocalDate tradeDate, String pipelineDefinitionId, String status, String runMode, String experimentId, Integer limit, Integer offset) {
        int lim = DailyPipelineDefService.normalizeLimit(limit), off = DailyPipelineDefService.normalizeOffset(offset);
        List<Map<String,Object>> items = new ArrayList<>();
        for (Map<String,Object> r : repo.listRuns(tradeDate, pipelineDefinitionId, status, runMode, experimentId, lim, off)) items.add(summary(r));
        Map<String,Object> out = new LinkedHashMap<>(); out.put("items", items); out.put("total", repo.countRuns(tradeDate, pipelineDefinitionId, status, runMode, experimentId)); out.put("limit", lim); out.put("offset", off); return out;
    }

    public Map<String,Object> overview(String tradeDate, String pipelineDefinitionId) {
        LocalDate T = tradeDate == null || tradeDate.isBlank() ? latestRunDate() : ResearchSupport.parseDate(tradeDate, "tradeDate");
        if (T == null) T = A3Time.today(clock);
        List<Map<String,Object>> pipelines = new ArrayList<>();
        for (Map<String,Object> def : repo.listPipelines("ACTIVE", 100, 0)) {
            if (pipelineDefinitionId != null && !pipelineDefinitionId.equals(String.valueOf(def.get("pipelineDefinitionId")))) continue;
            Map<String,Object> p = new LinkedHashMap<>(); p.put("pipelineDefinitionId", def.get("pipelineDefinitionId")); p.put("pipelineName", def.get("pipelineName")); p.put("definitionVersion", def.get("versionNo")); p.put("status", def.get("status"));
            Map<String,Object> r = repo.findNormalRun(String.valueOf(def.get("pipelineDefinitionId")), T); p.put("latestRun", r == null ? null : summary(r)); pipelines.add(p);
        }
        Map<String,Object> out = new LinkedHashMap<>(); out.put("tradeDate", T.toString()); out.put("asOf", A3Time.iso(A3Time.now(clock))); out.put("pipelines", pipelines); return out;
    }

    private LocalDate latestRunDate() {
        List<Object> l = repo.jdbc().queryForList("SELECT MAX(trade_date) FROM quant_daily_run", Object.class); return l.isEmpty() ? null : repo.ldOf(l.get(0));
    }

    public Map<String,Object> attention(String tradeDate) {
        LocalDate T = tradeDate == null || tradeDate.isBlank() ? latestRunDate() : ResearchSupport.parseDate(tradeDate, "tradeDate");
        if (T == null) T = A3Time.today(clock);
        List<Map<String,Object>> cards = new ArrayList<>();
        List<String> ids = repo.jdbc().queryForList("SELECT daily_run_id FROM quant_daily_run WHERE trade_date=? AND run_mode='NORMAL' ORDER BY created_at DESC, daily_run_id DESC LIMIT 1", String.class, T);
        Map<String,Object> run = ids.isEmpty() ? null : repo.findRun(ids.get(0));
        if (run != null) {
            String id = String.valueOf(run.get("dailyRunId")); String status = String.valueOf(run.get("status"));
            if (A3Constants.RUN_FAILED.equals(status)) cards.add(card("DAILY_RUN_FAILED", "HIGH", "日跑失败", run.get("currentStage") + " / " + currentError(run), Map.of("dailyRunId", id), List.of("OPEN_DAILY_RUN", "RETRY")));
            int pending = repo.countPendingDraft(id);
            if (A3Constants.RUN_WAITING.equals(status) && pending > 0) cards.add(card("DAILY_RUN_WAITING_CONFIRMATION", "MEDIUM", "待人工确认", "待确认 " + pending + " 个决策", Map.of("dailyRunId", id), List.of("OPEN_DECISIONS")));
            if (A3Constants.RUN_EXPIRED.equals(status)) cards.add(card("DAILY_RUN_EXPIRED", "LOW", "确认窗口已过", "已过确认截止，未自动确认/建单", Map.of("dailyRunId", id), List.of()));
            Map<String,Object> rep = repo.latestReplay(id);
            if (rep != null && !boolVal(rep.get("valid"), false)) cards.add(card("CHAIN_VERIFY_INVALID", "HIGH", "全链校验失败", "issues=" + rep.get("issueCount"), Map.of("dailyRunId", id, "replayId", rep.get("replayId")), List.of("OPEN_REPLAY")));
        }
        List<Map<String,Object>> stops = repo.jdbc().queryForList("SELECT experiment_id AS experimentId, report_id AS reportId, stopped_at AS stoppedAt FROM quant_daily_experiment_stop ORDER BY stopped_at DESC LIMIT 5");
        for (Map<String,Object> s : stops) cards.add(card("EXPERIMENT_STOPPED", "HIGH", "实验已停止新增样本", String.valueOf(s.get("experimentId")), Map.of("experimentId", s.get("experimentId"), "reportId", s.get("reportId")), List.of("OPEN_REPORT")));
        cards.sort(Comparator.comparingInt((Map<String,Object> c) -> severity(String.valueOf(c.get("severity")))).thenComparing(c -> String.valueOf(c.get("type"))));
        Map<String,Object> out = new LinkedHashMap<>(); out.put("tradeDate", T.toString()); out.put("asOf", A3Time.iso(A3Time.now(clock))); out.put("cards", cards); return out;
    }
    private String currentError(Map<String,Object> run) {
        List<Map<String,Object>> l = repo.latestAttempts(String.valueOf(run.get("ledgerPipelineDefinitionId")), repo.ldOf(run.get("tradeDate")));
        for (Map<String,Object> a : l) if ("FAILED".equals(String.valueOf(a.get("status")))) return a.get("errorCode") == null ? "FAILED" : String.valueOf(a.get("errorCode"));
        return "FAILED";
    }
    private static int severity(String s) { return "HIGH".equals(s) ? 0 : "MEDIUM".equals(s) ? 1 : 2; }
    private static Map<String,Object> card(String type, String severity, String title, String summary, Map<String,Object> refs, List<String> actions) {
        Map<String,Object> c = new LinkedHashMap<>(); c.put("type", type); c.put("severity", severity); c.put("title", title); c.put("summary", summary); c.put("refs", refs);
        List<Map<String,Object>> acts = new ArrayList<>(); for (String a : actions) acts.add(Map.of("kind", a)); c.put("actions", acts); return c;
    }

    public Map<String,Object> listReplays(String runId, Integer limit, Integer offset) {
        if (repo.findRun(runId) == null) throw ResearchSupport.bad("DAILY_RUN_NOT_FOUND", runId);
        int lim = DailyPipelineDefService.normalizeLimit(limit), off = DailyPipelineDefService.normalizeOffset(offset);
        List<Map<String,Object>> items = new ArrayList<>();
        for (Map<String,Object> r : repo.listReplays(runId, lim, off)) { Map<String,Object> x = new LinkedHashMap<>(r); x.put("createdAt", iso(r.get("createdAt"))); items.add(x); }
        Map<String,Object> out = new LinkedHashMap<>(); out.put("items", items); out.put("total", repo.countReplays(runId)); out.put("limit", lim); out.put("offset", off); return out;
    }
    public Map<String,Object> replay(String replayId) {
        Map<String,Object> r = repo.findReplay(replayId); if (r == null) throw ResearchSupport.bad("REPLAY_NOT_FOUND", replayId);
        Map<String,Object> out = new LinkedHashMap<>(); out.put("replayId", r.get("replayId")); out.put("dailyRunId", r.get("dailyRunId")); out.put("tradeDate", date(r.get("tradeDate"))); out.put("manifestHash", r.get("manifestHash")); out.put("valid", boolVal(r.get("valid"), false));
        out.put("issueCount", r.get("issueCount")); out.put("manifestJson", repo.map(r.get("manifestJson"))); out.put("issuesJson", repo.listOfMaps(r.get("issuesJson"))); out.put("createdBy", r.get("createdBy")); out.put("createdAt", iso(r.get("createdAt"))); return out;
    }
    private Map<String,Object> replayRef(Map<String,Object> r) { if (r == null) return null; Map<String,Object> x = new LinkedHashMap<>(); x.put("replayId", r.get("replayId")); x.put("manifestHash", r.get("manifestHash")); x.put("valid", boolVal(r.get("valid"), false)); x.put("issueCount", r.get("issueCount")); return x; }

    public Map<String,Object> experimentStatus(String experimentId) {
        Map<String,Object> out = new LinkedHashMap<>(); out.put("experimentId", experimentId);
        Map<String,Object> stop = repo.findStop(experimentId); out.put("stopped", stop != null);
        if (stop != null) { out.put("stopsAt", iso(stop.get("stoppedAt"))); out.put("stopReportId", stop.get("reportId")); out.put("stopTriggered", repo.listOfMaps(stop.get("triggeredJson"))); }
        else { out.put("stopsAt", null); out.put("stopReportId", null); out.put("stopTriggered", new ArrayList<>()); }
        Map<String,Object> lr = repo.latestReportForExperiment(experimentId);
        if (lr == null) out.put("latestReport", null);
        else { Map<String,Object> x = new LinkedHashMap<>(); x.put("reportId", lr.get("reportId")); x.put("asOfDate", date(lr.get("asOfDate"))); x.put("conclusionLevel", lr.get("conclusionLevel")); x.put("sampleStatus", lr.get("sampleStatus")); x.put("verdict", lr.get("verdict")); x.put("stoppingFired", boolVal(lr.get("stoppingFired"), false)); out.put("latestReport", x); }
        List<Map<String,Object>> refs = new ArrayList<>();
        for (Map<String,Object> r : repo.jdbc().queryForList("SELECT r.daily_run_id AS dailyRunId, r.trade_date AS tradeDate, r.status FROM quant_daily_run r WHERE EXISTS (SELECT 1 FROM quant_daily_action a WHERE a.daily_run_id=r.daily_run_id AND a.action_type='EVALUATION' AND a.subject_key=?) OR EXISTS (SELECT 1 FROM quant_daily_action a JOIN quant_decision d ON d.decision_id=a.target_id AND a.target_type='DECISION' WHERE a.daily_run_id=r.daily_run_id AND a.action_type='DECISION_CREATE' AND d.experiment_id=?) ORDER BY r.created_at DESC LIMIT 20", experimentId, experimentId)) { Map<String,Object> x = new LinkedHashMap<>(); x.put("dailyRunId", r.get("dailyRunId")); x.put("tradeDate", date(r.get("tradeDate"))); x.put("outcome", r.get("status")); refs.add(x); }
        out.put("latestRunRefs", refs); return out;
    }

    // ================= lineage =================
    public Map<String,Object> lineage(String dailyRunId, Integer limit) {
        Map<String,Object> run = repo.findRun(dailyRunId); if (run == null) throw ResearchSupport.bad("DAILY_RUN_NOT_FOUND", dailyRunId);
        int max = limit == null ? 2000 : Math.max(1, Math.min(limit, 2000));
        List<Map<String,Object>> nodes = new ArrayList<>(); List<Map<String,Object>> edges = new ArrayList<>(); Set<String> nodeKeys = new LinkedHashSet<>();
        addNode(nodes, nodeKeys, "DAILY_RUN:" + dailyRunId, "DAILY_RUN", dailyRunId, "daily run", run.get("status"), Map.of("tradeDate", date(run.get("tradeDate"))));
        LocalDate T = repo.ldOf(run.get("tradeDate"));
        List<Map<String,Object>> attempts = repo.latestAttempts(String.valueOf(run.get("ledgerPipelineDefinitionId")), T);
        for (Map<String,Object> a : attempts) { String aid = String.valueOf(a.get("attemptId")); if ("null".equals(aid)) continue; String key = "STAGE_ATTEMPT:" + aid; addNode(nodes, nodeKeys, key, "STAGE_ATTEMPT", aid, String.valueOf(a.get("stage")), String.valueOf(a.get("status")), Map.of("stage", a.get("stage"), "attempt", a.get("attempt"))); addEdge(edges, "DAILY_RUN:" + dailyRunId, key, "HAS_ATTEMPT"); }
        Map<String,Object> actionBy = new LinkedHashMap<>();
        List<Map<String,Object>> decisions = new ArrayList<>();
        List<Map<String,Object>> actions = repo.listActions(dailyRunId);
        for (Map<String,Object> a : actions) {
            if ("DECISION_CREATE".equals(String.valueOf(a.get("actionType"))) && "SUCCESS".equals(String.valueOf(a.get("status"))) && a.get("targetId") != null) {
                String did = String.valueOf(a.get("targetId")); decisions.add(a);
                addNode(nodes, nodeKeys, "DECISION:" + did, "DECISION", did, "decision", "CONFIRMED?", Map.of("laneKey", a.get("subjectKey")));
                addEdge(edges, "STAGE_ATTEMPT:" + a.get("attemptId"), "DECISION:" + did, "PRODUCED");
            }
        }
        List<String> decisionIds = new ArrayList<>(); for (Map<String,Object> d : decisions) decisionIds.add(String.valueOf(d.get("targetId")));
        if (!decisionIds.isEmpty()) {
            String in = String.join(",", java.util.Collections.nCopies(decisionIds.size(), "?"));
            for (Map<String,Object> o : repo.jdbc().queryForList("SELECT order_id AS orderId, decision_id AS decisionId, code, status, account_id AS accountId FROM trade_order WHERE decision_id IN (" + in + ")", decisionIds.toArray())) {
                String oid = String.valueOf(o.get("orderId"));
                addNode(nodes, nodeKeys, "ORDER:" + oid, "ORDER", oid, String.valueOf(o.get("code")), String.valueOf(o.get("status")), Map.of("decisionId", o.get("decisionId")));
                addEdge(edges, "DECISION:" + o.get("decisionId"), "ORDER:" + oid, "HAS_ORDER");
            }
            for (Map<String,Object> f : repo.jdbc().queryForList("SELECT f.fill_id AS fillId, f.order_id AS orderId FROM trade_fill f WHERE f.order_id IN (SELECT order_id FROM trade_order WHERE decision_id IN (" + in + "))", decisionIds.toArray())) {
                String fid = String.valueOf(f.get("fillId"));
                addNode(nodes, nodeKeys, "FILL:" + fid, "FILL", fid, "fill", null, Map.of("orderId", f.get("orderId")));
                addEdge(edges, "ORDER:" + f.get("orderId"), "FILL:" + fid, "HAS_FILL");
                for (Map<String,Object> l : repo.jdbc().queryForList("SELECT l.entry_id AS entryId FROM trade_voucher_link l WHERE l.fill_id=?", fid)) {
                    String eid = String.valueOf(l.get("entryId")); if ("null".equals(eid)) continue;
                    addNode(nodes, nodeKeys, "ENTRY:" + eid, "ENTRY", eid, "entry", null, Map.of("fillId", fid)); addEdge(edges, "FILL:" + fid, "ENTRY:" + eid, "BOOKED_TO");
                    for (Map<String,Object> cr : repo.jdbc().queryForList("SELECT block_height AS blockHeight FROM chain_record WHERE record_type='VOUCHER' AND biz_key=? ORDER BY block_height DESC LIMIT 1", eid)) { String bh = String.valueOf(cr.get("blockHeight")); addNode(nodes, nodeKeys, "CHAIN_BLOCK:" + bh, "CHAIN_BLOCK", bh, "block " + bh, null, Map.of()); addEdge(edges, "ENTRY:" + eid, "CHAIN_BLOCK:" + bh, "ANCHORED_IN"); }
                }
            }
        }
        for (Map<String,Object> a : actions) {
            if (!"EVALUATION".equals(String.valueOf(a.get("actionType"))) || !"SUCCESS".equals(String.valueOf(a.get("status")))) continue;
            String rid = String.valueOf(a.get("targetId")); String exp = String.valueOf(a.get("subjectKey"));
            addNode(nodes, nodeKeys, "EVALUATION_REPORT:" + rid, "EVALUATION_REPORT", rid, "report", String.valueOf(a.get("status")), Map.of("experimentId", exp)); addNode(nodes, nodeKeys, "EXPERIMENT:" + exp, "EXPERIMENT", exp, "experiment", null, Map.of());
            addEdge(edges, "STAGE_ATTEMPT:" + a.get("attemptId"), "EVALUATION_REPORT:" + rid, "PRODUCED"); addEdge(edges, "EVALUATION_REPORT:" + rid, "EXPERIMENT:" + exp, "EVALUATES");
            for (String did : decisionIds) { addEdge(edges, "EVALUATION_REPORT:" + rid, "DECISION:" + did, "EVALUATED_IN"); }
        }
        boolean truncated = nodes.size() > max; if (truncated) nodes = new ArrayList<>(nodes.subList(0, max));
        nodes.sort(Comparator.comparing((Map<String,Object> n) -> String.valueOf(n.get("type"))).thenComparing(n -> String.valueOf(n.get("id"))));
        edges.sort(Comparator.comparing((Map<String,Object> e) -> String.valueOf(e.get("from"))).thenComparing(e -> String.valueOf(e.get("to"))).thenComparing(e -> String.valueOf(e.get("relation"))));
        // dedupe edges
        List<Map<String,Object>> uniq = new ArrayList<>(); Set<String> seen = new LinkedHashSet<>(); for (Map<String,Object> e : edges) if (seen.add(e.get("from") + "|" + e.get("to") + "|" + e.get("relation"))) uniq.add(e);
        Map<String,Object> out = new LinkedHashMap<>(); out.put("nodes", nodes); out.put("edges", uniq); out.put("truncated", truncated); out.put("nodeCount", nodes.size()); out.put("edgeCount", uniq.size()); return out;
    }
    private static void addNode(List<Map<String,Object>> nodes, Set<String> keys, String key, String type, String id, String label, Object status, Map<String,Object> meta) { if (!keys.add(key)) return; Map<String,Object> n = new LinkedHashMap<>(); n.put("key", key); n.put("type", type); n.put("id", id); n.put("label", label); n.put("status", status); n.put("meta", meta); nodes.add(n); }
    private static void addEdge(List<Map<String,Object>> edges, String from, String to, String relation) { Map<String,Object> e = new LinkedHashMap<>(); e.put("from", from); e.put("to", to); e.put("relation", relation); edges.add(e); }
    private int count(String sql, Object... args) { Integer n = repo.jdbc().queryForObject(sql, Integer.class, args); return n == null ? 0 : n; }
    private static int stageOrder(String s) { int i = A3Constants.STAGES_NORMAL.indexOf(s); return i < 0 ? 999 : i; }
    private static String date(Object v) { return v == null ? null : String.valueOf(v).length() >= 10 ? String.valueOf(v).substring(0, 10) : String.valueOf(v); }
    private String iso(Object v) { LocalDateTime t = repo.ldtOf(v); return A3Time.iso(t); }
    private static boolean boolVal(Object v, boolean d) { if (v == null) return d; if (v instanceof Boolean b) return b; return "true".equalsIgnoreCase(String.valueOf(v)) || "1".equals(String.valueOf(v)); }
}
