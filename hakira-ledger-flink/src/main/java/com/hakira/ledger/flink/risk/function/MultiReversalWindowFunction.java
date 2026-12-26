package com.hakira.ledger.flink.risk.function;

import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.metrics.RiskMetrics;

/** MULTI_REVERSAL_5M：keyed by entryId(entityId)；5m 窗口，lateness 60s，REVERSE_ENTRY ≥2。 */
public class MultiReversalWindowFunction extends AbstractSingleWindowFunction {
    private static final long serialVersionUID = 1L;

    public MultiReversalWindowFunction(RiskRunLedger ledger, RiskMetrics metrics) {
        super("MULTI_REVERSAL_5M", "b1-multi-reversal-windows", ledger, metrics);
    }
}
