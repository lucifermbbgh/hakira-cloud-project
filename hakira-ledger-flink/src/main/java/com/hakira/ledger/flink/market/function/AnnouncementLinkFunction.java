package com.hakira.ledger.flink.market.function;

import com.hakira.ledger.flink.contract.DlqEventWriter;
import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.market.metrics.MarketMetrics;
import com.hakira.ledger.flink.market.model.AnnouncementData;
import com.hakira.ledger.flink.market.model.PositionFact;
import com.hakira.ledger.flink.market.rule.MarketObservationDao;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.rule.ObservationRuleEvaluator;
import com.hakira.ledger.flink.risk.util.RiskJdbc;
import com.hakira.ledger.flink.risk.util.RiskJson;
import org.apache.flink.api.common.state.CheckpointListener;
import org.apache.flink.configuration.Configuration;
import org.apache.flink.streaming.api.functions.ProcessFunction;
import org.apache.flink.util.Collector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * PHASE3-04 B2 公告处理（§4.7）：校验 → announcement_event/revision upsert（FOR UPDATE 事务）→
 * 仅对 data.codes[] 中当前 in-scope 且 STOCK/SSE|SZSE 的 code 建 link（MISASSOCIATED 不复活）→
 * review_status 计算（新 revision/new link → PENDING_REVIEW 并清 reviewed 字段；同 hash 无新 link 保持）。
 */
public class AnnouncementLinkFunction extends ProcessFunction<NormalizedEvent, NormalizedEvent> implements CheckpointListener {
    private static final long serialVersionUID = 1L;
    private static final Logger LOG = LoggerFactory.getLogger(AnnouncementLinkFunction.class);

    private final RiskRunLedger ledger;
    private final MarketMetrics metrics;
    private transient Connection conn;
    private transient MarketObservationDao dao;

    public AnnouncementLinkFunction(RiskRunLedger ledger, MarketMetrics metrics) {
        this.ledger = ledger;
        this.metrics = metrics;
    }

    private boolean isReplay() { return "REPLAY".equals(ledger.getRunMode()); }

    @Override
    public void open(Configuration parameters) throws Exception {
        super.open(parameters);
        conn = RiskJdbc.connect(ledger.getJdbcUrl(), ledger.getJdbcUser(), ledger.getJdbcPassword());
        conn.setAutoCommit(true);
        dao = new MarketObservationDao(conn);
    }

    @Override
    public void close() throws Exception {
        try { metrics.flush(ledger); } catch (Exception ex) { LOG.warn("b2 announcement metrics flush failed: {}", ex.getMessage()); }
        if (conn != null) { try { conn.close(); } catch (Exception ignored) {} }
        super.close();
    }

    @Override
    public void notifyCheckpointComplete(long checkpointId) {
        try { metrics.flush(ledger); } catch (Exception ex) { LOG.warn("b2 announcement metrics flush on checkpoint failed: {}", ex.getMessage()); }
    }

    static class AnnRow {
        String title, url, pdfUrl, publishedAt, precision, category, categoryMethod, categoryRuleVersion, excerpt;
        String codesJson;
        String latestContentHash, latestEventId, reviewStatus, pendingSince;
        int latestRevisionNo;
    }

