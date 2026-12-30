package com.hakira.ledger.quant.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.common.util.IdGeneratorUtil;
import com.hakira.ledger.quant.alert.support.AlertTime;
import com.hakira.ledger.quant.decision.*;
import com.hakira.ledger.quant.dto.DecisionMemoRequest;
import com.hakira.ledger.quant.dto.DecisionReviewAuditRequest;
import com.hakira.ledger.quant.dto.QuantDecisionCreateRequest;
import com.hakira.ledger.quant.dto.QuantDecisionManualCreateRequest;
import com.hakira.ledger.quant.dto.QuantDecisionReviewRequest;
import com.hakira.ledger.quant.dto.DecisionCancelRequest;
import com.hakira.ledger.quant.feedback.FeedbackDecisionSnapshotService;
import com.hakira.ledger.quant.mapper.QuantDecisionMapper;
import com.hakira.ledger.quant.mapper.QuantMetricMapper;
import com.hakira.ledger.quant.mapper.QuantRuleMapper;
import com.hakira.ledger.quant.research.r2.service.ExperimentGuard;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE3-06 A2 量化决策闭环：RULE/MANUAL 创建、说明书、确认/取消、precheck、review、审核、360、attention。 */
@Service
@Slf4j
@RequiredArgsConstructor
public class QuantDecisionService {

