package com.hakira.ledger.quant.alert.mapper;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** PHASE3-03 B1 证据链只读查询（业务表 / canonical / 日志表；只 SELECT，不写）。 */
@Repository
@RequiredArgsConstructor
public class AlertEvidenceMapper {

    private final JdbcTemplate jdbcTemplate;

    private static String placeholders(int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) sb.append(i == 0 ? "?" : ",?");
        return sb.toString();
    }

    public List<Map<String, Object>> selectSourceEvents(Collection<String> eventIds) {
        if (eventIds == null || eventIds.isEmpty()) return List.of();
        List<Object> args = new ArrayList<>(eventIds);
        return jdbcTemplate.queryForList(
                "SELECT event_id AS eventId, event_type AS eventType, source, schema_version AS schemaVersion, "
                + "occurred_at AS occurredAt, published_at AS publishedAt, received_at AS receivedAt, "
                + "visible_at AS visibleAt, topic, partition_no AS partitionNo, kafka_offset AS kafkaOffset, "
                + "trade_date AS tradeDate, raw_payload_hash AS rawPayloadHash, raw_payload AS rawPayload, "
                + "data_json AS dataJson, ingest_run_id AS ingestRunId, event_id_origin AS eventIdOrigin "
                + "FROM stream_event_record WHERE event_id IN (" + placeholders(eventIds.size()) + ")",
                args.toArray());
    }

    public Map<String, Object> selectOrder(String orderId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT order_id AS orderId, account_id AS accountId, code, side, order_type AS orderType, price, "
                + "qty, filled_qty AS filledQty, status, reject_reason AS rejectReason, trade_date AS tradeDate, "
                + "create_time AS createTime FROM trade_order WHERE order_id = ?", orderId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public Map<String, Object> selectFill(String fillId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT fill_id AS fillId, order_id AS orderId, account_id AS accountId, code, side, price, qty, "
                + "amount, cost_basis AS costBasis, commission, stamp_duty AS stampDuty, "
                + "transfer_fee AS transferFee, trade_date AS tradeDate, trade_time AS tradeTime "
                + "FROM trade_fill WHERE fill_id = ?", fillId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public Map<String, Object> selectVoucherLink(String fillId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT fill_id AS fillId, entry_id AS entryId, voucher_no AS voucherNo, operator, "
                + "create_time AS createTime FROM trade_voucher_link WHERE fill_id = ?", fillId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public Map<String, Object> selectVoucher(String entryId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT entry_id AS entryId, entry_date AS entryDate, voucher_no AS voucherNo, description, "
                + "total_debit AS totalDebit, total_credit AS totalCredit, status, version, "
                + "create_time AS createTime FROM journal_entry WHERE entry_id = ?", entryId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public List<Map<String, Object>> selectVoucherLines(String entryId, LocalDate entryDate) {
        return jdbcTemplate.queryForList(
                "SELECT line_id AS lineId, entry_id AS entryId, entry_date AS entryDate, line_no AS lineNo, "
                + "subject_code AS subjectCode, subject_name AS subjectName, description, "
                + "debit_amount AS debitAmount, credit_amount AS creditAmount FROM journal_entry_line "
                + "WHERE entry_id = ? AND entry_date = ? ORDER BY line_no ASC", entryId, entryDate);
    }

    public List<Map<String, Object>> selectEntriesByVoucherNo(String voucherNo, String excludeEntryId) {
        return jdbcTemplate.queryForList(
                "SELECT entry_id AS entryId, entry_date AS entryDate, voucher_no AS voucherNo, description, "
                + "total_debit AS totalDebit, total_credit AS totalCredit, status, create_time AS createTime "
                + "FROM journal_entry WHERE voucher_no = ? AND entry_id <> ? ORDER BY entry_id ASC LIMIT 20",
                voucherNo, excludeEntryId == null ? "" : excludeEntryId);
    }

    public Map<String, Object> selectAccountCurrent(String accountId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT account_id AS accountId, cash_total AS cashTotal, cash_available AS cashAvailable, "
                + "frozen_cash AS frozenCash, update_time AS updateTime FROM trade_account WHERE account_id = ?",
                accountId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public Map<String, Object> selectConsumeLog(String eventId, String bizKey) {
        StringBuilder sql = new StringBuilder(
                "SELECT event_id AS eventId, event_type AS eventType, biz_key AS bizKey, status, entry_id AS entryId, "
                + "voucher_no AS voucherNo, retry_count AS retryCount, error_msg AS errorMsg, "
                + "created_at AS createdAt, updated_at AS updatedAt FROM event_consume_log WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (eventId == null && bizKey == null) return null;
        if (eventId != null && bizKey != null) {
            sql.append(" AND (event_id = ? OR biz_key = ?)"); args.add(eventId); args.add(bizKey);
        } else if (eventId != null) { sql.append(" AND event_id = ?"); args.add(eventId); }
        else { sql.append(" AND biz_key = ?"); args.add(bizKey); }
        sql.append(" ORDER BY updated_at DESC LIMIT 1");
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql.toString(), args.toArray());
        return rows.isEmpty() ? null : rows.get(0);
    }

    public Map<String, Object> selectTradeOutbox(String eventId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT event_id AS eventId, event_type AS eventType, status, retry_count AS retryCount, "
                + "last_error AS lastError, create_time AS createTime, update_time AS updateTime "
                + "FROM trade_event_outbox WHERE event_id = ?", eventId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public List<Map<String, Object>> selectTradeOpsLog(Collection<String> entityIds) {
        if (entityIds == null || entityIds.isEmpty()) return List.of();
        List<Object> args = new ArrayList<>(entityIds);
        String sql = "SELECT occurred_at AS occurredAt, operator, action, entity_type AS entityType, "
                + "entity_id AS entityId, detail FROM trade_ops_log WHERE entity_id IN (" + placeholders(entityIds.size()) + ")"
                + " AND action IN ('ORDER_CREATED','ORDER_CANCELLED','ORDER_AMENDED','ORDER_EXECUTED','ORDER_FILLED','ACCOUNT_OPENED')"
                + " ORDER BY occurred_at DESC, id DESC LIMIT 20";
        return jdbcTemplate.queryForList(sql, args.toArray());
    }

    public List<Map<String, Object>> selectAuditLog(Collection<String> entityIds) {
        if (entityIds == null || entityIds.isEmpty()) return List.of();
        List<Object> args = new ArrayList<>(entityIds);
        String sql = "SELECT log_id AS logId, operation, operator, entity_type AS entityType, entity_id AS entityId, "
                + "detail, create_time AS createTime FROM audit_log WHERE entity_id IN (" + placeholders(entityIds.size()) + ")"
                + " ORDER BY log_id DESC LIMIT 20";
        return jdbcTemplate.queryForList(sql, args.toArray());
    }
}
