package com.hakira.ledger.trade.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 交易记账所需的数据访问（trade_* + journal_* + audit_log，与 entry 同库）
 */
@Mapper
public interface TradeMapper {

    @Select("SELECT voucher_no FROM trade_voucher_link WHERE fill_id = #{fillId}")
    String selectVoucherNo(@Param("fillId") String fillId);

    @Select("SELECT entry_id AS entryId, voucher_no AS voucherNo FROM trade_voucher_link WHERE fill_id = #{fillId}")
    Map<String, Object> selectLink(@Param("fillId") String fillId);

    @Select("SELECT COUNT(*) FROM trade_fill WHERE fill_id = #{fillId}")
    int countFill(@Param("fillId") String fillId);

    @Select("SELECT status FROM accounting_period WHERE period = #{period}")
    String selectPeriodStatus(@Param("period") String period);

    @Insert("INSERT IGNORE INTO accounting_period(period, status, version) VALUES(#{period}, 'OPEN', 0)")
    int insertPeriodOpen(@Param("period") String period);

    @Insert("INSERT INTO voucher_sequence(seq_date, seq) VALUES(#{dateStr}, LAST_INSERT_ID(1)) " +
            "ON DUPLICATE KEY UPDATE seq = LAST_INSERT_ID(seq + 1)")
    int nextVoucherSeq(@Param("dateStr") String dateStr);

    @Select("SELECT LAST_INSERT_ID()")
    int lastInsertId();

    @Select("SELECT cash_total, cash_available FROM trade_account WHERE account_id = #{accountId}")
    Map<String, Object> selectAccount(@Param("accountId") String accountId);

    @Update("UPDATE trade_account SET cash_total = #{cash}, cash_available = #{cash} WHERE account_id = #{accountId}")
    int updateAccount(@Param("accountId") String accountId, @Param("cash") BigDecimal cash);

    @Select("SELECT qty_total, qty_available, cost_amount FROM trade_position WHERE account_id = #{accountId} AND code = #{code}")
    Map<String, Object> selectPosition(@Param("accountId") String accountId, @Param("code") String code);

    /** 新建持仓：T+1 —— 当日买入 qty_available=0，日终 unlock 后才可卖（PHASE2-12） */
    @Insert("INSERT INTO trade_position(account_id, code, qty_total, qty_available, cost_amount, cost_price) " +
            "VALUES(#{accountId}, #{code}, #{qty}, 0, #{cost}, #{costPrice})")
    int insertPosition(@Param("accountId") String accountId, @Param("code") String code,
                       @Param("qty") int qty, @Param("cost") BigDecimal cost, @Param("costPrice") BigDecimal costPrice);

    @Update("UPDATE trade_position SET qty_total = #{qty}, qty_available = #{available}, cost_amount = #{cost}, " +
            "cost_price = #{costPrice} WHERE account_id = #{accountId} AND code = #{code}")
    int updatePosition(@Param("accountId") String accountId, @Param("code") String code,
                       @Param("qty") int qty, @Param("available") int available,
                       @Param("cost") BigDecimal cost, @Param("costPrice") BigDecimal costPrice);

    /** T+1 日终解锁：qty_available = qty_total（可按账户过滤；幂等，PHASE2-12） */
    @Update("<script>UPDATE trade_position SET qty_available = qty_total WHERE qty_total &gt; 0 " +
            "<if test='accountId != null and accountId != \"\"'>AND account_id = #{accountId}</if></script>")
    int unlockPositions(@Param("accountId") String accountId);

    @Insert("INSERT INTO trade_account(account_id, name, initial_cash, cash_total, cash_available) " +
            "VALUES(#{accountId}, #{name}, #{initialCash}, #{initialCash}, #{initialCash})")
    int insertAccount(@Param("accountId") String accountId, @Param("name") String name,
                      @Param("initialCash") BigDecimal initialCash);

    @Insert("INSERT IGNORE INTO auxiliary_value(dimension_code, value_code, value_name, status) " +
            "VALUES('TRADE_ACCOUNT', #{accountId}, #{name}, 'ACTIVE')")
    int insertTradeAccountAuxValue(@Param("accountId") String accountId, @Param("name") String name);

