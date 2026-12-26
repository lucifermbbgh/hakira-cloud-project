package com.hakira.ledger.flink.risk.rule;

import com.hakira.ledger.flink.risk.util.DbTime;

import java.io.Serializable;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/** 只读观测 JDBC（PreparedStatement，queryTimeout=3s）。只执行 SELECT，不写业务表。 */
public class RiskObservationDao implements Serializable {
    private static final long serialVersionUID = 1L;
    private final String url;
    private final String user;
    private final String password;
    private transient Connection conn;

    public RiskObservationDao(String url, String user, String password) {
        this.url = url;
        this.user = user;
        this.password = password;
    }

    public RiskObservationDao(Connection conn) {
        this.url = null;
        this.user = null;
        this.password = null;
        this.conn = conn;
    }

    public void open() throws SQLException {
        if (conn == null || conn.isClosed()) conn = connectWithRetry();
    }

    private Connection connectWithRetry() throws SQLException {
        SQLException last = null;
        for (int i = 0; i < 3; i++) {
            try {
                Connection c = com.hakira.ledger.flink.risk.util.RiskJdbc.connect(url, user, password);
                c.setAutoCommit(true);
                return c;
            } catch (SQLException e) {
                last = e;
            }
        }
        throw last == null ? new SQLException("cannot connect to db") : last;
    }

    private Connection connection() throws SQLException {
        if (conn == null || conn.isClosed()) conn = connectWithRetry();
        return conn;
    }

    private PreparedStatement prepare(String sql) throws SQLException {
        PreparedStatement ps = connection().prepareStatement(sql);
        ps.setQueryTimeout(3);
        return ps;
    }

    public void close() {
        if (conn != null) { try { conn.close(); } catch (Exception ignored) {} conn = null; }
    }

    public static class AccountRow {
        public BigDecimal cashTotal;
        public BigDecimal cashAvailable;
        public String updateTime;
    }

    public AccountRow findAccount(String accountId) throws SQLException {
        String sql = "SELECT cash_total, cash_available, update_time FROM trade_account WHERE account_id=?";
        try (PreparedStatement ps = prepare(sql)) {
            ps.setString(1, accountId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                AccountRow r = new AccountRow();
                r.cashTotal = rs.getBigDecimal(1);
                r.cashAvailable = rs.getBigDecimal(2);
                r.updateTime = DbTime.readDbString(rs, 3);
                return r;
            }
        }
    }

    public static class OrderRow {
        public String orderId;
        public String accountId;
        public String code;
        public String side;
        public String orderType;
        public BigDecimal price;
        public BigDecimal qty;
        public BigDecimal filledQty;
        public String status;
        public String rejectReason;
        public String tradeDate;
    }

    public OrderRow findOrder(String orderId) throws SQLException {
        String sql = "SELECT order_id, account_id, code, side, order_type, price, qty, filled_qty, status, reject_reason, trade_date "
                + "FROM trade_order WHERE order_id=?";
        try (PreparedStatement ps = prepare(sql)) {
            ps.setString(1, orderId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                OrderRow r = new OrderRow();
                r.orderId = rs.getString(1);
                r.accountId = rs.getString(2);
                r.code = rs.getString(3);
                r.side = rs.getString(4);
                r.orderType = rs.getString(5);
                r.price = rs.getBigDecimal(6);
                r.qty = rs.getBigDecimal(7);
                r.filledQty = rs.getBigDecimal(8);
                r.status = rs.getString(9);
                r.rejectReason = rs.getString(10);
                r.tradeDate = DbTime.readDbString(rs, 11);
                return r;
            }
        }
    }

