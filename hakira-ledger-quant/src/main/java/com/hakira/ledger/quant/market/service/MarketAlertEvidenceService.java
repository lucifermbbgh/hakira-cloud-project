package com.hakira.ledger.quant.market.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.alert.mapper.AlertMapper;
import com.hakira.ledger.quant.alert.service.RealtimeAlertService;
import com.hakira.ledger.quant.alert.support.AlertJson;
import com.hakira.ledger.quant.alert.support.AlertRows;
import com.hakira.ledger.quant.alert.support.AlertTime;
import com.hakira.ledger.quant.market.mapper.MarketQuoteMapper;
import com.hakira.ledger.quant.market.security.MarketPermission;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE3-04 B2 market 告警证据（occurrences/quotes/canonical/dispositions/suppressions；asOf 只读）。 */
@Service
@RequiredArgsConstructor
public class MarketAlertEvidenceService {
    private final AlertMapper alertMapper;
    private final MarketQuoteMapper quoteMapper;
    private final MarketWatchlistService watchlistService;
    private final ObjectMapper objectMapper;
    private final Clock marketClock;

    private static String str(Object v) { return v == null ? null : String.valueOf(v); }

    private static Map<String, Object> canonicalView(Map<String, Object> c) {
        if (c == null) return null;
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("eventId", c.get("eventId"));
        v.put("type", c.get("eventType"));
        v.put("source", c.get("source"));
        v.put("occurredAt", AlertTime.iso(c.get("occurredAt")));
        v.put("receivedAt", AlertTime.iso(c.get("receivedAt")));
        v.put("visibleAt", AlertTime.iso(c.get("visibleAt")));
        v.put("topic", c.get("topic"));
        v.put("partition", c.get("partitionNo"));
        v.put("offset", c.get("kafkaOffset"));
        return v;
    }

