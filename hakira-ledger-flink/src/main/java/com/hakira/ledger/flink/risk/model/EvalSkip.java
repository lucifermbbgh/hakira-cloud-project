package com.hakira.ledger.flink.risk.model;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.util.RiskJson;

import java.io.Serializable;

/** alert_eval_skip 记录：超窗迟到 / 必填字段缺失 / 观测失败 / 提交不可见。 */
public class EvalSkip implements Serializable {
    private static final long serialVersionUID = 1L;

    public String ruleCode;
    public String ruleVersion;
    public String eventId;
    public String eventType;
    public String reasonCode;
    public String detail;
    public String occurredAt;
    public String windowStart;
    public String windowEnd;
    public String detectedAt;
    public String runId;
    public boolean isReplay;

    public static EvalSkip of(AlertRuleSpec rule, NormalizedEvent e, long detectedAtMs, String reasonCode, String detail) {
        EvalSkip s = new EvalSkip();
        s.ruleCode = rule.ruleCode;
        s.ruleVersion = rule.ruleVersion;
        s.eventId = e.eventId;
        s.eventType = e.eventType;
        s.reasonCode = reasonCode;
        s.detail = RiskJson.truncate(detail, 500);
        s.occurredAt = e.occurredAt;
        s.detectedAt = FlinkTime.formatEpochMs(detectedAtMs);
        s.isReplay = e.replay;
        return s;
    }

    public static EvalSkip of(AlertRuleSpec rule, String eventId, String eventType, String occurredAt,
                              long detectedAtMs, String reasonCode, String detail, boolean isReplay) {
        EvalSkip s = new EvalSkip();
        s.ruleCode = rule.ruleCode;
        s.ruleVersion = rule.ruleVersion;
        s.eventId = eventId;
        s.eventType = eventType;
        s.reasonCode = reasonCode;
        s.detail = RiskJson.truncate(detail, 500);
        s.occurredAt = occurredAt;
        s.detectedAt = FlinkTime.formatEpochMs(detectedAtMs);
        s.isReplay = isReplay;
        return s;
    }
}
