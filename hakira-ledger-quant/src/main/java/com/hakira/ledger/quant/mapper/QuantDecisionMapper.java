package com.hakira.ledger.quant.mapper;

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

/** PHASE2-19 + PHASE3-06 A2 量化决策/说明书/快照/复盘审核数据访问。 */
@Mapper
public interface QuantDecisionMapper {

    String DECISION_COLUMNS = "decision_id AS decisionId, account_id AS accountId, source, " +
            "decision_date AS decisionDate, data_cutoff AS dataCutoff, rule_id AS ruleId, rule_version AS ruleVersion, " +
            "run_id AS runId, experiment_id AS experimentId, total_budget AS totalBudget, max_items AS maxItems, " +
            "exit_policy_json AS exitPolicyJson, status, note, created_by AS createdBy, created_at AS createdAt, " +
            "updated_at AS updatedAt, confirmed_by AS confirmedBy, confirmed_at AS confirmedAt, " +
            "cancelled_by AS cancelledBy, cancelled_at AS cancelledAt, cancel_reason AS cancelReason, " +
            "backfill, backfill_reason AS backfillReason ";

    @Select("SELECT " + DECISION_COLUMNS + "FROM quant_decision WHERE decision_id = #{decisionId}")
    Map<String, Object> selectDecision(@Param("decisionId") String decisionId);

    @Select("SELECT " + DECISION_COLUMNS + "FROM quant_decision WHERE decision_id = #{decisionId} FOR UPDATE")
    Map<String, Object> selectDecisionForUpdate(@Param("decisionId") String decisionId);

    @Select("<script>SELECT " + DECISION_COLUMNS + "FROM quant_decision <where>" +
            "<if test='accountId != null'>AND account_id = #{accountId}</if>" +
            "<if test='date != null'>AND decision_date = #{date}</if>" +
            "<if test='status != null'>AND status = #{status}</if>" +
            "<if test='source != null'>AND source = #{source}</if>" +
            "</where> ORDER BY created_at DESC, decision_id DESC LIMIT #{limit}</script>")
    List<Map<String, Object>> listDecisions(@Param("accountId") String accountId, @Param("date") LocalDate date,
                                           @Param("status") String status, @Param("source") String source, @Param("limit") int limit);

    @Select("<script>SELECT COUNT(*) FROM quant_decision <where>" +
            "<if test='accountId != null'>AND account_id = #{accountId}</if>" +
            "<if test='date != null'>AND decision_date = #{date}</if>" +
            "<if test='status != null'>AND status = #{status}</if>" +
            "<if test='source != null'>AND source = #{source}</if>" +
            "</where></script>")
    long countDecisionsFiltered(@Param("accountId") String accountId, @Param("date") LocalDate date,
                               @Param("status") String status, @Param("source") String source);

    @Select("<script>SELECT " + DECISION_COLUMNS + "FROM quant_decision <where>" +
            "<if test='accountId != null'>AND account_id = #{accountId}</if>" +
            "<if test='date != null'>AND decision_date = #{date}</if>" +
            "<if test='status != null'>AND status = #{status}</if>" +
            "<if test='source != null'>AND source = #{source}</if>" +
            "</where> ORDER BY created_at DESC, decision_id DESC LIMIT #{limit} OFFSET #{offset}</script>")
    List<Map<String, Object>> listDecisionsPage(@Param("accountId") String accountId, @Param("date") LocalDate date,
                                               @Param("status") String status, @Param("source") String source,
                                               @Param("limit") int limit, @Param("offset") int offset);

    @Select("<script>SELECT " + DECISION_COLUMNS + "FROM quant_decision WHERE status IN ('DRAFT','CONFIRMED') " +
            "<if test='accountId != null'>AND account_id = #{accountId}</if> " +
            "ORDER BY created_at DESC, decision_id DESC</script>")
    List<Map<String, Object>> listAttentionDecisions(@Param("accountId") String accountId);

