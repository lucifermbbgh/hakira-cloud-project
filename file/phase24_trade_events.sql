-- ============================================================
-- PHASE2-04 事件化：交易事件 outbox → Kafka → entry 幂等消费
-- 1. trade_event_outbox 增加 last_error（失败原因可查）
-- 2. event_consume_log：entry 消费幂等 / 死信台账
-- 说明：trade_voucher_link 由 entry 消费者回写（成交-凭证关联）
-- ============================================================

USE hakira_ledger;

ALTER TABLE trade_event_outbox
    ADD COLUMN last_error varchar(500) NULL COMMENT '最近一次投递/处理失败原因' AFTER retry_count;

CREATE TABLE IF NOT EXISTS event_consume_log (
    event_id     varchar(64)  NOT NULL COMMENT '事件ID（CloudEvents id）',
    event_type   varchar(32)  NOT NULL COMMENT 'ORDER_FILLED 等',
    biz_key      varchar(64)  NOT NULL COMMENT '业务幂等键（ORDER_FILLED=fillId）',
    status       varchar(16)  NOT NULL DEFAULT 'PROCESSING' COMMENT 'PROCESSING/SUCCESS/FAILED',
    entry_id     varchar(32)  NULL COMMENT '生成的凭证ID',
    voucher_no   varchar(64)  NULL COMMENT '生成的凭证号',
    retry_count  int          NOT NULL DEFAULT 0,
    error_msg    varchar(500) NULL,
    created_at   datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at   datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (event_id),
    UNIQUE KEY uk_type_biz (event_type, biz_key),
    KEY idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='事件消费幂等/死信台账';
