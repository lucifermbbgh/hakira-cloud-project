package com.hakira.ledger.trade.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/** PHASE3-06 A2 委托→决策显式绑定校验（只读 quant 表；trade 自己表加锁读）。 */
@Mapper
public interface DecisionLinkMapper {

    @Select("SELECT decision_id AS decisionId, account_id AS accountId, decision_date AS decisionDate, status, source, " +
            "rule_id AS ruleId, rule_version AS ruleVersion, run_id AS runId FROM quant_decision " +
            "WHERE decision_id = #{decisionId} FOR UPDATE")
    Map<String, Object> selectDecisionForUpdate(@Param("decisionId") String decisionId);

    @Select("SELECT code, planned_qty AS plannedQty FROM quant_decision_item WHERE decision_id = #{decisionId} AND code = #{code}")
    Map<String, Object> selectItem(@Param("decisionId") String decisionId, @Param("code") String code);

    @Select("SELECT order_id AS orderId, code, side, qty, filled_qty AS filledQty, status FROM trade_order " +
            "WHERE decision_id = #{decisionId} FOR UPDATE")
    List<Map<String, Object>> lockLinkedOrders(@Param("decisionId") String decisionId);

    @Select("SELECT f.qty FROM trade_fill f JOIN trade_order o ON o.order_id = f.order_id " +
            "WHERE o.decision_id = #{decisionId} AND f.code = #{code} AND f.side = 'BUY' FOR UPDATE")
    List<Map<String, Object>> lockLinkedBuyFillRows(@Param("decisionId") String decisionId, @Param("code") String code);
}