    @Insert("INSERT INTO quant_decision(decision_id, account_id, source, decision_date, data_cutoff, rule_id, rule_version, " +
            "run_id, experiment_id, total_budget, max_items, exit_policy_json, status, note, created_by, backfill, backfill_reason) " +
            "VALUES(#{decisionId}, #{accountId}, #{source}, #{decisionDate}, #{dataCutoff}, #{ruleId}, #{ruleVersion}, " +
            "#{runId}, #{experimentId}, #{totalBudget}, #{maxItems}, #{exitPolicyJson}, #{status}, #{note}, #{createdBy}, " +
            "#{backfill}, #{backfillReason})")
    int insertDecision(Map<String, Object> r);

    @Insert("INSERT INTO quant_decision_item(decision_id, code, name, rank_no, score, triggered, target_weight, " +
            "planned_qty, reference_price, estimated_amount) VALUES(#{decisionId}, #{code}, #{name}, #{rankNo}, #{score}, " +
            "#{triggered}, #{targetWeight}, #{plannedQty}, #{referencePrice}, #{estimatedAmount})")
    int insertItem(Map<String, Object> r);

    @Select("SELECT decision_id AS decisionId, code, name, rank_no AS rankNo, score, triggered, " +
            "target_weight AS targetWeight, planned_qty AS plannedQty, reference_price AS referencePrice, " +
            "estimated_amount AS estimatedAmount FROM quant_decision_item WHERE decision_id = #{decisionId} " +
            "ORDER BY rank_no, code")
    List<Map<String, Object>> listItems(@Param("decisionId") String decisionId);

    @Update("UPDATE quant_decision SET status = #{status}, updated_at = CURRENT_TIMESTAMP WHERE decision_id = #{decisionId}")
    int updateStatus(@Param("decisionId") String decisionId, @Param("status") String status);

    @Update("UPDATE quant_decision SET status='CONFIRMED', confirmed_by=#{operator}, confirmed_at=#{now}, updated_at=CURRENT_TIMESTAMP " +
            "WHERE decision_id=#{decisionId} AND status='DRAFT'")
    int confirmDecision(@Param("decisionId") String decisionId, @Param("operator") String operator, @Param("now") LocalDateTime now);

    @Update("UPDATE quant_decision SET status='CANCELLED', cancelled_by=#{operator}, cancelled_at=#{now}, cancel_reason=#{reason}, " +
            "updated_at=CURRENT_TIMESTAMP WHERE decision_id=#{decisionId} AND status=#{fromStatus}")
    int cancelDecision(@Param("decisionId") String decisionId, @Param("fromStatus") String fromStatus,
                       @Param("operator") String operator, @Param("reason") String reason, @Param("now") LocalDateTime now);

    @Select("SELECT COUNT(*) FROM trade_account WHERE account_id = #{accountId}")
    int countAccount(@Param("accountId") String accountId);

    @Select("SELECT decision_id AS decisionId, review_id AS reviewId, review_date AS reviewDate, buy_amount AS buyAmount, " +
            "sell_amount AS sellAmount, fees, gross_pnl AS grossPnl, net_pnl AS netPnl, net_return AS netReturn, " +
            "benchmark_return AS benchmarkReturn, excess_return AS excessReturn, mae, mfe, open_gap_pct AS openGapPct, " +
            "win, exit_reason AS exitReason, follow_up AS followUp, follow_up_note AS followUpNote, " +
            "detail_json AS detailJson, created_at AS createdAt, reviewed_by AS reviewedBy, input_digest AS inputDigest " +
            "FROM quant_decision_review WHERE decision_id = #{decisionId}")
    Map<String, Object> selectReview(@Param("decisionId") String decisionId);

    @Insert("INSERT INTO quant_decision_review(review_id, decision_id, review_date, buy_amount, sell_amount, fees, " +
            "gross_pnl, net_pnl, net_return, benchmark_return, excess_return, mae, mfe, open_gap_pct, win, exit_reason, " +
            "follow_up, follow_up_note, detail_json, reviewed_by, input_digest) VALUES(#{reviewId}, #{decisionId}, " +
            "#{reviewDate}, #{buyAmount}, #{sellAmount}, #{fees}, #{grossPnl}, #{netPnl}, #{netReturn}, #{benchmarkReturn}, " +
            "#{excessReturn}, #{mae}, #{mfe}, #{openGapPct}, #{win}, #{exitReason}, #{followUp}, #{followUpNote}, " +
            "#{detailJson}, #{reviewedBy}, #{inputDigest})")
    int insertReview(Map<String, Object> r);

