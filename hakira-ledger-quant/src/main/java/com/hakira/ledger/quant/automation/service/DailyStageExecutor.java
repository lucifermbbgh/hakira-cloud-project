package com.hakira.ledger.quant.automation.service;

import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.automation.client.EntryClient;
import com.hakira.ledger.quant.automation.client.TradeClient;
import com.hakira.ledger.quant.automation.gate.A3FormalGate;
import com.hakira.ledger.quant.automation.gate.AutoConfirmGate;
import com.hakira.ledger.quant.automation.gate.CalendarPort;
import com.hakira.ledger.quant.automation.gate.ExperimentStopGate;
import com.hakira.ledger.quant.automation.mapper.AutomationMapper;
import com.hakira.ledger.quant.automation.support.A3Canonical;
import com.hakira.ledger.quant.automation.support.A3Constants;
import com.hakira.ledger.quant.automation.support.A3Time;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import com.hakira.ledger.quant.service.QuantDecisionService;
import com.hakira.ledger.quant.service.QuantMetricService;
import com.hakira.ledger.quant.evaluation.service.EvaluationReportService;
import com.hakira.ledger.quant.dto.QuantDecisionReviewRequest;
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

/** PHASE3-10 A3 11 stage 执行器（纯编排；attempt/锁/状态机由 DailyRunService 管）。 */
@Service
public class DailyStageExecutor {
    private final AutomationMapper repo;
    private final QuantMetricService metricService;
    private final QuantDecisionService decisionService;
    private final EvaluationReportService evaluationService;
    private final DailyActionTxService actionTx;
    private final ExperimentStopGate stopGate;
    private final TradeClient tradeClient;
    private final EntryClient entryClient;
    private final DailyReplayService replayService;
    private final Clock clock;

    public DailyStageExecutor(AutomationMapper repo, QuantMetricService metricService, QuantDecisionService decisionService,
                              EvaluationReportService evaluationService, DailyActionTxService actionTx, ExperimentStopGate stopGate,
                              TradeClient tradeClient, EntryClient entryClient, DailyReplayService replayService, Clock clock) {
        this.repo = repo; this.metricService = metricService; this.decisionService = decisionService;
        this.evaluationService = evaluationService; this.actionTx = actionTx; this.stopGate = stopGate;
        this.tradeClient = tradeClient; this.entryClient = entryClient; this.replayService = replayService; this.clock = clock;
    }

    public StageOutcome execute(Map<String,Object> run, String stage, String attemptId, int attempt, LocalDateTime now) {
        try {
            return switch (stage) {
                case "GUARD" -> guard(run, attemptId, attempt, now);
                case "EXECUTE_ORDERS" -> executeOrders(run);
                case "REVIEW" -> review(run, now);
                case "METRIC" -> metric(run);
                case "RULE_RUN" -> ruleRun(run, attemptId, attempt, now);
                case "DECISION_CREATE" -> decisionCreate(run, attemptId, attempt, now);
                case "AUTO_CONFIRM" -> autoConfirm(run, attemptId, attempt, now);
                case "ORDER_CREATE" -> orderCreate(run, attemptId, attempt, now);
                case "EVALUATION" -> evaluation(run, attemptId, attempt, now);
                case "ANCHOR" -> anchor(run);
                case "CHAIN_VERIFY" -> chainVerify(run, now);
                default -> StageOutcome.failed("UNKNOWN_STAGE", stage);
            };
        } catch (Exception e) {
            return StageOutcome.failed(defaultError(stage), safeMessage(e));
        }
    }

    private static String defaultError(String stage) {
        return switch (stage) {
            case "EXECUTE_ORDERS" -> "TRADE_EXECUTE_FAILED";
            case "REVIEW" -> "REVIEW_FAILED";
            case "METRIC" -> "METRIC_COMPUTE_FAILED";
            case "RULE_RUN" -> "RULE_RUN_FAILED";
            case "DECISION_CREATE" -> "DECISION_CREATE_FAILED";
            case "AUTO_CONFIRM" -> "AUTO_CONFIRM_FAILED";
            case "ORDER_CREATE" -> "ORDER_CREATE_UPSTREAM_ERROR";
            case "EVALUATION" -> "EVALUATION_FAILED";
            case "ANCHOR" -> "CHAIN_UPSTREAM_ERROR";
            case "CHAIN_VERIFY" -> "CHAIN_VERIFY_UPSTREAM_ERROR";
            default -> "INTERNAL_ERROR";
        };
    }
    private static String safeMessage(Throwable e) {
        String s = e == null ? null : e.getMessage(); if (s == null) s = e == null ? "未知异常" : e.getClass().getSimpleName();
        return s.length() > 500 ? s.substring(0, 500) : s;
    }
    private static String stableError(Throwable e) {
        String m = e == null ? null : e.getMessage();
        if (m == null) return "BIZ_REJECTED";
        int i = m.indexOf(':'); String head = i > 0 ? m.substring(0, i) : m;
        if (head.matches("[A-Z][A-Z0-9_]{2,63}")) return head;
        for (String code : List.of("CONCURRENT_EVALUATE_RETRY","EXPERIMENT_NOT_FOUND","EXPERIMENT_NOT_REGISTERED","EXPERIMENT_WINDOW_CLOSED","EXPERIMENT_STOPPED","REQUEST_ID_CONFLICT")) if (m.contains(code)) return code;
        return "BIZ_REJECTED";
    }
    private static String str(Object v) { return v == null ? null : String.valueOf(v); }
    private static int intVal(Object v, int d) { if (v instanceof Number n) return n.intValue(); try { return v == null ? d : Integer.parseInt(String.valueOf(v)); } catch (Exception e) { return d; } }
    private static boolean boolVal(Object v, boolean d) { if (v == null) return d; if (v instanceof Boolean b) return b; return "true".equalsIgnoreCase(String.valueOf(v)) || "1".equals(String.valueOf(v)); }
    private static long longVal(Object v, long d) { if (v instanceof Number n) return n.longValue(); try { return v == null ? d : Long.parseLong(String.valueOf(v)); } catch (Exception e) { return d; } }
    private static Map<String,Object> castMap(Object o) { return o instanceof Map<?,?> ? new LinkedHashMap<>((Map<String,Object>) o) : new LinkedHashMap<>(); }

