package com.hakira.ledger.quant.mapper;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Map;

@Mapper
public interface QuantRuleMapper {

    @Select("SELECT rule_id AS ruleId, rule_name AS ruleName, rule_type AS ruleType, logic_op AS logicOp, " +
            "industry_code AS industryCode, description, version, top_n AS topN, status, created_by AS createdBy, " +
            "created_at AS createdAt, updated_at AS updatedAt FROM quant_rule ORDER BY rule_id")
    List<Map<String, Object>> listRules();

    @Select("SELECT rule_id AS ruleId, rule_name AS ruleName, rule_type AS ruleType, logic_op AS logicOp, " +
            "industry_code AS industryCode, description, version, top_n AS topN, status, created_by AS createdBy, " +
            "created_at AS createdAt, updated_at AS updatedAt FROM quant_rule WHERE rule_id = #{ruleId}")
    Map<String, Object> selectRule(@Param("ruleId") String ruleId);

    @Select("SELECT seq, metric_code AS metricCode, operator, threshold1, threshold2, weight " +
            "FROM quant_rule_item WHERE rule_id = #{ruleId} ORDER BY seq")
    List<Map<String, Object>> listItems(@Param("ruleId") String ruleId);

    @Insert("INSERT INTO quant_rule(rule_id, rule_name, rule_type, logic_op, industry_code, description, version, top_n, status, created_by) " +
            "VALUES(#{ruleId}, #{ruleName}, #{ruleType}, #{logicOp}, #{industryCode}, #{description}, #{version}, #{topN}, #{status}, #{createdBy})")
    int insertRule(Map<String, Object> r);

    @Update("UPDATE quant_rule SET rule_name = #{ruleName}, rule_type = #{ruleType}, logic_op = #{logicOp}, " +
            "industry_code = #{industryCode}, description = #{description}, top_n = #{topN}, status = #{status}, " +
            "version = #{version}, updated_at = CURRENT_TIMESTAMP WHERE rule_id = #{ruleId}")
    int updateRule(Map<String, Object> r);

    @Delete("DELETE FROM quant_rule_item WHERE rule_id = #{ruleId}")
    int deleteItems(@Param("ruleId") String ruleId);

    @Insert("INSERT INTO quant_rule_item(rule_id, seq, metric_code, operator, threshold1, threshold2, weight) " +
            "VALUES(#{ruleId}, #{seq}, #{metricCode}, #{operator}, #{threshold1}, #{threshold2}, #{weight})")
    int insertItem(Map<String, Object> item);

    @Insert("INSERT INTO quant_rule_run(run_id, rule_id, rule_version, trade_date, industry_code, universe_size, hit_count, avg_score, top_n, status) " +
            "VALUES(#{runId}, #{ruleId}, #{ruleVersion}, #{tradeDate}, #{industryCode}, #{universeSize}, #{hitCount}, #{avgScore}, #{topN}, 'DONE')")
    int insertRun(Map<String, Object> r);

    @Insert("INSERT INTO quant_rule_result(run_id, code, name, triggered, score, rank_no, detail_json) " +
            "VALUES(#{runId}, #{code}, #{name}, #{triggered}, #{score}, #{rankNo}, #{detailJson})")
    int insertResult(Map<String, Object> r);

    @Select("SELECT run_id AS runId, rule_id AS ruleId, rule_version AS ruleVersion, trade_date AS tradeDate, " +
            "industry_code AS industryCode, universe_size AS universeSize, hit_count AS hitCount, avg_score AS avgScore, " +
            "top_n AS topN, status, created_at AS createdAt FROM quant_rule_run WHERE run_id = #{runId}")
    Map<String, Object> selectRun(@Param("runId") String runId);

    @Select("SELECT run_id AS runId, rule_id AS ruleId, rule_version AS ruleVersion, trade_date AS tradeDate, " +
            "industry_code AS industryCode, universe_size AS universeSize, hit_count AS hitCount, avg_score AS avgScore, " +
            "top_n AS topN, status, created_at AS createdAt FROM quant_rule_run WHERE rule_id = #{ruleId} " +
            "ORDER BY created_at DESC, run_id DESC LIMIT #{limit}")
    List<Map<String, Object>> listRuns(@Param("ruleId") String ruleId, @Param("limit") int limit);

    @Select("SELECT code, name, triggered, score, rank_no AS rankNo, detail_json AS detailJson FROM quant_rule_result " +
            "WHERE run_id = #{runId} ORDER BY CASE WHEN rank_no IS NULL THEN 1 ELSE 0 END, rank_no, code")
    List<Map<String, Object>> listResults(@Param("runId") String runId);
}
