package com.hakira.ledger.flink.risk.model;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/** 单个窗口的聚合状态（含 seenEventIds 聚合幂等与 5000 上限）。 */
public class WindowAgg implements Serializable {
    private static final long serialVersionUID = 1L;
    public static final int MAX_SEEN_EVENT_IDS = 5000;

    public long windowStartMs;
    public long windowEndMs;
    public String windowKey;
    public int count;
    public String amountSum = "0";
    public boolean fired;
    public boolean truncated;
    public LinkedHashSet<String> seenEventIds = new LinkedHashSet<>();

    public WindowAgg() {}

    public WindowAgg(long windowStartMs, long windowEndMs, String windowKey) {
        this.windowStartMs = windowStartMs;
        this.windowEndMs = windowEndMs;
        this.windowKey = windowKey;
    }

    public enum OfferOutcome { ADDED, DUPLICATE, TRUNCATED }

    public OfferOutcome offer(String eventId) {
        if (eventId == null) return OfferOutcome.DUPLICATE;
        if (seenEventIds.contains(eventId)) return OfferOutcome.DUPLICATE;
        if (seenEventIds.size() >= MAX_SEEN_EVENT_IDS) {
            truncated = true;
            return OfferOutcome.TRUNCATED;
        }
        seenEventIds.add(eventId);
        return OfferOutcome.ADDED;
    }

    /** eventId 幂等 + count/sum 累加（amount 为 null 时只计数）。 */
    public OfferOutcome accept(String eventId, BigDecimal amount) {
        OfferOutcome o = offer(eventId);
        if (o != OfferOutcome.ADDED) return o;
        count++;
        if (amount != null) amountSum = new BigDecimal(amountSum).add(amount).toPlainString();
        return OfferOutcome.ADDED;
    }

    public BigDecimal amountSumDecimal() { return new BigDecimal(amountSum); }

    public List<String> firstEventIds(int max) {
        List<String> out = new ArrayList<>();
        for (String id : seenEventIds) {
            if (out.size() >= max) break;
            out.add(id);
        }
        return out;
    }
}
