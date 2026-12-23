package com.hakira.ledger.quant.mapper;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@Mapper
public interface QuantDecisionMapper {

    @Select("SELECT decision_id AS decisionId, account_id AS accountId, decision_date AS decisionDate, " +
            "data_cutoff AS dataCutoff, rule_id AS ruleId, rule_version AS ruleVersion, run_id AS runId, " +
            "total_budget AS totalBudget, max_items AS maxItems, exit_policy_json AS exitPolicyJson, status, note, " +
            "created_by AS createdBy, created_at AS createdAt, updated_at AS updatedAt " +
            "FROM quant_decision WHERE decision_id = #{decisionId}")
    Map<String, Object> selectDecision(@Param("decisionId") String decisionId);

    @Select("<script>SELECT decision_id AS decisionId, account_id AS accountId, decision_date AS decisionDate, " +
            "data_cutoff AS dataCutoff, rule_id AS ruleId, rule_version AS ruleVersion, run_id AS runId, " +
            "total_budget AS totalBudget, max_items AS maxItems, exit_policy_json AS exitPolicyJson, status, note, " +
            "created_by AS createdBy, created_at AS createdAt, updated_at AS updatedAt " +
            "FROM quant_decision <where>" +
            "<if test='accountId != null'>AND account_id = #{accountId}</if>" +
            "<if test='date != null'>AND decision_date = #{date}</if>" +
            "<if test='status != null'>AND status = #{status}</if>" +
            "</where> ORDER BY created_at DESC, decision_id DESC LIMIT #{limit}</script>")
    List<Map<String, Object>> listDecisions(@Param("accountId") String accountId, @Param("date") LocalDate date,
                                           @Param("status") String status, @Param("limit") int limit);

    @Insert("INSERT INTO quant_decision(decision_id, account_id, decision_date, data_cutoff, rule_id, rule_version, " +
            "run_id, total_budget, max_items, exit_policy_json, status, note, created_by) " +
            "VALUES(#{decisionId}, #{accountId}, #{decisionDate}, #{dataCutoff}, #{ruleId}, #{ruleVersion}, #{runId}, " +
            "#{totalBudget}, #{maxItems}, #{exitPolicyJson}, #{status}, #{note}, #{createdBy})")
    int insertDecision(Map<String, Object> r);

    @Insert("INSERT INTO quant_decision_item(decision_id, code, name, rank_no, score, triggered, target_weight, " +
            "planned_qty, reference_price, estimated_amount) VALUES(#{decisionId}, #{code}, #{name}, #{rankNo}, #{score}, " +
            "#{triggered}, #{targetWeight}, #{plannedQty}, #{referencePrice}, #{estimatedAmount})")
    int insertItem(Map<String, Object> r);

    @Select("SELECT decision_id AS decisionId, code, name, rank_no AS rankNo, score, triggered, " +
            "target_weight AS targetWeight, planned_qty AS plannedQty, reference_price AS referencePrice, " +
            "estimated_amount AS estimatedAmount FROM quant_decision_item WHERE decision_id = #{decisionId} " +
            "ORDER BY rank_no, code")
    List<Map<String, Object>> listItems(@Param("decisionId") String decisionId);

    @Update("UPDATE quant_decision SET status = #{status}, updated_at = CURRENT_TIMESTAMP WHERE decision_id = #{decisionId}")
    int updateStatus(@Param("decisionId") String decisionId, @Param("status") String status);

    @Select("SELECT COUNT(*) FROM trade_account WHERE account_id = #{accountId}")
    int countAccount(@Param("accountId") String accountId);

    @Select("SELECT decision_id AS decisionId, review_id AS reviewId, review_date AS reviewDate, buy_amount AS buyAmount, " +
            "sell_amount AS sellAmount, fees, gross_pnl AS grossPnl, net_pnl AS netPnl, net_return AS netReturn, " +
            "benchmark_return AS benchmarkReturn, excess_return AS excessReturn, mae, mfe, open_gap_pct AS openGapPct, " +
            "win, exit_reason AS exitReason, follow_up AS followUp, follow_up_note AS followUpNote, " +
            "detail_json AS detailJson, created_at AS createdAt FROM quant_decision_review WHERE decision_id = #{decisionId}")
    Map<String, Object> selectReview(@Param("decisionId") String decisionId);

    @Delete("DELETE FROM quant_decision_review WHERE decision_id = #{decisionId}")
    int deleteReview(@Param("decisionId") String decisionId);

