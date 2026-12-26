-- ============================================================
-- PHASE3-06 A2 决策闭环 2.0：phase43_decision_closure
--   quant_decision：source/experiment_id/backfill/确认取消留痕，rule_* 可空
--   quant_decision_snapshot / quant_decision_memo：决策时冻结的依据
--   quant_decision_review_audit：append-only 复盘审核
--   trade_order.decision_id：显式 decision→order 绑定（仅创建写入；不回填 strategy）
-- 幂等：information_schema 判列/判索引 + 动态 DDL + CREATE TABLE IF NOT EXISTS。
-- 不改旧行数据；旧行 source 由列默认值取 'RULE'。
-- ============================================================
USE hakira_ledger;

DROP PROCEDURE IF EXISTS phase43_add_col;
DELIMITER $$
CREATE PROCEDURE phase43_add_col(IN p_table VARCHAR(64), IN p_col VARCHAR(64), IN p_ddl VARCHAR(2000))
BEGIN
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema = DATABASE() AND table_name = p_table AND column_name = p_col) THEN
    SET @phase43_ddl = p_ddl;
    PREPARE phase43_stmt FROM @phase43_ddl;
    EXECUTE phase43_stmt;
    DEALLOCATE PREPARE phase43_stmt;
  END IF;
END$$
DELIMITER ;

CALL phase43_add_col('quant_decision', 'source', 'ALTER TABLE quant_decision ADD COLUMN source varchar(8) NOT NULL DEFAULT ''RULE'' COMMENT ''来源：RULE/MANUAL'' AFTER account_id');
CALL phase43_add_col('quant_decision', 'experiment_id', 'ALTER TABLE quant_decision ADD COLUMN experiment_id varchar(40) NULL COMMENT ''预留实验 ID（A2 只存；3-08 校验）'' AFTER source');
CALL phase43_add_col('quant_decision', 'confirmed_by', 'ALTER TABLE quant_decision ADD COLUMN confirmed_by varchar(64) NULL COMMENT ''确认人'' AFTER note');
CALL phase43_add_col('quant_decision', 'confirmed_at', 'ALTER TABLE quant_decision ADD COLUMN confirmed_at datetime NULL COMMENT ''确认时间'' AFTER confirmed_by');
CALL phase43_add_col('quant_decision', 'cancelled_by', 'ALTER TABLE quant_decision ADD COLUMN cancelled_by varchar(64) NULL COMMENT ''取消人'' AFTER confirmed_at');
CALL phase43_add_col('quant_decision', 'cancelled_at', 'ALTER TABLE quant_decision ADD COLUMN cancelled_at datetime NULL COMMENT ''取消时间'' AFTER cancelled_by');
CALL phase43_add_col('quant_decision', 'cancel_reason', 'ALTER TABLE quant_decision ADD COLUMN cancel_reason varchar(500) NULL COMMENT ''取消原因（CONFIRMED 取消必填）'' AFTER cancelled_at');
CALL phase43_add_col('quant_decision', 'backfill', 'ALTER TABLE quant_decision ADD COLUMN backfill tinyint(1) NOT NULL DEFAULT 0 COMMENT ''1=显式回溯补录'' AFTER cancel_reason');
CALL phase43_add_col('quant_decision', 'backfill_reason', 'ALTER TABLE quant_decision ADD COLUMN backfill_reason varchar(500) NULL COMMENT ''回溯原因（backfill=true 必填）'' AFTER backfill');

-- rule_id / rule_version / run_id 改可空（MANUAL 为 NULL）；旧值不改。
SET @phase43_nn = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='quant_decision' AND column_name='rule_id' AND is_nullable='NO');
SET @phase43_ddl = IF(@phase43_nn > 0, 'ALTER TABLE quant_decision MODIFY COLUMN rule_id varchar(32) NULL COMMENT ''规则 ID（MANUAL 为空）''', 'SELECT 1');
PREPARE phase43_stmt FROM @phase43_ddl; EXECUTE phase43_stmt; DEALLOCATE PREPARE phase43_stmt;
SET @phase43_nn = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='quant_decision' AND column_name='rule_version' AND is_nullable='NO');
SET @phase43_ddl = IF(@phase43_nn > 0, 'ALTER TABLE quant_decision MODIFY COLUMN rule_version int NULL COMMENT ''规则版本（MANUAL 为空）''', 'SELECT 1');
PREPARE phase43_stmt FROM @phase43_ddl; EXECUTE phase43_stmt; DEALLOCATE PREPARE phase43_stmt;
SET @phase43_nn = (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='quant_decision' AND column_name='run_id' AND is_nullable='NO');
SET @phase43_ddl = IF(@phase43_nn > 0, 'ALTER TABLE quant_decision MODIFY COLUMN run_id varchar(40) NULL COMMENT ''规则运行 ID（MANUAL 为空）''', 'SELECT 1');
PREPARE phase43_stmt FROM @phase43_ddl; EXECUTE phase43_stmt; DEALLOCATE PREPARE phase43_stmt;

SET @phase43_idx = (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='quant_decision' AND index_name='idx_qd_source_date');
SET @phase43_ddl = IF(@phase43_idx = 0, 'ALTER TABLE quant_decision ADD INDEX idx_qd_source_date (source, decision_date)', 'SELECT 1');
PREPARE phase43_stmt FROM @phase43_ddl; EXECUTE phase43_stmt; DEALLOCATE PREPARE phase43_stmt;

