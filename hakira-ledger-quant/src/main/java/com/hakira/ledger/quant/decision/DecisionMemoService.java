package com.hakira.ledger.quant.decision;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.common.util.IdGeneratorUtil;
import com.hakira.ledger.quant.dto.DecisionMemoRequest;
import com.hakira.ledger.quant.mapper.QuantDecisionMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-06 A2 决策说明书：规范化、版本追加、最小校验、确认冻结。 */
@Service
@RequiredArgsConstructor
public class DecisionMemoService {

    private final QuantDecisionMapper mapper;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public Map<String, Object> normalize(DecisionMemoRequest r) {
        if (r == null) r = new DecisionMemoRequest();
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("schemaVersion", "a2-memo-v1");
        c.put("question", len("question", trim(r.getQuestion()), 500));
        c.put("thesis", len("thesis", trim(r.getThesis()), 2000));
        c.put("assumptions", strings("assumptions", r.getAssumptions(), 20, 500));
        c.put("evidence", strings("evidence", r.getEvidence(), 20, 1000));
        c.put("invalidation", strings("invalidation", r.getInvalidation(), 20, 500));
        List<Map<String, Object>> alts = new ArrayList<>();
        if (r.getAlternatives() != null) {
            if (r.getAlternatives().size() > 20) throw new BizException(BizErrorCode.BIZ_ERROR, "alternatives 最多 20 项");
            for (DecisionMemoRequest.Alternative a : r.getAlternatives()) {
                if (a == null) continue;
                String code = trim(a.getCode());
                String reason = trim(a.getReason());
                if (code != null && code.length() > 16) throw new BizException(BizErrorCode.BIZ_ERROR, "alternatives.code 过长");
                if (reason != null && reason.length() > 500) throw new BizException(BizErrorCode.BIZ_ERROR, "alternatives.reason 过长");
                if (reason == null) throw new BizException(BizErrorCode.BIZ_ERROR, "alternatives.reason 不能为空");
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("code", code); m.put("reason", reason);
                alts.add(m);
            }
        }
        c.put("alternatives", alts);
        c.put("risks", strings("risks", r.getRisks(), 20, 500));
        c.put("note", len("note", trim(r.getNote()), 1000));
        if (DecisionSupport.json(objectMapper, c).length() > 65536) throw new BizException(BizErrorCode.BIZ_ERROR, "决策说明书内容过大");
        return c;
    }

    private List<String> strings(String field, List<String> in, int maxItems, int maxLen) {
        List<String> out = DecisionSupport.trimmedStrings(in);
        if (out.size() > maxItems) throw new BizException(BizErrorCode.BIZ_ERROR, field + " 最多 " + maxItems + " 条");
        for (String s : out) if (s.length() > maxLen) throw new BizException(BizErrorCode.BIZ_ERROR, field + " 单条不能超过 " + maxLen + " 字");
        return out;
    }

    private String len(String field, String s, int max) {
        if (s != null && s.length() > max) throw new BizException(BizErrorCode.BIZ_ERROR, field + " 不能超过 " + max + " 字");
        return s;
    }

    private String trim(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    public Map<String, Object> contentOf(Map<String, Object> memoRow) {
        if (memoRow == null) return null;
        Object parsed = DecisionSupport.parseJson(objectMapper, String.valueOf(memoRow.get("contentJson")));
        Map<String, Object> c = DecisionSupport.map(parsed);
        if (c.isEmpty()) { c = new LinkedHashMap<>(); c.put("schemaVersion", "a2-memo-v1"); }
        return c;
    }

    /** 人工确认前最小 memo：question + thesis + evidence>=1 + invalidation>=1。返回缺失项。 */
    public List<String> minimumMissing(Map<String, Object> content) {
        List<String> missing = new ArrayList<>();
        if (content == null) content = new LinkedHashMap<>();
        if (isBlank(content.get("question"))) missing.add("question");
        if (isBlank(content.get("thesis"))) missing.add("thesis");
        if (DecisionSupport.stringList(content.get("evidence")).stream().allMatch(s -> s == null || s.isBlank())) missing.add("evidence");
        if (DecisionSupport.stringList(content.get("invalidation")).stream().allMatch(s -> s == null || s.isBlank())) missing.add("invalidation");
        return missing;
    }

    private boolean isBlank(Object o) { return o == null || String.valueOf(o).isBlank(); }

    public Map<String, Object> newMemoRow(String decisionId, int version, DecisionMemoRequest req, String operator) {
        Map<String, Object> content = normalize(req);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("memoId", "QDM-" + IdGeneratorUtil.getId());
        row.put("decisionId", decisionId);
        row.put("memoVersion", version);
        row.put("state", "DRAFT");
        row.put("contentJson", DecisionSupport.json(objectMapper, content));
        row.put("contentHash", DecisionSupport.hashCanonical(content));
        row.put("createdBy", operator);
        return row;
    }

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> save(String decisionId, DecisionMemoRequest req, String operator) {
        String op = DecisionSupport.requireOperator(operator);
        Map<String, Object> d = mapper.selectDecisionForUpdate(decisionId);
        if (d == null) throw new BizException(BizErrorCode.BIZ_ERROR, "量化决策不存在: " + decisionId);
        if (!"DRAFT".equals(String.valueOf(d.get("status")))) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "当前状态 " + d.get("status") + " 不可修改决策说明书（仅 DRAFT）");
        }
        Map<String, Object> row = newMemoRow(decisionId, mapper.maxMemoVersion(decisionId) + 1, req, op);
        try { mapper.insertMemo(row); }
        catch (DuplicateKeyException e) { throw new BizException(BizErrorCode.BIZ_ERROR, "决策说明书并发更新，请重试"); }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("memoVersion", row.get("memoVersion")); detail.put("contentHash", row.get("contentHash")); detail.put("state", "DRAFT");
        DecisionSupport.audit(mapper, objectMapper, "DECISION_MEMO_SAVED", op, decisionId, detail);
        return view(mapper.selectLatestMemo(decisionId));
    }

    /** 确认事务内调用（调用方已持 decision 行锁）。无 memo 返回 null；有则校验/冻结。 */
    public Map<String, Object> freezeLatest(String decisionId, String operator, LocalDateTime now) {
        Map<String, Object> memo = mapper.selectLatestMemo(decisionId);
        if (memo == null) return null;
        if ("FROZEN".equals(String.valueOf(memo.get("state")))) return view(memo);
        int n = mapper.freezeMemo(String.valueOf(memo.get("memoId")), operator, now);
        if (n != 1) throw new BizException(BizErrorCode.BIZ_ERROR, "决策说明书冻结失败（状态已变）");
        return view(mapper.selectLatestMemo(decisionId));
    }

    public Map<String, Object> view(Map<String, Object> memoRow) {
        if (memoRow == null) return null;
        Map<String, Object> out = new LinkedHashMap<>(memoRow);
        out.put("content", contentOf(memoRow));
        out.remove("contentJson");
        return out;
    }
}
