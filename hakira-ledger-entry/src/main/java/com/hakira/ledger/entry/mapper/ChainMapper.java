package com.hakira.ledger.entry.mapper;

import com.hakira.ledger.entry.dto.chain.ChainBlockView;
import com.hakira.ledger.entry.dto.chain.ChainReconcileView;
import com.hakira.ledger.entry.dto.chain.ChainRecordView;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * PHASE2-07 区块链存证（本地哈希账本 / Merkle 锚定）Mapper。
 */
@Mapper
public interface ChainMapper {

    // ==================== 区块 ====================

    @Select("SELECT height AS height, block_hash AS blockHash, prev_hash AS prevHash, merkle_root AS merkleRoot, " +
            "anchor_type AS anchorType, period AS period, item_count AS itemCount, note AS note, " +
            "DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s') AS createdAt " +
            "FROM chain_block ORDER BY height DESC LIMIT #{offset}, #{size}")
    List<ChainBlockView> listBlocks(@Param("offset") int offset, @Param("size") int size);

    @Select("SELECT height AS height, block_hash AS blockHash, prev_hash AS prevHash, merkle_root AS merkleRoot, " +
            "anchor_type AS anchorType, period AS period, item_count AS itemCount, note AS note, " +
            "DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s') AS createdAt " +
            "FROM chain_block WHERE height = #{height}")
    ChainBlockView blockByHeight(@Param("height") long height);

    @Select("SELECT height AS height, block_hash AS blockHash, prev_hash AS prevHash, merkle_root AS merkleRoot, " +
            "anchor_type AS anchorType, period AS period, item_count AS itemCount, note AS note, " +
            "DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s') AS createdAt " +
            "FROM chain_block ORDER BY height")
    List<ChainBlockView> allBlocks();

    @Select("SELECT COUNT(*) FROM chain_block")
    long countBlocks();

    @Select("SELECT COALESCE(MAX(height), 0) FROM chain_block")
    long maxHeight();

    @Select("SELECT block_hash FROM chain_block ORDER BY height DESC LIMIT 1")
    String lastBlockHash();

    @Insert("INSERT INTO chain_block(height, block_hash, prev_hash, merkle_root, anchor_type, period, item_count, note, created_at) " +
            "VALUES(#{height}, #{blockHash}, #{prevHash}, #{merkleRoot}, #{anchorType}, #{period}, #{itemCount}, #{note}, #{createdAt})")
    int insertBlock(@Param("height") long height, @Param("blockHash") String blockHash, @Param("prevHash") String prevHash,
                    @Param("merkleRoot") String merkleRoot, @Param("anchorType") String anchorType, @Param("period") String period,
                    @Param("itemCount") int itemCount, @Param("note") String note, @Param("createdAt") LocalDateTime createdAt);

    // ==================== 记录 ====================

    @Insert("INSERT INTO chain_record(block_height, record_index, record_type, biz_key, payload_hash, leaf_hash, summary, created_at) " +
            "VALUES(#{blockHeight}, #{recordIndex}, #{recordType}, #{bizKey}, #{payloadHash}, #{leafHash}, #{summary}, #{createdAt})")
    int insertRecord(@Param("blockHeight") long blockHeight, @Param("recordIndex") int recordIndex,
                     @Param("recordType") String recordType, @Param("bizKey") String bizKey,
                     @Param("payloadHash") String payloadHash, @Param("leafHash") String leafHash,
                     @Param("summary") String summary, @Param("createdAt") LocalDateTime createdAt);

    @Select("SELECT record_id AS recordId, block_height AS blockHeight, record_index AS recordIndex, " +
            "record_type AS recordType, biz_key AS bizKey, payload_hash AS payloadHash, leaf_hash AS leafHash, " +
            "summary AS summary, DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s') AS createdAt " +
            "FROM chain_record WHERE block_height = #{height} ORDER BY record_index")
    List<ChainRecordView> recordsByBlock(@Param("height") long height);

    @Select("SELECT record_id AS recordId, block_height AS blockHeight, record_index AS recordIndex, " +
            "record_type AS recordType, biz_key AS bizKey, payload_hash AS payloadHash, leaf_hash AS leafHash, " +
            "summary AS summary, DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s') AS createdAt " +
            "FROM chain_record WHERE record_type = #{recordType} AND biz_key = #{bizKey}")
    ChainRecordView recordByBiz(@Param("recordType") String recordType, @Param("bizKey") String bizKey);

