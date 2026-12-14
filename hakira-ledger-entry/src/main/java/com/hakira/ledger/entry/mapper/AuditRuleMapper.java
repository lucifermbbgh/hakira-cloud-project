package com.hakira.ledger.entry.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Map;

/**
 * 审计规则引擎 Mapper（PHASE-19）
 */
@Mapper
public interface AuditRuleMapper {

    @Select("SELECT rule_code FROM audit_rule WHERE enabled = 1")
    List<String> selectEnabledCodes();

    @Select("SELECT rule_code, rule_name, severity, entity_type, enabled FROM audit_rule ORDER BY rule_code")
    List<Map<String, Object>> listRules();

    /** 执行只读规则 SQL（SQL 来自代码常量，不接受外部输入） */
    @Select("${sql}")
    List<Map<String, Object>> runRule(@Param("sql") String sql);

    @Insert("INSERT INTO audit_run(run_id, start_time, status) VALUES(#{runId}, NOW(), 'RUNNING')")
    int startRun(@Param("runId") String runId);

    @Update("UPDATE audit_run SET end_time = NOW(), rule_count = #{ruleCount}, hit_count = #{hitCount}, " +
            "new_count = #{newCount}, status = #{status}, error_msg = #{error} WHERE run_id = #{runId}")
    int finishRun(@Param("runId") String runId, @Param("ruleCount") int ruleCount,
                  @Param("hitCount") int hitCount, @Param("newCount") int newCount,
                  @Param("status") String status, @Param("error") String error);

    @Insert("INSERT INTO audit_finding(finding_id, rule_code, rule_name, severity, entity_type, entity_id, detail, status, first_seen, last_seen) " +
            "VALUES(#{findingId}, #{ruleCode}, #{ruleName}, #{severity}, #{entityType}, #{entityId}, #{detail}, 'OPEN', NOW(), NOW()) " +
            "ON DUPLICATE KEY UPDATE last_seen = NOW(), detail = VALUES(detail), severity = VALUES(severity)")
    int upsertFinding(@Param("findingId") String findingId, @Param("ruleCode") String ruleCode,
                      @Param("ruleName") String ruleName, @Param("severity") String severity,
                      @Param("entityType") String entityType, @Param("entityId") String entityId,
                      @Param("detail") String detail);

    @Select("<script>SELECT * FROM audit_finding " +
            "<where><if test='status != null and status != \"\"'> status = #{status}</if></where> " +
            "ORDER BY last_seen DESC LIMIT #{limit}</script>")
    List<Map<String, Object>> listFindings(@Param("status") String status, @Param("limit") int limit);

    @Update("UPDATE audit_finding SET status = #{status}, ack_by = #{by}, ack_time = NOW(), ack_note = #{note} " +
            "WHERE finding_id = #{findingId}")
    int ackFinding(@Param("findingId") String findingId, @Param("status") String status,
                   @Param("by") String by, @Param("note") String note);

    @Select("SELECT COUNT(*) FROM audit_finding WHERE status = 'OPEN'")
    int countOpen();

    @Select("SELECT COUNT(*) FROM audit_finding")
    int countFindings();

    // ==================== 统计与跑批历史（PHASE-22） ====================

    @Select("SELECT run_id AS runId, start_time AS startTime, end_time AS endTime, " +
            "rule_count AS ruleCount, hit_count AS hitCount, new_count AS newCount, " +
            "status, error_msg AS errorMsg FROM audit_run ORDER BY start_time DESC LIMIT #{limit}")
    List<Map<String, Object>> listRuns(@Param("limit") int limit);

    @Select("SELECT run_id AS runId, start_time AS startTime, end_time AS endTime, " +
            "rule_count AS ruleCount, hit_count AS hitCount, new_count AS newCount, " +
            "status, error_msg AS errorMsg FROM audit_run ORDER BY start_time DESC LIMIT 1")
    Map<String, Object> lastRun();

    @Select("SELECT status, COUNT(*) AS cnt FROM audit_finding GROUP BY status")
    List<Map<String, Object>> countByStatus();

    @Select("SELECT severity, COUNT(*) AS cnt FROM audit_finding WHERE status = 'OPEN' " +
            "GROUP BY severity ORDER BY cnt DESC")
    List<Map<String, Object>> countOpenBySeverity();

    @Select("SELECT rule_code AS ruleCode, rule_name AS ruleName, COUNT(*) AS cnt " +
            "FROM audit_finding WHERE status = 'OPEN' GROUP BY rule_code, rule_name ORDER BY cnt DESC")
    List<Map<String, Object>> countOpenByRule();

    @Select("SELECT DATE(first_seen) AS day, COUNT(*) AS cnt FROM audit_finding " +
            "GROUP BY DATE(first_seen) ORDER BY day DESC LIMIT 7")
    List<Map<String, Object>> findingTrend();
}