    public Map<String, Object> evidence(String alertId, String asOfRaw, Integer occurrenceLimitRaw,
            String roles) {
        MarketPermission.requireAlertView(roles);
        LocalDateTime now = MarketSupport.now(marketClock);
        LocalDateTime asOf = AlertTime.parseAsOf(asOfRaw, now);
        int limit = occurrenceLimitRaw == null ? 20 : occurrenceLimitRaw;
        if (limit < 1 || limit > 100) throw new BizException(BizErrorCode.BIZ_ERROR, "occurrenceLimit 需在 1-100");
        Map<String, Object> alert = alertMapper.selectAlert(alertId);
        if (alert == null) throw new BizException(BizErrorCode.BIZ_ERROR, "告警不存在: " + alertId);
        String ruleCode = str(alert.get("ruleCode"));
        Map<String, Object> rule = alertMapper.selectRule(ruleCode, str(alert.get("ruleVersion")));
        if (rule == null || !"MARKET_QUOTE".equals(str(rule.get("family")))) {
            throw new BizException(BizErrorCode.BIZ_ERROR,
                    "该告警不是行情异动告警，请使用 /quant/realtime/alerts/{id}/evidence");
        }
        if (asOf != null) {
            LocalDateTime created = AlertTime.toLdt(alert.get("createdAt"));
            if (created != null && created.isAfter(asOf)) throw new BizException(BizErrorCode.BIZ_ERROR, "告警不存在: " + alertId);
        }

        List<Map<String, Object>> occRows = alertMapper.listOccurrences(alertId, limit, asOf);
        List<Map<String, Object>> occurrences = new ArrayList<>();
        Map<String, String> eventCode = new LinkedHashMap<>();
        Map<String, Object> latestObserved = null;
        if (occRows != null) for (Map<String, Object> raw : occRows) {
            Map<String, Object> o = AlertRows.normalize(raw);
            Object obs = AlertJson.parse(o.get("observedJson"), objectMapper);
            Map<String, Object> ov = new LinkedHashMap<>();
            ov.put("occurrenceId", o.get("occurrenceId"));
            ov.put("ruleCode", o.get("ruleCode"));
            ov.put("occurrenceKey", o.get("occurrenceKey"));
            ov.put("eventId", o.get("eventId"));
            ov.put("occurredAt", AlertTime.iso(o.get("occurredAt")));
            ov.put("publishedAt", AlertTime.iso(o.get("publishedAt")));
            ov.put("receivedAt", AlertTime.iso(o.get("receivedAt")));
            ov.put("detectedAt", AlertTime.iso(o.get("detectedAt")));
            ov.put("visibleAt", AlertTime.iso(o.get("visibleAt")));
            ov.put("windowStart", AlertTime.iso(o.get("windowStart")));
            ov.put("windowEnd", AlertTime.iso(o.get("windowEnd")));
            ov.put("isReplay", AlertRows.bool(o.get("isReplay")));
            ov.put("lateArrival", AlertRows.bool(o.get("lateArrival")));
            ov.put("observed", obs);
            occurrences.add(ov);
            if (latestObserved == null && obs instanceof Map<?, ?> om) latestObserved = castMap(om);
            if (o.get("eventId") != null && obs instanceof Map<?, ?> om) {
                Object q = om.get("quote");
                if (q instanceof Map<?, ?> qm && qm.get("code") != null) eventCode.put(str(o.get("eventId")), str(qm.get("code")));
            }
        }

        Map<String, Object> quotesMap = new LinkedHashMap<>();
        Set<String> allMissing = new LinkedHashSet<>();
        for (Map<String, Object> o : occurrences) {
            String eventId = str(o.get("eventId"));
            if (eventId == null || quotesMap.containsKey(eventId)) continue;
            Map<String, Object> snapRaw = quoteMapper.selectSnapshotByEventId(eventId, asOf);
            Map<String, Object> canonRaw = quoteMapper.selectCanonicalEvent(eventId);
            if (canonRaw != null && asOf != null) {
                LocalDateTime cv = AlertTime.toLdt(canonRaw.get("visibleAt"));
                if (cv != null && cv.isAfter(asOf)) canonRaw = null;
            }
            List<String> qm = new ArrayList<>();
            if (snapRaw == null) qm.add("snapshot");
            if (canonRaw == null) qm.add("canonical");
            allMissing.addAll(qm);
            Map<String, Object> q = new LinkedHashMap<>();
            q.put("eventId", eventId);
            String code = snapRaw != null ? str(snapRaw.get("code")) : eventCode.getOrDefault(eventId, str(alert.get("code")));
            q.put("code", code);
            q.put("snapshot", MarketSupport.snapshotView(snapRaw));
            q.put("canonical", canonicalView(canonRaw));
            q.put("canonicalMissing", canonRaw == null);
            q.put("missing", qm);
            quotesMap.put(eventId, q);
        }

        List<Map<String, Object>> dispositions = new ArrayList<>();
        List<Map<String, Object>> dispositionRows = alertMapper.listDispositions(alertId, asOf);
        if (dispositionRows != null) for (Map<String, Object> d : dispositionRows) {
            dispositions.add(RealtimeAlertService.dispositionView(AlertRows.normalize(d)));
        }
        List<Map<String, Object>> suppressions = new ArrayList<>();
        List<Map<String, Object>> suppressionRows = alertMapper.listSuppressions(alertId, asOf);
        if (suppressionRows != null) for (Map<String, Object> s : suppressionRows) {
            suppressions.add(RealtimeAlertService.suppressionView(s));
        }

        Object scopeAtEval = latestObserved == null ? null : latestObserved.get("scope");
        Object positionsAtEval = latestObserved == null ? null : latestObserved.get("positions");
        if (latestObserved == null) allMissing.add("occurrences");
        else {
            if (!latestObserved.containsKey("scope")) allMissing.add("scope");
            if (!latestObserved.containsKey("positions")) allMissing.add("positions");
            if (!latestObserved.containsKey("quote")) allMissing.add("quote");
        }

        Map<String, Object> current = null;
        if (asOf == null && alert.get("code") != null) {
            current = watchlistService.currentContext(str(alert.get("code")));
        }

        String dataCutoffIso;
        String evidenceAsOfIso;
        if (asOf != null) {
            Map<String, Object> agg = alertMapper.occurrenceAgg(alertId, asOf);
            LocalDateTime md = agg == null ? null : AlertTime.toLdt(agg.get("maxDetectedAt"));
            dataCutoffIso = AlertTime.iso(md);
            evidenceAsOfIso = dataCutoffIso;
        } else {
            dataCutoffIso = AlertTime.iso(alert.get("dataCutoff"));
            evidenceAsOfIso = AlertTime.iso(alert.get("evidenceAsOf"));
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("alertId", alertId);
        data.put("alertKey", alertId);
        data.put("family", "MARKET_QUOTE");
        Map<String, Object> ruleNode = new LinkedHashMap<>();
        ruleNode.put("ruleCode", rule.get("ruleCode"));
        ruleNode.put("ruleVersion", rule.get("ruleVersion"));
        ruleNode.put("ruleName", rule.get("ruleName"));
        ruleNode.put("family", rule.get("family"));
        ruleNode.put("severity", rule.get("severity"));
        ruleNode.put("params", AlertJson.parse(rule.get("paramsJson"), objectMapper));
        data.put("rule", ruleNode);
        data.put("shared", false);
        data.put("occurrences", occurrences);
        data.put("quotes", new ArrayList<>(quotesMap.values()));
        data.put("scopeAtEval", scopeAtEval);
        data.put("positionsAtEval", positionsAtEval);
        data.put("current", current);
        data.put("dispositions", dispositions);
        data.put("suppressions", suppressions);
        data.put("missing", new ArrayList<>(allMissing));
        List<String> notes = new ArrayList<>();
        notes.add(MarketSupport.NOTICE_EVIDENCE);
        data.put("notes", notes);
        data.put("dataAsOf", dataCutoffIso);
        data.put("evidenceAsOf", evidenceAsOfIso);
        data.put("asOf", AlertTime.iso(asOf));
        data.put("generatedAt", AlertTime.iso(now));
        return data;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> m) { return (Map<String, Object>) m; }
}