    private CalendarPort calendar() {
        return new CalendarPort() {
            @Override public LocalDate nextTradingDay(LocalDate d) { return repo.nextTradingDay(d); }
            @Override public LocalDateTime executionOpen(LocalDate d) { LocalDate n = repo.nextTradingDay(d); return n == null ? null : A3Time.atOpen(n); }
        };
    }
    private Map<String,Object> snapshot(Map<String,Object> run) { return repo.map(run.get("definitionSnapshotJson")); }
    private List<Map<String,Object>> lanes(Map<String,Object> run) {
        List<Map<String,Object>> out = new ArrayList<>();
        Object raw = snapshot(run).get("lanes");
        if (raw instanceof List<?> list) for (Object x : list) { Map<String,Object> m = repo.map(x); if (boolVal(m.getOrDefault("enabled", true), true)) out.add(m); }
        out.sort(Comparator.comparing(m -> String.valueOf(m.get("laneKey"))));
        return out;
    }
    private Map<String,Object> laneByKey(Map<String,Object> run, String key) {
        Object raw = snapshot(run).get("lanes");
        if (raw instanceof List<?> list) for (Object x : list) { Map<String,Object> m = repo.map(x); if (String.valueOf(m.get("laneKey")).equals(key)) return m; }
        return null;
    }
    private Map<String,Object> dataReadiness(Map<String,Object> run) {
        Map<String,Object> dr = repo.map(snapshot(run).get("dataReadiness"));
        return dr;
    }
    private LocalDate executionDate(Map<String,Object> run) {
        LocalDate e = repo.ldOf(run.get("executionDate"));
        if (e == null) e = repo.nextTradingDay(repo.ldOf(run.get("tradeDate")));
        return e;
    }
    private A3FormalGate.DecisionRow decisionRow(Map<String,Object> d) {
        LocalDate dd = repo.ldOf(d.get("decisionDate"));
        return new A3FormalGate.DecisionRow(str(d.get("decisionId")), intVal(d.get("backfill"), 0), dd,
                repo.ldtOf(d.get("dataCutoff")), repo.ldtOf(d.get("confirmedAt")), str(d.get("ruleId")), d.get("ruleVersion") instanceof Number n ? n.intValue() : null);
    }
    private A3FormalGate.SnapshotRow snapshotRow(Map<String,Object> d) {
        if (d.get("captureStage") == null) return null;
        return new A3FormalGate.SnapshotRow(str(d.get("decisionId")), str(d.get("captureStage")), repo.ldtOf(d.get("frozenAt")));
    }
    private List<A3FormalGate.OrderRow> orderRows(List<Map<String,Object>> orders) {
        List<A3FormalGate.OrderRow> out = new ArrayList<>();
        for (Map<String,Object> o : orders) out.add(new A3FormalGate.OrderRow(str(o.get("orderId")), str(o.get("decisionId")), str(o.get("code")), str(o.get("side")), str(o.get("executionPolicy")), str(o.get("orderType")), str(o.get("tif")), repo.ldOf(o.get("signalDate")), repo.ldOf(o.get("tradeDate")), repo.ldtOf(o.get("createTime")), str(o.get("accountId"))));
        return out;
    }

    // ================= 4.1 GUARD =================
    private StageOutcome guard(Map<String,Object> run, String attemptId, int attempt, LocalDateTime now) {
        String runId = str(run.get("dailyRunId"));
        LocalDate T = repo.ldOf(run.get("tradeDate"));
        LocalDate today = A3Time.today(clock);
        Map<String,Object> m = new LinkedHashMap<>();
        if (T.isAfter(today)) return StageOutcome.failed("TRADE_DATE_IN_FUTURE", "tradeDate 在未来: " + T);
        LocalDate max = repo.calendarMaxDate();
        if (max == null || T.isAfter(max)) return StageOutcome.failed("CALENDAR_NOT_COVERED", "日历未覆盖 " + T);
        Integer open = repo.calendarIsOpen(T);
        if (open == null || open != 1) return StageOutcome.skipped("NON_TRADING_DAY", "非交易日 " + T, m);
        LocalDate next = repo.nextTradingDay(T);
        if (next == null) return StageOutcome.failed("NEXT_TRADING_DAY_MISSING", "缺少下一交易日");
        Map<String,Object> dr = dataReadiness(run);
        int minBars = intVal(dr.get("minBarRows"), 1);
        List<Map<String,Object>> lanes = lanes(run);
        if (lanes.isEmpty()) return StageOutcome.skipped("NO_ACTIVE_LANES", "无 enabled lane", m);
        int bars = repo.countBars(T);
        m.put("barCount", bars); m.put("minBarRows", minBars);
        if (bars < minBars) return StageOutcome.failed("MARKET_BAR_NOT_READY", "日线未就绪 " + bars + "/" + minBars, m);
        boolean requireB0 = boolVal(dr.get("requireB0DailyClose"), true), requireB3 = boolVal(dr.get("requireB3Daily"), true);
        Map<String,Object> b0 = null; List<Map<String,Object>> b3 = new ArrayList<>();
        if (A3Constants.MODE_NORMAL.equals(str(run.get("runMode")))) {
            if (requireB0) {
                b0 = repo.findPrereq("P3_B0_DAILY_CLOSE", T, "STREAM_DAILY_CLOSE");
                if (b0 == null || b0.get("attemptId") == null || !"SUCCESS".equals(str(b0.get("status"))))
                    return StageOutcome.failed("PREREQ_B0_NOT_READY", "B0 STREAM_DAILY_CLOSE 未成功", m);
            }
            if (requireB3) {
                boolean ok = true; String err = null;
                for (String st : List.of("AUDIT_FULL", "MARKET_QUALITY_SNAPSHOT", "RECONCILE_STREAM_BATCH")) {
                    Map<String,Object> row = repo.findPrereq("P3_B3_DAILY_LITE", T, st);
                    String status = row == null ? null : str(row.get("status")); String ec = row == null ? null : str(row.get("errorCode"));
                    boolean acc = "SUCCESS".equals(status) || ("MARKET_QUALITY_SNAPSHOT".equals(st) && "SKIPPED".equals(status) && "WATCH_SCOPE_EMPTY".equals(ec));
                    Map<String,Object> bm = new LinkedHashMap<>(); bm.put("stage", st); bm.put("runId", row == null ? null : row.get("runId")); bm.put("attemptId", row == null ? null : row.get("attemptId")); bm.put("status", status); bm.put("errorCode", ec);
                    b3.add(bm); if (!acc && ok) { ok = false; err = st; }
                }
                if (!ok) { m.put("b3", b3); return StageOutcome.failed("PREREQ_B3_NOT_READY", "B3 前置未就绪: " + err, m); }
            }
        }
        for (Map<String,Object> lane : lanes) {
            String ruleId = str(lane.get("ruleId")), accountId = str(lane.get("accountId")), portfolioId = str(lane.get("portfolioId"));
            if (!repo.ruleExists(ruleId)) return StageOutcome.failed("LANE_PRECONDITION_FAILED", "规则不存在: " + ruleId, m);
            if (!repo.accountExists(accountId)) return StageOutcome.failed("LANE_PRECONDITION_FAILED", "账户不存在: " + accountId, m);
            if (!repo.portfolioValid(portfolioId, accountId)) return StageOutcome.failed("LANE_PRECONDITION_FAILED", "组合无效: " + portfolioId, m);
        }
        LocalDateTime deadline = A3Time.atOpen(next);
        repo.freezeGuardFields(runId, next, deadline, now);
        m.put("executionDate", next.toString()); m.put("formalDeadlineAt", deadline.toString());
        if (b0 != null) { Map<String,Object> x = new LinkedHashMap<>(); x.put("pipelineDefinitionId", "P3_B0_DAILY_CLOSE"); x.put("stage", "STREAM_DAILY_CLOSE"); x.put("runId", b0.get("runId")); x.put("attemptId", b0.get("attemptId")); x.put("status", b0.get("status")); m.put("b0", x); }
        if (!b3.isEmpty()) m.put("b3", b3);
        m.put("lanesValid", true);
        return StageOutcome.success(m);
    }

