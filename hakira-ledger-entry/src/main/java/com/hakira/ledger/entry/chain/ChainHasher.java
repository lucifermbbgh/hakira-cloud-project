package com.hakira.ledger.entry.chain;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * PHASE2-07 存证哈希工具：规范化 JSON 载荷哈希 / 叶子哈希 / 区块哈希。
 * <p>
 * 约定：业务载荷用固定字段顺序的 JSON 序列化（Jackson LinkedHashMap），SHA-256 小写 hex；
 * 叶子 = SHA-256(recordType|bizKey|payloadHash)；区块 = SHA-256(height|prevHash|merkleRoot|createdAt|anchorType|period|itemCount|note)。
 */
public final class ChainHasher {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final HexFormat HEX = HexFormat.of();
    /** 创世块前驱哈希 */
    public static final String GENESIS_PREV = "0".repeat(64);

    private ChainHasher() {
    }

    public static String sha256(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HEX.formatHex(md.digest((text == null ? "" : text).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    /** 金额统一 2 位小数字符串（避免 100.0 与 100.00 哈希不同）。 */
    public static String amount(Object value) {
        if (value == null) {
            return "0.00";
        }
        return new BigDecimal(String.valueOf(value)).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    /** 凭证载荷：头 + 分录（含辅助核算）规范化 JSON 的 SHA-256。 */
    public static String voucherPayloadHash(Map<String, Object> header,
                                           List<Map<String, Object>> lines,
                                           List<Map<String, Object>> aux) {
        Map<Integer, List<String>> auxByLine = new LinkedHashMap<>();
        if (aux != null) {
            for (Map<String, Object> a : aux) {
                int lineNo = intOf(a.get("lineNo"));
                auxByLine.computeIfAbsent(lineNo, k -> new ArrayList<>())
                        .add(str(a.get("dimensionCode")) + "=" + str(a.get("valueCode")));
            }
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("entryId", str(header.get("entryId")));
        m.put("entryDate", str(header.get("entryDate")));
        m.put("voucherNo", str(header.get("voucherNo")));
        m.put("description", str(header.get("description")));
        // status 不参与哈希：POSTED→REVERSED/VOID 等属于合法状态流转，不能误报为篡改
        m.put("totalDebit", amount(header.get("totalDebit")));
        m.put("totalCredit", amount(header.get("totalCredit")));
        List<Map<String, Object>> ls = new ArrayList<>();
        if (lines != null) {
            for (Map<String, Object> line : lines) {
                int lineNo = intOf(line.get("lineNo"));
                Map<String, Object> lm = new LinkedHashMap<>();
                lm.put("lineNo", lineNo);
                lm.put("subjectCode", str(line.get("subjectCode")));
                lm.put("subjectName", str(line.get("subjectName")));
                lm.put("description", str(line.get("description")));
                lm.put("debit", amount(line.get("debitAmount")));
                lm.put("credit", amount(line.get("creditAmount")));
                lm.put("aux", auxByLine.getOrDefault(lineNo, Collections.emptyList()));
                ls.add(lm);
            }
        }
        m.put("lines", ls);
        return sha256(toJson(m));
    }

    /** 审计事件载荷哈希。 */
    public static String auditPayloadHash(Map<String, Object> log) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("logId", str(log.get("logId")));
        m.put("operation", str(log.get("operation")));
        m.put("operator", str(log.get("operator")));
        m.put("entityType", str(log.get("entityType")));
        m.put("entityId", str(log.get("entityId")));
        m.put("detail", str(log.get("detail")));
        m.put("createTime", str(log.get("createTime")));
        return sha256(toJson(m));
    }

    /** 期间快照载荷哈希（期间/状态/结账时间/凭证数/借贷合计）。 */
    public static String periodPayloadHash(Map<String, Object> period, Map<String, Object> summary) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("period", str(period.get("period")));
        m.put("status", str(period.get("status")));
        m.put("closedAt", str(period.get("closedAt")));
        m.put("voucherCount", summary == null ? 0 : intOf(summary.get("cnt")));
        m.put("totalDebit", amount(summary == null ? null : summary.get("totalDebit")));
        m.put("totalCredit", amount(summary == null ? null : summary.get("totalCredit")));
        return sha256(toJson(m));
    }

    public static String leafHash(String recordType, String bizKey, String payloadHash) {
        return sha256(recordType + "|" + bizKey + "|" + payloadHash);
    }

    public static String blockHash(long height, String prevHash, String merkleRoot, String createdAt,
                                   String anchorType, String period, int itemCount, String note) {
        return sha256(height + "|" + prevHash + "|" + merkleRoot + "|" + createdAt + "|" + anchorType
                + "|" + (period == null ? "" : period) + "|" + itemCount + "|" + (note == null ? "" : note));
    }

    private static String toJson(Object value) {
        try {
            return MAPPER.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("存证载荷序列化失败", e);
        }
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static int intOf(Object o) {
        if (o == null) {
            return 0;
        }
        if (o instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(o));
        } catch (Exception e) {
            return 0;
        }
    }
}
