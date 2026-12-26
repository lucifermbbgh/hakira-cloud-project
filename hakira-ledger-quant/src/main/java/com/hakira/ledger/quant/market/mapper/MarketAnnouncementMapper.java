package com.hakira.ledger.quant.market.mapper;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** PHASE3-04 B2 公告读/复核写（announcement_event/revision/event_stock/review_action + audit_log 镜像）。 */
@Repository
@RequiredArgsConstructor
public class MarketAnnouncementMapper {
    private final JdbcTemplate jdbcTemplate;

    private static final String EVENT_COLS =
            "e.announcement_key AS announcementKey, e.source, e.source_announcement_id AS sourceAnnouncementId, "
            + "e.title, e.url, e.pdf_url AS pdfUrl, e.published_at AS publishedAt, "
            + "e.published_at_precision AS publishedAtPrecision, e.category, e.category_method AS categoryMethod, "
            + "e.category_rule_version AS categoryRuleVersion, e.excerpt, e.codes_json AS codesJson, "
            + "e.first_fetched_at AS firstFetchedAt, e.first_visible_at AS firstVisibleAt, "
            + "e.latest_fetched_at AS latestFetchedAt, e.latest_content_hash AS latestContentHash, "
            + "e.latest_revision_no AS latestRevisionNo, e.latest_event_id AS latestEventId, "
            + "e.review_status AS reviewStatus, e.pending_since AS pendingSince, e.reviewed_by AS reviewedBy, "
            + "e.reviewed_at AS reviewedAt, e.review_note AS reviewNote";

    private static String where(List<String> statuses, String code, LocalDateTime from, LocalDateTime to,
            List<Object> args) {
        StringBuilder sql = new StringBuilder(" WHERE 1=1");
        if (statuses != null && !statuses.isEmpty()) {
            sql.append(" AND e.review_status IN (");
            for (int i = 0; i < statuses.size(); i++) sql.append(i == 0 ? "?" : ",?");
            sql.append(")");
            args.addAll(statuses);
        }
        if (code != null) {
            sql.append(" AND EXISTS (SELECT 1 FROM announcement_event_stock s WHERE s.announcement_key = e.announcement_key AND s.code = ?)");
            args.add(code);
        }
        if (from != null) { sql.append(" AND e.published_at >= ?"); args.add(from); }
        if (to != null) { sql.append(" AND e.published_at < ?"); args.add(to); }
        return sql.toString();
    }

    public List<Map<String, Object>> listAnnouncements(List<String> statuses, String code, LocalDateTime from,
            LocalDateTime to, int limit, int offset) {
        List<Object> args = new ArrayList<>();
        String sql = "SELECT " + EVENT_COLS + " FROM announcement_event e" + where(statuses, code, from, to, args)
                + " ORDER BY e.published_at DESC, e.announcement_key ASC LIMIT ? OFFSET ?";
        args.add(limit); args.add(offset);
        return jdbcTemplate.queryForList(sql, args.toArray());
    }

    public long countAnnouncements(List<String> statuses, String code, LocalDateTime from, LocalDateTime to) {
        List<Object> args = new ArrayList<>();
        String sql = "SELECT COUNT(*) FROM announcement_event e" + where(statuses, code, from, to, args);
        Long n = jdbcTemplate.queryForObject(sql, Long.class, args.toArray());
        return n == null ? 0L : n;
    }

