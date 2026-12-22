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

/**
 * PHASE2-10 委托管理（订单生命周期）数据访问。
 */
@Mapper
public interface TradeOrderMapper {

    String ORDER_COLUMNS = "o.order_id AS orderId, o.account_id AS accountId, o.code AS code, " +
            "COALESCE(mi.name, ti.name) AS name, o.side AS side, o.order_type AS orderType, " +
            "o.price AS price, o.qty AS qty, o.filled_qty AS filledQty, o.status AS status, " +
            "o.reject_reason AS rejectReason, o.trade_date AS tradeDate, o.source AS source, " +
            "o.strategy AS strategy, o.tif AS tif, o.portfolio_id AS portfolioId, " +
            "o.created_by AS createdBy, o.create_time AS createTime, o.updated_at AS updatedAt, " +
            "o.filled_amount AS filledAmount, o.avg_fill_price AS avgFillPrice, (o.qty - o.filled_qty) AS remainingQty ";

    @Select("SELECT " + ORDER_COLUMNS + "FROM trade_order o " +
            "LEFT JOIN market_instrument mi ON mi.code = o.code " +
            "LEFT JOIN trade_instrument ti ON ti.code = o.code " +
            "WHERE o.order_id = #{orderId}")
    Map<String, Object> selectOrder(@Param("orderId") String orderId);

    @Select("" +
            "<script>" +
            "SELECT " + ORDER_COLUMNS + "FROM trade_order o " +
            "LEFT JOIN market_instrument mi ON mi.code = o.code " +
            "LEFT JOIN trade_instrument ti ON ti.code = o.code " +
            "<where>" +
            "<if test=\"accountId != null and accountId != ''\">AND o.account_id = #{accountId}</if>" +
            "<if test=\"status != null and status != ''\">AND o.status = #{status}</if>" +
            "<if test=\"code != null and code != ''\">AND o.code = #{code}</if>" +
            "<if test=\"side != null and side != ''\">AND o.side = #{side}</if>" +
            "<if test=\"source != null and source != ''\">AND o.source = #{source}</if>" +
            "<if test=\"fromDate != null and fromDate != ''\">AND o.trade_date &gt;= #{fromDate}</if>" +
            "<if test=\"toDate != null and toDate != ''\">AND o.trade_date &lt;= #{toDate}</if>" +
            "</where>" +
            "ORDER BY o.trade_date DESC, o.create_time DESC, o.order_id DESC LIMIT #{offset}, #{size}" +
            "</script>")
    List<Map<String, Object>> pageOrders(@Param("accountId") String accountId,
                                        @Param("status") String status,
                                        @Param("code") String code,
                                        @Param("side") String side,
                                        @Param("source") String source,
                                        @Param("fromDate") String fromDate,
                                        @Param("toDate") String toDate,
                                        @Param("offset") int offset,
                                        @Param("size") int size);

    @Select("" +
            "<script>" +
            "SELECT COUNT(*) FROM trade_order o " +
            "<where>" +
            "<if test=\"accountId != null and accountId != ''\">AND o.account_id = #{accountId}</if>" +
            "<if test=\"status != null and status != ''\">AND o.status = #{status}</if>" +
            "<if test=\"code != null and code != ''\">AND o.code = #{code}</if>" +
            "<if test=\"side != null and side != ''\">AND o.side = #{side}</if>" +
            "<if test=\"source != null and source != ''\">AND o.source = #{source}</if>" +
            "<if test=\"fromDate != null and fromDate != ''\">AND o.trade_date &gt;= #{fromDate}</if>" +
            "<if test=\"toDate != null and toDate != ''\">AND o.trade_date &lt;= #{toDate}</if>" +
            "</where>" +
            "</script>")
    long countOrders(@Param("accountId") String accountId,
                     @Param("status") String status,
                     @Param("code") String code,
                     @Param("side") String side,
                     @Param("source") String source,
                     @Param("fromDate") String fromDate,
                     @Param("toDate") String toDate);

    @Insert("INSERT INTO trade_order(order_id, account_id, code, side, order_type, price, qty, filled_qty, status, " +
            "trade_date, source, strategy, tif, portfolio_id, created_by) " +
            "VALUES(#{orderId}, #{accountId}, #{code}, #{side}, #{orderType}, #{price}, #{qty}, 0, 'NEW', " +
            "#{tradeDate}, #{source}, #{strategy}, #{tif}, #{portfolioId}, #{createdBy})")
    int insertNewOrder(@Param("orderId") String orderId, @Param("accountId") String accountId,
                       @Param("code") String code, @Param("side") String side,
                       @Param("orderType") String orderType, @Param("price") BigDecimal price,
                       @Param("qty") int qty, @Param("tradeDate") LocalDate tradeDate,
                       @Param("source") String source, @Param("strategy") String strategy,
                       @Param("tif") String tif, @Param("portfolioId") String portfolioId,
                       @Param("createdBy") String createdBy);

