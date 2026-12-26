package com.hakira.ledger.quant.alert.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.ledger.quant.alert.mapper.AlertEvidenceMapper;
import com.hakira.ledger.quant.alert.mapper.AlertMapper;
import com.hakira.ledger.quant.alert.support.AlertJson;
import com.hakira.ledger.quant.alert.support.AlertRows;
import com.hakira.ledger.quant.alert.support.AlertTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** PHASE3-03 B1 证据链装配（只读）：canonical 事件 + 业务表快照/当前值 + 观测 + 处置；缺失不编造。 */
@Service
@RequiredArgsConstructor
public class AlertEvidenceService {

    private final AlertMapper alertMapper;
    private final AlertEvidenceMapper evidenceMapper;
    private final RealtimeAlertService realtimeAlertService;
    private final ObjectMapper objectMapper;

    private static String str(Object v) { return v == null ? null : String.valueOf(v); }

    @SuppressWarnings("unchecked")
    private static List<Object> listOf(Object raw) {
        if (raw instanceof List) return (List<Object>) raw;
        return List.of();
    }

    public Map<String, Object> evidence(String alertId, String asOfRaw) {
        LocalDateTime now = AlertTime.now();
        LocalDateTime asOf = AlertTime.parseAsOf(asOfRaw, now);
        Map<String, Object> alert = realtimeAlertService.loadAlertForRead(alertId, asOf);
        String ruleCode = str(alert.get("ruleCode"));
        Map<String, Object> rule = alertMapper.selectRule(ruleCode, str(alert.get("ruleVersion")));

        List<Map<String, Object>> occurrences = new ArrayList<>();
        List<Map<String, Object>> occRaw = alertMapper.listOccurrencesAsc(alertId, asOf);
        if (occRaw != null) for (Map<String, Object> o : occRaw) occurrences.add(AlertRows.normalize(o));
        List<Map<String, Object>> dispositionRows = alertMapper.listDispositions(alertId, asOf);
        List<Map<String, Object>> dispositions = new ArrayList<>();
        if (dispositionRows != null) for (Map<String, Object> d : dispositionRows) {
            dispositions.add(RealtimeAlertService.dispositionView(AlertRows.normalize(d)));
        }

        // source events = union(source_event_ids, event_id)，按 occurrence（visible_at 升序）顺序展开
        LinkedHashSet<String> eventIds = new LinkedHashSet<>();
        for (Map<String, Object> o : occurrences) {
            Object parsed = AlertJson.parse(o.get("sourceEventIds"), objectMapper);
            for (Object id : listOf(parsed)) if (id != null) eventIds.add(String.valueOf(id));
            if (o.get("eventId") != null) eventIds.add(String.valueOf(o.get("eventId")));
        }
        Map<String, Map<String, Object>> canonicalById = new HashMap<>();
        if (!eventIds.isEmpty()) {
            List<Map<String, Object>> canon = evidenceMapper.selectSourceEvents(eventIds);
            if (canon != null) for (Map<String, Object> c : canon) {
                Map<String, Object> n = AlertRows.normalize(c);
                canonicalById.put(str(n.get("eventId")), n);
            }
        }
        List<Map<String, Object>> sourceEvents = new ArrayList<>();
        String fillIdFromEvents = null;
        for (String eid : eventIds) {
            Map<String, Object> c = canonicalById.get(eid);
            if (c != null && asOf != null) {
                LocalDateTime cv = AlertTime.toLdt(c.get("visibleAt"));
                if (cv != null && cv.isAfter(asOf)) c = null; // asOf：canonical 不可见 → 按缺失处理（不编造）
            }
            sourceEvents.add(sourceEventView(eid, c));
            if (fillIdFromEvents == null && c != null) {
                Map<String, Object> data = AlertJson.asMap(c.get("dataJson"), objectMapper);
                if (data != null && data.get("fillId") != null) fillIdFromEvents = String.valueOf(data.get("fillId"));
            }
        }

        String orderId = str(alert.get("orderId"));
        String fillId = str(alert.get("fillId"));
        if (fillId == null) fillId = fillIdFromEvents;
        String entryId = str(alert.get("entryId"));
        Map<String, Object> latestObserved = occurrences.isEmpty() ? null
                : AlertJson.asMap(occurrences.get(occurrences.size() - 1).get("observedJson"), objectMapper);
        Map<String, Object> observedAccount = accountObserved(latestObserved);
        String accountId = str(alert.get("accountId"));
        String mainEventId = occurrences.isEmpty() ? null : str(occurrences.get(occurrences.size() - 1).get("eventId"));

        Map<String, Object> order = null;
        Map<String, Object> fill = null;
        Map<String, Object> fees;
        Map<String, Object> voucherLink = null;
        Map<String, Object> voucher = null;
        List<Map<String, Object>> relatedEntries = new ArrayList<>();
        Map<String, Object> currentAccount = null;
        Map<String, Object> consumeLog = null;
        Map<String, Object> outbox = null;
        List<Map<String, Object>> tradeOpsLog = new ArrayList<>();
        List<Map<String, Object>> auditLog = new ArrayList<>();

        if (asOf == null) {
            Map<String, Object> orderRaw = orderId == null ? null : evidenceMapper.selectOrder(orderId);
            Map<String, Object> fillRaw = fillId == null ? null : evidenceMapper.selectFill(fillId);
            if (orderId == null && fillRaw != null) orderId = str(fillRaw.get("orderId"));
            if (orderRaw == null && orderId != null) orderRaw = evidenceMapper.selectOrder(orderId);
            order = businessRow(orderRaw);
            fill = businessRow(fillRaw);
            fees = feesOf(fillRaw);
            if (fees == null) fees = feesFromSourceEvents(sourceEvents);
            Map<String, Object> voucherLinkRaw = fillId == null ? null : evidenceMapper.selectVoucherLink(fillId);
            voucherLink = businessRow(voucherLinkRaw);
            if (entryId == null && voucherLink != null) entryId = str(voucherLink.get("entryId"));
            if (entryId != null) {
                Map<String, Object> vRaw = evidenceMapper.selectVoucher(entryId);
                if (vRaw != null) {
                    LocalDateTime ed = AlertTime.toLdt(vRaw.get("entryDate"));
                    LocalDate entryDate = ed == null ? null : ed.toLocalDate();
                    voucher = businessRow(vRaw);
                    List<Map<String, Object>> lines = entryDate == null ? List.of()
                            : businessRows(evidenceMapper.selectVoucherLines(entryId, entryDate));
                    voucher.put("lines", lines);
                }
            }
            if (voucher != null && voucher.get("voucherNo") != null) {
                relatedEntries = businessRows(evidenceMapper.selectEntriesByVoucherNo(
                        str(voucher.get("voucherNo")), entryId));
            }
            if (accountId != null) {
                currentAccount = businessRow(evidenceMapper.selectAccountCurrent(accountId));
                if (currentAccount != null) currentAccount.put("readAt", AlertTime.iso(now));
            }
            if (mainEventId != null || fillId != null) {
                consumeLog = businessRow(evidenceMapper.selectConsumeLog(mainEventId, fillId));
            }
            if (mainEventId != null) outbox = businessRow(evidenceMapper.selectTradeOutbox(mainEventId));
            LinkedHashSet<String> opIds = new LinkedHashSet<>();
            if (orderId != null) opIds.add(orderId);
            if (fillId != null) opIds.add(fillId);
            if (!opIds.isEmpty()) tradeOpsLog = businessRows(evidenceMapper.selectTradeOpsLog(opIds));
            LinkedHashSet<String> auditIds = new LinkedHashSet<>();
            if (entryId != null) auditIds.add(entryId);
            if (fillId != null) auditIds.add(fillId);
            if (orderId != null) auditIds.add(orderId);
            if (!auditIds.isEmpty()) auditLog = businessRows(evidenceMapper.selectAuditLog(auditIds));
        } else {
            // asOf：不查询任何 current 业务表；current 节点保持 null/空数组（缺失写入 missing，不编造）
            fees = feesFromSourceEvents(sourceEvents);
        }
        Map<String, Object> account = null;
        if (observedAccount != null || currentAccount != null) {
            account = new LinkedHashMap<>();
            account.put("observed", observedAccount);
            account.put("current", currentAccount);
        }

        List<Map<String, Object>> observations = new ArrayList<>();
        for (Map<String, Object> o : occurrences) {
            Map<String, Object> ob = new LinkedHashMap<>();
            ob.put("occurrenceId", o.get("occurrenceId"));
            ob.put("detectedAt", AlertTime.iso(o.get("detectedAt")));
            ob.put("visibleAt", AlertTime.iso(o.get("visibleAt")));
            ob.put("observed", AlertJson.parse(o.get("observedJson"), objectMapper));
            observations.add(ob);
        }

        List<String> missing = new ArrayList<>();
        if (asOf != null) {
            // asOf：current 业务节点不返回 → 作为缺失列出（不泄漏当前值）
            if (alert.get("orderId") != null) missing.add("order");
            if (alert.get("fillId") != null) missing.add("fill");
            if (alert.get("fillId") != null || "FILL_WITHOUT_VOUCHER".equals(ruleCode)) missing.add("voucherLink");
            if (alert.get("entryId") != null) missing.add("voucher");
            if (consumeLog == null) missing.add("consumeLog");
            if (alert.get("accountId") != null && account == null) missing.add("account");
        } else {
            if (alert.get("orderId") != null && order == null) missing.add("order");
            if (alert.get("fillId") != null && fill == null) missing.add("fill");
            if ("FILL_WITHOUT_VOUCHER".equals(ruleCode) && voucherLink == null) missing.add("voucherLink");
            if (entryId != null && voucher == null) missing.add("voucher");
            if (consumeLog == null) missing.add("consumeLog");
            if (alert.get("accountId") != null && account == null) missing.add("account");
        }

        Map<String, Object> subject = new LinkedHashMap<>();
        subject.put("type", alert.get("subjectType"));
        subject.put("id", alert.get("subjectId"));
        subject.put("accountId", alert.get("accountId"));
        subject.put("code", alert.get("code"));
        subject.put("orderId", alert.get("orderId"));
        subject.put("fillId", alert.get("fillId"));
        subject.put("entryId", alert.get("entryId"));

        Object expected;
        Object actual;
        Object actualImpact;
        Object potentialImpact;
        String dataCutoffIso;
        String evidenceAsOfIso;
        if (asOf == null) {
            expected = AlertJson.parse(alert.get("expectedJson"), objectMapper);
            actual = AlertJson.parse(alert.get("actualJson"), objectMapper);
            actualImpact = AlertJson.parse(alert.get("actualImpactJson"), objectMapper);
            potentialImpact = AlertJson.parse(alert.get("potentialImpactJson"), objectMapper);
            dataCutoffIso = AlertTime.iso(alert.get("dataCutoff"));
            evidenceAsOfIso = AlertTime.iso(alert.get("evidenceAsOf"));
        } else {
            expected = latestObserved == null ? null : latestObserved.get("expected");
            actual = latestObserved == null ? null : latestObserved.get("actual");
            actualImpact = latestObserved == null ? null : latestObserved.get("actualImpact");
            potentialImpact = latestObserved == null ? null : latestObserved.get("potentialImpact");
            LocalDateTime maxDetected = null;
            for (Map<String, Object> o : occurrences) {
                LocalDateTime d = AlertTime.toLdt(o.get("detectedAt"));
                if (d != null && (maxDetected == null || d.isAfter(maxDetected))) maxDetected = d;
            }
            dataCutoffIso = AlertTime.iso(maxDetected);
            evidenceAsOfIso = dataCutoffIso;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("alertId", alertId);
        data.put("asOf", AlertTime.iso(asOf));
        data.put("rule", RealtimeAlertService.ruleNode(rule, objectMapper));
        data.put("subject", subject);
        data.put("expected", expected);
        data.put("actual", actual);
        data.put("actualImpact", actualImpact);
        data.put("potentialImpact", potentialImpact);
        data.put("dataCutoff", dataCutoffIso);
        data.put("evidenceAsOf", evidenceAsOfIso);
        data.put("sourceEvents", sourceEvents);
        data.put("order", order);
        data.put("fill", fill);
        data.put("fees", fees);
        data.put("voucherLink", voucherLink);
        data.put("voucher", voucher);
        data.put("relatedEntries", relatedEntries);
        data.put("account", account);
        data.put("consumeLog", consumeLog);
        data.put("outbox", outbox);
        data.put("tradeOpsLog", tradeOpsLog);
        data.put("auditLog", auditLog);
        data.put("observations", observations);
        data.put("dispositions", dispositions);
        data.put("missing", missing);
        return data;
    }

    private Map<String, Object> sourceEventView(String eventId, Map<String, Object> c) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("eventId", eventId);
        if (c == null) {
            v.put("eventType", null);
            v.put("source", null);
            v.put("schemaVersion", null);
            v.put("occurredAt", null);
            v.put("publishedAt", null);
            v.put("receivedAt", null);
            v.put("visibleAt", null);
            v.put("topic", null);
            v.put("partitionNo", null);
            v.put("kafkaOffset", null);
            v.put("tradeDate", null);
            v.put("rawPayloadHash", null);
            v.put("rawPayload", null);
            v.put("data", null);
            v.put("canonicalMissing", true);
            return v;
        }
        v.put("eventType", c.get("eventType"));
        v.put("source", c.get("source"));
        v.put("schemaVersion", c.get("schemaVersion"));
        v.put("occurredAt", AlertTime.iso(c.get("occurredAt")));
        v.put("publishedAt", AlertTime.iso(c.get("publishedAt")));
        v.put("receivedAt", AlertTime.iso(c.get("receivedAt")));
        v.put("visibleAt", AlertTime.iso(c.get("visibleAt")));
        v.put("topic", c.get("topic"));
        v.put("partitionNo", c.get("partitionNo"));
        v.put("kafkaOffset", c.get("kafkaOffset"));
        v.put("tradeDate", c.get("tradeDate") == null ? null : String.valueOf(c.get("tradeDate")));
        v.put("rawPayloadHash", c.get("rawPayloadHash"));
        v.put("rawPayload", c.get("rawPayload"));
        v.put("data", AlertJson.parse(c.get("dataJson"), objectMapper));
        v.put("ingestRunId", c.get("ingestRunId"));
        v.put("eventIdOrigin", c.get("eventIdOrigin"));
        v.put("canonicalMissing", false);
        return v;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> accountObserved(Map<String, Object> observed) {
        if (observed == null) return null;
        for (Object lo : listOf(observed.get("lookups"))) {
            if (lo instanceof Map<?, ?> lm && "trade_account".equals(str(lm.get("table")))) {
                Map<String, Object> obs = new LinkedHashMap<>();
                Object vals = lm.get("values");
                if (vals instanceof Map<?, ?> vm) for (Map.Entry<?, ?> e : vm.entrySet()) obs.put(str(e.getKey()), e.getValue());
                obs.put("observedAt", AlertTime.iso(lm.get("observedAt")));
                return obs;
            }
        }
        return null;
    }

    private Map<String, Object> feesOf(Map<String, Object> fillRaw) {
        if (fillRaw == null) return null;
        return feesMap(fillRaw.get("commission"), fillRaw.get("stampDuty"), fillRaw.get("transferFee"));
    }

    /** fill 缺失时按 asOf 可见的 ORDER_FILLED 事件 data 推导 fees（不查 current 业务表）。 */
    private Map<String, Object> feesFromSourceEvents(List<Map<String, Object>> sourceEvents) {
        if (sourceEvents == null) return null;
        for (int i = sourceEvents.size() - 1; i >= 0; i--) {
            Object d = sourceEvents.get(i).get("data");
            if (d instanceof Map<?, ?> dm) {
                Map<String, Object> f = feesMap(dm.get("commission"), dm.get("stampDuty"), dm.get("transferFee"));
                if (f != null) return f;
            }
        }
        return null;
    }

    private Map<String, Object> feesMap(Object c, Object s, Object t) {
        if (c == null && s == null && t == null) return null;
        BigDecimal bc = dec(c), bs = dec(s), bt = dec(t);
        BigDecimal total = bc.add(bs).add(bt);
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("commission", bc.toPlainString());
        f.put("stampDuty", bs.toPlainString());
        f.put("transferFee", bt.toPlainString());
        f.put("total", total.toPlainString());
        return f;
    }

    private static BigDecimal dec(Object v) {
        if (v == null) return BigDecimal.ZERO;
        if (v instanceof BigDecimal b) return b;
        try { return new BigDecimal(String.valueOf(v)); } catch (Exception e) { return BigDecimal.ZERO; }
    }

    private Map<String, Object> businessRow(Map<String, Object> raw) {
        if (raw == null) return null;
        Map<String, Object> out = new LinkedHashMap<>(raw);
        for (Map.Entry<String, Object> e : out.entrySet()) {
            Object v = e.getValue();
            if (v == null) continue;
            if (v instanceof Timestamp || v instanceof LocalDateTime) e.setValue(AlertTime.iso(v));
            else if (v instanceof java.sql.Date || v instanceof LocalDate) e.setValue(String.valueOf(v));
            else if (v instanceof BigDecimal b) e.setValue(b.toPlainString());
        }
        return out;
    }

    private List<Map<String, Object>> businessRows(List<Map<String, Object>> rows) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (rows != null) for (Map<String, Object> r : rows) out.add(businessRow(r));
        return out;
    }
}
