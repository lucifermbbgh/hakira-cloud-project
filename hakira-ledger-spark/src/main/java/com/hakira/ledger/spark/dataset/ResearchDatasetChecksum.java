package com.hakira.ledger.spark.dataset;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/** RESEARCH_DS_COMPONENT_V1 / RESEARCH_DATASET_V1 行协议与 SHA-256（详设 v1.2 §4.2）。 */
public final class ResearchDatasetChecksum {
    private ResearchDatasetChecksum() {}

    /** NULL 的行协议 token：反斜杠 + N，两个字符。 */
    public static final String NULL_TOKEN = "\\N";

    public record ComponentHash(String componentType, long rowCount, String checksum) {}

    public static String decimal(BigDecimal v) {
        return v == null ? NULL_TOKEN : v.toPlainString();
    }

    public static String text(String v) {
        return v == null ? NULL_TOKEN : v;
    }

    public static String date(LocalDate d) {
        return d == null ? NULL_TOKEN : d.toString();
    }

    public static String number(Long v) {
        return v == null ? NULL_TOKEN : Long.toString(v);
    }

    public static String number(Integer v) {
        return v == null ? NULL_TOKEN : Integer.toString(v);
    }

    public static String dailyBarLine(ResearchDatasetRows.DailyBarRow r) {
        return String.join("|",
                text(r.code()), date(r.tradeDate()), decimal(r.open()), decimal(r.high()), decimal(r.low()),
                decimal(r.close()), decimal(r.preClose()), number(r.volume()), decimal(r.amount()),
                decimal(r.turnoverRate()), text(r.tradeStatus()));
    }

    public static String calendarLine(ResearchDatasetRows.CalendarRow r) {
        return String.join("|",
                date(r.tradeDate()), date(r.prevTradeDate()), date(r.nextTradeDate()), number(r.isOpen()));
    }

    public static String indexBarLine(ResearchDatasetRows.IndexBarRow r) {
        return String.join("|",
                text(r.indexCode()), date(r.tradeDate()), decimal(r.open()), decimal(r.high()), decimal(r.low()),
                decimal(r.close()), number(r.volume()), decimal(r.amount()));
    }

    public static String componentHeader(String componentType, LocalDate from, LocalDate to) {
        return ResearchDatasetConstants.COMPONENT_CHECKSUM_VERSION + "|" + componentType + "|" + from + "|" + to;
    }

    /** 逐组件流式哈希：构造时写入版本/组件/日期头；每行 LF 结尾，最后一行同样有 LF。 */
    public static final class ComponentHasher {
        private final String componentType;
        private final MessageDigest digest;

        public ComponentHasher(String componentType, LocalDate from, LocalDate to) {
            this.componentType = componentType;
            this.digest = newDigest();
            addLine(componentHeader(componentType, from, to));
        }

        public void addLine(String line) {
            digest.update(line.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) '\n');
        }

        public void addDailyBar(ResearchDatasetRows.DailyBarRow r) { addLine(dailyBarLine(r)); }
        public void addCalendar(ResearchDatasetRows.CalendarRow r) { addLine(calendarLine(r)); }
        public void addIndexBar(ResearchDatasetRows.IndexBarRow r) { addLine(indexBarLine(r)); }

        public String componentType() { return componentType; }

        /** 返回 64 位小写 hex；调用后 digest 重置（同一实例只取一次）。 */
        public String hex() {
            return toHex(digest.digest());
        }
    }

    public static ComponentHasher hasher(String componentType, LocalDate from, LocalDate to) {
        return new ComponentHasher(componentType, from, to);
    }

    /** 整体协议文本（component 行按 componentType 字典序；LF 结尾）。 */
    public static String overallText(LocalDate asOf, LocalDate from, LocalDate to,
                                     Collection<ComponentHash> components) {
        List<ComponentHash> sorted = new ArrayList<>(components);
        sorted.sort(Comparator.comparing(ComponentHash::componentType));
        StringBuilder sb = new StringBuilder();
        sb.append(ResearchDatasetConstants.CHECKSUM_VERSION).append('\n');
        sb.append("datasetCode=").append(ResearchDatasetConstants.DATASET_CODE).append('\n');
        sb.append("scope=").append(ResearchDatasetConstants.DATASET_SCOPE).append('\n');
        sb.append("asOfDate=").append(asOf).append('\n');
        sb.append("dateFrom=").append(from).append('\n');
        sb.append("dateTo=").append(to).append('\n');
        for (ComponentHash h : sorted) {
            sb.append("component|").append(h.componentType()).append('|')
                    .append(h.rowCount()).append('|').append(h.checksum()).append('\n');
        }
        return sb.toString();
    }

    public static String overallChecksum(LocalDate asOf, LocalDate from, LocalDate to,
                                         Collection<ComponentHash> components) {
        return sha256Hex(overallText(asOf, from, to, components));
    }

    public static String sha256Hex(String text) {
        MessageDigest md = newDigest();
        return toHex(md.digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    public static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static MessageDigest newDigest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