    @Insert("INSERT IGNORE INTO trade_order(order_id, account_id, code, side, order_type, qty, filled_qty, status, trade_date) " +
            "VALUES(#{orderId}, #{accountId}, #{code}, #{side}, 'MARKET', #{qty}, #{qty}, 'FILLED', #{tradeDate})")
    int insertOrder(@Param("orderId") String orderId, @Param("accountId") String accountId,
                    @Param("code") String code, @Param("side") String side,
                    @Param("qty") int qty, @Param("tradeDate") LocalDate tradeDate);

    @Insert("INSERT INTO trade_fill(fill_id, order_id, account_id, code, side, price, qty, amount, cost_basis, " +
            "commission, stamp_duty, transfer_fee, trade_date, trade_time) " +
            "VALUES(#{fillId}, #{orderId}, #{accountId}, #{code}, #{side}, #{price}, #{qty}, #{amount}, #{costBasis}, " +
            "#{commission}, #{stampDuty}, #{transferFee}, #{tradeDate}, #{tradeTime})")
    int insertFill(@Param("fillId") String fillId, @Param("orderId") String orderId,
                   @Param("accountId") String accountId, @Param("code") String code,
                   @Param("side") String side, @Param("price") BigDecimal price, @Param("qty") int qty,
                   @Param("amount") BigDecimal amount, @Param("costBasis") BigDecimal costBasis,
                   @Param("commission") BigDecimal commission, @Param("stampDuty") BigDecimal stampDuty,
                   @Param("transferFee") BigDecimal transferFee, @Param("tradeDate") LocalDate tradeDate,
                   @Param("tradeTime") LocalDateTime tradeTime);

    @Insert("INSERT INTO journal_entry(entry_id, entry_date, voucher_no, description, total_debit, total_credit, status, version) " +
            "VALUES(#{entryId}, #{entryDate}, #{voucherNo}, #{description}, #{total}, #{total}, 'POSTED', 0)")
    int insertEntry(@Param("entryId") String entryId, @Param("entryDate") LocalDate entryDate,
                    @Param("voucherNo") String voucherNo, @Param("description") String description,
                    @Param("total") BigDecimal total);

    @Insert("INSERT INTO journal_entry_line(entry_id, entry_date, line_no, subject_code, subject_name, description, debit_amount, credit_amount) " +
            "VALUES(#{entryId}, #{entryDate}, #{lineNo}, #{subjectCode}, #{subjectName}, #{description}, #{debit}, #{credit})")
    int insertLine(@Param("entryId") String entryId, @Param("entryDate") LocalDate entryDate,
                   @Param("lineNo") int lineNo, @Param("subjectCode") String subjectCode,
                   @Param("subjectName") String subjectName, @Param("description") String description,
                   @Param("debit") BigDecimal debit, @Param("credit") BigDecimal credit);

    /** 现金行打 CASH_FLOW 辅助核算（投资活动 CF002），供现金流量表聚合 */
    @Insert("INSERT INTO journal_entry_line_aux(line_id, dimension_code, value_code) " +
            "SELECT l.line_id, 'CASH_FLOW', 'CF002' FROM journal_entry_line l " +
            "WHERE l.entry_id = #{entryId} AND l.subject_code = '1002' " +
            "AND NOT EXISTS (SELECT 1 FROM journal_entry_line_aux a " +
            "                WHERE a.line_id = l.line_id AND a.dimension_code = 'CASH_FLOW')")
    int tagInvestingCashFlow(@Param("entryId") String entryId);

    @Insert("INSERT INTO trade_voucher_link(fill_id, entry_id, voucher_no, operator) " +
            "VALUES(#{fillId}, #{entryId}, #{voucherNo}, #{operator})")
    int insertLink(@Param("fillId") String fillId, @Param("entryId") String entryId,
                   @Param("voucherNo") String voucherNo, @Param("operator") String operator);

    @Insert("INSERT INTO audit_log(operation, operator, entity_type, entity_id, detail) " +
            "VALUES(#{operation}, #{operator}, #{entityType}, #{entityId}, #{detail})")
    int insertAudit(@Param("operation") String operation, @Param("operator") String operator,
                    @Param("entityType") String entityType, @Param("entityId") String entityId,
                    @Param("detail") String detail);

