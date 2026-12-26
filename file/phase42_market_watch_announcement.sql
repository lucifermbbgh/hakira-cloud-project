-- ============================================================
-- PHASE3-04（B2）持仓/关注行情与官方公告事件中心：7 张新表 + MARKET_QUOTE 6 条 alert_rule v1.0 种子
-- 设计：docs/design/phase3/PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-DESIGN.md
--       docs/detailed-design/phase3/PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-DETAILED-DESIGN.md（v1.1）
-- 幂等：CREATE TABLE IF NOT EXISTS / INSERT IGNORE；不改旧表。
-- 注意：alert_rule 的 MARKET_QUOTE 种子必须在 C1 loader（B1 family 过滤）部署后执行。
-- ============================================================
USE hakira_ledger;

CREATE TABLE IF NOT EXISTS market_watch_item (
    code              varchar(16)    NOT NULL COMMENT '标的代码（market_instrument.code）',
    enabled           tinyint        NOT NULL DEFAULT 1 COMMENT '1=手工关注生效',
    alert_below_price decimal(18,4)  NULL COMMENT 'WATCH_PRICE_THRESHOLD: price <= 此值',
    alert_above_price decimal(18,4)  NULL COMMENT 'WATCH_PRICE_THRESHOLD: price >= 此值',
    change_pct_abs    decimal(8,4)   NULL COMMENT 'QUOTE_DAILY_MOVE 覆盖阈值（百分数值，3.5=3.5%）',
    note              varchar(500)   NULL,
    created_by        varchar(64)    NULL,
    updated_by        varchar(64)    NULL,
    created_at        datetime(3)    NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at        datetime(3)    NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (code),
    KEY idx_market_watch_enabled (enabled)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-04 B2 手工关注与阈值（持仓自动范围动态派生，不落此表）';

CREATE TABLE IF NOT EXISTS market_quote_snapshot (
    event_id              varchar(80)   NOT NULL COMMENT 'MARKET.QUOTE_SNAPSHOT 事件 id（canonical event_id）',
    code                  varchar(16)   NOT NULL,
    trade_date            date          NOT NULL COMMENT 'quote_time 的上海日期（data.tradeDate）',
    price                 decimal(18,4) NULL COMMENT 'null=源无有效价（不填 0）',
    prev_close            decimal(18,4) NULL,
    change_pct            decimal(12,6) NULL COMMENT '百分数值（0.83=0.83%）',
    volume                bigint        NULL COMMENT '来源成交量（手，volumeUnit=LOT）',
    amount                decimal(20,2) NULL,
    high                  decimal(18,4) NULL,
    low                   decimal(18,4) NULL,
    limit_up              decimal(18,4) NULL,
    limit_down            decimal(18,4) NULL,
    halted                tinyint       NULL COMMENT '1停牌/0正常/NULL源未提供（不猜）',
    quote_time            datetime(3)   NOT NULL COMMENT '源时间（信封 occurredAt）',
    fetched_at            datetime(3)   NOT NULL COMMENT '采集时间（data.fetchedAt）',
    source                varchar(32)   NOT NULL COMMENT 'EASTMONEY_PUSH2',
    is_poc                tinyint       NOT NULL DEFAULT 1,
    stale                 tinyint       NOT NULL DEFAULT 0 COMMENT '采集时判定；stale=1 不评估规则',
    stale_reason          varchar(48)   NULL COMMENT 'QUOTE_TIME_OLD/PREV_TRADING_DAY/SOURCE_MARKED_STALE',
    quote_age_ms_at_fetch bigint        NULL COMMENT 'fetched_at - quote_time（毫秒）',
    received_at           datetime(3)   NULL COMMENT 'Kafka record 时间（观测）',
    visible_at            datetime(3)   NOT NULL COMMENT 'B2 入库时间（as-of 边界）',
    is_replay             tinyint       NOT NULL DEFAULT 0,
    run_id                varchar(48)   NULL COMMENT 'stream_job_run.run_id',
    created_at            datetime(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (event_id),
    KEY idx_market_quote_code_time (code, quote_time),
    KEY idx_market_quote_date_code (trade_date, code),
    KEY idx_market_quote_visible (visible_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-04 B2 行情快照（只插；PK event_id 幂等）';

CREATE TABLE IF NOT EXISTS market_data_source_state (
    source_key            varchar(48)  NOT NULL COMMENT 'EASTMONEY_PUSH2_QUOTE / CNINFO_ANNOUNCEMENT',
    scope_key             varchar(32)  NOT NULL DEFAULT 'WATCH',
    last_attempt_at       datetime(3)  NULL,
    last_success_at       datetime(3)  NULL COMMENT '最近一次全部代码成功的轮次',
    consecutive_failures  int          NOT NULL DEFAULT 0,
    degraded              tinyint      NOT NULL DEFAULT 0,
    degraded_since        datetime(3)  NULL,
    last_error_code       varchar(64)  NULL,
    last_error_msg        varchar(500) NULL,
    last_ok_meta_json     json         NULL COMMENT '最近成功轮次 {codesRequested,codesOk,codesFailed,...}',
    cursor_json           json         NULL COMMENT '公告轮询窗口等游标（可空）',
    updated_at            datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (source_key, scope_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-04 B2 采集来源健康（collector 写，quant 读）';

CREATE TABLE IF NOT EXISTS announcement_event (
    announcement_key         varchar(48)   NOT NULL COMMENT 'ANN-<sha256(source|source_announcement_id)[0:20]>',
    source                   varchar(32)   NOT NULL COMMENT 'CNINFO',
    source_announcement_id   varchar(64)   NOT NULL COMMENT '官方 announcementId',
    title                    varchar(500)  NOT NULL,
    url                      varchar(1000) NOT NULL COMMENT '官方详情链接（www.cninfo.com.cn）',
    pdf_url                  varchar(1000) NULL COMMENT '官方 PDF（static.cninfo.com.cn）',
    published_at             datetime(3)   NOT NULL COMMENT '官方发布日期（日期精度，Asia/Shanghai 00:00）',
    published_at_precision   varchar(8)    NOT NULL DEFAULT 'DATE',
    category                 varchar(64)   NULL COMMENT '源类目或标题关键词归类 code（非影响判断）',
    category_method          varchar(16)   NULL COMMENT 'SOURCE / KEYWORD_V1',
    category_rule_version    varchar(16)   NULL,
    excerpt                  varchar(1000) NULL COMMENT '源标题性摘要（不存 PDF 全文）',
    codes_json               json          NOT NULL COMMENT '官方代码数组（并集）',
    first_fetched_at         datetime(3)   NOT NULL,
    first_visible_at         datetime(3)   NOT NULL,
    latest_fetched_at        datetime(3)   NOT NULL COMMENT '最近修订的 data.fetchedAt',
    latest_content_hash      char(64)      NOT NULL,
    latest_revision_no       int           NOT NULL DEFAULT 1,
    latest_event_id          varchar(80)   NOT NULL COMMENT '最近处理的 eventId',
    review_status            varchar(20)   NOT NULL DEFAULT 'NOT_LINKED' COMMENT 'NOT_LINKED/PENDING_REVIEW/REVIEWED/MISASSOCIATED',
    pending_since            datetime(3)   NULL,
    reviewed_by              varchar(64)   NULL,
    reviewed_at              datetime(3)   NULL,
    review_note              varchar(500)  NULL,
    created_at               datetime(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at               datetime(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (announcement_key),
    UNIQUE KEY uk_announcement_source_id (source, source_announcement_id),
    KEY idx_announcement_review (review_status, published_at),
    KEY idx_announcement_published (published_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-04 B2 官方公告事件（按 source+announcementId 唯一；当前修订/复核状态）';

CREATE TABLE IF NOT EXISTS announcement_revision (
    announcement_key  varchar(48)   NOT NULL,
    revision_no       int           NOT NULL,
    content_hash      char(64)      NOT NULL,
    event_id          varchar(80)   NULL COMMENT '该修订首个事件 id（追溯）',
    title             varchar(500)  NOT NULL,
    excerpt           varchar(1000) NULL,
    fetched_at        datetime(3)   NOT NULL COMMENT 'data.fetchedAt',
    visible_at        datetime(3)   NOT NULL,
    is_replay         tinyint       NOT NULL DEFAULT 0,
    created_at        datetime(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (announcement_key, revision_no),
    UNIQUE KEY uk_announcement_revision_hash (announcement_key, content_hash),
    KEY idx_announcement_revision_event (event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-04 B2 公告内容修订（append-only；同 hash 幂等）';

CREATE TABLE IF NOT EXISTS announcement_event_stock (
    announcement_key     varchar(48)  NOT NULL,
    code                 varchar(16)  NOT NULL,
    link_status          varchar(16)  NOT NULL DEFAULT 'ACTIVE' COMMENT 'ACTIVE / MISASSOCIATED',
    link_role            varchar(24)  NOT NULL COMMENT 'HOLDING / WATCHLIST / HOLDING_AND_WATCHLIST',
    holdings_json        json         NULL COMMENT '关联时持仓快照：账户/数量/成本/组合/权重/价格来源',
    watch_json           json         NULL COMMENT '关联时手工关注与阈值快照',
    why                  varchar(500) NULL COMMENT '为何相关（由快照事实生成）',
    linked_at            datetime(3)  NOT NULL,
    misassociated_by     varchar(64)  NULL,
    misassociated_at     datetime(3)  NULL,
    misassociated_reason varchar(500) NULL,
    updated_at           datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (announcement_key, code),
    KEY idx_announcement_stock_code (code, link_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-04 B2 公告—标的关联（只由官方 secCode 与当前持仓/关注交集产生）';

CREATE TABLE IF NOT EXISTS announcement_review_action (
    seq               bigint       NOT NULL AUTO_INCREMENT COMMENT '全局单调序号（排序/as-of）',
    action_id         varchar(48)  NOT NULL COMMENT 'ANR-...',
    announcement_key  varchar(48)  NOT NULL,
    action            varchar(24)  NOT NULL COMMENT 'MARK_REVIEWED / MARK_MISASSOCIATED / REOPEN_REVIEW',
    code              varchar(16)  NULL COMMENT 'MARK_MISASSOCIATED 选中的 code',
    request_id        varchar(64)  NOT NULL,
    operator          varchar(64)  NOT NULL COMMENT 'X-User-Name',
    operator_roles    varchar(255) NULL,
    note              varchar(500) NULL,
    reason            varchar(500) NULL,
    from_status       varchar(20)  NULL,
    to_status         varchar(20)  NULL,
    state_after_json  json         NULL COMMENT '动作后状态快照（reviewStatus/reviewedBy/reviewedAt/reviewNote/pendingSince/linkStatuses）',
    created_at        datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (action_id),
    UNIQUE KEY uk_announcement_review_seq (seq),
    UNIQUE KEY uk_announcement_review_request (announcement_key, request_id),
    KEY idx_announcement_review_ann (announcement_key, seq)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-04 B2 公告复核动作（append-only；request_id 幂等）';

INSERT IGNORE INTO alert_rule (rule_code, rule_version, rule_name, family, severity, trigger_type, subject_type,
    params_json, window_json, dedupe_window_minutes, reopen_policy, due_minutes,
    close_requires_result, close_requires_second_review, legacy_rule_code, legacy_superseded, enabled, effective_from) VALUES
('WATCH_PRICE_THRESHOLD', '1.0', '关注价阈值触发', 'MARKET_QUOTE', 'MEDIUM', 'EVENT', 'SECURITY',
 '{"thresholdSource":"WATCH_ITEM","belowField":"alertBelowPrice","aboveField":"alertAbovePrice"}', NULL, 240, 'REOPEN', 1440, 1, 0, NULL, 0, 1, '2026-12-27 00:00:00.000'),
('QUOTE_DAILY_MOVE', '1.0', '日内大幅波动', 'MARKET_QUOTE', 'MEDIUM', 'EVENT', 'SECURITY',
 '{"changePctAbsGte":"5.0","watchItemOverrideField":"changePctAbs"}', NULL, 240, 'REOPEN', 1440, 1, 0, NULL, 0, 1, '2026-12-27 00:00:00.000'),
('QUOTE_LIMIT_REACHED', '1.0', '触及涨跌停', 'MARKET_QUOTE', 'HIGH', 'EVENT', 'SECURITY',
 '{"priceEpsilon":"0.0001"}', NULL, 240, 'REOPEN', 240, 1, 0, NULL, 0, 1, '2026-12-27 00:00:00.000'),
('POSITION_COST_BREAK', '1.0', '跌破持仓成本线', 'MARKET_QUOTE', 'MEDIUM', 'EVENT', 'POSITION',
 '{"requireQtyGt":0}', NULL, 1440, 'REOPEN', 1440, 1, 0, NULL, 0, 1, '2026-12-27 00:00:00.000'),
('POSITION_STOP_LOSS', '1.0', '触及持仓止损线', 'MARKET_QUOTE', 'HIGH', 'EVENT', 'POSITION',
 '{"thresholdSource":"PORTFOLIO_EFFECTIVE_STOP_LOSS","mergePolicy":"EARLIEST_TRIGGER"}', NULL, 1440, 'REOPEN', 240, 1, 0, NULL, 0, 1, '2026-12-27 00:00:00.000'),
('POSITION_TAKE_PROFIT', '1.0', '触及持仓止盈线', 'MARKET_QUOTE', 'MEDIUM', 'EVENT', 'POSITION',
 '{"thresholdSource":"PORTFOLIO_EFFECTIVE_TAKE_PROFIT","mergePolicy":"EARLIEST_TRIGGER"}', NULL, 1440, 'REOPEN', 1440, 1, 0, NULL, 0, 1, '2026-12-27 00:00:00.000');