    @Select("SELECT order_id AS orderId, account_id AS accountId, code, side, order_type AS orderType, price, qty, " +
            "filled_qty AS filledQty, filled_amount AS filledAmount, avg_fill_price AS avgFillPrice, status, " +
            "reject_reason AS rejectReason, trade_date AS tradeDate, signal_date AS signalDate, " +
            "execution_policy AS executionPolicy, portfolio_id AS portfolioId, created_by AS createdBy, " +
            "create_time AS createTime, decision_id AS decisionId FROM trade_order " +
            "WHERE decision_id = #{decisionId} AND account_id = #{accountId} ORDER BY order_id")
    List<Map<String, Object>> selectDecisionOrders(@Param("decisionId") String decisionId, @Param("accountId") String accountId);

    @Select("SELECT f.fill_id AS fillId, f.order_id AS orderId, f.account_id AS accountId, f.code, f.side, f.price, " +
            "f.qty, f.amount, f.commission, f.stamp_duty AS stampDuty, f.transfer_fee AS transferFee, " +
            "f.trade_date AS tradeDate, f.trade_time AS tradeTime FROM trade_fill f JOIN trade_order o ON o.order_id = f.order_id " +
            "WHERE o.decision_id = #{decisionId} AND o.account_id = #{accountId} ORDER BY f.trade_date, f.fill_id")
    List<Map<String, Object>> selectDecisionFills(@Param("decisionId") String decisionId, @Param("accountId") String accountId);

    @Select("<script>SELECT code, close FROM market_daily_bar WHERE trade_date = #{tradeDate} AND code IN " +
            "<foreach collection='codes' item='c' open='(' separator=',' close=')'>#{c}</foreach></script>")
    List<Map<String, Object>> selectCloses(@Param("tradeDate") LocalDate tradeDate, @Param("codes") List<String> codes);

    @Select("<script>SELECT code, trade_date AS tradeDate, open, high, low, close FROM market_daily_bar " +
            "WHERE code IN <foreach collection='codes' item='c' open='(' separator=',' close=')'>#{c}</foreach> " +
            "AND trade_date BETWEEN #{fromDate} AND #{toDate} ORDER BY code, trade_date</script>")
    List<Map<String, Object>> selectBars(@Param("codes") List<String> codes, @Param("fromDate") LocalDate fromDate,
                                        @Param("toDate") LocalDate toDate);

    @Select("SELECT close FROM market_index_bar WHERE index_code = '000300' AND trade_date = #{tradeDate}")
    BigDecimal selectBenchmarkClose(@Param("tradeDate") LocalDate tradeDate);

    @Select("<script>SELECT COUNT(*) FROM quant_decision <where>" +
            "<if test='accountId != null'>AND account_id = #{accountId}</if>" +
            "<if test='fromDate != null'>AND decision_date &gt;= #{fromDate}</if>" +
            "<if test='toDate != null'>AND decision_date &lt;= #{toDate}</if>" +
            "</where></script>")
    long countDecisions(@Param("accountId") String accountId, @Param("fromDate") LocalDate fromDate,
                        @Param("toDate") LocalDate toDate);

    @Select("<script>SELECT r.decision_id AS decisionId, r.review_date AS reviewDate, r.net_pnl AS netPnl, " +
            "r.net_return AS netReturn, r.excess_return AS excessReturn, r.win AS win, r.fees AS fees, " +
            "r.buy_amount AS buyAmount FROM quant_decision_review r JOIN quant_decision d ON d.decision_id = r.decision_id " +
            "<where><if test='accountId != null'>AND d.account_id = #{accountId}</if>" +
            "<if test='fromDate != null'>AND d.decision_date &gt;= #{fromDate}</if>" +
            "<if test='toDate != null'>AND d.decision_date &lt;= #{toDate}</if></where> " +
            "ORDER BY r.review_date, r.decision_id</script>")
    List<Map<String, Object>> listReviewSeries(@Param("accountId") String accountId,
                                               @Param("fromDate") LocalDate fromDate,
                                               @Param("toDate") LocalDate toDate);