    @Update("UPDATE trade_order SET filled_qty = #{filledQty}, status = #{status}, reject_reason = #{rejectReason} " +
            "WHERE order_id = #{orderId}")
    int updateOrderState(@Param("orderId") String orderId, @Param("filledQty") int filledQty,
                         @Param("status") String status, @Param("rejectReason") String rejectReason);

    @Select("" +
            "<script>" +
            "SELECT order_id AS orderId, account_id AS accountId, code, side, order_type AS orderType, price, qty, " +
            "filled_qty AS filledQty, filled_amount AS filledAmount, avg_fill_price AS avgFillPrice, " +
            "tif, portfolio_id AS portfolioId, strategy, created_by AS createdBy, " +
            "trade_date AS tradeDate FROM trade_order " +
            "WHERE status IN ('NEW', 'PARTIALLY_FILLED') AND trade_date &lt;= #{tradeDate} " +
            "<if test=\"accountId != null and accountId != ''\">AND account_id = #{accountId}</if> " +
            "ORDER BY order_id" +
            "</script>")
    List<Map<String, Object>> selectOpenOrders(@Param("tradeDate") LocalDate tradeDate,
                                               @Param("accountId") String accountId);

    @Select("" +
            "<script>" +
            "SELECT order_id AS orderId, account_id AS accountId, code, side, qty, tif, trade_date AS tradeDate " +
            "FROM trade_order WHERE status IN ('NEW', 'PARTIALLY_FILLED') AND tif = 'DAY' AND trade_date &lt;= #{tradeDate} " +
            "<if test=\"accountId != null and accountId != ''\">AND account_id = #{accountId}</if> " +
            "ORDER BY order_id" +
            "</script>")
    List<Map<String, Object>> selectDayOrdersToExpire(@Param("tradeDate") LocalDate tradeDate,
                                                     @Param("accountId") String accountId);

    @Update("UPDATE trade_order SET status = 'EXPIRED', reject_reason = #{reason} " +
            "WHERE status IN ('NEW', 'PARTIALLY_FILLED') AND tif = 'DAY' AND trade_date <= #{tradeDate}")
    int expireDayOrders(@Param("tradeDate") LocalDate tradeDate, @Param("reason") String reason);

    @Update("UPDATE trade_order SET filled_qty = #{filledQty}, filled_amount = #{filledAmount}, " +
            "avg_fill_price = #{avgFillPrice}, status = #{status}, reject_reason = #{rejectReason} " +
            "WHERE order_id = #{orderId}")
    int updateOrderFill(@Param("orderId") String orderId, @Param("filledQty") int filledQty,
                        @Param("filledAmount") BigDecimal filledAmount, @Param("avgFillPrice") BigDecimal avgFillPrice,
                        @Param("status") String status, @Param("rejectReason") String rejectReason);

    @Select("SELECT COUNT(*) FROM trade_fill WHERE order_id = #{orderId}")
    int countOrderFills(@Param("orderId") String orderId);

    @Update("UPDATE trade_order SET price = #{price} WHERE order_id = #{orderId}")
    int updateOrderPrice(@Param("orderId") String orderId, @Param("price") BigDecimal price);

    @Update("UPDATE trade_order SET qty = #{qty} WHERE order_id = #{orderId}")
    int updateOrderQty(@Param("orderId") String orderId, @Param("qty") int qty);

    @Select("SELECT open, high, low, close, pre_close AS preClose, trade_status AS tradeStatus, volume " +
            "FROM market_daily_bar WHERE code = #{code} AND trade_date = #{tradeDate}")
    Map<String, Object> selectDailyBar(@Param("code") String code, @Param("tradeDate") LocalDate tradeDate);

    @Select("SELECT code, lot_size AS lotSize, price_limit_pct AS priceLimitPct, commission_rate AS commissionRate, " +
            "commission_min AS commissionMin, stamp_duty_rate AS stampDutyRate, transfer_fee_rate AS transferFeeRate, " +
            "tradable FROM trade_instrument WHERE code = #{code}")
    Map<String, Object> selectInstrument(@Param("code") String code);

    @Select("SELECT is_open AS isOpen FROM market_calendar WHERE trade_date = #{tradeDate}")
    Integer selectCalendarIsOpen(@Param("tradeDate") LocalDate tradeDate);

    @Select("SELECT f.fill_id AS fillId, f.order_id AS orderId, f.account_id AS accountId, f.code, f.side, " +
            "f.price, f.qty, f.amount, f.cost_basis AS costBasis, f.commission, f.stamp_duty AS stampDuty, " +
            "f.transfer_fee AS transferFee, f.trade_date AS tradeDate, f.trade_time AS tradeTime, " +
            "l.entry_id AS entryId, l.voucher_no AS voucherNo " +
            "FROM trade_fill f LEFT JOIN trade_voucher_link l ON l.fill_id = f.fill_id " +
            "WHERE f.order_id = #{orderId} ORDER BY f.trade_date, f.fill_id")
    List<Map<String, Object>> selectOrderFills(@Param("orderId") String orderId);
}
