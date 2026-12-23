-- ============================================================
-- PHASE2-18 量化研究域（独立 domain）
--   quant_industry_*：申万2021 医药生物（L1 + 6 个 L2），人工种子成员（非全量）
--   quant_metric / quant_metric_value：指标字典 + 日度指标快照
--   quant_rule / quant_rule_item：触发式(TRIGGER) / 评分式(SCORE) 规则
--   quant_rule_run / quant_rule_result：一次运行及逐股结果
-- ============================================================
USE hakira_ledger;

CREATE TABLE IF NOT EXISTS quant_industry_standard (
  standard_code varchar(16) NOT NULL,
  standard_name varchar(64) NOT NULL,
  version varchar(16) NULL,
  source varchar(128) NULL,
  updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (standard_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE2-18 行业分类标准';

CREATE TABLE IF NOT EXISTS quant_industry_node (
  standard_code varchar(16) NOT NULL,
  industry_code varchar(32) NOT NULL,
  industry_name varchar(64) NOT NULL,
  level tinyint NOT NULL,
  parent_code varchar(32) NULL,
  PRIMARY KEY (standard_code, industry_code),
  KEY idx_qin_parent (standard_code, parent_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE2-18 行业节点（申万2021 名称；本地 node code）';

CREATE TABLE IF NOT EXISTS quant_industry_member (
  standard_code varchar(16) NOT NULL,
  code varchar(16) NOT NULL,
  industry_code varchar(32) NOT NULL,
  as_of_date date NOT NULL,
  source varchar(64) NOT NULL DEFAULT 'manual_seed',
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (standard_code, as_of_date, code),
  KEY idx_qim_industry (industry_code, as_of_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE2-18 行业成员快照（as-of）';

CREATE TABLE IF NOT EXISTS quant_metric (
  metric_code varchar(32) NOT NULL,
  metric_name varchar(64) NOT NULL,
  category varchar(32) NULL,
  unit varchar(16) NULL,
  direction varchar(8) NOT NULL DEFAULT 'HIGHER' COMMENT 'HIGHER/LOWER/NEUTRAL',
  formula varchar(500) NULL,
  window_days int NULL,
  description varchar(500) NULL,
  version varchar(16) NOT NULL DEFAULT 'v1',
  status varchar(16) NOT NULL DEFAULT 'ACTIVE',
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (metric_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE2-18 指标字典';

CREATE TABLE IF NOT EXISTS quant_metric_value (
  trade_date date NOT NULL,
  code varchar(16) NOT NULL,
  metric_code varchar(32) NOT NULL,
  value decimal(24,6) NULL,
  computed_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (trade_date, code, metric_code),
  KEY idx_qmv_code (code, trade_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE2-18 日度指标快照';

CREATE TABLE IF NOT EXISTS quant_rule (
  rule_id varchar(32) NOT NULL,
  rule_name varchar(128) NOT NULL,
  rule_type varchar(16) NOT NULL COMMENT 'TRIGGER | SCORE',
  logic_op varchar(8) NOT NULL DEFAULT 'AND',
  industry_code varchar(32) NOT NULL DEFAULT 'SW21-MED',
  description varchar(500) NULL,
  version int NOT NULL DEFAULT 1,
  top_n int NULL,
  status varchar(16) NOT NULL DEFAULT 'DRAFT',
  created_by varchar(64) NULL,
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (rule_id),
  KEY idx_qr_industry (industry_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE2-18 量化规则';

CREATE TABLE IF NOT EXISTS quant_rule_item (
  rule_id varchar(32) NOT NULL,
  seq int NOT NULL,
  metric_code varchar(32) NOT NULL,
  operator varchar(8) NULL COMMENT '> >= < <= BETWEEN',
  threshold1 decimal(24,6) NULL,
  threshold2 decimal(24,6) NULL,
  weight decimal(8,2) NULL,
  PRIMARY KEY (rule_id, seq),
  KEY idx_qri_metric (metric_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE2-18 规则项：触发条件 或 评分权重';

CREATE TABLE IF NOT EXISTS quant_rule_run (
  run_id varchar(40) NOT NULL,
  rule_id varchar(32) NOT NULL,
  rule_version int NOT NULL,
  trade_date date NOT NULL,
  industry_code varchar(32) NOT NULL,
  universe_size int NOT NULL DEFAULT 0,
  hit_count int NOT NULL DEFAULT 0,
  avg_score decimal(8,2) NULL,
  top_n int NULL,
  status varchar(16) NOT NULL DEFAULT 'DONE',
  created_at datetime NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (run_id),
  KEY idx_qrr_rule (rule_id, trade_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE2-18 规则运行';

CREATE TABLE IF NOT EXISTS quant_rule_result (
  run_id varchar(40) NOT NULL,
  code varchar(16) NOT NULL,
  name varchar(64) NULL,
  triggered tinyint(1) NOT NULL DEFAULT 0,
  score decimal(8,2) NULL,
  rank_no int NULL,
  detail_json varchar(2000) NULL,
  PRIMARY KEY (run_id, code),
  KEY idx_qres_rank (run_id, rank_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE2-18 规则逐股结果';

INSERT IGNORE INTO quant_industry_standard(standard_code, standard_name, version, source) VALUES
  ('SW2021', '申万行业分类（2021版）', '2021', 'public SW2021 names; seed manual 2026-12-23');

INSERT IGNORE INTO quant_industry_node(standard_code, industry_code, industry_name, level, parent_code) VALUES
  ('SW2021', 'SW21-MED', '医药生物', 1, NULL),
  ('SW2021', 'SW21-MED-CHEM', '化学制药', 2, 'SW21-MED'),
  ('SW2021', 'SW21-MED-TCM', '中药', 2, 'SW21-MED'),
  ('SW2021', 'SW21-MED-BIO', '生物制品', 2, 'SW21-MED'),
  ('SW2021', 'SW21-MED-DEVICE', '医疗器械', 2, 'SW21-MED'),
  ('SW2021', 'SW21-MED-SERVICE', '医疗服务', 2, 'SW21-MED'),
  ('SW2021', 'SW21-MED-COMMERCE', '医药商业', 2, 'SW21-MED');

INSERT IGNORE INTO quant_metric(metric_code, metric_name, category, unit, direction, formula, window_days, description) VALUES
  ('TREND_STRENGTH', '趋势强度', '趋势', 'ratio', 'HIGHER', 'close / MA60 - 1', 60, '收盘价相对60日均线的强度；越高越好'),
  ('ROC20', '20日动量', '动量', 'ratio', 'HIGHER', 'close / close[t-20] - 1', 20, '20个交易日累计涨跌幅'),
  ('VOL20', '20日年化波动率', '风险', 'ratio', 'LOWER', 'stdev(daily_return,20) * sqrt(252)', 20, '日收益率标准差年化；越低越好'),
  ('AMT20', '20日均成交额', '流动性', 'CNY', 'HIGHER', 'avg(amount,20)', 20, '20个交易日均成交额（元）'),
  ('RSI14', '14日RSI', '超买超卖', 'point', 'NEUTRAL', 'Wilder RSI(14)', 14, '评分时按 1-|RSI-50|/50 转成健康分'),
  ('MA20', '20日均线', '趋势', 'CNY', 'HIGHER', 'avg(close,20)', 20, '20日均线'),
  ('MA60', '60日均线', '趋势', 'CNY', 'HIGHER', 'avg(close,60)', 60, '60日均线'),
  ('CLOSE_MA20_DIST', '距20日均线', '趋势', 'ratio', 'HIGHER', 'close / MA20 - 1', 20, '收盘价相对20日均线的偏离'),
  ('MA20_SLOPE', 'MA20斜率(5日)', '趋势', 'ratio', 'HIGHER', 'MA20 / MA20[t-5] - 1', 24, '20日均线5日变化率');

INSERT IGNORE INTO quant_rule(rule_id, rule_name, rule_type, logic_op, industry_code, description, version, top_n, status, created_by) VALUES
  ('QR-MED-TRIGGER-V1', '医药基础筛选（触发式 v0.1）', 'TRIGGER', 'AND', 'SW21-MED', '示例：RSI14<70 且 趋势强度>0 且 20日年化波动<0.60 且 20日均成交额≥5000万', 1, NULL, 'ACTIVE', 'seed'),
  ('QR-MED-SCORE-V1', '医药趋势质量评分（评分式 v0.1）', 'SCORE', 'AND', 'SW21-MED', '趋势强度30 + 20日动量25 + 低波动20 + 流动性15 + RSI健康10；同日横截面百分位后加权，取TopN', 1, 10, 'ACTIVE', 'seed');

INSERT IGNORE INTO quant_rule_item(rule_id, seq, metric_code, operator, threshold1, threshold2, weight) VALUES
  ('QR-MED-TRIGGER-V1', 1, 'RSI14', '<', 70, NULL, NULL),
  ('QR-MED-TRIGGER-V1', 2, 'TREND_STRENGTH', '>', 0, NULL, NULL),
  ('QR-MED-TRIGGER-V1', 3, 'VOL20', '<', 0.60, NULL, NULL),
  ('QR-MED-TRIGGER-V1', 4, 'AMT20', '>=', 50000000, NULL, NULL),
  ('QR-MED-SCORE-V1', 1, 'TREND_STRENGTH', NULL, NULL, NULL, 30),
  ('QR-MED-SCORE-V1', 2, 'ROC20', NULL, NULL, NULL, 25),
  ('QR-MED-SCORE-V1', 3, 'VOL20', NULL, NULL, NULL, 20),
  ('QR-MED-SCORE-V1', 4, 'AMT20', NULL, NULL, NULL, 15),
  ('QR-MED-SCORE-V1', 5, 'RSI14', NULL, NULL, NULL, 10);

-- 申万2021 医药生物 L2 人工种子成员（79只；仅作 v0.1 试点，非官方全量成分）
INSERT IGNORE INTO quant_industry_member(standard_code, code, industry_code, as_of_date, source) VALUES
('SW2021', '600276', 'SW21-MED-CHEM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '600196', 'SW21-MED-CHEM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '000963', 'SW21-MED-CHEM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '002422', 'SW21-MED-CHEM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '000513', 'SW21-MED-CHEM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '002262', 'SW21-MED-CHEM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '600062', 'SW21-MED-CHEM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '002020', 'SW21-MED-CHEM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '002294', 'SW21-MED-CHEM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '600267', 'SW21-MED-CHEM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '000739', 'SW21-MED-CHEM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '000756', 'SW21-MED-CHEM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '600789', 'SW21-MED-CHEM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '600812', 'SW21-MED-CHEM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '600216', 'SW21-MED-CHEM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '000538', 'SW21-MED-TCM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '600436', 'SW21-MED-TCM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '600085', 'SW21-MED-TCM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '000999', 'SW21-MED-TCM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '000423', 'SW21-MED-TCM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '600332', 'SW21-MED-TCM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '600566', 'SW21-MED-TCM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '600285', 'SW21-MED-TCM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '600535', 'SW21-MED-TCM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '600993', 'SW21-MED-TCM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '002275', 'SW21-MED-TCM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '002603', 'SW21-MED-TCM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '600129', 'SW21-MED-TCM', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '300122', 'SW21-MED-BIO', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '000661', 'SW21-MED-BIO', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '002007', 'SW21-MED-BIO', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '600161', 'SW21-MED-BIO', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '300601', 'SW21-MED-BIO', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '300142', 'SW21-MED-BIO', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '603392', 'SW21-MED-BIO', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '603087', 'SW21-MED-BIO', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '600867', 'SW21-MED-BIO', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '300009', 'SW21-MED-BIO', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '002038', 'SW21-MED-BIO', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '688136', 'SW21-MED-BIO', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '688235', 'SW21-MED-BIO', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '688180', 'SW21-MED-BIO', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '300760', 'SW21-MED-DEVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '688271', 'SW21-MED-DEVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '300003', 'SW21-MED-DEVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '002223', 'SW21-MED-DEVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '300595', 'SW21-MED-DEVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '300832', 'SW21-MED-DEVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '603658', 'SW21-MED-DEVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '688617', 'SW21-MED-DEVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '300896', 'SW21-MED-DEVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '300676', 'SW21-MED-DEVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '002030', 'SW21-MED-DEVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '002432', 'SW21-MED-DEVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '300015', 'SW21-MED-SERVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '600763', 'SW21-MED-SERVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '300347', 'SW21-MED-SERVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '603127', 'SW21-MED-SERVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '002821', 'SW21-MED-SERVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '300759', 'SW21-MED-SERVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '603259', 'SW21-MED-SERVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '688202', 'SW21-MED-SERVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '300244', 'SW21-MED-SERVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '603882', 'SW21-MED-SERVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '000516', 'SW21-MED-SERVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '301103', 'SW21-MED-SERVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '301239', 'SW21-MED-SERVICE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '601607', 'SW21-MED-COMMERCE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '600998', 'SW21-MED-COMMERCE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '603233', 'SW21-MED-COMMERCE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '603939', 'SW21-MED-COMMERCE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '002727', 'SW21-MED-COMMERCE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '603883', 'SW21-MED-COMMERCE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '600511', 'SW21-MED-COMMERCE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '603368', 'SW21-MED-COMMERCE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '000950', 'SW21-MED-COMMERCE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '000411', 'SW21-MED-COMMERCE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '600713', 'SW21-MED-COMMERCE', '2026-12-23', 'manual_seed_sw2021_v0'),
('SW2021', '600833', 'SW21-MED-COMMERCE', '2026-12-23', 'manual_seed_sw2021_v0');