    // ================= 4.2 EXECUTE_ORDERS =================
    private StageOutcome executeOrders(Map<String,Object> run) {
        LocalDate T = repo.ldOf(run.get("tradeDate"));
        Map<String,Object> data = tradeClient.executeOrders(T);
        Map<String,Object> m = new LinkedHashMap<>();
        for (String k : List.of("filledCount", "rejectedCount", "skippedCount", "expiredCount")) m.put(k, intVal(data.get(k), 0));
        m.put("resultDigest", A3Canonical.sha256(data));
        return StageOutcome.success(m);
    }

    // ================= 4.3 REVIEW =================
    private StageOutcome review(Map<String,Object> run, LocalDateTime now) {
        LocalDate T = repo.ldOf(run.get("tradeDate"));
        Set<String> accounts = new LinkedHashSet<>();
        for (Map<String,Object> l : lanes(run)) accounts.add(str(l.get("accountId")));
        List<Map<String,Object>> candidates = repo.candidateReviewDecisions(new ArrayList<>(accounts), T);
        int ready = 0, reviewed = 0, already = 0, notReady = 0;
        Map<String,Integer> byBlocker = new LinkedHashMap<>();
        for (Map<String,Object> c : candidates) {
            String id = str(c.get("decisionId"));
            try {
                Map<String,Object> pre = decisionService.precheck(id);
                if (Boolean.TRUE.equals(pre.get("canReview"))) {
                    ready++;
                    QuantDecisionReviewRequest req = new QuantDecisionReviewRequest(); req.setReviewDate(T.toString());
                    Map<String,Object> r = decisionService.review(id, req, A3Constants.SYSTEM_DAILY);
                    String outcome = str(r.get("outcome"));
                    if ("ALREADY_REVIEWED".equals(outcome)) already++;
                    else if ("REVIEWED".equals(outcome)) reviewed++;
                    else if ("NOT_READY".equals(outcome)) notReady++;
                } else {
                    notReady++; String b = str(pre.get("primaryBlocker")); byBlocker.merge(b == null ? "UNKNOWN" : b, 1, Integer::sum);
                }
            } catch (BizException e) { return StageOutcome.failed("REVIEW_FAILED", safeMessage(e)); }
        }
        Map<String,Object> m = new LinkedHashMap<>();
        m.put("candidateCount", candidates.size()); m.put("readyCount", ready); m.put("reviewedCount", reviewed);
        m.put("alreadyReviewedCount", already); m.put("notReadyCount", notReady); m.put("notReadyByBlocker", byBlocker);
        return StageOutcome.success(m);
    }

    // ================= 4.4 METRIC =================
    private StageOutcome metric(Map<String,Object> run) {
        LocalDate T = repo.ldOf(run.get("tradeDate"));
        List<String> ruleIds = new ArrayList<>(); for (Map<String,Object> l : lanes(run)) { Object x = l.get("ruleId"); if (x != null) ruleIds.add(String.valueOf(x)); }
        List<String> industries = repo.industriesForRules(ruleIds);
        List<Map<String,Object>> out = new ArrayList<>();
        for (String ind : industries) {
            try {
                Map<String,Object> r = metricService.compute(T.toString(), ind);
                Map<String,Object> one = new LinkedHashMap<>();
                one.put("industryCode", ind); one.put("universeSize", intVal(r.get("universeSize"), 0)); one.put("codesWithMetrics", intVal(r.get("codesWithMetrics"), 0)); one.put("valueRows", intVal(r.get("valueRows"), 0));
                out.add(one);
            } catch (BizException e) {
                String code = e.getMessage() != null && e.getMessage().contains("行业股票池为空") ? "METRIC_UNIVERSE_EMPTY" : "METRIC_COMPUTE_FAILED";
                return StageOutcome.failed(code, safeMessage(e));
            }
        }
        Map<String,Object> m = new LinkedHashMap<>(); m.put("industries", out); return StageOutcome.success(m);
    }

