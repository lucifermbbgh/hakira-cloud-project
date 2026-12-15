package com.hakira.ledger.trade.mapper;

import com.hakira.ledger.trade.dto.portfolio.PortfolioSummary;
import com.hakira.ledger.trade.dto.portfolio.RiskAlertView;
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

/**
 * PHASE2-06 组合与风控：组合/成分/限额、持仓与行情读取、风控告警。
 */
@Mapper
public interface PortfolioMapper {

    // ==================== 组合 ====================

    @Select("SELECT p.portfolio_id AS portfolioId, p.name AS name, p.account_id AS accountId, " +
            "a.name AS accountName, p.status AS status, p.description AS description, " +
            "(SELECT COUNT(*) FROM portfolio_item i WHERE i.portfolio_id = p.portfolio_id) AS itemCount " +
            "FROM portfolio p LEFT JOIN trade_account a ON a.account_id = p.account_id " +
            "ORDER BY p.portfolio_id")
    List<PortfolioSummary> listPortfolios();

    @Select("SELECT portfolio_id AS portfolioId, name AS name, account_id AS accountId, " +
            "status AS status, description AS description FROM portfolio WHERE portfolio_id = #{portfolioId}")
    Map<String, Object> selectPortfolio(@Param("portfolioId") String portfolioId);

    @Select("SELECT portfolio_id FROM portfolio ORDER BY portfolio_id")
    List<String> allPortfolioIds();

    @Select("SELECT portfolio_id FROM portfolio WHERE account_id = #{accountId} ORDER BY portfolio_id")
    List<String> portfolioIdsByAccount(@Param("accountId") String accountId);

    @Select("SELECT COUNT(*) FROM portfolio WHERE account_id = #{accountId} AND name = #{name}")
    int countByName(@Param("accountId") String accountId, @Param("name") String name);

    @Insert("INSERT INTO portfolio(portfolio_id, name, account_id, status, description) " +
            "VALUES(#{portfolioId}, #{name}, #{accountId}, 'ACTIVE', #{description})")
    int insertPortfolio(@Param("portfolioId") String portfolioId, @Param("name") String name,
                        @Param("accountId") String accountId, @Param("description") String description);

    // ==================== 成分 ====================

    @Select("SELECT code AS code, target_weight AS targetWeight, stop_loss_pct AS stopLossPct, " +
            "take_profit_pct AS takeProfitPct FROM portfolio_item WHERE portfolio_id = #{portfolioId} " +
            "ORDER BY target_weight DESC, code")
    List<Map<String, Object>> listItems(@Param("portfolioId") String portfolioId);

    @Insert("INSERT INTO portfolio_item(portfolio_id, code, target_weight, stop_loss_pct, take_profit_pct, enabled) " +
            "VALUES(#{portfolioId}, #{code}, #{targetWeight}, #{stopLossPct}, #{takeProfitPct}, 1)")
    int insertItem(@Param("portfolioId") String portfolioId, @Param("code") String code,
                   @Param("targetWeight") BigDecimal targetWeight, @Param("stopLossPct") BigDecimal stopLossPct,
                   @Param("takeProfitPct") BigDecimal takeProfitPct);

    @Delete("DELETE FROM portfolio_item WHERE portfolio_id = #{portfolioId}")
    int deleteItems(@Param("portfolioId") String portfolioId);

    // ==================== 限额 ====================

    @Select("SELECT portfolio_id AS portfolioId, max_single_weight AS maxSingleWeight, " +
            "max_total_position AS maxTotalPosition, max_order_amount AS maxOrderAmount, " +
            "default_stop_loss_pct AS defaultStopLossPct, default_take_profit_pct AS defaultTakeProfitPct, " +
            "DATE_FORMAT(updated_at, '%Y-%m-%d %H:%i:%s') AS updatedAt " +
            "FROM portfolio_risk_limit WHERE portfolio_id = #{portfolioId}")
    Map<String, Object> selectLimit(@Param("portfolioId") String portfolioId);

    @Insert("INSERT INTO portfolio_risk_limit(portfolio_id, max_single_weight, max_total_position, " +
            "max_order_amount, default_stop_loss_pct, default_take_profit_pct) " +
            "VALUES(#{portfolioId}, #{maxSingleWeight}, #{maxTotalPosition}, #{maxOrderAmount}, " +
            "#{defaultStopLossPct}, #{defaultTakeProfitPct}) " +
            "ON DUPLICATE KEY UPDATE max_single_weight=VALUES(max_single_weight), " +
            "max_total_position=VALUES(max_total_position), max_order_amount=VALUES(max_order_amount), " +
            "default_stop_loss_pct=VALUES(default_stop_loss_pct), default_take_profit_pct=VALUES(default_take_profit_pct)")
    int upsertLimit(@Param("portfolioId") String portfolioId, @Param("maxSingleWeight") BigDecimal maxSingleWeight,
                    @Param("maxTotalPosition") BigDecimal maxTotalPosition, @Param("maxOrderAmount") BigDecimal maxOrderAmount,
                    @Param("defaultStopLossPct") BigDecimal defaultStopLossPct,
                    @Param("defaultTakeProfitPct") BigDecimal defaultTakeProfitPct);

    // ==================== 账户 / 持仓 / 行情 ====================

    @Select("SELECT account_id AS accountId, name AS name, cash_total AS cashTotal, " +
            "cash_available AS cashAvailable FROM trade_account WHERE account_id = #{accountId}")
    Map<String, Object> selectAccount(@Param("accountId") String accountId);

