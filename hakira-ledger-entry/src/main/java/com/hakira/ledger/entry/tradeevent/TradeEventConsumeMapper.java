package com.hakira.ledger.entry.tradeevent;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.Map;

/**
 * PHASE2-04 交易事件消费：幂等/死信台账 + 成交凭证关联回写 + 现金流辅助核算。
 */
@Mapper
public interface TradeEventConsumeMapper {

    @Select("SELECT event_id AS eventId, status, entry_id AS entryId, voucher_no AS voucherNo, " +
            "retry_count AS retryCount, error_msg AS errorMsg FROM event_consume_log WHERE event_id = #{eventId}")
    Map<String, Object> selectLog(@Param("eventId") String eventId);

    @Select("SELECT event_id AS eventId, status, entry_id AS entryId, voucher_no AS voucherNo, " +
            "retry_count AS retryCount, error_msg AS errorMsg FROM event_consume_log " +
            "WHERE event_type = #{eventType} AND biz_key = #{bizKey}")
    Map<String, Object> selectByBizKey(@Param("eventType") String eventType, @Param("bizKey") String bizKey);

    @Insert("INSERT INTO event_consume_log(event_id, event_type, biz_key, status) " +
            "VALUES(#{eventId}, #{eventType}, #{bizKey}, 'PROCESSING')")
    int insertLog(@Param("eventId") String eventId, @Param("eventType") String eventType,
                  @Param("bizKey") String bizKey);

    @Update("UPDATE event_consume_log SET status = #{status}, entry_id = #{entryId}, voucher_no = #{voucherNo}, " +
            "retry_count = #{retryCount}, error_msg = #{error} WHERE event_id = #{logEventId}")
    int updateLog(@Param("logEventId") String logEventId, @Param("status") String status,
                  @Param("entryId") String entryId, @Param("voucherNo") String voucherNo,
                  @Param("retryCount") int retryCount, @Param("error") String error);

    @Insert("INSERT INTO trade_voucher_link(fill_id, entry_id, voucher_no, operator) " +
            "VALUES(#{fillId}, #{entryId}, #{voucherNo}, #{operator})")
    int insertVoucherLink(@Param("fillId") String fillId, @Param("entryId") String entryId,
                          @Param("voucherNo") String voucherNo, @Param("operator") String operator);

    /** PHASE2-12：交易账户辅助核算维度（每行分录一条；value_code=accountId） */
    @Insert("INSERT INTO journal_entry_line_aux(line_id, dimension_code, value_code) " +
            "VALUES(#{lineId}, 'TRADE_ACCOUNT', #{accountId})")
    int insertTradeAccountAux(@Param("lineId") long lineId, @Param("accountId") String accountId);

    /** 现金行打 CASH_FLOW 辅助核算（投资活动 CF002），与交易记账口径一致 */
    @Insert("INSERT INTO journal_entry_line_aux(line_id, dimension_code, value_code) " +
            "SELECT l.line_id, 'CASH_FLOW', 'CF002' FROM journal_entry_line l " +
            "WHERE l.entry_id = #{entryId} AND l.subject_code = '1002' " +
            "AND NOT EXISTS (SELECT 1 FROM journal_entry_line_aux a " +
            "                WHERE a.line_id = l.line_id AND a.dimension_code = 'CASH_FLOW')")
    int tagInvestingCashFlow(@Param("entryId") String entryId);
}
