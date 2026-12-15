-- ============================================================
-- PHASE2-05 行情数据采集（M1）
-- A 股/ETF：标的、交易日历、日线、复权因子、分钟线、指数
-- 存储：MySQL（用户确认；暂不引入 Parquet/DuckDB/ClickHouse）
-- ============================================================

USE hakira_ledger;

CREATE TABLE IF NOT EXISTS market_calendar (
    trade_date       date        NOT NULL COMMENT '交易日',
    prev_trade_date  date        NULL COMMENT '上一交易日',
    next_trade_date  date        NULL COMMENT '下一交易日',
    is_open          tinyint     NOT NULL DEFAULT 1 COMMENT '1=交易日',
    PRIMARY KEY (trade_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='交易日历';

CREATE TABLE IF NOT EXISTS market_instrument (
    code             varchar(16)  NOT NULL COMMENT '代码',
    name             varchar(64)  NOT NULL COMMENT '名称',
    market           varchar(8)   NOT NULL COMMENT 'SSE/SZSE',
    board            varchar(16)  NULL COMMENT '主板/创业板/科创板/ETF',
    asset_type       varchar(16)  NOT NULL DEFAULT 'STOCK' COMMENT 'STOCK/ETF',
    list_date        date         NULL,
    delist_date      date         NULL,
    lot_size         int          NOT NULL DEFAULT 100,
    tick_size        decimal(10,4) NOT NULL DEFAULT 0.0100,
    price_limit_pct  decimal(6,2)  NULL,
    t_plus           int          NOT NULL DEFAULT 1,
    status           varchar(16)  NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/SUSPENDED/DELISTED',
    updated_at       datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (code),
    KEY idx_market_status (market, status),
    KEY idx_asset_type (asset_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='行情标的';

CREATE TABLE IF NOT EXISTS market_daily_bar (
    code             varchar(16)  NOT NULL,
    trade_date       date         NOT NULL,
    open             decimal(18,4) NULL,
    high             decimal(18,4) NULL,
    low              decimal(18,4) NULL,
    close            decimal(18,4) NULL,
    pre_close        decimal(18,4) NULL,
    volume           bigint       NULL,
    amount           decimal(20,2) NULL,
    turnover_rate    decimal(12,6) NULL,
    trade_status     varchar(16)  NULL COMMENT 'NORMAL/SUSPENDED/LIMIT_UP/LIMIT_DOWN',
    batch_id         varchar(64)  NOT NULL,
    PRIMARY KEY (code, trade_date),
    KEY idx_trade_date (trade_date),
    KEY idx_batch (batch_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='日线（未复权）';

CREATE TABLE IF NOT EXISTS market_adjust_factor (
    code             varchar(16)  NOT NULL,
    trade_date       date         NOT NULL COMMENT '除权除息/分红生效日（变更点，稀疏存储）',
    factor           decimal(20,10) NOT NULL COMMENT '乘以后复权因子（股票分段常数；ETF 恒为 1）',
    cum_dividend     decimal(20,10) NULL COMMENT '累计分红（ETF 加法复权用；股票为空）',
    reason           varchar(64)  NULL COMMENT 'EX_RIGHTS / DIVIDEND',
    batch_id         varchar(64)  NOT NULL,
    PRIMARY KEY (code, trade_date),
    KEY idx_batch (batch_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='复权因子/除权除息（变更点）';

CREATE TABLE IF NOT EXISTS market_minute_bar (
    code             varchar(16)  NOT NULL,
    trade_date       date         NOT NULL,
    bar_time         time         NOT NULL,
    interval_min     int          NOT NULL DEFAULT 1,
    open             decimal(18,4) NULL,
    high             decimal(18,4) NULL,
    low              decimal(18,4) NULL,
    close            decimal(18,4) NULL,
    volume           bigint       NULL,
    amount           decimal(20,2) NULL,
    batch_id         varchar(64)  NOT NULL,
    PRIMARY KEY (code, trade_date, bar_time, interval_min),
    KEY idx_trade_date (trade_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='分钟线（先小范围）';

CREATE TABLE IF NOT EXISTS market_index_bar (
    index_code       varchar(16)  NOT NULL,
    trade_date       date         NOT NULL,
    open             decimal(18,4) NULL,
    high             decimal(18,4) NULL,
    low              decimal(18,4) NULL,
    close            decimal(18,4) NULL,
    volume           bigint       NULL,
    amount           decimal(20,2) NULL,
    batch_id         varchar(64)  NOT NULL,
    PRIMARY KEY (index_code, trade_date),
    KEY idx_trade_date (trade_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='指数日线';

CREATE TABLE IF NOT EXISTS market_collect_job (
    job_id           bigint       NOT NULL AUTO_INCREMENT,
    job_type         varchar(32)  NOT NULL COMMENT 'CALENDAR/INSTRUMENT/DAILY/MINUTE/INDEX',
    data_date        date         NULL COMMENT '数据截止交易日（日线按标的）',
    status           varchar(16)  NOT NULL COMMENT 'RUNNING/SUCCESS/FAILED',
    batch_id         varchar(64)  NULL,
    target_code      varchar(16)  NULL COMMENT '按标的采集时的标的代码（如 DAILY）',
    fetched_rows     int          NOT NULL DEFAULT 0,
    inserted_rows    int          NOT NULL DEFAULT 0,
    started_at       datetime     NULL,
    finished_at      datetime     NULL,
    error_msg        varchar(500) NULL,
    PRIMARY KEY (job_id),
    KEY idx_type_date (job_type, data_date),
    KEY idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='采集任务';

CREATE TABLE IF NOT EXISTS market_dataset (
    dataset_id       bigint       NOT NULL AUTO_INCREMENT,
    data_type        varchar(32)  NOT NULL,
    date_from        date         NULL,
    date_to          date         NULL,
    row_count        bigint       NOT NULL DEFAULT 0,
    quality_status   varchar(16)  NOT NULL DEFAULT 'UNKNOWN',
    batch_id         varchar(64)  NULL,
    created_at       datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (dataset_id),
    KEY idx_type (data_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='数据集版本';

CREATE TABLE IF NOT EXISTS market_quality_report (
    id               bigint       NOT NULL AUTO_INCREMENT,
    batch_id         varchar(64)  NOT NULL,
    rule_code        varchar(32)  NOT NULL,
    severity         varchar(8)   NOT NULL COMMENT 'HIGH/MEDIUM/LOW',
    affected_rows    int          NOT NULL DEFAULT 0,
    detail           varchar(1000) NULL,
    created_at       datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY idx_batch (batch_id),
    KEY idx_rule (rule_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='数据质量报告';
