package com.hakira.ledger.quant.alert.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.alert.mapper.AlertMapper;
import com.hakira.ledger.quant.alert.security.AlertPermission;
import com.hakira.ledger.quant.alert.support.AlertAsOf;
import com.hakira.ledger.quant.alert.support.AlertJson;
import com.hakira.ledger.quant.alert.support.AlertRows;
import com.hakira.ledger.quant.alert.support.AlertStatus;
import com.hakira.ledger.quant.alert.support.AlertTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** PHASE3-03 B1 统一实时告警只读服务：列表 / 摘要 / 详情 / 规则 / eval-skips（全部只读，含 asOf 回放）。 */
@Service
@RequiredArgsConstructor
public class RealtimeAlertService {

    private static final Set<String> SOURCES = Set.of("ALL", "REALTIME", "LEGACY_AUDIT_FINDING", "LEGACY_RISK_ALERT");
    private static final Set<String> ORIGINS = Set.of("LIVE", "REPLAY");

    private final AlertMapper alertMapper;
    private final AlertLegacyViewService legacyViewService;
    private final ObjectMapper objectMapper;

    private static final Comparator<Map<String, Object>> ITEM_ORDER = (a, b) -> {
        int c = Integer.compare(AlertStatus.severityRank(str(a.get("severity"))),
                AlertStatus.severityRank(str(b.get("severity"))));
        if (c != 0) return c;
        String sa = sortTime(a);
        String sb = sortTime(b);
        if (sa == null && sb != null) return 1;
        if (sa != null && sb == null) return -1;
        if (sa != null) { c = sb.compareTo(sa); if (c != 0) return c; }
        String ka = str(a.get("alertKey"));
        String kb = str(b.get("alertKey"));
        return ka == null ? (kb == null ? 0 : 1) : kb == null ? -1 : ka.compareTo(kb);
    };

    private static String sortTime(Map<String, Object> item) {
        Object t = item.get("lastSeenAt") != null ? item.get("lastSeenAt") : item.get("firstSeenAt");
        return t == null ? null : String.valueOf(t);
    }

    private static String str(Object v) { return v == null ? null : String.valueOf(v); }

    private static final class Filter {
        String source = "ALL";
        List<String> statuses;
        List<String> severities;
        String ruleCode;
        String accountId;
        String code;
        String owner;
        String origin;
        Boolean overdue;
        LocalDateTime from;
        LocalDateTime to;
        LocalDateTime asOf;
        boolean includeSuperseded;
        boolean includeReplay;
        List<String> families;
        int limit = 20;
        int offset = 0;
    }

    private static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static int parseInt(String v, int dflt, String field) {
        String t = trimToNull(v);
        if (t == null) return dflt;
        try { return Integer.parseInt(t); }
        catch (NumberFormatException e) { throw new BizException(BizErrorCode.BIZ_ERROR, field + " 必须为整数"); }
    }

    private static boolean parseBool(String v, String field, boolean dflt) {
        Boolean b = parseBoolObj(v, field);
        return b == null ? dflt : b;
    }

    private static Boolean parseBoolObj(String v, String field) {
        String t = trimToNull(v);
        if (t == null) return null;
        if ("true".equalsIgnoreCase(t)) return Boolean.TRUE;
        if ("false".equalsIgnoreCase(t)) return Boolean.FALSE;
        throw new BizException(BizErrorCode.BIZ_ERROR, field + " 仅支持 true/false");
    }

    private static List<String> csvUpper(String v) {
        String t = trimToNull(v);
        if (t == null) return null;
        LinkedHashSet<String> set = new LinkedHashSet<>();
        for (String s : t.split(",")) {
            String x = s.trim().toUpperCase(Locale.ROOT);
            if (!x.isEmpty()) set.add(x);
        }
        return set.isEmpty() ? null : new ArrayList<>(set);
    }

    private Set<String> knownFamilies() {
        Set<String> out = new LinkedHashSet<>();
        List<Map<String, Object>> rows = alertMapper.listRuleFamilies();
        if (rows != null) for (Map<String, Object> r : rows) {
            if (r.get("family") != null) out.add(String.valueOf(r.get("family")));
        }
        return out;
    }

    /** PHASE3-04 C4：family CSV 解析/校验（未知 family → 1000 未知 family: X）。 */
    private List<String> parseFamily(String raw) {
        List<String> fam = csvUpper(raw);
        if (fam == null) return null;
        Set<String> known = knownFamilies();
        for (String f : fam) {
            if (!known.contains(f)) throw new BizException(BizErrorCode.BIZ_ERROR, "未知 family: " + f);
        }
        return fam;
    }

