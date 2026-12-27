-- ============================================================
-- PHASE3-08 R2/B3-scale：phase45_research_validation_backtest
--   13 张新表：FactorPanel / Validation / Correlation / StrategyVersion /
--   BacktestRun(+equity/trade/position) / Experiment / ResearchReport
--   - 不改任何旧表、无 seed、无 DROP；幂等 CREATE TABLE IF NOT EXISTS。
--   - 文档：docs/detailed-design/phase3/PHASE3-08-FACTOR-VALIDATION-BACKTEST-EXPERIMENT-DETAILED-DESIGN.md v1.3 §2。
--   - 迁移落 dev 由 Lead 统一安排；本文件由 task-42 交付。
-- ============================================================
USE hakira_ledger;

CREATE TABLE IF NOT EXISTS quant_factor_panel (
  panel_id             varchar(48) NOT NULL,
  metric_code          varchar(32) NOT NULL,
  metric_version       varchar(16) NOT NULL,
  definition_hash      char(64)    NOT NULL,
  dataset_version_id   varchar(48) NOT NULL,
  universe_snapshot_id varchar(48) NOT NULL,
  date_from            date        NOT NULL,
  date_to              date        NOT NULL,
  engine_version       varchar(32) NOT NULL,  -- spark-factor-v1
  input_checksum       char(64)    NOT NULL,  -- FACTOR_PANEL_INPUT_V1
  universe_size        int         NOT NULL,
  trade_day_count      int         NOT NULL,
  row_count            bigint      NOT NULL,
  ok_count             bigint      NOT NULL DEFAULT 0,
  missing_count        bigint      NOT NULL DEFAULT 0,
  invalid_count        bigint      NOT NULL DEFAULT 0,
  anomaly_count        bigint      NOT NULL DEFAULT 0,
  coverage_ratio       decimal(9,6) NULL,
  missing_reasons_json json        NULL,
  stats_json           json        NULL,
  warnings_json        json        NULL,  -- §3.0 guard/universe 快照，创建时冻结
  limitations_json     json        NULL,
  status               varchar(16) NOT NULL,  -- REQUESTED/RUNNING/SUCCESS/FAILED
  error_code           varchar(64) NULL,
  error_msg            varchar(500) NULL,
  created_by           varchar(64) NOT NULL,
  created_at           datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  started_at           datetime(3) NULL,
  finished_at          datetime(3) NULL,
  PRIMARY KEY (panel_id),
  KEY idx_fp_input (input_checksum, status),
  KEY idx_fp_metric (metric_code, metric_version, date_to),
  KEY idx_fp_dataset (dataset_version_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS quant_factor_panel_value (
  panel_id          varchar(48) NOT NULL,
  trade_date        date        NOT NULL,
  code              varchar(16) NOT NULL,
  value             decimal(24,6) NULL,
  value_status      varchar(16) NOT NULL,  -- OK/MISSING/INVALID
  reason_code       varchar(64) NULL,
  anomaly_flags_json json       NULL,
  PRIMARY KEY (panel_id, trade_date, code),
  KEY idx_fpv_status (panel_id, trade_date, value_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS quant_factor_validation (
  validation_id        varchar(48) NOT NULL,
  panel_id             varchar(48) NOT NULL,
  metric_code          varchar(32) NOT NULL,
  metric_version       varchar(16) NOT NULL,
  definition_hash      char(64)    NOT NULL,
  dataset_version_id   varchar(48) NOT NULL,
  universe_snapshot_id varchar(48) NOT NULL,
  date_from            date        NOT NULL,
  date_to              date        NOT NULL,
  horizons_json        json        NOT NULL,  -- 排序去重正整数数组
  quantile_count       int         NOT NULL,
  min_obs              int         NOT NULL,
  min_dates            int         NOT NULL,
  forward_return_method varchar(32) NOT NULL DEFAULT 'NEXT_OPEN_TO_CLOSE_V1',
  engine_version       varchar(32) NOT NULL DEFAULT 'spark-validation-v1',
  input_checksum       char(64)    NOT NULL,  -- FACTOR_VALIDATION_INPUT_V1
  sample_status        varchar(16) NULL,  -- ADEQUATE/INSUFFICIENT
  warnings_json        json        NULL,
  limitations_json     json        NULL,
  result_hash          char(64)    NULL,
  reproduce_of         varchar(48) NULL,
  status               varchar(16) NOT NULL,  -- REQUESTED/RUNNING/SUCCESS/FAILED
  error_code           varchar(64) NULL,
  error_msg            varchar(500) NULL,
  request_id           varchar(64) NULL,
  request_hash         char(64)    NULL,
  created_by           varchar(64) NOT NULL,
  created_at           datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  started_at           datetime(3) NULL,
  finished_at          datetime(3) NULL,
  PRIMARY KEY (validation_id),
  UNIQUE KEY uk_fv_request (request_id),
  KEY idx_fv_input (input_checksum, status),
  KEY idx_fv_panel (panel_id, status),
  KEY idx_fv_created (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS quant_factor_validation_horizon (
  validation_id        varchar(48) NOT NULL,
  horizon_days         int         NOT NULL,
  n_dates              int         NOT NULL DEFAULT 0,
  n_obs                bigint      NOT NULL DEFAULT 0,
  n_dates_quantile     int         NOT NULL DEFAULT 0,
  mean_ic              decimal(18,8) NULL,
  median_ic            decimal(18,8) NULL,
  std_ic               decimal(18,8) NULL,
  icir                 decimal(18,8) NULL,
  positive_ic_ratio    decimal(9,6) NULL,
  mean_rank_ic         decimal(18,8) NULL,
  median_rank_ic       decimal(18,8) NULL,
  std_rank_ic          decimal(18,8) NULL,
  rank_icir            decimal(18,8) NULL,
  positive_rank_ic_ratio decimal(9,6) NULL,
  mean_top_return      decimal(18,8) NULL,
  mean_bottom_return   decimal(18,8) NULL,
  mean_long_short_return decimal(18,8) NULL,
  quantile_mean_returns_json json   NULL,
  sample_status        varchar(16) NOT NULL,  -- ADEQUATE/INSUFFICIENT
  reasons_json         json        NULL,
  PRIMARY KEY (validation_id, horizon_days)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS quant_factor_validation_daily (
  validation_id        varchar(48) NOT NULL,
  signal_date          date        NOT NULL,
  horizon_days         int         NOT NULL,
  entry_date           date        NULL,
  exit_date            date        NULL,
  n                    int         NOT NULL DEFAULT 0,
  ic                   decimal(18,8) NULL,
  rank_ic              decimal(18,8) NULL,
  reason_code          varchar(64) NULL,
  quantile_returns_json json       NULL,
  top_return           decimal(18,8) NULL,
  bottom_return        decimal(18,8) NULL,
  long_short_return    decimal(18,8) NULL,
  PRIMARY KEY (validation_id, signal_date, horizon_days),
  KEY idx_fvd_horizon (validation_id, horizon_days, signal_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS quant_factor_correlation (
  correlation_id       varchar(48) NOT NULL,
  panel_a_id           varchar(48) NOT NULL,
  panel_b_id           varchar(48) NOT NULL,
  metric_a_code        varchar(32) NOT NULL,
  metric_a_version     varchar(16) NOT NULL,
  metric_a_definition_hash char(64) NOT NULL,
  metric_b_code        varchar(32) NOT NULL,
  metric_b_version     varchar(16) NOT NULL,
  metric_b_definition_hash char(64) NOT NULL,
  dataset_version_id   varchar(48) NOT NULL,
  universe_snapshot_id varchar(48) NOT NULL,
  date_from            date        NOT NULL,
  date_to              date        NOT NULL,
  method               varchar(16) NOT NULL DEFAULT 'SPEARMAN',
  min_obs              int         NOT NULL,
  min_dates            int         NOT NULL,
  engine_version       varchar(32) NOT NULL DEFAULT 'spark-validation-v1',
  input_checksum       char(64)    NOT NULL,  -- FACTOR_CORRELATION_INPUT_V1
  n_dates              int         NULL,
  n_obs                bigint      NULL,
  mean_corr            decimal(18,8) NULL,
  std_corr             decimal(18,8) NULL,
  min_corr             decimal(18,8) NULL,
  max_corr             decimal(18,8) NULL,
  positive_ratio       decimal(9,6) NULL,
  sample_status        varchar(16) NULL,
  daily_corr_json      json        NULL,  -- [{tradeDate,n,corr}] 有效日
  warnings_json        json        NULL,
  limitations_json     json        NULL,
  result_hash          char(64)    NULL,
  reproduce_of         varchar(48) NULL,
  status               varchar(16) NOT NULL,
  error_code           varchar(64) NULL,
  error_msg            varchar(500) NULL,
  request_id           varchar(64) NULL,
  request_hash         char(64)    NULL,
  created_by           varchar(64) NOT NULL,
  created_at           datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  started_at           datetime(3) NULL,
  finished_at          datetime(3) NULL,
  PRIMARY KEY (correlation_id),
  UNIQUE KEY uk_fc_request (request_id),
  KEY idx_fc_input (input_checksum, status),
  KEY idx_fc_panel (panel_a_id, panel_b_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS quant_strategy_version (
  strategy_version_id          varchar(48) NOT NULL,
  strategy_name                varchar(128) NOT NULL,
  description                  varchar(500) NULL,
  version_no                   int         NOT NULL DEFAULT 1,
  previous_strategy_version_id varchar(48) NULL,
  rule_type                    varchar(16) NOT NULL,  -- SCORE/TRIGGER
  logic_op                     varchar(8)  NULL,  -- TRIGGER: AND/OR
  top_n                        int         NOT NULL,
  weighting                    varchar(24) NOT NULL,  -- EQUAL_WEIGHT/SCORE_PROPORTIONAL
  source_rule_id               varchar(32) NULL,
  source_rule_version          int         NULL,
  spec_json                    json        NOT NULL,
  definition_hash              char(64)    NOT NULL,  -- STRATEGY_DEF_V1
  status                       varchar(16) NOT NULL DEFAULT 'ACTIVE',
  created_by                   varchar(64) NOT NULL,
  created_at                   datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (strategy_version_id),
  UNIQUE KEY uk_sv_definition (definition_hash),
  KEY idx_sv_name (strategy_name, version_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS quant_backtest_run (
  backtest_id                  varchar(48) NOT NULL,
  strategy_version_id          varchar(48) NOT NULL,
  strategy_definition_hash     char(64)    NOT NULL,
  strategy_spec_json           json        NOT NULL,
  dataset_version_id           varchar(48) NOT NULL,
  universe_snapshot_id         varchar(48) NOT NULL,
  factor_panel_ids_json        json        NOT NULL,
  start_date                   date        NOT NULL,
  end_date                     date        NOT NULL,
  benchmark_code               varchar(48) NOT NULL,
  benchmark_method_version     varchar(32) NOT NULL,
  benchmark_params_json        json        NULL,
  initial_portfolio_state_json json        NOT NULL,
  initial_equity               decimal(20,2) NOT NULL,
  participation_rate           decimal(10,6) NOT NULL,
  fee_model_json               json        NOT NULL,
  execution_policy             varchar(16) NOT NULL DEFAULT 'NEXT_OPEN',
  order_type                   varchar(8)  NOT NULL DEFAULT 'MARKET',
  tif                          varchar(8)  NOT NULL DEFAULT 'DAY',
  engine_version               varchar(32) NOT NULL DEFAULT 'spark-backtest-v1',
  input_checksum               char(64)    NOT NULL,  -- BACKTEST_INPUT_V1
  status                       varchar(16) NOT NULL,  -- REQUESTED/RUNNING/SUCCESS/FAILED
  error_code                   varchar(64) NULL,
  error_msg                    varchar(500) NULL,
  metrics_json                 json        NULL,  -- r2-backtest-metrics-v1
  warnings_json                json        NULL,
  limitations_json             json        NULL,
  reproduce_of                 varchar(48) NULL,
  result_hash                  char(64)    NULL,  -- R2_BACKTEST_RESULT_V1
  request_id                   varchar(64) NULL,
  request_hash                 char(64)    NULL,
  created_by                   varchar(64) NOT NULL,
  created_at                   datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  started_at                   datetime(3) NULL,
  finished_at                  datetime(3) NULL,
  PRIMARY KEY (backtest_id),
  UNIQUE KEY uk_bt_request (request_id),
  KEY idx_bt_input (input_checksum, status),
  KEY idx_bt_strategy (strategy_version_id, start_date),
  KEY idx_bt_dataset (dataset_version_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS quant_backtest_equity_daily (
  backtest_id           varchar(48) NOT NULL,
  trade_date            date        NOT NULL,
  equity                decimal(20,2) NOT NULL,
  equity_index          decimal(18,10) NOT NULL,
  cash                  decimal(20,2) NOT NULL,
  position_value        decimal(20,2) NOT NULL,
  daily_return          decimal(18,10) NULL,
  benchmark_value       decimal(20,6) NULL,
  benchmark_index       decimal(18,10) NULL,
  benchmark_daily_return decimal(18,10) NULL,
  drawdown              decimal(18,10) NOT NULL DEFAULT 0,
  holdings_count        int         NOT NULL DEFAULT 0,
  buy_amount            decimal(20,2) NOT NULL DEFAULT 0,
  sell_amount           decimal(20,2) NOT NULL DEFAULT 0,
  fees                  decimal(20,2) NOT NULL DEFAULT 0,
  PRIMARY KEY (backtest_id, trade_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS quant_backtest_trade (
  backtest_id       varchar(48) NOT NULL,
  trade_seq         int         NOT NULL,
  signal_date       date        NOT NULL,
  execution_date    date        NOT NULL,
  code              varchar(16) NOT NULL,
  side              varchar(8)  NOT NULL,  -- BUY/SELL
  trigger_code      varchar(32) NULL,  -- REBALANCE/STOP_LOSS/TAKE_PROFIT/MAX_HOLD
  requested_qty     int         NOT NULL,
  filled_qty        int         NOT NULL DEFAULT 0,
  expired_qty       int         NOT NULL DEFAULT 0,
  price             decimal(18,4) NULL,
  amount            decimal(20,2) NULL,
  commission        decimal(18,2) NOT NULL DEFAULT 0,
  stamp_duty        decimal(18,2) NOT NULL DEFAULT 0,
  transfer_fee      decimal(18,2) NOT NULL DEFAULT 0,
  status            varchar(16) NOT NULL,  -- FILLED/PARTIALLY_FILLED/EXPIRED/REJECTED/SKIPPED
  reason_code       varchar(64) NULL,
  rank_no           int         NULL,
  target_weight     decimal(12,8) NULL,
  detail_json       json        NULL,
  PRIMARY KEY (backtest_id, trade_seq),
  UNIQUE KEY uk_bt_trade (backtest_id, signal_date, code, side),
  KEY idx_bt_trade_status (backtest_id, status),
  KEY idx_bt_trade_exec (backtest_id, execution_date, code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS quant_backtest_position_daily (
  backtest_id     varchar(48) NOT NULL,
  trade_date      date        NOT NULL,
  code            varchar(16) NOT NULL,
  qty             int         NOT NULL,
  avg_cost        decimal(18,6) NOT NULL,
  entry_date      date        NOT NULL,
  valuation_price decimal(18,4) NOT NULL,
  price_date      date        NOT NULL,
  market_value    decimal(20,2) NOT NULL,
  weight          decimal(12,8) NULL,
  PRIMARY KEY (backtest_id, trade_date, code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS quant_experiment (
  experiment_id          varchar(48) NOT NULL,
  experiment_group_id    varchar(48) NOT NULL,
  version_no             int         NOT NULL DEFAULT 1,
  previous_experiment_id varchar(48) NULL,
  status                 varchar(16) NOT NULL DEFAULT 'REGISTERED',
  schema_version         varchar(16) NOT NULL DEFAULT 'r2-experiment-v1',
  title                  varchar(200) NOT NULL,
  hypothesis             varchar(2000) NOT NULL,
  falsification_condition varchar(2000) NOT NULL,
  primary_metric         varchar(32) NOT NULL,
  success_criteria_json  json        NOT NULL,
  min_samples            int         NOT NULL,
  sample_unit            varchar(32) NOT NULL DEFAULT 'DECISION_CYCLE',
  window_start_date      date        NOT NULL,
  window_end_date        date        NOT NULL,
  dataset_version_id     varchar(48) NOT NULL,
  universe_snapshot_id   varchar(48) NOT NULL,
  strategy_version_id    varchar(48) NOT NULL,
  backtest_run_id        varchar(48) NULL,
  benchmark_json         json        NULL,
  warnings_json          json        NULL,
  limitations_json       json        NULL,
  spec_json              json        NOT NULL,
  definition_hash        char(64)    NOT NULL,  -- EXPERIMENT_DEF_V1
  registered_by          varchar(64) NOT NULL,
  registered_at          datetime(3) NOT NULL,
  request_id             varchar(64) NULL,
  request_hash           char(64)    NULL,
  PRIMARY KEY (experiment_id),
  UNIQUE KEY uk_exp_group_version (experiment_group_id, version_no),
  UNIQUE KEY uk_exp_request (request_id),
  KEY idx_exp_status (status, registered_at),
  KEY idx_exp_hash (definition_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS quant_research_report (
  report_id        varchar(48) NOT NULL,
  report_type      varchar(32) NOT NULL,
  ref_id           varchar(48) NOT NULL,
  title            varchar(200) NOT NULL,
  schema_version   varchar(16) NOT NULL DEFAULT 'r2-report-v1',
  payload_json     json        NOT NULL,
  markdown         longtext    NULL,
  report_hash      char(64)    NOT NULL,
  limitations_json json        NULL,
  generated_by     varchar(64) NOT NULL,
  generated_at     datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (report_id),
  UNIQUE KEY uk_rr_ref_hash (report_type, ref_id, report_hash),
  KEY idx_rr_created (generated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