    @Insert("INSERT INTO quant_decision_review(review_id, decision_id, review_date, buy_amount, sell_amount, fees, " +
            "gross_pnl, net_pnl, net_return, benchmark_return, excess_return, mae, mfe, open_gap_pct, win, exit_reason, " +
            "follow_up, follow_up_note, detail_json) VALUES(#{reviewId}, #{decisionId}, #{reviewDate}, #{buyAmount}, " +
            "#{sellAmount}, #{fees}, #{grossPnl}, #{netPnl}, #{netReturn}, #{benchmarkReturn}, #{excessReturn}, #{mae}, " +
            "#{mfe}, #{openGapPct}, #{win}, #{exitReason}, #{followUp}, #{followUpNote}, #{detailJson})")
    int insertReview(Map<String, Object> r);

    @Select("SELECT order_id AS orderId, code, side, status, filled_qty AS filledQty FROM trade_order " +
            "WHERE strategy = #{decisionId} AND account_id = #{accountId} ORDER BY order_id")
    List<Map<String, Object>> selectDecisionOrders(@Param("decisionId") String decisionId, @Param("accountId") String accountId);

    @Select("SELECT f.fill_id AS fillId, f.order_id AS orderId, f.account_id AS accountId, f.code, f.side, f.price, " +
            "f.qty, f.amount, f.commission, f.stamp_duty AS stampDuty, f.transfer_fee AS transferFee, " +
            "f.trade_date AS tradeDate FROM trade_fill f JOIN trade_order o ON o.order_id = f.order_id " +
            "WHERE o.strategy = #{decisionId} AND o.account_id = #{accountId} ORDER BY f.trade_date, f.fill_id")
    List<Map<String, Object>> selectDecisionFills(@Param("decisionId") String decisionId, @Param("accountId") String accountId);

    @Select("<script>SELECT code, close FROM market_daily_bar WHERE trade_date = #{tradeDate} AND code IN " +
            "<foreach collection='codes' item='c' open='(' separator=',' close=')'>#{c}</foreach></script>")
    List<Map<String, Object>> selectCloses(@Param("tradeDate") LocalDate tradeDate, @Param("codes") List<String> codes);

    @Select("<script>SELECT code, trade_date AS tradeDate, open, high, low, close FROM market_daily_bar " +
            "WHERE code IN <foreach collection='codes' item='c' open='(' separator=',' close=')'>#{c}</foreach> " +
            "AND trade_date BETWEEN #{fromDate} AND #{toDate} ORDER BY code, trade_date</script>")
    List<Map<String, Object>> selectBars(@Param("codes") List<String> codes, @Param("fromDate") LocalDate fromDate,
                                        @Param("toDate") LocalDate toDate);

    @Select("SELECT close FROM market_index_bar WHERE index_code = '000300' AND trade_date = #{tradeDate}")
    BigDecimal selectBenchmarkClose(@Param("tradeDate") LocalDate tradeDate);

    @Select("<script>SELECT COUNT(*) FROM quant_decision <where>" +
            "<if test='accountId != null'>AND account_id = #{accountId}</if>" +
            "<if test='fromDate != null'>AND decision_date &gt;= #{fromDate}</if>" +
            "<if test='toDate != null'>AND decision_date &lt;= #{toDate}</if>" +
            "</where></script>")
    long countDecisions(@Param("accountId") String accountId, @Param("fromDate") LocalDate fromDate,
                        @Param("toDate") LocalDate toDate);

    @Select("<script>SELECT r.decision_id AS decisionId, r.review_date AS reviewDate, r.net_pnl AS netPnl, " +
            "r.net_return AS netReturn, r.excess_return AS excessReturn, r.win AS win, r.fees AS fees, " +
            "r.buy_amount AS buyAmount FROM quant_decision_review r JOIN quant_decision d ON d.decision_id = r.decision_id " +
            "<where><if test='accountId != null'>AND d.account_id = #{accountId}</if>" +
            "<if test='fromDate != null'>AND d.decision_date &gt;= #{fromDate}</if>" +
            "<if test='toDate != null'>AND d.decision_date &lt;= #{toDate}</if></where> " +
            "ORDER BY r.review_date, r.decision_id</script>")
    List<Map<String, Object>> listReviewSeries(@Param("accountId") String accountId,
                                               @Param("fromDate") LocalDate fromDate,
                                               @Param("toDate") LocalDate toDate);
}