    @Override
    public void processElement(NormalizedEvent ev, Context ctx, Collector<NormalizedEvent> out) throws Exception {
        long nowMs = System.currentTimeMillis();
        String nowDb = FlinkTime.formatEpochMs(nowMs);
        metrics.recordAnnouncementSeen();
        AnnouncementData.ParseResult pr = AnnouncementData.parse(ev);
        if (!pr.ok()) {
            boolean inserted = DlqEventWriter.write(conn, ev.topic, ev.partitionNo, ev.kafkaOffset, ev.eventId,
                    pr.reasonCode, pr.detail, ev.rawPayloadHash, ev.rawPayload, ledger.getRunId());
            if (inserted) metrics.recordDlq();
            metrics.maybeFlush(ledger, nowMs);
            return;
        }
        AnnouncementData a = pr.data;
        String key = a.announcementKey();
        boolean replay = isReplay();
        boolean prevAuto = conn.getAutoCommit();
        conn.setAutoCommit(false);
        try {
            AnnRow row = selectForUpdate(key);
            boolean newAnnouncement = row == null;
            boolean revisionAdded = false;
            boolean newLink = false;
            if (newAnnouncement) {
                insertEvent(a, key, nowDb, ev.eventId);
                insertRevision(key, 1, a, ev, nowDb, replay);
                revisionAdded = true;
            } else if (a.contentHash.equals(row.latestContentHash)) {
                List<String> merged = AnnouncementData.mergeCodes(row.codesJson, a.codes);
                updateLatestOnly(key, RiskJson.toJson(merged), ev.eventId, a.fetchedAtDb);
            } else {
                int newNo = row.latestRevisionNo + 1;
                insertRevision(key, newNo, a, ev, nowDb, replay);
                List<String> merged = AnnouncementData.mergeCodes(row.codesJson, a.codes);
                updateRevisionEvent(key, newNo, a, merged, ev.eventId);
                revisionAdded = true;
            }

            // 4) links for data.codes[] only
            for (String code : a.codes) {
                MarketObservationDao.InstrumentRow inv = dao.findInstrument(code);
                if (inv == null || !"STOCK".equals(inv.assetType)
                        || !("SSE".equals(inv.market) || "SZSE".equals(inv.market))) continue;
                int[] sc = dao.scopeCounts(code);
                boolean holding = sc[0] > 0;
                boolean manual = sc[1] > 0;
                if (!holding && !manual) continue;
                String linkStatus = selectLinkStatus(key, code);
                if (linkStatus == null) {
                    insertLink(key, code, holding, manual, nowDb);
                    newLink = true;
                } else if ("MISASSOCIATED".equals(linkStatus)) {
                    // 人工误关联不因 revision 自动复活；仅 REOPEN_REVIEW 可恢复
                }
            }

            // 5) review_status
            int pendingLinks = countPendingLinks(key, a.codes);
            int misLinks = countMisLinks(key);
            String currentStatus = newAnnouncement ? "NOT_LINKED" : row.reviewStatus;
            String currentPendingSince = newAnnouncement ? null : row.pendingSince;
            String reviewStatus = currentStatus;
            String pendingSince = currentPendingSince;
            boolean resetReview = false;
            if (revisionAdded) {
                if (pendingLinks > 0) { reviewStatus = "PENDING_REVIEW"; pendingSince = nowDb; resetReview = true; }
                else if (misLinks > 0) { reviewStatus = "MISASSOCIATED"; pendingSince = null; }
                else { reviewStatus = "NOT_LINKED"; pendingSince = null; }
            } else if (newLink) {
                reviewStatus = "PENDING_REVIEW"; pendingSince = nowDb; resetReview = true;
            }
            updateReview(key, reviewStatus, pendingSince, resetReview);
            conn.commit();

            if (newAnnouncement) metrics.recordAnnouncementNew();
            else if (revisionAdded) metrics.recordAnnouncementRevised();
            else metrics.recordAnnouncementDuplicate();
            if (newLink) metrics.recordAnnouncementLinkCreated();
            if (resetReview) metrics.recordPendingReviewCreated();
            metrics.maybeFlush(ledger, nowMs);
        } catch (SQLException | RuntimeException e) {
            try { conn.rollback(); } catch (Exception ignored) {}
            throw e;
        } finally {
            try { conn.setAutoCommit(prevAuto); } catch (Exception ignored) {}
        }
    }

    // ------------------------------------------------------------------ SQL

    private PreparedStatement prepare(String sql) throws SQLException {
        PreparedStatement ps = conn.prepareStatement(sql);
        ps.setQueryTimeout(5);
        return ps;
    }