    private final QuantDecisionMapper decisionMapper;
    private final QuantRuleMapper ruleMapper;
    private final QuantMetricService metricService;
    private final QuantMetricMapper metricMapper;
    private final ObjectMapper objectMapper;
    private final Clock clock;
    private final DecisionSnapshotBuilder snapshotBuilder;
    private final DecisionMemoService memoService;
    private final DecisionPrecheckService precheckService;
    private final DecisionReviewService reviewService;
    private final DecisionReviewAuditService reviewAuditService;
    private final Decision360Service decision360Service;
    private final DecisionAttentionService decisionAttentionService;
    private final ExperimentGuard experimentGuard;
    private final FeedbackDecisionSnapshotService feedbackDecisionSnapshotService;

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> page(String accountId, String dateStr, String status, String sourceStr, Integer page, Integer size) {
        int p = page == null || page < 1 ? 1 : page;
        int s = size == null ? 20 : Math.max(1, Math.min(100, size));
        String acc = accountId == null || accountId.isBlank() ? null : accountId.trim();
        LocalDate date = dateStr == null || dateStr.isBlank() ? null : LocalDate.parse(dateStr.trim());
        String st = status == null || status.isBlank() ? null : status.trim();
        String src = sourceStr == null || sourceStr.isBlank() ? null : sourceStr.trim();
        long total = decisionMapper.countDecisionsFiltered(acc, date, st, src);
        List<Map<String, Object>> rows = decisionMapper.listDecisionsPage(acc, date, st, src, s, (p - 1) * s);
        for (Map<String,Object> x : rows) x.put("decisionType", "BUY");
        Map<String, Object> out = new LinkedHashMap<>(); out.put("items", rows); out.put("page", p); out.put("size", s); out.put("total", total);
        out.put("totalPages", (total + s - 1) / s); return out;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> create(QuantDecisionCreateRequest req, String operator) {
        if (req == null || req.getRunId() == null || req.getRunId().isBlank()) throw new BizException(BizErrorCode.BIZ_ERROR, "runId 不能为空");
        String op = DecisionSupport.requireOperator(operator);
        Map<String, Object> run = ruleMapper.selectRun(req.getRunId().trim());
        if (run == null) throw new BizException(BizErrorCode.BIZ_ERROR, "策略运行不存在: " + req.getRunId());
        String accountId = req.getAccountId() == null ? "" : req.getAccountId().trim();
        if (accountId.isEmpty() || decisionMapper.countAccount(accountId) == 0) throw new BizException(BizErrorCode.BIZ_ERROR, "账户不存在: " + req.getAccountId());
        BigDecimal budget = req.getTotalBudget();
        if (budget == null || budget.signum() <= 0) throw new BizException(BizErrorCode.BIZ_ERROR, "totalBudget 必须 > 0");
        int maxItems = req.getMaxItems() == null ? 10 : req.getMaxItems();
        if (maxItems < 1 || maxItems > 100) throw new BizException(BizErrorCode.BIZ_ERROR, "maxItems 需在 1-100");
        if (req.getExperimentId() != null && req.getExperimentId().trim().length() > 40) throw new BizException(BizErrorCode.BIZ_ERROR, "experimentId 不能超过 40 字");
        if (req.getNote() != null && req.getNote().length() > 1000) throw new BizException(BizErrorCode.BIZ_ERROR, "note 不能超过 1000 字");
        LocalDate decisionDate = dateOf(run.get("tradeDate"));
        Integer calOpen = decisionMapper.selectCalendarIsOpen(decisionDate);
        if (calOpen == null || calOpen != 1) throw new BizException(BizErrorCode.BIZ_ERROR, "decisionDate 不是交易日: " + decisionDate);
        experimentGuard.check(trim(req.getExperimentId()), decisionDate);
        boolean bf = Boolean.TRUE.equals(req.getBackfill());
        String bfr = trim(req.getBackfillReason());
        if (bf) { if (bfr == null) throw new BizException(BizErrorCode.BIZ_ERROR, "历史 run 需 backfill=true 并填写 backfillReason"); if (bfr.length() > 500) throw new BizException(BizErrorCode.BIZ_ERROR, "backfillReason 不能超过 500 字"); }
        else if (!decisionDate.equals(LocalDate.now(clock))) throw new BizException(BizErrorCode.BIZ_ERROR, "非回溯的 RULE 决策要求 run.tradeDate 为今天: " + LocalDate.now(clock));
        LocalDateTime ruleCutoff = LocalDateTime.of(decisionDate, LocalTime.of(15, 0));
        if (ruleCutoff.isAfter(LocalDateTime.now(clock))) throw new BizException(BizErrorCode.BIZ_ERROR, "数据截止不得晚于当前时间");

        List<Map<String, Object>> allResults = ruleMapper.listResults(String.valueOf(run.get("runId")));
        List<Map<String, Object>> picked = new ArrayList<>();
        for (Map<String, Object> r : allResults) {
            if (flag(r.get("triggered")) == 1) picked.add(r);
            if (picked.size() >= maxItems) break;
        }
        if (picked.isEmpty()) throw new BizException(BizErrorCode.BIZ_ERROR, "该 run 没有 triggered=1 的结果，无法生成决策");
        List<String> codes = new ArrayList<>(); for (Map<String, Object> r : picked) codes.add(String.valueOf(r.get("code")));
        Map<String, BigDecimal> closeByCode = new LinkedHashMap<>();
        for (Map<String, Object> r : decisionMapper.selectCloses(decisionDate, codes)) closeByCode.put(String.valueOf(r.get("code")), dec(r.get("close")));
        String decisionId = "QD-" + IdGeneratorUtil.getId();
        BigDecimal perWeight = new BigDecimal("0.95").divide(BigDecimal.valueOf(picked.size()), 4, RoundingMode.HALF_UP);
        if (perWeight.compareTo(new BigDecimal("0.10")) > 0) perWeight = new BigDecimal("0.10");
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("decisionId", decisionId); d.put("accountId", accountId); d.put("source", "RULE");
        d.put("decisionDate", decisionDate); d.put("dataCutoff", ruleCutoff);
        d.put("ruleId", run.get("ruleId")); d.put("ruleVersion", run.get("ruleVersion")); d.put("runId", run.get("runId"));
        d.put("experimentId", trim(req.getExperimentId()));
        d.put("totalBudget", budget.setScale(2, RoundingMode.HALF_UP)); d.put("maxItems", maxItems);
        d.put("exitPolicyJson", json(req.getExitPolicy() == null ? defaultExitPolicy() : req.getExitPolicy()));
        d.put("status", "DRAFT"); d.put("note", req.getNote()); d.put("createdBy", op);
        d.put("backfill", bf ? 1 : 0); d.put("backfillReason", bf ? bfr : null);
        decisionMapper.insertDecision(d);

        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : picked) {
            String code = String.valueOf(r.get("code"));
            BigDecimal ref = closeByCode.get(code);
            if (ref == null) throw new BizException(BizErrorCode.BIZ_ERROR, "缺少参考价（" + code + " " + decisionDate + " 无收盘价）");
            BigDecimal targetAmount = budget.multiply(perWeight).setScale(2, RoundingMode.HALF_UP);
            int lot = 100;
            int qty = targetAmount.divide(ref.multiply(BigDecimal.valueOf(lot)), 0, RoundingMode.DOWN).intValue() * lot;
            Map<String, Object> it = new LinkedHashMap<>();
            it.put("decisionId", decisionId); it.put("code", code); it.put("name", r.get("name"));
            it.put("rankNo", r.get("rankNo")); it.put("score", r.get("score")); it.put("triggered", 1);
            it.put("targetWeight", perWeight); it.put("plannedQty", qty); it.put("referencePrice", ref);
            it.put("estimatedAmount", ref.multiply(BigDecimal.valueOf(qty)).setScale(2, RoundingMode.HALF_UP));
            decisionMapper.insertItem(it); items.add(it);
        }

        String ruleId = str(run.get("ruleId"));
        Map<String, Object> rule = ruleId == null ? null : ruleMapper.selectRule(ruleId);
        List<Map<String, Object>> ruleItems = ruleId == null ? new ArrayList<>() : ruleMapper.listItems(ruleId);
        Map<String, Object> snap = snapshotBuilder.buildRule(decisionId, d, items, run, allResults, rule, ruleItems, metricMapper.listMetrics(), op, bf ? "BACKFILL" : "CREATE");
        decisionMapper.insertSnapshot(snap);
        feedbackDecisionSnapshotService.ensureForDecision(decisionId, accountId, ruleId,
                run.get("ruleVersion") instanceof Number ? ((Number) run.get("ruleVersion")).intValue() : null,
                decisionDate, op);
        auditCreated(decisionId, "RULE", accountId, decisionDate, budget, items.size(), ruleId, run.get("runId"), bf, snap.get("snapshotHash"), op);
        log.info("量化决策卡已创建: {} source=RULE run={} account={} items={}", decisionId, req.getRunId(), accountId, picked.size());
        return detail(decisionId);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> manualCreate(QuantDecisionManualCreateRequest req, String operator) {
        String op = DecisionSupport.requireOperator(operator);
        if (req == null) throw new BizException(BizErrorCode.BIZ_ERROR, "请求不能为空");
        String accountId = trim(req.getAccountId());
        if (accountId == null || decisionMapper.countAccount(accountId) == 0) throw new BizException(BizErrorCode.BIZ_ERROR, "账户不存在: " + req.getAccountId());
        if (req.getDecisionDate() == null) throw new BizException(BizErrorCode.BIZ_ERROR, "decisionDate 必填");
        LocalDate decisionDate;
        try { decisionDate = LocalDate.parse(req.getDecisionDate().trim()); } catch (Exception e) { throw new BizException(BizErrorCode.BIZ_ERROR, "decisionDate 格式应为 yyyy-MM-dd"); }
        Integer calOpen = decisionMapper.selectCalendarIsOpen(decisionDate);
        if (calOpen == null || calOpen != 1) throw new BizException(BizErrorCode.BIZ_ERROR, "decisionDate 不是交易日: " + decisionDate);
        experimentGuard.check(trim(req.getExperimentId()), decisionDate);
        boolean bf = Boolean.TRUE.equals(req.getBackfill());
        String bfr = trim(req.getBackfillReason());
        if (bf) { if (bfr == null) throw new BizException(BizErrorCode.BIZ_ERROR, "历史日期需 backfill=true 并填写 backfillReason"); if (bfr.length() > 500) throw new BizException(BizErrorCode.BIZ_ERROR, "backfillReason 不能超过 500 字"); }
        else if (!decisionDate.equals(LocalDate.now(clock))) throw new BizException(BizErrorCode.BIZ_ERROR, "非回溯的手工决策 decisionDate 必须为今天: " + LocalDate.now(clock));
        LocalDateTime cutoff = req.getDataCutoff() == null || req.getDataCutoff().isBlank() ? decisionDate.atTime(15, 0) : AlertTime.parse(req.getDataCutoff());
        if (cutoff.isBefore(decisionDate.atTime(15, 0))) throw new BizException(BizErrorCode.BIZ_ERROR, "数据截止不得早于决策日 15:00");
        if (cutoff.isAfter(LocalDateTime.now(clock))) throw new BizException(BizErrorCode.BIZ_ERROR, "数据截止不得晚于当前时间");
        BigDecimal budget = req.getTotalBudget(); if (budget == null || budget.signum() <= 0) throw new BizException(BizErrorCode.BIZ_ERROR, "totalBudget 必须 > 0");
        if (req.getExperimentId() != null && req.getExperimentId().trim().length() > 40) throw new BizException(BizErrorCode.BIZ_ERROR, "experimentId 不能超过 40 字");
        if (req.getNote() != null && req.getNote().length() > 1000) throw new BizException(BizErrorCode.BIZ_ERROR, "note 不能超过 1000 字");
        if (req.getItems() == null || req.getItems().isEmpty() || req.getItems().size() > 100) throw new BizException(BizErrorCode.BIZ_ERROR, "items 需 1..100 个标的");
        LinkedHashSet<String> codes = new LinkedHashSet<>();
        for (QuantDecisionManualCreateRequest.Item it : req.getItems()) {
            String code = it == null ? null : trim(it.getCode());
            if (code == null) throw new BizException(BizErrorCode.BIZ_ERROR, "items.code 不能为空");
            if (!codes.add(code)) throw new BizException(BizErrorCode.BIZ_ERROR, "items.code 重复: " + code);
        }
        Map<String, BigDecimal> closeByCode = new LinkedHashMap<>();
        for (Map<String, Object> r : decisionMapper.selectCloses(decisionDate, new ArrayList<>(codes))) closeByCode.put(String.valueOf(r.get("code")), dec(r.get("close")));
        List<Map<String, Object>> items = new ArrayList<>(); BigDecimal sumAmount = BigDecimal.ZERO;
        int rank = 1;
        for (QuantDecisionManualCreateRequest.Item item : req.getItems()) {
            String code = item.getCode().trim();
            Map<String, Object> inst = decisionMapper.selectInstrument(code);
            if (inst == null) throw new BizException(BizErrorCode.BIZ_ERROR, "标的不存在: " + code);
            BigDecimal ref = closeByCode.get(code);
            if (ref == null) throw new BizException(BizErrorCode.BIZ_ERROR, "决策日无收盘价: " + code + " @" + decisionDate);
            int lot = inst.get("lotSize") == null ? 100 : ((Number) inst.get("lotSize")).intValue();
            boolean hasQty = item.getPlannedQty() != null, hasWeight = item.getTargetWeight() != null;
            if (hasQty == hasWeight) throw new BizException(BizErrorCode.BIZ_ERROR, "plannedQty 与 targetWeight 只能二选一: " + code);
            int qty; BigDecimal tw;
            if (hasQty) {
                qty = item.getPlannedQty();
                if (qty <= 0 || qty % lot != 0) throw new BizException(BizErrorCode.BIZ_ERROR, "plannedQty 必须是 " + lot + " 的整数倍且 >0: " + code);
                tw = BigDecimal.valueOf(qty).multiply(ref).divide(budget, 4, RoundingMode.HALF_UP);
            } else {
                tw = item.getTargetWeight().setScale(4, RoundingMode.HALF_UP);
                if (tw.signum() <= 0 || tw.compareTo(BigDecimal.ONE) > 0) throw new BizException(BizErrorCode.BIZ_ERROR, "targetWeight 必须 >0 且 ≤1: " + code);
                BigDecimal targetAmount = budget.multiply(tw).setScale(2, RoundingMode.HALF_UP);
                qty = targetAmount.divide(ref.multiply(BigDecimal.valueOf(lot)), 0, RoundingMode.DOWN).intValue() * lot;
                if (qty == 0) throw new BizException(BizErrorCode.BIZ_ERROR, "预算不足 1 手: " + code);
            }
            BigDecimal estimated = ref.multiply(BigDecimal.valueOf(qty)).setScale(2, RoundingMode.HALF_UP);
            sumAmount = sumAmount.add(estimated);
            Map<String, Object> it = new LinkedHashMap<>();
            it.put("decisionId", null); it.put("code", code); it.put("name", inst.get("name"));
            it.put("rankNo", rank++); it.put("score", null); it.put("triggered", 1);
            it.put("targetWeight", tw); it.put("plannedQty", qty); it.put("referencePrice", ref); it.put("estimatedAmount", estimated);
            items.add(it);
        }
        if (sumAmount.compareTo(budget) > 0) throw new BizException(BizErrorCode.BIZ_ERROR, "计划金额合计 " + sumAmount + " 超过 totalBudget " + budget);
        List<Map<String, Object>> sourceRefs = validateSourceRefs(req.getSourceRefs(), decisionDate, cutoff);

        String decisionId = "QD-" + IdGeneratorUtil.getId();
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("decisionId", decisionId); d.put("accountId", accountId); d.put("source", "MANUAL");
        d.put("decisionDate", decisionDate); d.put("dataCutoff", cutoff);
        d.put("ruleId", null); d.put("ruleVersion", null); d.put("runId", null);
        d.put("experimentId", trim(req.getExperimentId()));
        d.put("totalBudget", budget.setScale(2, RoundingMode.HALF_UP)); d.put("maxItems", null);
        d.put("exitPolicyJson", json(req.getExitPolicy() == null ? defaultExitPolicy() : req.getExitPolicy()));
        d.put("status", "DRAFT"); d.put("note", req.getNote()); d.put("createdBy", op);
        d.put("backfill", bf ? 1 : 0); d.put("backfillReason", bf ? bfr : null);
        decisionMapper.insertDecision(d);
        for (Map<String, Object> it : items) { it.put("decisionId", decisionId); decisionMapper.insertItem(it); }
        if (req.getMemo() != null) decisionMapper.insertMemo(memoService.newMemoRow(decisionId, 1, req.getMemo(), op));
        Map<String, Object> snap = snapshotBuilder.buildManual(decisionId, d, items, sourceRefs, op, bf ? "BACKFILL" : "CREATE");
        decisionMapper.insertSnapshot(snap);
        feedbackDecisionSnapshotService.ensureForDecision(decisionId, accountId, null, null, decisionDate, op);
        auditCreated(decisionId, "MANUAL", accountId, decisionDate, budget, items.size(), null, null, bf, snap.get("snapshotHash"), op);
        log.info("手工决策已创建: {} account={} items={} backfill={}", decisionId, accountId, items.size(), bf);
        return detail(decisionId);
    }

    private List<Map<String, Object>> validateSourceRefs(List<QuantDecisionManualCreateRequest.SourceRef> refs,
                                                         LocalDate decisionDate, LocalDateTime cutoff) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (refs == null) return out;
        if (refs.size() > 20) throw new BizException(BizErrorCode.BIZ_ERROR, "sourceRefs 最多 20 条");
        Set<String> seen = new LinkedHashSet<>();
        LocalDateTime limit = cutoff.isBefore(decisionDate.atTime(23, 59, 59)) ? cutoff : decisionDate.atTime(23, 59, 59);
        for (QuantDecisionManualCreateRequest.SourceRef r : refs) {
            if (r == null) continue;
            String type = DecisionSupport.upperOrNull(r.getType()); String id = trim(r.getId());
            if (type == null || id == null || (!"ANNOUNCEMENT".equals(type) && !"ALERT".equals(type))) throw new BizException(BizErrorCode.BIZ_ERROR, "sourceRefs.type 只支持 ANNOUNCEMENT/ALERT");
            if (!seen.add(type + ":" + id)) continue;
            Map<String, Object> ref = "ANNOUNCEMENT".equals(type) ? decisionMapper.selectAnnouncementRef(id) : decisionMapper.selectAlertRef(id);
            if (ref == null) throw new BizException(BizErrorCode.BIZ_ERROR, "来源引用不存在: " + type + " " + id);
            LocalDateTime captured = toLdt(ref.get("capturedAt"));
            if (captured == null || captured.isAfter(limit)) throw new BizException(BizErrorCode.BIZ_ERROR, "来源在数据截止/决策日之后才可见，不能作为当时依据: " + id);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("type", type); m.put("id", id); m.put("label", ref.get("title"));
            Object occurred = "ANNOUNCEMENT".equals(type) ? ref.get("publishedAt") : ref.get("firstSeenAt");
            m.put("occurredAt", AlertTime.iso(occurred)); m.put("capturedAt", AlertTime.iso(captured));
            if ("ANNOUNCEMENT".equals(type)) { m.put("source", ref.get("source")); m.put("url", ref.get("url")); }
            else { m.put("severity", ref.get("severity")); m.put("ruleCode", ref.get("ruleCode")); m.put("status", ref.get("status")); }
            out.add(m);
        }
        return out;
    }

