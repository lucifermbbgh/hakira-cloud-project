package com.hakira.ledger.quant.decision;

import com.hakira.ledger.quant.mapper.QuantDecisionMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-06 A2 / FE-6 今日决策台只读卡片（待确认/待执行/闭环异常/待复盘）。 */
@Service
@RequiredArgsConstructor
public class DecisionAttentionService {

    private final QuantDecisionMapper mapper;
    private final DecisionPrecheckService precheckService;
    private final Clock clock;

    @SuppressWarnings("unchecked")
    public Map<String, Object> attention(String accountId, Integer limit) {
        int lim = limit == null ? 50 : Math.min(Math.max(limit, 1), 100);
        String acc = DecisionSupport.trimToNull(accountId);
        List<Map<String, Object>> decisions = mapper.listAttentionDecisions(acc);
        List<Map<String, Object>> cards = new ArrayList<>();
        Map<String, Integer> bucket = new LinkedHashMap<>();
        bucket.put("pendingConfirm", 0); bucket.put("pendingExecution", 0); bucket.put("closureExceptions", 0); bucket.put("readyToReview", 0);
        for (Map<String, Object> d : decisions) {
            String decisionId = String.valueOf(d.get("decisionId"));
            String status = String.valueOf(d.get("status"));
            Map<String, Object> pre = precheckService.precheck(decisionId);
            String type; String severity;
            if ("DRAFT".equals(status)) { type = "DECISION_PENDING_CONFIRM"; severity = "MEDIUM"; bucket.put("pendingConfirm", bucket.get("pendingConfirm") + 1); }
            else if ("READY".equals(String.valueOf(pre.get("state")))) { type = "DECISION_READY_TO_REVIEW"; severity = "MEDIUM"; bucket.put("readyToReview", bucket.get("readyToReview") + 1); }
            else if ("ORDERS_PENDING_EXECUTION".equals(String.valueOf(pre.get("primaryBlocker")))) { type = "DECISION_PENDING_EXECUTION"; severity = "LOW"; bucket.put("pendingExecution", bucket.get("pendingExecution") + 1); }
            else { type = "DECISION_CLOSURE_EXCEPTION"; severity = "HIGH"; bucket.put("closureExceptions", bucket.get("closureExceptions") + 1); }

            Map<String, Object> card = new LinkedHashMap<>();
            String shortCode = type.substring("DECISION_".length());
            card.put("id", "QDC-" + decisionId + "-" + shortCode);
            card.put("type", type); card.put("severity", severity);
            card.put("title", title(type, decisionId, pre));
            card.put("status", status); card.put("state", pre.get("state"));
            Object occurred = d.get("confirmedAt") != null ? d.get("confirmedAt") : d.get("createdAt");
            card.put("occurredAt", occurred == null ? null : com.hakira.ledger.quant.alert.support.AlertTime.iso(occurred));
            card.put("dataAsOf", d.get("dataCutoff") == null ? null : com.hakira.ledger.quant.alert.support.AlertTime.iso(d.get("dataCutoff")));
            Map<String, Object> subj = new LinkedHashMap<>(); subj.put("type", "QUANT_DECISION"); subj.put("id", decisionId);
            card.put("subjectRef", subj); card.put("accountId", d.get("accountId"));
            card.put("decisionDate", String.valueOf(d.get("decisionDate")));
            Map<String, Object> win = pre.get("executionWindow") instanceof Map ? (Map<String, Object>) pre.get("executionWindow") : new LinkedHashMap<>();
            card.put("executionDate", win.get("nextTradingDate"));
            card.put("primaryBlocker", pre.get("primaryBlocker"));
            card.put("nextStep", nextStep(pre));
            card.put("actions", actions(type, pre));
            card.put("priority", priority(type));
            cards.add(card);
        }
        cards.sort((a, b) -> {
            int c = Integer.compare((Integer) a.get("priority"), (Integer) b.get("priority"));
            if (c != 0) return c;
            String da = String.valueOf(a.get("decisionDate")), db = String.valueOf(b.get("decisionDate"));
            return db.compareTo(da);
        });
        if (cards.size() > lim) cards = new ArrayList<>(cards.subList(0, lim));
        for (Map<String, Object> c : cards) c.remove("priority");
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("total", bucket.values().stream().mapToInt(Integer::intValue).sum());
        counts.putAll(bucket);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("generatedAt", DecisionSupport.iso(LocalDateTime.now(clock)));
        out.put("asOf", LocalDate.now(clock).toString()); out.put("counts", counts); out.put("items", cards);
        return out;
    }

    private int priority(String type) {
        if ("DECISION_CLOSURE_EXCEPTION".equals(type)) return 1;
        if ("DECISION_PENDING_CONFIRM".equals(type)) return 2;
        if ("DECISION_READY_TO_REVIEW".equals(type)) return 3;
        return 4;
    }

    private String title(String type, String id, Map<String, Object> pre) {
        if ("DECISION_PENDING_CONFIRM".equals(type)) return "待确认决策 " + id;
        if ("DECISION_PENDING_EXECUTION".equals(type)) return "待执行决策 " + id;
        if ("DECISION_READY_TO_REVIEW".equals(type)) return "待复盘决策 " + id;
        Object pb = pre.get("primaryBlocker");
        return "执行与闭环异常 " + id + "（" + (pb == null ? "待处理" : pb) + "）";
    }

    @SuppressWarnings("unchecked")
    private String nextStep(Map<String, Object> pre) {
        Object bs = pre.get("blockers");
        if (bs instanceof List && !((List<?>) bs).isEmpty()) {
            Object first = ((List<?>) bs).get(0);
            if (first instanceof Map) return String.valueOf(((Map<String, Object>) first).get("nextStep"));
        }
        if ("READY".equals(pre.get("state"))) return "进入复盘：POST /quant/decisions/{id}/review";
        if ("REVIEWED".equals(pre.get("state"))) return "查看复盘并追加复盘审核";
        return null;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> actions(String type, Map<String, Object> pre) {
        List<Map<String, Object>> out = new ArrayList<>();
        out.add(action("OPEN_DECISION_360", "查看证据"));
        if ("DECISION_PENDING_CONFIRM".equals(type)) out.add(action("CONFIRM_DECISION", "确认决策"));
        if ("DECISION_READY_TO_REVIEW".equals(type)) out.add(action("OPEN_REVIEW", "开始复盘"));
        if ("DECISION_PENDING_EXECUTION".equals(type)) out.add(action("OPEN_ORDERS", "去执行委托"));
        Object bs = pre.get("blockers");
        if (bs instanceof List && !((List<?>) bs).isEmpty()) {
            Object b = ((List<?>) bs).get(0);
            if (b instanceof Map) {
                Object action = ((Map<String, Object>) b).get("action");
                if ("CREATE_LINKED_ORDER".equals(action)) out.add(action("CREATE_LINKED_ORDER", "创建关联委托"));
                else if ("CREATE_DECISION".equals(action)) out.add(action("CREATE_DECISION", "新建决策"));
                else if ("EDIT_MEMO".equals(action)) out.add(action("EDIT_MEMO", "编辑决策说明书"));
            }
        }
        if (Boolean.TRUE.equals(pre.get("canCancel"))) out.add(action("CANCEL_DECISION", "取消决策"));
        return out;
    }

    private Map<String, Object> action(String code, String label) {
        Map<String, Object> a = new LinkedHashMap<>(); a.put("code", code); a.put("label", label); return a;
    }
}
