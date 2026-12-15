-- ============================================================
-- 指数元数据 / 名称字典（PHASE2-05 补充）
-- 用途：指数日线接口返回指数名称；行情标的名称来自 market_instrument
-- ============================================================

USE hakira_ledger;

CREATE TABLE IF NOT EXISTS market_index (
    index_code  varchar(16)  NOT NULL COMMENT '指数代码（6 位）',
    index_name  varchar(64)  NOT NULL COMMENT '指数名称',
    market      varchar(8)   NOT NULL DEFAULT 'CSI' COMMENT 'SSE/SZSE/CSI',
    category    varchar(32)  NULL COMMENT '综合指数/规模指数',
    updated_at  datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (index_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='指数元数据（名称字典）';

INSERT INTO market_index(index_code, index_name, market, category) VALUES
('000001','上证指数','SSE','综合指数'),
('399001','深证成指','SZSE','综合指数'),
('399006','创业板指','SZSE','综合指数'),
('000300','沪深300','CSI','规模指数'),
('000905','中证500','CSI','规模指数'),
('000852','中证1000','CSI','规模指数'),
('000688','科创50','SSE','规模指数'),
('000016','上证50','SSE','规模指数')
ON DUPLICATE KEY UPDATE index_name=VALUES(index_name), market=VALUES(market), category=VALUES(category);
