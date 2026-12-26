package com.hakira.ledger.flink.risk.function;

import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.metrics.RiskMetrics;

/** DUPLICATE_FILL_EVENT：keyed by fillId；1d（tradeDate）窗口，lateness 300s，不同 eventId ≥2。 */
public class DuplicateFillWindowFunction extends AbstractSingleWindowFunction {
    private static final long serialVersionUID = 1L;

    public DuplicateFillWindowFunction(RiskRunLedger ledger, RiskMetrics metrics) {
        super("DUPLICATE_FILL_EVENT", "b1-duplicate-fill-windows", ledger, metrics);
    }
}
