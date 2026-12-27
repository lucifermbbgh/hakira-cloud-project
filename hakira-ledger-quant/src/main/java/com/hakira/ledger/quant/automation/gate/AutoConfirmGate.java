package com.hakira.ledger.quant.automation.gate;

/** PHASE3-10 AutoConfirmGate 纯判定：按固定 A1→A8 顺序返回稳定原因（null=通过）。 */
public final class AutoConfirmGate {
    private AutoConfirmGate() {}

    public record Facts(boolean experimentOnlyMode, boolean normalMode, boolean decisionDraftRuleNotBackfill,
                        boolean experimentExists, boolean registered, boolean registeredByTradeDate,
                        boolean autoConfirmAllowed, boolean inWindow, boolean stopped, boolean ruleLinked,
                        boolean ruleVersionMatches, boolean preConfirmOk, boolean deadlineOpen) {}

    /** 返回 null 表示通过；否则返回稳定 error_code（在 A1–A8 的固定顺序下首个失败）。 */
    public static String evaluate(Facts f) {
        if (!f.experimentOnlyMode || !f.normalMode) return "AUTO_CONFIRM_NOT_ALLOWED";
        if (!f.decisionDraftRuleNotBackfill) return "AUTO_CONFIRM_NOT_ALLOWED";
        if (!f.experimentExists) return "AUTO_CONFIRM_NO_EXPERIMENT";
        if (!f.registered) return "AUTO_CONFIRM_NOT_REGISTERED";
        if (!f.registeredByTradeDate) return "AUTO_CONFIRM_BEFORE_REGISTRATION";
        if (!f.autoConfirmAllowed) return "AUTO_CONFIRM_NOT_ALLOWED";
        if (!f.inWindow) return "AUTO_CONFIRM_OUT_OF_WINDOW";
        if (f.stopped) return "AUTO_CONFIRM_EXPERIMENT_STOPPED";
        if (!f.ruleLinked) return "AUTO_CONFIRM_STRATEGY_NOT_RULE_LINKED";
        if (!f.ruleVersionMatches) return "AUTO_CONFIRM_STRATEGY_RULE_VERSION_MISMATCH";
        if (!f.deadlineOpen) return "FORMAL_WINDOW_CLOSED";
        if (!f.preConfirmOk) return "FORMAL_GATE_FAILED";
        return null;
    }
}