    // ================= 4.5 RULE_RUN =================
    private StageOutcome ruleRun(Map<String,Object> run, String attemptId, int attempt, LocalDateTime now) {
        String runId = str(run.get("dailyRunId")); LocalDate T = repo.ldOf(run.get("tradeDate"));
        List<Map<String,Object>> lanes = lanes(run);
        List<Map<String,Object>> metricsLanes = new ArrayList<>();
        String firstCode = null, firstMsg = null;
        for (Map<String,Object> lane : lanes) {
            String laneKey = str(lane.get("laneKey")); String ruleId = str(lane.get("ruleId"));
            try {
                Map<String,Object> a = actionTx.runRule(runId, laneKey, ruleId, T, attemptId, now);
                if ("SUCCESS".equals(a.get("status"))) {
                    Map<String,Object> det = repo.map(a.get("detailJson"));
                    Map<String,Object> lm = new LinkedHashMap<>(); lm.put("laneKey", laneKey); lm.put("runId", a.get("targetId")); lm.put("ruleId", ruleId);
                    for (String k : List.of("ruleVersion","industryCode","universeSize","hitCount")) lm.put(k, det.get(k));
                    metricsLanes.add(lm);
                } else if (!"SKIPPED".equals(a.get("status")) && firstCode == null) { firstCode = "RULE_RUN_FAILED"; firstMsg = str(a.get("errorMsg")); }
            } catch (Exception e) {
                repo.saveAction(runId, "RULE_RUN", "RULE_RUN", laneKey, "FAILED", false, null, null, attemptId, "RULE_RUN_FAILED", safeMessage(e), Map.of("ruleId", ruleId));
                if (firstCode == null) { firstCode = "RULE_RUN_FAILED"; firstMsg = safeMessage(e); }
            }
        }
        Map<String,Object> m = new LinkedHashMap<>(); m.put("lanes", metricsLanes); m.put("actionSummary", repo.actionSummary(runId));
        return firstCode == null ? StageOutcome.success(m) : StageOutcome.failed(firstCode, firstMsg, m);
    }

    // ================= 4.6 DECISION_CREATE =================
    private StageOutcome decisionCreate(Map<String,Object> run, String attemptId, int attempt, LocalDateTime now) {
        String runId = str(run.get("dailyRunId")); LocalDate T = repo.ldOf(run.get("tradeDate")); String mode = str(run.get("runMode"));
        if (A3Constants.MODE_NORMAL.equals(mode) && !T.equals(A3Time.today(clock)))
            return StageOutcome.failed("NON_BACKFILL_DATE_CHANGED", "NORMAL 的 decision_date 必须为今天: T=" + T + " today=" + A3Time.today(clock));
        List<Map<String,Object>> lanes = lanes(run);
        List<Map<String,Object>> decisions = new ArrayList<>(); List<Map<String,Object>> skipped = new ArrayList<>();
        String firstCode = null, firstMsg = null;
        for (Map<String,Object> lane : lanes) {
            String laneKey = str(lane.get("laneKey")); String expId = str(lane.get("experimentId"));
            Map<String,Object> ruleAction = repo.findAction(runId, "RULE_RUN", "RULE_RUN", laneKey);
            if (ruleAction == null || !"SUCCESS".equals(ruleAction.get("status")) || ruleAction.get("targetId") == null) {
                if (firstCode == null) { firstCode = "RULE_RUN_TARGET_MISSING"; firstMsg = "lane " + laneKey + " 无 SUCCESS RULE_RUN"; }
                continue;
            }
            Map<String,Object> old = repo.findAction(runId, "DECISION_CREATE", "DECISION_CREATE", laneKey);
            if (old != null && "SUCCESS".equals(old.get("status"))) {
                Map<String,Object> det = repo.map(old.get("detailJson"));
                Map<String,Object> d = new LinkedHashMap<>(); d.put("laneKey", laneKey); d.put("decisionId", old.get("targetId")); d.put("status", det.get("decisionStatus"));
                decisions.add(d); continue;
            }
            if (old != null && "SKIPPED".equals(old.get("status"))) { skipped.add(skipEntry(laneKey, str(old.get("errorCode")), old.get("errorMsg"))); continue; }
            if (expId != null && !expId.isBlank()) {
                String skip = experimentSkip(expId, T);
                if (skip != null) {
                    repo.saveAction(runId, "DECISION_CREATE", "DECISION_CREATE", laneKey, "SKIPPED", false, null, null, attemptId, skip, "experiment not eligible", Map.of("laneKey", laneKey, "experimentId", expId));
                    skipped.add(skipEntry(laneKey, skip, expId)); continue;
                }
            }
            try {
                Map<String,Object> a = actionTx.createDecision(runId, lane, laneKey, str(ruleAction.get("targetId")), mode, str(run.get("backfillReason")), T, attemptId, now);
                if ("SUCCESS".equals(a.get("status"))) {
                    Map<String,Object> d = new LinkedHashMap<>(); d.put("laneKey", laneKey); d.put("decisionId", a.get("targetId")); d.put("status", "DRAFT"); decisions.add(d);
                } else if ("SKIPPED".equals(a.get("status"))) {
                    skipped.add(skipEntry(laneKey, str(a.get("errorCode")), a.get("errorMsg")));
                } else if (firstCode == null) { firstCode = "DECISION_CREATE_FAILED"; firstMsg = str(a.get("errorMsg")); }
            } catch (BizException e) {
                // 业务拒绝：createDecision 的 @Transactional 已随 BizException 回滚；在事务边界外用 REQUIRES_NEW 写 SKIPPED
                Map<String,Object> a = actionTx.recordDecisionSkipped(runId, laneKey, attemptId, safeMessage(e));
                skipped.add(skipEntry(laneKey, str(a.get("errorCode")), a.get("errorMsg")));
            } catch (Exception e) {
                if (firstCode == null) { firstCode = "DECISION_CREATE_FAILED"; firstMsg = safeMessage(e); }
            }
        }
        Map<String,Object> m = new LinkedHashMap<>(); m.put("decisions", decisions); m.put("skipped", skipped);
        m.put("pendingConfirmation", repo.countPendingDraft(runId)); m.put("actionSummary", repo.actionSummary(runId));
        return firstCode == null ? StageOutcome.success(m) : StageOutcome.failed(firstCode, firstMsg, m);
    }
    private static Map<String,Object> skipEntry(String laneKey, String code, Object msg) { Map<String,Object> x = new LinkedHashMap<>(); x.put("laneKey", laneKey); x.put("errorCode", code); x.put("message", msg); return x; }
    private String experimentSkip(String experimentId, LocalDate T) {
        Map<String,Object> e = repo.findExperiment(experimentId);
        if (e == null) return "EXPERIMENT_NOT_FOUND";
        if (!"REGISTERED".equals(str(e.get("status")))) return "EXPERIMENT_NOT_REGISTERED";
        LocalDateTime reg = repo.ldtOf(e.get("registeredAt"));
        if (reg != null && T.isBefore(reg.toLocalDate())) return "EXPERIMENT_NOT_YET_REGISTERED";
        LocalDate ws = repo.ldOf(e.get("windowStartDate")), we = repo.ldOf(e.get("windowEndDate"));
        LocalDate effEnd = effectiveWindowEnd(e);
        if (ws != null && T.isBefore(ws)) return "EXPERIMENT_WINDOW_CLOSED";
        if (effEnd != null && T.isAfter(effEnd)) return "EXPERIMENT_WINDOW_CLOSED";
        if (stopGate.isStopped(experimentId)) return "EXPERIMENT_STOPPED";
        return null;
    }
    private LocalDate effectiveWindowEnd(Map<String,Object> e) {
        LocalDate we = repo.ldOf(e.get("windowEndDate"));
        Map<String,Object> spec = repo.map(e.get("specJson"));
        Object stop = spec.get("stoppingRules") instanceof Map<?,?> sm ? sm.get("stopAfterDate") : null;
        if (stop != null) { try { LocalDate d = LocalDate.parse(String.valueOf(stop).substring(0, Math.min(10, String.valueOf(stop).length()))); if (we == null || d.isBefore(we)) return d; } catch (Exception ignored) {} }
        return we;
    }