    private Filter parseFilter(Map<String, String> p, LocalDateTime now) {
        Map<String, String> q = p == null ? Map.of() : p;
        Filter f = new Filter();
        String source = trimToNull(q.get("source"));
        f.source = source == null ? "ALL" : source.toUpperCase(Locale.ROOT);
        if (!SOURCES.contains(f.source)) {
            throw new BizException(BizErrorCode.BIZ_ERROR,
                    "source 仅支持 ALL/REALTIME/LEGACY_AUDIT_FINDING/LEGACY_RISK_ALERT");
        }
        f.statuses = csvUpper(q.get("status"));
        if (f.statuses != null) for (String s : f.statuses) {
            if (!AlertStatus.ALL.contains(s)) throw new BizException(BizErrorCode.BIZ_ERROR, "未知状态: " + s);
        }
        f.severities = csvUpper(q.get("severity"));
        if (f.severities != null) for (String s : f.severities) {
            if (!AlertStatus.SEVERITIES.contains(s)) throw new BizException(BizErrorCode.BIZ_ERROR, "未知级别: " + s);
        }
        f.ruleCode = trimToNull(q.get("ruleCode"));
        f.accountId = trimToNull(q.get("accountId"));
        f.code = trimToNull(q.get("code"));
        f.owner = trimToNull(q.get("owner"));
        String origin = trimToNull(q.get("origin"));
        if (origin != null) {
            origin = origin.toUpperCase(Locale.ROOT);
            if (!ORIGINS.contains(origin)) throw new BizException(BizErrorCode.BIZ_ERROR, "origin 仅支持 LIVE/REPLAY");
            f.origin = origin;
        }
        f.overdue = parseBoolObj(q.get("overdue"), "overdue");
        f.includeSuperseded = parseBool(q.get("includeSuperseded"), "includeSuperseded", false);
        f.includeReplay = parseBool(q.get("includeReplay"), "includeReplay", false);
        f.families = parseFamily(q.get("family"));
        f.from = AlertTime.parse(trimToNull(q.get("from")));
        f.to = AlertTime.parse(trimToNull(q.get("to")));
        if (f.from != null && f.to != null && f.from.isAfter(f.to)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "from 不能晚于 to");
        }
        f.asOf = AlertTime.parseAsOf(q.get("asOf"), now);
        f.limit = parseInt(q.get("limit"), 20, "limit");
        if (f.limit < 1 || f.limit > 100) throw new BizException(BizErrorCode.BIZ_ERROR, "limit 需在 1-100");
        f.offset = parseInt(q.get("offset"), 0, "offset");
        if (f.offset < 0) throw new BizException(BizErrorCode.BIZ_ERROR, "offset 不能小于 0");
        return f;
    }

    private Map<String, Map<String, Object>> ruleIndex() {
        Map<String, Map<String, Object>> idx = new HashMap<>();
        List<Map<String, Object>> rules = alertMapper.listRules();
        if (rules != null) for (Map<String, Object> r : rules) idx.put(ruleKey(str(r.get("ruleCode")), str(r.get("ruleVersion"))), r);
        return idx;
    }

    private static String ruleKey(String code, String version) { return code + "@" + version; }

    public Map<String, Object> list(Map<String, String> params, String roles, String operator) {
        LocalDateTime now = AlertTime.now();
        Filter f = parseFilter(params, now);
        Map<String, Map<String, Object>> rules = ruleIndex();
        List<Map<String, Object>> merged = new ArrayList<>();
        if ("ALL".equals(f.source) || "REALTIME".equals(f.source)) {
            merged.addAll(realtimeItems(f, rules, roles, operator, now));
        }
        if (f.families == null && !"REALTIME".equals(f.source)) {
            merged.addAll(legacyViewService.list(f.source, f.includeSuperseded, f.statuses, f.severities,
                    f.ruleCode, f.accountId, f.code, f.owner, f.from, f.to, f.asOf));
        }
        merged.sort(ITEM_ORDER);
        int total = merged.size();
        int fromIdx = Math.min(f.offset, total);
        int toIdx = Math.min(fromIdx + f.limit, total);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("items", new ArrayList<>(merged.subList(fromIdx, toIdx)));
        data.put("limit", f.limit);
        data.put("offset", f.offset);
        data.put("total", total);
        data.put("asOf", AlertTime.iso(f.asOf));
        data.put("generatedAt", AlertTime.iso(now));
        return data;
    }

    private List<Map<String, Object>> realtimeItems(Filter f, Map<String, Map<String, Object>> rules,
            String roles, String operator, LocalDateTime now) {
        List<Map<String, Object>> out = new ArrayList<>();
        List<Map<String, Object>> rows = alertMapper.listRealtimeAlerts(f.ruleCode, f.accountId, f.code,
                f.severities, f.from, f.to, f.origin, f.asOf);
        LocalDateTime asOf = f.asOf;
        Map<String, Map<String, Object>> states = new HashMap<>();
        Map<String, Map<String, Object>> aggs = new HashMap<>();
        Map<String, Map<String, Object>> latestObserved = new HashMap<>();
        Set<String> liveIds = new HashSet<>();
        if (asOf != null) {
            List<Map<String, Object>> stateRows = alertMapper.latestStatesAsOf(asOf);
            if (stateRows != null) for (Map<String, Object> s : stateRows) {
                Map<String, Object> parsed = AlertJson.asMap(s.get("stateAfterJson"), objectMapper);
                if (parsed != null) states.put(str(s.get("alertId")), parsed);
            }
            List<Map<String, Object>> aggRows = alertMapper.occurrenceAggAsOf(asOf);
            if (aggRows != null) for (Map<String, Object> a : aggRows) aggs.put(str(a.get("alertId")), a);
            List<Map<String, Object>> liveRows = alertMapper.liveAlertIdsAsOf(asOf);
            if (liveRows != null) for (Map<String, Object> l : liveRows) liveIds.add(str(l.get("alertId")));
            List<Map<String, Object>> occRows = alertMapper.latestOccurrencesAsOf(asOf);
            if (occRows != null) for (Map<String, Object> o : occRows) {
                Map<String, Object> obs = AlertJson.asMap(o.get("observedJson"), objectMapper);
                if (obs != null) latestObserved.put(str(o.get("alertId")), obs);
            }
        }
        if (rows == null) return out;
        for (Map<String, Object> raw : rows) {
            Map<String, Object> alert = AlertRows.normalize(raw);
            String id = str(alert.get("alertId"));
            Map<String, Object> rule = rules.get(ruleKey(str(alert.get("ruleCode")), str(alert.get("ruleVersion"))));
            if (f.families != null && (rule == null || !f.families.contains(str(rule.get("family"))))) continue;
            if (f.ruleCode != null && !f.ruleCode.equals(str(alert.get("ruleCode")))) continue;
            if (f.accountId != null && !f.accountId.equals(str(alert.get("accountId")))) continue;
            if (f.code != null && !f.code.equals(str(alert.get("code")))) continue;
            if (f.severities != null && !f.severities.contains(str(alert.get("severity")))) continue;
            if (f.origin != null && !f.origin.equals(str(alert.get("origin")))) continue;
            LocalDateTime firstSeen = AlertTime.toLdt(alert.get("firstSeenAt"));
            if (f.from != null && (firstSeen == null || firstSeen.isBefore(f.from))) continue;
            if (f.to != null && (firstSeen == null || !firstSeen.isBefore(f.to))) continue;
            boolean hasLive;
            Map<String, Object> state;
            int occCount;
            LocalDateTime lastSeen;
            LocalDateTime dataCutoff = AlertTime.toLdt(alert.get("dataCutoff"));
            if (asOf == null) {
                hasLive = AlertRows.bool(alert.get("hasLiveOccurrence"));
                if (!f.includeReplay && !hasLive) continue;
                state = currentState(alert);
                occCount = AlertRows.intVal(alert.get("occurrenceCount"));
                lastSeen = AlertTime.toLdt(alert.get("lastSeenAt"));
            } else {
                hasLive = liveIds.contains(id);
                if (!f.includeReplay && !hasLive) continue;
                state = states.get(id);
                if (state == null) state = AlertAsOf.openState(alert);
                Map<String, Object> agg = aggs.get(id);
                occCount = agg == null ? 0 : AlertRows.intVal(agg.get("cnt"));
                lastSeen = agg == null ? null : AlertTime.toLdt(agg.get("lastSeenAt"));
                if (agg != null) {
                    LocalDateTime md = AlertTime.toLdt(agg.get("maxDetectedAt"));
                    if (md != null) dataCutoff = md;
                }
            }
            String status = str(state.get("status"));
            if (f.statuses != null && !f.statuses.contains(status)) continue;
            String owner = str(state.get("owner"));
            if (f.owner != null && !f.owner.equals(owner)) continue;
            LocalDateTime at = asOf != null ? asOf : now;
            boolean overdue = AlertAsOf.overdue(status, state.get("dueAt"), at);
            if (f.overdue != null && f.overdue != overdue) continue;
            out.add(buildListItem(alert, rule, state, occCount, lastSeen, hasLive, overdue, dataCutoff,
                    asOf != null, roles, operator, at, asOf != null ? latestObserved.get(id) : null));
        }
        return out;
    }

    private Map<String, Object> buildListItem(Map<String, Object> alert, Map<String, Object> rule,
            Map<String, Object> state, int occurrenceCount, LocalDateTime lastSeenAt, boolean hasLive,
            boolean overdue, LocalDateTime dataCutoffEffective, boolean asOfMode, String roles, String operator,
            LocalDateTime atTime, Map<String, Object> asOfObserved) {
        String status = str(state.get("status"));
        String owner = str(state.get("owner"));
        String severity = str(alert.get("severity"));
        String ruleCode = str(alert.get("ruleCode"));
        String ruleName = rule != null ? str(rule.get("ruleName")) : ruleCode;
        String family = rule != null ? str(rule.get("family")) : null;
        boolean activeSuppression = suppressionActive(state.get("suppressedUntil"), atTime);
        List<String> allowed = asOfMode ? List.of()
                : AlertPermission.allowedActionNames(status, owner, operator, pendingReviewByOf(state), roles,
                        severity, activeSuppression);
        String lastSeen = AlertTime.iso(lastSeenAt);
        String dataAsOf = AlertTime.iso(dataCutoffEffective != null ? dataCutoffEffective : lastSeenAt);
        Object expected = asOfMode ? (asOfObserved == null ? null : asOfObserved.get("expected"))
                : AlertJson.parse(alert.get("expectedJson"), objectMapper);
        Object actual = asOfMode ? (asOfObserved == null ? null : asOfObserved.get("actual"))
                : AlertJson.parse(alert.get("actualJson"), objectMapper);
        Object actualImpact = asOfMode ? (asOfObserved == null ? null : asOfObserved.get("actualImpact"))
                : AlertJson.parse(alert.get("actualImpactJson"), objectMapper);
        Object potentialImpact = asOfMode ? (asOfObserved == null ? null : asOfObserved.get("potentialImpact"))
                : AlertJson.parse(alert.get("potentialImpactJson"), objectMapper);
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("alertKey", alert.get("alertId"));
        v.put("alertId", alert.get("alertId"));
        v.put("source", "REALTIME");
        v.put("ruleCode", ruleCode);
        v.put("ruleName", ruleName);
        v.put("ruleVersion", alert.get("ruleVersion"));
        v.put("family", family);
        v.put("severity", severity);
        v.put("status", status);
        v.put("rawStatus", status);
        v.put("title", alert.get("title"));
        v.put("summary", asOfMode ? null : alert.get("summary"));
        v.put("subjectType", alert.get("subjectType"));
        v.put("subjectId", alert.get("subjectId"));
        v.put("accountId", alert.get("accountId"));
        v.put("code", alert.get("code"));
        v.put("orderId", alert.get("orderId"));
        v.put("fillId", alert.get("fillId"));
        v.put("entryId", alert.get("entryId"));
        v.put("owner", owner);
        v.put("dueAt", AlertTime.iso(state.get("dueAt")));
        v.put("overdue", overdue);
        v.put("firstSeenAt", AlertTime.iso(alert.get("firstSeenAt")));
        v.put("firstPublishedAt", AlertTime.iso(alert.get("firstPublishedAt")));
        v.put("firstReceivedAt", AlertTime.iso(alert.get("firstReceivedAt")));
        v.put("origin", alert.get("origin"));
        v.put("hasLiveOccurrence", hasLive);
        v.put("lastSeenAt", lastSeen);
        v.put("occurrenceCount", occurrenceCount);
        v.put("repeatCount", Math.max(0, occurrenceCount - 1));
        v.put("reopenCount", AlertRows.intVal(state.get("reopenCount")));
        v.put("dataAsOf", dataAsOf);
        v.put("actualImpact", actualImpact);
        v.put("potentialImpact", potentialImpact);
        v.put("expected", expected);
        v.put("actual", actual);
        v.put("escalated", AlertRows.bool(state.get("escalated")));
        v.put("overridden", "OVERRIDDEN".equals(status));
        v.put("suppressedUntil", AlertTime.iso(state.get("suppressedUntil")));
        v.put("legacyReadOnly", false);
        v.put("superseded", false);
        v.put("legacyAsOfLimited", false);
        v.put("allowedActions", allowed);
        v.put("legacy", null);
        return v;
    }

    private static boolean suppressionActive(Object until, LocalDateTime at) {
        LocalDateTime t = AlertTime.toLdt(until);
        return t != null && at != null && t.isAfter(at);
    }

    static Map<String, Object> currentState(Map<String, Object> alert) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("status", alert.get("status"));
        s.put("owner", alert.get("owner"));
        s.put("dueAt", alert.get("dueAt"));
        s.put("escalated", AlertRows.bool(alert.get("escalated")));
        s.put("escalatedAt", alert.get("escalatedAt"));
        s.put("reopenCount", AlertRows.intVal(alert.get("reopenCount")));
        s.put("pendingReview", pendingReviewOf(alert));
        s.put("closed", closedOf(alert));
        s.put("suppressedUntil", alert.get("suppressedUntil"));
        s.put("statusChangedAt", alert.get("statusChangedAt"));
        return s;
    }

    public static Map<String, Object> pendingReviewOf(Map<String, Object> alert) {
        if (!"PENDING_REVIEW".equals(str(alert.get("status")))) return null;
        Map<String, Object> pr = new LinkedHashMap<>();
        pr.put("requestedBy", alert.get("pendingReviewBy"));
        pr.put("requestedAt", AlertTime.iso(alert.get("pendingReviewAt")));
        pr.put("action", alert.get("pendingReviewAction"));
        pr.put("closeResult", alert.get("pendingReviewResult"));
        pr.put("reason", alert.get("pendingReviewReason"));
        pr.put("basis", alert.get("pendingReviewBasis"));
        pr.put("duplicateOfAlertId", alert.get("pendingReviewDuplicateOf"));
        return pr;
    }

    public static Map<String, Object> closedOf(Map<String, Object> alert) {
        String status = str(alert.get("status"));
        if (!AlertStatus.isTerminal(status)) return null;
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("result", alert.get("closeResult"));
        c.put("reason", alert.get("closeReason"));
        c.put("basis", alert.get("closeBasis"));
        c.put("by", alert.get("closedBy"));
        c.put("at", AlertTime.iso(alert.get("closedAt")));
        c.put("reviewer", alert.get("reviewer"));
        c.put("reviewedAt", AlertTime.iso(alert.get("reviewedAt")));
        c.put("reviewNote", alert.get("reviewNote"));
        return c;
    }

    @SuppressWarnings("unchecked")
    private static String pendingReviewByOf(Map<String, Object> state) {
        Object pr = state.get("pendingReview");
        if (pr instanceof Map) return str(((Map<String, Object>) pr).get("requestedBy"));
        return null;
    }

    public Map<String, Object> loadAlertForRead(String alertId, LocalDateTime asOf) {
        if (alertId == null || !alertId.startsWith("ALT-")) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "告警不存在或非实时告警: " + alertId);
        }
        Map<String, Object> raw = alertMapper.selectAlert(alertId);
        if (raw == null) throw new BizException(BizErrorCode.BIZ_ERROR, "告警不存在或非实时告警: " + alertId);
        Map<String, Object> alert = AlertRows.normalize(raw);
        if (asOf != null) {
            LocalDateTime created = AlertTime.toLdt(alert.get("createdAt"));
            if (created != null && created.isAfter(asOf)) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "告警不存在或非实时告警: " + alertId);
            }
        }
        return alert;
    }

    public Map<String, Object> detail(String alertId, String asOfRaw, Integer occurrenceLimit, String roles,
            String operator) {
        LocalDateTime now = AlertTime.now();
        LocalDateTime asOf = AlertTime.parseAsOf(asOfRaw, now);
        int limit = occurrenceLimit == null ? 20 : occurrenceLimit;
        if (limit < 1 || limit > 100) throw new BizException(BizErrorCode.BIZ_ERROR, "occurrenceLimit 需在 1-100");
        Map<String, Object> alert = loadAlertForRead(alertId, asOf);
        Map<String, Object> rule = alertMapper.selectRule(str(alert.get("ruleCode")), str(alert.get("ruleVersion")));
        List<Map<String, Object>> dispositionRows = alertMapper.listDispositions(alertId, asOf);
        List<Map<String, Object>> suppressionRows = alertMapper.listSuppressions(alertId, asOf);
        List<Map<String, Object>> occRows = alertMapper.listOccurrences(alertId, limit, asOf);
        Map<String, Object> state;
        int occurrenceCount;
        LocalDateTime lastSeen;
        boolean hasLive;
        Map<String, Object> agg = null;
        if (asOf == null) {
            state = currentState(alert);
            occurrenceCount = AlertRows.intVal(alert.get("occurrenceCount"));
            lastSeen = AlertTime.toLdt(alert.get("lastSeenAt"));
            hasLive = AlertRows.bool(alert.get("hasLiveOccurrence"));
        } else {
            state = AlertAsOf.stateAt(alert, dispositionRows, asOf, objectMapper);
            if (state == null) throw new BizException(BizErrorCode.BIZ_ERROR, "告警不存在或非实时告警: " + alertId);
            agg = alertMapper.occurrenceAgg(alertId, asOf);
            occurrenceCount = agg == null ? 0 : AlertRows.intVal(agg.get("cnt"));
            lastSeen = agg == null ? null : AlertTime.toLdt(agg.get("lastSeenAt"));
            hasLive = alertMapper.countLiveOccurrences(alertId, asOf) > 0;
        }
        String status = str(state.get("status"));
        String owner = str(state.get("owner"));
        String severity = str(alert.get("severity"));
        String ruleCode = str(alert.get("ruleCode"));
        String ruleName = rule != null ? str(rule.get("ruleName")) : ruleCode;
        String family = rule != null ? str(rule.get("family")) : null;
        LocalDateTime at = asOf != null ? asOf : now;
        boolean overdue = AlertAsOf.overdue(status, state.get("dueAt"), at);
        boolean activeSuppression = suppressionActive(state.get("suppressedUntil"), at);
        List<Map<String, Object>> allowedActions = asOf == null
                ? AlertPermission.allowedActions(status, owner, operator, pendingReviewByOf(state), roles, severity,
                        activeSuppression)
                : List.of();
        List<Map<String, Object>> occurrences = new ArrayList<>();
        if (occRows != null) for (Map<String, Object> o : occRows) occurrences.add(occurrenceView(o));
        List<Map<String, Object>> dispositions = new ArrayList<>();
        List<Map<String, Object>> acknowledgers = new ArrayList<>();
        String acknowledgedBy = null;
        if (dispositionRows != null) for (Map<String, Object> d : dispositionRows) {
            dispositions.add(dispositionView(d));
            if ("ACKNOWLEDGE".equals(str(d.get("action")))) {
                Map<String, Object> a = new LinkedHashMap<>();
                a.put("operator", d.get("operator"));
                a.put("at", AlertTime.iso(d.get("createdAt")));
                acknowledgers.add(a);
                acknowledgedBy = str(d.get("operator"));
            }
        }
        List<Map<String, Object>> suppressions = new ArrayList<>();
        if (suppressionRows != null) for (Map<String, Object> s : suppressionRows) suppressions.add(suppressionView(s));
        String lastSeenIso = AlertTime.iso(lastSeen);
        LocalDateTime dataCutoffLdt;
        LocalDateTime evidenceAsOfLdt;
        LocalDateTime lastEventAtLdt;
        Map<String, Object> asOfObserved = null;
        Object expected;
        Object actual;
        Object actualImpact;
        Object potentialImpact;
        if (asOf == null) {
            dataCutoffLdt = AlertTime.toLdt(alert.get("dataCutoff"));
            evidenceAsOfLdt = AlertTime.toLdt(alert.get("evidenceAsOf"));
            lastEventAtLdt = AlertTime.toLdt(alert.get("lastEventAt"));
            expected = AlertJson.parse(alert.get("expectedJson"), objectMapper);
            actual = AlertJson.parse(alert.get("actualJson"), objectMapper);
            actualImpact = AlertJson.parse(alert.get("actualImpactJson"), objectMapper);
            potentialImpact = AlertJson.parse(alert.get("potentialImpactJson"), objectMapper);
        } else {
            dataCutoffLdt = agg == null ? null : AlertTime.toLdt(agg.get("maxDetectedAt"));
            evidenceAsOfLdt = dataCutoffLdt;
            lastEventAtLdt = agg == null ? null : AlertTime.toLdt(agg.get("lastEventAt"));
            if (occRows != null && !occRows.isEmpty()) {
                asOfObserved = AlertJson.asMap(occRows.get(0).get("observedJson"), objectMapper);
            }
            expected = asOfObserved == null ? null : asOfObserved.get("expected");
            actual = asOfObserved == null ? null : asOfObserved.get("actual");
            actualImpact = asOfObserved == null ? null : asOfObserved.get("actualImpact");
            potentialImpact = asOfObserved == null ? null : asOfObserved.get("potentialImpact");
        }
        String dataCutoff = AlertTime.iso(dataCutoffLdt);
        String evidenceAsOfIso = AlertTime.iso(evidenceAsOfLdt);
        Object statusChangedRaw;
        if (asOf == null) statusChangedRaw = state.get("statusChangedAt");
        else if (state.get("statusChangedAt") != null) statusChangedRaw = state.get("statusChangedAt");
        else if (dispositionRows != null && !dispositionRows.isEmpty())
            statusChangedRaw = dispositionRows.get(dispositionRows.size() - 1).get("createdAt");
        else statusChangedRaw = alert.get("statusChangedAt");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("alertKey", alert.get("alertId"));
        data.put("alertId", alert.get("alertId"));
        data.put("source", "REALTIME");
        data.put("origin", alert.get("origin"));
        data.put("hasLiveOccurrence", hasLive);
        data.put("firstPublishedAt", AlertTime.iso(alert.get("firstPublishedAt")));
        data.put("firstReceivedAt", AlertTime.iso(alert.get("firstReceivedAt")));
        data.put("dedupeKey", alert.get("dedupeKey"));
        data.put("ruleCode", ruleCode);
        data.put("ruleName", ruleName);
        data.put("ruleVersion", alert.get("ruleVersion"));
        data.put("family", family);
        data.put("severity", severity);
        data.put("status", status);
        data.put("rawStatus", status);
        data.put("statusChangedAt", AlertTime.iso(statusChangedRaw));
        data.put("title", alert.get("title"));
        data.put("summary", asOf == null ? alert.get("summary") : null);
        data.put("subjectType", alert.get("subjectType"));
        data.put("subjectId", alert.get("subjectId"));
        data.put("accountId", alert.get("accountId"));
        data.put("code", alert.get("code"));
        data.put("orderId", alert.get("orderId"));
        data.put("fillId", alert.get("fillId"));
        data.put("entryId", alert.get("entryId"));
        data.put("owner", owner);
        data.put("dueAt", AlertTime.iso(state.get("dueAt")));
        data.put("overdue", overdue);
        data.put("escalated", AlertRows.bool(state.get("escalated")));
        data.put("escalatedAt", AlertTime.iso(state.get("escalatedAt")));
        data.put("overridden", "OVERRIDDEN".equals(status));
        data.put("firstSeenAt", AlertTime.iso(alert.get("firstSeenAt")));
        data.put("firstEventAt", AlertTime.iso(alert.get("firstEventAt")));
        data.put("lastSeenAt", lastSeenIso);
        data.put("lastEventAt", AlertTime.iso(lastEventAtLdt));
        data.put("occurrenceCount", occurrenceCount);
        data.put("repeatCount", Math.max(0, occurrenceCount - 1));
        data.put("reopenCount", AlertRows.intVal(state.get("reopenCount")));
        data.put("dataCutoff", dataCutoff);
        data.put("evidenceAsOf", evidenceAsOfIso);
        data.put("dataAsOf", dataCutoff != null ? dataCutoff : lastSeenIso);
        data.put("expected", expected);
        data.put("actual", actual);
        data.put("actualImpact", actualImpact);
        data.put("potentialImpact", potentialImpact);
        data.put("suppressedUntil", AlertTime.iso(state.get("suppressedUntil")));
        data.put("acknowledgedBy", acknowledgedBy);
        data.put("acknowledgers", acknowledgers);
        data.put("pendingReview", asOf == null ? pendingReviewOf(alert) : state.get("pendingReview"));
        data.put("closed", asOf == null ? closedOf(alert) : state.get("closed"));
        data.put("occurrenceLimit", limit);
        data.put("occurrences", occurrences);
        data.put("dispositions", dispositions);
        data.put("suppressions", suppressions);
        data.put("permissions", AlertPermission.permissions(roles));
        data.put("allowedActions", allowedActions);
        data.put("legacyReadOnly", false);
        return data;
    }

    public Map<String, Object> occurrenceView(Map<String, Object> o) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("occurrenceId", o.get("occurrenceId"));
        v.put("eventId", o.get("eventId"));
        Object srcIds = o.get("sourceEventIds");
        v.put("sourceEventIds", srcIds == null ? null : AlertJson.parse(srcIds, objectMapper));
        v.put("occurredAt", AlertTime.iso(o.get("occurredAt")));
        v.put("publishedAt", AlertTime.iso(o.get("publishedAt")));
        v.put("receivedAt", AlertTime.iso(o.get("receivedAt")));
        v.put("detectedAt", AlertTime.iso(o.get("detectedAt")));
        v.put("visibleAt", AlertTime.iso(o.get("visibleAt")));
        v.put("lateArrival", AlertRows.bool(o.get("lateArrival")));
        v.put("isReplay", AlertRows.bool(o.get("isReplay")));
        v.put("windowStart", AlertTime.iso(o.get("windowStart")));
        v.put("windowEnd", AlertTime.iso(o.get("windowEnd")));
        v.put("observed", AlertJson.parse(o.get("observedJson"), objectMapper));
        return v;
    }

    public static Map<String, Object> dispositionView(Map<String, Object> d) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("dispositionId", d.get("dispositionId"));
        v.put("alertId", d.get("alertId"));
        v.put("alertType", d.get("alertType"));
        v.put("action", d.get("action"));
        v.put("fromStatus", d.get("fromStatus"));
        v.put("toStatus", d.get("toStatus"));
        v.put("result", d.get("result"));
        v.put("reason", d.get("reason"));
        v.put("basis", d.get("basis"));
        v.put("note", d.get("note"));
        v.put("operator", d.get("operator"));
        v.put("operatorRoles", d.get("operatorRoles"));
        v.put("requestId", d.get("requestId"));
        v.put("toOwner", d.get("toOwner"));
        v.put("overrideFlag", AlertRows.bool(d.get("overrideFlag")));
        v.put("suppressionId", d.get("suppressionId"));
        v.put("duplicateOfAlertId", d.get("duplicateOfAlertId"));
        v.put("dueAt", AlertTime.iso(d.get("dueAt")));
        v.put("createdAt", AlertTime.iso(d.get("createdAt")));
        v.put("seq", d.get("seq"));
        return v;
    }

    public static Map<String, Object> suppressionView(Map<String, Object> s) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("suppressionId", s.get("suppressionId"));
        v.put("dedupeKey", s.get("dedupeKey"));
        v.put("alertId", s.get("alertId"));
        v.put("ruleCode", s.get("ruleCode"));
        v.put("subjectType", s.get("subjectType"));
        v.put("subjectId", s.get("subjectId"));
        v.put("suppressedFrom", AlertTime.iso(s.get("suppressedFrom")));
        v.put("suppressedUntil", AlertTime.iso(s.get("suppressedUntil")));
        v.put("reason", s.get("reason"));
        v.put("operator", s.get("operator"));
        v.put("createdAt", AlertTime.iso(s.get("createdAt")));
        v.put("revokedAt", AlertTime.iso(s.get("revokedAt")));
        v.put("revokedBy", s.get("revokedBy"));
        v.put("revokeReason", s.get("revokeReason"));
        return v;
    }

    public Map<String, Object> summary(String asOfRaw, String includeReplayRaw) {
        return summary(asOfRaw, includeReplayRaw, null);
    }

    /** PHASE3-04 C4：summary 可选 family（只统计匹配 family 的 REALTIME；legacy 三计数 0）。 */
    public Map<String, Object> summary(String asOfRaw, String includeReplayRaw, String familyRaw) {
        LocalDateTime now = AlertTime.now();
        LocalDateTime asOf = AlertTime.parseAsOf(asOfRaw, now);
        boolean includeReplay = parseBool(includeReplayRaw, "includeReplay", false);
        List<String> familyList = parseFamily(familyRaw);
        Map<String, Map<String, Object>> rules = ruleIndex();
        List<Map<String, Object>> rows = alertMapper.listRealtimeAlerts(null, null, null, null, null, null, null, asOf);
        Map<String, Map<String, Object>> states = new HashMap<>();
        Map<String, Map<String, Object>> aggs = new HashMap<>();
        Set<String> liveIds = new HashSet<>();
        if (asOf != null) {
            List<Map<String, Object>> stateRows = alertMapper.latestStatesAsOf(asOf);
            if (stateRows != null) for (Map<String, Object> s : stateRows) {
                Map<String, Object> parsed = AlertJson.asMap(s.get("stateAfterJson"), objectMapper);
                if (parsed != null) states.put(str(s.get("alertId")), parsed);
            }
            List<Map<String, Object>> aggRows = alertMapper.occurrenceAggAsOf(asOf);
            if (aggRows != null) for (Map<String, Object> a : aggRows) aggs.put(str(a.get("alertId")), a);
            List<Map<String, Object>> liveRows = alertMapper.liveAlertIdsAsOf(asOf);
            if (liveRows != null) for (Map<String, Object> l : liveRows) liveIds.add(str(l.get("alertId")));
        }
        Set<String> acknowledged = new HashSet<>();
        List<Map<String, Object>> ackRows = alertMapper.acknowledgedAlertIds(asOf);
        if (ackRows != null) for (Map<String, Object> a : ackRows) acknowledged.add(str(a.get("alertId")));

        int active = 0, open = 0, acknowledgedCount = 0, inProgress = 0, pendingReview = 0, overdue = 0;
        int unacknowledged = 0, escalated = 0, resolved = 0, overridden = 0, replayExcluded = 0;
        Map<String, Object> bySeverity = new LinkedHashMap<>();
        for (String s : AlertStatus.SEVERITY_ORDER) bySeverity.put(s, 0);
        Map<String, int[]> ruleCounts = new LinkedHashMap<>();
        Map<String, String> ruleNames = new LinkedHashMap<>();
        List<Map<String, Object>> oldest = new ArrayList<>();
        LocalDateTime at = asOf != null ? asOf : now;
        if (rows != null) for (Map<String, Object> raw : rows) {
            Map<String, Object> alert = AlertRows.normalize(raw);
            if (familyList != null) {
                Map<String, Object> rr = rules.get(ruleKey(str(alert.get("ruleCode")), str(alert.get("ruleVersion"))));
                if (rr == null || !familyList.contains(str(rr.get("family")))) continue;
            }
            String id = str(alert.get("alertId"));
            boolean hasLive = asOf != null ? liveIds.contains(id) : AlertRows.bool(alert.get("hasLiveOccurrence"));
            if (!hasLive) { replayExcluded++; if (!includeReplay) continue; }
            Map<String, Object> state;
            if (asOf == null) state = currentState(alert);
            else { state = states.get(id); if (state == null) state = AlertAsOf.openState(alert); }
            String status = str(state.get("status"));
            boolean isActive = AlertStatus.isNonTerminal(status);
            boolean isOverdue = AlertAsOf.overdue(status, state.get("dueAt"), at);
            String sev = str(alert.get("severity"));
            if (isActive) {
                active++;
                switch (status) {
                    case "OPEN" -> open++;
                    case "ACKNOWLEDGED" -> acknowledgedCount++;
                    case "IN_PROGRESS" -> inProgress++;
                    case "PENDING_REVIEW" -> pendingReview++;
                    default -> { }
                }
                if (isOverdue) overdue++;
                if (!acknowledged.contains(id)) unacknowledged++;
                if (AlertRows.bool(state.get("escalated"))) escalated++;
                if (sev != null && bySeverity.containsKey(sev)) bySeverity.put(sev, AlertRows.intVal(bySeverity.get(sev)) + 1);
            }
            if ("RESOLVED".equals(status)) resolved++;
            if ("OVERRIDDEN".equals(status)) overridden++;
            if (isActive) {
                String ruleCode = str(alert.get("ruleCode"));
                String ruleName = rules.get(ruleKey(ruleCode, str(alert.get("ruleVersion")))) != null
                        ? str(rules.get(ruleKey(ruleCode, str(alert.get("ruleVersion")))).get("ruleName")) : ruleCode;
                int[] rc = ruleCounts.computeIfAbsent(ruleCode, k -> new int[2]);
                rc[0]++;
                if (isOverdue) rc[1]++;
                ruleNames.put(ruleCode, ruleName);
                Map<String, Object> u = new LinkedHashMap<>();
                u.put("alertKey", alert.get("alertId"));
                u.put("severity", sev);
                u.put("status", status);
                u.put("firstSeenAt", AlertTime.iso(alert.get("firstSeenAt")));
                u.put("overdue", isOverdue);
                oldest.add(u);
            }
        }
        oldest.sort(Comparator.comparing((Map<String, Object> m) -> str(m.get("firstSeenAt")) == null ? "~" : str(m.get("firstSeenAt"))));
        if (oldest.size() > 5) oldest = new ArrayList<>(oldest.subList(0, 5));
        List<Map<String, Object>> byRule = new ArrayList<>();
        for (Map.Entry<String, int[]> e : ruleCounts.entrySet()) {
            if (e.getValue()[0] <= 0) continue;
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("ruleCode", e.getKey());
            r.put("ruleName", ruleNames.get(e.getKey()));
            r.put("active", e.getValue()[0]);
            r.put("overdue", e.getValue()[1]);
            byRule.add(r);
        }
        byRule.sort((a, b) -> {
            int c = Integer.compare(AlertRows.intVal(b.get("active")), AlertRows.intVal(a.get("active")));
            return c != 0 ? c : str(a.get("ruleCode")).compareTo(str(b.get("ruleCode")));
        });
        Map<String, Object> rt = new LinkedHashMap<>();
        rt.put("active", active);
        rt.put("open", open);
        rt.put("acknowledged", acknowledgedCount);
        rt.put("inProgress", inProgress);
        rt.put("pendingReview", pendingReview);
        rt.put("overdue", overdue);
        rt.put("unacknowledged", unacknowledged);
        rt.put("escalated", escalated);
        rt.put("bySeverity", bySeverity);
        rt.put("resolved", resolved);
        rt.put("overridden", overridden);
        rt.put("replayExcluded", replayExcluded);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("generatedAt", AlertTime.iso(now));
        data.put("asOf", AlertTime.iso(asOf));
        data.put("realtime", rt);
        if (familyList != null) {
            Map<String, Object> legacyZero = new LinkedHashMap<>();
            legacyZero.put("auditFindingOpen", 0L);
            legacyZero.put("riskAlertOpen", 0L);
            legacyZero.put("supersededExcluded", 0L);
            data.put("legacy", legacyZero);
            data.put("legacyExcludedByFamily", true);
        } else {
            data.put("legacy", legacyViewService.counts(asOf));
        }
        data.put("family", familyList == null ? null : String.join(",", familyList));
        data.put("byRule", byRule);
        data.put("oldestUnhandled", oldest);
        return data;
    }

    public Map<String, Object> rules() {
        return rules(null);
    }

    /** PHASE3-04 C4：rules 可选 family。 */
    public Map<String, Object> rules(String familyRaw) {
        List<String> familyList = parseFamily(familyRaw);
        List<Map<String, Object>> items = new ArrayList<>();
        List<Map<String, Object>> rows = alertMapper.listRules();
        if (rows != null) for (Map<String, Object> r : rows) {
            if (familyList != null && !familyList.contains(str(r.get("family")))) continue;
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("ruleCode", r.get("ruleCode"));
            v.put("ruleVersion", r.get("ruleVersion"));
            v.put("ruleName", r.get("ruleName"));
            v.put("family", r.get("family"));
            v.put("severity", r.get("severity"));
            v.put("triggerType", r.get("triggerType"));
            v.put("subjectType", r.get("subjectType"));
            v.put("params", AlertJson.parse(r.get("paramsJson"), objectMapper));
            v.put("window", r.get("windowJson") == null ? null : AlertJson.parse(r.get("windowJson"), objectMapper));
            v.put("dedupeWindowMinutes", AlertRows.intVal(r.get("dedupeWindowMinutes")));
            v.put("reopenPolicy", r.get("reopenPolicy"));
            v.put("dueMinutes", AlertRows.intVal(r.get("dueMinutes")));
            v.put("closeRequiresResult", AlertRows.bool(r.get("closeRequiresResult")));
            v.put("closeRequiresSecondReview", AlertRows.bool(r.get("closeRequiresSecondReview")));
            v.put("legacyRuleCode", r.get("legacyRuleCode"));
            v.put("legacySuperseded", AlertRows.bool(r.get("legacySuperseded")));
            v.put("enabled", AlertRows.bool(r.get("enabled")));
            v.put("effectiveFrom", AlertTime.iso(r.get("effectiveFrom")));
            items.add(v);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("items", items);
        data.put("asOf", null);
        return data;
    }

    public static Map<String, Object> ruleNode(Map<String, Object> rule, ObjectMapper om) {
        if (rule == null) return null;
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("ruleCode", rule.get("ruleCode"));
        r.put("ruleName", rule.get("ruleName"));
        r.put("ruleVersion", rule.get("ruleVersion"));
        r.put("severity", rule.get("severity"));
        r.put("triggerType", rule.get("triggerType"));
        r.put("params", AlertJson.parse(rule.get("paramsJson"), om));
        r.put("window", rule.get("windowJson") == null ? null : AlertJson.parse(rule.get("windowJson"), om));
        return r;
    }

    public Map<String, Object> evalSkips(String ruleCodeRaw, String reasonCodeRaw, Integer limitRaw, Integer offsetRaw) {
        return evalSkips(ruleCodeRaw, reasonCodeRaw, null, limitRaw, offsetRaw);
    }

    /** PHASE3-04 C4：eval-skips 可选 family。 */
    public Map<String, Object> evalSkips(String ruleCodeRaw, String reasonCodeRaw, String familyRaw,
            Integer limitRaw, Integer offsetRaw) {
        List<String> familyList = parseFamily(familyRaw);
        int limit = limitRaw == null ? 20 : limitRaw;
        if (limit < 1 || limit > 100) throw new BizException(BizErrorCode.BIZ_ERROR, "limit 需在 1-100");
        int offset = offsetRaw == null ? 0 : offsetRaw;
        if (offset < 0) throw new BizException(BizErrorCode.BIZ_ERROR, "offset 不能小于 0");
        String ruleCode = trimToNull(ruleCodeRaw);
        String reasonCode = trimToNull(reasonCodeRaw);
        if (ruleCode != null) ruleCode = ruleCode.toUpperCase(Locale.ROOT);
        if (reasonCode != null) reasonCode = reasonCode.toUpperCase(Locale.ROOT);
        long total = familyList == null ? alertMapper.countEvalSkips(ruleCode, reasonCode)
                : alertMapper.countEvalSkips(ruleCode, reasonCode, familyList);
        List<Map<String, Object>> items = new ArrayList<>();
        List<Map<String, Object>> rows = familyList == null
                ? alertMapper.listEvalSkips(ruleCode, reasonCode, limit, offset)
                : alertMapper.listEvalSkips(ruleCode, reasonCode, familyList, limit, offset);
        if (rows != null) for (Map<String, Object> r : rows) {
            Map<String, Object> v = new LinkedHashMap<>();
            v.put("skipId", r.get("skipId"));
            v.put("ruleCode", r.get("ruleCode"));
            v.put("ruleVersion", r.get("ruleVersion"));
            v.put("eventId", r.get("eventId"));
            v.put("eventType", r.get("eventType"));
            v.put("reasonCode", r.get("reasonCode"));
            v.put("detail", r.get("detail"));
            v.put("occurredAt", AlertTime.iso(r.get("occurredAt")));
            v.put("windowStart", AlertTime.iso(r.get("windowStart")));
            v.put("windowEnd", AlertTime.iso(r.get("windowEnd")));
            v.put("detectedAt", AlertTime.iso(r.get("detectedAt")));
            v.put("runId", r.get("runId"));
            v.put("isReplay", AlertRows.bool(r.get("isReplay")));
            items.add(v);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("items", items);
        data.put("limit", limit);
        data.put("offset", offset);
        data.put("total", total);
        return data;
    }
}