    @Select("SELECT record_id AS recordId, block_height AS blockHeight, record_index AS recordIndex, " +
            "record_type AS recordType, biz_key AS bizKey, payload_hash AS payloadHash, leaf_hash AS leafHash, " +
            "summary AS summary, DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s') AS createdAt " +
            "FROM chain_record WHERE record_type = 'VOUCHER' ORDER BY record_id")
    List<ChainRecordView> voucherRecords();

    @Select("SELECT record_id AS recordId, block_height AS blockHeight, record_index AS recordIndex, " +
            "record_type AS recordType, biz_key AS bizKey, payload_hash AS payloadHash, leaf_hash AS leafHash, " +
            "summary AS summary, DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s') AS createdAt " +
            "FROM chain_record WHERE record_type = 'AUDIT_EVENT' ORDER BY record_id")
    List<ChainRecordView> auditRecords();

    @Select("SELECT record_id AS recordId, block_height AS blockHeight, record_index AS recordIndex, " +
            "record_type AS recordType, biz_key AS bizKey, payload_hash AS payloadHash, leaf_hash AS leafHash, " +
            "summary AS summary, DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s') AS createdAt " +
            "FROM chain_record WHERE record_type = 'PERIOD' ORDER BY record_id")
    List<ChainRecordView> periodRecords();

    /** 期间最新快照：首次为 period@status，后续变化追加 period@status#2、#3…（按区块高度取最新）。 */
    @Select("SELECT record_id AS recordId, block_height AS blockHeight, record_index AS recordIndex, " +
            "record_type AS recordType, biz_key AS bizKey, payload_hash AS payloadHash, leaf_hash AS leafHash, " +
            "summary AS summary, DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s') AS createdAt " +
            "FROM chain_record WHERE record_type = 'PERIOD' AND (biz_key = #{baseBizKey} OR biz_key LIKE CONCAT(#{baseBizKey}, '#%')) " +
            "ORDER BY block_height DESC, record_index DESC LIMIT 1")
    ChainRecordView latestPeriodRecord(@Param("baseBizKey") String baseBizKey);

    @Select("SELECT COUNT(*) FROM chain_record WHERE record_type = 'PERIOD' AND " +
            "(biz_key = #{baseBizKey} OR biz_key LIKE CONCAT(#{baseBizKey}, '#%'))")
    int periodSnapshotCount(@Param("baseBizKey") String baseBizKey);

    // ==================== 待存证数据（凭证 / 审计 / 期间） ====================

    @Select("<script>SELECT e.entry_id AS entryId, e.entry_date AS entryDate, e.voucher_no AS voucherNo, " +
            "e.description AS description, e.total_debit AS totalDebit, e.total_credit AS totalCredit, e.status AS status " +
            "FROM journal_entry e WHERE e.status != 'DRAFT' AND NOT EXISTS (SELECT 1 FROM chain_record r WHERE r.record_type = 'VOUCHER' AND r.biz_key = e.entry_id)" +
            "<if test='period != null'> AND DATE_FORMAT(e.entry_date, '%Y%m') = #{period}</if>" +
            " ORDER BY e.entry_date, e.entry_id LIMIT #{limit}</script>")
    List<Map<String, Object>> unanchoredVouchers(@Param("period") String period, @Param("limit") int limit);

    @Select("SELECT COUNT(*) FROM journal_entry e WHERE e.status <> 'DRAFT' AND NOT EXISTS (SELECT 1 FROM chain_record r WHERE r.record_type = 'VOUCHER' AND r.biz_key = e.entry_id)")
    long countUnanchoredVouchers();

    @Select("SELECT entry_id AS entryId, entry_date AS entryDate, voucher_no AS voucherNo, description AS description, " +
            "status AS status, total_debit AS totalDebit, total_credit AS totalCredit " +
            "FROM journal_entry WHERE entry_id = #{entryId}")
    Map<String, Object> entryHeader(@Param("entryId") String entryId);

    @Select("SELECT line_no AS lineNo, subject_code AS subjectCode, subject_name AS subjectName, description AS description, " +
            "debit_amount AS debitAmount, credit_amount AS creditAmount " +
            "FROM journal_entry_line WHERE entry_id = #{entryId} ORDER BY line_no")
    List<Map<String, Object>> voucherLines(@Param("entryId") String entryId);

