package com.hakira.ledger.quant.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** SELL/EXIT 决策（与 BUY 决策同层级）；证据保留在 quant_exit_decision_item.detail_json。 */
@Mapper
public interface QuantExitDecisionMapper {

    String COLS = "exit_decision_id AS exitDecisionId, parent_decision_id AS parentDecisionId, account_id AS accountId, " +
            "decision_date AS decisionDate, data_cutoff AS dataCutoff, source, parent_rule_id AS parentRuleId, " +
            "parent_rule_version AS parentRuleVersion, policy_json AS policyJson, status, note, " +
            "created_by AS createdBy, created_at AS createdAt, updated_at AS updatedAt, " +
            "confirmed_by AS confirmedBy, confirmed_at AS confirmedAt ";

    @Insert("INSERT INTO quant_exit_decision(exit_decision_id, parent_decision_id, account_id, decision_date, data_cutoff, " +
            "source, parent_rule_id, parent_rule_version, policy_json, status, note, created_by) VALUES(#{exitDecisionId}, " +
            "#{parentDecisionId}, #{accountId}, #{decisionDate}, #{dataCutoff}, #{source}, #{parentRuleId}, " +
            "#{parentRuleVersion}, #{policyJson}, #{status}, #{note}, #{createdBy})")
    int insertDecision(Map<String,Object> r);

    @Insert("INSERT INTO quant_exit_decision_item(exit_decision_id, code, name, held_qty, available_qty, buy_amount, " +
            "buy_fees, avg_cost, reference_price, observed_price, sell_amount, sell_fees, net_return, action, exit_reason, detail_json) " +
            "VALUES(#{exitDecisionId}, #{code}, #{name}, #{heldQty}, #{availableQty}, #{buyAmount}, #{buyFees}, #{avgCost}, " +
            "#{referencePrice}, #{observedPrice}, #{sellAmount}, #{sellFees}, #{netReturn}, #{action}, #{exitReason}, #{detailJson})")
    int insertItem(Map<String,Object> r);

    @Select("SELECT " + COLS + "FROM quant_exit_decision WHERE exit_decision_id = #{id}")
    Map<String,Object> selectById(@Param("id") String id);

    @Select("SELECT " + COLS + "FROM quant_exit_decision WHERE parent_decision_id = #{parentDecisionId} AND decision_date = #{decisionDate}")
    Map<String,Object> findByParentDate(@Param("parentDecisionId") String parentDecisionId, @Param("decisionDate") LocalDate decisionDate);

    @Select("<script>SELECT " + COLS + "FROM quant_exit_decision <where>" +
            "<if test='accountId != null'>AND account_id = #{accountId}</if>" +
            "<if test='date != null'>AND decision_date = #{date}</if>" +
            "<if test='status != null'>AND status = #{status}</if>" +
            "</where> ORDER BY created_at DESC, exit_decision_id DESC LIMIT #{limit}</script>")
    List<Map<String,Object>> list(@Param("accountId") String accountId, @Param("date") LocalDate date,
                                  @Param("status") String status, @Param("limit") int limit);

    @Select("<script>SELECT COUNT(*) FROM quant_exit_decision <where>" +
            "<if test='accountId != null'>AND account_id = #{accountId}</if>" +
            "<if test='date != null'>AND decision_date = #{date}</if>" +
            "<if test='status != null'>AND status = #{status}</if>" +
            "</where></script>")
    long count(@Param("accountId") String accountId, @Param("date") LocalDate date, @Param("status") String status);

    @Select("<script>SELECT " + COLS + "FROM quant_exit_decision <where>" +
            "<if test='accountId != null'>AND account_id = #{accountId}</if>" +
            "<if test='date != null'>AND decision_date = #{date}</if>" +
            "<if test='status != null'>AND status = #{status}</if>" +
            "</where> ORDER BY created_at DESC, exit_decision_id DESC LIMIT #{limit} OFFSET #{offset}</script>")
    List<Map<String,Object>> page(@Param("accountId") String accountId, @Param("date") LocalDate date,
                                  @Param("status") String status, @Param("limit") int limit, @Param("offset") int offset);

    @Select("SELECT exit_decision_id AS exitDecisionId, code, name, held_qty AS heldQty, available_qty AS availableQty, " +
            "buy_amount AS buyAmount, buy_fees AS buyFees, avg_cost AS avgCost, reference_price AS referencePrice, " +
            "observed_price AS observedPrice, sell_amount AS sellAmount, sell_fees AS sellFees, " +
            "net_return AS netReturn, action, exit_reason AS exitReason, detail_json AS detailJson " +
            "FROM quant_exit_decision_item WHERE exit_decision_id = #{id} ORDER BY code")
    List<Map<String,Object>> listItems(@Param("id") String id);

    @Update("UPDATE quant_exit_decision SET status='CONFIRMED', confirmed_by=#{operator}, confirmed_at=#{now}, " +
            "updated_at=CURRENT_TIMESTAMP WHERE exit_decision_id=#{id} AND status='DRAFT'")
    int confirm(@Param("id") String id, @Param("operator") String operator, @Param("now") LocalDateTime now);
}
