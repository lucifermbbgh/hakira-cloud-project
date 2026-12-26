package com.hakira.ledger.flink.risk.function;

import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.metrics.RiskMetrics;

/** HIGH_RISK_OPS_5M：keyed by operator；5m 窗口，lateness 60s，高危操作 ≥5。 */
public class HighRiskOpsWindowFunction extends AbstractSingleWindowFunction {
    private static final long serialVersionUID = 1L;

    public HighRiskOpsWindowFunction(RiskRunLedger ledger, RiskMetrics metrics) {
        super("HIGH_RISK_OPS_5M", "b1-high-risk-ops-windows", ledger, metrics);
    }
}
