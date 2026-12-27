-- ============================================================
-- PHASE3-07 研究数据底座：phase44_research_data_foundation
--   12 张新表 + quant_metric 扩列 + 9 个 v1 定义版本回填
--   + 时点行业快照回填（2026-12-23 人工种子 / 2026-12-26 多根参考快照）
--   + 基准目录（8 指数 + 行业等权方法模板）
-- 幂等：CREATE TABLE IF NOT EXISTS + information_schema 判列 + 动态 DDL + INSERT IGNORE
-- 不改旧 quant_industry_* / quant_metric_value / quant_rule* 数据
-- ============================================================
USE hakira_ledger;

DROP PROCEDURE IF EXISTS phase44_add_col;
DELIMITER $$
CREATE PROCEDURE phase44_add_col(IN p_table VARCHAR(64), IN p_col VARCHAR(64), IN p_ddl VARCHAR(2000))
BEGIN
  IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                 WHERE table_schema = DATABASE() AND table_name = p_table AND column_name = p_col) THEN
    SET @phase44_ddl = p_ddl;
    PREPARE phase44_stmt FROM @phase44_ddl;
    EXECUTE phase44_stmt;
    DEALLOCATE PREPARE phase44_stmt;
  END IF;
END$$
DELIMITER ;

CREATE TABLE IF NOT EXISTS quant_industry_snapshot (
  snapshot_id       varchar(48)  NOT NULL,
  standard_code     varchar(16)  NOT NULL,
  standard_name     varchar(64)  NOT NULL,
  standard_version  varchar(16)  NOT NULL COMMENT '2021',
  as_of_date        date         NOT NULL COMMENT '生效基准日；T 时点=as_of_date<=T 的最近快照',
  authority         varchar(24)  NOT NULL COMMENT 'LICENSED_OFFICIAL | PUBLIC_POC | MANUAL_SEED',
  is_official       tinyint(1)   NOT NULL DEFAULT 0 COMMENT '仅 authority=LICENSED_OFFICIAL 且 license_ref 非空时=1',
  is_poc            tinyint(1)   NOT NULL DEFAULT 0 COMMENT 'authority=PUBLIC_POC 时=1',
  source_name       varchar(128) NOT NULL,
  source_url        varchar(500) NULL,
  source_file_hash  char(64)     NULL COMMENT '导入文件 SHA-256（可选但建议）',
  license_ref       varchar(255) NULL COMMENT '授权编号/批准记录；LICENSED_OFFICIAL 必填',
  license_note      varchar(500) NULL,
  captured_at       datetime(3)  NOT NULL COMMENT '导入/采集时刻（Asia/Shanghai）',
  node_count        int          NOT NULL,
  root_count        int          NOT NULL,
  member_count      int          NOT NULL,
  max_depth         tinyint      NOT NULL,
  checksum          char(64)     NOT NULL COMMENT 'IND_SNAPSHOT_V1',
  checksum_version  varchar(32)  NOT NULL DEFAULT 'IND_SNAPSHOT_V1',
  status            varchar(16)  NOT NULL DEFAULT 'PUBLISHED',
  note              varchar(500) NULL,
  created_by        varchar(64)  NOT NULL,
  created_at        datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (snapshot_id),
  UNIQUE KEY uk_ind_snapshot (standard_code, as_of_date, authority, checksum),
  KEY idx_ind_snapshot_resolve (standard_code, as_of_date, status, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 时点行业快照头（不可变，按 as_of_date 生效）';

CREATE TABLE IF NOT EXISTS quant_industry_snapshot_node (
  snapshot_id    varchar(48)  NOT NULL,
  industry_code  varchar(32)  NOT NULL,
  industry_name  varchar(128) NOT NULL,
  level          tinyint      NOT NULL COMMENT '根=1；子=父+1',
  parent_code    varchar(32)  NULL COMMENT '根为 NULL；同快照内引用',
  PRIMARY KEY (snapshot_id, industry_code),
  KEY idx_ind_node_parent (snapshot_id, parent_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 时点行业快照节点';

CREATE TABLE IF NOT EXISTS quant_industry_snapshot_member (
  snapshot_id    varchar(48) NOT NULL,
  code           varchar(16) NOT NULL,
  industry_code  varchar(32) NOT NULL,
  PRIMARY KEY (snapshot_id, code),
  KEY idx_ind_member_industry (snapshot_id, industry_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 时点行业快照成员（同快照一 code 一行业）';

CREATE TABLE IF NOT EXISTS quant_dataset_version (
  dataset_version_id           varchar(48) NOT NULL,
  dataset_code                 varchar(32) NOT NULL COMMENT 'MARKET_DAILY_STOCK',
  version_no                   int         NOT NULL COMMENT '按 dataset_code+as_of_date 从 1 递增',
  scope                        varchar(32) NOT NULL COMMENT 'CN_A_SHARE_STOCK',
  as_of_date                   date        NOT NULL COMMENT '数据截止交易日 T（=date_to）',
  as_of_time                   datetime(3) NOT NULL COMMENT '构建完成冻结时刻',
  date_from                    date        NOT NULL,
  date_to                      date        NOT NULL,
  row_count                    bigint      NOT NULL COMMENT '组件行数之和',
  checksum                     char(64)    NOT NULL COMMENT 'RESEARCH_DATASET_V1',
  checksum_version             varchar(32) NOT NULL DEFAULT 'RESEARCH_DATASET_V1',
  quality_status               varchar(8)  NOT NULL COMMENT 'PASS/WARN/FAIL',
  status                       varchar(16) NOT NULL COMMENT 'PUBLISHED/FAILED',
  source                       varchar(128) NOT NULL COMMENT 'market_daily_bar+market_calendar+market_index_bar',
  source_refs_json             json        NOT NULL,
  coverage_summary_json        json        NULL,
  supersedes_dataset_version_id varchar(48) NULL,
  run_id                       varchar(48) NULL COMMENT 'quant_pipeline_run 逻辑 run',
  engine_version               varchar(32) NOT NULL COMMENT 'p3-07-dataset-v1',
  created_by                   varchar(64) NOT NULL,
  created_at                   datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (dataset_version_id),
  UNIQUE KEY uk_dsv_version (dataset_code, as_of_date, version_no),
  KEY idx_dsv_asof (dataset_code, as_of_date, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 研究数据集版本（不可变清单；非物理副本）';

CREATE TABLE IF NOT EXISTS quant_dataset_component (
  component_id         bigint      NOT NULL AUTO_INCREMENT,
  dataset_version_id   varchar(48) NOT NULL,
  component_type       varchar(32) NOT NULL COMMENT 'MARKET_DAILY_BAR | MARKET_CALENDAR | MARKET_INDEX_BAR',
  source_table         varchar(64) NOT NULL,
  date_from            date        NULL,
  date_to              date        NULL,
  row_count            bigint      NOT NULL,
  distinct_code_count  bigint      NULL,
  checksum             char(64)    NOT NULL,
  checksum_version     varchar(32) NOT NULL,
  quality_status       varchar(8)  NOT NULL COMMENT 'PASS/WARN/FAIL',
  detail_json          json        NULL,
  created_at           datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (component_id),
  UNIQUE KEY uk_ds_component (dataset_version_id, component_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 数据集组件清单';

CREATE TABLE IF NOT EXISTS quant_dataset_coverage_daily (
  dataset_version_id    varchar(48) NOT NULL,
  coverage_key          varchar(32) NOT NULL DEFAULT 'MARKET_DAILY_BAR',
  trade_date            date        NOT NULL,
  row_count             bigint      NOT NULL,
  code_count            int         NOT NULL,
  reference_code_count  int         NULL,
  coverage_ratio        decimal(9,6) NULL,
  invalid_row_count     int         NOT NULL DEFAULT 0,
  status                varchar(8)  NOT NULL COMMENT 'PASS/WARN/FAIL（当日）',
  detail_json           json        NULL,
  PRIMARY KEY (dataset_version_id, coverage_key, trade_date),
  KEY idx_dsc_trade (trade_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 数据集逐交易日覆盖';

CREATE TABLE IF NOT EXISTS quant_universe_snapshot (
  universe_snapshot_id   varchar(48) NOT NULL,
  universe_kind          varchar(24) NOT NULL COMMENT 'ALL_A_SHARE | INDUSTRY',
  as_of_date             date        NOT NULL COMMENT '必须=dataset_version.as_of_date',
  dataset_version_id     varchar(48) NOT NULL,
  industry_snapshot_id   varchar(48) NULL,
  industry_code          varchar(32) NULL,
  include_descendants    tinyint(1)  NOT NULL DEFAULT 1,
  filters_json           json        NOT NULL COMMENT '规范化后的完整过滤条件（含默认值）',
  checksum               char(64)    NOT NULL COMMENT 'UNIVERSE_V1',
  checksum_version       varchar(32) NOT NULL DEFAULT 'UNIVERSE_V1',
  base_count             int         NOT NULL,
  code_count             int         NOT NULL,
  excluded_count         int         NOT NULL,
  excluded_summary_json  json        NULL,
  limitations_json       json        NOT NULL,
  status                 varchar(16) NOT NULL DEFAULT 'PUBLISHED',
  created_by             varchar(64) NOT NULL,
  created_at             datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  frozen_at              datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '冻结时刻；插入时=created_at，此后不可改',
  PRIMARY KEY (universe_snapshot_id),
  UNIQUE KEY uk_universe_snapshot_checksum (checksum),
  KEY idx_us_asof (as_of_date, dataset_version_id, universe_kind)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 冻结 UniverseSnapshot';

CREATE TABLE IF NOT EXISTS quant_universe_snapshot_item (
  universe_snapshot_id varchar(48) NOT NULL,
  code                 varchar(16) NOT NULL,
  name                 varchar(64) NULL,
  market               varchar(8)  NULL,
  board                varchar(16) NULL,
  industry_code        varchar(32) NULL,
  PRIMARY KEY (universe_snapshot_id, code),
  KEY idx_usi_code (code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 冻结 Universe 代码表';

CREATE TABLE IF NOT EXISTS quant_metric_version (
  metric_code         varchar(32) NOT NULL,
  version             varchar(16) NOT NULL,
  metric_name         varchar(64) NOT NULL,
  category            varchar(32) NULL,
  unit                varchar(16) NULL,
  direction           varchar(8)  NOT NULL COMMENT 'HIGHER/LOWER/NEUTRAL',
  formula             varchar(500) NULL,
  window_days         int         NULL,
  min_history_bars    int         NULL,
  data_source         varchar(64) NULL,
  dependencies_json   json        NULL,
  description         varchar(500) NULL,
  definition_hash     char(64)    NOT NULL COMMENT 'FACTOR_DEF_V1',
  status              varchar(16) NOT NULL DEFAULT 'ACTIVE',
  created_by          varchar(64) NULL,
  created_at          datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (metric_code, version),
  KEY idx_metric_version_hash (metric_code, definition_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 因子定义不可变版本';

CREATE TABLE IF NOT EXISTS quant_factor_batch (
  batch_id              varchar(48) NOT NULL,
  metric_code           varchar(32) NOT NULL,
  metric_version        varchar(16) NOT NULL,
  definition_hash       char(64)    NOT NULL,
  trade_date            date        NOT NULL COMMENT '= universe.as_of_date = dataset.as_of_date',
  dataset_version_id    varchar(48) NOT NULL,
  universe_snapshot_id  varchar(48) NOT NULL,
  engine_version        varchar(32) NOT NULL COMMENT 'quant-factor-v1',
  input_checksum        char(64)    NOT NULL COMMENT 'FACTOR_INPUT_V1',
  universe_size         int         NOT NULL,
  value_count           int         NOT NULL DEFAULT 0,
  missing_count         int         NOT NULL DEFAULT 0,
  invalid_count         int         NOT NULL DEFAULT 0,
  anomaly_count         int         NOT NULL DEFAULT 0,
  coverage_ratio        decimal(9,6) NULL,
  missing_reasons_json  json        NULL,
  stats_json            json        NULL,
  status                varchar(16) NOT NULL COMMENT 'RUNNING/SUCCESS/FAILED',
  error_code            varchar(64) NULL,
  error_msg             varchar(500) NULL,
  started_at            datetime(3) NOT NULL,
  finished_at           datetime(3) NULL,
  created_by            varchar(64) NOT NULL,
  created_at            datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (batch_id),
  KEY idx_fb_reuse (metric_code, metric_version, trade_date, universe_snapshot_id, dataset_version_id, status),
  KEY idx_fb_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 因子计算批（一 metric 一批）';

CREATE TABLE IF NOT EXISTS quant_factor_value (
  batch_id            varchar(48) NOT NULL,
  code                varchar(16) NOT NULL,
  value               decimal(24,6) NULL,
  value_status        varchar(16) NOT NULL COMMENT 'OK/MISSING/INVALID',
  reason_code         varchar(64) NULL,
  anomaly_flags_json  json        NULL,
  PRIMARY KEY (batch_id, code),
  KEY idx_fv_batch_status (batch_id, value_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 因子值完整网格（MISSING/INVALID 值为 NULL，不写 0）';

CREATE TABLE IF NOT EXISTS quant_benchmark (
  benchmark_code   varchar(48) NOT NULL,
  benchmark_name   varchar(64) NOT NULL,
  benchmark_type   varchar(24) NOT NULL COMMENT 'INDEX | INDUSTRY_EQUAL_WEIGHT',
  index_code       varchar(16) NULL,
  standard_code    varchar(16) NULL,
  industry_code    varchar(32) NULL,
  method_version   varchar(32) NOT NULL COMMENT 'INDEX_CLOSE_V1 | INDUSTRY_EW_DAILY_V1',
  weighting        varchar(24) NULL COMMENT 'EQUAL_DAILY',
  source_table     varchar(64) NULL,
  is_poc           tinyint(1)  NOT NULL DEFAULT 1,
  is_official      tinyint(1)  NOT NULL DEFAULT 0,
  description      varchar(500) NULL,
  status           varchar(16) NOT NULL DEFAULT 'ACTIVE',
  created_at       datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (benchmark_code),
  KEY idx_bench_type (benchmark_type, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-07 基准目录（指数基准 + 行业等权方法模板）';

-- ---------- quant_metric 扩列（动态幂等，禁止裸 ALTER） ----------
CALL phase44_add_col('quant_metric', 'data_source',
  'ALTER TABLE quant_metric ADD COLUMN data_source varchar(64) NULL COMMENT ''因子数据来源，如 MARKET_DAILY_BAR''');
CALL phase44_add_col('quant_metric', 'dependencies_json',
  'ALTER TABLE quant_metric ADD COLUMN dependencies_json json NULL COMMENT ''依赖字段数组，如 ["market_daily_bar.close"]''');
CALL phase44_add_col('quant_metric', 'min_history_bars',
  'ALTER TABLE quant_metric ADD COLUMN min_history_bars int NULL COMMENT ''计算所需最少有效 bar 数''');
CALL phase44_add_col('quant_metric', 'definition_hash',
  'ALTER TABLE quant_metric ADD COLUMN definition_hash char(64) NULL COMMENT ''FACTOR_DEF_V1 canonical SHA-256''');

-- ---------- 9 个 v1 因子定义回填（COALESCE 不覆盖已有值；definition_hash 与 §6.1 canonical 一致） ----------
UPDATE quant_metric SET data_source=COALESCE(data_source,'MARKET_DAILY_BAR'), dependencies_json=COALESCE(dependencies_json, JSON_ARRAY('market_daily_bar.close')), min_history_bars=COALESCE(min_history_bars,60), definition_hash=COALESCE(definition_hash,'a2d9b27b4215f0ce857a9e97400bf6afa765132317a6047591ad89f8f8134477') WHERE metric_code='TREND_STRENGTH';
UPDATE quant_metric SET data_source=COALESCE(data_source,'MARKET_DAILY_BAR'), dependencies_json=COALESCE(dependencies_json, JSON_ARRAY('market_daily_bar.close')), min_history_bars=COALESCE(min_history_bars,21), definition_hash=COALESCE(definition_hash,'016bd8ce2f1d0cba691ce2cd2b7637afedae4873d275252a01781a739f3af5b0') WHERE metric_code='ROC20';
UPDATE quant_metric SET data_source=COALESCE(data_source,'MARKET_DAILY_BAR'), dependencies_json=COALESCE(dependencies_json, JSON_ARRAY('market_daily_bar.close')), min_history_bars=COALESCE(min_history_bars,21), definition_hash=COALESCE(definition_hash,'14adef30683998cd52601c5066a5fc9187bef40eaab9e704971897f2aadee624') WHERE metric_code='VOL20';
UPDATE quant_metric SET data_source=COALESCE(data_source,'MARKET_DAILY_BAR'), dependencies_json=COALESCE(dependencies_json, JSON_ARRAY('market_daily_bar.amount')), min_history_bars=COALESCE(min_history_bars,20), definition_hash=COALESCE(definition_hash,'b8a3cc6c5c4604a2e3c7c0d8c3118d99b393055764d7192ecee26b6bb9c314e4') WHERE metric_code='AMT20';
UPDATE quant_metric SET data_source=COALESCE(data_source,'MARKET_DAILY_BAR'), dependencies_json=COALESCE(dependencies_json, JSON_ARRAY('market_daily_bar.close')), min_history_bars=COALESCE(min_history_bars,15), definition_hash=COALESCE(definition_hash,'d6f33997461302c75458387aec86deee89832eacec9b15d07e56cdded325d16e') WHERE metric_code='RSI14';
UPDATE quant_metric SET data_source=COALESCE(data_source,'MARKET_DAILY_BAR'), dependencies_json=COALESCE(dependencies_json, JSON_ARRAY('market_daily_bar.close')), min_history_bars=COALESCE(min_history_bars,20), definition_hash=COALESCE(definition_hash,'7584dd8b0c104dd27aa88b8d82455bf50e0ec0faf003fe632174760b7fc95668') WHERE metric_code='MA20';
UPDATE quant_metric SET data_source=COALESCE(data_source,'MARKET_DAILY_BAR'), dependencies_json=COALESCE(dependencies_json, JSON_ARRAY('market_daily_bar.close')), min_history_bars=COALESCE(min_history_bars,60), definition_hash=COALESCE(definition_hash,'6902d73a5f83334875a84d680d99f2a1046ccb2c7e1f985d251b6902aca8fc19') WHERE metric_code='MA60';
UPDATE quant_metric SET data_source=COALESCE(data_source,'MARKET_DAILY_BAR'), dependencies_json=COALESCE(dependencies_json, JSON_ARRAY('market_daily_bar.close')), min_history_bars=COALESCE(min_history_bars,20), definition_hash=COALESCE(definition_hash,'b365b69c00aef921f5c900960cb357348f29f3bf6f50e9f19bdf6b970e4dc8d7') WHERE metric_code='CLOSE_MA20_DIST';
UPDATE quant_metric SET data_source=COALESCE(data_source,'MARKET_DAILY_BAR'), dependencies_json=COALESCE(dependencies_json, JSON_ARRAY('market_daily_bar.close')), min_history_bars=COALESCE(min_history_bars,25), definition_hash=COALESCE(definition_hash,'8c1ce559ca806c7fd01c00477e28cc7557ca19470423703810a89c7db75dd7e3') WHERE metric_code='MA20_SLOPE';

INSERT IGNORE INTO quant_metric_version
  (metric_code, version, metric_name, category, unit, direction, formula, window_days, min_history_bars, data_source, dependencies_json, description, definition_hash, status, created_by, created_at)
SELECT metric_code, version, metric_name, category, unit, direction, formula, window_days, min_history_bars, data_source, dependencies_json, description, definition_hash, status, 'phase44_seed', '2026-12-27 00:30:00.000'
FROM quant_metric
WHERE definition_hash IS NOT NULL
  AND metric_code IN ('TREND_STRENGTH','ROC20','VOL20','AMT20','RSI14','MA20','MA60','CLOSE_MA20_DIST','MA20_SLOPE');

-- ---------- 行业快照回填：2026-12-23 旧人工种子（7 节点 / 79 成员，非官方） ----------
INSERT IGNORE INTO quant_industry_snapshot
  (snapshot_id, standard_code, standard_name, standard_version, as_of_date, authority, is_official, is_poc,
   source_name, source_url, source_file_hash, license_ref, license_note, captured_at,
   node_count, root_count, member_count, max_depth, checksum, checksum_version, status, note, created_by, created_at)
VALUES
  ('IND-SW2021-20261223-c409fbda', 'SW2021', '申万行业分类（2021版）', '2021', '2026-12-23', 'MANUAL_SEED', 0, 0,
   'manual_seed_sw2021_v0', NULL, NULL, NULL, '非官方人工种子；仅开发/演示，不得用于正式结论', '2026-12-23 22:07:59.000',
   7, 1, 79, 2, 'c409fbda83ce6f8f2c23568c220ea22ad44502600724c7fd55d6e02ed67d3156', 'IND_SNAPSHOT_V1', 'PUBLISHED', NULL, 'phase44_seed', '2026-12-27 00:30:00.000');

INSERT IGNORE INTO quant_industry_snapshot_node(snapshot_id, industry_code, industry_name, level, parent_code)
SELECT 'IND-SW2021-20261223-c409fbda', industry_code, industry_name, level, parent_code
FROM quant_industry_node WHERE standard_code='SW2021';

INSERT IGNORE INTO quant_industry_snapshot_member(snapshot_id, code, industry_code)
SELECT 'IND-SW2021-20261223-c409fbda', code, industry_code
FROM quant_industry_member
WHERE standard_code='SW2021'
  AND as_of_date = (SELECT d FROM (SELECT MAX(as_of_date) AS d FROM quant_industry_member WHERE standard_code='SW2021') latest_seed);

-- ---------- 行业快照参考种子：2026-12-26 多根（2 根 / 11 节点 / 88 成员 / 深度 3，非官方） ----------
INSERT IGNORE INTO quant_industry_snapshot
  (snapshot_id, standard_code, standard_name, standard_version, as_of_date, authority, is_official, is_poc,
   source_name, source_url, source_file_hash, license_ref, license_note, captured_at,
   node_count, root_count, member_count, max_depth, checksum, checksum_version, status, note, created_by, created_at)
VALUES
  ('IND-SW2021-20261226-10c0202d', 'SW2021', '申万行业分类（2021版）', '2021', '2026-12-26', 'MANUAL_SEED', 0, 0,
   'manual_seed_sw2021_v1_non_official', NULL, NULL, NULL, '非官方人工种子（含多根测试夹具），不得用于正式结论', '2026-12-27 00:30:00.000',
   11, 2, 88, 3, '10c0202d8a11359422139264e3907ee7273fcfdd014eb5ec6f83b0f41d557580', 'IND_SNAPSHOT_V1', 'PUBLISHED', '含银行分支（多根参考夹具）', 'phase44_seed', '2026-12-27 00:30:00.000');

INSERT IGNORE INTO quant_industry_snapshot_node(snapshot_id, industry_code, industry_name, level, parent_code)
SELECT 'IND-SW2021-20261226-10c0202d', industry_code, industry_name, level, parent_code
FROM quant_industry_node WHERE standard_code='SW2021';
INSERT IGNORE INTO quant_industry_snapshot_node(snapshot_id, industry_code, industry_name, level, parent_code) VALUES
  ('IND-SW2021-20261226-10c0202d', 'SW21-BANK', '银行', 1, NULL),
  ('IND-SW2021-20261226-10c0202d', 'SW21-BANK-BIG', '国有大型银行', 2, 'SW21-BANK'),
  ('IND-SW2021-20261226-10c0202d', 'SW21-BANK-BIG-III', '国有大型银行Ⅲ', 3, 'SW21-BANK-BIG'),
  ('IND-SW2021-20261226-10c0202d', 'SW21-BANK-JOINT', '股份制银行', 2, 'SW21-BANK');

INSERT IGNORE INTO quant_industry_snapshot_member(snapshot_id, code, industry_code)
SELECT 'IND-SW2021-20261226-10c0202d', code, industry_code
FROM quant_industry_member
WHERE standard_code='SW2021'
  AND as_of_date = (SELECT d FROM (SELECT MAX(as_of_date) AS d FROM quant_industry_member WHERE standard_code='SW2021') latest_seed2);
INSERT IGNORE INTO quant_industry_snapshot_member(snapshot_id, code, industry_code) VALUES
  ('IND-SW2021-20261226-10c0202d', '601398', 'SW21-BANK-BIG-III'),
  ('IND-SW2021-20261226-10c0202d', '601939', 'SW21-BANK-BIG-III'),
  ('IND-SW2021-20261226-10c0202d', '601988', 'SW21-BANK-BIG-III'),
  ('IND-SW2021-20261226-10c0202d', '601288', 'SW21-BANK-BIG-III'),
  ('IND-SW2021-20261226-10c0202d', '601658', 'SW21-BANK-BIG-III'),
  ('IND-SW2021-20261226-10c0202d', '601328', 'SW21-BANK-BIG-III'),
  ('IND-SW2021-20261226-10c0202d', '600036', 'SW21-BANK-JOINT'),
  ('IND-SW2021-20261226-10c0202d', '601166', 'SW21-BANK-JOINT'),
  ('IND-SW2021-20261226-10c0202d', '600000', 'SW21-BANK-JOINT');

-- ---------- 基准目录种子（8 指数 + 行业等权方法模板；公开 POC 非官方） ----------
INSERT IGNORE INTO quant_benchmark
  (benchmark_code, benchmark_name, benchmark_type, index_code, standard_code, industry_code,
   method_version, weighting, source_table, is_poc, is_official, description, status, created_at) VALUES
  ('IDX-000001', '上证指数', 'INDEX', '000001', NULL, NULL, 'INDEX_CLOSE_V1', NULL, 'MARKET_INDEX_BAR', 1, 0, '公开 POC 指数日线（非官方）', 'ACTIVE', '2026-12-27 00:30:00.000'),
  ('IDX-000016', '上证50', 'INDEX', '000016', NULL, NULL, 'INDEX_CLOSE_V1', NULL, 'MARKET_INDEX_BAR', 1, 0, '公开 POC 指数日线（非官方）', 'ACTIVE', '2026-12-27 00:30:00.000'),
  ('IDX-000300', '沪深300', 'INDEX', '000300', NULL, NULL, 'INDEX_CLOSE_V1', NULL, 'MARKET_INDEX_BAR', 1, 0, '公开 POC 指数日线（非官方）', 'ACTIVE', '2026-12-27 00:30:00.000'),
  ('IDX-000688', '科创50', 'INDEX', '000688', NULL, NULL, 'INDEX_CLOSE_V1', NULL, 'MARKET_INDEX_BAR', 1, 0, '公开 POC 指数日线（非官方）', 'ACTIVE', '2026-12-27 00:30:00.000'),
  ('IDX-000852', '中证1000', 'INDEX', '000852', NULL, NULL, 'INDEX_CLOSE_V1', NULL, 'MARKET_INDEX_BAR', 1, 0, '公开 POC 指数日线（非官方）', 'ACTIVE', '2026-12-27 00:30:00.000'),
  ('IDX-000905', '中证500', 'INDEX', '000905', NULL, NULL, 'INDEX_CLOSE_V1', NULL, 'MARKET_INDEX_BAR', 1, 0, '公开 POC 指数日线（非官方）', 'ACTIVE', '2026-12-27 00:30:00.000'),
  ('IDX-399001', '深证成指', 'INDEX', '399001', NULL, NULL, 'INDEX_CLOSE_V1', NULL, 'MARKET_INDEX_BAR', 1, 0, '公开 POC 指数日线（非官方）', 'ACTIVE', '2026-12-27 00:30:00.000'),
  ('IDX-399006', '创业板指', 'INDEX', '399006', NULL, NULL, 'INDEX_CLOSE_V1', NULL, 'MARKET_INDEX_BAR', 1, 0, '公开 POC 指数日线（非官方）', 'ACTIVE', '2026-12-27 00:30:00.000'),
  ('EQW-SW2021', '行业等权（日度等权）', 'INDUSTRY_EQUAL_WEIGHT', NULL, 'SW2021', NULL, 'INDUSTRY_EW_DAILY_V1', 'EQUAL_DAILY', 'MARKET_DAILY_BAR', 1, 0, '行业时点成员日度等权价格收益参考指标（非可交易指数）', 'ACTIVE', '2026-12-27 00:30:00.000');

DROP PROCEDURE IF EXISTS phase44_add_col;
