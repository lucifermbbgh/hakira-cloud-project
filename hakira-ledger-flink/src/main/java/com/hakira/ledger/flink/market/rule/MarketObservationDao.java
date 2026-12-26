package com.hakira.ledger.flink.market.rule;

import com.hakira.ledger.flink.market.model.PortfolioThresholdRow;
import com.hakira.ledger.flink.market.model.PositionFact;
import com.hakira.ledger.flink.risk.util.DbTime;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/** B2 只读观测查询（范围/手工关注/持仓/组合阈值/公告关联辅助）；全部 PreparedStatement + queryTimeout=3s。 */
public class MarketObservationDao {
    private final Connection conn;

    public MarketObservationDao(Connection conn) { this.conn = conn; }

    private PreparedStatement prepare(String sql) throws SQLException {
        PreparedStatement ps = conn.prepareStatement(sql);
        ps.setQueryTimeout(3);
        return ps;
    }

    public static class WatchRow {
        public String code;
        public boolean enabled;
        public BigDecimal alertBelowPrice;
        public BigDecimal alertAbovePrice;
        public BigDecimal changePctAbs;
        public String note;
    }

    /** @return int[]{holdingCount, manualCount} */
    public int[] scopeCounts(String code) throws SQLException {
        String sql = "SELECT (SELECT COUNT(*) FROM trade_position WHERE code=? AND qty_total>0), "
                + "(SELECT COUNT(*) FROM market_watch_item WHERE code=? AND enabled=1)";
        try (PreparedStatement ps = prepare(sql)) {
            ps.setString(1, code);
            ps.setString(2, code);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return new int[]{0, 0};
                return new int[]{rs.getInt(1), rs.getInt(2)};
            }
        }
    }

    public WatchRow findWatch(String code) throws SQLException {
        String sql = "SELECT code, enabled, alert_below_price, alert_above_price, change_pct_abs, note "
                + "FROM market_watch_item WHERE code=? AND enabled=1";
        try (PreparedStatement ps = prepare(sql)) {
            ps.setString(1, code);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                WatchRow w = new WatchRow();
                w.code = rs.getString(1);
                w.enabled = rs.getInt(2) != 0;
                w.alertBelowPrice = rs.getBigDecimal(3);
                w.alertAbovePrice = rs.getBigDecimal(4);
                w.changePctAbs = rs.getBigDecimal(5);
                w.note = rs.getString(6);
                return w;
            }
        }
    }

    public List<PositionFact> positions(String code) throws SQLException {
        String sql = "SELECT account_id, qty_total, qty_available, cost_price FROM trade_position "
                + "WHERE code=? AND qty_total>0 ORDER BY account_id";
        List<PositionFact> out = new ArrayList<>();
        try (PreparedStatement ps = prepare(sql)) {
            ps.setString(1, code);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(position(code, rs));
            }
        }
        return out;
    }

    public List<PositionFact> positionsByAccount(String accountId) throws SQLException {
        String sql = "SELECT code, qty_total, qty_available, cost_price FROM trade_position "
                + "WHERE account_id=? AND qty_total>0 ORDER BY code";
        List<PositionFact> out = new ArrayList<>();
        try (PreparedStatement ps = prepare(sql)) {
            ps.setString(1, accountId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    PositionFact p = new PositionFact();
                    p.accountId = accountId;
                    p.code = rs.getString(1);
                    p.qtyTotal = rs.getBigDecimal(2);
                    p.qtyAvailable = rs.getBigDecimal(3);
                    p.costPrice = rs.getBigDecimal(4);
                    out.add(p);
                }
            }
        }
        return out;
    }

    private static PositionFact position(String code, ResultSet rs) throws SQLException {
        PositionFact p = new PositionFact();
        p.accountId = rs.getString(1);
        p.code = code;
        p.qtyTotal = rs.getBigDecimal(2);
        p.qtyAvailable = rs.getBigDecimal(3);
        p.costPrice = rs.getBigDecimal(4);
        return p;
    }

    public List<PortfolioThresholdRow> thresholds(String accountId, String code) throws SQLException {
        String sql = "SELECT p.portfolio_id, prl.default_stop_loss_pct, prl.default_take_profit_pct, "
                + "pi.stop_loss_pct AS item_stop, pi.take_profit_pct AS item_take, "
                + "(pi.code IS NOT NULL AND pi.enabled = 1) AS item_enabled "
                + "FROM portfolio p "
                + "LEFT JOIN portfolio_risk_limit prl ON prl.portfolio_id = p.portfolio_id "
                + "LEFT JOIN portfolio_item pi ON pi.portfolio_id = p.portfolio_id AND pi.code = ? "
                + "WHERE p.account_id = ? AND p.status = 'ACTIVE' ORDER BY p.portfolio_id";
        List<PortfolioThresholdRow> out = new ArrayList<>();
        try (PreparedStatement ps = prepare(sql)) {
            ps.setString(1, code);
            ps.setString(2, accountId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    PortfolioThresholdRow r = new PortfolioThresholdRow();
                    r.portfolioId = rs.getString(1);
                    r.defaultStopLossPct = rs.getBigDecimal(2);
                    r.defaultTakeProfitPct = rs.getBigDecimal(3);
                    r.itemStopLossPct = rs.getBigDecimal(4);
                    r.itemTakeProfitPct = rs.getBigDecimal(5);
                    r.itemEnabled = rs.getInt(6) != 0;
                    out.add(r);
                }
            }
        }
        return out;
    }

    public static class InstrumentRow {
        public String code;
        public String name;
        public String market;
        public String assetType;
        public String status;
    }

    public InstrumentRow findInstrument(String code) throws SQLException {
        String sql = "SELECT code, name, market, asset_type, status FROM market_instrument WHERE code=?";
        try (PreparedStatement ps = prepare(sql)) {
            ps.setString(1, code);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                InstrumentRow r = new InstrumentRow();
                r.code = rs.getString(1);
                r.name = rs.getString(2);
                r.market = rs.getString(3);
                r.assetType = rs.getString(4);
                r.status = rs.getString(5);
                return r;
            }
        }
    }

    public BigDecimal cashTotal(String accountId) throws SQLException {
        try (PreparedStatement ps = prepare("SELECT cash_total FROM trade_account WHERE account_id=?")) {
            ps.setString(1, accountId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getBigDecimal(1) : null;
            }
        }
    }

    public static class LatestQuoteRow {
        public BigDecimal price;
        public String quoteTime;
        public String source;
        public boolean stale;
    }

    public LatestQuoteRow latestQuote(String code) throws SQLException {
        String sql = "SELECT price, quote_time, source, stale FROM market_quote_snapshot "
                + "WHERE code=? AND price IS NOT NULL ORDER BY quote_time DESC, visible_at DESC LIMIT 1";
        try (PreparedStatement ps = prepare(sql)) {
            ps.setString(1, code);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                LatestQuoteRow q = new LatestQuoteRow();
                q.price = rs.getBigDecimal(1);
                q.quoteTime = DbTime.readDbString(rs, 2);
                q.source = rs.getString(3);
                q.stale = rs.getInt(4) != 0;
                return q;
            }
        }
    }

    public List<String> activePortfolioIds(String accountId) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = prepare("SELECT portfolio_id FROM portfolio WHERE account_id=? AND status='ACTIVE' ORDER BY portfolio_id")) {
            ps.setString(1, accountId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(rs.getString(1));
            }
        }
        return out;
    }

    public List<String> portfolioItemIds(String accountId, String code) throws SQLException {
        List<String> out = new ArrayList<>();
        String sql = "SELECT pi.portfolio_id FROM portfolio p JOIN portfolio_item pi ON pi.portfolio_id = p.portfolio_id "
                + "WHERE p.account_id=? AND p.status='ACTIVE' AND pi.code=? AND pi.enabled=1 ORDER BY pi.portfolio_id";
        try (PreparedStatement ps = prepare(sql)) {
            ps.setString(1, accountId);
            ps.setString(2, code);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) out.add(rs.getString(1));
            }
        }
        return out;
    }
}