    @Select("SELECT COALESCE(SUM(debit_amount - credit_amount), 0) FROM journal_entry_line " +
            "WHERE subject_code = #{subject} AND entry_date >= #{from} AND entry_date < #{to}")
    BigDecimal subjectBalance(@Param("subject") String subject, @Param("from") LocalDate from, @Param("to") LocalDate to);

    @Select("SELECT COALESCE(SUM(cost_amount), 0) FROM trade_position")
    BigDecimal totalPositionCost();

    @Select("SELECT COALESCE(SUM(amount - cost_basis), 0) FROM trade_fill WHERE side = 'SELL'")
    BigDecimal realizedGross();

    @Select("SELECT COALESCE(SUM(commission + stamp_duty + transfer_fee), 0) FROM trade_fill")
    BigDecimal totalFee();

    @Select("SELECT p.code AS code, COALESCE(mi.name, ti.name) AS name, p.qty_total AS quantity, " +
            "p.qty_available AS qtyAvailable, p.cost_amount AS costAmount, p.cost_price AS costPrice, " +
            "COALESCE(p.last_price, lp.close) AS lastPrice, " +
            "ROUND(p.qty_total * COALESCE(p.last_price, lp.close, p.cost_price), 2) AS marketValue, " +
            "ROUND(p.qty_total * COALESCE(p.last_price, lp.close, p.cost_price) - p.cost_amount, 2) AS unrealizedPnl " +
            "FROM trade_position p " +
            "LEFT JOIN trade_instrument ti ON ti.code = p.code " +
            "LEFT JOIN market_instrument mi ON mi.code = p.code " +
            "LEFT JOIN market_daily_bar lp ON lp.code=p.code AND lp.trade_date=(SELECT MAX(b.trade_date) FROM market_daily_bar b WHERE b.code=p.code) " +
            "WHERE p.qty_total > 0 ORDER BY p.code")
    List<Map<String, Object>> listPositions();

    @Select("SELECT p.account_id AS accountId, p.code AS code, COALESCE(mi.name, ti.name) AS name, p.qty_total AS quantity, " +
            "p.qty_available AS qtyAvailable, p.cost_amount AS costAmount, p.cost_price AS costPrice, " +
            "COALESCE(p.last_price, lp.close) AS lastPrice, " +
            "ROUND(p.qty_total * COALESCE(p.last_price, lp.close, p.cost_price), 2) AS marketValue, " +
            "ROUND(p.qty_total * COALESCE(p.last_price, lp.close, p.cost_price) - p.cost_amount, 2) AS unrealizedPnl " +
            "FROM trade_position p " +
            "LEFT JOIN trade_instrument ti ON ti.code = p.code " +
            "LEFT JOIN market_instrument mi ON mi.code = p.code " +
            "LEFT JOIN market_daily_bar lp ON lp.code=p.code AND lp.trade_date=(SELECT MAX(b.trade_date) FROM market_daily_bar b WHERE b.code=p.code) " +
            "WHERE p.account_id = #{accountId} AND p.qty_total > 0 ORDER BY p.code")
    List<Map<String, Object>> listPositionsByAccount(@Param("accountId") String accountId);

    @Select("SELECT COUNT(*) FROM trade_position WHERE account_id = #{accountId} AND qty_total > 0")
    long countActivePositions(@Param("accountId") String accountId);