    // ==================== PHASE3-06 A2 helpers ====================
    @Select("SELECT code, name, lot_size AS lotSize FROM market_instrument WHERE code = #{code}")
    Map<String, Object> selectInstrument(@Param("code") String code);

    @Select("SELECT is_open FROM market_calendar WHERE trade_date = #{date}")
    Integer selectCalendarIsOpen(@Param("date") LocalDate date);

    @Select("SELECT MIN(trade_date) FROM market_calendar WHERE trade_date > #{date} AND is_open = 1")
    LocalDate selectNextTradingDate(@Param("date") LocalDate date);

    @Select("SELECT announcement_key AS id, title, source, published_at AS publishedAt, url, first_fetched_at AS capturedAt " +
            "FROM announcement_event WHERE announcement_key = #{id}")
    Map<String, Object> selectAnnouncementRef(@Param("id") String id);

    @Select("SELECT alert_id AS id, title, severity, rule_code AS ruleCode, status, first_seen_at AS firstSeenAt, " +
            "first_seen_at AS capturedAt FROM realtime_alert WHERE alert_id = #{id}")
    Map<String, Object> selectAlertRef(@Param("id") String id);

    @Insert("INSERT INTO quant_decision_snapshot(decision_id, schema_version, capture_stage, data_cutoff, universe_json, " +
            "rule_json, metrics_json, metrics_definition_complete, factor_trace_json, candidates_json, constraints_json, " +
            "calculation_json, source_refs_json, unknowns_json, snapshot_hash, created_by) VALUES(#{decisionId}, #{schemaVersion}, " +
            "#{captureStage}, #{dataCutoff}, #{universeJson}, #{ruleJson}, #{metricsJson}, #{metricsDefinitionComplete}, " +
            "#{factorTraceJson}, #{candidatesJson}, #{constraintsJson}, #{calculationJson}, #{sourceRefsJson}, #{unknownsJson}, " +
            "#{snapshotHash}, #{createdBy})")
    int insertSnapshot(Map<String, Object> r);

    @Select("SELECT decision_id AS decisionId, schema_version AS schemaVersion, capture_stage AS captureStage, " +
            "data_cutoff AS dataCutoff, universe_json AS universeJson, rule_json AS ruleJson, metrics_json AS metricsJson, " +
            "metrics_definition_complete AS metricsDefinitionComplete, factor_trace_json AS factorTraceJson, " +
            "candidates_json AS candidatesJson, constraints_json AS constraintsJson, calculation_json AS calculationJson, " +
            "source_refs_json AS sourceRefsJson, unknowns_json AS unknownsJson, snapshot_hash AS snapshotHash, " +
            "created_by AS createdBy, created_at AS createdAt, frozen_at AS frozenAt " +
            "FROM quant_decision_snapshot WHERE decision_id = #{decisionId}")
    Map<String, Object> selectSnapshot(@Param("decisionId") String decisionId);

    @Update("UPDATE quant_decision_snapshot SET frozen_at = #{now} WHERE decision_id = #{decisionId} AND frozen_at IS NULL")
    int freezeSnapshot(@Param("decisionId") String decisionId, @Param("now") LocalDateTime now);

    @Select("SELECT COALESCE(MAX(memo_version), 0) FROM quant_decision_memo WHERE decision_id = #{decisionId}")
    int maxMemoVersion(@Param("decisionId") String decisionId);

    @Insert("INSERT INTO quant_decision_memo(memo_id, decision_id, memo_version, state, content_json, content_hash, created_by) " +
            "VALUES(#{memoId}, #{decisionId}, #{memoVersion}, #{state}, #{contentJson}, #{contentHash}, #{createdBy})")
    int insertMemo(Map<String, Object> r);

