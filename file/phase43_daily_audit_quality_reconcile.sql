-- PHASE3-05（B3-lite）：4 张独立新表（幂等；不改旧表；无数据种子）
USE hakira_ledger;

CREATE TABLE IF NOT EXISTS daily_audit_finding (
    finding_id      bigint       NOT NULL AUTO_INCREMENT,
    run_id          varchar(48)  NOT NULL COMMENT 'quant_pipeline_run.run_id（逻辑运行）',
    attempt_id      varchar(48)  NOT NULL COMMENT 'quant_pipeline_run_attempt.attempt_id',
    trade_date      date         NOT NULL COMMENT '本次日终运行归属日 T；非历史 as-of',
    observed_at     datetime(3)  NOT NULL COMMENT '当前业务表实际观测时刻（Asia/Shanghai）',
    rule_code       varchar(64)  NOT NULL,
    rule_version    varchar(16)  NOT NULL,
    rule_name       varchar(128) NOT NULL,
    severity        varchar(8)   NOT NULL COMMENT 'CRITICAL/HIGH/MEDIUM/LOW',
    delivery_class  varchar(24)  NOT NULL COMMENT 'DAILY_ANOMALY / RECONCILE_ONLY',
    subject_type    varchar(32)  NOT NULL COMMENT '旧 rule.entity_type / B1 subject_type；单独列，不含 ID',
    subject_id      varchar(128) NOT NULL COMMENT '与旧 entity_id/B1 subject_id 同裸值：fillId/accountId/voucherNo/(NULL)/GLOBAL；禁止 TYPE: 前缀',
    entity_date     date         NULL COMMENT '有业务日时填 fill.trade_date；其余 NULL',
    detail          varchar(1000) NOT NULL COMMENT '人类可读摘要；截断到 1000',
    evidence_json   json         NOT NULL COMMENT '实际值/阈值/口径/实体引用；详设 §4.3',
    created_at      datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (finding_id),
    UNIQUE KEY uk_daily_audit_finding (attempt_id, rule_code, rule_version, subject_type, subject_id),
    KEY idx_daily_audit_date_rule (trade_date, rule_code),
    KEY idx_daily_audit_run (run_id),
    KEY idx_daily_audit_subject (subject_type, subject_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-05 全量审计命中（每 attempt 追加，不更新/不删除）';

CREATE TABLE IF NOT EXISTS market_daily_snapshot_item (
    snapshot_id  varchar(48) NOT NULL COMMENT 'data_snapshot.snapshot_id（snapshot_type=MARKET_QUOTE_DAILY）',
    code         varchar(16) NOT NULL,
    event_id     varchar(80) NOT NULL COMMENT '入选的 market_quote_snapshot.event_id（原行不可变）',
    trade_date   date        NOT NULL,
    created_at   datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (snapshot_id, code),
    KEY idx_mkt_daily_item_date (trade_date, code),
    KEY idx_mkt_daily_item_event (event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-05 行情日终快照逐 code 引用（只插不改）';

CREATE TABLE IF NOT EXISTS stream_batch_reconcile_summary (
    summary_id        bigint      NOT NULL AUTO_INCREMENT,
    run_id            varchar(48) NOT NULL,
    attempt_id        varchar(48) NOT NULL,
    trade_date        date        NOT NULL,
    observed_at       datetime(3) NOT NULL COMMENT '比较截止（= 输入 AUDIT_FULL 的 observedAt）',
    audit_attempt_id  varchar(48) NOT NULL COMMENT '被比较的 AUDIT_FULL attempt',
    rule_code         varchar(64) NOT NULL,
    rule_version      varchar(16) NOT NULL,
    batch_count       int         NOT NULL DEFAULT 0,
    stream_count      int         NOT NULL DEFAULT 0,
    both_count        int         NOT NULL DEFAULT 0,
    batch_only_count  int         NOT NULL DEFAULT 0,
    stream_only_count int         NOT NULL DEFAULT 0,
    explained_count   int         NOT NULL DEFAULT 0,
    unexplained_count int         NOT NULL DEFAULT 0,
    overall_status    varchar(16) NOT NULL COMMENT 'CONSISTENT / EXPLAINED / NEEDS_REVIEW',
    created_at        datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (summary_id),
    UNIQUE KEY uk_sbr_summary (attempt_id, rule_code, rule_version),
    KEY idx_sbr_summary_date (trade_date, rule_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-05 流批对账每规则汇总（每 attempt 不可变）';

CREATE TABLE IF NOT EXISTS stream_batch_reconcile_diff (
    diff_id       bigint       NOT NULL AUTO_INCREMENT,
    run_id        varchar(48)  NOT NULL,
    attempt_id    varchar(48)  NOT NULL,
    trade_date    date         NOT NULL,
    observed_at   datetime(3)  NOT NULL COMMENT '比较截止（= 输入 AUDIT_FULL 的 observedAt）',
    rule_code     varchar(64)  NOT NULL,
    rule_version  varchar(16)  NOT NULL,
    subject_type  varchar(32)  NOT NULL,
    subject_id    varchar(128) NOT NULL,
    diff_type     varchar(16)  NOT NULL COMMENT 'BATCH_ONLY / STREAM_ONLY',
    reason_code   varchar(64)  NOT NULL COMMENT '见详设 §6.3 固定枚举',
    explained     tinyint      NOT NULL DEFAULT 0 COMMENT '1=有确定性证据解释；0=UNEXPLAINED 需人工查证',
    explanation   varchar(1000) NULL COMMENT '人类可读原因（脱敏，无凭据）',
    evidence_json json         NULL COMMENT '判定所需事实（事件/观测/liveStart/grace 等）',
    created_at    datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (diff_id),
    UNIQUE KEY uk_sbr_diff (attempt_id, rule_code, rule_version, subject_type, subject_id),
    KEY idx_sbr_diff_date (trade_date, rule_code),
    KEY idx_sbr_diff_explained (attempt_id, explained)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-05 流批对账差异（每 attempt 不可变）';
