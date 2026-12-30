package com.hakira.ledger.trade.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Trade-side read/write bridge for PHASE3-17 daily-exit controlled replay. */
@Mapper
public interface DailyExitBackfillMapper {

    @Select("SELECT run_id AS runId, exit_decision_id AS exitDecisionId, parent_decision_id AS parentDecisionId, " +
            "account_id AS accountId, trade_date AS tradeDate, participation_rate AS participationRate, status " +
            "FROM quant_daily_exit_run WHERE run_id = #{runId}")
    Map<String,Object> selectRun(@Param("runId") String runId);

    @Select("SELECT run_id AS runId, code, name, held_qty AS heldQty, available_qty AS availableQty, outcome, " +
            "trigger_reason AS triggerReason, sim_fill_time AS simFillTime, sim_fill_price AS simFillPrice, " +
            "sim_fill_qty AS simFillQty, sim_remaining_qty AS simRemainingQty, sim_net_return AS simNetReturn, " +
            "fill_phase AS fillPhase, fill_time_precision AS fillTimePrecision " +
            "FROM quant_daily_exit_item WHERE run_id = #{runId} ORDER BY code")
    List<Map<String,Object>> listItems(@Param("runId") String runId);

    @Select("SELECT run_id AS runId, code, exit_decision_id AS exitDecisionId, parent_decision_id AS parentDecisionId, " +
            "account_id AS accountId, outcome, simulated_fill_time AS simulatedFillTime, consumed_trade_time AS consumedTradeTime, " +
            "price, requested_qty AS requestedQty, booked_qty AS bookedQty, unfilled_qty AS unfilledQty, " +
            "amount, commission, stamp_duty AS stampDuty, transfer_fee AS transferFee, order_id AS orderId, fill_id AS fillId, " +
            "entry_id AS entryId, voucher_no AS voucherNo, fill_phase AS fillPhase, fill_time_precision AS fillTimePrecision, " +
            "warnings_json AS warningsJson, status, created_by AS createdBy, created_at AS createdAt " +
            "FROM quant_daily_exit_execution WHERE run_id = #{runId} ORDER BY code")
    List<Map<String,Object>> listExecutions(@Param("runId") String runId);

    @Select("SELECT run_id AS runId, code, status, order_id AS orderId, fill_id AS fillId " +
            "FROM quant_daily_exit_execution WHERE run_id = #{runId} AND code = #{code}")
    Map<String,Object> selectExecution(@Param("runId") String runId, @Param("code") String code);

    @Select("SELECT decision_id AS decisionId, account_id AS accountId, status, decision_date AS decisionDate " +
            "FROM quant_decision WHERE decision_id = #{id}")
    Map<String,Object> selectParentDecision(@Param("id") String id);

    @Select("SELECT portfolio_id FROM trade_order WHERE decision_id = #{decisionId} AND portfolio_id IS NOT NULL ORDER BY create_time LIMIT 1")
    String selectPortfolioId(@Param("decisionId") String decisionId);

    @Insert("INSERT INTO quant_daily_exit_execution(run_id, code, exit_decision_id, parent_decision_id, account_id, " +
            "outcome, simulated_fill_time, consumed_trade_time, price, requested_qty, booked_qty, unfilled_qty, amount, " +
            "commission, stamp_duty, transfer_fee, order_id, fill_id, entry_id, voucher_no, fill_phase, " +
            "fill_time_precision, warnings_json, status, created_by) VALUES(" +
            "#{runId}, #{code}, #{exitDecisionId}, #{parentDecisionId}, #{accountId}, #{outcome}, #{simulatedFillTime}, " +
            "#{consumedTradeTime}, #{price}, #{requestedQty}, #{bookedQty}, #{unfilledQty}, #{amount}, " +
            "#{commission}, #{stampDuty}, #{transferFee}, #{orderId}, #{fillId}, #{entryId}, #{voucherNo}, " +
            "#{fillPhase}, #{fillTimePrecision}, #{warningsJson}, 'BOOKED', #{createdBy})")
    int insertExecution(Map<String,Object> r);

    @Update("UPDATE trade_order SET source='STRATEGY', strategy='DAILY_EXIT', tif='DAY', order_type='LIMIT', " +
            "price=#{price}, portfolio_id=#{portfolioId}, decision_id=#{decisionId}, execution_policy='DAILY_BF', " +
            "signal_date=#{signalDate} WHERE order_id=#{orderId}")
    int linkOrder(@Param("orderId") String orderId, @Param("price") BigDecimal price,
                  @Param("portfolioId") String portfolioId, @Param("decisionId") String decisionId,
                  @Param("signalDate") LocalDate signalDate);
}