    @Select("SELECT memo_id AS memoId, decision_id AS decisionId, memo_version AS memoVersion, state, " +
            "content_json AS contentJson, content_hash AS contentHash, created_by AS createdBy, created_at AS createdAt, " +
            "frozen_by AS frozenBy, frozen_at AS frozenAt FROM quant_decision_memo " +
            "WHERE decision_id = #{decisionId} ORDER BY memo_version DESC LIMIT 1")
    Map<String, Object> selectLatestMemo(@Param("decisionId") String decisionId);

    @Select("SELECT memo_id AS memoId, decision_id AS decisionId, memo_version AS memoVersion, state, " +
            "content_hash AS contentHash, created_by AS createdBy, created_at AS createdAt, frozen_by AS frozenBy, " +
            "frozen_at AS frozenAt FROM quant_decision_memo WHERE decision_id = #{decisionId} " +
            "ORDER BY decision_id, memo_version")
    List<Map<String, Object>> listMemoVersions(@Param("decisionId") String decisionId);

    @Update("UPDATE quant_decision_memo SET state='FROZEN', frozen_by=#{operator}, frozen_at=#{now} " +
            "WHERE memo_id=#{memoId} AND state='DRAFT'")
    int freezeMemo(@Param("memoId") String memoId, @Param("operator") String operator, @Param("now") LocalDateTime now);

    @Select("SELECT COALESCE(MAX(audit_no), 0) FROM quant_decision_review_audit WHERE decision_id = #{decisionId}")
    int maxAuditNo(@Param("decisionId") String decisionId);

    @Select("SELECT audit_id AS auditId, decision_id AS decisionId, review_id AS reviewId, audit_no AS auditNo, " +
            "process_verdict AS processVerdict, process_note AS processNote, judgment_verdict AS judgmentVerdict, " +
            "judgment_basis AS judgmentBasis, attribution_json AS attributionJson, sample_limitations_json AS sampleLimitationsJson, " +
            "next_lessons_json AS nextLessonsJson, evidence_refs_json AS evidenceRefsJson, request_id AS requestId, " +
            "request_hash AS requestHash, content_hash AS contentHash, operator, created_at AS createdAt " +
            "FROM quant_decision_review_audit WHERE decision_id = #{decisionId} AND request_id = #{requestId}")
    Map<String, Object> selectReviewAuditByRequestId(@Param("decisionId") String decisionId, @Param("requestId") String requestId);

    @Select("SELECT audit_id AS auditId, decision_id AS decisionId, review_id AS reviewId, audit_no AS auditNo, " +
            "process_verdict AS processVerdict, process_note AS processNote, judgment_verdict AS judgmentVerdict, " +
            "judgment_basis AS judgmentBasis, attribution_json AS attributionJson, sample_limitations_json AS sampleLimitationsJson, " +
            "next_lessons_json AS nextLessonsJson, evidence_refs_json AS evidenceRefsJson, request_id AS requestId, " +
            "request_hash AS requestHash, content_hash AS contentHash, operator, created_at AS createdAt " +
            "FROM quant_decision_review_audit WHERE decision_id = #{decisionId} ORDER BY audit_no")
    List<Map<String, Object>> selectReviewAudits(@Param("decisionId") String decisionId);

    @Select("SELECT COUNT(*) FROM quant_decision_review_audit WHERE decision_id = #{decisionId}")
    int countReviewAudits(@Param("decisionId") String decisionId);

    @Insert("INSERT INTO quant_decision_review_audit(audit_id, decision_id, review_id, audit_no, process_verdict, process_note, " +
            "judgment_verdict, judgment_basis, attribution_json, sample_limitations_json, next_lessons_json, evidence_refs_json, " +
            "request_id, request_hash, content_hash, operator, created_at) VALUES(#{auditId}, #{decisionId}, #{reviewId}, #{auditNo}, " +
            "#{processVerdict}, #{processNote}, #{judgmentVerdict}, #{judgmentBasis}, #{attributionJson}, #{sampleLimitationsJson}, " +
            "#{nextLessonsJson}, #{evidenceRefsJson}, #{requestId}, #{requestHash}, #{contentHash}, #{operator}, #{createdAt})")
    int insertReviewAudit(Map<String, Object> r);