    // ================= 4.7 AUTO_CONFIRM =================
    private StageOutcome autoConfirm(Map<String,Object> run, String attemptId, int attempt, LocalDateTime now) {
        String runId = str(run.get("dailyRunId")); LocalDate T = repo.ldOf(run.get("tradeDate"));
        Map<String,Object> policy = repo.map(run.get("autoConfirmPolicyJson")); String mode = str(policy.get("mode")); if (mode == null || mode.isBlank()) mode = "OFF";
        Map<String,Object> m = new LinkedHashMap<>(); m.put("mode", mode);
        if ("OFF".equals(mode)) {
            m.put("consideredCount", repo.countPendingDraft(runId)); m.put("autoConfirmedCount", 0);
            m.put("pendingConfirmation", repo.countPendingDraft(runId)); m.put("ineligibleByReason", new LinkedHashMap<>());
            return StageOutcome.success(m);
        }
        List<Map<String,Object>> targets = repo.listPolicyDecisionTargets(runId);
        Map<String,Integer> ineligible = new LinkedHashMap<>(); int considered = 0, confirmed = 0; String firstFail = null, firstMsg = null;
        LocalDateTime deadline = repo.ldtOf(run.get("formalDeadlineAt")); LocalDate asOf = executionDate(run);
        for (Map<String,Object> target : targets) {
            String decisionId = str(target.get("decisionId")); String laneKey = str(target.get("laneKey"));
            Map<String,Object> d = repo.findDecisionRow(decisionId);
            if (d == null) continue;
            Map<String,Object> old = repo.findAction(runId, "AUTO_CONFIRM", "AUTO_CONFIRM", decisionId);
            if (old != null && "SUCCESS".equals(old.get("status"))) continue;
            if (old != null && "SKIPPED".equals(old.get("status"))) { ineligible.merge(str(old.get("errorCode")), 1, Integer::sum); continue; }
            if (!"DRAFT".equals(str(d.get("status")))) continue;
            considered++;
            LocalDateTime actionNow = A3Time.now(clock);
            if (deadline == null || actionNow.isAfter(deadline)) {
                repo.saveAction(runId, "AUTO_CONFIRM", "AUTO_CONFIRM", decisionId, "SKIPPED", false, "DECISION", decisionId, attemptId, "FORMAL_WINDOW_CLOSED", "已过正式确认截止", Map.of("decisionId", decisionId));
                ineligible.merge("FORMAL_WINDOW_CLOSED", 1, Integer::sum); continue;
            }
            Map<String,Object> lane = laneByKey(run, laneKey);
            String expId = str(d.get("experimentId")); String laneExp = lane == null ? null : str(lane.get("experimentId"));
            boolean expExists = expId != null && !expId.isBlank(); Map<String,Object> e = expExists ? repo.findExperiment(expId) : null;
            boolean sameExp = expExists && expId.equals(laneExp);
            String status = e == null ? null : str(e.get("status"));
            LocalDateTime reg = e == null ? null : repo.ldtOf(e.get("registeredAt"));
            Map<String,Object> spec = e == null ? new LinkedHashMap<>() : repo.map(e.get("specJson"));
            boolean autoAllowed = boolVal(spec.get("autoConfirmAllowed"), false);
            LocalDate ws = e == null ? null : repo.ldOf(e.get("windowStartDate")); LocalDate effEnd = e == null ? null : effectiveWindowEnd(e);
            boolean inWindow = expExists && sameExp && ws != null && effEnd != null && !T.isBefore(ws) && !T.isAfter(effEnd);
            boolean stopped = expExists && stopGate.isStopped(expId);
            boolean linked = e != null && str(e.get("sourceRuleId")) != null && str(e.get("sourceRuleId")).equals(str(d.get("ruleId")));
            boolean verMatch = e != null && e.get("sourceRuleVersion") != null && d.get("ruleVersion") != null && String.valueOf(e.get("sourceRuleVersion")).equals(String.valueOf(d.get("ruleVersion")));
            A3FormalGate.GateResult pre = A3FormalGate.preConfirm(decisionRow(d), snapshotRow(d), actionNow, deadline);
            boolean deadlineOpen = deadline != null && !actionNow.isAfter(deadline);
            AutoConfirmGate.Facts f = new AutoConfirmGate.Facts("EXPERIMENT_ONLY".equals(mode), A3Constants.MODE_NORMAL.equals(str(run.get("runMode"))),
                    "DRAFT".equals(str(d.get("status"))) && "RULE".equals(str(d.get("source"))) && intVal(d.get("backfill"), 0) == 0, e != null, "REGISTERED".equals(status),
                    reg != null && !T.isBefore(reg.toLocalDate()), autoAllowed, inWindow, stopped, linked, verMatch, pre.eligible(), deadlineOpen);
            String code = AutoConfirmGate.evaluate(f);
            if (code != null) {
                repo.saveAction(runId, "AUTO_CONFIRM", "AUTO_CONFIRM", decisionId, "SKIPPED", false, "DECISION", decisionId, attemptId, code, "auto-confirm gate", Map.of("decisionId", decisionId, "experimentId", expId == null ? "" : expId));
                ineligible.merge(code, 1, Integer::sum); continue;
            }
            LocalDateTime confirmNow = A3Time.now(clock);
            if (deadline == null || confirmNow.isAfter(deadline)) {
                repo.saveAction(runId, "AUTO_CONFIRM", "AUTO_CONFIRM", decisionId, "SKIPPED", false, "DECISION", decisionId, attemptId, "FORMAL_WINDOW_CLOSED", "已过正式确认截止", Map.of("decisionId", decisionId));
                ineligible.merge("FORMAL_WINDOW_CLOSED", 1, Integer::sum); continue;
            }
            try {
                Map<String,Object> a = actionTx.autoConfirm(runId, decisionId, attemptId, expId, e == null ? null : str(e.get("definitionHash")), str(d.get("ruleId")), str(d.get("ruleVersion")), str(d.get("runId")), deadline);
                if ("SUCCESS".equals(a.get("status"))) confirmed++;
                else if ("SKIPPED".equals(a.get("status"))) ineligible.merge(str(a.get("errorCode")), 1, Integer::sum);
            } catch (BizException be) {
                String msg = safeMessage(be);
                if (msg.contains("不能确认") || msg.contains("状态")) ineligible.merge("AUTO_CONFIRM_ALREADY_CONFIRMED", 1, Integer::sum);
                else if (firstFail == null) { firstFail = "AUTO_CONFIRM_FAILED"; firstMsg = msg; }
            }
        }
        m.put("consideredCount", considered); m.put("autoConfirmedCount", confirmed);
        m.put("pendingConfirmation", repo.countPendingDraft(runId)); m.put("ineligibleByReason", ineligible); m.put("actionSummary", repo.actionSummary(runId));
        return firstFail == null ? StageOutcome.success(m) : StageOutcome.failed(firstFail, firstMsg, m);
    }