CREATE TABLE IF NOT EXISTS quant_decision_snapshot (
  decision_id varchar(40) NOT NULL COMMENT '决策 ID（一分决策一份）',
  schema_version varchar(16) NOT NULL DEFAULT 'a2-snapshot-v1',
  capture_stage varchar(16) NOT NULL DEFAULT 'CREATE' COMMENT 'CREATE=正常；BACKFILL=显式回溯；LEGACY_CONFIRM=旧 DRAFT 确认时补建',
  data_cutoff datetime NOT NULL COMMENT '数据截止（Asia/Shanghai）',
  universe_json longtext NOT NULL COMMENT '股票池',
  rule_json longtext NULL COMMENT '规则定义快照；MANUAL 为 NULL',
  metrics_json longtext NULL COMMENT '创建时当前指标元数据（非 run 历史定义）',
  metrics_definition_complete tinyint(1) NOT NULL DEFAULT 0 COMMENT '0=无法证明与 run 时定义一致（无历史版本）；MANUAL 可 1',
  factor_trace_json longtext NOT NULL COMMENT '因子原始值/百分位/贡献；无则 []',
  candidates_json longtext NOT NULL COMMENT '候选与未选原因',
  constraints_json longtext NOT NULL COMMENT '约束/预算/执行口径',
  calculation_json longtext NOT NULL COMMENT '数量计算过程',
  source_refs_json longtext NULL COMMENT '公告/告警来源小摘要（MANUAL）',
  unknowns_json longtext NULL COMMENT '缺失/不可得清单',
  snapshot_hash char(64) NOT NULL COMMENT 'canonical JSON 的 SHA-256 hex',
  created_by varchar(64) NULL,
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  frozen_at datetime NULL COMMENT '确认时写入；内容从不改',
  PRIMARY KEY (decision_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-06 A2 决策输入快照（冻结，不重算）';

CREATE TABLE IF NOT EXISTS quant_decision_memo (
  memo_id varchar(40) NOT NULL,
  decision_id varchar(40) NOT NULL,
  memo_version int NOT NULL COMMENT '每决策从 1 递增；只追加',
  state varchar(16) NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT/FROZEN',
  content_json longtext NOT NULL COMMENT 'a2-memo-v1 规范 JSON',
  content_hash char(64) NOT NULL,
  created_by varchar(64) NULL,
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  frozen_by varchar(64) NULL,
  frozen_at datetime NULL,
  frozen_key varchar(40) GENERATED ALWAYS AS (IF(state = 'FROZEN', decision_id, NULL)) STORED,
  PRIMARY KEY (memo_id),
  UNIQUE KEY uk_qdm_decision_version (decision_id, memo_version),
  UNIQUE KEY uk_qdm_one_frozen (frozen_key),
  KEY idx_qdm_decision_state (decision_id, state)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-06 A2 决策说明书版本（DRAFT 追加，确认冻结）';

CALL phase43_add_col('quant_decision_review', 'reviewed_by', 'ALTER TABLE quant_decision_review ADD COLUMN reviewed_by varchar(64) NULL COMMENT ''生成复盘的操作人''');
CALL phase43_add_col('quant_decision_review', 'input_digest', 'ALTER TABLE quant_decision_review ADD COLUMN input_digest char(64) NULL COMMENT ''关联订单/成交证据摘要 SHA-256''');

CREATE TABLE IF NOT EXISTS quant_decision_review_audit (
  audit_id varchar(40) NOT NULL,
  decision_id varchar(40) NOT NULL,
  review_id varchar(40) NOT NULL COMMENT '所审核的 quant_decision_review.review_id',
  audit_no int NOT NULL COMMENT '每决策从 1 递增；只追加',
  process_verdict varchar(16) NOT NULL COMMENT 'COMPLIANT/DEVIATION/UNKNOWN',
  process_note varchar(1000) NULL COMMENT 'DEVIATION 时必填',
  judgment_verdict varchar(16) NOT NULL COMMENT 'RIGHT/WRONG/MIXED/INCONCLUSIVE',
  judgment_basis varchar(2000) NOT NULL,
  attribution_json longtext NULL COMMENT '[{code,note}]',
  sample_limitations_json longtext NOT NULL COMMENT 'string[]，>=1',
  next_lessons_json longtext NOT NULL COMMENT 'string[]，>=1',
  evidence_refs_json longtext NULL COMMENT 'string[]，可选，<=20',
  request_id varchar(64) NULL COMMENT '幂等键（客户端生成）',
  request_hash char(64) NULL COMMENT 'requestId 幂等比较用：不含 auditNo/auditId/时间/operator 的请求内容 hash',
  content_hash char(64) NOT NULL,
  operator varchar(64) NOT NULL,
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (audit_id),
  UNIQUE KEY uk_qdra_decision_no (decision_id, audit_no),
  UNIQUE KEY uk_qdra_decision_request (decision_id, request_id),
  KEY idx_qdra_review (review_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-06 A2 复盘审核（append-only）';

CALL phase43_add_col('trade_order', 'decision_id', 'ALTER TABLE trade_order ADD COLUMN decision_id varchar(40) NULL COMMENT ''显式关联的量化决策（PHASE3-06；仅创建写入；NULL=未关联/旧数据）'' AFTER portfolio_id');
SET @phase43_idx = (SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='trade_order' AND index_name='idx_trade_order_decision');
SET @phase43_ddl = IF(@phase43_idx = 0, 'ALTER TABLE trade_order ADD INDEX idx_trade_order_decision (decision_id, account_id)', 'SELECT 1');
PREPARE phase43_stmt FROM @phase43_ddl; EXECUTE phase43_stmt; DEALLOCATE PREPARE phase43_stmt;

DROP PROCEDURE IF EXISTS phase43_add_col;
