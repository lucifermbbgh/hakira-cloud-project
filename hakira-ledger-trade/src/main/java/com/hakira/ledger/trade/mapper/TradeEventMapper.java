package com.hakira.ledger.trade.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Map;

/**
 * 交易事件发件箱（PHASE2-04）。outbox 与业务同库，写入与业务同一事务。
 */
@Mapper
public interface TradeEventMapper {

    @Insert("INSERT INTO trade_event_outbox(event_id, event_type, payload, status) " +
            "VALUES(#{eventId}, #{eventType}, #{payload}, 'NEW')")
    int insertEvent(@Param("eventId") String eventId, @Param("eventType") String eventType,
                    @Param("payload") String payload);

    @Select("SELECT event_id AS eventId, event_type AS eventType, payload, status, " +
            "retry_count AS retryCount, last_error AS lastError, create_time AS createTime " +
            "FROM trade_event_outbox WHERE status = 'NEW' ORDER BY create_time, event_id LIMIT #{limit}")
    List<Map<String, Object>> selectPending(@Param("limit") int limit);

    @Update("UPDATE trade_event_outbox SET status = 'SENT', last_error = NULL WHERE event_id = #{eventId}")
    int markSent(@Param("eventId") String eventId);

    @Update("UPDATE trade_event_outbox SET status = #{status}, retry_count = #{retryCount}, " +
            "last_error = #{error} WHERE event_id = #{eventId}")
    int markAttempt(@Param("eventId") String eventId, @Param("retryCount") int retryCount,
                    @Param("status") String status, @Param("error") String error);

    @Select("SELECT event_id AS eventId, event_type AS eventType, status, payload, " +
            "retry_count AS retryCount, last_error AS lastError FROM trade_event_outbox WHERE event_id = #{eventId}")
    Map<String, Object> selectEvent(@Param("eventId") String eventId);

    @Update("UPDATE trade_event_outbox SET status = 'NEW', retry_count = 0, last_error = NULL " +
            "WHERE event_id = #{eventId}")
    int resetForReplay(@Param("eventId") String eventId);

    @Select("<script>SELECT event_id AS eventId, event_type AS eventType, status, " +
            "retry_count AS retryCount, last_error AS lastError, create_time AS createTime, " +
            "update_time AS updateTime FROM trade_event_outbox " +
            "<where><if test='status != null and status != \"\"'>status = #{status}</if></where> " +
            "ORDER BY create_time DESC, event_id DESC LIMIT #{limit}</script>")
    List<Map<String, Object>> listEvents(@Param("status") String status, @Param("limit") int limit);
}