    @Select("SELECT order_id AS orderId, qty, filled_qty AS filledQty, status FROM trade_order WHERE decision_id = #{decisionId} FOR UPDATE")
    List<Map<String, Object>> lockLinkedOrders(@Param("decisionId") String decisionId);

    @Select("SELECT f.fill_id AS fillId, f.order_id AS orderId, f.account_id AS accountId, f.code, f.side, f.price, " +
            "f.qty, f.amount, f.commission, f.stamp_duty AS stampDuty, f.transfer_fee AS transferFee, " +
            "f.trade_date AS tradeDate, f.trade_time AS tradeTime FROM trade_fill f JOIN trade_order o ON o.order_id = f.order_id " +
            "WHERE o.decision_id = #{decisionId} ORDER BY f.trade_date, f.fill_id")
    List<Map<String, Object>> selectDecisionFillsByDecision(@Param("decisionId") String decisionId);

    @Select("<script>SELECT l.fill_id AS fillId, l.entry_id AS entryId, l.voucher_no AS voucherNo, e.entry_date AS entryDate, " +
            "e.status AS status, e.total_debit AS totalDebit, e.total_credit AS totalCredit " +
            "FROM trade_voucher_link l LEFT JOIN journal_entry e ON e.entry_id = l.entry_id " +
            "WHERE l.fill_id IN <foreach collection='fillIds' item='id' open='(' separator=',' close=')'>#{id}</foreach></script>")
    List<Map<String, Object>> selectVoucherLinksByFillIds(@Param("fillIds") List<String> fillIds);

    @Select("<script>SELECT occurred_at AS occurredAt, operator, action, entity_type AS entityType, entity_id AS entityId, " +
            "detail FROM trade_ops_log WHERE entity_id IN <foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach> " +
            "ORDER BY occurred_at DESC, id DESC LIMIT 200</script>")
    List<Map<String, Object>> selectTradeOpsByEntityIds(@Param("ids") List<String> ids);

    @Select("<script>SELECT create_time AS createTime, operator, operation, entity_type AS entityType, entity_id AS entityId, " +
            "detail FROM audit_log WHERE entity_id IN <foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach> " +
            "ORDER BY create_time DESC, log_id DESC LIMIT 200</script>")
    List<Map<String, Object>> selectAuditLogsByEntityIds(@Param("ids") List<String> ids);

    @Select("SELECT order_id AS orderId FROM trade_order WHERE strategy = #{decisionId} AND account_id = #{accountId} ORDER BY order_id")
    List<String> selectStrategyMatchedOrderIds(@Param("decisionId") String decisionId, @Param("accountId") String accountId);

    @Insert("INSERT INTO audit_log(operation, operator, entity_type, entity_id, detail) " +
            "VALUES(#{operation}, #{operator}, 'QUANT_DECISION', #{entityId}, #{detail})")
    int insertAuditLog(@Param("operation") String operation, @Param("operator") String operator,
                       @Param("entityId") String entityId, @Param("detail") String detail);

    @Select("SELECT COUNT(*) FROM trade_order WHERE decision_id = #{decisionId}")
    int countLinkedOrders(@Param("decisionId") String decisionId);

    @Select("SELECT order_id AS orderId, account_id AS accountId, code, side, order_type AS orderType, price, qty, " +
            "filled_qty AS filledQty, filled_amount AS filledAmount, avg_fill_price AS avgFillPrice, status, " +
            "reject_reason AS rejectReason, trade_date AS tradeDate, signal_date AS signalDate, " +
            "execution_policy AS executionPolicy, portfolio_id AS portfolioId, created_by AS createdBy, " +
            "create_time AS createTime, decision_id AS decisionId FROM trade_order " +
            "WHERE decision_id = #{decisionId} ORDER BY order_id")
    List<Map<String, Object>> selectLinkedOrdersAll(@Param("decisionId") String decisionId);
}