    private void auditCreated(String decisionId, String source, String accountId, LocalDate date, BigDecimal budget,
                              int itemCount, String ruleId, Object runId, boolean bf, Object snapshotHash, String operator) {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("source", source); a.put("accountId", accountId); a.put("decisionDate", date.toString());
        a.put("totalBudget", budget); a.put("itemCount", itemCount); a.put("ruleId", ruleId); a.put("runId", runId);
        a.put("backfill", bf); a.put("snapshotHash", snapshotHash == null ? null : String.valueOf(snapshotHash).substring(0, Math.min(12, String.valueOf(snapshotHash).length())));
        DecisionSupport.audit(decisionMapper, objectMapper, "DECISION_CREATED", operator, decisionId, a);
    }

    public List<Map<String, Object>> list(String accountId, String dateStr, String status, Integer limit) {
        return list(accountId, dateStr, status, null, limit);
    }

    public List<Map<String, Object>> list(String accountId, String dateStr, String status, String sourceStr, Integer limit) {
        int lim = limit == null ? 20 : Math.min(Math.max(limit, 1), 100);
        String acc = trim(accountId);
        LocalDate date = null;
        if (dateStr != null && !dateStr.isBlank()) { try { date = LocalDate.parse(dateStr.trim()); } catch (Exception e) { throw new BizException(BizErrorCode.BIZ_ERROR, "date 格式应为 yyyy-MM-dd"); } }
        String st = upperOrNull(status); String src = upperOrNull(sourceStr);
        if (src != null && !"RULE".equals(src) && !"MANUAL".equals(src)) throw new BizException(BizErrorCode.BIZ_ERROR, "source 只支持 RULE/MANUAL");
        return decisionMapper.listDecisions(acc, date, st, src, lim);
    }

