-- ============================================================
-- PHASE2-07 区块链存证（过渡方案：本地哈希账本 + Merkle 锚定）
-- chain_block：哈希链区块；chain_record：块内记录（凭证/审计/期间）；chain_reconcile：链上链下对账记录
-- 说明：链上（本表）只存哈希，不含业务明细；后续接 FISCO BCOS 时由外部锚定适配器发布区块哈希
-- ============================================================

USE hakira_ledger;

CREATE TABLE IF NOT EXISTS chain_block (
    height       bigint       NOT NULL COMMENT '区块高度（从 1 起连续递增）',
    block_hash   varchar(64)  NOT NULL COMMENT '区块哈希 SHA-256(hex)：height|prevHash|merkleRoot|createdAt|anchorType|period|itemCount|note',
    prev_hash    varchar(64)  NOT NULL COMMENT '前块哈希（创世块为 64 个 0）',
    merkle_root  varchar(64)  NOT NULL COMMENT '本块记录 Merkle 根',
    anchor_type  varchar(32)  NOT NULL COMMENT 'VOUCHER / AUDIT_EVENT / PERIOD / MIXED',
    period       varchar(6)   NULL COMMENT '锚定时指定的期间（yyyyMM，可选）',
    item_count   int          NOT NULL COMMENT '本块记录数',
    note         varchar(255) NULL COMMENT '备注（记录类型计数等）',
    created_at   datetime     NOT NULL COMMENT '出块时间',
    PRIMARY KEY (height)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='存证哈希链区块（PHASE2-07）';

CREATE TABLE IF NOT EXISTS chain_record (
    record_id    bigint       NOT NULL AUTO_INCREMENT,
    block_height bigint       NOT NULL COMMENT '所属区块高度',
    record_index int          NOT NULL COMMENT '块内序号（0 起；即 Merkle 叶序）',
    record_type  varchar(32)  NOT NULL COMMENT 'VOUCHER=凭证 / AUDIT_EVENT=审计事件 / PERIOD=期间快照',
    biz_key      varchar(64)  NOT NULL COMMENT '业务键：entry_id / log_id / period@status',
    payload_hash varchar(64)  NOT NULL COMMENT '业务载荷哈希（规范化 JSON 的 SHA-256）',
    leaf_hash    varchar(64)  NOT NULL COMMENT '叶子哈希 SHA-256(recordType|bizKey|payloadHash)',
    summary      varchar(255) NULL COMMENT '摘要说明',
    created_at   datetime     NOT NULL,
    PRIMARY KEY (record_id),
    UNIQUE KEY uk_chain_record_leaf (block_height, record_index),
    UNIQUE KEY uk_chain_record_biz (record_type, biz_key),
    KEY idx_chain_record_biz_lookup (record_type, biz_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='存证记录（凭证/审计/期间）';

CREATE TABLE IF NOT EXISTS chain_reconcile (
    run_id              varchar(32)   NOT NULL COMMENT '对账批次 ID（CR-...）',
    run_time            datetime      NOT NULL COMMENT '对账时间（yyyy-MM-dd HH:mm:ss）',
    chain_valid         tinyint(1)    NOT NULL COMMENT '哈希链完整性（块哈希/前驱哈希/Merkle 根）',
    block_count         int           NOT NULL COMMENT '区块数',
    record_count        int           NOT NULL COMMENT '记录数',
    anchored_vouchers   int           NOT NULL COMMENT '已存证凭证数',
    matched_vouchers    int           NOT NULL COMMENT '存证哈希与当前凭证一致的凭证数',
    mismatched_vouchers int           NOT NULL COMMENT '存证哈希与当前凭证不一致的凭证数',
    unanchored_vouchers int           NOT NULL COMMENT '尚未存证的凭证数',
    status              varchar(16)   NOT NULL COMMENT 'PASS / FAIL',
    detail              varchar(1000) NULL COMMENT '对账说明',
    PRIMARY KEY (run_id),
    KEY idx_chain_reconcile_time (run_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='链上链下对账记录';