    @Select("SELECT p.account_id AS accountId, p.code AS code, COALESCE(mi.name, ti.name) AS name, p.qty_total AS quantity, " +
            "p.qty_available AS qtyAvailable, p.cost_amount AS costAmount, p.cost_price AS costPrice, " +
            "COALESCE(p.last_price, lp.close) AS lastPrice, " +
            "ROUND(p.qty_total * COALESCE(p.last_price, lp.close, p.cost_price), 2) AS marketValue, " +
            "ROUND(p.qty_total * COALESCE(p.last_price, lp.close, p.cost_price) - p.cost_amount, 2) AS unrealizedPnl " +
            "FROM trade_position p " +
            "LEFT JOIN trade_instrument ti ON ti.code = p.code " +
            "LEFT JOIN market_instrument mi ON mi.code = p.code " +
            "LEFT JOIN market_daily_bar lp ON lp.code=p.code AND lp.trade_date=(SELECT MAX(b.trade_date) FROM market_daily_bar b WHERE b.code=p.code) " +
            "WHERE p.account_id = #{accountId} AND p.qty_total > 0 ORDER BY p.code LIMIT #{limit} OFFSET #{offset}")
    List<Map<String, Object>> listActivePositionsPage(@Param("accountId") String accountId, @Param("limit") int limit, @Param("offset") int offset);

    /** 账户级科目余额（PHASE2-12）：带 TRADE_ACCOUNT 辅助维度；历史无维度分录归属默认户 SIM-001。 */
    @Select("SELECT COALESCE(SUM(l.debit_amount - l.credit_amount), 0) FROM journal_entry_line l " +
            "WHERE l.subject_code = #{subject} AND l.entry_date >= #{from} AND l.entry_date < #{to} " +
            "AND (EXISTS (SELECT 1 FROM journal_entry_line_aux a WHERE a.line_id = l.line_id " +
            "             AND a.dimension_code = 'TRADE_ACCOUNT' AND a.value_code = #{accountId}) " +
            " OR (#{accountId} = 'SIM-001' AND NOT EXISTS (SELECT 1 FROM journal_entry_line_aux a " +
            "             WHERE a.line_id = l.line_id AND a.dimension_code = 'TRADE_ACCOUNT')))")
    BigDecimal subjectBalanceByAccount(@Param("subject") String subject, @Param("accountId") String accountId,
                                       @Param("from") LocalDate from, @Param("to") LocalDate to);

    @Select("SELECT COALESCE(SUM(cost_amount), 0) FROM trade_position WHERE account_id = #{accountId}")
    BigDecimal totalPositionCostByAccount(@Param("accountId") String accountId);

    @Select("SELECT COALESCE(SUM(amount - cost_basis), 0) FROM trade_fill WHERE side = 'SELL' AND account_id = #{accountId}")
    BigDecimal realizedGrossByAccount(@Param("accountId") String accountId);

    @Select("SELECT COALESCE(SUM(commission + stamp_duty + transfer_fee), 0) FROM trade_fill WHERE account_id = #{accountId}")
    BigDecimal totalFeeByAccount(@Param("accountId") String accountId);

    @Select("SELECT f.code AS code, COALESCE(SUM(l.debit_amount - l.credit_amount), 0) AS ledgerCost " +
            "FROM journal_entry_line l " +
            "JOIN trade_voucher_link vl ON vl.entry_id = l.entry_id " +
            "JOIN trade_fill f ON f.fill_id = vl.fill_id " +
            "WHERE l.subject_code = '1101' AND f.account_id = #{accountId} GROUP BY f.code")
    List<Map<String, Object>> ledgerCostByCodeByAccount(@Param("accountId") String accountId);

    @Select("SELECT account_id AS accountId, name, initial_cash AS initialCash, " +
            "cash_total AS cashTotal, cash_available AS cashAvailable " +
            "FROM trade_account WHERE account_id = #{accountId}")
    Map<String, Object> selectAccountSummary(@Param("accountId") String accountId);

    /** 按标的汇总 1101 账簿余额（每张凭证对应一笔成交，可按 fill.code 归集） */
    @Select("SELECT f.code AS code, COALESCE(SUM(l.debit_amount - l.credit_amount), 0) AS ledgerCost " +
            "FROM journal_entry_line l " +
            "JOIN trade_voucher_link vl ON vl.entry_id = l.entry_id " +
            "JOIN trade_fill f ON f.fill_id = vl.fill_id " +
            "WHERE l.subject_code = '1101' GROUP BY f.code")
    List<Map<String, Object>> ledgerCostByCode();

    /** 标的字典（前端下拉） */
    @Select("SELECT code, name, market, asset_class, currency, lot_size, tick_size, price_limit_pct, t_plus " +
            "FROM trade_instrument ORDER BY code")
    List<Map<String, Object>> listInstruments();