    @Select("SELECT code AS code, qty_total AS qtyTotal, qty_available AS qtyAvailable, " +
            "cost_amount AS costAmount, cost_price AS costPrice, last_price AS lastPrice " +
            "FROM trade_position WHERE account_id = #{accountId} ORDER BY code")
    List<Map<String, Object>> listPositions(@Param("accountId") String accountId);

    /** 最新日线收盘价（无行情为空） */
    @Select("SELECT close FROM market_daily_bar WHERE code = #{code} ORDER BY trade_date DESC LIMIT 1")
    BigDecimal latestPrice(@Param("code") String code);

    @Select("SELECT name FROM market_instrument WHERE code = #{code}")
    String marketName(@Param("code") String code);

    @Select("SELECT name FROM trade_instrument WHERE code = #{code}")
    String tradeName(@Param("code") String code);

    @Select("SELECT lot_size FROM market_instrument WHERE code = #{code}")
    Integer marketLotSize(@Param("code") String code);

    @Select("SELECT lot_size FROM trade_instrument WHERE code = #{code}")
    Integer tradeLotSize(@Param("code") String code);

    // ==================== 风控告警 ====================

    @Insert("INSERT INTO risk_alert(alert_id, portfolio_id, account_id, code, rule_type, severity, status, " +
            "message, metric_value, limit_value, trade_date, created_at) " +
            "VALUES(#{alertId}, #{portfolioId}, #{accountId}, #{code}, #{ruleType}, #{severity}, 'OPEN', " +
            "#{message}, #{metricValue}, #{limitValue}, #{tradeDate}, NOW())")
    int insertAlert(@Param("alertId") String alertId, @Param("portfolioId") String portfolioId,
                    @Param("accountId") String accountId, @Param("code") String code,
                    @Param("ruleType") String ruleType, @Param("severity") String severity,
                    @Param("message") String message, @Param("metricValue") BigDecimal metricValue,
                    @Param("limitValue") BigDecimal limitValue, @Param("tradeDate") LocalDate tradeDate);

    @Select("SELECT COUNT(*) FROM risk_alert WHERE portfolio_id = #{portfolioId} AND rule_type = #{ruleType} " +
            "AND status = 'OPEN' AND ((#{code} IS NULL AND code IS NULL) OR code = #{code})")
    int countOpenAlert(@Param("portfolioId") String portfolioId, @Param("code") String code,
                       @Param("ruleType") String ruleType);

    @Select("<script>SELECT a.alert_id AS alertId, a.portfolio_id AS portfolioId, a.account_id AS accountId, " +
            "a.code AS code, COALESCE(mi.name, ti.name) AS codeName, a.rule_type AS ruleType, " +
            "a.severity AS severity, a.status AS status, a.message AS message, " +
            "a.metric_value AS metricValue, a.limit_value AS limitValue, " +
            "DATE_FORMAT(a.trade_date, '%Y-%m-%d') AS tradeDate, " +
            "DATE_FORMAT(a.created_at, '%Y-%m-%d %H:%i:%s') AS createdAt, " +
            "DATE_FORMAT(a.acked_at, '%Y-%m-%d %H:%i:%s') AS ackedAt, a.acked_by AS ackedBy " +
            "FROM risk_alert a " +
            "LEFT JOIN market_instrument mi ON mi.code = a.code " +
            "LEFT JOIN trade_instrument ti ON ti.code = a.code " +
            "WHERE 1=1" +
            "<if test='portfolioId != null and portfolioId != \"\"'> AND a.portfolio_id = #{portfolioId}</if>" +
            "<if test='status != null and status != \"\"'> AND a.status = #{status}</if>" +
            "<if test='ruleType != null and ruleType != \"\"'> AND a.rule_type = #{ruleType}</if>" +
            " ORDER BY a.created_at DESC, a.alert_id DESC LIMIT #{limit}</script>")
    List<RiskAlertView> listAlerts(@Param("portfolioId") String portfolioId, @Param("status") String status,
                                   @Param("ruleType") String ruleType, @Param("limit") int limit);

    @Select("<script>SELECT a.alert_id AS alertId, a.portfolio_id AS portfolioId, a.account_id AS accountId, " +
            "a.code AS code, COALESCE(mi.name, ti.name) AS codeName, a.rule_type AS ruleType, " +
            "a.severity AS severity, a.status AS status, a.message AS message, " +
            "a.metric_value AS metricValue, a.limit_value AS limitValue, " +
            "DATE_FORMAT(a.trade_date, '%Y-%m-%d') AS tradeDate, " +
            "DATE_FORMAT(a.created_at, '%Y-%m-%d %H:%i:%s') AS createdAt, " +
            "DATE_FORMAT(a.acked_at, '%Y-%m-%d %H:%i:%s') AS ackedAt, a.acked_by AS ackedBy " +
            "FROM risk_alert a " +
            "LEFT JOIN market_instrument mi ON mi.code = a.code " +
            "LEFT JOIN trade_instrument ti ON ti.code = a.code " +
            "WHERE a.alert_id = #{alertId}</script>")
    RiskAlertView alertView(@Param("alertId") String alertId);

    @Select("SELECT alert_id AS alertId, status AS status FROM risk_alert WHERE alert_id = #{alertId}")
    Map<String, Object> selectAlert(@Param("alertId") String alertId);

    @Update("UPDATE risk_alert SET status = 'ACKED', acked_at = NOW(), acked_by = #{operator} " +
            "WHERE alert_id = #{alertId} AND status = 'OPEN'")
    int ackAlert(@Param("alertId") String alertId, @Param("operator") String operator);
}
