package com.hakira.ledger.flink.risk.sink;

import com.hakira.ledger.flink.risk.model.AlertRuleSpec;

import java.io.Serializable;

/**
 * C3：AlertJdbcSink 的规则查找注入点（可序列化；静态方法引用不捕获外部状态）。
 * B1 默认 RiskRuleCatalog::get；B2 传 MarketRuleCatalog::get（由 job graph 序列化验证）。
 */
@FunctionalInterface
public interface RuleLookup extends Serializable {
    AlertRuleSpec get(String ruleCode);
}
