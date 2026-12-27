-- PHASE3-10 A3 自动化日跑与全链复现：5 张控制表（仅新增，无 ALTER/seed/DROP；可重复执行）
USE hakira_ledger;

CREATE TABLE IF NOT EXISTS quant_daily_pipeline_def (
    pipeline_definition_id varchar(64)  NOT NULL COMMENT 'P3_A3_ 前缀；NORMAL 账本 pipeline_definition_id 同值',
    pipeline_name          varchar(128) NOT NULL,
    version_no             int          NOT NULL DEFAULT 1,
    status                 varchar(16)  NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE/PAUSED',
    definition_json        json         NOT NULL,
    definition_hash        char(64)     NOT NULL,
    created_by             varchar(64)  NOT NULL,
    created_at             datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_by             varchar(64)  NULL,
    updated_at             datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (pipeline_definition_id),
    KEY idx_qdpd_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-10 A3 日跑定义（版本化 lanes）';

CREATE TABLE IF NOT EXISTS quant_daily_run (
    daily_run_id                   varchar(48)  NOT NULL COMMENT 'QDR-yyyyMMdd-8hex',
    pipeline_definition_id         varchar(64)  NOT NULL,
    pipeline_def_version           int          NOT NULL,
    ledger_pipeline_definition_id  varchar(64)  NOT NULL COMMENT 'NORMAL=定义ID；BACKFILL=P3_A3_BACKFILL:<daily_run_id>',
    trade_date                     date         NOT NULL,
    execution_date                 date         NULL,
    run_mode                       varchar(16)  NOT NULL DEFAULT 'NORMAL' COMMENT 'NORMAL/BACKFILL',
    run_seq                        int          NOT NULL DEFAULT 0 COMMENT 'NORMAL=0；BACKFILL=1..n',
    status                         varchar(24)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/RUNNING/WAITING_CONFIRMATION/SUCCESS/FAILED/CANCELLED/SKIPPED/EXPIRED',
    current_stage                  varchar(40)  NULL COMMENT '最近一次 stage；失败时为失败 stage',
    waiting_reason                 varchar(64)  NULL COMMENT 'PENDING_HUMAN_CONFIRMATION / CONFIRMATION_DEADLINE_PASSED / CANCELLED_BY_OPERATOR',
    data_cutoff                    datetime(3)  NULL COMMENT 'GUARD 通过时刻',
    formal_deadline_at             datetime(3)  NULL COMMENT 'execution_date 09:30:00',
    definition_hash                char(64)     NOT NULL,
    definition_snapshot_json       json         NOT NULL COMMENT '开始时冻结的定义（不可被后续改定义影响）',
    auto_confirm_policy_json       json         NULL COMMENT 'mode/capturedAt/source 快照',
    triggered_by                   varchar(64)  NOT NULL,
    trigger_source                 varchar(16)  NOT NULL DEFAULT 'MANUAL' COMMENT 'MANUAL/SCHEDULE',
    backfill_reason                varchar(500) NULL,
    request_id                     varchar(64)  NULL,
    request_hash                   char(64)     NULL,
    started_at                     datetime(3)  NULL,
    finished_at                    datetime(3)  NULL,
    created_at                     datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at                     datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (daily_run_id),
    UNIQUE KEY uk_qdr_ledger (ledger_pipeline_definition_id),
    UNIQUE KEY uk_qdr_natural (pipeline_definition_id, trade_date, run_mode, run_seq),
    UNIQUE KEY uk_qdr_request (request_id),
    KEY idx_qdr_date_status (trade_date, status),
    KEY idx_qdr_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-10 A3 每日逻辑日跑头/等待/过期';

CREATE TABLE IF NOT EXISTS quant_daily_action (
    action_id     bigint       NOT NULL AUTO_INCREMENT,
    daily_run_id  varchar(48)  NOT NULL,
    stage         varchar(40)  NOT NULL,
    action_type   varchar(32)  NOT NULL COMMENT 'RULE_RUN/DECISION_CREATE/AUTO_CONFIRM/ORDER_CREATE/EVALUATION',
    subject_key   varchar(160) NOT NULL,
    status        varchar(16)  NOT NULL DEFAULT 'RUNNING' COMMENT 'RUNNING/SUCCESS/FAILED/SKIPPED',
    adopted       tinyint(1)   NOT NULL DEFAULT 0 COMMENT '1=发现既有目标并收养（非本次创建）',
    target_type   varchar(24)  NULL COMMENT 'RULE_RUN/DECISION/ORDER/EVALUATION_REPORT',
    target_id     varchar(96)  NULL,
    attempt_id    varchar(48)  NULL COMMENT '最近一次尝试',
    error_code    varchar(64)  NULL,
    error_msg     varchar(500) NULL,
    detail_json   json         NULL,
    created_at    datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at    datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (action_id),
    UNIQUE KEY uk_qda_idem (daily_run_id, stage, action_type, subject_key),
    KEY idx_qda_run_stage (daily_run_id, stage, status),
    KEY idx_qda_target (target_type, target_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-10 A3 幂等动作/产物账本';

CREATE TABLE IF NOT EXISTS quant_daily_experiment_stop (
    experiment_id  varchar(48) NOT NULL,
    stopped_at     datetime(3) NOT NULL,
    report_id      varchar(48) NOT NULL,
    report_hash    char(64)    NOT NULL,
    triggered_json json        NULL COMMENT 'stopping.triggered[] 原样',
    created_at     datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (experiment_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-10 A3 实验停止闸（derived from 3-09 report; INSERT IGNORE 不改）';

CREATE TABLE IF NOT EXISTS quant_chain_replay (
    replay_id      varchar(48) NOT NULL COMMENT 'QCR-yyyyMMdd-8hex',
    daily_run_id   varchar(48) NOT NULL,
    trade_date     date        NOT NULL,
    manifest_json  json        NOT NULL,
    manifest_hash  char(64)    NOT NULL,
    valid          tinyint(1)  NOT NULL,
    issue_count    int         NOT NULL DEFAULT 0,
    issues_json    json        NULL,
    created_by     varchar(64) NOT NULL,
    created_at     datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (replay_id),
    UNIQUE KEY uk_qcr_manifest (daily_run_id, manifest_hash),
    KEY idx_qcr_date (trade_date, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-10 A3 全链回放 manifest（不可变；同 hash 复用）';