    // ================= 4.8 ORDER_CREATE =================
    private StageOutcome orderCreate(Map<String,Object> run, String attemptId, int attempt, LocalDateTime now) {
        String runId = str(run.get("dailyRunId")); LocalDate T = repo.ldOf(run.get("tradeDate")); LocalDate E = executionDate(run);
        LocalDateTime deadline = repo.ldtOf(run.get("formalDeadlineAt")); LocalDateTime asOfEnd = E == null ? null : A3Time.asOfEnd(E);
        List<Map<String,Object>> targets = repo.orderActionCandidateDecisions(runId);
        int created=0, adopted=0, rejected=0, skipped=0, stopBlocked=0; Set<String> decisionsWithOrders = new LinkedHashSet<>();
        String firstFail=null, firstMsg=null; LocalDateTime nowLocal = now;
        for (Map<String,Object> d : targets) {
            if (!"CONFIRMED".equals(str(d.get("status")))) continue;
            String decisionId = str(d.get("decisionId")); String expId = str(d.get("experimentId"));
            List<Map<String,Object>> items = repo.listDecisionItems(decisionId);
            if (expId != null && !expId.isBlank() && stopGate.isStopped(expId)) {
                for (Map<String,Object> it : items) {
                    int qty = intVal(it.get("plannedQty"), 0); if (qty <= 0) continue;
                    String code = str(it.get("code")); String subject = decisionId + "|" + code;
                    Map<String,Object> old = repo.findAction(runId, "ORDER_CREATE", "ORDER_CREATE", subject);
                    if (old != null && "SUCCESS".equals(old.get("status"))) continue;
                    repo.saveAction(runId, "ORDER_CREATE", "ORDER_CREATE", subject, "SKIPPED", false, null, null, attemptId, "EXPERIMENT_STOPPED", "experiment stopped", Map.of("decisionId", decisionId, "experimentId", expId, "gateBlocked", true));
                    stopBlocked++;
                }
                continue;
            }
            for (Map<String,Object> it : items) {
                String code = str(it.get("code")); int qty = intVal(it.get("plannedQty"), 0); if (qty <= 0) continue;
                String subject = decisionId + "|" + code;
                Map<String,Object> old = repo.findAction(runId, "ORDER_CREATE", "ORDER_CREATE", subject);
                if (old != null && ("SUCCESS".equals(old.get("status")) || "SKIPPED".equals(old.get("status")))) {
                    if ("SUCCESS".equals(old.get("status"))) { decisionsWithOrders.add(decisionId); if (boolVal(old.get("adopted"), false)) adopted++; else created++; }
                    else skipped++; continue;
                }
                if (deadline == null || A3Time.now(clock).isAfter(deadline)) {
                    repo.saveAction(runId, "ORDER_CREATE", "ORDER_CREATE", subject, "SKIPPED", false, null, null, attemptId, "FORMAL_WINDOW_CLOSED", "deadline passed", Map.of("decisionId", decisionId, "code", code));
                    skipped++; continue;
                }
                List<Map<String,Object>> orders = repo.listOrders(decisionId);
                Map<String,Object> existing = null; for (Map<String,Object> o : orders) if (code.equals(str(o.get("code"))) && "BUY".equals(str(o.get("side")))) { existing=o; break; }
                boolean compliant = existing != null && "NEXT_OPEN".equals(str(existing.get("executionPolicy"))) && "MARKET".equals(str(existing.get("orderType")))
                        && "DAY".equals(str(existing.get("tif"))) && T.equals(repo.ldOf(existing.get("signalDate"))) && str(d.get("accountId")).equals(str(existing.get("accountId")));
                if (existing != null && !compliant) {
                    repo.saveAction(runId, "ORDER_CREATE", "ORDER_CREATE", subject, "FAILED", false, null, null, attemptId, "ORDER_EXISTING_NON_COMPLIANT", "existing order non-compliant", Map.of("decisionId", decisionId, "code", code, "orderId", existing.get("orderId")));
                    if (firstFail == null) { firstFail = "ORDER_EXISTING_NON_COMPLIANT"; firstMsg = "既有订单不合规: " + existing.get("orderId"); }
                    continue;
                }
                A3FormalGate.GateResult gate = A3FormalGate.evaluate(decisionRow(d), snapshotRow(d), orderRows(orders), E, asOfEnd, calendar());
                if (deadline == null || A3Time.now(clock).isAfter(deadline)) {
                    repo.saveAction(runId, "ORDER_CREATE", "ORDER_CREATE", subject, "SKIPPED", false, null, null, attemptId, "FORMAL_WINDOW_CLOSED", "deadline passed", Map.of("decisionId", decisionId, "code", code));
                    skipped++; continue;
                }
                if (!gate.eligible()) {
                    repo.saveAction(runId, "ORDER_CREATE", "ORDER_CREATE", subject, "SKIPPED", false, null, null, attemptId, "FORMAL_GATE_FAILED", "formal gate failed", Map.of("decisionId", decisionId, "code", code, "formalReasons", gate.reasons()));
                    skipped++; continue;
                }
                if (existing != null) {
                    repo.saveAction(runId, "ORDER_CREATE", "ORDER_CREATE", subject, "SUCCESS", true, "ORDER", str(existing.get("orderId")), attemptId, null, null, Map.of("decisionId", decisionId, "code", code, "orderId", existing.get("orderId"), "adopted", true, "formalGate", true));
                    adopted++; decisionsWithOrders.add(decisionId); continue;
                }
                if (deadline == null || A3Time.now(clock).isAfter(deadline)) {
                    repo.saveAction(runId, "ORDER_CREATE", "ORDER_CREATE", subject, "SKIPPED", false, null, null, attemptId, "FORMAL_WINDOW_CLOSED", "deadline passed", Map.of("decisionId", decisionId, "code", code));
                    skipped++; continue;
                }
                Map<String,Object> lane = laneByKey(run, laneKeyOfDecision(run, decisionId));
                Map<String,Object> body = new LinkedHashMap<>();
                body.put("accountId", d.get("accountId")); body.put("portfolioId", lane == null ? null : lane.get("portfolioId")); body.put("code", code);
                body.put("side", "BUY"); body.put("orderType", "MARKET"); body.put("qty", qty); body.put("tif", "DAY");
                body.put("executionPolicy", "NEXT_OPEN"); body.put("signalDate", T.toString()); body.put("decisionId", decisionId); body.put("strategy", "A3:" + runId);
                repo.saveAction(runId, "ORDER_CREATE", "ORDER_CREATE", subject, "RUNNING", false, null, null, attemptId, null, null, Map.of("decisionId", decisionId, "code", code));
                try {
                    Map<String,Object> resp = tradeClient.createOrder(body);
                    String rc = str(resp.get("resultCode"));
                    if ("0".equals(rc) || rc == null) {
                        Map<String,Object> data = repo.map(resp.get("data")); String orderId = str(data.get("orderId"));
                        if (orderId == null && data.get("order") instanceof Map<?,?> om) orderId = str(om.get("orderId"));
                        if (orderId == null) { Map<String,Object> again = findBuyOrder(decisionId, code); if (again != null) orderId = str(again.get("orderId")); }
                        if (orderId != null) {
                            repo.saveAction(runId, "ORDER_CREATE", "ORDER_CREATE", subject, "SUCCESS", false, "ORDER", orderId, attemptId, null, null, Map.of("decisionId", decisionId, "code", code, "orderId", orderId, "adopted", false, "formalGate", true));
                            created++; decisionsWithOrders.add(decisionId);
                        } else {
                            repo.saveAction(runId, "ORDER_CREATE", "ORDER_CREATE", subject, "FAILED", false, null, null, attemptId, "ORDER_CREATE_UPSTREAM_ERROR", "响应缺少 orderId", Map.of("decisionId", decisionId, "code", code));
                            if (firstFail == null) { firstFail = "ORDER_CREATE_UPSTREAM_ERROR"; firstMsg = "响应缺少 orderId"; }
                        }
                    } else {
                        repo.saveAction(runId, "ORDER_CREATE", "ORDER_CREATE", subject, "SKIPPED", false, null, null, attemptId, "ORDER_CREATE_REJECTED", str(resp.get("errorInfo")), Map.of("decisionId", decisionId, "code", code));
                        rejected++;
                    }
                } catch (Exception e) {
                    Map<String,Object> again = findBuyOrder(decisionId, code);
                    if (again != null) {
                        repo.saveAction(runId, "ORDER_CREATE", "ORDER_CREATE", subject, "SUCCESS", true, "ORDER", str(again.get("orderId")), attemptId, null, null, Map.of("decisionId", decisionId, "code", code, "orderId", again.get("orderId"), "adopted", true, "formalGate", true));
                        adopted++; decisionsWithOrders.add(decisionId);
                    } else {
                        repo.saveAction(runId, "ORDER_CREATE", "ORDER_CREATE", subject, "FAILED", false, null, null, attemptId, "ORDER_CREATE_UPSTREAM_ERROR", safeMessage(e), Map.of("decisionId", decisionId, "code", code));
                        if (firstFail == null) { firstFail = "ORDER_CREATE_UPSTREAM_ERROR"; firstMsg = safeMessage(e); }
                    }
                }
            }
        }
        Map<String,Object> m = new LinkedHashMap<>(); m.put("createdCount", created); m.put("adoptedCount", adopted); m.put("rejectedCount", rejected); m.put("skippedCount", skipped); m.put("stopBlockedCount", stopBlocked); m.put("pendingConfirmation", repo.countPendingDraft(runId)); m.put("decisionsWithOrders", new ArrayList<>(decisionsWithOrders)); m.put("actionSummary", repo.actionSummary(runId));
        return firstFail == null ? StageOutcome.success(m) : StageOutcome.failed(firstFail, firstMsg, m);
    }
    private Map<String,Object> findBuyOrder(String decisionId, String code) {
        for (Map<String,Object> o : repo.listOrders(decisionId)) if (code.equals(str(o.get("code"))) && "BUY".equals(str(o.get("side")))) return o;
        return null;
    }
    private String laneKeyOfDecision(Map<String,Object> run, String decisionId) {
        for (Map<String,Object> a : repo.listActions(str(run.get("dailyRunId")), "DECISION_CREATE", "DECISION_CREATE")) if (decisionId.equals(str(a.get("targetId")))) return str(a.get("subjectKey"));
        return null;
    }