    @Select("SELECT l.line_no AS lineNo, a.dimension_code AS dimensionCode, a.value_code AS valueCode " +
            "FROM journal_entry_line l JOIN journal_entry_line_aux a ON a.line_id = l.line_id " +
            "WHERE l.entry_id = #{entryId} ORDER BY l.line_no, a.dimension_code, a.value_code")
    List<Map<String, Object>> voucherAux(@Param("entryId") String entryId);

    @Select("SELECT a.log_id AS logId, a.operation AS operation, a.operator AS operator, a.entity_type AS entityType, " +
            "a.entity_id AS entityId, a.detail AS detail, DATE_FORMAT(a.create_time, '%Y-%m-%d %H:%i:%s') AS createTime " +
            "FROM audit_log a WHERE NOT EXISTS (SELECT 1 FROM chain_record r WHERE r.record_type = 'AUDIT_EVENT' AND r.biz_key = CAST(a.log_id AS CHAR) COLLATE utf8mb4_unicode_ci) " +
            "ORDER BY a.log_id LIMIT #{limit}")
    List<Map<String, Object>> unanchoredAuditLogs(@Param("limit") int limit);

    @Select("SELECT COUNT(*) FROM audit_log a WHERE NOT EXISTS (SELECT 1 FROM chain_record r WHERE r.record_type = 'AUDIT_EVENT' AND r.biz_key = CAST(a.log_id AS CHAR) COLLATE utf8mb4_unicode_ci)")
    long countUnanchoredAudit();

    @Select("SELECT a.log_id AS logId, a.operation AS operation, a.operator AS operator, a.entity_type AS entityType, " +
            "a.entity_id AS entityId, a.detail AS detail, DATE_FORMAT(a.create_time, '%Y-%m-%d %H:%i:%s') AS createTime " +
            "FROM audit_log a WHERE a.log_id = #{logId}")
    Map<String, Object> auditLogById(@Param("logId") long logId);

    @Select("SELECT period AS period, status AS status, DATE_FORMAT(closed_at, '%Y-%m-%d %H:%i:%s') AS closedAt " +
            "FROM accounting_period WHERE period = #{period}")
    Map<String, Object> periodRow(@Param("period") String period);

    @Select("SELECT COUNT(*) AS cnt, COALESCE(SUM(total_debit), 0) AS totalDebit, COALESCE(SUM(total_credit), 0) AS totalCredit " +
            "FROM journal_entry WHERE DATE_FORMAT(entry_date, '%Y%m') = #{period}")
    Map<String, Object> periodSummary(@Param("period") String period);

    @Select("SELECT period AS period, status AS status FROM accounting_period ORDER BY period")
    List<Map<String, Object>> allPeriods();

    // ==================== 对账 ====================

    @Insert("INSERT INTO chain_reconcile(run_id, run_time, chain_valid, block_count, record_count, anchored_vouchers, " +
            "matched_vouchers, mismatched_vouchers, unanchored_vouchers, status, detail) " +
            "VALUES(#{runId}, #{runTime}, #{chainValid}, #{blockCount}, #{recordCount}, #{anchoredVouchers}, " +
            "#{matchedVouchers}, #{mismatchedVouchers}, #{unanchoredVouchers}, #{status}, #{detail})")
    int insertReconcile(@Param("runId") String runId, @Param("runTime") LocalDateTime runTime,
                        @Param("chainValid") boolean chainValid, @Param("blockCount") int blockCount,
                        @Param("recordCount") int recordCount, @Param("anchoredVouchers") int anchoredVouchers,
                        @Param("matchedVouchers") int matchedVouchers, @Param("mismatchedVouchers") int mismatchedVouchers,
                        @Param("unanchoredVouchers") int unanchoredVouchers, @Param("status") String status,
                        @Param("detail") String detail);

    @Select("SELECT run_id AS runId, DATE_FORMAT(run_time, '%Y-%m-%d %H:%i:%s') AS runTime, chain_valid AS chainValid, " +
            "block_count AS blockCount, record_count AS recordCount, anchored_vouchers AS anchoredVouchers, " +
            "matched_vouchers AS matchedVouchers, mismatched_vouchers AS mismatchedVouchers, " +
            "unanchored_vouchers AS unanchoredVouchers, status AS status, detail AS detail " +
            "FROM chain_reconcile ORDER BY run_time DESC, run_id DESC LIMIT #{limit}")
    List<ChainReconcileView> listReconciles(@Param("limit") int limit);
}
