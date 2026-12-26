-- ============================================================
-- PHASE3-02（B0）数据与流批平台底座：8 张新表（幂等）
-- 设计：docs/design/phase3/PHASE3-02-DATA-STREAM-BATCH-PLATFORM-DESIGN.md
-- 不改旧表、不写业务种子；重复执行安全。
-- ============================================================
USE hakira_ledger;

CREATE TABLE IF NOT EXISTS stream_event_record (
    event_id         varchar(80)  NOT NULL COMMENT '事件业务唯一键（信封 eventId；或 legacy 派生）',
    event_type       varchar(64)  NOT NULL COMMENT 'ORDER_FILLED / AUDIT.REVERSE_ENTRY ...',
    source           varchar(48)  NOT NULL COMMENT 'trade-service / entry-service ...',
    schema_version   varchar(16)  NOT NULL DEFAULT '1.0',
    event_id_origin  varchar(16)  NOT NULL DEFAULT 'ENVELOPE' COMMENT 'ENVELOPE / DERIVED_OFFSET',
    topic            varchar(48)  NOT NULL,
    partition_no     int          NOT NULL,
    kafka_offset     bigint       NOT NULL,
    occurred_at      datetime(3)  NOT NULL COMMENT '事件时间 occurredAt → Asia/Shanghai',
    published_at     datetime(3)  NULL,
    received_at      datetime(3)  NOT NULL COMMENT 'Kafka record timestamp → Asia/Shanghai',
    visible_at       datetime(3)  NOT NULL COMMENT '首次成功写入时间（as-of 边界）',
    trade_date       date         NULL COMMENT 'data.tradeDate，否则 occurredAt 的上海日期',
    late_arrival     tinyint      NOT NULL DEFAULT 0 COMMENT '1=处理时 occurred_at < 当前 watermark',
    is_replay        tinyint      NOT NULL DEFAULT 0 COMMENT '首次入库时为 REPLAY 运行',
    subject          varchar(100) NULL,
    correlation_id   varchar(64)  NULL,
    raw_payload_hash char(64)     NOT NULL COMMENT 'Kafka value 原始字节 SHA-256 hex',
    raw_payload      longtext     NOT NULL COMMENT '原始 JSON 文本（不重排、不可变）',
    data_json        json         NOT NULL COMMENT '规范化后的 data 对象',
    ingest_run_id    varchar(48)  NOT NULL COMMENT '首次入库的 stream_job_run.run_id',
    created_at       datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (event_id),
    UNIQUE KEY uk_stream_event_coord (topic, partition_no, kafka_offset),
    KEY idx_stream_event_date_visible (trade_date, visible_at),
    KEY idx_stream_event_type (event_type, trade_date),
    KEY idx_stream_event_occurred (occurred_at),
    KEY idx_stream_event_run (ingest_run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='B0 canonical 事件（只插不改）';

CREATE TABLE IF NOT EXISTS stream_dlq_event (
    dlq_id          bigint       NOT NULL AUTO_INCREMENT,
    topic           varchar(48)  NOT NULL,
    partition_no    int          NOT NULL,
    kafka_offset    bigint       NOT NULL,
    event_id        varchar(80)  NULL,
    reason_code     varchar(48)  NOT NULL COMMENT 'JSON_INVALID/ENVELOPE_INVALID/SCHEMA_UNSUPPORTED/EVENT_TIME_INVALID/EVENT_TIME_FUTURE/EVENT_ID_CONFLICT/PAYLOAD_TOO_LARGE/INTERNAL_ERROR',
    reason_detail   varchar(1000) NULL,
    payload_hash    char(64)     NULL,
    raw_payload     longtext     NULL,
    ingest_run_id   varchar(48)  NULL,
    status          varchar(16)  NOT NULL DEFAULT 'OPEN',
    first_seen_at   datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    last_seen_at    datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    resolved_at     datetime(3)  NULL COMMENT 'resolve-dlq 时间；as-of 质量用 resolved_at > as_of 判当时 OPEN',
    resolved_by     varchar(64)  NULL,
    resolve_reason  varchar(500) NULL,
    PRIMARY KEY (dlq_id),
    UNIQUE KEY uk_stream_dlq (topic, partition_no, kafka_offset, reason_code),
    KEY idx_stream_dlq_status (status, first_seen_at),
    KEY idx_stream_dlq_event (event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='B0 流式坏事件（OPEN/RESOLVED，不自动重放）';

CREATE TABLE IF NOT EXISTS stream_job_run (
    run_id            varchar(48)  NOT NULL,
    job_code          varchar(64)  NOT NULL COMMENT 'STREAM_INGEST_NORMALIZE',
    job_version       varchar(40)  NOT NULL COMMENT '构建版本/commit',
    run_mode          varchar(16)  NOT NULL COMMENT 'LIVE / REPLAY',
    logical_run_key   varchar(160) NOT NULL COMMENT 'JOB:LIVE 或 JOB:REPLAY:<requestKey>',
    attempt           int          NOT NULL COMMENT '同一 logical_run_key 下从 1 递增',
    status            varchar(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/RUNNING/SUCCESS/FAILED/CANCELLED',
    flink_job_id      varchar(64)  NULL,
    checkpoint_no     bigint       NULL,
    checkpoint_at     datetime(3)  NULL,
    watermark_at      datetime(3)  NULL COMMENT '最近一次 checkpoint 时的当前 watermark（有限值）',
    input_from_offsets json        NULL COMMENT '启动起点 {topic:[{partition,offset}]}（LIVE 为解析后起点；REPLAY=startOffsets）',
    input_to_offsets   json        NULL COMMENT 'REPLAY 的结束 offset（exclusive）',
    committed_offsets  json        NULL COMMENT 'LIVE 启动时 group 已提交位点（可能为空）；REPLAY 为 null',
    input_count       bigint       NOT NULL DEFAULT 0,
    output_count      bigint       NOT NULL DEFAULT 0 COMMENT '新落 canonical 的行数',
    duplicate_count   bigint       NOT NULL DEFAULT 0,
    late_count        bigint       NOT NULL DEFAULT 0,
    dlq_count         bigint       NOT NULL DEFAULT 0,
    started_at        datetime(3)  NULL,
    heartbeat_at      datetime(3)  NULL,
    finished_at       datetime(3)  NULL,
    error_code        varchar(64)  NULL,
    error_msg         varchar(1000) NULL,
    replay_of_run_id  varchar(48)  NULL,
    triggered_by      varchar(64)  NULL,
    metrics_json      json         NULL,
    created_at        datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (run_id),
    UNIQUE KEY uk_stream_run_attempt (logical_run_key, attempt),
    KEY idx_stream_run_job (job_code, status, started_at),
    KEY idx_stream_run_heartbeat (status, heartbeat_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='B0 流式作业运行账本（每次提交/重试一行）';

CREATE TABLE IF NOT EXISTS quant_pipeline_run (
    run_id                 varchar(48) NOT NULL,
    pipeline_definition_id varchar(64) NOT NULL COMMENT 'B0: P3_B0_DAILY_CLOSE',
    trade_date             date        NOT NULL,
    stage                  varchar(40) NOT NULL COMMENT 'B0: STREAM_DAILY_CLOSE',
    run_key                varchar(220) NOT NULL COMMENT 'pipeline_definition_id|trade_date|stage',
    status                 varchar(16) NOT NULL DEFAULT 'PENDING',
    attempt                int         NOT NULL DEFAULT 0 COMMENT '当前最新 attempt 序号',
    current_attempt_id     varchar(48) NULL,
    run_mode               varchar(16) NOT NULL DEFAULT 'NORMAL' COMMENT 'NORMAL / BACKFILL',
    data_cutoff            datetime(3) NULL,
    triggered_by           varchar(64) NULL,
    created_at             datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at             datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (run_id),
    UNIQUE KEY uk_quant_pipeline_run (pipeline_definition_id, trade_date, stage),
    UNIQUE KEY uk_quant_pipeline_run_key (run_key),
    KEY idx_quant_pipeline_status (status, trade_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='日终/批运行账本（逻辑运行，A3 复用）';

CREATE TABLE IF NOT EXISTS quant_pipeline_run_attempt (
    attempt_id         varchar(48) NOT NULL,
    run_id             varchar(48) NOT NULL,
    attempt            int         NOT NULL,
    status             varchar(16) NOT NULL COMMENT 'PENDING/RUNNING/SUCCESS/FAILED/CANCELLED/SKIPPED',
    started_at         datetime(3) NULL,
    finished_at        datetime(3) NULL,
    data_cutoff        datetime(3) NULL,
    input_snapshot_ids json        NULL,
    output_snapshot_id varchar(48) NULL,
    metrics_json       json        NULL,
    error_code         varchar(64) NULL,
    error_msg          varchar(1000) NULL,
    triggered_by       varchar(64) NULL,
    created_at         datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (attempt_id),
    UNIQUE KEY uk_quant_attempt (run_id, attempt),
    KEY idx_quant_attempt_status (status, started_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='批运行每次尝试（不覆盖旧 attempt）';

CREATE TABLE IF NOT EXISTS data_quality_result (
    result_id      bigint       NOT NULL AUTO_INCREMENT,
    scope          varchar(16)  NOT NULL COMMENT 'BATCH（预留 STREAM）',
    dataset        varchar(64)  NOT NULL COMMENT 'B0: STREAM_EVENT_DAILY',
    target_date    date         NOT NULL,
    rule_code      varchar(64)  NOT NULL,
    severity       varchar(8)   NOT NULL COMMENT 'HIGH/MEDIUM/LOW',
    status         varchar(8)   NOT NULL COMMENT 'PASS/WARN/FAIL',
    checked_count  bigint       NOT NULL DEFAULT 0,
    failed_count   bigint       NOT NULL DEFAULT 0,
    detail         varchar(1000) NULL,
    run_id         varchar(48)  NOT NULL COMMENT 'quant_pipeline_run.run_id（逻辑运行）',
    as_of          datetime(3)  NOT NULL,
    created_at     datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (result_id),
    UNIQUE KEY uk_data_quality (dataset, target_date, rule_code, run_id),
    KEY idx_quality_dataset_date (dataset, target_date, as_of)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='B0 日终质量结果（按逻辑 run 覆盖为最新重试结果；attempt 历史在 attempt.metrics_json）';

CREATE TABLE IF NOT EXISTS data_snapshot (
    snapshot_id     varchar(48)  NOT NULL,
    snapshot_type   varchar(32)  NOT NULL COMMENT 'B0: STREAM_EVENT_DAILY',
    target_date     date         NOT NULL,
    as_of           datetime(3)  NOT NULL,
    source_refs_json json        NOT NULL COMMENT '表/谓词/T 及可选 offset/run 引用',
    row_count       bigint       NOT NULL,
    checksum        char(64)     NOT NULL COMMENT '见 §5.3',
    quality_status  varchar(8)   NOT NULL COMMENT 'PASS/WARN/FAIL',
    status          varchar(16)  NOT NULL COMMENT 'PUBLISHED/FAILED',
    run_id          varchar(48)  NULL,
    created_by      varchar(64)  NULL,
    created_at      datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (snapshot_id),
    UNIQUE KEY uk_data_snapshot (snapshot_type, target_date, as_of),
    KEY idx_snapshot_date (snapshot_type, target_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='B0 不可变数据快照清单';

CREATE TABLE IF NOT EXISTS data_lineage (
    lineage_id  bigint       NOT NULL AUTO_INCREMENT,
    target_type varchar(24)  NOT NULL COMMENT 'SNAPSHOT/QUALITY/ALERT(预留)/...',
    target_id   varchar(96)  NOT NULL,
    source_type varchar(24)  NOT NULL COMMENT 'RUN/SNAPSHOT/STREAM_EVENT_RECORD/EVENT(预留)',
    source_id   varchar(160) NOT NULL,
    relation    varchar(24)  NOT NULL COMMENT 'DERIVED_FROM/AGGREGATES/CHECKS',
    job_code    varchar(64)  NULL,
    run_id      varchar(48)  NULL,
    created_at  datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (lineage_id),
    UNIQUE KEY uk_data_lineage (target_type, target_id, source_type, source_id, relation),
    KEY idx_lineage_source (source_type, source_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='B0 轻量血缘边（记录内嵌来源在 stream_event_record）';
