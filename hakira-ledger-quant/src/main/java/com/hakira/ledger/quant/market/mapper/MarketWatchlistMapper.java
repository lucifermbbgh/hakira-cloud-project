package com.hakira.ledger.quant.market.mapper;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** PHASE3-04 B2 关注列表读/写（market_watch_item + 持仓/组合只读查询 + audit_log 镜像）。 */
@Repository
@RequiredArgsConstructor
public class MarketWatchlistMapper {
    private final JdbcTemplate jdbcTemplate;

    public List<Map<String, Object>> listActivePositions() {
        return jdbcTemplate.queryForList(
                "SELECT p.account_id AS accountId, a.name AS accountName, p.code AS code, p.qty_total AS qtyTotal, "
                + "p.qty_available AS qtyAvailable, p.cost_price AS costPrice FROM trade_position p "
                + "LEFT JOIN trade_account a ON a.account_id = p.account_id "
                + "WHERE p.qty_total > 0 ORDER BY p.code ASC, p.account_id ASC");
    }

    public List<Map<String, Object>> listActiveManual() {
        return jdbcTemplate.queryForList(
                "SELECT code, enabled, alert_below_price AS alertBelowPrice, alert_above_price AS alertAbovePrice, "
                + "change_pct_abs AS changePctAbs, note, created_by AS createdBy, updated_by AS updatedBy, "
                + "created_at AS createdAt, updated_at AS updatedAt FROM market_watch_item "
                + "WHERE enabled = 1 ORDER BY code ASC");
    }

    public Map<String, Object> selectWatchItem(String code) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT code, enabled, alert_below_price AS alertBelowPrice, alert_above_price AS alertAbovePrice, "
                + "change_pct_abs AS changePctAbs, note, created_by AS createdBy, updated_by AS updatedBy, "
                + "created_at AS createdAt, updated_at AS updatedAt FROM market_watch_item WHERE code = ?", code);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public List<Map<String, Object>> listInstruments() {
        return jdbcTemplate.queryForList(
                "SELECT code, name, market, asset_type AS assetType, status FROM market_instrument ORDER BY code ASC");
    }

    public List<Map<String, Object>> listActivePortfolios() {
        return jdbcTemplate.queryForList(
                "SELECT portfolio_id AS portfolioId, account_id AS accountId FROM portfolio "
                + "WHERE status = 'ACTIVE' ORDER BY portfolio_id ASC");
    }

    public List<Map<String, Object>> listEnabledPortfolioItems() {
        return jdbcTemplate.queryForList(
                "SELECT portfolio_id AS portfolioId, code FROM portfolio_item WHERE enabled = 1");
    }

    public int upsertWatchItem(String code, BigDecimal below, BigDecimal above, BigDecimal changePctAbs,
            String note, String operator) {
        return jdbcTemplate.update(
                "INSERT INTO market_watch_item (code, enabled, alert_below_price, alert_above_price, change_pct_abs, note, "
                + "created_by, updated_by) VALUES (?, 1, ?, ?, ?, ?, ?, ?) "
                + "ON DUPLICATE KEY UPDATE enabled=1, alert_below_price=VALUES(alert_below_price), "
                + "alert_above_price=VALUES(alert_above_price), change_pct_abs=VALUES(change_pct_abs), "
                + "note=VALUES(note), updated_by=VALUES(updated_by)",
                code, below, above, changePctAbs, note, operator, operator);
    }

    public int deleteWatchItem(String code) {
        return jdbcTemplate.update("DELETE FROM market_watch_item WHERE code = ?", code);
    }

    public int countActiveManual(String code) {
        Long n = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM market_watch_item WHERE code = ? AND enabled = 1", Long.class, code);
        return n == null ? 0 : n.intValue();
    }

    public Map<String, Object> selectDailyMoveRuleParams() {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT params_json AS paramsJson FROM alert_rule WHERE rule_code = 'QUOTE_DAILY_MOVE' "
                + "AND rule_version = '1.0' LIMIT 1");
        return rows.isEmpty() ? null : rows.get(0);
    }

    public int insertAuditLog(String operation, String operator, String entityType, String entityId, String detail) {
        return jdbcTemplate.update(
                "INSERT INTO audit_log(operation, operator, entity_type, entity_id, detail) VALUES(?,?,?,?,?)",
                operation, operator, entityType, entityId, detail);
    }
}
