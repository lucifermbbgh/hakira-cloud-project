package com.hakira.ledger.trade.mapper;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/** PHASE2-13 策略运行结果持久化。 */
@Mapper
public interface StrategyRunMapper {

    @Delete("DELETE FROM strategy_run WHERE run_id = #{runId}")
    int deleteRun(@Param("runId") String runId);

    @Insert("INSERT INTO strategy_run(run_id, strategy, label, mode, window_start, window_end, trading_days, " +
            "initial_cash, final_equity, total_return, benchmark_code, benchmark_return, excess_return, " +
            "annualized_return, max_drawdown, sharpe, calmar, exposure, turnover, fees_total, fills, " +
            "closed_trades, win_rate, profit_factor, params_json, summary_json, payload_json, latest_signal_json) " +
            "VALUES(#{runId}, #{strategy}, #{label,jdbcType=VARCHAR}, #{mode}, #{windowStart,jdbcType=DATE}, " +
            "#{windowEnd,jdbcType=DATE}, #{tradingDays}, #{initialCash}, #{finalEquity}, #{totalReturn}, " +
            "#{benchmarkCode,jdbcType=VARCHAR}, #{benchmarkReturn}, #{excessReturn}, #{annualizedReturn}, " +
            "#{maxDrawdown}, #{sharpe}, #{calmar}, #{exposure}, #{turnover}, #{feesTotal}, #{fills}, " +
            "#{closedTrades}, #{winRate}, #{profitFactor}, #{paramsJson,jdbcType=LONGVARCHAR}, " +
            "#{summaryJson,jdbcType=LONGVARCHAR}, #{payloadJson,jdbcType=LONGVARCHAR}, #{latestSignalJson,jdbcType=LONGVARCHAR})")
    int insertRun(Map<String, Object> run);

    @Select("<script>SELECT run_id AS runId, strategy, label, mode, window_start AS windowStart, " +
            "window_end AS windowEnd, trading_days AS tradingDays, initial_cash AS initialCash, " +
            "final_equity AS finalEquity, total_return AS totalReturn, benchmark_code AS benchmarkCode, " +
            "benchmark_return AS benchmarkReturn, excess_return AS excessReturn, annualized_return AS annualizedReturn, " +
            "max_drawdown AS maxDrawdown, sharpe, calmar, exposure, turnover, fees_total AS feesTotal, fills, " +
            "closed_trades AS closedTrades, win_rate AS winRate, profit_factor AS profitFactor, " +
            "latest_signal_json AS latestSignalJson, created_at AS createdAt " +
            "FROM strategy_run " +
            "<where><if test='strategy != null and strategy != \"\"'>AND strategy = #{strategy}</if>" +
            "<if test='mode != null and mode != \"\"'>AND mode = #{mode}</if></where> " +
            "ORDER BY window_end DESC, created_at DESC, run_id LIMIT #{limit}</script>")
    List<Map<String, Object>> listRuns(@Param("strategy") String strategy, @Param("mode") String mode,
                                       @Param("limit") int limit);

    @Select("SELECT run_id AS runId, strategy, payload_json AS payloadJson, created_at AS createdAt, " +
            "updated_at AS updatedAt FROM strategy_run WHERE run_id = #{runId}")
    Map<String, Object> selectRunPayload(@Param("runId") String runId);
}
