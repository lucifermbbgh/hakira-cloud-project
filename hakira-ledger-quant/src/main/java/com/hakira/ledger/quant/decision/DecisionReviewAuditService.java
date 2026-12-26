package com.hakira.ledger.quant.decision;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.common.util.IdGeneratorUtil;
import com.hakira.ledger.quant.dto.DecisionReviewAuditRequest;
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
import java.util.Set;

/** PHASE3-06 A2 复盘审核（append-only；request_hash 幂等；先查 requestId 再分配 auditNo）。 */
@Service
@RequiredArgsConstructor
public class DecisionReviewAuditService {

    private static final Set<String> PROCESS = Set.of("COMPLIANT", "DEVIATION", "UNKNOWN");
    private static final Set<String> JUDGMENT = Set.of("RIGHT", "WRONG", "MIXED", "INCONCLUSIVE");
    private static final Set<String> ATTR = Set.of("THESIS", "DATA", "EXECUTION", "RISK_CONTROL", "TIMING", "MARKET_NOISE", "PROCESS", "OTHER", "NONE");

    private final QuantDecisionMapper mapper;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> audit(String decisionId, DecisionReviewAuditRequest req, String operator) {
        String op = DecisionSupport.requireOperator(operator);
        if (req == null) throw new BizException(BizErrorCode.BIZ_ERROR, "请求不能为空");
        Map<String, Object> d = mapper.selectDecisionForUpdate(decisionId);
        if (d == null) throw new BizException(BizErrorCode.BIZ_ERROR, "量化决策不存在: " + decisionId);
        Map<String, Object> review = mapper.selectReview(decisionId);
        if (review == null) throw new BizException(BizErrorCode.BIZ_ERROR, "需先生成复盘，才能追加复盘审核");
        if (req.getReviewId() == null || !req.getReviewId().equals(String.valueOf(review.get("reviewId")))) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "reviewId 与当前复盘不一致");
        }
        String pv = DecisionSupport.upperOrNull(req.getProcessVerdict());
        if (pv == null || !PROCESS.contains(pv)) throw new BizException(BizErrorCode.BIZ_ERROR, "processVerdict 仅支持 COMPLIANT/DEVIATION/UNKNOWN");
        String pn = trim(req.getProcessNote());
        if (pv.equals("DEVIATION") && (pn == null || pn.isEmpty())) throw new BizException(BizErrorCode.BIZ_ERROR, "DEVIATION 时 processNote 必填");
        if (pn != null && pn.length() > 1000) throw new BizException(BizErrorCode.BIZ_ERROR, "processNote 不能超过 1000 字");
        String jv = DecisionSupport.upperOrNull(req.getJudgmentVerdict());
        if (jv == null || !JUDGMENT.contains(jv)) throw new BizException(BizErrorCode.BIZ_ERROR, "judgmentVerdict 仅支持 RIGHT/WRONG/MIXED/INCONCLUSIVE");
        String jb = trim(req.getJudgmentBasis());
        if (jb == null) throw new BizException(BizErrorCode.BIZ_ERROR, "judgmentBasis 必填");
        if (jb.length() > 2000) throw new BizException(BizErrorCode.BIZ_ERROR, "judgmentBasis 不能超过 2000 字");

        List<Map<String, Object>> attrs = new ArrayList<>();
        if (req.getAttribution() != null) {
            if (req.getAttribution().size() > 8) throw new BizException(BizErrorCode.BIZ_ERROR, "attribution 最多 8 项");
            for (DecisionReviewAuditRequest.Attribution a : req.getAttribution()) {
                if (a == null) continue;
                String code = DecisionSupport.upperOrNull(a.getCode());
                if (code == null || !ATTR.contains(code)) throw new BizException(BizErrorCode.BIZ_ERROR, "attribution.code 非法: " + a.getCode());
                String note = trim(a.getNote());
                if (!"NONE".equals(code)) {
                    if (note == null) throw new BizException(BizErrorCode.BIZ_ERROR, "attribution.note 必填: " + code);
                    if (note.length() > 500) throw new BizException(BizErrorCode.BIZ_ERROR, "attribution.note 不能超过 500 字");
                }
                Map<String, Object> m = new LinkedHashMap<>(); m.put("code", code); m.put("note", note); attrs.add(m);
            }
        }
        if (("WRONG".equals(jv) || "MIXED".equals(jv)) && attrs.stream().noneMatch(a -> !"NONE".equals(a.get("code")))) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "错误归因至少选择一项（非 NONE）并说明");
        }
        List<String> lims = requiredStrings(req.getSampleLimitations(), "sampleLimitations", 10, 500);
        List<String> lessons = requiredStrings(req.getNextLessons(), "nextLessons", 10, 500);
        List<String> refs = optionalStrings(req.getEvidenceRefs(), "evidenceRefs", 20, 200);

        String requestId = trim(req.getRequestId());
        if (requestId != null && requestId.length() > 64) throw new BizException(BizErrorCode.BIZ_ERROR, "requestId 不能超过 64 字");
        Map<String, Object> requestContent = new LinkedHashMap<>();
        requestContent.put("reviewId", req.getReviewId()); requestContent.put("processVerdict", pv); requestContent.put("processNote", pn);
        requestContent.put("judgmentVerdict", jv); requestContent.put("judgmentBasis", jb); requestContent.put("attribution", attrs);
        requestContent.put("sampleLimitations", lims); requestContent.put("nextLessons", lessons); requestContent.put("evidenceRefs", refs);
        String requestHash = DecisionSupport.hashCanonical(requestContent);

        if (requestId != null) {
            Map<String, Object> existing = mapper.selectReviewAuditByRequestId(decisionId, requestId);
            if (existing != null) {
                if (requestHash.equals(existing.get("requestHash"))) return toResponse(existing, true);
                throw new BizException(BizErrorCode.BIZ_ERROR, "requestId 已用于另一次复盘审核");
            }
        }

        int auditNo = mapper.maxAuditNo(decisionId) + 1;
        String auditId = "QRA-" + IdGeneratorUtil.getId();
        LocalDateTime now = LocalDateTime.now(clock);
        Map<String, Object> recordForHash = new LinkedHashMap<>(requestContent);
        recordForHash.put("auditNo", auditNo);
        String contentHash = DecisionSupport.hashCanonical(recordForHash);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("auditId", auditId); row.put("decisionId", decisionId); row.put("reviewId", req.getReviewId()); row.put("auditNo", auditNo);
        row.put("processVerdict", pv); row.put("processNote", pn); row.put("judgmentVerdict", jv); row.put("judgmentBasis", jb);
        row.put("attributionJson", DecisionSupport.json(objectMapper, attrs));
        row.put("sampleLimitationsJson", DecisionSupport.json(objectMapper, lims));
        row.put("nextLessonsJson", DecisionSupport.json(objectMapper, lessons));
        row.put("evidenceRefsJson", DecisionSupport.json(objectMapper, refs));
        row.put("requestId", requestId); row.put("requestHash", requestId == null ? null : requestHash);
        row.put("contentHash", contentHash); row.put("operator", op); row.put("createdAt", now);
        try { mapper.insertReviewAudit(row); }
        catch (DuplicateKeyException e) {
            if (requestId != null) {
                Map<String, Object> existing = mapper.selectReviewAuditByRequestId(decisionId, requestId);
                if (existing != null && requestHash.equals(existing.get("requestHash"))) return toResponse(existing, true);
            }
            throw new BizException(BizErrorCode.BIZ_ERROR, "复盘审核并发冲突，请重试");
        }
        Map<String, Object> ad = new LinkedHashMap<>();
        ad.put("auditId", auditId); ad.put("auditNo", auditNo); ad.put("processVerdict", pv); ad.put("judgmentVerdict", jv); ad.put("reviewId", req.getReviewId());
        DecisionSupport.audit(mapper, objectMapper, "DECISION_REVIEW_AUDITED", op, decisionId, ad);
        Map<String, Object> out = toResponse(row, false);
        out.put("createdAt", now);
        return out;
    }

    private List<String> requiredStrings(List<String> in, String field, int maxItems, int maxLen) {
        List<String> out = DecisionSupport.trimmedStrings(in);
        if (out.isEmpty()) throw new BizException(BizErrorCode.BIZ_ERROR, field + " 至少 " + 1 + " 条");
        if (out.size() > maxItems) throw new BizException(BizErrorCode.BIZ_ERROR, field + " 最多 " + maxItems + " 条");
        for (String s : out) if (s.length() > maxLen) throw new BizException(BizErrorCode.BIZ_ERROR, field + " 单条不能超过 " + maxLen + " 字");
        return out;
    }

    private List<String> optionalStrings(List<String> in, String field, int maxItems, int maxLen) {
        List<String> out = DecisionSupport.trimmedStrings(in);
        if (out.size() > maxItems) throw new BizException(BizErrorCode.BIZ_ERROR, field + " 最多 " + maxItems + " 条");
        for (String s : out) if (s.length() > maxLen) throw new BizException(BizErrorCode.BIZ_ERROR, field + " 单条不能超过 " + maxLen + " 字");
        return out;
    }

    private String trim(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    public Map<String, Object> toResponse(Map<String, Object> row, boolean idempotent) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("auditId", row.get("auditId")); out.put("decisionId", row.get("decisionId")); out.put("reviewId", row.get("reviewId"));
        out.put("auditNo", row.get("auditNo")); out.put("processVerdict", row.get("processVerdict")); out.put("processNote", row.get("processNote"));
        out.put("judgmentVerdict", row.get("judgmentVerdict")); out.put("judgmentBasis", row.get("judgmentBasis"));
        out.put("attribution", parseArray(row.get("attributionJson"))); out.put("sampleLimitations", parseArray(row.get("sampleLimitationsJson")));
        out.put("nextLessons", parseArray(row.get("nextLessonsJson"))); out.put("evidenceRefs", parseArray(row.get("evidenceRefsJson")));
        out.put("operator", row.get("operator")); out.put("createdAt", row.get("createdAt"));
        out.put("contentHash", row.get("contentHash")); out.put("idempotent", idempotent);
        return out;
    }

    private Object parseArray(Object raw) {
        if (raw == null) return new ArrayList<>();
        if (raw instanceof List) return raw;
        Object v = DecisionSupport.parseJson(objectMapper, String.valueOf(raw));
        return v == null ? new ArrayList<>() : v;
    }
}