    public boolean journalVisible(String entryId) throws SQLException {
        String sql = "SELECT 1 FROM journal_entry WHERE entry_id=?";
        try (PreparedStatement ps = prepare(sql)) {
            ps.setString(1, entryId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    public static class JournalRow {
        public String entryId;
        public String entryDate;
        public String voucherNo;
        public BigDecimal totalDebit;
        public BigDecimal totalCredit;
        public String status;
    }

    public JournalRow findJournal(String entryId) throws SQLException {
        String sql = "SELECT entry_id, entry_date, voucher_no, total_debit, total_credit, status FROM journal_entry WHERE entry_id=?";
        try (PreparedStatement ps = prepare(sql)) {
            ps.setString(1, entryId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                JournalRow r = new JournalRow();
                r.entryId = rs.getString(1);
                r.entryDate = DbTime.readDbString(rs, 2);
                r.voucherNo = rs.getString(3);
                r.totalDebit = rs.getBigDecimal(4);
                r.totalCredit = rs.getBigDecimal(5);
                r.status = rs.getString(6);
                return r;
            }
        }
    }

    public static class LineSums {
        public BigDecimal debitSum = BigDecimal.ZERO;
        public BigDecimal creditSum = BigDecimal.ZERO;
        public long lineCount;
    }

    public LineSums findLineSums(String entryId) throws SQLException {
        String sql = "SELECT COALESCE(SUM(debit_amount),0), COALESCE(SUM(credit_amount),0), COUNT(*) "
                + "FROM journal_entry_line WHERE entry_id=?";
        try (PreparedStatement ps = prepare(sql)) {
            ps.setString(1, entryId);
            try (ResultSet rs = ps.executeQuery()) {
                LineSums s = new LineSums();
                if (rs.next()) {
                    BigDecimal d = rs.getBigDecimal(1);
                    BigDecimal c = rs.getBigDecimal(2);
                    s.debitSum = d == null ? BigDecimal.ZERO : d;
                    s.creditSum = c == null ? BigDecimal.ZERO : c;
                    s.lineCount = rs.getLong(3);
                }
                return s;
            }
        }
    }

    public static class LinkRow {
        public String fillId;
        public String entryId;
        public String voucherNo;
        public String createTime;
    }

    public LinkRow findLinkByEntryId(String entryId) throws SQLException {
        return findLink("entry_id", entryId);
    }

    public LinkRow findLinkByFillId(String fillId) throws SQLException {
        return findLink("fill_id", fillId);
    }

    private LinkRow findLink(String column, String value) throws SQLException {
        String sql = "SELECT fill_id, entry_id, voucher_no, create_time FROM trade_voucher_link WHERE " + column + "=?";
        try (PreparedStatement ps = prepare(sql)) {
            ps.setString(1, value);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                LinkRow r = new LinkRow();
                r.fillId = rs.getString(1);
                r.entryId = rs.getString(2);
                r.voucherNo = rs.getString(3);
                r.createTime = DbTime.readDbString(rs, 4);
                return r;
            }
        }
    }

    public static class FillRow {
        public String fillId;
        public String accountId;
        public String code;
        public String side;
        public BigDecimal amount;
        public BigDecimal costBasis;
        public BigDecimal commission;
        public BigDecimal stampDuty;
        public BigDecimal transferFee;
    }

    public FillRow findFill(String fillId) throws SQLException {
        String sql = "SELECT fill_id, account_id, code, side, amount, cost_basis, commission, stamp_duty, transfer_fee "
                + "FROM trade_fill WHERE fill_id=?";
        try (PreparedStatement ps = prepare(sql)) {
            ps.setString(1, fillId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                FillRow r = new FillRow();
                r.fillId = rs.getString(1);
                r.accountId = rs.getString(2);
                r.code = rs.getString(3);
                r.side = rs.getString(4);
                r.amount = rs.getBigDecimal(5);
                r.costBasis = rs.getBigDecimal(6);
                r.commission = rs.getBigDecimal(7);
                r.stampDuty = rs.getBigDecimal(8);
                r.transferFee = rs.getBigDecimal(9);
                return r;
            }
        }
    }

    public static class ConsumeLogRow {
        public String status;
        public String entryId;
        public String voucherNo;
        public String errorMsg;
    }

    public ConsumeLogRow findConsumeLog(String eventId, String fillId) throws SQLException {
        String sql = "SELECT status, entry_id, voucher_no, error_msg FROM event_consume_log "
                + "WHERE event_id=? OR biz_key=? ORDER BY CASE WHEN event_id=? THEN 0 ELSE 1 END LIMIT 1";
        try (PreparedStatement ps = prepare(sql)) {
            ps.setString(1, eventId);
            ps.setString(2, fillId);
            ps.setString(3, eventId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                ConsumeLogRow r = new ConsumeLogRow();
                r.status = rs.getString(1);
                r.entryId = rs.getString(2);
                r.voucherNo = rs.getString(3);
                r.errorMsg = rs.getString(4);
                return r;
            }
        }
    }
}
