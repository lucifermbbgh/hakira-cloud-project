package com.hakira.ledger.flink.risk.rule;

/** alert_rule 启用行与代码 RiskRuleCatalog 不一致（启动失败 error_code=RULE_CATALOG_MISMATCH）。 */
public class RuleCatalogMismatchException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public RuleCatalogMismatchException(String message) { super(message); }
}