    // ================= 4.9 EVALUATION =================
    private StageOutcome evaluation(Map<String,Object> run, String attemptId, int attempt, LocalDateTime now) {
        String runId = str(run.get("dailyRunId")); LocalDate T = repo.ldOf(run.get("tradeDate"));
        List<String> experiments = repo.listEvaluationExperiments(T);
        List<Map<String,Object>> reports = new ArrayList<>(); List<String> stopped = new ArrayList<>();
        int reportCount=0, reusedCount=0, failedCount=0; String firstFail=null, firstMsg=null;
        for (String expId : experiments) {
            Map<String,Object> old = repo.findAction(runId, "EVALUATION", "EVALUATION", expId);
            if (old != null && ("SUCCESS".equals(old.get("status")) || "SKIPPED".equals(old.get("status")))) continue;
            String requestId = "a3-" + T + "-" + A3Canonical.sha256Text(runId + "|" + attemptId + "|" + expId).substring(0, 16);
            Map<String,Object> body = new LinkedHashMap<>(); body.put("experimentId", expId); body.put("asOfDate", T.toString()); body.put("requestId", requestId);
            try {
                Map<String,Object> res = evaluationService.generate(body, A3Constants.SYSTEM_DAILY);
                Map<String,Object> resp = res;
                if (resp.get("reportId") == null && resp.get("report") instanceof Map<?,?> rm) resp = repo.map(rm);
                String reportId = str(resp.get("reportId")); if (reportId == null) throw ResearchSupport.bad("EVALUATION_BAD_RESPONSE", "缺少 reportId");
                String reportHash = str(resp.get("reportHash"));
                Map<String,Object> stopping = repo.map(resp.get("stopping")); boolean fired = boolVal(stopping.get("fired"), false);
                Map<String,Object> counts = repo.map(resp.get("counts"));
                Map<String,Object> detail = new LinkedHashMap<>();
                detail.put("experimentId", expId); detail.put("reportId", reportId); detail.put("reportHash", reportHash);
                detail.put("conclusionLevel", resp.get("conclusionLevel")); detail.put("sampleStatus", resp.get("sampleStatus"));
                detail.put("verdict", resp.get("verdict")); detail.put("verdictReason", resp.get("verdictReason"));
                detail.put("stoppingFired", fired); detail.put("stoppingTriggered", stopping.get("triggered"));
                detail.put("sampleCount", counts.get("sampleCount")); detail.put("formalSampleCount", counts.get("formalSampleCount")); detail.put("reviewedCount", counts.get("reviewedCount"));
                detail.put("reused", boolVal(resp.get("reused"), false)); detail.put("requestId", requestId);
                repo.saveAction(runId, "EVALUATION", "EVALUATION", expId, "SUCCESS", false, "EVALUATION_REPORT", reportId, attemptId, null, null, detail);
                Map<String,Object> r = new LinkedHashMap<>(); r.put("experimentId", expId); r.put("reportId", reportId); r.put("reportHash", reportHash);
                r.put("conclusionLevel", resp.get("conclusionLevel")); r.put("sampleStatus", resp.get("sampleStatus")); r.put("verdict", resp.get("verdict"));
                r.put("stoppingFired", fired); r.put("reused", boolVal(resp.get("reused"), false)); reports.add(r);
                reportCount++; if (boolVal(resp.get("reused"), false)) reusedCount++;
                if (fired) { repo.insertStopIgnore(expId, now, reportId, reportHash, stopping.get("triggered")); stopped.add(expId); }
            } catch (Exception e) {
                failedCount++; String code = stableError(e);
                if (!(e instanceof BizException)) code = "EVALUATION_UPSTREAM_ERROR";
                repo.saveAction(runId, "EVALUATION", "EVALUATION", expId, "FAILED", false, null, null, attemptId, code, safeMessage(e), Map.of("experimentId", expId, "requestId", requestId));
                if (firstFail == null) { firstFail = code; firstMsg = safeMessage(e); }
            }
        }
        Map<String,Object> m = new LinkedHashMap<>(); m.put("experimentCount", experiments.size()); m.put("reportCount", reportCount); m.put("reusedCount", reusedCount); m.put("failedCount", failedCount); m.put("reports", reports); m.put("stoppedExperiments", stopped);
        return firstFail == null ? StageOutcome.success(m) : StageOutcome.failed(firstFail, firstMsg, m);
    }