    public Map<String, Object> detail(String decisionId) {
        Map<String, Object> d = decisionMapper.selectDecision(decisionId);
        if (d == null) throw new BizException(BizErrorCode.BIZ_ERROR, "量化决策不存在: " + decisionId);
        d.put("exitPolicy", parseJson(str(d.get("exitPolicyJson"))));
        d.put("backfill", DecisionSupport.flag(d.get("backfill")));
        List<Map<String, Object>> items = decisionMapper.listItems(decisionId);
        Map<String, Object> review = DecisionSupport.reviewView(objectMapper, decisionMapper.selectReview(decisionId));
        Map<String, Object> memo = memoService.view(decisionMapper.selectLatestMemo(decisionId));
        Map<String, Object> precheck = precheckService.precheck(decisionId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("decision", d); out.put("items", items); out.put("review", review);
        out.put("memo", memo); out.put("reviewPrecheck", precheck);
        out.put("legacy", Boolean.TRUE.equals(precheck.get("legacy")));
        out.put("feedbackUse", feedbackDecisionSnapshotService.view(decisionId));
        return out;
    }

    public Map<String, Object> precheck(String decisionId) { return precheckService.precheck(decisionId); }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> confirm(String decisionId, String operator) {
        String op = DecisionSupport.requireOperator(operator);
        Map<String, Object> d = decisionMapper.selectDecisionForUpdate(decisionId);
        if (d == null) throw new BizException(BizErrorCode.BIZ_ERROR, "量化决策不存在: " + decisionId);
        if (!"DRAFT".equals(String.valueOf(d.get("status")))) throw new BizException(BizErrorCode.BIZ_ERROR, "当前状态 " + d.get("status") + " 不能确认（仅 DRAFT）");
        boolean manual = "MANUAL".equals(String.valueOf(d.get("source")));
        Map<String, Object> memo = decisionMapper.selectLatestMemo(decisionId);
        if (manual) {
            List<String> missing = memoService.minimumMissing(memoService.contentOf(memo));
            if (missing.isEmpty() && memo == null) missing = List.of("question", "thesis", "evidence", "invalidation");
            if (!missing.isEmpty()) throw new BizException(BizErrorCode.BIZ_ERROR, "决策说明书不完整：" + String.join("、", missing));
        }
        Map<String, Object> snap = decisionMapper.selectSnapshot(decisionId);
        LocalDateTime now = LocalDateTime.now(clock);
        if (snap == null) {
            if (manual) throw new BizException(BizErrorCode.BIZ_ERROR, "缺少输入快照，无法确认");
            String runId = str(d.get("runId"));
            if (runId == null) throw new BizException(BizErrorCode.BIZ_ERROR, "缺少输入快照（且无 run 可重建）");
            Map<String, Object> run = ruleMapper.selectRun(runId);
            if (run == null) throw new BizException(BizErrorCode.BIZ_ERROR, "策略运行不存在，无法补建快照: " + runId);
            List<Map<String, Object>> items = decisionMapper.listItems(decisionId);
            String ruleId = str(run.get("ruleId"));
            Map<String, Object> rule = ruleId == null ? null : ruleMapper.selectRule(ruleId);
            List<Map<String, Object>> ruleItems = ruleId == null ? new ArrayList<>() : ruleMapper.listItems(ruleId);
            snap = snapshotBuilder.buildRule(decisionId, d, items, run, ruleMapper.listResults(runId), rule, ruleItems, metricMapper.listMetrics(), op, "LEGACY_CONFIRM");
            decisionMapper.insertSnapshot(snap);
        }
        decisionMapper.freezeSnapshot(decisionId, now);
        if (memo != null) memoService.freezeLatest(decisionId, op, now);
        int n = decisionMapper.confirmDecision(decisionId, op, now);
        if (n != 1) throw new BizException(BizErrorCode.BIZ_ERROR, "确认失败：状态已变化，请刷新");
        Map<String, Object> ad = new LinkedHashMap<>(); ad.put("from", "DRAFT"); ad.put("to", "CONFIRMED"); ad.put("source", d.get("source")); ad.put("snapshotHas", snap != null);
        DecisionSupport.audit(decisionMapper, objectMapper, "DECISION_CONFIRMED", op, decisionId, ad);
        log.info("量化决策确认: {} source={} memoFrozen={}", decisionId, d.get("source"), memo != null);
        return detail(decisionId);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> cancel(String decisionId, DecisionCancelRequest req, String operator) {
        String op = DecisionSupport.requireOperator(operator);
        String reason = req == null ? null : trim(req.getReason());
        if (reason != null && reason.length() > 500) throw new BizException(BizErrorCode.BIZ_ERROR, "reason 不能超过 500 字");
        Map<String, Object> d = decisionMapper.selectDecisionForUpdate(decisionId);
        if (d == null) throw new BizException(BizErrorCode.BIZ_ERROR, "量化决策不存在: " + decisionId);
        String status = String.valueOf(d.get("status"));
        if ("CONFIRMED".equals(status)) {
            if (reason == null) throw new BizException(BizErrorCode.BIZ_ERROR, "CONFIRMED 决策取消必须填写 reason");
            int n = decisionMapper.countLinkedOrders(decisionId);
            if (n > 0) throw new BizException(BizErrorCode.BIZ_ERROR, "已有 " + n + " 条关联委托，不能取消；请新建决策");
            if (decisionMapper.selectReview(decisionId) != null) throw new BizException(BizErrorCode.BIZ_ERROR, "已生成复盘，不能取消");
        } else if (!"DRAFT".equals(status)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "当前状态 " + status + " 不能取消");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        int n = decisionMapper.cancelDecision(decisionId, status, op, reason, now);
        if (n != 1) throw new BizException(BizErrorCode.BIZ_ERROR, "取消失败：状态已变化，请刷新");
        Map<String, Object> ad = new LinkedHashMap<>(); ad.put("from", status); ad.put("to", "CANCELLED"); ad.put("reason", reason);
        DecisionSupport.audit(decisionMapper, objectMapper, "DECISION_CANCELLED", op, decisionId, ad);
        return detail(decisionId);
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> saveMemo(String decisionId, DecisionMemoRequest req, String operator) { return memoService.save(decisionId, req, operator); }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> review(String decisionId, QuantDecisionReviewRequest req, String operator) { return reviewService.review(decisionId, req, operator); }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> reviewAudit(String decisionId, DecisionReviewAuditRequest req, String operator) { return reviewAuditService.audit(decisionId, req, operator); }

    public Map<String, Object> decision360(String decisionId) {
        Map<String, Object> out = decision360Service.build(decisionId);
        out.put("feedbackUse", feedbackDecisionSnapshotService.view(decisionId));
        return out;
    }

    public Map<String, Object> attention(String accountId, Integer limit) { return decisionAttentionService.attention(accountId, limit); }

    /** T+1 预览：只读日线，不落库；按标准股票费率估算（佣金0.025%最低5、印花0.05%卖出、过户0.001%）。 */
    public Map<String, Object> preview(String decisionId, String tradeDateStr) {
        Map<String, Object> d = decisionMapper.selectDecision(decisionId);
        if (d == null) throw new BizException(BizErrorCode.BIZ_ERROR, "量化决策不存在: " + decisionId);
        LocalDate tradeDate = tradeDateStr == null || tradeDateStr.isBlank() ? metricService.resolveDate(null) : metricService.resolveDate(tradeDateStr);
        Map<String, Object> policy = parseMap(str(d.get("exitPolicyJson")));
        double takeProfit = policy.get("takeProfitNetPct") == null ? 0.005 : num(policy.get("takeProfitNetPct"));
        double stopLoss = policy.get("stopLossPct") == null ? 0.03 : num(policy.get("stopLossPct"));
        List<Map<String, Object>> items = decisionMapper.listItems(decisionId);
        List<String> codes = new ArrayList<>();
        for (Map<String, Object> it : items) codes.add(String.valueOf(it.get("code")));
        Map<String, Map<String, Object>> barByCode = new LinkedHashMap<>();
        for (Map<String, Object> b : decisionMapper.selectBars(codes, tradeDate, tradeDate)) barByCode.put(String.valueOf(b.get("code")), b);

        List<Map<String, Object>> outItems = new ArrayList<>();
        double sumW = 0, sumGap = 0, sumOpen = 0, sumClose = 0; int nGap = 0, nOpen = 0, nClose = 0;
        boolean haveAllBars = true;
        for (Map<String, Object> it : items) {
            String code = String.valueOf(it.get("code"));
            BigDecimal ref = dec(it.get("referencePrice"));
            int qty = it.get("plannedQty") == null ? 0 : ((Number) it.get("plannedQty")).intValue();
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("code", code); o.put("name", it.get("name")); o.put("plannedQty", qty); o.put("referencePrice", ref);
            Map<String, Object> b = barByCode.get(code);
            if (b == null || ref == null) {
                haveAllBars = false;
                o.put("available", false); o.put("message", "该交易日无行情（停牌/数据未到?）");
                outItems.add(o); continue;
            }
            o.put("available", true);
            double open = num(b.get("open")), high = num(b.get("high")), low = num(b.get("low")), close = num(b.get("close"));
            double openGap = open / ref.doubleValue() - 1;
            o.put("open", open); o.put("high", high); o.put("low", low); o.put("close", close); o.put("openGapPct", round6(openGap));
            Double netOpen = qty > 0 ? estNetReturn(qty, ref.doubleValue(), open) : null;
            Double netClose = qty > 0 ? estNetReturn(qty, ref.doubleValue(), close) : null;
            Double netHigh = qty > 0 ? estNetReturn(qty, ref.doubleValue(), high) : null;
            o.put("hypoNetReturnOpen", netOpen == null ? null : round6(netOpen));
            o.put("hypoNetReturnClose", netClose == null ? null : round6(netClose));
            o.put("openStopTriggered", openGap <= -stopLoss);
            o.put("intradayStopTouched", low <= ref.doubleValue() * (1 - stopLoss));
            o.put("takeProfitTouched", netHigh != null && netHigh >= takeProfit);
            outItems.add(o);
            sumW += qty > 0 ? qty * ref.doubleValue() : 0; sumGap += openGap * (qty > 0 ? qty * ref.doubleValue() : 0); nGap++;
            if (netOpen != null) { sumOpen += netOpen * qty * ref.doubleValue(); nOpen++; }
            if (netClose != null) { sumClose += netClose * qty * ref.doubleValue(); nClose++; }
        }
        int stopOpenCount = 0, stopIntradayCount = 0, takeProfitCount = 0;
        for (Map<String, Object> o : outItems) {
            if (Boolean.TRUE.equals(o.get("openStopTriggered"))) stopOpenCount++;
            if (Boolean.TRUE.equals(o.get("intradayStopTouched"))) stopIntradayCount++;
            if (Boolean.TRUE.equals(o.get("takeProfitTouched"))) takeProfitCount++;
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("openGapPct", nGap > 0 && sumW > 0 ? round6(sumGap / sumW) : null);
        summary.put("avgHypoNetReturnOpen", nOpen > 0 && sumW > 0 ? round6(sumOpen / sumW) : null);
        summary.put("avgHypoNetReturnClose", nClose > 0 && sumW > 0 ? round6(sumClose / sumW) : null);
        summary.put("openStopCount", stopOpenCount); summary.put("intradayStopCount", stopIntradayCount); summary.put("takeProfitCount", takeProfitCount);
        summary.put("allBarsAvailable", haveAllBars);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("decisionId", decisionId); out.put("tradeDate", tradeDate.toString()); out.put("exitPolicy", policy);
        out.put("items", outItems); out.put("summary", summary);
        out.put("feeModel", "预览估算：佣金 0.025% 最低5元；印花税 0.05%（卖出）；过户费 0.001%；实际以 trade_fill 为准");
        return out;
    }

    public Map<String, Object> stats(String accountId, String fromStr, String toStr) {
        LocalDate from = parseDateOrNull(fromStr, "from"); LocalDate to = parseDateOrNull(toStr, "to");
        String acc = accountId == null || accountId.isBlank() ? null : accountId.trim();
        long decisions = decisionMapper.countDecisions(acc, from, to);
        List<Map<String, Object>> rows = decisionMapper.listReviewSeries(acc, from, to);
        int reviewed = rows.size(), wins = 0;
        double sumNet = 0, sumFees = 0, sumReturn = 0, sumExcess = 0, grossProfit = 0, grossLoss = 0;
        int nReturn = 0, nExcess = 0;
        double equity = 1.0, peak = 1.0, maxDd = 0;
        for (Map<String, Object> r : rows) {
            double net = num(r.get("netPnl")); sumNet += net; sumFees += num(r.get("fees"));
            if (flag(r.get("win")) == 1) wins++;
            if (net > 0) grossProfit += net; else if (net < 0) grossLoss += -net;
            if (r.get("netReturn") != null) { double nr = num(r.get("netReturn")); sumReturn += nr; nReturn++; equity *= (1 + nr); peak = Math.max(peak, equity); maxDd = Math.min(maxDd, equity / peak - 1); }
            if (r.get("excessReturn") != null) { sumExcess += num(r.get("excessReturn")); nExcess++; }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("decisions", decisions); m.put("reviewed", reviewed); m.put("unreviewed", decisions - reviewed);
        m.put("wins", wins); m.put("winRate", reviewed == 0 ? null : round6((double) wins / reviewed));
        m.put("cumulativeNetPnl", round2(sumNet)); m.put("cumulativeFees", round2(sumFees));
        m.put("avgNetReturn", nReturn == 0 ? null : round6(sumReturn / nReturn));
        m.put("avgExcessReturn", nExcess == 0 ? null : round6(sumExcess / nExcess));
        m.put("profitFactor", grossLoss == 0 ? null : round4(grossProfit / grossLoss));
        m.put("maxDrawdownPct", reviewed == 0 ? null : round6(maxDd));
        m.put("note", "maxDrawdownPct 基于 review 顺序的 netReturn 复合净值；样本少仅为 exploratory");
        return m;
    }

    private Map<String, Object> defaultExitPolicy() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("takeProfitNetPct", 0.005); p.put("stopLossPct", 0.03);
        p.put("stopRule", "T+1_OPEN_GAP_OR_INTRADAY"); p.put("timeExit", "T+1_CLOSE");
        return p;
    }

    private Double estNetReturn(int qty, double buy, double sell) {
        double b = qty * buy, s = qty * sell;
        double bf = Math.max(5, b * 0.00025) + b * 0.00001;
        double sf = Math.max(5, s * 0.00025) + s * 0.0005 + s * 0.00001;
        return (s - b - bf - sf) / (b + bf);
    }
    private int flag(Object o) { if (o instanceof Boolean) return ((Boolean) o) ? 1 : 0; if (o instanceof Number) return ((Number) o).intValue(); return 0; }
    private double num(Object o) { return o == null ? 0 : ((Number) o).doubleValue(); }
    private BigDecimal dec(Object o) { if (o == null) return null; if (o instanceof BigDecimal) return (BigDecimal) o; return new BigDecimal(String.valueOf(o)); }
    private String str(Object o) { return o == null ? null : String.valueOf(o); }
    private LocalDate dateOf(Object o) {
        if (o == null) throw new BizException(BizErrorCode.BIZ_ERROR, "缺少日期");
        String s = String.valueOf(o).substring(0, Math.min(10, String.valueOf(o).length()));
        try { return LocalDate.parse(s); } catch (Exception e) { throw new BizException(BizErrorCode.BIZ_ERROR, "日期格式错误: " + o); }
    }
    private LocalDate parseDateOrNull(String s, String label) {
        if (s == null || s.isBlank()) return null;
        try { return LocalDate.parse(s.trim()); } catch (Exception e) { throw new BizException(BizErrorCode.BIZ_ERROR, label + " 日期格式应为 yyyy-MM-dd"); }
    }
    private double round6(double v) { return BigDecimal.valueOf(v).setScale(6, RoundingMode.HALF_UP).doubleValue(); }
    private double round4(double v) { return BigDecimal.valueOf(v).setScale(4, RoundingMode.HALF_UP).doubleValue(); }
    private double round2(double v) { return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP).doubleValue(); }
    private String json(Object o) { try { return objectMapper.writeValueAsString(o); } catch (Exception e) { return "{}"; } }
    private Object parseJson(String s) { try { return objectMapper.readValue(s, Object.class); } catch (Exception e) { return null; } }
    @SuppressWarnings("unchecked") private Map<String, Object> parseMap(String s) { Object o = parseJson(s); return o instanceof Map ? (Map<String, Object>) o : new LinkedHashMap<>(); }
    private String trim(String s) { return s == null || s.isBlank() ? null : s.trim(); }
    private String upperOrNull(String s) { return s == null || s.isBlank() ? null : s.trim().toUpperCase(); }
    private LocalDateTime toLdt(Object v) { try { return AlertTime.toLdt(v); } catch (Exception e) { return null; } }
}
