-- ============================================================
-- Phase 17（S1 加固）：凭证号并发安全
-- 1. voucher_sequence：按日记账发号表（并发安全）
-- 2. journal_entry 唯一索引：同一记账日凭证号唯一
-- 说明：分区表的唯一索引必须包含分区键 entry_date
-- ============================================================

USE hakira_ledger;

CREATE TABLE IF NOT EXISTS voucher_sequence (
    seq_date    char(8)     NOT NULL COMMENT '记账日期 yyyyMMdd',
    seq         int         NOT NULL DEFAULT 0 COMMENT '当日已用序号',
    update_time datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (seq_date)
) ENGINE = InnoDB
  CHARACTER SET = utf8mb4
  COLLATE = utf8mb4_unicode_ci
  COMMENT = '凭证号发号序列表（并发安全）';

ALTER TABLE journal_entry
    ADD UNIQUE KEY uk_voucher_date (voucher_no, entry_date);
