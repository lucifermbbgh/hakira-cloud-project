package com.hakira.ledger.flink.risk.function;

import com.hakira.ledger.flink.risk.model.EvalSkip;
import org.apache.flink.util.OutputTag;

/** B1 算子共享的 side output 标签（alert_eval_skip）。 */
public final class RiskTags {
    private RiskTags() {}

    public static final OutputTag<EvalSkip> SKIP_TAG = new OutputTag<EvalSkip>("b1-eval-skip") {};
}
