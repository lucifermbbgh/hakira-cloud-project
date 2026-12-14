-- ============================================================
-- Phase 19 之前的最小补丁：交易记账关联表 + 成交成本
-- 说明：编号沿用数据库脚本序号（phase19），对应文档 PHASE-18（路线 P2）
-- ============================================================
USE hakira_ledger;

CREATE TABLE IF NOT EXISTS trade_voucher_link (
    fill_id     varchar(40)  NOT NULL COMMENT '成交号（幂等键）',
    entry_id    varchar(20)  NOT NULL COMMENT '凭证ID',
    voucher_no  varchar(64)  NOT NULL COMMENT '凭证号',
    operator    varchar(64)  NULL COMMENT '操作人',
    create_time datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (fill_id),
    UNIQUE KEY uk_entry (entry_id),
    KEY idx_voucher (voucher_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='成交-凭证关联';

ALTER TABLE trade_fill ADD COLUMN cost_basis decimal(18,2) NULL COMMENT '卖出结转成本（买入为空）' AFTER amount;
