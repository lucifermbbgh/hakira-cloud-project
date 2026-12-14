-- ============================================================
-- PHASE-19（路线 P3）：审计规则引擎（批处理 SQL）
-- 三张表：audit_rule 规则目录 / audit_finding 命中结果 / audit_run 跑批记录
-- 说明：不依赖 Flink；定时 SQL 规则，命中结果幂等写入
-- ============================================================
USE hakira_ledger;

CREATE TABLE IF NOT EXISTS audit_rule (
    rule_code   varchar(64)  NOT NULL,
    rule_name   varchar(128) NOT NULL,
    severity    varchar(16)  NOT NULL DEFAULT 'MEDIUM',
    entity_type varchar(32)  NOT NULL,
    enabled     tinyint      NOT NULL DEFAULT 1,
    create_time datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (rule_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='审计规则目录';

CREATE TABLE IF NOT EXISTS audit_finding (
    finding_id  varchar(40)   NOT NULL,
    rule_code   varchar(64)   NOT NULL,
    rule_name   varchar(128)  NOT NULL,
    severity    varchar(16)   NOT NULL,
    entity_type varchar(32)   NOT NULL,
    entity_id   varchar(64)   NOT NULL,
    detail      varchar(1000) NULL,
    status      varchar(16)   NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN/ACK/FALSE_POSITIVE/RESOLVED',
    first_seen  datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_seen   datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    ack_by      varchar(64)   NULL,
    ack_time    datetime      NULL,
    ack_note    varchar(200)  NULL,
    PRIMARY KEY (finding_id),
    UNIQUE KEY uk_rule_entity (rule_code, entity_id),
    KEY idx_status (status, last_seen)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='审计命中结果';

CREATE TABLE IF NOT EXISTS audit_run (
    run_id     varchar(40) NOT NULL,
    start_time datetime    NOT NULL,
    end_time   datetime    NULL,
    rule_count int         NOT NULL DEFAULT 0,
    hit_count  int         NOT NULL DEFAULT 0,
    new_count  int         NOT NULL DEFAULT 0,
    status     varchar(16) NOT NULL DEFAULT 'RUNNING',
    error_msg  varchar(500) NULL,
    PRIMARY KEY (run_id),
    KEY idx_start (start_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='审计跑批记录';

INSERT INTO audit_rule(rule_code, rule_name, severity, entity_type) VALUES
('FILL_WITHOUT_VOUCHER','成交无凭证','HIGH','TRADE_FILL'),
('VOUCHER_WITHOUT_FILL','凭证无成交','HIGH','TRADE_VOUCHER_LINK'),
('NEGATIVE_CASH','账户现金为负','CRITICAL','TRADE_ACCOUNT'),
('COST_MISMATCH','持仓成本与账簿不符','HIGH','GLOBAL'),
('CROSS_PERIOD','成交与凭证跨期','MEDIUM','TRADE_FILL'),
('DUPLICATE_VOUCHER','凭证号重复','HIGH','JOURNAL_ENTRY'),
('CASH_MISMATCH','账户现金与账簿不符','HIGH','TRADE_ACCOUNT'),
('BIG_AMOUNT','大额成交','MEDIUM','TRADE_FILL')
ON DUPLICATE KEY UPDATE rule_name=VALUES(rule_name), severity=VALUES(severity);
