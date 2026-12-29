package com.hakira.ledger.quant.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@Mapper
public interface QuantIntradayExitMapper {

    String RUN_COLS = "run_id AS runId, exit_decision_id AS exitDecisionId, parent_decision_id AS parentDecisionId, " +
            "account_id AS accountId, trade_date AS tradeDate, interval_min AS intervalMin, " +
            "participation_rate AS participationRate, policy_json AS policyJson, status, summary_json AS summaryJson, " +
            "created_by AS createdBy, created_at AS createdAt ";

    @Insert("INSERT INTO quant_intraday_exit_run(run_id, exit_decision_id, parent_decision_id, account_id, trade_date, " +
            "interval_min, participation_rate, policy_json, status, summary_json, created_by) VALUES(#{runId}, " +
            "#{exitDecisionId}, #{parentDecisionId}, #{accountId}, #{tradeDate}, #{intervalMin}, #{participationRate}, " +
            "#{policyJson}, #{status}, #{summaryJson}, #{createdBy})")
    int insertRun(Map<String,Object> r);

    @Insert("INSERT INTO quant_intraday_exit_item(run_id, code, name, held_qty, cost_basis, avg_cost, take_profit_price, " +
            "stop_loss_price, outcome, trigger_reason, trigger_bar_time, trigger_high, trigger_low, sim_fill_time, " +
            "sim_fill_price, sim_fill_qty, sim_remaining_qty, sim_net_return, detail_json) VALUES(#{runId}, #{code}, " +
            "#{name}, #{heldQty}, #{costBasis}, #{avgCost}, #{takeProfitPrice}, #{stopLossPrice}, #{outcome}, " +
            "#{triggerReason}, #{triggerBarTime}, #{triggerHigh}, #{triggerLow}, #{simFillTime}, #{simFillPrice}, " +
            "#{simFillQty}, #{simRemainingQty}, #{simNetReturn}, #{detailJson})")
    int insertItem(Map<String,Object> r);

    @Select("SELECT " + RUN_COLS + "FROM quant_intraday_exit_run WHERE run_id = #{runId}")
    Map<String,Object> selectRun(@Param("runId") String runId);

    @Select("SELECT " + RUN_COLS + "FROM quant_intraday_exit_run WHERE exit_decision_id = #{exitDecisionId} AND interval_min = 1")
    Map<String,Object> findByExitDecision(@Param("exitDecisionId") String exitDecisionId);

    @Select("<script>SELECT " + RUN_COLS + "FROM quant_intraday_exit_run <where>" +
            "<if test='accountId != null'>AND account_id = #{accountId}</if>" +
            "<if test='tradeDate != null'>AND trade_date = #{tradeDate}</if>" +
            "</where> ORDER BY created_at DESC, run_id DESC LIMIT #{limit}</script>")
    List<Map<String,Object>> listRuns(@Param("accountId") String accountId, @Param("tradeDate") LocalDate tradeDate, @Param("limit") int limit);

    @Select("SELECT run_id AS runId, code, name, held_qty AS heldQty, cost_basis AS costBasis, avg_cost AS avgCost, " +
            "take_profit_price AS takeProfitPrice, stop_loss_price AS stopLossPrice, outcome, trigger_reason AS triggerReason, " +
            "trigger_bar_time AS triggerBarTime, trigger_high AS triggerHigh, trigger_low AS triggerLow, " +
            "sim_fill_time AS simFillTime, sim_fill_price AS simFillPrice, sim_fill_qty AS simFillQty, " +
            "sim_remaining_qty AS simRemainingQty, sim_net_return AS simNetReturn, detail_json AS detailJson " +
            "FROM quant_intraday_exit_item WHERE run_id = #{runId} ORDER BY code")
    List<Map<String,Object>> listItems(@Param("runId") String runId);

    @Select("<script>SELECT code, bar_time AS barTime, open, high, low, close, volume FROM market_minute_bar " +
            "WHERE trade_date = #{tradeDate} AND interval_min = 1 AND code IN " +
            "<foreach collection='codes' item='c' open='(' separator=',' close=')'>#{c}</foreach> " +
            "ORDER BY code, bar_time</script>")
    List<Map<String,Object>> selectMinuteBars(@Param("codes") List<String> codes, @Param("tradeDate") LocalDate tradeDate);

    @Select("<script>SELECT code, pre_close AS preClose, trade_status AS tradeStatus FROM market_daily_bar " +
            "WHERE trade_date = #{tradeDate} AND code IN " +
            "<foreach collection='codes' item='c' open='(' separator=',' close=')'>#{c}</foreach></script>")
    List<Map<String,Object>> selectDailyProfile(@Param("codes") List<String> codes, @Param("tradeDate") LocalDate tradeDate);

    @Select("<script>SELECT code, lot_size AS lotSize, price_limit_pct AS priceLimitPct FROM market_instrument " +
            "WHERE code IN <foreach collection='codes' item='c' open='(' separator=',' close=')'>#{c}</foreach></script>")
    List<Map<String,Object>> selectInstrumentMeta(@Param("codes") List<String> codes);
}