    public Map<String, Object> selectAnnouncement(String announcementKey) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT " + EVENT_COLS + " FROM announcement_event e WHERE e.announcement_key = ?", announcementKey);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public Map<String, Object> selectAnnouncementForUpdate(String announcementKey) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT " + EVENT_COLS + " FROM announcement_event e WHERE e.announcement_key = ? FOR UPDATE",
                announcementKey);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public List<Map<String, Object>> listLinks(String announcementKey) {
        return jdbcTemplate.queryForList(
                "SELECT s.announcement_key AS announcementKey, s.code, s.link_status AS linkStatus, "
                + "s.link_role AS linkRole, s.holdings_json AS holdingsJson, s.watch_json AS watchJson, s.why, "
                + "s.linked_at AS linkedAt, s.misassociated_by AS misassociatedBy, "
                + "s.misassociated_at AS misassociatedAt, s.misassociated_reason AS misassociatedReason, "
                + "i.name AS name, i.market AS market, i.asset_type AS assetType "
                + "FROM announcement_event_stock s LEFT JOIN market_instrument i ON i.code = s.code "
                + "WHERE s.announcement_key = ? ORDER BY s.code ASC", announcementKey);
    }

    public List<Map<String, Object>> listRevisions(String announcementKey) {
        return jdbcTemplate.queryForList(
                "SELECT revision_no AS revisionNo, content_hash AS contentHash, event_id AS eventId, title, excerpt, "
                + "fetched_at AS fetchedAt, visible_at AS visibleAt, is_replay AS isReplay "
                + "FROM announcement_revision WHERE announcement_key = ? ORDER BY revision_no ASC", announcementKey);
    }

    public List<Map<String, Object>> listReviewActions(String announcementKey) {
        return jdbcTemplate.queryForList(
                "SELECT seq, action_id AS actionId, action, code, request_id AS requestId, operator, "
                + "operator_roles AS operatorRoles, note, reason, from_status AS fromStatus, to_status AS toStatus, "
                + "state_after_json AS stateAfterJson, created_at AS createdAt FROM announcement_review_action "
                + "WHERE announcement_key = ? ORDER BY seq ASC", announcementKey);
    }

    public Map<String, Object> selectReviewActionByRequestId(String announcementKey, String requestId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT seq, action_id AS actionId, announcement_key AS announcementKey, action, code, "
                + "request_id AS requestId, operator, operator_roles AS operatorRoles, note, reason, "
                + "from_status AS fromStatus, to_status AS toStatus, state_after_json AS stateAfterJson, "
                + "created_at AS createdAt FROM announcement_review_action "
                + "WHERE announcement_key = ? AND request_id = ?", announcementKey, requestId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private static void bind(PreparedStatement ps, int i, Object v) throws SQLException {
        if (v == null) ps.setObject(i, null);
        else if (v instanceof LocalDateTime t) ps.setObject(i, t);
        else if (v instanceof Boolean b) ps.setObject(i, b ? 1 : 0);
        else ps.setObject(i, v);
    }

    public long insertReviewAction(Map<String, Object> a) {
        KeyHolder kh = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO announcement_review_action (action_id, announcement_key, action, code, request_id, "
                    + "operator, operator_roles, note, reason, from_status, to_status, state_after_json, created_at) "
                    + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)", new String[]{"seq"});
            bind(ps, 1, a.get("actionId"));
            bind(ps, 2, a.get("announcementKey"));
            bind(ps, 3, a.get("action"));
            bind(ps, 4, a.get("code"));
            bind(ps, 5, a.get("requestId"));
            bind(ps, 6, a.get("operator"));
            bind(ps, 7, a.get("operatorRoles"));
            bind(ps, 8, a.get("note"));
            bind(ps, 9, a.get("reason"));
            bind(ps, 10, a.get("fromStatus"));
            bind(ps, 11, a.get("toStatus"));
            bind(ps, 12, a.get("stateAfterJson"));
            bind(ps, 13, a.get("createdAt"));
            return ps;
        }, kh);
        Number key = kh.getKey();
        if (key == null) throw new IllegalStateException("announcement_review_action seq 未返回");
        return key.longValue();
    }

    public int updateEventReviewed(String announcementKey, String status, String operator, LocalDateTime now,
            String note) {
        return jdbcTemplate.update(
                "UPDATE announcement_event SET review_status=?, reviewed_by=?, reviewed_at=?, review_note=?, "
                + "pending_since=NULL WHERE announcement_key = ?",
                status, operator, now, note, announcementKey);
    }

    public int markLinkMisassociated(String announcementKey, String code, String operator, LocalDateTime now,
            String reason) {
        return jdbcTemplate.update(
                "UPDATE announcement_event_stock SET link_status='MISASSOCIATED', misassociated_by=?, "
                + "misassociated_at=?, misassociated_reason=? WHERE announcement_key = ? AND code = ? "
                + "AND link_status = 'ACTIVE'", operator, now, reason, announcementKey, code);
    }

    public int reopenEvent(String announcementKey, LocalDateTime now) {
        return jdbcTemplate.update(
                "UPDATE announcement_event SET review_status='PENDING_REVIEW', reviewed_by=NULL, reviewed_at=NULL, "
                + "review_note=NULL, pending_since=? WHERE announcement_key = ?", now, announcementKey);
    }

    public int restoreMisassociatedLinks(String announcementKey, List<String> codes) {
        if (codes == null || codes.isEmpty()) return 0;
        StringBuilder sql = new StringBuilder("UPDATE announcement_event_stock SET link_status='ACTIVE', "
                + "misassociated_by=NULL, misassociated_at=NULL, misassociated_reason=NULL "
                + "WHERE announcement_key = ? AND link_status='MISASSOCIATED' AND code IN (");
        List<Object> args = new ArrayList<>();
        args.add(announcementKey);
        for (int i = 0; i < codes.size(); i++) { sql.append(i == 0 ? "?" : ",?"); args.add(codes.get(i)); }
        sql.append(")");
        return jdbcTemplate.update(sql.toString(), args.toArray());
    }

    public List<Map<String, Object>> countByReviewStatus() {
        return jdbcTemplate.queryForList(
                "SELECT review_status AS reviewStatus, COUNT(*) AS cnt FROM announcement_event GROUP BY review_status");
    }

    public int insertAuditLog(String operation, String operator, String entityType, String entityId, String detail) {
        return jdbcTemplate.update(
                "INSERT INTO audit_log(operation, operator, entity_type, entity_id, detail) VALUES(?,?,?,?,?)",
                operation, operator, entityType, entityId, detail);
    }
}
