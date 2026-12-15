-- ============================================================
-- PHASE2-06 组合与风控：portfolio / portfolio_item / portfolio_risk_limit / risk_alert
-- 权重均用 0~1 的小数表示（0.30 = 30%）；止损/止盈比例：止损为负值（-0.08），止盈为正值（0.15）
-- ============================================================

USE hakira_ledger;

CREATE TABLE IF NOT EXISTS portfolio (
    portfolio_id varchar(32)  NOT NULL COMMENT '组合ID（PF-...）',
    name         varchar(64)  NOT NULL COMMENT '组合名称',
    account_id   varchar(32)  NOT NULL COMMENT '对应交易账户（trade_account）',
    status       varchar(16)  NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE / INACTIVE',
    description  varchar(255) NULL COMMENT '说明',
    created_at   datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at   datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (portfolio_id),
    UNIQUE KEY uk_portfolio_account_name (account_id, name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='投资组合（PHASE2-06）';

CREATE TABLE IF NOT EXISTS portfolio_item (
    portfolio_id    varchar(32)  NOT NULL,
    code            varchar(16)  NOT NULL COMMENT '标的代码',
    target_weight   decimal(8,4) NOT NULL DEFAULT 0 COMMENT '目标权重（0~1，如 0.3000=30%）',
    stop_loss_pct   decimal(8,4) NULL COMMENT '止损阈值（负值，如 -0.0800；空则用组合默认）',
    take_profit_pct decimal(8,4) NULL COMMENT '止盈阈值（正值，如 0.1500；空则用组合默认）',
    enabled         tinyint(1)   NOT NULL DEFAULT 1 COMMENT '1=启用',
    created_at      datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (portfolio_id, code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='组合成分（目标权重与止损/止盈）';

CREATE TABLE IF NOT EXISTS portfolio_risk_limit (
    portfolio_id            varchar(32)   NOT NULL,
    max_single_weight       decimal(8,4)  NOT NULL DEFAULT 0.5000 COMMENT '单标的最大权重（占权益）',
    max_total_position      decimal(8,4)  NOT NULL DEFAULT 1.0000 COMMENT '总仓位上限（持仓市值/总权益）',
    max_order_amount        decimal(14,2) NULL COMMENT '单笔委托金额上限',
    default_stop_loss_pct   decimal(8,4)  NULL COMMENT '组合默认止损（负值）',
    default_take_profit_pct decimal(8,4)  NULL COMMENT '组合默认止盈（正值）',
    updated_at              datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (portfolio_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='组合风控限额';

CREATE TABLE IF NOT EXISTS risk_alert (
    alert_id     varchar(32)   NOT NULL COMMENT '告警ID（RA-...）',
    portfolio_id varchar(32)   NOT NULL,
    account_id   varchar(32)   NULL,
    code         varchar(16)   NULL COMMENT '相关标的（组合级为空）',
    rule_type    varchar(32)   NOT NULL COMMENT 'STOP_LOSS/TAKE_PROFIT/MAX_SINGLE_WEIGHT/MAX_TOTAL_POSITION/MAX_ORDER_AMOUNT/INSUFFICIENT_CASH/INSUFFICIENT_POSITION',
    severity     varchar(8)    NOT NULL DEFAULT 'MEDIUM' COMMENT 'HIGH/MEDIUM/LOW',
    status       varchar(16)   NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN/ACKED',
    message      varchar(500)  NULL,
    metric_value decimal(18,6) NULL COMMENT '指标值（比例或金额）',
    limit_value  decimal(18,6) NULL COMMENT '阈值',
    trade_date   date          NULL,
    created_at   datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    acked_at     datetime      NULL,
    acked_by     varchar(64)   NULL,
    PRIMARY KEY (alert_id),
    KEY idx_risk_alert_portfolio (portfolio_id, status),
    KEY idx_risk_alert_code (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='风控告警';

-- 示例组合（挂 SIM-001）：600000 40% / 510300 30% / 000001 20% / 现金 10%
INSERT IGNORE INTO portfolio(portfolio_id, name, account_id, status, description)
VALUES ('PF-001', '模拟组合-核心', 'SIM-001', 'ACTIVE', 'PHASE2-06 示例组合：600000 40% / 510300 30% / 000001 20% / 现金 10%');

INSERT IGNORE INTO portfolio_item(portfolio_id, code, target_weight) VALUES
('PF-001', '600000', 0.4000),
('PF-001', '510300', 0.3000),
('PF-001', '000001', 0.2000);

INSERT IGNORE INTO portfolio_risk_limit(portfolio_id, max_single_weight, max_total_position, max_order_amount, default_stop_loss_pct, default_take_profit_pct)
VALUES ('PF-001', 0.5000, 0.9000, 50000.00, -0.0800, 0.1500);