    // ================= 4.10 ANCHOR =================
    private StageOutcome anchor(Map<String,Object> run) {
        if (!A3Constants.MODE_NORMAL.equals(str(run.get("runMode")))) return StageOutcome.failed("ANCHOR_NOT_SUPPORTED", "BACKFILL 不锚定");
        Map<String,Object> before = entryClient.verifyChain();
        int uv = intVal(before.get("unanchoredVouchers"), 0), ua = intVal(before.get("unanchoredAuditEvents"), 0);
        List<Map<String,Object>> anchors = new ArrayList<>();
        Map<String,Object> after = before; boolean noop = uv + ua == 0;
        if (!noop) {
            for (int i = 0; i < 5 && uv + ua > 0; i++) {
                Map<String,Object> ar = entryClient.anchor(Map.of("includeAudit", true, "limit", 2000));
                Map<String,Object> a = new LinkedHashMap<>(); a.put("blockHeight", ar.get("blockHeight")); a.put("recordCount", ar.get("recordCount")); anchors.add(a);
                after = entryClient.verifyChain(); uv = intVal(after.get("unanchoredVouchers"), 0); ua = intVal(after.get("unanchoredAuditEvents"), 0);
            }
        }
        Map<String,Object> m = new LinkedHashMap<>(); m.put("verifyBefore", subsetVerify(before)); m.put("anchors", anchors); m.put("verifyAfter", subsetVerify(after)); m.put("noop", noop);
        if (uv + ua > 0) return StageOutcome.failed("ANCHOR_BACKLOG_UNRESOLVED", "锚定后仍有未存证项", m);
        try { Map<String,Object> rec = entryClient.reconcileChain(); m.put("reconcile", rec); }
        catch (Exception e) { return StageOutcome.failed("CHAIN_RECONCILE_FAILED", safeMessage(e), m); }
        return StageOutcome.success(m);
    }
    private static Map<String,Object> subsetVerify(Map<String,Object> v) {
        Map<String,Object> x = new LinkedHashMap<>();
        for (String k : List.of("valid","chainValid","unanchoredVouchers","unanchoredAuditEvents","mismatchedVouchers","mismatchedAudit","mismatchedPeriods")) x.put(k, v == null ? null : v.get(k));
        return x;
    }

    // ================= 4.11 CHAIN_VERIFY =================
    private StageOutcome chainVerify(Map<String,Object> run, LocalDateTime now) {
        Map<String,Object> result = replayService.buildAndVerify(run, str(run.get("triggeredBy")) == null ? A3Constants.SYSTEM_DAILY : str(run.get("triggeredBy")));
        Map<String,Object> m = new LinkedHashMap<>();
        for (String k : List.of("replayId","manifestHash","valid","issueCount","issueCountByCode","counts")) m.put(k, result.get(k));
        boolean valid = boolVal(result.get("valid"), false);
        return valid ? StageOutcome.success(m) : StageOutcome.failed("CHAIN_VERIFY_INVALID", "全链回放校验失败 issueCount=" + m.get("issueCount"), m);
    }
}