    private AnnRow selectForUpdate(String key) throws SQLException {
        String sql = "SELECT title, url, pdf_url, published_at, published_at_precision, category, category_method, "
                + "category_rule_version, excerpt, codes_json, latest_content_hash, latest_revision_no, latest_event_id, "
                + "review_status, pending_since FROM announcement_event WHERE announcement_key=? FOR UPDATE";
        try (PreparedStatement ps = prepare(sql)) {
            ps.setString(1, key);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                AnnRow r = new AnnRow();
                r.title = rs.getString(1); r.url = rs.getString(2); r.pdfUrl = rs.getString(3);
                r.publishedAt = com.hakira.ledger.flink.risk.util.DbTime.readDbString(rs, 4);
                r.precision = rs.getString(5); r.category = rs.getString(6); r.categoryMethod = rs.getString(7);
                r.categoryRuleVersion = rs.getString(8); r.excerpt = rs.getString(9); r.codesJson = rs.getString(10);
                r.latestContentHash = rs.getString(11); r.latestRevisionNo = rs.getInt(12); r.latestEventId = rs.getString(13);
                r.reviewStatus = rs.getString(14);
                r.pendingSince = com.hakira.ledger.flink.risk.util.DbTime.readDbString(rs, 15);
                return r;
            }
        }
    }

    private void insertEvent(AnnouncementData a, String key, String nowDb, String eventId) throws SQLException {
        String sql = "INSERT INTO announcement_event (announcement_key, source, source_announcement_id, title, url, pdf_url, "
                + "published_at, published_at_precision, category, category_method, category_rule_version, excerpt, codes_json, "
                + "first_fetched_at, first_visible_at, latest_fetched_at, latest_content_hash, latest_revision_no, "
                + "latest_event_id, review_status, pending_since, reviewed_by, reviewed_at, review_note, created_at, updated_at) "
                + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,NULL,NULL,NULL,NOW(3),NOW(3))";
        try (PreparedStatement ps = prepare(sql)) {
            ps.setString(1, key);
            ps.setString(2, a.source);
            ps.setString(3, a.announcementId);
            ps.setString(4, a.title);
            ps.setString(5, a.url);
            ps.setString(6, a.pdfUrl);
            ps.setString(7, a.publishedAtDb);
            ps.setString(8, a.publishedAtPrecision);
            ps.setString(9, a.category);
            ps.setString(10, a.categoryMethod);
            ps.setString(11, a.categoryRuleVersion);
            ps.setString(12, a.excerpt);
            ps.setString(13, RiskJson.toJson(a.codes));
            ps.setString(14, a.fetchedAtDb);
            ps.setString(15, nowDb);
            ps.setString(16, a.fetchedAtDb);
            ps.setString(17, a.contentHash);
            ps.setInt(18, 1);
            ps.setString(19, eventId);
            ps.setString(20, "NOT_LINKED");
            ps.setString(21, null);
            ps.executeUpdate();
        }
    }

    private void insertRevision(String key, int revisionNo, AnnouncementData a, NormalizedEvent ev,
                                String nowDb, boolean replay) throws SQLException {
        String sql = "INSERT INTO announcement_revision (announcement_key, revision_no, content_hash, event_id, title, "
                + "excerpt, fetched_at, visible_at, is_replay, created_at) VALUES (?,?,?,?,?,?,?,?,?,NOW(3))";
        try (PreparedStatement ps = prepare(sql)) {
            ps.setString(1, key);
            ps.setInt(2, revisionNo);
            ps.setString(3, a.contentHash);
            ps.setString(4, ev.eventId);
            ps.setString(5, a.title);
            ps.setString(6, a.excerpt);
            ps.setString(7, a.fetchedAtDb);
            ps.setString(8, nowDb);
            ps.setInt(9, replay ? 1 : 0);
            ps.executeUpdate();
        }
    }

    private void updateLatestOnly(String key, String codesJson, String eventId, String fetchedAtDb) throws SQLException {
        String sql = "UPDATE announcement_event SET codes_json=?, latest_event_id=?, latest_fetched_at=?, updated_at=NOW(3) "
                + "WHERE announcement_key=?";
        try (PreparedStatement ps = prepare(sql)) {
            ps.setString(1, codesJson);
            ps.setString(2, eventId);
            ps.setString(3, fetchedAtDb);
            ps.setString(4, key);
            ps.executeUpdate();
        }
    }

    private void updateRevisionEvent(String key, int newNo, AnnouncementData a, List<String> merged, String eventId)
            throws SQLException {
        String sql = "UPDATE announcement_event SET title=?, url=?, pdf_url=?, published_at=?, published_at_precision=?, "
                + "category=?, category_method=?, category_rule_version=?, excerpt=?, codes_json=?, latest_content_hash=?, "
                + "latest_revision_no=?, latest_event_id=?, latest_fetched_at=?, updated_at=NOW(3) WHERE announcement_key=?";
        try (PreparedStatement ps = prepare(sql)) {
            ps.setString(1, a.title);
            ps.setString(2, a.url);
            ps.setString(3, a.pdfUrl);
            ps.setString(4, a.publishedAtDb);
            ps.setString(5, a.publishedAtPrecision);
            ps.setString(6, a.category);
            ps.setString(7, a.categoryMethod);
            ps.setString(8, a.categoryRuleVersion);
            ps.setString(9, a.excerpt);
            ps.setString(10, RiskJson.toJson(merged));
            ps.setString(11, a.contentHash);
            ps.setInt(12, newNo);
            ps.setString(13, eventId);
            ps.setString(14, a.fetchedAtDb);
            ps.setString(15, key);
            ps.executeUpdate();
        }
    }

    private String selectLinkStatus(String key, String code) throws SQLException {
        try (PreparedStatement ps = prepare("SELECT link_status FROM announcement_event_stock WHERE announcement_key=? AND code=?")) {
            ps.setString(1, key);
            ps.setString(2, code);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    private void insertLink(String key, String code, boolean holding, boolean manual, String nowDb) throws SQLException {
        List<Map<String, Object>> holdings = holding ? buildHoldings(code) : null;
        Map<String, Object> watchJson = null;
        if (manual) {
            MarketObservationDao.WatchRow w = dao.findWatch(code);
            if (w != null) {
                watchJson = new LinkedHashMap<>();
                watchJson.put("enabled", true);
                watchJson.put("alertBelowPrice", w.alertBelowPrice == null ? null : w.alertBelowPrice.setScale(4, RoundingMode.HALF_UP).toPlainString());
                watchJson.put("alertAbovePrice", w.alertAbovePrice == null ? null : w.alertAbovePrice.setScale(4, RoundingMode.HALF_UP).toPlainString());
                watchJson.put("changePctAbs", w.changePctAbs == null ? null : w.changePctAbs.setScale(4, RoundingMode.HALF_UP).toPlainString());
                watchJson.put("note", w.note);
            } else {
                manual = false;
            }
        }
        String role = holding && manual ? "HOLDING_AND_WATCHLIST" : (holding ? "HOLDING" : "WATCHLIST");
        String why = buildWhy(code, holding, manual, holdings);
        String sql = "INSERT INTO announcement_event_stock (announcement_key, code, link_status, link_role, holdings_json, "
                + "watch_json, why, linked_at, updated_at) VALUES (?,?,'ACTIVE',?,?,?,?,?,NOW(3))";
        try (PreparedStatement ps = prepare(sql)) {
            ps.setString(1, key);
            ps.setString(2, code);
            ps.setString(3, role);
            ps.setString(4, holdings == null ? null : RiskJson.toJson(holdings));
            ps.setString(5, watchJson == null ? null : RiskJson.toJson(watchJson));
            ps.setString(6, why == null ? null : (why.length() > 500 ? why.substring(0, 500) : why));
            ps.setString(7, nowDb);
            ps.executeUpdate();
        }
    }

    private List<Map<String, Object>> buildHoldings(String code) throws SQLException {
        List<PositionFact> positions = dao.positions(code);
        if (positions.isEmpty()) return null;
        List<Map<String, Object>> out = new ArrayList<>();
        for (PositionFact p : positions) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("accountId", p.accountId);
            m.put("qtyTotal", p.qtyTotal);
            m.put("qtyAvailable", p.qtyAvailable);
            m.put("costPrice", p.costPrice == null ? null : p.costPrice.setScale(6, RoundingMode.HALF_UP).toPlainString());
            m.put("portfolioIds", dao.activePortfolioIds(p.accountId));
            m.put("portfolioItemIds", dao.portfolioItemIds(p.accountId, code));

            MarketObservationDao.LatestQuoteRow cur = dao.latestQuote(code);
            BigDecimal price = cur == null ? null : cur.price;
            m.put("priceUsed", price == null ? null : price.setScale(4, RoundingMode.HALF_UP).toPlainString());
            m.put("priceQuoteTime", cur == null ? null : cur.quoteTime);
            m.put("priceSource", cur == null ? null : cur.source);
            m.put("priceStale", cur == null ? null : cur.stale);

            BigDecimal marketValue = null;
            if (price != null && p.qtyTotal != null) {
                marketValue = price.multiply(p.qtyTotal).setScale(2, RoundingMode.HALF_UP);
            }
            m.put("marketValue", marketValue == null ? null : marketValue.toPlainString());

            BigDecimal cash = dao.cashTotal(p.accountId);
            List<PositionFact> acctPositions = dao.positionsByAccount(p.accountId);
            BigDecimal equity = cash == null ? null : cash;
            List<String> missingCodes = new ArrayList<>();
            if (equity != null) {
                for (PositionFact ap : acctPositions) {
                    MarketObservationDao.LatestQuoteRow lq = ap.code.equals(code) ? cur : dao.latestQuote(ap.code);
                    if (lq == null || lq.price == null) {
                        missingCodes.add(ap.code);
                        continue;
                    }
                    equity = equity.add(lq.price.multiply(ap.qtyTotal));
                }
            }
            String nullReason = null;
            if (equity == null) {
                nullReason = "EQUITY_NON_POSITIVE";
            } else if (!missingCodes.isEmpty()) {
                nullReason = "QUOTE_MISSING:" + String.join(",", missingCodes);
            } else if (equity.signum() <= 0) {
                nullReason = "EQUITY_NON_POSITIVE";
            }
            m.put("weightBasis", "EQUITY");
            m.put("equity", equity == null ? null : equity.setScale(2, RoundingMode.HALF_UP).toPlainString());
            if (nullReason == null && marketValue != null) {
                m.put("weightPct", marketValue.divide(equity, 4, RoundingMode.HALF_UP).toPlainString());
                m.put("weightNullReason", null);
            } else {
                m.put("weightPct", null);
                if (nullReason == null) nullReason = "QUOTE_MISSING:" + code;
                m.put("weightNullReason", nullReason);
            }
            out.add(m);
        }
        return out;
    }

    private String buildWhy(String code, boolean holding, boolean manual, List<Map<String, Object>> holdings) {
        List<String> parts = new ArrayList<>();
        if (holding && holdings != null) {
            List<String> accts = new ArrayList<>();
            for (Map<String, Object> h : holdings) accts.add(String.valueOf(h.get("accountId")) + " " + h.get("qtyTotal") + " 股");
            parts.add("持有：" + String.join("、", accts));
            Object pid = holdings.get(0).get("portfolioIds");
            if (pid instanceof List && !((List<?>) pid).isEmpty()) {
                List<String> ps = new ArrayList<>();
                for (Object o : (List<?>) pid) ps.add(String.valueOf(o));
                parts.add("组合 " + String.join("、", ps));
            }
        }
        if (manual) parts.add("手工关注");
        return parts.isEmpty() ? null : String.join("；", parts);
    }

    private int countPendingLinks(String key, List<String> codes) throws SQLException {
        if (codes == null || codes.isEmpty()) return 0;
        StringBuilder in = new StringBuilder();
        for (int i = 0; i < codes.size(); i++) { if (i > 0) in.append(","); in.append("?"); }
        String sql = "SELECT COUNT(*) FROM announcement_event_stock s WHERE s.announcement_key=? AND s.link_status='ACTIVE' "
                + "AND s.code IN (" + in + ") AND (EXISTS (SELECT 1 FROM trade_position tp WHERE tp.code=s.code AND tp.qty_total>0) "
                + "OR EXISTS (SELECT 1 FROM market_watch_item w WHERE w.code=s.code AND w.enabled=1))";
        try (PreparedStatement ps = prepare(sql)) {
            ps.setString(1, key);
            for (int i = 0; i < codes.size(); i++) ps.setString(i + 2, codes.get(i));
            try (ResultSet rs = ps.executeQuery()) { rs.next(); return rs.getInt(1); }
        }
    }

    private int countMisLinks(String key) throws SQLException {
        try (PreparedStatement ps = prepare("SELECT COUNT(*) FROM announcement_event_stock WHERE announcement_key=? AND link_status='MISASSOCIATED'")) {
            ps.setString(1, key);
            try (ResultSet rs = ps.executeQuery()) { rs.next(); return rs.getInt(1); }
        }
    }

    private void updateReview(String key, String reviewStatus, String pendingSince, boolean resetReview) throws SQLException {
        if (resetReview) {
            try (PreparedStatement ps = prepare("UPDATE announcement_event SET review_status=?, pending_since=?, "
                    + "reviewed_by=NULL, reviewed_at=NULL, review_note=NULL, updated_at=NOW(3) WHERE announcement_key=?")) {
                ps.setString(1, reviewStatus);
                ps.setString(2, pendingSince);
                ps.setString(3, key);
                ps.executeUpdate();
            }
        } else {
            try (PreparedStatement ps = prepare("UPDATE announcement_event SET review_status=?, pending_since=?, updated_at=NOW(3) WHERE announcement_key=?")) {
                ps.setString(1, reviewStatus);
                ps.setString(2, pendingSince);
                ps.setString(3, key);
                ps.executeUpdate();
            }
        }
    }
}