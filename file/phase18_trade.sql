-- ============================================================
-- Phase 18（P1）：交易域最小模型
-- A 股/ETF 模拟交易：标的、账户、订单、成交、持仓、结算、事件发件箱
-- 说明：为未来多市场预留 market / asset_class / currency 字段
-- ============================================================

USE hakira_ledger;

CREATE TABLE IF NOT EXISTS trade_instrument (
    code               varchar(16)   NOT NULL COMMENT '标的代码',
    name               varchar(64)   NOT NULL COMMENT '名称',
    market             varchar(16)   NOT NULL DEFAULT 'SZSE' COMMENT 'SSE/SZSE/BINANCE/FX',
    asset_class        varchar(16)   NOT NULL DEFAULT 'STOCK' COMMENT 'STOCK/ETF/CRYPTO/FX',
    currency           char(3)       NOT NULL DEFAULT 'CNY',
    lot_size           int           NOT NULL DEFAULT 100 COMMENT '最小交易单位',
    tick_size          decimal(10,4) NOT NULL DEFAULT 0.0100 COMMENT '最小变动价位',
    price_limit_pct    decimal(6,2)  NOT NULL DEFAULT 10.00 COMMENT '涨跌幅限制%',
    t_plus             int           NOT NULL DEFAULT 1 COMMENT 'T+N 可卖',
    commission_rate    decimal(10,6) NOT NULL DEFAULT 0.000250,
    commission_min     decimal(10,2) NOT NULL DEFAULT 5.00,
    stamp_duty_rate    decimal(10,6) NOT NULL DEFAULT 0.000000 COMMENT '印花税（卖出）',
    transfer_fee_rate  decimal(10,6) NOT NULL DEFAULT 0.000010 COMMENT '过户费',
    tradable           tinyint       NOT NULL DEFAULT 1,
    create_time        datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time        datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='交易标的配置';

CREATE TABLE IF NOT EXISTS trade_account (
    account_id     varchar(32)   NOT NULL,
    name           varchar(64)   NOT NULL,
    initial_cash   decimal(18,2) NOT NULL,
    cash_total     decimal(18,2) NOT NULL,
    cash_available decimal(18,2) NOT NULL,
    frozen_cash    decimal(18,2) NOT NULL DEFAULT 0.00,
    version        int           NOT NULL DEFAULT 0,
    create_time    datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time    datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (account_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='模拟资金账户';

CREATE TABLE IF NOT EXISTS trade_order (
    order_id    varchar(40)   NOT NULL,
    account_id  varchar(32)   NOT NULL,
    code        varchar(16)   NOT NULL,
    side        varchar(8)    NOT NULL COMMENT 'BUY/SELL',
    order_type  varchar(8)    NOT NULL DEFAULT 'MARKET' COMMENT 'MARKET/LIMIT',
    price       decimal(18,4) NULL COMMENT '限价',
    qty         int           NOT NULL,
    filled_qty  int           NOT NULL DEFAULT 0,
    status      varchar(16)   NOT NULL DEFAULT 'NEW' COMMENT 'NEW/PARTIAL/FILLED/CANCELLED/REJECTED',
    reject_reason varchar(128) NULL,
    trade_date  date          NOT NULL,
    create_time datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (order_id),
    KEY idx_account_date (account_id, trade_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='模拟订单';

CREATE TABLE IF NOT EXISTS trade_fill (
    fill_id      varchar(40)   NOT NULL,
    order_id     varchar(40)   NOT NULL,
    account_id   varchar(32)   NOT NULL,
    code         varchar(16)   NOT NULL,
    side         varchar(8)    NOT NULL,
    price        decimal(18,4) NOT NULL,
    qty          int           NOT NULL,
    amount       decimal(18,2) NOT NULL COMMENT '成交金额=价格*数量',
    commission   decimal(18,2) NOT NULL DEFAULT 0.00,
    stamp_duty   decimal(18,2) NOT NULL DEFAULT 0.00,
    transfer_fee decimal(18,2) NOT NULL DEFAULT 0.00,
    trade_date   date          NOT NULL,
    trade_time   datetime      NOT NULL,
    PRIMARY KEY (fill_id),
    UNIQUE KEY uk_order_fill (order_id, fill_id),
    KEY idx_code_date (code, trade_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='模拟成交';

CREATE TABLE IF NOT EXISTS trade_position (
    account_id    varchar(32)   NOT NULL,
    code          varchar(16)   NOT NULL,
    qty_total     int           NOT NULL DEFAULT 0,
    qty_available int           NOT NULL DEFAULT 0 COMMENT 'T+1 可用数量',
    qty_frozen    int           NOT NULL DEFAULT 0,
    cost_amount   decimal(18,2) NOT NULL DEFAULT 0.00 COMMENT '持仓成本（不含费用）',
    cost_price    decimal(18,6) NOT NULL DEFAULT 0.000000,
    last_price    decimal(18,4) NULL,
    update_time   datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (account_id, code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='模拟持仓';

CREATE TABLE IF NOT EXISTS trade_settlement (
    settlement_id varchar(40)   NOT NULL,
    account_id    varchar(32)   NOT NULL,
    trade_date    date          NOT NULL,
    cash_delta    decimal(18,2) NOT NULL DEFAULT 0.00,
    position_json json          NULL,
    status        varchar(16)   NOT NULL DEFAULT 'DONE',
    create_time   datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (settlement_id),
    UNIQUE KEY uk_account_date (account_id, trade_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='日终结算';

CREATE TABLE IF NOT EXISTS trade_event_outbox (
    event_id    varchar(40)   NOT NULL,
    event_type  varchar(32)   NOT NULL,
    payload     json          NOT NULL,
    status      varchar(16)   NOT NULL DEFAULT 'NEW' COMMENT 'NEW/SENT/FAILED',
    retry_count int           NOT NULL DEFAULT 0,
    create_time datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time datetime      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (event_id),
    KEY idx_status (status, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='交易事件发件箱';

-- 种子标的：主板股票 + 沪深300ETF
INSERT INTO trade_instrument
(code, name, market, asset_class, currency, lot_size, tick_size, price_limit_pct, t_plus,
 commission_rate, commission_min, stamp_duty_rate, transfer_fee_rate)
VALUES
('600000','浦发银行','SSE','STOCK','CNY',100,0.01,10.00,1,0.000250,5.00,0.0005,0.00001),
('510300','沪深300ETF','SSE','ETF','CNY',100,0.001,10.00,1,0.000250,5.00,0.0000,0.00000)
ON DUPLICATE KEY UPDATE name=VALUES(name);

INSERT INTO trade_account(account_id, name, initial_cash, cash_total, cash_available)
VALUES ('SIM-001','模拟账户',200000.00,200000.00,200000.00)
ON DUPLICATE KEY UPDATE name=VALUES(name);
