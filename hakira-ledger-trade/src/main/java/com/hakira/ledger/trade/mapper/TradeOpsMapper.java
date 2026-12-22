package com.hakira.ledger.trade.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** PHASE2-14 交易操作可观测性：trade_ops_log 写入/查询 + 运行概览统计。 */
@Mapper
public interface TradeOpsMapper {

    @Insert("INSERT INTO trade_ops_log(operator, action, entity_type, entity_id, detail) " +
            "VALUES(#{operator}, #{action}, #{entityType}, #{entityId}, #{detail})")
    int insertLog(@Param("operator") String operator, @Param("action") String action,
                  @Param("entityType") String entityType, @Param("entityId") String entityId,
                  @Param("detail") String detail);

    @Select("<script>SELECT id, DATE_FORMAT(occurred_at, '%Y-%m-%d %H:%i:%s') AS occurredAt, operator, action, " +
            "entity_type AS entityType, entity_id AS entityId, detail FROM trade_ops_log " +
            "<where><if test=\"action != null and action != ''\">AND action = #{action}</if></where> " +
            "ORDER BY id DESC LIMIT #{limit}</script>")
    List<Map<String, Object>> listLogs(@Param("action") String action, @Param("limit") int limit);

    @Select("SELECT status, COUNT(*) AS cnt FROM trade_order GROUP BY status")
    List<Map<String, Object>> orderStatusCounts();

    @Select("SELECT COUNT(*) FROM trade_fill")
    long countFills();

    @Select("SELECT MAX(trade_date) FROM trade_fill")
    LocalDate lastFillDate();

    @Select("SELECT COUNT(*) FROM trade_account")
    long countAccounts();

    @Select("SELECT COUNT(*) FROM strategy_run")
    long countStrategyRuns();

    @Select("SELECT COUNT(*) FROM risk_alert WHERE status = 'OPEN'")
    long countOpenRiskAlerts();
}
