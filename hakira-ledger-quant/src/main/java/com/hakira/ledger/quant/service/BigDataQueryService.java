package com.hakira.ledger.quant.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.mapper.BigDataQueryMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-02 B0 只读 API 服务（QUANT_VIEW）：账本/事件/DLQ/质量/快照/pipeline。 */
@Service
@RequiredArgsConstructor
public class BigDataQueryService {

    private static final DateTimeFormatter ISO_MS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS");
    private final BigDataQueryMapper mapper;
    private final ObjectMapper objectMapper;

    public static int clampLimit(Integer limit) {
        if (limit == null) return 20;
        if (limit < 1) return 1;
        return Math.min(limit, 100);
    }

    private static String checkDate(String s, String field) {
        if (s == null || s.isBlank()) return null;
        try {
            return LocalDate.parse(s.trim()).toString();
        } catch (Exception e) {
            throw new BizException(BizErrorCode.BIZ_ERROR, field + " 格式应为 yyyy-MM-dd");
        }
    }

    private static String camel(String key) {
        StringBuilder sb = new StringBuilder();
        boolean upper = false;
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (c == '_') { upper = true; continue; }
            sb.append(upper ? Character.toUpperCase(c) : c);
            upper = false;
        }
        return sb.toString();
    }

    private Map<String, Object> row(Map<String, Object> src) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (src == null) return out;
        for (Map.Entry<String, Object> en : src.entrySet()) {
            String k = camel(en.getKey());
            Object v = en.getValue();
            if (v instanceof Timestamp) {
                v = ((Timestamp) v).toLocalDateTime().format(ISO_MS);
            } else if (v instanceof LocalDateTime) {
                v = ((LocalDateTime) v).format(ISO_MS);
            } else if (v instanceof Date) {
                v = ((Date) v).toLocalDate().toString();
            } else if (v instanceof LocalDate) {
                v = v.toString();
            }
            if ("isStale".equals(k)) {
                out.put("stale", v instanceof Number && ((Number) v).intValue() == 1);
                continue;
            }
            if ("lateArrival".equals(k) || "isReplay".equals(k)) {
                out.put(k, v instanceof Number && ((Number) v).intValue() == 1);
                continue;
            }
            out.put(k, v);
        }
        out.remove("rn");
        return out;
    }

    private List<Map<String, Object>> rows(List<Map<String, Object>> list) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (list != null) for (Map<String, Object> r : list) out.add(row(r));
        return out;
    }

    private Object parseJson(Object raw) {
        if (raw instanceof String) {
            String s = ((String) raw).trim();
            if (s.startsWith("{") || s.startsWith("[")) {
                try {
                    return objectMapper.readValue(s, Object.class);
                } catch (Exception ignored) {
                    return raw;
                }
            }
        }
        return raw;
    }

    private void jsonField(Map<String, Object> out, String key) {
        if (out.containsKey(key)) out.put(key, parseJson(out.get(key)));
    }

    private void jsonFieldRename(Map<String, Object> out, String from, String to) {
        if (out.containsKey(from)) {
            out.put(to, parseJson(out.remove(from)));
        }
    }

    private Map<String, Object> listData(List<Map<String, Object>> items, int limit, long total) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("items", items);
        data.put("limit", limit);
        data.put("total", total);
        return data;
    }

    public List<Map<String, Object>> streamJobs() {
        return rows(mapper.streamJobs());
    }

    public Map<String, Object> streamRuns(String jobCode, String status, Integer limit) {
        int lim = clampLimit(limit);
        List<Map<String, Object>> items = rows(mapper.streamRuns(jobCode, status, lim));
        return listData(items, lim, mapper.countStreamRuns(jobCode, status));
    }

    public Map<String, Object> streamRunDetail(String runId) {
        Map<String, Object> m = mapper.streamRun(runId);
        if (m == null) throw new BizException(BizErrorCode.BIZ_ERROR, "运行记录不存在: " + runId);
        Map<String, Object> out = row(m);
        jsonField(out, "inputFromOffsets");
        jsonField(out, "inputToOffsets");
        jsonField(out, "committedOffsets");
        jsonFieldRename(out, "metricsJson", "metrics");
        return out;
    }

    public Map<String, Object> streamEventDetail(String eventId) {
        Map<String, Object> m = mapper.streamEvent(eventId);
        if (m == null) throw new BizException(BizErrorCode.BIZ_ERROR, "事件不存在: " + eventId);
        Map<String, Object> out = row(m);
        jsonFieldRename(out, "dataJson", "data");
        out.put("lineage", rows(mapper.lineage("EVENT", eventId)));
        return out;
    }

    public Map<String, Object> dlqList(String status, Integer limit) {
        String st = (status == null || status.isBlank()) ? "OPEN" : status.trim();
        int lim = clampLimit(limit);
        return listData(rows(mapper.dlq(st, lim)), lim, mapper.countDlq(st));
    }

    public Map<String, Object> snapshots(String type, String tradeDate, Integer limit) {
        String td = checkDate(tradeDate, "tradeDate");
        int lim = clampLimit(limit);
        return listData(rows(mapper.snapshots(type, td, lim)), lim, mapper.countSnapshots(type, td));
    }

    public Map<String, Object> snapshotDetail(String snapshotId) {
        Map<String, Object> m = mapper.snapshot(snapshotId);
        if (m == null) throw new BizException(BizErrorCode.BIZ_ERROR, "快照不存在: " + snapshotId);
        Map<String, Object> out = row(m);
        jsonField(out, "sourceRefsJson");
        out.put("lineage", rows(mapper.lineage("SNAPSHOT", snapshotId)));
        return out;
    }

    public Map<String, Object> quality(String dataset, String targetDate, Integer limit) {
        String td = checkDate(targetDate, "targetDate");
        int lim = clampLimit(limit);
        return listData(rows(mapper.quality(dataset, td, lim)), lim, mapper.countQuality(dataset, td));
    }

    public Map<String, Object> pipelineRuns(String definitionId, String tradeDate, Integer limit) {
        String td = checkDate(tradeDate, "tradeDate");
        int lim = clampLimit(limit);
        return listData(rows(mapper.pipelineRuns(definitionId, td, lim)), lim, mapper.countPipelineRuns(definitionId, td));
    }

    public Map<String, Object> pipelineRunDetail(String runId) {
        Map<String, Object> m = mapper.pipelineRun(runId);
        if (m == null) throw new BizException(BizErrorCode.BIZ_ERROR, "流水线运行不存在: " + runId);
        Map<String, Object> out = row(m);
        List<Map<String, Object>> attempts = rows(mapper.pipelineAttempts(runId));
        for (Map<String, Object> a : attempts) {
            jsonFieldRename(a, "metricsJson", "metrics");
            jsonField(a, "inputSnapshotIds");
        }
        out.put("attempts", attempts);
        return out;
    }
}
