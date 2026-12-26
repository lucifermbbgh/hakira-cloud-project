package com.hakira.ledger.spark.b3;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/** B3 流批对账差异原因纯函数分类（v1.1：live canonical / live skip 排除 replay）。 */
public final class ReconcileClassifier {
    private ReconcileClassifier() {}

    public static final String BIG_AMOUNT = "BIG_AMOUNT";
    public static final String FILL_WITHOUT_VOUCHER = "FILL_WITHOUT_VOUCHER";
    public static final String NEGATIVE_CASH = "NEGATIVE_CASH";

    public static final String REPLAY_ONLY_EVENT = "REPLAY_ONLY_EVENT";
    public static final String STREAM_LIVE_NOT_STARTED = "STREAM_LIVE_NOT_STARTED";
    public static final String NO_ORDER_FILLED_EVENT = "NO_ORDER_FILLED_EVENT";
    public static final String BEFORE_LIVE_START = "BEFORE_LIVE_START";
    public static final String GRACE_PENDING = "GRACE_PENDING";
    public static final String STREAM_EVAL_SKIPPED = "STREAM_EVAL_SKIPPED";
    public static final String EVENT_TRIGGERED_ONLY = "EVENT_TRIGGERED_ONLY";
    public static final String BATCH_SUBJECT_MISSING = "BATCH_SUBJECT_MISSING";
    public static final String STATE_CHANGED_AFTER_STREAM = "STATE_CHANGED_AFTER_STREAM";
    public static final String UNEXPLAINED = "UNEXPLAINED";

    public static final List<String> OVERLAP_RULES = List.of(BIG_AMOUNT, FILL_WITHOUT_VOUCHER, NEGATIVE_CASH);

    public record EventFact(String eventId, LocalDateTime visibleAt, boolean replay) {}
    public record Decision(String reasonCode, boolean explained) {}
    public enum CurrentState { MISSING, PREDICATE_FALSE, PREDICATE_TRUE }

    /** BATCH_ONLY 分类：顺序与详设 §6.3 表一致（先 REPLAY_ONLY，再 live 未启动）。 */
    public static Decision classifyBatchOnly(String rule, List<EventFact> liveEvents, List<EventFact> replayEvents,
                                             LocalDateTime cutoff, LocalDateTime firstLiveStart,
                                             long graceMs, Set<String> skippedEventIds) {
        boolean liveEmpty = liveEvents == null || liveEvents.isEmpty();
        boolean replayEmpty = replayEvents == null || replayEvents.isEmpty();
        if (liveEmpty && !replayEmpty) return d(REPLAY_ONLY_EVENT);
        if (firstLiveStart == null) return d(STREAM_LIVE_NOT_STARTED);
        if (liveEmpty) {
            return d(NEGATIVE_CASH.equals(rule) ? EVENT_TRIGGERED_ONLY : NO_ORDER_FILLED_EVENT);
        }
        boolean allBefore = true; LocalDateTime minVisible = null;
        for (EventFact e : liveEvents) {
            if (!e.visibleAt().isBefore(firstLiveStart)) allBefore = false;
            if (minVisible == null || e.visibleAt().isBefore(minVisible)) minVisible = e.visibleAt();
        }
        if (allBefore) return d(BEFORE_LIVE_START);
        if (FILL_WITHOUT_VOUCHER.equals(rule) && minVisible != null
                && minVisible.isAfter(cutoff.minusNanos(graceMs * 1_000_000L))) {
            return d(GRACE_PENDING);
        }
        if (skippedEventIds != null && !skippedEventIds.isEmpty()) {
            for (EventFact e : liveEvents) if (skippedEventIds.contains(e.eventId())) return d(STREAM_EVAL_SKIPPED);
        }
        return new Decision(UNEXPLAINED, false);
    }

    public static Decision classifyStreamOnly(CurrentState state) {
        if (state == CurrentState.MISSING) return d(BATCH_SUBJECT_MISSING);
        if (state == CurrentState.PREDICATE_FALSE) return d(STATE_CHANGED_AFTER_STREAM);
        return new Decision(UNEXPLAINED, false);
    }

    public static String explanation(String reasonCode) {
        switch (reasonCode) {
            case REPLAY_ONLY_EVENT: return "仅 canonical is_replay=1 的 ORDER_FILLED，无 live 事件/告警；不视作 live 触发";
            case STREAM_LIVE_NOT_STARTED: return "无 B1 LIVE 作业启动记录（STREAM_RISK_REVIEW / LIVE）";
            case NO_ORDER_FILLED_EVENT: return "观测截止前无 live canonical ORDER_FILLED 事件（该 T 日/对象）";
            case BEFORE_LIVE_START: return "相关 live canonical 事件全部早于 B1 LIVE 首次启动";
            case GRACE_PENDING: return "全部相关 live ORDER_FILLED 仍在宽限期内（graceMs 未到）";
            case STREAM_EVAL_SKIPPED: return "B1 存在 live alert_eval_skip 记录（见 skip 证据）";
            case EVENT_TRIGGERED_ONLY: return "无 live ORDER_FILLED 触发事件；B1 仅在 ORDER_FILLED 后观测";
            case BATCH_SUBJECT_MISSING: return "当前业务表无此主体（fill/account 不存在）";
            case STATE_CHANGED_AFTER_STREAM: return "流上曾命中，但当前业务态已不满足批谓词";
            default: return "无已知确定性解释，需人工查证";
        }
    }

    public static String overallStatus(int diffCount, int unexplainedCount) {
        if (diffCount == 0) return "CONSISTENT";
        if (unexplainedCount > 0) return "NEEDS_REVIEW";
        return "EXPLAINED";
    }

    public static String overallStatusForAll(List<String> ruleStatuses) {
        if (ruleStatuses.stream().allMatch("CONSISTENT"::equals)) return "CONSISTENT";
        return ruleStatuses.stream().anyMatch("NEEDS_REVIEW"::equals) ? "NEEDS_REVIEW" : "EXPLAINED";
    }

    private static Decision d(String reason) { return new Decision(reason, true); }
}