    /** 模拟账户字典 */
    @Select("SELECT account_id, name, initial_cash, cash_total, cash_available FROM trade_account ORDER BY account_id")
    List<Map<String, Object>> listAccounts();

    // ==================== 查询接口（PHASE-21 前端准备） ====================

    @Select("<script>SELECT COUNT(*) FROM trade_fill WHERE 1=1" +
            "<if test='code != null and code != \"\"'> AND code = #{code}</if>" +
            "<if test='side != null and side != \"\"'> AND side = #{side}</if>" +
            "<if test='fromDate != null and fromDate != \"\"'> AND trade_date &gt;= #{fromDate}</if>" +
            "<if test='toDate != null and toDate != \"\"'> AND trade_date &lt;= #{toDate}</if>" +
            "</script>")
    long countFills(@Param("code") String code, @Param("side") String side,
                    @Param("fromDate") String fromDate, @Param("toDate") String toDate);

    @Select("<script>SELECT f.fill_id AS fillId, f.order_id AS orderId, f.account_id AS accountId, " +
            "f.code AS code, COALESCE(mi.name, ti.name) AS name, f.side AS side, " +
            "f.price AS price, f.qty AS qty, f.amount AS amount, f.cost_basis AS costBasis, " +
            "f.commission AS commission, f.stamp_duty AS stampDuty, f.transfer_fee AS transferFee, " +
            "f.trade_date AS tradeDate, f.trade_time AS tradeTime " +
            "FROM trade_fill f " +
            "LEFT JOIN market_instrument mi ON mi.code = f.code " +
            "LEFT JOIN trade_instrument ti ON ti.code = f.code WHERE 1=1" +
            "<if test='code != null and code != \"\"'> AND f.code = #{code}</if>" +
            "<if test='side != null and side != \"\"'> AND f.side = #{side}</if>" +
            "<if test='fromDate != null and fromDate != \"\"'> AND f.trade_date &gt;= #{fromDate}</if>" +
            "<if test='toDate != null and toDate != \"\"'> AND f.trade_date &lt;= #{toDate}</if>" +
            " ORDER BY f.trade_date DESC, f.fill_id DESC LIMIT #{offset}, #{size}</script>")
    List<Map<String, Object>> pageFills(@Param("code") String code, @Param("side") String side,
                                        @Param("fromDate") String fromDate, @Param("toDate") String toDate,
                                        @Param("offset") int offset, @Param("size") int size);

    @Select("SELECT COUNT(*) FROM trade_order")
    long countOrders();

    @Select("SELECT o.order_id AS orderId, o.account_id AS accountId, o.code AS code, " +
            "COALESCE(mi.name, ti.name) AS name, o.side AS side, o.order_type AS orderType, " +
            "o.qty AS qty, o.filled_qty AS filledQty, o.status AS status, " +
            "o.trade_date AS tradeDate, o.create_time AS createTime " +
            "FROM trade_order o " +
            "LEFT JOIN market_instrument mi ON mi.code = o.code " +
            "LEFT JOIN trade_instrument ti ON ti.code = o.code " +
            "ORDER BY o.trade_date DESC, o.order_id DESC LIMIT #{offset}, #{size}")
    List<Map<String, Object>> pageOrders(@Param("offset") int offset, @Param("size") int size);

    @Select("<script>SELECT trade_date AS tradeDate, " +
            "COALESCE(SUM(CASE WHEN side = 'SELL' THEN amount - cost_basis ELSE 0 END), 0) AS realizedGross, " +
            "COALESCE(SUM(commission + stamp_duty + transfer_fee), 0) AS fees " +
            "FROM trade_fill WHERE trade_date &gt;= #{fromDate} AND trade_date &lt;= #{toDate} " +
            "<if test='accountId != null and accountId != \"\"'>AND account_id = #{accountId}</if> " +
            "GROUP BY trade_date ORDER BY trade_date</script>")
    List<Map<String, Object>> pnlDaily(@Param("fromDate") String fromDate, @Param("toDate") String toDate,
                                       @Param("accountId") String accountId);
}
