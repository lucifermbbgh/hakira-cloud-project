# PHASE3-03 实时账簿风控与交易流水复核（B1）— 详细设计

> **文档 ID：** DOC-PHASE3-03-DETAILED-DESIGN
> **版本：** v1.4 · 2026-12-26
> **阶段：** PHASE3-03（三期 B1：实时账簿风控与交易流水复核）
> **状态：** 🧪 设计 v1.4 评审通过；实现与独立实现 review 通过（首轮 3 blocking 已关闭）；待用户验收
> **维护人：** hakira
> **上游：** [PHASE3-03 设计](../../design/phase3/PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-DESIGN.md)
> **关联：** [PHASE3-02 详细设计](PHASE3-02-DATA-STREAM-BATCH-PLATFORM-DETAILED-DESIGN.md) · [FE-6 实时风险与运营中心 — 详细设计](../../frontend/detailed-design/FE-6-REALTIME-RISK-OPERATIONS-DETAILED-DESIGN.md) · [API-DOCUMENT](../../design/API-DOCUMENT.md) · [ARCHITECTURE](../../design/ARCHITECTURE.md) · [ROADMAP](../../requirements/ROADMAP.md)

> 本文给出 PHASE3-03（B1）的数据模型 DDL、规则详细定义、Flink 作业、告警生命周期/处置服务、API 契约、证据链装配、运维脚本与 cutover、测试与验收命令。目标/非目标/边界与验收语义以总体设计为准。**本轮不实现代码；DDL/类名/路径为实现建议，实际命名以实现评审为准。**
> **评审修订（v1.1，2026-12-26）：** 按 Lead / b0-reviewer 5 条 blocking + 7 条非阻塞修订：① 抑制优先于活跃累计（SUPPRESSED），活跃告警在抑制期只记 occurrence/计数、`observed_json.suppressed=true`、不写 outbox；② 所有窗口 `Agg` 增加 `seenEventIds` 按 eventId 聚合幂等；③ `alert_disposition` 增加自增 `seq` 与 `state_after_json` 快照，所有动作都写有效 `to_status`；as-of 以 `created_at + seq` 取快照，observations 统一 `visible_at`（`detected_at` 不作过滤）；④ LIVE 默认 `--startPolicy latest`（fresh 从 latest 起、不回填），历史回填只走有界 `risk-replay`（`origin=REPLAY` 默认视图排除，`includeReplay`）；⑤ occurrence/告警/证据补 `publishedAt` 与 `receivedAt`，canonical 查询 select `published_at`。另：`VOUCHER_BOOKING_MISMATCH` 入 MUST（12 条）；`legacy_superseded` 种子 0、cutover 置 1；运行期幂等插入不用 `INSERT IGNORE`（只吸收 duplicate-key）；BIG_AMOUNT 契约统一 threshold/comparator；补人工业务流程映射。
> **评审修订（v1.2，2026-12-26）：** 按 Lead v1.1 focused 复核（2 条新 blocking + 5 小项）：**N1** 新增 `CommitVisibilityGate`（§4.7.1）——`AUDIT.TRADE_BOOKED` 在记账事务提交前就 publish，`VOUCHER_BOOKING_MISMATCH`（及 MAY 的 TRADE_BOOKED 触发规则）必须经 processing-time grace 3000ms + 有界重试 `[2000,5000,10000]` 确认 `journal_entry` 已提交可见后才评估；不可见不产生 Hit，重试耗尽写 `alert_eval_skip(LOOKUP_NOT_VISIBLE)`；**N2** 默认可见性改按 `realtime_alert.has_live_occurrence`（存在任何 LIVE occurrence 即显示；REPLAY 建出的告警被 LIVE 命中后置 1，origin 仍 REPLAY）；`includeReplay`/`origin`/asOf 同步（asOf 用 EXISTS live occurrence `visible_at ≤ asOf`）。另：补 AC-21 `ORDER_FILL_CHAIN_INVALID` / AC-22 `VOUCHER_BOOKING_MISMATCH` 端到端验收；删除 expected_json 的 amountLt 残留；写明 seenEventIds 生命周期/小体量前提与 5000 上限；写明 as-of 的 `FOR UPDATE` 串行前提与 `seq` 取回（generated key / LAST_INSERT_ID）。

---

## 一、实现范围、文件清单与不变量

### 1.1 变更清单（计划）

| 文件 / 模块 | 变更 | 说明 |
|---|---|---|
| `file/phase41_realtime_alert.sql` | 新增 | 7 张表（`alert_rule` 等，见 §2）+ `alert_rule` v1.0 12 条种子；幂等 `CREATE TABLE IF NOT EXISTS` / `INSERT IGNORE`；不改旧表；登记 `scripts/db-init.sh`（在 phase40 之后 `run_sql`）与 `docs/conventions/目录约定.md`（Lead） |
| `file/phase41_realtime_alert_rbac.sql` | 新增 | `hakira_auth`：`ALERT_VIEW`、`ALERT_DISPOSE`、`ALERT_CLOSE_REVIEW`、`RISK_OVERRIDE` 及角色映射（§2.9）；手工执行，不入 db-init |
| `hakira-ledger-flink/.../risk/job/RiskReviewJob.java` | 新增 | 主类；LIVE/REPLAY 同一入口（§4.1） |
| `.../risk/job/RiskReviewOptions.java` | 新增 | 参数解析/默认值/校验 |
| `.../risk/model/NormalizedInput.java`（或直接复用 B0 `NormalizedEvent`） | 新增 | B1 解析后的输入（复用 B0 `NormalizedEvent` 字段 + 解析出的 `data` Map） |
| `.../risk/model/AlertHit.java`、`EvalSkip.java`、`ObservedJson.java`、`AlertRuleSpec.java` | 新增 | 命中/跳过/观测 JSON/规则规格（Serializable） |
| `.../risk/rule/RiskRuleCatalog.java` | 新增 | 12 条规则常量（ruleCode/version/params/window/校验） + 与 `alert_rule` 表比对（§3、§4.1） |
| `.../risk/rule/EventRuleEvaluator.java` | 新增（纯函数） | STREAM-001/002、BIG_AMOUNT 等逐事件判定及 `AlertHit` 构造 |
| `.../risk/rule/ObservationRuleEvaluator.java` | 新增 | NEGATIVE_CASH、ORDER_FILL_CHAIN_INVALID：JDBC 观测 + 判定纯逻辑分离 |
| `.../risk/rule/WindowRuleEvaluator.java` | 新增 | 5 条窗口规则的聚合与阈值判定（纯逻辑） |
| `.../risk/function/EventRuleFunction.java` | 新增 | 非 keyed ProcessFunction：逐事件规则 + 调用观测规则 + 迟到标注 |
| `.../risk/function/AccountWindowFunction.java`、`DuplicateFillWindowFunction.java`、`MultiReversalWindowFunction.java`、`HighRiskOpsWindowFunction.java` | 新增 | keyed 事件时间窗口 + 定时器（§4.5） |
| `.../risk/function/FillGraceFunction.java` | 新增 | 宽限计时（processing-time timer）+ link 观测（§4.6） |
| `.../risk/function/CommitVisibilityGateFunction.java` | 新增（v1.2） | `AUDIT.TRADE_BOOKED` 提交可见性门：processing-time grace + 有界重试后评估（§4.7.1） |
| `.../risk/watermark/RiskWatermarkStrategy.java` | 新增 | 乱序 30s + 空闲墙钟推进（§4.4） |
| `.../risk/sink/AlertJdbcSink.java` | 新增 | AlertHit → occurrence/alert/disposition/outbox（幂等事务，§4.8） |
| `.../risk/sink/EvalSkipJdbcSink.java` | 新增 | `alert_eval_skip` 幂等写入 |
| `.../risk/ledger/RiskRunLedger.java`（或参数化 B0 `StreamRunLedger`） | 新增/小改 | `stream_job_run`（job_code=`STREAM_RISK_REVIEW`）；不改变 B0 行语义 |
| `hakira-ledger-flink/src/test/java/.../risk/**` | 新增 | 单测（§9.1） |
| `hakira-ledger-quant/.../alert/controller/RealtimeAlertController.java` | 新增 | `/quant/realtime/**`（§6） |
| `.../alert/service/RealtimeAlertService.java` | 新增 | 统一列表/摘要/详情/证据（只读） |
| `.../alert/service/AlertDispositionService.java` | 新增 | 状态机 + 复核 + 覆盖 + 抑制 + 幂等 + audit_log 镜像 + outbox（§5） |
| `.../alert/service/AlertLegacyViewService.java`（或并入 RealtimeAlertService） | 新增 | legacy 映射 + UNION 查询（§6.12） |
| `.../alert/service/AlertEvidenceService.java` | 新增 | 证据装配（§7） |
| `.../alert/service/AlertEventRelay.java` | 新增 | outbox → Kafka `alert-events`（@Scheduled，约 2s，批量 50，3 次重试，模式同 `TradeEventOutboxRelay`） |
| `.../alert/mapper/AlertMapper.java`、`AlertDispositionMapper.java`、`AlertLegacyMapper.java` | 新增 | 只读/写 SQL（写只限新表 + audit_log） |
| `.../alert/security/AlertPermission.java` | 新增 | `require(roles, perm)`、动作→权限映射 |
| `.../alert/dto/**` | 新增 | `DispositionRequest`、view models（§6.3） |
| `hakira-ledger-quant/pom.xml` | 修改 | 增加 `spring-kafka`（`spring-boot-starter-kafka` 或 `spring-kafka`）+ 已有 spring-boot-starter-web/test |
| `hakira-ledger-quant/src/main/resources/application.yml` | 修改 | `spring.kafka.bootstrap-servers: ${KAFKA_BOOTSTRAP_SERVERS:localhost:29092}`、producer String 序列化、`alert.events.topic=alert-events`、`alert.events.relay-enabled=true` 等（§8.2） |
| `hakira-ledger-quant/.../HakiraLedgerQuantApplication.java` | 修改（小） | 增加 `@EnableScheduling`（当前未开启） |
| `docker-compose.yml` | 修改 | `quant` 增加 `KAFKA_BOOTSTRAP_SERVERS: kafka:9092`（及可选 `ALERT_EVENT_RELAY_ENABLED: "true"`）；**不新增容器**；task 的 `AUDIT_KAFKA_ENABLED=false` 与 `audit_rule.enabled=0` 属 cutover 步骤，不在默认 compose 改 |
| `scripts/realtime-ops.sh` + `scripts/realtime_ops.py` | 新增 | risk-up / risk-status / risk-cancel / risk-replay / risk-reconcile-runs / rule-list / parity / sla-report / outbox-retry / cutover-status（§8.1） |
| `scripts/docker-healthcheck.py` | 修改 | 增加 B1 作业/账本/API 检查（§8.4） |
| `scripts/ci-local.sh` | 确认/修改 | 已纳入 flink/quant 构建；确保 B1 单测会运行 |
| `docs/design/API-DOCUMENT.md`、`docs/INDEX.md`、`docs/requirements/ROADMAP.md`、`docs/design/ARCHITECTURE.md`、`docs/conventions/目录约定.md`、测试报告 | Lead 负责 | 本轮不改；实现/验收后登记与同步 |
| `hakira-ledger-entry`、`hakira-ledger-trade`、`hakira-ledger-task` 的 Java 代码 | **不改** | 事件信封/载荷已满足；旧消费者/批规则通过配置开关停写（cutover） |
| `frontend/` | **不改** | FE-6（Kimi）按本契约另行实现 |

### 1.2 写范围与非范围

- **写范围**：`hakira-ledger-flink`、`hakira-ledger-quant`、`file/phase41_*.sql`、`scripts/`、`docker-compose.yml`（quant 环境变量）、文档（Lead）。
- **不写**：`hakira-ledger-entry` / `trade` / `task` 代码；`journal_entry*` / `trade_*` / `stream_event_record` / `stream_dlq_event` / `audit_finding` / `risk_alert`（只读）；B0 `BigDataController`/`BigDataQueryMapper` 的既有行为（若实现中需确认 `/stream/jobs` 支持多 job_code，仅做只读兼容确认，不改语义）。
- **不改**旧接口：`/audit/findings/**`、`/audit/run`、`/trade/risk/**`、`/quant/bigdata/**`。

### 1.3 不变量（实现时不可违反）

1. B1 只写 7 张新表 + `stream_job_run` + `audit_log`（镜像）；绝不写业务表、canonical 表、旧告警表。
2. 告警/occurrence 的去重与幂等由 MySQL 唯一键裁决（`occurrence_key`、`(dedupe_key, cycle_no)`、`active_key`、`(alert_id, request_id)`）；Flink 窗口状态只做聚合，不承担去重最终裁决。
3. 没有自动改账/冲销/平仓/改单/拒单；没有任何自动关闭告警的路径；不提供删除告警。
4. 状态迁移必须在事务内（`FOR UPDATE` 锁告警行）+ 追加一条 `alert_disposition`；非法迁移返回 1000 且不改数据。
5. HIGH/CRITICAL（以及规则要求 / `OVERRIDDEN`）关闭必须经**另一名**持 `ALERT_CLOSE_REVIEW` 的用户复核；同人复核必须被拒。
6. `RISK_OVERRIDE` 是独立权限；`OVERRIDDEN` 与 HIGH/CRITICAL `SUPPRESS` 必须同时有理由与审计（`override_flag=1` + `audit_log`）。
7. `requestId` 必须幂等（重复请求返回原处置，不重复写 disposition/outbox/audit_log）；`X-User-Name` 缺失拒绝。
8. 窗口事件时间语义：归属用 `occurredAt`；`allowedLateness` 内照常计入；窗口关闭后的事件写 `alert_eval_skip`，不重开窗口；`visible_at`/`created_at` 是 as-of 边界。
9. `alert_rule` 已发布版本不可修改；Flink 启动时与代码常量逐字段比对，不一致必须失败（不静默跑旧版）。
10. 不制造假数据：缺失/未知证据为 `null`；`actualImpact`/`potentialImpact` 未知不写 0；`occurrenceCount` 对 legacy 未知为 `null`；不使用 `occurred_at` 代替 `visible_at` 做 as-of。

---

## 二、数据模型（DDL）

### 2.1 总则

- 迁移文件：`file/phase41_realtime_alert.sql`，`USE hakira_ledger;`，只 `CREATE TABLE IF NOT EXISTS`（不改旧表）与 `INSERT IGNORE` 规则种子；重复执行安全。MySQL 8.0（compose `mysql:8.0`）支持 STORED 生成列与窗口函数。
- 约定：`ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci`；`datetime(3)`；无外键（与现有库一致）；金额用 `decimal`/JSON 内字符串十进制。
- `INSERT IGNORE` 规则种子使重复执行幂等；已发布版本不再被改写（若需新版本 → 新迁移插入新行；旧行 `enabled` 由运维 SQL 置 0）。
- 不建立数据库 VIEW（统一告警视图在 quant 的 SQL/服务层 UNION，避免把旧表结构耦合进 DDL）。

### 2.2 `alert_rule`（规则目录与版本）

```sql
CREATE TABLE IF NOT EXISTS alert_rule (
    rule_code             varchar(64)  NOT NULL COMMENT '规则编码（旧规则同名或新编码）',
    rule_version          varchar(16)  NOT NULL COMMENT '规则版本，1.0 起',
    rule_name             varchar(128) NOT NULL,
    family                varchar(32)  NOT NULL COMMENT 'AUDIT_STREAM/TRADE_FLOW/CASH_RISK/FREQUENCY',
    severity              varchar(16)  NOT NULL COMMENT 'CRITICAL/HIGH/MEDIUM/LOW',
    trigger_type          varchar(16)  NOT NULL COMMENT 'EVENT/OBSERVATION/GRACE_TIMER/WINDOW',
    subject_type          varchar(32)  NOT NULL COMMENT 'JOURNAL_ENTRY/TRADE_FILL/TRADE_ACCOUNT/OPERATOR',
    params_json           json         NOT NULL COMMENT '阈值/操作集/宽限等（见 §3）',
    window_json           json         NULL COMMENT '窗口定义（WINDOW 规则）',
    dedupe_window_minutes int          NOT NULL,
    reopen_policy         varchar(16)  NOT NULL COMMENT 'REOPEN/ACCUMULATE',
    due_minutes           int          NOT NULL,
    close_requires_result tinyint      NOT NULL DEFAULT 1,
    close_requires_second_review tinyint NOT NULL DEFAULT 0,
    legacy_rule_code      varchar(64)  NULL COMMENT '接管的旧规则 code',
    legacy_superseded     tinyint      NOT NULL DEFAULT 0,
    enabled               tinyint      NOT NULL DEFAULT 1,
    effective_from        datetime(3)  NOT NULL,
    created_at            datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (rule_code, rule_version),
    KEY idx_alert_rule_enabled (enabled, rule_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-03 B1 规则目录（版本不可变）';
```

- 读取：Flink 启动时 `SELECT * FROM alert_rule WHERE enabled=1`，对每个 `rule_code` 必须是代码 `RiskRuleCatalog` 支持的版本；比对 `severity/trigger_type/subject_type/params_json/window_json/dedupe_window_minutes/reopen_policy/due_minutes/close_requires_second_review`；不一致/缺失/多出 → 作业启动失败（账本 `error_code=RULE_CATALOG_MISMATCH`）。
- 可选增量（§4.4 of 总体设计）以新 `rule_version` 行或新 rule_code 行加入，`enabled=0` 预置直到验收；P0 种子 `enabled=1`。

### 2.3 `realtime_alert`（实时告警实例）

```sql
CREATE TABLE IF NOT EXISTS realtime_alert (
    alert_id              varchar(40)  NOT NULL COMMENT 'ALT-...',
    dedupe_key            varchar(255) NOT NULL COMMENT 'ruleCode@ruleVersion|subjectType:subjectId',
    rule_code             varchar(64)  NOT NULL,
    rule_version          varchar(16)  NOT NULL,
    origin                varchar(16)  NOT NULL DEFAULT 'LIVE' COMMENT '首个 occurrence 的来源：LIVE / REPLAY（回填；仅展示，不控制可见性）',
    has_live_occurrence   tinyint      NOT NULL DEFAULT 0 COMMENT '是否存在任何 LIVE occurrence（默认列表/摘要可见性依据；永不复位）',
    cycle_no              int          NOT NULL COMMENT '同 dedupe_key 第 N 个告警实例（从 1 起）',
    severity              varchar(16)  NOT NULL,
    status                varchar(20)  NOT NULL DEFAULT 'OPEN' COMMENT 'OPEN/ACKNOWLEDGED/IN_PROGRESS/PENDING_REVIEW/RESOLVED/FALSE_POSITIVE/DUPLICATE/OVERRIDDEN',
    subject_type          varchar(32)  NOT NULL,
    subject_id            varchar(128) NOT NULL,
    account_id            varchar(64)  NULL,
    code                  varchar(16)  NULL,
    order_id              varchar(40)  NULL,
    fill_id               varchar(40)  NULL,
    entry_id              varchar(40)  NULL,
    title                 varchar(256) NOT NULL,
    summary               varchar(1000) NULL,
    expected_json         json         NULL,
    actual_json           json         NULL,
    actual_impact_json    json         NULL COMMENT '实际影响；NULL=未知（不是 0）',
    potential_impact_json json         NULL COMMENT '潜在影响；NULL=未知（不是 0）',
    first_seen_at         datetime(3)  NOT NULL,
    first_event_at        datetime(3)  NULL,
    first_published_at    datetime(3)  NULL COMMENT '首个 occurrence 的 publishedAt（生产者写出时间）',
    first_received_at     datetime(3)  NULL COMMENT '首个 occurrence 的 receivedAt（Kafka record 时间/采集时间）',
    last_seen_at          datetime(3)  NOT NULL,
    last_event_at         datetime(3)  NULL,
    occurrence_count      int          NOT NULL DEFAULT 0,
    reopen_count          int          NOT NULL DEFAULT 0,
    status_changed_at     datetime(3)  NOT NULL,
    owner                 varchar(64)  NULL,
    due_at                datetime(3)  NULL,
    escalated             tinyint      NOT NULL DEFAULT 0,
    escalated_at          datetime(3)  NULL,
    pending_review_by     varchar(64)  NULL,
    pending_review_at     datetime(3)  NULL,
    pending_review_action varchar(24)  NULL COMMENT 'REQUEST_CLOSE/OVERRIDE',
    pending_review_result varchar(20)  NULL COMMENT 'RESOLVED/FALSE_POSITIVE/DUPLICATE/OVERRIDDEN',
    pending_review_reason varchar(500) NULL,
    pending_review_basis  varchar(500) NULL,
    pending_review_duplicate_of varchar(40) NULL,
    pending_review_from_status  varchar(20) NULL,
    reviewer              varchar(64)  NULL,
    reviewed_at           datetime(3)  NULL,
    review_note           varchar(500) NULL,
    close_result          varchar(20)  NULL,
    close_reason          varchar(500) NULL,
    close_basis           varchar(500) NULL,
    closed_by             varchar(64)  NULL,
    closed_at             datetime(3)  NULL,
    suppressed_until      datetime(3)  NULL,
    data_cutoff           datetime(3)  NULL COMMENT '最近评估的数据截止 = detected_at',
    evidence_as_of        datetime(3)  NULL,
    active_key            varchar(255) GENERATED ALWAYS AS (CASE WHEN status IN ('RESOLVED','FALSE_POSITIVE','DUPLICATE','OVERRIDDEN') THEN NULL ELSE dedupe_key END) STORED COMMENT '非终态才有值；唯一约束保证同 dedupe_key 仅一个活跃告警',
    lock_version          int          NOT NULL DEFAULT 0,
    created_at            datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at            datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (alert_id),
    UNIQUE KEY uk_alert_dedupe_cycle (dedupe_key, cycle_no),
    UNIQUE KEY uk_alert_active (active_key),
    KEY idx_alert_status (status, severity, last_seen_at),
    KEY idx_alert_rule (rule_code, rule_version),
    KEY idx_alert_origin (origin, status),
    KEY idx_alert_live (has_live_occurrence, status),
    KEY idx_alert_subject (subject_type, subject_id),
    KEY idx_alert_account (account_id, status),
    KEY idx_alert_owner (owner, status),
    KEY idx_alert_due (status, due_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-03 B1 实时告警实例';
```

- `active_key` 由 MySQL 自动维护：任何人把状态改为终态，`active_key` 变 NULL，唯一约束释放；改回非终态（REOPEN）会受唯一约束保护（同 dedupe_key 只能一个活跃）。
- `origin`：首次 occurrence 的来源（信息/展示，`NEW` 时取 `hit.isReplay ? REPLAY : LIVE`；REOPEN 不改）。**默认可见性（v1.2）：按 `has_live_occurrence=1`（存在任何 LIVE occurrence）过滤**，而不是按 `origin`——REPLAY 建出的告警若后续被 LIVE 命中（ACCUMULATE/REOPEN/抑制期记 occurrence），sink 会把 `has_live_occurrence` 置 1（永不复位），默认列表/摘要即可见；`origin` 仍为 `REPLAY`。`includeReplay=true` 取消该过滤（含纯回填告警）；`origin` 参数仅作附加筛选，不改变可见性。asOf 视图的默认可见性 = `EXISTS(alert_occurrence WHERE alert_id=? AND is_replay=0 AND visible_at ≤ asOf)`。
- `first_published_at` / `first_received_at`：创建告警时取首个 occurrence 的 `published_at` / `received_at`（后续累计不改）。
- `has_live_occurrence` 的维护：`NEW` 时 = `hit.isReplay ? 0 : 1`；此后任何分支（ACCUMULATE_ACTIVE / ACCUMULATE_TERMINAL / REOPEN / SUPPRESSED）只要插入的是 `is_replay=0` 的 occurrence → `UPDATE ... has_live_occurrence=1`（永不复位）。**v1.4 实现 review 定稿：只有成功插入的 is_replay=0 occurrence 才计入；重复键 0 行分支（LIVE 遇到已由 REPLAY 写入的同 occurrence_key）不置 has_live_occurrence、不改状态/不增计数/不发 outbox**；REPLAY occurrence 不改变。
- `first_seen_at` / `last_seen_at` = occurrence 的 `visible_at` 聚合；`last_seen_at` 在 ACCUMULATE/REOPEN 的命中时更新（含抑制期内的 occurrence）。`occurrence_count` = 该 alert 行的 occurrence 数（`alert_occurrence.alert_id` 计数）。
- `due_at` 创建/重开时 `now + due_minutes`；`overdue` 不落库，API 计算（`status 非终态 && now > due_at`）。
- `pending_review_*` 仅在 `PENDING_REVIEW` 时有值；批准/驳回/撤回后清空（历史在 disposition）。`close_*` 仅在终态有值（REOPEN 时清空）。
- `suppressed_until` 取该 dedupeKey 有效抑制的最大 `suppressed_until`（撤销后重算；无有效抑制 → NULL）。
- 写者：`AlertSink`（新建/累计/重开/抑制期累计 + 系统 disposition）+ `AlertDispositionService`（处置状态迁移）；两者都在事务内、`FOR UPDATE` 锁行。无 DELETE。

### 2.4 `alert_occurrence`（命中/幂等）

```sql
CREATE TABLE IF NOT EXISTS alert_occurrence (
    occurrence_id  varchar(48)  NOT NULL COMMENT 'AOC-...',
    alert_id       varchar(40)  NOT NULL,
    rule_code      varchar(64)  NOT NULL,
    rule_version   varchar(16)  NOT NULL,
    dedupe_key     varchar(255) NOT NULL,
    occurrence_key varchar(255) NOT NULL COMMENT '全局唯一幂等键：ruleCode@version|EVT:<eventId>/TIMER:<eventId>/WIN:<subjectId>:<windowStart>',
    event_id       varchar(80)  NULL COMMENT '主触发事件',
    source_event_ids json       NULL COMMENT '全部参与事件 id 数组（上限 200，超出记 sourceEventCount）',
    occurred_at    datetime(3)  NULL COMMENT '触发事件时间（occurredAt）',
    published_at   datetime(3)  NULL COMMENT '触发事件的 publishedAt（生产者写出时间）',
    received_at    datetime(3)  NULL COMMENT '触发事件的 receivedAt（Kafka record 时间，采集）',
    window_start   datetime(3)  NULL,
    window_end     datetime(3)  NULL,
    detected_at    datetime(3)  NOT NULL COMMENT '规则评估（处理）时间',
    visible_at     datetime(3)  NOT NULL COMMENT '首次入库时间（as-of 边界）',
    late_arrival   tinyint      NOT NULL DEFAULT 0,
    is_replay      tinyint      NOT NULL DEFAULT 0,
    observed_json  json         NULL COMMENT '期望值/实际值/观测/窗口（§3.7）',
    data_cutoff    datetime(3)  NULL,
    run_id         varchar(48)  NULL,
    created_at     datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (occurrence_id),
    UNIQUE KEY uk_alert_occ_key (occurrence_key),
    KEY idx_alert_occ_alert (alert_id, visible_at),
    KEY idx_alert_occ_rule (rule_code, rule_version, occurred_at),
    KEY idx_alert_occ_event (event_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-03 B1 告警命中（幂等）';
```

- `occurrence_key` 生成规则见 §3.8。**`occurrence_key` 是本系统唯一的告警侧幂等键**（`alert_occurrence` 唯一键）；`dedupeKey` 只是告警分组/合并维度，不承担幂等。插入用 `INSERT ... ON DUPLICATE KEY UPDATE occurrence_id=occurrence_id`，affectedRows==0 → 已处理过（重放/重投），不做任何状态变更，ledger `duplicate_count++`（禁止裸 `INSERT IGNORE`，见 §4.8.1）。
- `occurred_at`/`window_start`/`window_end` 用事件时间；`published_at`=触发事件的生产者写出时间（可空，旧事件可能没有）；`received_at`=触发事件的 Kafka record 时间（采集）；`detected_at` 是处理时间（仅作评估时刻/`data_cutoff`，**不是 as-of 边界**）；**`visible_at` 是唯一 as-of 边界**（入库时间）。`data_cutoff = detected_at`。
- 窗口 occurrence 的 `published_at`/`received_at` 取触发阈值那一条事件的对应值；参与窗口的全部事件的 `publishedAt`/`receivedAt` 在证据 `sourceEvents[]` 中按事件列出（见 §7）。
- `alert_id` 在插入前由 `AlertSink` 依 §4.8 规则决定（活跃告警 / REOPEN 的同一告警 / 新 cycle alert）。

### 2.5 `alert_disposition`（处置与生命周期记录，append-only）

```sql
CREATE TABLE IF NOT EXISTS alert_disposition (
    seq             bigint       NOT NULL AUTO_INCREMENT COMMENT '全局单调自增序号：as-of 回放与并列时间的 tie-break',
    disposition_id  varchar(48)  NOT NULL COMMENT 'ADP-...',
    alert_id        varchar(40)  NOT NULL,
    alert_type      varchar(24)  NOT NULL DEFAULT 'REALTIME_ALERT',
    action          varchar(32)  NOT NULL COMMENT '动作枚举：用户动作见 §5.1；系统 CREATED/REOPENED；REVIEW_CLOSE 的 result 为 APPROVE/REJECT',
    from_status     varchar(20)  NULL,
    to_status       varchar(20)  NULL,
    result          varchar(32)  NULL COMMENT 'APPROVE/REJECT/closeResult 等',
    reason          varchar(500) NULL,
    basis           varchar(500) NULL,
    note            varchar(1000) NULL,
    operator        varchar(64)  NOT NULL COMMENT 'X-User-Name；系统动作=system',
    operator_roles  varchar(255) NULL,
    request_id      varchar(64)  NULL COMMENT '客户端幂等键；系统动作 NULL',
    to_owner        varchar(64)  NULL COMMENT 'CLAIM/ASSIGN 后的负责人',
    override_flag   tinyint      NOT NULL DEFAULT 0,
    suppression_id  varchar(48)  NULL,
    duplicate_of_alert_id varchar(40) NULL,
    due_at          datetime(3)  NULL COMMENT '动作时告警的 due_at 快照',
    state_after_json json        NULL COMMENT '动作后的状态快照（status/owner/dueAt/escalated/escalatedAt/reopenCount/pendingReview/closed/suppressedUntil）；as-of 回放取最新一条',
    created_at      datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (disposition_id),
    UNIQUE KEY uk_alert_disp_seq (seq),
    UNIQUE KEY uk_alert_disp_request (alert_id, request_id),
    KEY idx_alert_disp_alert_seq (alert_id, seq),
    KEY idx_alert_disp_action (action, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-03 B1 告警处置/生命周期记录（只追加）';
```

- `(alert_id, request_id)` 唯一：同请求重放返回原处置（`idempotent=true`）；`request_id` 为 NULL 的系统行不受唯一约束限制（MySQL 允许多个 NULL）。
- **每条 disposition（包括 COMMENT/CLAIM/ASSIGN/ESCALATE/SUPPRESS 等非状态动作）都必须写 `to_status`=动作后的有效状态**（不变时写当前状态），并写 `state_after_json` = 动作后的**权威状态快照** `{status, owner, dueAt, escalated, escalatedAt, reopenCount, pendingReview, closed, suppressedUntil}`。`seq` 自增，作为 `created_at` 并列时的确定性 tie-break；`to_owner` 仅保留为展示/兼容字段（NULL 不能表达「清空」语义，清空由 `state_after_json.owner=null` 表达，例如 REOPEN 清空 owner/escalated/closed）。
- **as-of 回放**：取 `alert_id` 且 `created_at ≤ asOf` 的 disposition 中 `ORDER BY seq DESC LIMIT 1`，用其 `state_after_json` 作为 asOf 时的告警状态（无任何 disposition → 仅当 alert.created_at ≤ asOf 视为 OPEN）。不再用「最后一条非空 to_owner」之类推断重置；`occurrenceCount`/`lastSeenAt` 仍由 `alert_occurrence.visible_at ≤ asOf` 聚合。
- **as-of 确定性前提（v1.2）**：同一告警的所有 disposition 写入都在事务内先对告警行 `SELECT ... FOR UPDATE`，天然串行；因此自增 `seq` 的顺序 = 提交顺序，`created_at ≤ asOf` 中「最大 seq」是唯一确定的。若将来出现不锁告警行的写入路径，必须重新评审此前提。
- **`seq` 取回（v1.2）**：`seq` 由 MySQL AUTO_INCREMENT 生成；插入用 JDBC `Statement.RETURN_GENERATED_KEYS` + `GeneratedKeyHolder`（或同连接 `SELECT LAST_INSERT_ID()`）取回，不得应用层自算/预测；disposition 响应可携带 seq。
- 仅 `AlertDispositionService` 与 `AlertSink`（系统行）插入（普通 INSERT；不用 INSERT IGNORE，见 §4.8.1）；无更新/删除接口。

### 2.6 `alert_suppression`（抑制窗口）

```sql
CREATE TABLE IF NOT EXISTS alert_suppression (
    suppression_id varchar(48)  NOT NULL COMMENT 'ASP-...',
    dedupe_key     varchar(255) NOT NULL,
    alert_id       varchar(40)  NULL COMMENT '发起抑制时的告警',
    rule_code      varchar(64)  NOT NULL,
    subject_type   varchar(32)  NOT NULL,
    subject_id     varchar(128) NOT NULL,
    suppressed_from  datetime(3) NOT NULL,
    suppressed_until datetime(3) NOT NULL,
    reason         varchar(500) NOT NULL,
    operator       varchar(64)  NOT NULL,
    created_at     datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    revoked_at     datetime(3)  NULL,
    revoked_by     varchar(64)  NULL,
    revoke_reason  varchar(500) NULL,
    PRIMARY KEY (suppression_id),
    KEY idx_alert_supp_dedupe (dedupe_key, suppressed_until),
    KEY idx_alert_supp_alert (alert_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-03 B1 告警抑制窗口';
```

- 生效条件：`suppressed_until > NOW(3)` 且 `revoked_at IS NULL`；同 dedupeKey 多条有效抑制取最大 `suppressed_until`（`realtime_alert.suppressed_until` 同步）。
- 期限：`now < suppressed_until ≤ now + 72h`；`suppressed_from = now`。

### 2.7 `alert_eval_skip`（未评估/超窗迟到记录）

```sql
CREATE TABLE IF NOT EXISTS alert_eval_skip (
    skip_id        bigint       NOT NULL AUTO_INCREMENT,
    rule_code      varchar(64)  NOT NULL,
    rule_version   varchar(16)  NOT NULL,
    event_id       varchar(80)  NULL,
    event_type     varchar(64)  NULL,
    reason_code    varchar(48)  NOT NULL COMMENT 'LATE_AFTER_WINDOW_CLOSED/EVENT_FIELD_MISSING/LOOKUP_FAILED/LOOKUP_NOT_VISIBLE',
    detail         varchar(500) NULL,
    occurred_at    datetime(3)  NULL,
    window_start   datetime(3)  NULL,
    window_end     datetime(3)  NULL,
    detected_at    datetime(3)  NOT NULL,
    run_id         varchar(48)  NULL,
    is_replay      tinyint      NOT NULL DEFAULT 0,
    created_at     datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (skip_id),
    UNIQUE KEY uk_alert_eval_skip (rule_code, rule_version, event_id, reason_code),
    KEY idx_alert_skip_rule (rule_code, detected_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-03 B1 未评估/迟到跳过记录（可查，不静默）';
```

- 写入用 `INSERT ... ON DUPLICATE KEY UPDATE skip_id=skip_id`（affectedRows==0 视为重复；只吸收 duplicate-key，其它错误抛出，§4.8.1）；重放同事件同原因不重复。`reason_code` 语义：`LATE_AFTER_WINDOW_CLOSED`（窗口已关闭）、`EVENT_FIELD_MISSING`（必填字段缺失，detail 列字段名）、`LOOKUP_FAILED`（观测查询异常/账户不存在等，detail 列错误或未找到）、`LOOKUP_NOT_VISIBLE`（`AUDIT.TRADE_BOOKED` 的提交可见性 gate 重试耗尽仍看不到 `journal_entry`，§4.7.1；不产生 Hit）。

### 2.8 `alert_event_outbox` 与 `alert-events` 事件

```sql
CREATE TABLE IF NOT EXISTS alert_event_outbox (
    event_id    varchar(96)  NOT NULL COMMENT '幂等事件 id：AEV:<alertId>:OCC:<occurrenceId> / AEV:<alertId>:DISP:<dispositionId>',
    alert_id    varchar(40)  NOT NULL,
    event_type  varchar(32)  NOT NULL COMMENT 'ALERT.RAISED/UPDATED/ACKED/DISPOSITIONED/CLOSED',
    dedupe_key  varchar(255) NOT NULL,
    payload     json         NOT NULL,
    status      varchar(16)  NOT NULL DEFAULT 'NEW' COMMENT 'NEW/SENT/FAILED',
    retry_count int          NOT NULL DEFAULT 0,
    last_error  varchar(500) NULL,
    created_at  datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at  datetime(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    sent_at     datetime(3)  NULL,
    PRIMARY KEY (event_id),
    KEY idx_alert_outbox_status (status, created_at),
    KEY idx_alert_outbox_alert (alert_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-03 B1 告警生命周期事件 outbox';
```

- 信封遵循 B0 事件契约 v1.0：`eventId/type/source/occurredAt/publishedAt/schemaVersion/subject/correlationId/data`。`source`：Flink 写的为 `flink-risk-review`，quant 写的为 `quant-service`；`schemaVersion=1.0`；`subject=subjectType:subjectId`；`correlationId=alertId`。
- `data`：`{alertType:"REALTIME_ALERT", alertId, dedupeKey, severity, status, subject, ruleCode, ruleVersion, occurrenceCount}`（字段名沿用 B0 `alert-events` 预留契约：alertType/alertId/dedupeKey/severity/status/subject/ruleCode/ruleVersion）。
- 事件类型映射：新告警 → `ALERT.RAISED`；活跃告警累计（无有效抑制时）/ 重开 → `ALERT.UPDATED`（抑制期命中不发，见 §4.9）；`ACKNOWLEDGE` → `ALERT.ACKED`；其它用户处置（含复核/抑制/撤销）→ `ALERT.DISPOSITIONED`；进入终态（含批准/直接关闭/覆盖）→ `ALERT.CLOSED`。抑制期累计与终态 ACCUMULATE 不发 outbox（无新卡/无状态变化）。
- eventId：`AEV:<alertId>:OCC:<occurrenceId>`（由 occurrence 产生的事件）或 `AEV:<alertId>:DISP:<dispositionId>`（由处置产生的事件）；写 outbox 用 `INSERT ... ON DUPLICATE KEY UPDATE event_id=event_id`（只吸收 duplicate-key，§4.8.1），重放不重复。
- `AlertEventRelay`：`SELECT ... WHERE status='NEW' ORDER BY created_at,event_id LIMIT 50` → `kafkaTemplate.send(topic, dedupeKey, payload).get(5s)` → `markSent`（status=SENT, sent_at）；失败 `retry_count++`，≥3 置 FAILED + last_error（同 `TradeEventOutboxRelay` 模式）；`outbox-retry` 可人工重置。
- 本阶段**不消费** `alert-events`。

### 2.9 RBAC 迁移 `file/phase41_realtime_alert_rbac.sql`（hakira_auth，手工执行）

```sql
USE hakira_auth;

INSERT INTO sys_permission (perm_code, perm_name, perm_type, parent_code, sort, status) VALUES
 ('ALERT_VIEW',          '实时风险与交易复核查看', 'BUTTON', NULL, 9,  1),
 ('ALERT_DISPOSE',       '实时告警处置',             'BUTTON', NULL, 10, 1),
 ('ALERT_CLOSE_REVIEW',  '高等级告警关闭复核',       'BUTTON', NULL, 11, 1),
 ('RISK_OVERRIDE',       '覆盖风控（独立权限）',     'BUTTON', NULL, 12, 1)
ON DUPLICATE KEY UPDATE perm_name=VALUES(perm_name), perm_type=VALUES(perm_type), status=1;

-- ADMIN：全部四个
INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r JOIN sys_permission p
  ON p.perm_code IN ('ALERT_VIEW','ALERT_DISPOSE','ALERT_CLOSE_REVIEW','RISK_OVERRIDE')
WHERE r.role_code = 'ADMIN';

-- AUDITOR：查看 + 处置 + 复核（不含覆盖风控）
INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r JOIN sys_permission p
  ON p.perm_code IN ('ALERT_VIEW','ALERT_DISPOSE','ALERT_CLOSE_REVIEW')
WHERE r.role_code = 'AUDITOR';

-- TRADER：只读查看
INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r JOIN sys_permission p
  ON p.perm_code = 'ALERT_VIEW'
WHERE r.role_code = 'TRADER';
```

- 执行方式（与 PHASE2-14/18 同口径，不入 db-init）：`docker exec -i hakira_ledger_mysql mysql -uroot -proot < file/phase41_realtime_alert_rbac.sql`；执行后用户需重新登录才能刷新角色权限（Token 中 roles 刷新时机同现网）。
- 是否给 VIEWER 或其他角色授权，由管理员/用户决定；本文件仅默认种子。

### 2.10 `alert_rule` v1.0 种子（12 条，`INSERT IGNORE`）

```sql
INSERT IGNORE INTO alert_rule (rule_code, rule_version, rule_name, family, severity, trigger_type, subject_type,
    params_json, window_json, dedupe_window_minutes, reopen_policy, due_minutes,
    close_requires_result, close_requires_second_review, legacy_rule_code, legacy_superseded, enabled, effective_from) VALUES
('STREAM-001', '1.0', '高危操作实时审计', 'AUDIT_STREAM', 'HIGH', 'EVENT', 'JOURNAL_ENTRY',
 '{"operations":["REVERSE_ENTRY","VOID_ENTRY","APPROVAL_CALLBACK"]}', NULL, 60, 'REOPEN', 240, 1, 1, 'STREAM-001', 0, 1, '2026-12-26 00:00:00.000'),
('STREAM-002', '1.0', '非工作时间高危操作', 'AUDIT_STREAM', 'HIGH', 'EVENT', 'JOURNAL_ENTRY',
 '{"operations":["REVERSE_ENTRY","VOID_ENTRY","APPROVAL_CALLBACK"],"workStartHour":6,"workEndHour":22}', NULL, 60, 'REOPEN', 240, 1, 1, 'STREAM-002', 0, 1, '2026-12-26 00:00:00.000'),
('BIG_AMOUNT', '1.0', '大额成交', 'TRADE_FLOW', 'MEDIUM', 'EVENT', 'TRADE_FILL',
 '{"amountGte":"1000000"}', NULL, 60, 'ACCUMULATE', 1440, 1, 0, 'BIG_AMOUNT', 0, 1, '2026-12-26 00:00:00.000'),
('FILL_WITHOUT_VOUCHER', '1.0', '成交无凭证', 'TRADE_FLOW', 'HIGH', 'GRACE_TIMER', 'TRADE_FILL',
 '{"graceMs":120000}', NULL, 60, 'REOPEN', 240, 1, 1, 'FILL_WITHOUT_VOUCHER', 0, 1, '2026-12-26 00:00:00.000'),
('NEGATIVE_CASH', '1.0', '账户现金为负', 'CASH_RISK', 'CRITICAL', 'OBSERVATION', 'TRADE_ACCOUNT',
 '{"cashBelow":"0"}', NULL, 60, 'REOPEN', 30, 1, 1, 'NEGATIVE_CASH', 0, 1, '2026-12-26 00:00:00.000'),
('ORDER_FILL_CHAIN_INVALID', '1.0', '委托-成交链路不一致', 'TRADE_FLOW', 'HIGH', 'OBSERVATION', 'TRADE_FILL',
 '{"amountTolerance":"0.01"}', NULL, 60, 'REOPEN', 240, 1, 1, NULL, 0, 1, '2026-12-26 00:00:00.000'),
('VOUCHER_BOOKING_MISMATCH', '1.0', '凭证金额与成交不一致', 'TRADE_FLOW', 'HIGH', 'OBSERVATION', 'JOURNAL_ENTRY',
 '{"amountTolerance":"0.01","visibilityGraceMs":3000,"visibilityRetryDelaysMs":[2000,5000,10000]}', NULL, 60, 'REOPEN', 240, 1, 1, NULL, 0, 1, '2026-12-26 00:00:00.000'),
('DUPLICATE_FILL_EVENT', '1.0', '同一成交重复事件', 'TRADE_FLOW', 'HIGH', 'WINDOW', 'TRADE_FILL',
 '{"threshold":2}', '{"kind":"TUMBLING","window":"1d","by":"tradeDate","latenessMs":300000}', 1440, 'REOPEN', 240, 1, 1, NULL, 0, 1, '2026-12-26 00:00:00.000'),
('MULTI_REVERSAL_5M', '1.0', '短期多次冲销', 'FREQUENCY', 'HIGH', 'WINDOW', 'JOURNAL_ENTRY',
 '{"threshold":2,"operations":["REVERSE_ENTRY"]}', '{"kind":"TUMBLING","window":"5m","latenessMs":60000}', 60, 'REOPEN', 240, 1, 1, NULL, 0, 1, '2026-12-26 00:00:00.000'),
('HIGH_RISK_OPS_5M', '1.0', '高危操作频次异常', 'FREQUENCY', 'HIGH', 'WINDOW', 'OPERATOR',
 '{"threshold":5,"operations":["REVERSE_ENTRY","VOID_ENTRY","APPROVAL_CALLBACK"]}', '{"kind":"TUMBLING","window":"5m","latenessMs":60000}', 60, 'REOPEN', 240, 1, 1, NULL, 0, 1, '2026-12-26 00:00:00.000'),
('TRADE_BURST_1M', '1.0', '成交频次异常', 'FREQUENCY', 'MEDIUM', 'WINDOW', 'TRADE_ACCOUNT',
 '{"threshold":10}', '{"kind":"TUMBLING","window":"1m","latenessMs":60000}', 60, 'ACCUMULATE', 1440, 1, 0, NULL, 0, 1, '2026-12-26 00:00:00.000'),
('ACCOUNT_DAILY_AMOUNT', '1.0', '账户日累计成交额超限', 'FREQUENCY', 'MEDIUM', 'WINDOW', 'TRADE_ACCOUNT',
 '{"amountGte":"5000000"}', '{"kind":"TUMBLING","window":"1d","by":"tradeDate","latenessMs":300000}', 1440, 'ACCUMULATE', 1440, 1, 0, NULL, 0, 1, '2026-12-26 00:00:00.000');
```

- `params_json` 用十进制字符串避免 JSON 浮点误差；实现里 `new BigDecimal(str)`。
- `window_json.by=tradeDate` 的日窗口按 B0 `NormalizedEvent.tradeDate` 分桶；未标注的 1m/5m 窗口按事件时间 epoch 取整。
- 种子的 `enabled=1` 表示 12 条首版规则启用；可选增量（总体设计 §4.4）在单独迁移中 `enabled=0` 或作为新版本加入并经评审后启用。
- **`legacy_superseded` 种子全部为 0（不预置 1）**：只有 cutover 真正停掉旧生产方之后，才在 §8.5 的 cutover 步骤里把已接管规则（STREAM-001/002、BIG_AMOUNT、FILL_WITHOUT_VOUCHER、NEGATIVE_CASH）的 `legacy_superseded` 置 1；未 cutover 时旧 OPEN finding 仍在默认统一视图中可见。回滚时置回 0。`legacy_rule_code` 仍预置为对应旧 rule_code（仅用于映射/判断，不控制可见性）。

### 2.11 迁移执行与回退

- `scripts/db-init.sh`：在 `run_sql phase40_data_stream_platform.sql` 之后追加 `run_sql phase41_realtime_alert.sql`（该脚本会把 `hakira_ledger` 替换为 `$SCHEMA`，所以 `USE hakira_ledger;` 与之兼容）。重复执行幂等。
- RBAC：`hakira_auth` 手工执行（不并入 db-init）；已存在的权限/映射 `INSERT IGNORE` 幂等。
- 回退：停 B1 作业 / 停 quant relay → 可保留新表数据（不删证据）；如需重来，先备份再 `DROP TABLE` 新表（仅在确认无告警数据需要保留时，需人工）；旧表完全不受影响。不提供自动回退迁移脚本。

---
## 三、规则详细定义（v1.0）

### 3.1 公共解析与字段校验

- 输入：`NormalizedEvent`（B0 `EventEnvelopeNormalizer` 产物；字段含 `eventId/eventType/source/schemaVersion/eventIdOrigin/topic/partitionNo/kafkaOffset/occurredAtEpochMs/occurredAt/receivedAt/publishedAt/tradeDate/lateArrival/subject/correlationId/rawPayloadHash/rawPayload/dataJson`）。B1 用 Jackson 将 `dataJson` 解析为 `JsonNode`/Map（一次解析，供各规则共享）。
- **不重复写 DLQ**：B0 ingest 已把非法信封写 `stream_dlq_event`；B1 解析失败仅计数（`metrics.invalidCount` / ledger `dlq_count`），不抛出、不阻断作业。
- 规则相关必填字段（缺失 → `alert_eval_skip` `reason_code=EVENT_FIELD_MISSING`，detail 列出缺的字段名；该事件不参与依赖字段的规则，其它规则如可判定照常）：

| 事件 | 必填字段（`data.*`；`eventType` 等信封字段由 normalizer 保证） |
|---|---|
| `ORDER_FILLED` | `fillId`、`orderId`、`accountId`、`code`、`side`、`price`、`qty`、`amount`、`tradeDate` |
| `AUDIT.<operation>` | `operation`（缺失时用 eventType 去掉 `AUDIT.` 前缀回退）、`entityType`、`entityId`、`operator`（缺失按 `system`，与旧消费者一致） |

- `tradeDate`：用 `NormalizedEvent.tradeDate`（B0 规范化：`data.tradeDate` 否则 occurredAt 的上海日期）；ORDER_FILLED 必须有合法 `tradeDate`。
- `operation`：`data.operation` 优先，否则 `eventType` 去 `AUDIT.` 前缀。高危集合 `{REVERSE_ENTRY, VOID_ENTRY, APPROVAL_CALLBACK}`（与旧 `AuditStreamConsumer` 一致）。
- 数值解析用 `BigDecimal`（字符串）；`price/qty/amount` 非法 → `EVENT_FIELD_MISSING`（detail=parsing）。
- `lateArrival` =（处理时 `occurredAtEpochMs < 当前水印`）；与 B0 canonical 的 `late_arrival` 无关，B1 在 occurrence 上记自己的值。

### 3.2 事件型规则（EVENT）

#### 3.2.1 `STREAM-001` 高危操作实时审计

- 触发：`eventType` 以 `AUDIT.` 开头且 `operation ∈ {REVERSE_ENTRY, VOID_ENTRY, APPROVAL_CALLBACK}`。
- 主体：`subjectType = data.entityType`（通常 `JOURNAL_ENTRY`）、`subjectId = data.entityId`；`accountId=null`、`code=null`、`orderId=null`、`fillId=null`、`entryId = entityType==JOURNAL_ENTRY ? entityId : null`。
- `dedupeKey=STREAM-001@1.0|{subjectType}:{entityId}`；`occurrenceKey=STREAM-001@1.0|EVT:{eventId}`。
- 级别 HIGH；`expected={"operation":["REVERSE_ENTRY","VOID_ENTRY","APPROVAL_CALLBACK"]}`，`actual={"operation":"…","operator":"…","entityType":"…","entityId":"…","detail":"…"}`。
- `title=高危操作：{operation}`（≤256 截断）；`summary=操作人={operator}，对象={entityType}:{entityId}，详情={detail}`（≤1000 截断）。
- 影响：`actualImpact=null`、`potentialImpact=null`（未知，不写 0；证据含凭证/分录供人工判读）。

```text
onAuditEvent(e):
  op = operation(e)
  if op in HIGH_RISK_OPS and entityId 非空:
     emit hit(rule=STREAM-001, subject=entityType+:+entityId, eventId=e.eventId, observed={expected,actual})
```

#### 3.2.2 `STREAM-002` 非工作时间高危操作

- 条件：同 STREAM-001 的 `operation` 集合 **且** `occurredAt` 转 `Asia/Shanghai` 后小时 `< 6` 或 `≥ 22`（`[06:00, 22:00)` 为工作时间）。
- 与旧 `AuditStreamConsumer` 的差异（有意修正）：旧 `parseHour` 用 OffsetDateTime 的 getHour 并对解析失败回退 `now()`；B1 用 B0 规范化后的 occurredAt 明确转上海时区，解析失败事件已在 B0 进 DLQ（不评估）；不依赖运行机器时区。
- `dedupeKey=STREAM-002@1.0|{entityType}:{entityId}`、occurrenceKey 同上形式；级别 HIGH；`expected={"workStartHour":6,"workEndHour":22}`、`actual={"hourSh":23,"occurredAt":"…"}`。

#### 3.2.3 `BIG_AMOUNT` 大额成交

- 触发：`eventType=ORDER_FILLED` 且 `new BigDecimal(data.amount).compareTo(new BigDecimal("1000000")) >= 0`。
- 主体 `TRADE_FILL:{fillId}`；`accountId=data.accountId`、`code=data.code`、`orderId=data.orderId`、`fillId=data.fillId`。
- `dedupeKey=BIG_AMOUNT@1.0|TRADE_FILL:{fillId}`；`occurrenceKey=BIG_AMOUNT@1.0|EVT:{eventId}`。
- `expected={"threshold":"1000000","comparator":">="}`、`actual={"amount":"{amount}","code":"…","side":"…"}`（**唯一契约**：threshold/comparator；所有示例/列表/详情一致，不再使用 `amountLt`）。
- 影响：`actualImpact={"type":"EXPOSURE","amount":"{amount}","currency":"CNY","description":"单笔成交金额（已发生）"}`；`potentialImpact=null`。
- 与旧批 SQL 1:1：`trade_fill.amount >= 1000000` ~ 事件 `data.amount`（写入 `trade_fill.amount` 的同源值）。

### 3.3 观测型规则（OBSERVATION）

公共约定：每次评估在 Flink 的 JDBC 连接上做只读查询（PreparedStatement，超时 3s）；结果写 `observed_json.lookups[]`（含 `observedAt`，取 `detected_at`）；查询异常 → `alert_eval_skip` `LOOKUP_FAILED`（detail=异常类/消息截断）；查询结果为空按规则判定（例如 NEGATIVE_CASH 的账户不存在 → `LOOKUP_FAILED` detail=`ACCOUNT_NOT_FOUND`）。

#### 3.3.1 `NEGATIVE_CASH` 账户现金为负

- 触发：`eventType=ORDER_FILLED`，`accountId=data.accountId`（当前代码中 `trade_account.cash_total` 唯一业务写路径是 `TradeBookingService.book`（`tradeMapper.updateAccount`），`ACCOUNT_OPENED` 要求 `initialCash>0`；不订阅 ACCOUNT_OPENED）。
- 观测：`SELECT cash_total, cash_available, update_time FROM trade_account WHERE account_id=?`（在事件 relay 之后读取，事务已提交）。
- 条件：`cash_total < 0`（`Decimal` 比较；`null` 视为未找到 → `LOOKUP_FAILED`）。
- `expected={"cashBelow":"0"}`、`actual={"cashTotal":"{cash_total}","cashAvailable":"{...}"}`。
- 影响：`actualImpact={"type":"CASH_DEFICIT","amount":"{abs(cash_total)}","currency":"CNY","description":"账户现金为负的缺口（绝对值）"}`；`potentialImpact=null`。
- 主体 `TRADE_ACCOUNT:{accountId}`；`occurrenceKey=NEGATIVE_CASH@1.0|EVT:{eventId}`；`dedupeKey=NEGATIVE_CASH@1.0|TRADE_ACCOUNT:{accountId}`；级别 CRITICAL。
- 与旧批 SQL 1:1（谓词 `cash_total < 0`）；差别：批每 5 分钟扫所有账户（含无事件的账户），流只在 ORDER_FILLED 后观测。其它路径改现金（如人工 SQL）不会触发流告警 → 由 PHASE3-05 全量审计兜底。

```text
onOrderFilled(e):
  row = query("SELECT cash_total, cash_available, update_time FROM trade_account WHERE account_id=?", e.accountId)
  if row == null: emit skip(NEGATIVE_CASH, LOOKUP_FAILED, "ACCOUNT_NOT_FOUND"); return
  lookups = [{table:"trade_account", key:e.accountId, observedAt:now, values:{cashTotal, cashAvailable, updateTime}}]
  if row.cash_total < 0: emit hit(NEGATIVE_CASH, subject=TRADE_ACCOUNT:e.accountId, actual={cashTotal}, lookups)
```

#### 3.3.2 `ORDER_FILL_CHAIN_INVALID` 委托-成交链路不一致

- 触发：`eventType=ORDER_FILLED`；观测 `SELECT order_id, account_id, code, side, order_type, price, qty, filled_qty, status, reject_reason, trade_date FROM trade_order WHERE order_id=?`。
- 判定（按序收集，全部命中的原因都放进 `observed_json.reasonCodes`；`reasonCode`=第一个）：

| 顺序 | reasonCode | 条件 |
|---|---|---|
| 1 | `ORDER_NOT_FOUND` | `trade_order` 无该 orderId |
| 2 | `ACCOUNT_MISMATCH` | `order.account_id != data.accountId` |
| 3 | `CODE_MISMATCH` | `order.code != data.code` |
| 4 | `SIDE_MISMATCH` | `order.side != data.side` |
| 5 | `ORDER_STATUS_INVALID` | `order.status ∈ {REJECTED, CANCELLED}` |
| 6 | `FILL_QTY_EXCEEDS_ORDER` | `data.qty > order.qty` |
| 7 | `OVERFILL` | `order.filled_qty > order.qty` |
| 8 | `LIMIT_PRICE_BREACH` | `order.order_type == LIMIT` 且（BUY 且 `data.price > order.price`）或（SELL 且 `data.price < order.price`） |
| 9 | `AMOUNT_MISMATCH` | `abs(data.amount − data.price × data.qty) > 0.01` |

- 任一命中 → 一个 Hit（不是一个原因一个告警）：`subject=TRADE_FILL:{fillId}`、`occurrenceKey=ORDER_FILL_CHAIN_INVALID@1.0|EVT:{eventId}`、`dedupeKey=ORDER_FILL_CHAIN_INVALID@1.0|TRADE_FILL:{fillId}`、级别 HIGH。
- `expected`：`{"orderType":"LIMIT","orderPrice":"…","orderQty":n,"orderStatus":"…"}`（依据订单行；订单不存在时 `null`）；`actual`：`{"accountId":"…","code":"…","side":"…","price":"…","qty":n,"amount":"…","orderFilledQty":n,"reasonCodes":[…]}`。
- 影响：`actualImpact = {"type":"EXPOSURE","amount":"{data.amount}","currency":"CNY","description":"成交金额（已发生）"}`；`potentialImpact=null`。
- 证据：`observed_json.lookups[]` 保存 `trade_order` 快照（含 observedAt）。
- 若 `trade_order` 不存在，仍产出一个 Hit（`ORDER_NOT_FOUND`）；若查询异常 → `LOOKUP_FAILED` skip（不误报）。

#### 3.3.3 `VOUCHER_BOOKING_MISMATCH` 凭证金额与成交不一致（**B1-MUST**；v1.2 加提交可见性保护）

- 触发：`eventType=AUDIT.TRADE_BOOKED`（`data.entityId`=entryId）。**先经提交可见性门 §4.7.1（不得在事件到达时立即读库判 VOUCHER_NOT_FOUND）**：`TradeEventBookingService.book()` 在 `transactionTemplate` 内调 `auditService.record` → `AuditEventPublisher` 立即发 Kafka，事务要等 lambda 返回后才提交，收到事件时 `journal_entry/journal_entry_line/trade_voucher_link` 可能尚不可见。`CommitVisibilityGate` 做 processing-time grace（默认 3000ms）+ 有界重试（`visibilityRetryDelaysMs` 默认 `[2000,5000,10000]`）：确认 `journal_entry(entry_id)` 已提交可见后才执行本规则评估；重试耗尽仍不可见 → **不产生 Hit**，写 `alert_eval_skip(reason_code=LOOKUP_NOT_VISIBLE)`；查询异常 → `LOOKUP_FAILED` skip。参数来自 `params_json.visibilityGraceMs` / `visibilityRetryDelaysMs`（v1.2 种子已含；仍为 rule_version 1.0，未实现前同版本修订）。
- 评估时观测（提交可见后）：`journal_entry`（by entry_id：entry_date, voucher_no, total_debit, total_credit, status）、`journal_entry_line`（按 entry_id+entry_date 汇总借方/贷方）、`trade_voucher_link`（by entry_id）→ fill_id、`trade_fill`（fill_id：side、amount、cost_basis、commission、stamp_duty、transfer_fee）。
- 检查（收集全部命中，`observed_json.reasonCodes[]`；`reasonCode`=第一个）：

| 顺序 | reasonCode | 条件 |
|---|---|---|
| 1 | `NOT_BALANCED` | `total_debit != total_credit` |
| 2 | `LINE_SUM_MISMATCH` | `abs(total_debit − SUM(line.debit_amount)) > 0.01` 或 `abs(total_credit − SUM(line.credit_amount)) > 0.01` |
| 3 | `AMOUNT_MISMATCH` | 能取到 link→fill 时：`fees=commission+stampDuty+transferFee`；BUY：`abs(total_debit − (amount+fees)) > 0.01`；SELL：`abs(total_debit − max(amount, costBasis)) > 0.01`（现行 `TradeEventBookingService.book` 口径；`amountTolerance=0.01`）。取不到 link/fill 则跳过此子检查（由 FILL_WITHOUT_VOUCHER / VOUCHER_WITHOUT_FILL 负责，不误报） |

- **无 `VOUCHER_NOT_FOUND` Hit**：`journal_entry` 重试后仍不可见一律 `alert_eval_skip`（`LOOKUP_NOT_VISIBLE`），不算违规、不误报；「VOUCHER_NOT_FOUND」只作为 gate 内部/日志的缺失状态描述，不是规则 reasonCode。提交后重试（gate 第 N 次查询发现 `journal_entry`）→ 正常评估并可命中（不是 REPLAY 专属路径）。
- 任一命中 → Hit：`subject=JOURNAL_ENTRY:{entryId}`、`occurrenceKey=VOUCHER_BOOKING_MISMATCH@1.0|EVT:{eventId}`、`dedupeKey=VOUCHER_BOOKING_MISMATCH@1.0|JOURNAL_ENTRY:{entryId}`、级别 HIGH；`entryId` 写入告警定位，`accountId`/`code` 能由 fill 关联得到则填。
- `expected={"balanced":true,"lineSumMatchesTotal":true,"matchBookingFormula":true}`；`actual={"totalDebit":"…","totalCredit":"…","lineDebitSum":"…","lineCreditSum":"…","reasonCodes":[…],"fillId":"…"}`。
- 影响：`actualImpact={"type":"EXPOSURE","amount":"{total_debit}","currency":"CNY","description":"凭证合计金额（凭证-账簿不一致）"}`；`potentialImpact=null`。
- 证据：observed lookups 保存 journal_entry 头、line 汇总、link、fill 快照；分录明细由证据接口按 entryId 取。
- 补齐「订单→成交（ORDER_FILL_CHAIN_INVALID）→凭证（FILL_WITHOUT_VOUCHER）→账簿（VOUCHER_BOOKING_MISMATCH）」链路的凭证↔账簿环节；`CROSS_PERIOD` / `DUPLICATE_VOUCHER` 等其余仍为 B1-MAY（同样受 §4.7.1 gate 保护）。

### 3.4 宽限计时规则（GRACE_TIMER）

#### 3.4.1 `FILL_WITHOUT_VOUCHER` 成交无凭证

- 触发：`eventType=ORDER_FILLED`；宽限 `graceMs=120000`（来自 `params_json`）。
- 状态/计时（keyed by `fillId`）：MapState `eventId → PendingFill{fillId, occurredAtEpoch, tradeDate, accountId, code, side, amount, fees, deadlineMs}`；每个 eventId 注册 **处理时间** 定时器 `deadline = now + 120000`（`ctx.timerService().registerProcessingTimeTimer(deadline)`）；同一 fillId 有多种 eventId 的 ORDER_FILLED 时各自占一个 entry、各自到期评估（定时器不携带 payload，到期时扫描 deadline ≤ ts 的 entry，见 §4.6）。
- 到点：`SELECT fill_id, entry_id, voucher_no, create_time FROM trade_voucher_link WHERE fill_id=?`；并查询 `event_consume_log`（by eventId 优先、否则 biz_key=fillId）用于证据。
  - 找到 link → **不产生 Hit**；清理 state/timer。
  - 无 link → Hit：`subject=TRADE_FILL:{fillId}`；`occurrenceKey=FILL_WITHOUT_VOUCHER@1.0|TIMER:{sourceEventId}`；`dedupeKey=FILL_WITHOUT_VOUCHER@1.0|TRADE_FILL:{fillId}`；`occurred_at=该订单成交事件 occurredAt`；`detected_at=now`。
- `expected={"voucherLink":"MISSING_AFTER_120000ms"}`、`actual={"linkFound":false,"consumeLogStatus":"FAILED|SUCCESS|PROCESSING|null","amount":"…","fees":"…"}`。
- 影响：`actualImpact=null`；`potentialImpact={"type":"UNBOOKED_AMOUNT","amount":"{amount+fees}","currency":"CNY","description":"成交已发生但未生成凭证的金额（推断）"}`。
- 证据：link 查询结果（无）、`event_consume_log` 状态与 error_msg、`trade_fill`/`trade_order`（若存在）。
- 迟到/重放：宽限计时是 processing-time（不受水印影响）；REPLAY 重放会重新计时 120s 并再观测；occurrenceKey 相同 → 幂等忽略（若原 occurrence 已存在，不重复提示）。
- 同一 fillId 的多个不同 eventId：各自 timer、各自 occurrenceKey（可累计 occurrence_count）；`DUPLICATE_FILL_EVENT` 另行告警。
- 幂等状态：`MapState<eventId, PendingFill>` + 每 eventId 一个 timer；到点后删除；checkpoint 恢复定时器（Flink 处理时间 timer 在 checkpoint 中恢复）。

```text
keyBy(fillId).process(FillGraceFunction):
  onOrderFilled(e): pending.put(e.eventId, Pending(eventId, deadline=now+graceMs, ...)); registerProcessingTimeTimer(now+graceMs)
  onTimer(ts): 遍历 pending 中 deadlineMs <= ts 的 entry：
     link = query(trade_voucher_link by fillId)
     if link == null: emit hit(FILL_WITHOUT_VOUCHER, occurrenceKey=<rule>|<TIMER:eventId>, ...)
     pending.remove(eventId)
     若 pending 还有更晚 deadline → 已由 onOrderFilled 各自注册 timer
```

### 3.5 窗口规则（WINDOW）

公共：固定 tumbling 事件时间窗口；keyed 状态 MapState<windowStartMs, Agg>；`Agg={seenEventIds, count, amountSum, eventIds[], fired}`；`allowedLateness` 来自 `window_json.latenessMs`；窗口关闭时间 `windowEnd+lateness` 的 event-time timer 清理 Agg。每条事件先算 `windowStart` / `windowEnd`；若 `windowEnd+lateness ≤ currentWatermark` → 产 `EvalSkip(LATE_AFTER_WINDOW_CLOSED)` 并返回；否则计入。**`Agg` 必须维护已见 eventId 集合 `seenEventIds`：同一 eventId 再次进入该窗口（Kafka 重投 / checkpoint 回放 / REPLAY）直接忽略——count、amountSum、eventIds 都不变、不触发阈值；occurrence_key 去重只是命中之后的兜底，不能替代聚合幂等。** 命中在阈值首次达到时产出（`fired=true`，同窗口后续事件只更新 count/amount 与 eventIds，不再产出）；`occurrenceKey = {rule}@{version}|WIN:{subjectId}:{windowStartKey}`（`windowStartKey`= epoch ms 或 `tradeDate` 字符串）。

| rule_code | keyBy | 窗口 / 桶 | 累积与阈值 | Agg 字段 | 主体 / occurrenceKey 示例 | 级别 |
|---|---|---|---|---|---|---|
| `DUPLICATE_FILL_EVENT` | `fillId` | 1d（`tradeDate`）；lateness 300s | 窗口内 **不同 eventId** 数 ≥2 | `MapState<eventId, occurredAtEpoch>` 去重 | `TRADE_FILL:{fillId}` / `DUPLICATE_FILL_EVENT@1.0\|WIN:{fillId}:{tradeDate}` | HIGH |
| `MULTI_REVERSAL_5M` | `entryId`（entityId） | 5m tumbling（epoch 取整）；lateness 60s | 窗口内 `AUDIT.REVERSE_ENTRY` 次数 ≥2（去重 eventId） | seenEventIds + count + eventIds | `JOURNAL_ENTRY:{entryId}` / `…\|WIN:{entryId}:{windowStartMs}` | HIGH |
| `HIGH_RISK_OPS_5M` | `operator` | 5m；lateness 60s | 窗口内高危操作次数 ≥5（去重 eventId） | seenEventIds + count + eventIds | `OPERATOR:{operator}` / `…\|WIN:{operator}:{windowStartMs}` | HIGH |
| `TRADE_BURST_1M` | `accountId` | 1m；lateness 60s | 窗口内 ORDER_FILLED 次数 ≥10（去重 eventId） | seenEventIds + count + eventIds | `TRADE_ACCOUNT:{accountId}` / `…\|WIN:{accountId}:{windowStartMs}` | MEDIUM |
| `ACCOUNT_DAILY_AMOUNT` | `accountId` | 1d（tradeDate）；lateness 300s | 窗口内 ORDER_FILLED `amount` 合计 ≥5,000,000（去重 eventId） | seenEventIds + amountSum（BigDecimal 字符串）+ eventIds | `TRADE_ACCOUNT:{accountId}` / `…\|WIN:{accountId}:{tradeDate}` | MEDIUM |

- `MULTI_REVERSAL_5M` 仅统计 `operation=REVERSE_ENTRY`；`HIGH_RISK_OPS_5M` 统计 3 个高危 operation（集合同 STREAM-001）；`TRADE_BURST_1M` / `ACCOUNT_DAILY_AMOUNT` / `DUPLICATE_FILL_EVENT` 只统计 `ORDER_FILLED`。
- **聚合幂等（v1.1 修订）**：所有窗口（含 `DUPLICATE_FILL_EVENT`）的 `Agg` 都带 `seenEventIds`；重复 eventId 不改变 count/amountSum/eventIds、不重新 `fired`。`DUPLICATE_FILL_EVENT` 按不同 eventId 计数——同一 eventId 重复投递只算 1 个，不产生假告警。
- **`seenEventIds` 生命周期/上限（v1.2）**：它是 `MapState<eventId, Long>`，与窗口 `Agg` 同生命周期——由 `windowEnd + allowedLateness` 的 event-time timer 删除该窗口整条 Agg（含 seenEventIds；State TTL 兜底），不跨窗口保留。**小体量前提**：1m/5m 窗口内事件 ≤ 数十条、日窗口按账户 ≤ 千级（按当前流量与阈值）。设每窗口 `seenEventIds` 上限 **5000** 条：达上限后不再新增 id 并累计 `metrics_json.seenEventIdsTruncated`（不静默；仍继续按现有 seen 集合评估）；若频繁触达，需调窗/阈值或引入外部状态，不在 B1。
- 窗口边界：分钟窗口 `windowStartMs = floorDiv(occurredAtEpochMs, windowMs) * windowMs`（epoch 取整在 Asia/Shanghai 下等价于本地整分/整点边界；1m/5m 无时区偏移问题）；日窗口用 `tradeDate` → `[tradeDate 00:00:00+08, next 00:00:00+08)`（`window_start`/`window_end` 落 datetime(3)）。
- 命中时的 `observed_json`：`expected={"threshold":"2","window":"5m"}`（或 `amountGte`）；`actual={"count":2,"distinctEventIds":2,"amountSum":"…","windowStart":"…","windowEnd":"…"}`；`source_event_ids` = 窗口内事件 id（上限 200，`sourceEventCount` 记实际数）。
- 影响：`TRADE_BURST_1M`/`HIGH_RISK_OPS_5M` → `actualImpact=null`（未知）；`ACCOUNT_DAILY_AMOUNT` → `actualImpact={"type":"EXPOSURE","amount":"{amountSum}","currency":"CNY","description":"当日累计成交金额"}`；`DUPLICATE_FILL_EVENT` → null；`MULTI_REVERSAL_5M` → null。潜在影响均 null。
- **阈值首次达到后**：同窗口后续事件不产生新 occurrence（`fired=true`）但会继续更新 `Agg`（用于状态清理与窗口关闭判断；不更新 occurrence observed）。`occurrence.occurred_at` 取达到阈值的那条事件的 occurredAt。
- 窗口关闭后的迟到事件不会创建新 Agg（因为命中前判断 `windowEnd+lateness ≤ currentWatermark` → skip）。

### 3.6 可选增量规则（**B1-MAY**，摘要；不在首版验收）

| rule_code | 级别 | 触发 | 条件 | 主体 | 版本/验收 |
|---|---|---|---|---|---|
| `CROSS_PERIOD` | MEDIUM | `AUDIT.TRADE_BOOKED` | entryId→`trade_voucher_link(entry_id)`→fillId→`trade_fill.trade_date`；与 `journal_entry(entry_id).entry_date` 的 `YYYYMM` 不同 | `TRADE_FILL:{fillId}` | 1.0；可选 |
| `VOUCHER_WITHOUT_FILL` | HIGH | `AUDIT.TRADE_BOOKED` | entryId→link→fillId；`trade_fill` 无此 fillId | `TRADE_VOUCHER_LINK:{fillId}` | 1.0；可选 |
| `REVERSAL_DAILY` | HIGH | `AUDIT.REVERSE_ENTRY` | 同一 tradeDate 同一 entryId 的 REVERSE_ENTRY ≥3（日窗口） | `JOURNAL_ENTRY:{entryId}` | 1.0；可选 |
| `DUPLICATE_VOUCHER` | HIGH | `AUDIT.TRADE_BOOKED` / `AUDIT.TRADE_ACCOUNT_OPENED` | 取 `journal_entry(entryId).voucher_no`；同 voucher_no 的 `journal_entry` 计数 >1 | `VOUCHER:{voucherNo}` | 1.0；可选 |

（可选增量规则的精确窗口/阈值/去重周期在实现前按同一 `alert_rule` 契约补一条种子与单测，不架空文档。`VOUCHER_BOOKING_MISMATCH` 已于 v1.1 移入 MUST，见 §3.3.3。）

### 3.7 `AlertHit` 与 `observed_json` 模式

```json
{
  "ruleCode": "BIG_AMOUNT", "ruleVersion": "1.0", "severity": "MEDIUM",
  "subjectType": "TRADE_FILL", "subjectId": "FILL-...",
  "accountId": "SIM-001", "code": "600000", "orderId": "ORD-...", "fillId": "FILL-...", "entryId": null,
  "occurrenceKey": "BIG_AMOUNT@1.0|EVT:EVT-...",
  "eventId": "EVT-...", "sourceEventIds": ["EVT-..."],
  "occurredAt": "2026-12-26T14:31:02.123+08:00",
  "publishedAt": "2026-12-26T14:31:02.300+08:00",
  "receivedAt": "2026-12-26T14:31:02.510+08:00",
  "detectedAt": "2026-12-26T14:31:03.010+08:00",
  "windowStart": null, "windowEnd": null,
  "lateArrival": false, "isReplay": false,
  "title": "大额成交：FILL-...", "summary": "成交金额 1200000.00 ≥ 1000000",
  "expected": {"threshold":"1000000","comparator":">="},
  "actual": {"amount":"1200000.00","code":"600000","side":"BUY"},
  "actualImpact": {"type":"EXPOSURE","amount":"1200000.00","currency":"CNY","description":"单笔成交金额（已发生）"},
  "potentialImpact": null,
  "observed": {
    "expected": {"threshold":"1000000","comparator":">="},
    "actual": {"amount":"1200000.00","code":"600000","side":"BUY"},
    "lookups": [],
    "window": null
  }
}
```

- `expected_json` 字段名约定：`threshold`/`comparator`（**唯一金额阈值契约；无 amountLt**）、`cashBelow`、`operations`、`workStartHour/workEndHour`、`graceMs`、`visibilityGraceMs`、`visibilityRetryDelaysMs`、`amountTolerance`；`actual` 字段按规则各自（`amount`、`cashTotal`、`window`、`reasonCodes` 等）。API 原样返回 JSON（Map）。
- `observedJson.lookups[]`：`{table, key, observedAt, values:{...}}`；`window`：`{from, to, count, amountSum, distinctEventIds, sourceEventCount}`。
- `AlertSink` 会从 observed 里取 `expected/actual` 写告警行顶层字段，并汇总 `actualImpact/potentialImpact`。

### 3.8 `occurrence_key` 生成汇总

| 触发类型 | 模板 | 示例 |
|---|---|---|
| EVENT | `{ruleCode}@{ruleVersion}\|EVT:{eventId}` | `BIG_AMOUNT@1.0\|EVT:EVT-20261226-...` |
| GRACE_TIMER | `{ruleCode}@{ruleVersion}\|TIMER:{sourceEventId}` | `FILL_WITHOUT_VOUCHER@1.0\|TIMER:EVT-...` |
| WINDOW（分钟） | `{ruleCode}@{ruleVersion}\|WIN:{subjectId}:{windowStartMs}` | `MULTI_REVERSAL_5M@1.0\|WIN:202612260001:1766678400000` |
| WINDOW（日） | `{ruleCode}@{ruleVersion}\|WIN:{subjectId}:{tradeDate}` | `DUPLICATE_FILL_EVENT@1.0\|WIN:FILL-1:2026-12-26` |

- 总长 ≤255（ruleCode 64 + version 16 + 分隔 + subjectId 128 + 时间串 ~24 ≤ 255；subjectId 超长时取稳定性截断并以 hash 兜底：`||sha256(subjectId)[:16]`，实现时统一）。
- `occurrenceKey` 在 `alert_occurrence` 为全局唯一键（**唯一幂等键**）；`dedupeKey` 为 `{ruleCode}@{ruleVersion}|{subjectType}:{subjectId}`，仅用于**告警分组**（活跃唯一 / 去重周期 / 重开判定），不作为幂等依据。总体硬规则 11「迟到/重复按 dedupeKey 幂等」在本阶段落地为：重复判定以 `occurrence_key`（含 eventId）为准，`dedupeKey` 负责同组去重/合并。（`alert-events` 的 Kafka key=dedupeKey 只作分区/关联，不承担幂等。）

---
## 四、Flink 作业 `STREAM_RISK_REVIEW` 详细设计

### 4.1 入口与参数（`RiskReviewJob` / `RiskReviewOptions`）

- 入口：`com.hakira.ledger.flink.risk.job.RiskReviewJob#main(String[] args)`；`--k v` / `--k=v` 解析，未知参数报错。
- 参数：

| 参数 | 默认 | 说明 |
|---|---|---|
| `--mode` | `LIVE` | `LIVE` / `REPLAY` |
| `--startPolicy` | `latest` | 仅 LIVE 有效：`latest`（默认，fresh group 从 latest() 起、不回填）/ `earliest`（显式允许，仅测试/受控补数，必须在 `--triggeredBy`/账本记录） |
| `--name` | `b1-stream-risk-review` | Flink 作业名 |
| `--groupId` | LIVE：`flink-b1-risk-review-live`；REPLAY：`flink-b1-risk-review-replay` | 可覆盖（测试用） |
| `--replayKey` | REPLAY 必填（CLI 生成时间戳） | REPLAY 的 logical_run_key 后缀 |
| `--startOffsets` / `--endOffsets` | REPLAY 必填 | JSON，形如 `{"trade-events":[{"partition":0,"offset":120}]}`；to 为 exclusive（复用 B0 `KafkaOffsets`） |
| `--watermarkOutOfOrderMs` | 30000 | 乱序容差 |
| `--watermarkEmitIntervalMs` | 1000 | 周期水印发出的间隔（Flink env `getConfig().setAutoWatermarkInterval`） |
| `--checkpointIntervalMs` | 30000 | 与 B0 同 |
| `--parallelism` | 1 | 必须 1（当前契约；>1 需重新评审去重并发） |
| `--maxPayloadBytes` / `--maxFutureSkewMs` | 1048576 / 60000 | 复用 B0 normalizer 默认值 |
| `--triggeredBy` | 环境 `$USER` 或 `ops` | 写账本 |

- `RiskReviewOptions.parse` 校验：`mode ∈ {LIVE,REPLAY}`；REPLAY 必须有 start/end 与 replayKey；parallelism==1；毫秒参数 >0；`startPolicy ∈ {latest,earliest}`。
- **LIVE 首启策略（v1.1）**：`--startPolicy latest` 对应 `OffsetsInitializer.committedOffsets(OffsetResetStrategy.LATEST)`——该 group 有已提交位点则续读，**没有（fresh group）则从 latest() 开始，不回填 30 天历史**；不走 `EARLIEST`。理由：fresh 从 EARLIEST 会把 30 天历史事件重新判成当前告警，且 LIVE 的墙钟水印会让绝大多数历史窗口事件直接变 `LATE_AFTER_WINDOW_CLOSED`。
- 历史回填只走有界 `risk-replay --from/--to`（独立 group、`is_replay=1`；纯回填告警 `origin=REPLAY`、`has_live_occurrence=0`，默认列表/摘要按 `has_live_occurrence=1` 过滤故不含，`includeReplay=true` 可见，见 §2.3/§6.4），且需单独审批/记录（账本 `triggered_by`、`replay_of_run_id`、`metrics_json.replayReason`）。`--startPolicy earliest` 仅用于测试/受控环境，必须显式传参并留痕；不使用默认值。
- 日志：启动打印 runId/mode/group/jobName/ruleCatalogVersion。

### 4.2 拓扑

```text
KafkaSource<RawKafkaRecord>  topics=trade-events,audit-events  group=LIVE/REPLAY group
   │  (LIVE: committedOffsets(LATEST) — 有已提交位点则续读；fresh 从 latest 起，不回填；commit.offsets.on.checkpoint=true)
   │  (REPLAY: OffsetsInitializer.offsets(start) .. bounded(end), commit.offsets.on.checkpoint=false)
   ▼
RiskParseFunction  (B0 EventEnvelopeNormalizer + Jackson data→Map；非法仅计数)
   ▼
RiskWatermarkStrategy (assignTimestampsAndWatermarks; 见 §4.4)
   ├─► EventRuleFunction (非 keyed, p=1)：STREAM-001/002、BIG_AMOUNT、NEGATIVE_CASH、ORDER_FILL_CHAIN_INVALID
   ├─► keyBy(entryId)   ─► CommitVisibilityGateFunction     (AUDIT.TRADE_BOOKED → VOUCHER_BOOKING_MISMATCH；§4.7.1)
   ├─► keyBy(fillId)    ─► FillGraceFunction            (FILL_WITHOUT_VOUCHER)
   ├─► keyBy(accountId) ─► AccountWindowFunction        (TRADE_BURST_1M + ACCOUNT_DAILY_AMOUNT)
   ├─► keyBy(fillId)    ─► DuplicateFillWindowFunction  (DUPLICATE_FILL_EVENT)
   ├─► keyBy(entryId)   ─► MultiReversalWindowFunction  (MULTI_REVERSAL_5M)
   └─► keyBy(operator)  ─► HighRiskOpsWindowFunction    (HIGH_RISK_OPS_5M)
                    │  union(AlertHit)                │ side output / return EvalSkip
                    ▼                                  ▼
              AlertJdbcSink                      EvalSkipJdbcSink → alert_eval_skip
```

- 各分支都从同一个带水印的 `NormalizedEvent` 流派生（`process` 不消费流；分支各自 filter/process）。并行度 1 时算子链默认 forward，无额外网络开销。
- `EventRuleFunction` 处理：`ORDER_FILLED` 触发 BIG_AMOUNT / NEGATIVE_CASH / ORDER_FILL_CHAIN_INVALID；`AUDIT.*` 触发 STREAM-001/002。`AUDIT.TRADE_BOOKED` 还要走独立分支 **`keyBy(entryId) → CommitVisibilityGateFunction → VOUCHER_BOOKING_MISMATCH`**（§4.7.1，提交可见门）；其余事件忽略（不记 skip）。
- 窗口分支只处理对应事件：`AccountWindowFunction` 仅 `ORDER_FILLED`；`DuplicateFillWindowFunction` 仅 `ORDER_FILLED`；`MultiReversalWindowFunction` 仅 `AUDIT.REVERSE_ENTRY`；`HighRiskOpsWindowFunction` 仅高危 `AUDIT.*`。
- 所有 `AlertHit` 用 `union()` 合并后进入一个 `AlertJdbcSink`（并行度 1）→ 同一 dedupeKey 的告警只有一个写者。`EvalSkip` 走各算子 `OutputTag` 汇到一个 `EvalSkipJdbcSink`。
- `AlertJdbcSink` 使用单一 JDBC 连接（`HAKIRA_DB_URL`、`useSSL=false&serverTimezone=Asia/Shanghai`、driver `com.mysql.cj.jdbc.Driver`）；每个 hit 一个事务（§4.8）。

### 4.3 源、解析与字段提取

- 源：复用 B0 `KafkaRecordDeserialization`（保留 topic/partition/offset/timestamp）与 `KafkaSource`。主题固定 `trade-events`、`audit-events`（`KafkaOffsets.TOPICS`）。
- 解析：复用 `EventEnvelopeNormalizer`（构造参数同 B0：`maxPayloadBytes`、`maxFutureSkewMs`）；返回 `NormalizationResult`（同 B0）。B1 只取规范化成功的事件；失败仅累计 `invalidCount`（B0 DLQ 已有记录，B1 不重复写）。
- 提取 `data`：`objectMapper.readValue(ev.dataJson, Map.class)` → `Map<String,Object>`；若为空则空 map。
- 必填校验（§3.1）由各规则函数完成；缺字段写 `EvalSkip(EVENT_FIELD_MISSING)`。
- 事件类型分发：`ORDER_FILLED`、`eventType.startsWith("AUDIT.")`；其中 `AUDIT.TRADE_BOOKED` 经 `CommitVisibilityGateFunction` 后才评估 `VOUCHER_BOOKING_MISMATCH`（§4.7.1）；其它忽略。

### 4.4 水印生成器（乱序 30s + 空闲墙钟推进）

```java
final class RiskWatermarkGenerator implements WatermarkGenerator<NormalizedEvent> {
  final long outOfOrderMs; final boolean idleClockEnabled; // idleClockEnabled = mode==LIVE
  long maxSeen = Long.MIN_VALUE; long lastEmitted = Long.MIN_VALUE;
  public void onEvent(NormalizedEvent e, long eventTimestamp, WatermarkOutput out) {
    maxSeen = Math.max(maxSeen, e.occurredAtEpochMs);
  }
  public void onPeriodicEmit(WatermarkOutput out) {
    long candidate = Long.MIN_VALUE;
    if (maxSeen != Long.MIN_VALUE) candidate = maxSeen - outOfOrderMs;
    if (idleClockEnabled) candidate = Math.max(candidate, System.currentTimeMillis() - outOfOrderMs);
    if (candidate != Long.MIN_VALUE && candidate > lastEmitted) {
      lastEmitted = candidate; out.emitWatermark(new Watermark(candidate));
    }
  }
}
```

- LIVE：水印 = max(maxSeen, now) − 30000（单调）；即使无事件也会随墙钟推进（解决 B0 的「无水印前进」问题），从而让窗口定时器与状态清理能触发。`watermarkIdleAdvances` 在 `onPeriodicEmit` 使用 now 且 now−30s > maxSeen−30s 时计数（经 accumulator 进 ledger metrics）。
- REPLAY：**不启用**空闲墙钟（只用 maxSeen − 30000），否则重放历史事件会被瞬间判为全部超窗；有界输入结束由 Flink 发 `Long.MAX_VALUE` 水印，触发剩余事件时间定时器。
- 水印只由已见事件与当前时间（LIVE）减去容差构成；**不读取未来事件**。LIVE 下若存在轻微未来事件（B0 允许 ≤ now+60s），水印可能略高于 now−30s，但不超过已见事件时间 − 30s。
- 时间戳指派：`TimestampAssigner` 取 `occurredAtEpochMs`；`WatermarkStrategy.forGenerator(ctx -> new RiskWatermarkGenerator(...))`；不设 `withIdleness`（B1 自己的 now 推进已覆盖空闲场景）。
- B1 的 `late_arrival` 判定 = `ev.occurredAtEpochMs < ctx.timerService().currentWatermark()`（`currentWatermark()` 为 Long.MIN_VALUE/MAX 时按非迟到/迟到边界处理：MAX 只在输入结束后出现，不再处理事件）。

### 4.5 窗口 KeyedProcessFunction 模板（5 条窗口规则共用）

```java
class WindowBase extends KeyedProcessFunction<String, NormalizedEvent, AlertHit> {
  MapState<Long, WindowAgg> windows; // key = windowStart epoch ms
  void onElement(e, ctx, out) {
    WindowSpec spec = ...; // windowMs/lateness/rule
    long ws = windowStart(e, spec); long we = ws + spec.windowMs;
    long wm = ctx.timerService().currentWatermark();
    if (wm != Long.MIN_VALUE && we + spec.latenessMs <= wm) {
      emitSkip(LATE_AFTER_WINDOW_CLOSED, e, ws, we); return; // EvalSkipJdbcSink
    }
    WindowAgg agg = windows.get(ws); if (agg == null) { agg = new WindowAgg(ws, we); registerEventTimeTimer(we + spec.latenessMs); }
    if (agg.seenEventIds.contains(e.eventId)) return;   // 聚合幂等：同 eventId 重投不重复计数/累加
    agg.seenEventIds.add(e.eventId);
    agg.add(e); // count/sum/eventIds/distinct；上限 200 个 id
    if (!agg.fired && spec.thresholdReached(agg)) {
      agg.fired = true;
      out.collect(buildHit(spec, e, agg, wm)); // occurredAt = e.occurredAt, windowStart/End, observed.window, sourceEventIds
    } else if (agg.fired) { /* 只更新聚合，不再产出 */ }
    windows.put(ws, agg);
  }
  void onTimer(ts, ctx, out) {
    WindowSpec spec = ...; long ws = ts - spec.windowMs - spec.latenessMs; windows.remove(ws);
  }
}
```

- 状态过期：`windows` 的 `StateTtlConfig`（至少 2×window+1h，默认关闭依赖定时器清理；TTL 是兜底）——实现固定选一种并写清。`seenEventIds` 随 `Agg` 在 `windowEnd+lateness` timer 中一起删除（不跨窗口）；每窗口上限 5000（超限记 `seenEventIdsTruncated`、不静默；小体量前提见 §3.5）。
- 说明：Flink keyed `MapState` 按 key（fillId/accountId/entryId/operator）隔离；同一 key 的多个 windowStart 条目共存；event-time timer 按 key 注册。
- 幂等由 sink 的 occurrenceKey 唯一键裁决：同一窗口命中重复到达（重放/重启）→ `ON DUPLICATE KEY UPDATE occurrence_id=occurrence_id` 的 affectedRows==0（或仅捕获 duplicate-key 1062）→ 不重复计数。聚合阶段另有 `seenEventIds` 去重（§4.5）。
- 窗口输出 hit 的 `detectedAt` 取当前系统时间（`System.currentTimeMillis()`），`lateArrival` = 当前水印 > 触发事件 occurredAt；`isReplay = (mode==REPLAY)`。

### 4.6 宽限计时函数（`FillGraceFunction`）

```java
class FillGraceFunction extends KeyedProcessFunction<String, NormalizedEvent, AlertHit> {
  MapState<String, PendingFill> pending; // eventId -> {fillId, occurredAt, tradeDate, accountId, code, side, amount, fees, deadlineMs}
  void onElement(e, ctx, out) {
    PendingFill p = parseOrderFilled(e); pending.put(e.eventId, p);
    ctx.timerService().registerProcessingTimeTimer(p.deadlineMs); // now + graceMs
  }
  void onTimer(ts, ctx, out) {
    Iterator<Map.Entry<String, PendingFill>> it = pending.iterator();
    while (it.hasNext()) { var en = it.next(); var p = en.getValue();
      if (p.deadlineMs <= ts) {
        LinkRow link = queryLink(p.fillId); ConsumeLog log = queryConsumeLog(en.getKey(), p.fillId);
        if (link == null) out.collect(buildHit(p, log, ctx.timerService().currentWatermark()));
        it.remove();
      }
    }
  }
}
```

- 宽限计时用**处理时间 timer**（不同于窗口的事件时间 timer）：原因是等待的是 entry 消费者（处理侧）的异步记账，而非事件时间进度；不受水印/空闲影响。
- 状态恢复：processing-time timer 随 checkpoint/savepoint 恢复（Flink 会重新注册）；无 savepoint 重启丢计时（用 `risk-replay` 补）——已在总体设计风险说明。
- 到点重复执行（同一 timer 重放）由 `pending` 已移除与 occurrenceKey 唯一键双保险。
- 宽限参数从 `alert_rule.params_json.graceMs` 读取（1.0=120000）。

### 4.7 观测查询（只读 JDBC）

| 规则 | SQL（PreparedStatement） | 失败/未找到 |
|---|---|---|
| `NEGATIVE_CASH` | `SELECT cash_total, cash_available, update_time FROM trade_account WHERE account_id=?` | 异常 → `LOOKUP_FAILED`；无行 → `LOOKUP_FAILED` detail=`ACCOUNT_NOT_FOUND` |
| `ORDER_FILL_CHAIN_INVALID` | `SELECT order_id, account_id, code, side, order_type, price, qty, filled_qty, status, reject_reason, trade_date FROM trade_order WHERE order_id=?` | 异常 → `LOOKUP_FAILED`；无行 → Hit(`ORDER_NOT_FOUND`) |
| `FILL_WITHOUT_VOUCHER` | `SELECT fill_id, entry_id, voucher_no, create_time FROM trade_voucher_link WHERE fill_id=?`；`SELECT status, entry_id, voucher_no, error_msg FROM event_consume_log WHERE event_id=? OR biz_key=? LIMIT 1` | 查询异常 → 视同无 link 会产生误报：**不**产生 Hit，写 `LOOKUP_FAILED` skip（到点不重试，靠 replay）；查询成功无行 → Hit |
| `ORDER_FILL_CHAIN_INVALID`/其它证据 | `trade_fill`/`event_consume_log` 仅供证据装配（quant 侧），不在 Flink 评估路径查询 | — |

- 连接：Flink `RichFunction.open` 建一个 JDBC 连接（`HAKIRA_DB_URL` 等）；`setQueryTimeout(3)`；连接断开 → 重连（简单重试 3 次）；仍失败则让算子抛异常 → 作业重启（fixed-delay）。
- `observedAt`：每次查询用评估时刻 `detectedAt`（同一 hit 共用）。
- 只读：只执行 `SELECT`；不使用 `FOR UPDATE`。

### 4.7.1 提交可见性保护 `CommitVisibilityGate`（v1.2，N1）

**事实（代码核查）**：`TradeEventBookingService.process()` 用 `transactionTemplate.execute(status -> book(data, fillId))`；`book()` 在事务内插入 `journal_entry` / `journal_entry_line` / `trade_voucher_link` 之后调 `auditService.record("TRADE_BOOKED", ...)` → `AuditEventPublisher.publish` 直接 `kafkaTemplate.send`；事务要等 lambda 返回后才提交。**因此 `AUDIT.TRADE_BOOKED` 可能先于账务行可见被 B1 消费——不得在收到事件时立即查库判定 `VOUCHER_NOT_FOUND`（会稳定误报）**。

**适用**：`AUDIT.TRADE_BOOKED` 触发的观测型规则——`VOUCHER_BOOKING_MISMATCH`（MUST）与 MAY 的 `CROSS_PERIOD`、`VOUCHER_WITHOUT_FILL`、`DUPLICATE_VOUCHER`。其它规则已安全：`ORDER_FILLED`/`ACCOUNT_OPENED` 走 `trade_event_outbox` → relay 在事务提交后投递；`FILL_WITHOUT_VOUCHER` 的 120s 宽限覆盖 entry 消费者异步记账；STREAM-001/002 只用事件载荷、无 DB 读。

**流程**（keyed by `entryId` 的 `CommitVisibilityGateFunction`，eventId 级 state）：

```text
on AUDIT.TRADE_BOOKED(entryId, eventId, occurredAt, data):
  pending.put(eventId, GatePending{entryId, eventId, attempt=0, deadline=now+visibilityGraceMs})
  registerProcessingTimeTimer(deadline)

onTimer(ts): 遍历 pending 中 deadline <= ts 的 entry:
  exists = SELECT 1 FROM journal_entry WHERE entry_id=?         // auto-commit 只读，看到最新已提交数据
  if exists:
     evaluate(rule(entryId,eventId))                              // 正常读 journal_entry/lines/link/fill 判定
     pending.remove(eventId)
  else:                                                           // 提交尚未可见：不产生 Hit
     if attempt < retryDelaysMs.length:
        attempt += 1; deadline = ts + retryDelaysMs[attempt-1]; registerProcessingTimeTimer(deadline)
     else:
        emitSkip(LOOKUP_NOT_VISIBLE, rule, eventId, detail="entry not visible after retries")
        pending.remove(eventId)
  // 查询异常 → emitSkip(LOOKUP_FAILED)；不产生 Hit
```

- 参数：`visibilityGraceMs` 默认 3000ms；`visibilityRetryDelaysMs` 默认 `[2000,5000,10000]`（首次 grace + 最多 3 次重试 = 4 次检查，累计约 20s）；写入 `alert_rule.params_json`（VOUCHER_BOOKING_MISMATCH 种子已含），改参数走新 rule_version。
- `journal_entry(entry_id)` 作为提交标记：同一事务内 `journal_entry`、`journal_entry_line`、`trade_voucher_link`、`audit_log` 一起插入，提交后同时可见；查到 `journal_entry` 即视为事务已提交（READ COMMITTED/MySQL 默认 REPEATABLE READ 下每条 auto-commit 查询看到最新已提交数据）。
- 幂等/恢复：`GatePending`（eventId 级 MapState）与 processing-time timer 随 checkpoint 恢复；重复 eventId 覆盖同名 entry；重试耗尽写的 skip 由唯一键去重；同 entryId 的多个不同 eventId 各自 pending。
- **不是 REPLAY 专属**：LIVE 路径同样走 gate（提交后重试）；REPLAY 也走同一 gate（`isReplay` 照记）；重放只用于补算，不是正常路径。
- 该 gate 不改变 `ORDER_FILLED` 规则的即时评估（outbox 后已提交）。

### 4.8 `AlertJdbcSink` 事务流程（幂等核心）

每条 `AlertHit` 一个事务（autocommit=false）；失败 rollback 并抛出（触发 Flink 重启重放）。顺序：

```text
1. latest = SELECT alert_id, status, cycle_no, last_seen_at, ... FROM realtime_alert
            WHERE dedupe_key=? ORDER BY cycle_no DESC LIMIT 1 FOR UPDATE;
2. suppression = SELECT suppression_id, suppressed_until FROM alert_suppression
                 WHERE dedupe_key=? AND revoked_at IS NULL AND suppressed_until > NOW(3)
                 ORDER BY suppressed_until DESC LIMIT 1;
3. decision = DedupePlanner.decide(hit, latest, suppression, rule, now)   // §4.9
   → targetAlertId（已有 alertId 或新生成 ALT-...）
3b. 若 decision == SUPPRESSED，在插入 occurrence 前把 observed_json.suppressed=true 写入（SUPPRESSED 包括「活跃告警 + 有效抑制」的情形）。
4. INSERT INTO alert_occurrence (occurrence_id, alert_id=targetAlertId, ..., occurrence_key=hit.occurrenceKey, ..., published_at=hit.publishedAt, received_at=hit.receivedAt) VALUES (...)
   ON DUPLICATE KEY UPDATE occurrence_id=occurrence_id;
   if affectedRows == 0: // 重复 occurrence（含 LIVE 遇到已由 REPLAY 写入的同 occurrence_key）：不改状态/不计数/不发 outbox、不置 has_live_occurrence
       COMMIT; ledger.duplicateCount++; return;   // 不要用裸 INSERT IGNORE，见 §4.8.1
5. 按 decision 写：
   - ACCUMULATE_ACTIVE / ACCUMULATE_TERMINAL / SUPPRESSED:
       UPDATE realtime_alert SET occurrence_count=occurrence_count+1, last_seen_at=NOW(3),
              last_event_at=GREATEST(COALESCE(last_event_at, hit.occurredAt), hit.occurredAt),
              data_cutoff=hit.detectedAt, evidence_as_of=hit.detectedAt,
              expected_json=?, actual_json=?, summary=?,
              actual_impact_json=COALESCE(?, actual_impact_json),
              potential_impact_json=COALESCE(?, potential_impact_json),
              has_live_occurrence=CASE WHEN ? THEN 1 ELSE has_live_occurrence END, updated_at=NOW(3)
       WHERE alert_id=?;   -- 参数: hit.isReplay==false
       -- 仅 ACCUMULATE_ACTIVE（仍非终态**且无有效抑制**）写 alert_event_outbox(ALERT.UPDATED)；
       -- SUPPRESSED（含活跃告警的抑制命中）与终态 ACCUMULATE 都不写 outbox（抑制安静，全局唯一口径）
   - REOPEN:
       UPDATE realtime_alert SET status=OPEN, reopen_count=reopen_count+1, occurrence_count=occurrence_count+1,
              owner=NULL, due_at=NOW(3)+INTERVAL due_minutes MINUTE, escalated=0, escalated_at=NULL,
              pending_review_*=NULL, reviewer=NULL, reviewed_at=NULL, review_note=NULL,
              close_result=NULL, close_reason=NULL, close_basis=NULL, closed_by=NULL, closed_at=NULL,
              first_seen_at 不变, last_seen_at=NOW(3), last_event_at=?, status_changed_at=NOW(3),
              data_cutoff=?, expected_json=?, actual_json=?, summary=?,
              has_live_occurrence=CASE WHEN ? THEN 1 ELSE has_live_occurrence END, updated_at=NOW(3) WHERE alert_id=?;
       INSERT alert_disposition (REOPENED, operator=system, from=旧终态, to=OPEN, request_id=NULL);
       INSERT alert_event_outbox (ALERT.UPDATED, status=OPEN, occurrenceCount);
   - NEW:
       INSERT realtime_alert (alert_id, dedupe_key, rule_code, rule_version, origin=(hit.isReplay?REPLAY:LIVE), has_live_occurrence=(hit.isReplay?0:1), cycle_no, severity, status=OPEN,
              subject..., title, summary, expected_json, actual_json, actual_impact_json, potential_impact_json,
              first_seen_at=NOW(3), first_event_at=hit.occurredAt, first_published_at=hit.publishedAt, first_received_at=hit.receivedAt,
              last_seen_at=NOW(3), last_event_at=hit.occurredAt,
              occurrence_count=1, status_changed_at=NOW(3), due_at=NOW(3)+INTERVAL due_minutes MINUTE,
              data_cutoff=hit.detectedAt, evidence_as_of=hit.detectedAt, created_at=NOW(3));
       INSERT alert_disposition (CREATED, operator=system, from=NULL, to=OPEN, request_id=NULL);
       INSERT alert_event_outbox (ALERT.RAISED, status=OPEN, occurrenceCount=1);
6. ledger: output_count++ / alertsCreated|Reopened|Accumulated；COMMIT。
```

- `occurrence.visible_at` 与 `alert.first_seen_at/last_seen_at` 取数据库时间 `NOW(3)`（同一事务内一致）；`occurrence.detected_at = hit.detectedAt`（Flink 处理时刻，**不是 as-of 边界**）；`occurrence.published_at/received_at` = `hit.publishedAt/receivedAt`；`data_cutoff = hit.detectedAt`。
- `NEW` 写 `origin`、`has_live_occurrence`（= !isReplay）、`first_published_at/first_received_at`；`REOPEN` 不改 `origin`、不清 `first_*`。**任何分支（含 SUPPRESSED/终态 ACCUMULATE）插入 `is_replay=0` 的 occurrence 后都把 `has_live_occurrence` 置 1（永不复位）**；REPLAY occurrence 不改；`has_live_occurrence` 是默认列表/摘要的可见性依据（§6.4/§6.5）。
- 系统 `alert_disposition` 行（`CREATED`/`REOPENED`）同样写 `to_status` 与 `state_after_json` 快照（创建：OPEN 快照；重开：OPEN 快照且 owner=null、escalated=false、closed=null、pendingReview=null、reopenCount=旧值+1、dueAt=新）。
- `title` 截断 256、`summary` 1000、`reason/basis` 500、`note` 1000。
- SQL 用 PreparedStatement 参数绑定（不拼接字符串）；JSON 列用字符串参数（MySQL JSON 校验失败会报错 → 回滚）。
- alert_id 生成：`ALT-` + `yyyyMMddHHmmss` + `-` + 6 位随机 hex；occurrence_id `AOC-…`、disposition_id `ADP-…`、suppression_id `ASP-…`。
- 唯一键冲突（并发）：`(dedupe_key, cycle_no)` / `active_key` / `occurrence_key` 冲突 → 单写者下不应出现；若出现则抛出（不静默）并交给重试，重试时 occurrence 已存在会走幂等分支。

### 4.8.1 幂等插入与错误处理（v1.1 修订）

- **禁止裸 `INSERT IGNORE` 吞错**。运行期所有幂等插入用以下两种之一，且只把「目标唯一键重复」视为幂等：
  1. `INSERT INTO ... VALUES (...) ON DUPLICATE KEY UPDATE <pk>=<pk>`（no-op；`affectedRows==0` 表示重复，`1` 表示新插入）；或
  2. 普通 `INSERT`，仅捕获 MySQL duplicate-entry 错误（SQLState `23000` / error code `1062`）且确认是该语句/唯一键的冲突 → 幂等返回；其它 `SQLException`（数据类型/长度/非空/JSON 校验/外键/权限/连接失败等）一律抛出 → 事务回滚 → 消息重试，不静默。
- 适用语句：`alert_occurrence`（`occurrence_key`，走 ON DUPLICATE KEY no-op，affectedRows==0 → `duplicate_count++`）、`alert_eval_skip`（`(rule_code, rule_version, event_id, reason_code)`）、`alert_event_outbox`（`event_id`）。`alert_disposition` 幂等靠前置 `(alert_id, request_id)` 查询 + 告警行 `FOR UPDATE` 串行化（不做 INSERT IGNORE）；违反唯一键的并发冲突抛出后重试。
- 迁移/种子中的 `CREATE TABLE IF NOT EXISTS` 与 `INSERT IGNORE INTO alert_rule` 属 DDL/种子脚本（不在运行期路径），可保留 `INSERT IGNORE`。
- 单测：`AlertSinkTest` 需覆盖「duplicate-key 被吸收」与「数据错误（如超长/非法 JSON）必须抛出并 rollback」两类。

### 4.9 去重规划 `DedupePlanner`（纯函数，单测覆盖）

输入：`hit`（含 occurrence.visibleAt≈now、detectedAt）、`latest`（该 dedupeKey 的 cycle_no 最大行，可 null）、`suppression`（可 null）、`rule`（dedupeWindowMinutes、reopenPolicy、dueMinutes）、`now`。判定顺序：

```text
if suppression != null && latest != null:
    return SUPPRESSED(latest.alertId)              // 抑制优先：含活跃告警 → 只记 occurrence/计数，suppressed=true，不写 outbox
if latest != null && latest.status ∉ TERMINAL:
    return ACCUMULATE_ACTIVE(latest.alertId)       // 无有效抑制的活跃告警：累计 + ALERT.UPDATED
if latest != null && now - latest.lastSeenAt <= dedupeWindow:
    if rule.reopenPolicy == REOPEN:
        return REOPEN(latest.alertId)              // 同 alertId，reopen_count++
    else:
        return ACCUMULATE_TERMINAL(latest.alertId) // 保持终态，累计 occurrence
return NEW(cycleNo = latest == null ? 1 : latest.cycleNo + 1)
```

- 比较用 `now`（处理时间）与 `latest.last_seen_at`（最近 occurrence 的可见时间）；**不用事件时间**。
- 边界：恰好等于 `dedupeWindowMinutes` → 视为窗口内（`<=`）；`dedupeWindowMinutes` 从 `alert_rule` 读（分钟 × 60 × 1000 ms）。
- **抑制优先于一切（含已有活跃告警）**：存在有效抑制且 `latest != null` → 一律 SUPPRESSED（无论 latest 是否终态）；sink 只记 occurrence/计数（`observed_json.suppressed=true`），不改状态、不 REOPEN、不新建、**不写任何 outbox（含 ALERT.UPDATED）**；抑制结束后的下一次命中恢复正常判定。若 `suppression != null` 但 `latest == null`（异常数据）按无抑制处理 → NEW（不静默吞）。
- 无 `suppression` 与 `latest==null` → NEW(cycleNo=1)。
- `ACCUMULATE_*`/`SUPPRESSED` 不改状态、不写系统 disposition；只有 REOPEN/NEW 写系统 disposition 与 outbox。仅 `ACCUMULATE_ACTIVE` 写 `ALERT.UPDATED`。

### 4.10 Checkpoint、恢复、重放

- Checkpoint 配置与 B0 同：30s、EXACTLY_ONCE、min-pause 10s、timeout 120s、max-concurrent 1、unaligned 关、externalized RETAIN_ON_CANCELLATION、`file:///flink/checkpoint`（共享卷）。重启 fixed-delay 3×10s。
- 状态：窗口 `MapState<windowStart, WindowAgg>`、宽限 `MapState<eventId, PendingFill>`（+ 触发用 timers）。无其他 keyed 状态。Dedupe 状态在 MySQL（唯一键）。
- Operator UID（savepoint 兼容）：`b1-kafka-source`、`b1-parse`、`b1-watermarks`、`b1-event-rules`、`b1-account-window`、`b1-fill-grace`、`b1-duplicate-fill-window`、`b1-multi-reversal-window`、`b1-high-risk-ops-window`、`b1-alert-sink`、`b1-eval-skip-sink`。
- 升级：`realtime-ops.sh risk-cancel --savepoint` → `risk-up --savepoint <path>`；新 attempt 由账本记；旧 attempt 终态保留。
- **REPLAY**：前台 attached、独立 group、不提交位点、不读 LIVE committed；使用调用方传入的 `--from/--to`（to exclusive）；`run_mode=REPLAY` 的 occurrence 记 `is_replay=1`；事件时间水印仅由已见事件推进（不做墙钟空闲推进）；有界输入结束后 Flink 发出 MAX 水印，触发剩余窗口定时器；**processing-time 宽限 timer 仍需等待 ≤120s 才会结束作业**（bounded job 会等 timer 完成）；main 等待 execute 返回后写终态。
- REPLAY 不改既有 occurrence/告警；若某 hit 的 occurrenceKey 已存在 → 幂等忽略；否则按同 sink 流程创建（可能新建 alert）。
- 无 savepoint 重启：丢未关闭窗口聚合、未到期宽限计时；用 `risk-replay` 对相应 offset 区间补算（见总体设计 §10.5）。

### 4.11 运行账本 `RiskRunLedger`（复用 `stream_job_run`）

- 从 B0 `StreamRunLedger` 复制/参数化：`job_code=STREAM_RISK_REVIEW`（B0 硬编码 `STREAM_INGEST_NORMALIZE`，不直接复用其常量；可把 B0 的构造参数化但需保持 B0 行不变——建议新建 `RiskRunLedger` 避免回归）。
- 启动：`INSERT stream_job_run(run_id, job_code, job_version, run_mode, logical_run_key, attempt, status, started_at, heartbeat_at, triggered_by, ...)`；`attempt = SELECT COALESCE(MAX(attempt),0)+1 ... FOR UPDATE`（唯一键冲突则抛出并提示重提）。
- LIVE：`markRunning(flinkJobId, inputFromJson, inputToJson, committedJson)`；`StreamIngestJob` 已有 `KafkaOffsets.probeLive` 用于取 committed/起点，可复用。
- 心跳：算子 `open()` 启一个守护线程（或 `ProcessingTimeService`）每 15s `UPDATE stream_job_run SET heartbeat_at=NOW(3) WHERE run_id=? AND status=RUNNING`。
- checkpoint：`env.setStateBackend` 默认 + 实现 `CheckpointListener`（在 job main 获取 `env.getCheckpointConfig` 后注册，或用 `env.registerJobListener`？）——按 B0 已有方式回写 `checkpoint_no/checkpoint_at/watermark_at`。checkpoint 时把当前 watermark 写入 `watermark_at`（可由 source 的 watermark tracker 线程变量取）。
- 计数：sink/函数持有一个 `MetricsAccumulator`（原子计数：input/evaluated/invalid/output/duplicate/late/lateSkip/ruleHits/...），每 1s 或每 50 hit `UPDATE stream_job_run SET input_count=?, output_count=?, duplicate_count=?, late_count=?, dlq_count=?, metrics_json=? WHERE run_id=?`；重启丢少量内存计数不影响告警正确性（文档说明）。
- 终态：LIVE 由 `risk-reconcile-runs` 读 Flink REST 回写（与 B0 同：FINISHED→SUCCESS、FAILED→FAILED `FLINK_JOB_FAILED`、CANCELED→CANCELLED；REST 不可达且心跳 >120s → FAILED `HEARTBEAT_TIMEOUT`；PENDING 超时→FAILED）；REPLAY 由 main 写 SUCCESS/FAILED/CANCELLED（捕获 `JobCancellationException` → CANCELLED 后 rethrow）；reconcile 只更新 RUNNING 行。
- `error_code`：`RULE_CATALOG_MISMATCH`、`FLINK_JOB_FAILED`、`HEARTBEAT_TIMEOUT`、`LOOKUP_FAILED_FATAL` 等（错误信息截断 900–1000 字符）。

### 4.12 依赖与打包

- `hakira-ledger-flink/pom.xml` 不需新增依赖（B0 已有 flink-connector-kafka、mysql-connector-j、jackson、flink-test-utils-junit）；如实现需要 `flink-clients` 等已在 B0 打包配置中，沿用。
- 同一个 shade job jar（`target/hakira-ledger-flink-job.jar`）；主类 `com.hakira.ledger.flink.risk.job.RiskReviewJob`；不改 B0 主类。
- `RiskRuleCatalog` 的规则常量与 `alert_rule` 种子必须一致（单测 `RuleCatalogParityTest` 校验：从测试资源/读取 SQL 种子或固定期望 map 比较 params）。
- 说明：B1 作业与 B0 ingest 作业并行跑在同一 Flink JM/TM（slots 2；B0 占 1，B1 占 1——如 slots 不足，ops 脚本提示/增加 slots；实现时确认 `taskmanager.numberOfTaskSlots` ≥2 已满足）。

---
## 五、告警生命周期与处置服务（`AlertDispositionService`）

### 5.1 状态集合、有限迁移与动作矩阵

- `TERMINAL = {RESOLVED, FALSE_POSITIVE, DUPLICATE, OVERRIDDEN}`；`NON_TERMINAL = {OPEN, ACKNOWLEDGED, IN_PROGRESS, PENDING_REVIEW}`。
- 迁移必须来自下表；其它一律 1000（`当前状态 {from} 不允许动作 {action}`），事务不提交。

| action | 允许 from | to | 权限 | 必填/校验 | 其它写入 |
|---|---|---|---|---|---|
| `ACKNOWLEDGE` | OPEN、ACKNOWLEDGED、IN_PROGRESS、PENDING_REVIEW（仅追加知悉人，不改状态） | OPEN→ACKNOWLEDGED；其余保持 | `ALERT_DISPOSE` | — | disposition；outbox `ALERT.ACKED`；audit_log `ALERT_ACKNOWLEDGE` |
| `CLAIM` | OPEN、ACKNOWLEDGED、IN_PROGRESS | 不变 | `ALERT_DISPOSE` | `owner` 为空或 == operator，否则 1000（用 ASSIGN） | `owner=operator`；disposition `to_owner`；outbox `ALERT.DISPOSITIONED`；audit |
| `ASSIGN` | OPEN、ACKNOWLEDGED、IN_PROGRESS | 不变 | `ALERT_DISPOSE` | `owner` 非空（≤64） | `owner=body.owner`；`to_owner`；outbox `ALERT.DISPOSITIONED`；audit |
| `START` | OPEN、ACKNOWLEDGED | IN_PROGRESS | `ALERT_DISPOSE` | 无 owner 时 `owner=operator` | `status_changed_at=NOW(3)`；disposition；outbox `ALERT.DISPOSITIONED`；audit |
| `COMMENT` | 任意（含终态） | 不变 | `ALERT_DISPOSE` | `note` 非空 ≤1000 | 仅 disposition + audit（outbox 不发，避免噪音——可在实现统一发 DISPOSITIONED；此处固定「不发」） |
| `ESCALATE` | 非终态（含 PENDING_REVIEW） | 不变 | `ALERT_DISPOSE` | `reason`（可用 note）非空 | `escalated=1, escalated_at=NOW(3)`；disposition；outbox `ALERT.DISPOSITIONED`；audit |
| `REQUEST_RECHECK` | 非终态 | 不变 | `ALERT_DISPOSE` | `note` 非空 | disposition；outbox `ALERT.DISPOSITIONED`；audit |
| `REQUEST_CLOSE` | OPEN、ACKNOWLEDGED、IN_PROGRESS | 若需复核 → PENDING_REVIEW；否则 → `closeResult` | `ALERT_DISPOSE`；`closeResult=OVERRIDDEN` 还需 `RISK_OVERRIDE` | `closeResult ∈ {RESOLVED,FALSE_POSITIVE,DUPLICATE,OVERRIDDEN}`、`reason` 非空 ≤500、`basis` 非空 ≤500；`DUPLICATE` 需 `duplicateOfAlertId` 存在且 ≠ 自己 | 直接关闭：`status/close_*/closed_by/closed_at/status_changed_at`；待复核：`status=PENDING_REVIEW` + `pending_review_*`；disposition；outbox（直接→`ALERT.CLOSED`，待复核→`ALERT.DISPOSITIONED`）；audit（OVERRIDDEN→`ALERT_OVERRIDE`） |
| `REVIEW_CLOSE` | PENDING_REVIEW | APPROVE → `pending_review_result`；REJECT → `pending_review_from_status` | `ALERT_CLOSE_REVIEW` | `reviewDecision ∈ {APPROVE,REJECT}`；`operator != pending_review_by`；REJECT 需要 `reviewNote` 非空 | 批准：写 `close_result/close_reason/close_basis/closed_by(=复核人)/closed_at/reviewer/reviewed_at/review_note`、清 pending；驳回：写 `reviewer/reviewed_at/review_note`、`status=回退状态`、清 pending（不回写 close_*）；disposition result=decision；outbox（批准→`ALERT.CLOSED`，驳回→`ALERT.DISPOSITIONED`）；audit |
| `WITHDRAW_CLOSE_REQUEST` | PENDING_REVIEW | `pending_review_from_status` | `ALERT_DISPOSE` | — | 清 `pending_review_*`；disposition；outbox `ALERT.DISPOSITIONED`；audit |
| `SUPPRESS` | 任意 | 不变 | `ALERT_DISPOSE`；**HIGH/CRITICAL 需 `RISK_OVERRIDE`** | `reason` 非空 ≤500；`suppressedUntil` ISO，须 `now < until ≤ now+72h` | 插入 `alert_suppression`（suppressed_from=now, alert_id=当前 alert）；更新 `realtime_alert.suppressed_until`；disposition `override_flag`（高等级=1）`suppression_id`；outbox `ALERT.DISPOSITIONED`；audit（高等级→`ALERT_SUPPRESS_OVERRIDE`，否则 `ALERT_SUPPRESS`） |
| `REVOKE_SUPPRESSION` | 任意 | 不变 | 同 SUPPRESS（按当前告警级别） | `suppressionId` 必须属于该告警且未撤销 | `alert_suppression.revoked_at/by/reason`；重算 `realtime_alert.suppressed_until`（=该 dedupe_key 未撤销且未过期抑制的最大 until，无则 NULL）；disposition；outbox `ALERT.DISPOSITIONED`；audit |

- **复核触发**：`requiresSecondReview = rule.close_requires_second_review == 1 || closeResult == OVERRIDDEN`。首版 `close_requires_second_review` = HIGH/CRITICAL 为 1、MEDIUM 为 0；`OVERRIDDEN` 无论级别都复核（更严）。
- `ACKNOWLEDGE` 在 `PENDING_REVIEW` 是否允许：允许（只追加知悉人，不改状态）—— 这是唯一在 PENDING_REVIEW 可用的非复核写动作（另有 COMMENT）。`CLAIM/ASSIGN/START/REQUEST_CLOSE` 在 PENDING_REVIEW 不允许。
- `SUPPRESS` / `REVOKE_SUPPRESSION` / `COMMENT` 在终态也可执行（用于关闭后抑制复发/备注），但不改变终态。
- `OVERRIDDEN` 只能由 `REQUEST_CLOSE(closeResult=OVERRIDDEN)` 产生；`REVIEW_CLOSE(APPROVE)` 通过后落 `closed_by=复核人`，`override_flag=1`；`close_reason/close_basis` 必填（校验同 REQUEST_CLOSE）。
- **状态快照与 seq（v1.1）**：每条 disposition（含 COMMENT/CLAIM/ASSIGN/ESCALATE/SUPPRESS 等非状态动作）都写 `to_status`=动作后有效状态、`state_after_json`=动作后状态快照（§2.5）、`seq` 由 MySQL 自增（as-of 排序/并列时间 tie-break）。REOPEN 把 owner/escalated/pendingReview/closed 清空，同样通过 `state_after_json` 的显式空值表达，不依赖 `to_owner` 推断。
- **「转人工业务流程」等动作映射（阶段计划对照）**：`REQUEST_RECHECK` = 请求重新对账/复核原始流水（只记录请求，不自动执行）；「跳转改单 / 撤单 / 冲销」= B1 不新增业务写接口，FE-6 用 `subjectType/subjectId`（orderId/fillId/entryId）跳转既有交易/凭证页面，用户在该页面再次确认（B1 不写业务表）；「转研究 / 转决策卡」延后至 PHASE3-06+，不在 B1 动作集；添加备注=`COMMENT`；升级=`ESCALATE`（不自动通知）；认领/分派=`CLAIM`/`ASSIGN`；抑制=`SUPPRESS`。明确不做：一键修账、强制账实平衡、自动平仓、删除告警。

### 5.2 事务、幂等与并发

```text
POST dispositions(alertId, req, headers):
  operator = X-User-Name；缺 → 1000 "缺少 X-User-Name"
  roles = X-User-Roles；按 action 校验（§5.1）；缺 → 1000 无权限文案
  req.requestId 必填（trim 非空，<=64），否则 1000
  BEGIN;
    alert = SELECT * FROM realtime_alert WHERE alert_id=? FOR UPDATE;   -- 不存在 → 1000 "告警不存在: <id>"
    existing = SELECT * FROM alert_disposition WHERE alert_id=? AND request_id=?;
    if existing != null: COMMIT; return {status: alert.status, disposition: existing, idempotent: true}
    validate(action, alert.status, alert, req, rule)； // 非法 → rollback + 1000
    applyTransition(alert, req) → 新状态/字段 + stateAfter 快照；
    INSERT alert_disposition(..., to_status=stateAfter.status, state_after_json=stateAfter)； -- seq 自增；用 generated key / LAST_INSERT_ID() 取回（不应用层算）
    UPDATE realtime_alert SET ... , lock_version=lock_version+1 WHERE alert_id=?;
    （若 SUPPRESS）INSERT alert_suppression；更新 suppressed_until；
    INSERT alert_event_outbox（event_id=AEV:<alertId>:DISP:<dispositionId>，ON DUPLICATE KEY UPDATE event_id=event_id）；
    INSERT audit_log(operation=ALERT_*, operator, entity_type=REALTIME_ALERT, entity_id=alertId, detail=截断 500)；
  COMMIT;
  return {alertId, status: 新状态, disposition, idempotent:false}
```

- `FOR UPDATE` 锁告警行：并发处置/复核串行化；两个复核人同时点 → 第二个读到已非 PENDING_REVIEW → 1000，不会重复关闭（事务回滚）。
- `requestId` 已存在：直接返回原 `alert_disposition` 行（HTTP 200 / resultCode 0，`idempotent=true`），不再校验 payload 是否一致（幂等键语义由客户端保证；建议客户端用 UUID）。若同一 requestId 用于不同 action → 仍返回原记录（不重复副作用）。
- `lock_version` 仅作审计/乐观参考（写时 +1）；并发控制由行锁承担。
- 事务失败全部回滚（含 outbox/audit_log），接口返回 1000 与可读 message。

### 5.3 第二人复核（字段与流程）

1. 申请人 `REQUEST_CLOSE` → 告警：`status=PENDING_REVIEW`、`status_changed_at=now`、`pending_review_by=operator`、`pending_review_at=now`、`pending_review_action=OVERRIDE|REQUEST_CLOSE`、`pending_review_result=closeResult`、`pending_review_reason/basis`、`pending_review_duplicate_of`、`pending_review_from_status=原状态`；`close_*` 仍为空。
2. 同人 `REVIEW_CLOSE` → 1000 `复核人不能是申请人`；无 `ALERT_CLOSE_REVIEW` → 1000。
3. `REVIEW_CLOSE(APPROVE)`：终态=`pending_review_result`；`closed_by=reviewer`、`closed_at=now`、`close_result/reason/basis` 从 pending 复制；`reviewer`、`reviewed_at=now`、`review_note=req.reviewNote`（可空）；清空 pending 字段（`pending_review_*` 8 个置 NULL）；`override_flag` 写 disposition（result=APPROVE，OVERRIDDEN 时 override_flag=1）。
4. `REVIEW_CLOSE(REJECT)`：`reviewer`、`reviewed_at`、`review_note`（必填）写入；`status=pending_review_from_status`、`status_changed_at=now`；清空 pending 字段；disposition result=REJECT；`close_*` 不变（仍为空）。
5. `WITHDRAW_CLOSE_REQUEST`：允许在 PENDING_REVIEW；`status=pending_review_from_status`；清空 pending；disposition；不要求是原申请人（持 ALERT_DISPOSE 即可，review 记录 operator）。
6. `APPROVE` 时点校验 `pending_review_duplicate_of` 仍存在（DUPLICATE 场景，防止期间被删——告警不删除，恒成立）。

### 5.4 覆盖风控（`OVERRIDDEN` 与 HIGH/CRITICAL 抑制）

- `REQUEST_CLOSE(closeResult=OVERRIDDEN)`：`AlertPermission.require(roles, "RISK_OVERRIDE")`（即使有 `ALERT_DISPOSE` 也不够）；`reason` 与 `basis` 必须（≥1 字符，trim）。进入 PENDING_REVIEW（无论级别），`pending_review_action=OVERRIDE`、`disposition.override_flag=1`；批准后终态 `OVERRIDDEN`、`disposition.result=APPROVE`、`override_flag=1`、audit_log `ALERT_OVERRIDE`。
- HIGH/CRITICAL `SUPPRESS`：需要 `RISK_OVERRIDE`（不是 `ALERT_DISPOSE`）；`alert_disposition.override_flag=1`；`audit_log.operation=ALERT_SUPPRESS_OVERRIDE`。
- 普通 `ALERT_DISPOSE` 用户调用 `OVERRIDDEN` 或高等级 `SUPPRESS` → 1000「无权限: 需要权限 RISK_OVERRIDE…」。
- `overridden`（view model）= `status == OVERRIDDEN`；summary 单列 `overridden` 计数，不计入 `resolved`；`override_flag` 也在 disposition 输出。
- 覆盖不改变规则/业务数据；后续命中按去重/重开逻辑仍可再次产生告警（见总体设计 §6.7）。

### 5.5 抑制的具体实现

- `SUPPRESS` 时：先校验 `now < until ≤ now + 72h`；`INSERT alert_suppression(suppression_id, dedupe_key=alert.dedupe_key, alert_id, rule_code, subject_type, subject_id, suppressed_from=now, suppressed_until=until, reason, operator)`；`realtime_alert.suppressed_until = GREATEST(COALESCE(suppressed_until, until), until)`（仅计有效抑制）；disposition 的 `suppression_id` 记新 id；`override_flag = (severity in HIGH,CRITICAL)`。
- `REVOKE_SUPPRESSION`：`UPDATE alert_suppression SET revoked_at=NOW(3), revoked_by=?, revoke_reason=? WHERE suppression_id=? AND alert_id=? AND revoked_at IS NULL`（0 行 → 1000）；`realtime_alert.suppressed_until = (SELECT MAX(suppressed_until) FROM alert_suppression WHERE dedupe_key=? AND revoked_at IS NULL AND suppressed_until > NOW(3))`（可为 NULL）；disposition（to_status 不变）；outbox `ALERT.DISPOSITIONED`；audit。
- 过期抑制自动失效（查询条件 `suppressed_until > NOW(3)`）；无需清理任务；`realtime_alert.suppressed_until` 在过期后由读接口视作不生效（`suppressedUntil` 仍返回原值？可由后端在读取时判断是否 > now；在 `SUPPRESS` 操作时会重算）。为简化：API 输出 `suppressedUntil` 原值，前端按时间判断有效；后端 `AlertSuppressionEffective` 计算。
- 抑制与告警状态：不改；已关闭告警仍 `RESOLVED` 等，只是不再重开/新建（直到到期）。
- **抑制命中（sink 侧，v1.1 统一口径）**：有效抑制存在时 `DedupePlanner` 返回 `SUPPRESSED`（**优先于**活跃累计/重开/新建）；`AlertSink` 插入 occurrence 时把 `observed_json.suppressed=true`，累计 occurrence_count/last_seen 等，但不改状态、不写 disposition、**不写任何 outbox**（含 ALERT.UPDATED）。抑制结束后的下一次命中恢复 ACCUMULATE_ACTIVE/REOPEN/NEW。

### 5.6 `audit_log` 镜像与 outbox 事件

| 动作 | audit_log.operation | outbox event_type |
|---|---|---|
| REQUEST_CLOSE（直接，非复核） | `ALERT_REQUEST_CLOSE`（若 OVERRIDDEN 用 `ALERT_OVERRIDE`） | `ALERT.CLOSED` |
| REQUEST_CLOSE（转复核） | `ALERT_REQUEST_CLOSE`（若 OVERRIDDEN 用 `ALERT_OVERRIDE`） | `ALERT.DISPOSITIONED` |
| REVIEW_CLOSE APPROVE | `ALERT_REVIEW_CLOSE`（OVERRIDDEN 用 `ALERT_OVERRIDE`） | `ALERT.CLOSED` |
| REVIEW_CLOSE REJECT | `ALERT_REVIEW_CLOSE` | `ALERT.DISPOSITIONED` |
| ACKNOWLEDGE | `ALERT_ACKNOWLEDGE` | `ALERT.ACKED` |
| 其它用户动作（CLAIM/ASSIGN/START/ESCALATE/REQUEST_RECHECK/WITHDRAW/SUPPRESS/REVOKE） | `ALERT_<ACTION>`（高等级 SUPPRESS 用 `ALERT_SUPPRESS_OVERRIDE`） | `ALERT.DISPOSITIONED` |
| COMMENT | `ALERT_COMMENT` | 不发 |
| 系统 CREATED / REOPENED（Flink sink） | 不写 audit_log（记 ledger；disposition 已有） | `ALERT.RAISED` / `ALERT.UPDATED` |

- `audit_log` 由 quant 的 mapper 直接 `INSERT INTO audit_log(operation, operator, entity_type, entity_id, detail) VALUES(...)`（与 trade 模块同模式；`audit_log.detail` 为 varchar(500)）。entity_type 统一 `REALTIME_ALERT`，entity_id=alertId。
- outbox 的 payload 在写入前组装（含更新后的 status/occurrenceCount）；`event_id=AEV:<alertId>:DISP:<dispositionId>`；用 `INSERT ... ON DUPLICATE KEY UPDATE event_id=event_id`（仅 duplicate-key 幂等，§4.8.1）。由 `AlertEventRelay` 异步发送（§2.8）。

### 5.7 `allowedActions` 计算（后端唯一判定，前端仅展示）

返回 `[{action, allowed, reason}]`（详情）或 `allowedActions: [action 名称…]`（列表，仅 allowed=true）：

| action | allowed 条件（除权限） |
|---|---|
| ACKNOWLEDGE | 非终态（PENDING_REVIEW 也可） && ALERT_DISPOSE |
| CLAIM | 非终态 && (owner==null \|\| owner==operator) && 非 PENDING_REVIEW && ALERT_DISPOSE |
| ASSIGN | 非终态 && 非 PENDING_REVIEW && ALERT_DISPOSE |
| START | status ∈ {OPEN,ACKNOWLEDGED} && ALERT_DISPOSE |
| COMMENT | ALERT_DISPOSE |
| ESCALATE | 非终态 && ALERT_DISPOSE |
| REQUEST_RECHECK | 非终态 && ALERT_DISPOSE |
| REQUEST_CLOSE | status ∈ {OPEN,ACKNOWLEDGED,IN_PROGRESS} && ALERT_DISPOSE（OVERRIDDEN 需 RISK_OVERRIDE，单独标注） |
| REVIEW_CLOSE | status==PENDING_REVIEW && ALERT_CLOSE_REVIEW && operator != pending_review_by |
| WITHDRAW_CLOSE_REQUEST | status==PENDING_REVIEW && ALERT_DISPOSE |
| SUPPRESS | ALERT_DISPOSE（HIGH/CRITICAL 需 RISK_OVERRIDE） |
| REVOKE_SUPPRESSION | 同 SUPPRESS && 存在未撤销抑制 |

- `OVERRIDDEN` 作为 `REQUEST_CLOSE` 的一个 `closeResult` 存在，不出现在 action 名称中；详情响应单独返回 `overrideAllowed = has RISK_OVERRIDE`（或者 allowedActions 中 REQUEST_CLOSE 的 reason 包含受限说明）。实现建议：`allowedActions` 里对每个 action 给所有允许性；同时在 `permissions` 字段返回 `{alertView, alertDispose, alertCloseReview, riskOverride}` 供前端决定是否显示「覆盖」入口。
- 拒绝原因（reason，给 UI 用）：`需要权限 ALERT_DISPOSE`、`需要权限 ALERT_CLOSE_REVIEW`、`需要权限 RISK_OVERRIDE`、`当前状态不允许`、`无活跃抑制` 等。

---
## 六、API 契约（`hakira-ledger-quant`，经 gateway 9000，前缀 `/quant/realtime`）

### 6.1 通用约定

- 服务：`hakira-ledger-quant`（9045）；网关 `/quant/**` 已路由（无需改 gateway）；鉴权 JWT + `X-User-Roles` / `X-User-Name`（gateway 注入）。
- 权限：每个端点先 `AlertPermission.require(roles, <perm>)`（与 `QuantPermission` 同实现，错误文案同格式）；缺权限 → `resultCode=1, errorCode=1000`。
- 响应：`Result<T>` = `{ "resultCode": 0, "errorCode": null, "errorInfo": null, "data": ... }`；业务失败 `resultCode=1, errorCode="1000", errorInfo="<message>"`。
- 时间：ISO-8601 带 `+08:00`（如 `2026-12-26T14:31:02.123+08:00`）；日期参数 `yyyy-MM-dd` 按 Asia/Shanghai 日界解释；`asOf` 也接受 `yyyy-MM-dd HH:mm:ss`。
- 列表参数：`limit` 默认 20（1–100，越界 → 1000）；`offset` 默认 0（≥0）；`total` 为真实 COUNT；不分页假数据。列表按 `severity`（CRITICAL→HIGH→MEDIUM→LOW）、`lastSeenAt` 降序、`alertKey` 升序。
- 时间范围：`from`（含）/`to`（不含）按「首次可见时间」（`firstSeenAt`/legacy `first_seen|created_at`）。
- **无 DELETE / 无批量关闭 / 无自动重试/重放 HTTP 接口**（运维动作走 `realtime-ops.sh`）。
- 错误文案（示例）：`无权限: 需要权限 ALERT_VIEW（请重新登录以刷新权限）`、`缺少 X-User-Name`、`告警不存在: <id>`、`当前状态 OPEN 不允许动作 REVIEW_CLOSE`、`关闭告警必须填写 closeResult、reason、basis`、`复核人不能是申请人`、`抑制期限必须大于当前时间且不超过 72 小时`、`该告警来自旧表（只读），不通过本接口处置`、`asOf 不能晚于当前时间 + 60s`。
- 参数校验失败、非法枚举、格式错误统一 1000，不返回 500。

### 6.2 端点清单

| 方法 + 路径 | 权限 | 说明 |
|---|---|---|
| `GET /quant/realtime/alerts` | `ALERT_VIEW` | 统一只读列表（REALTIME + legacy），参数/字段见 §6.4 / §6.3 |
| `GET /quant/realtime/alerts/summary` | `ALERT_VIEW` | 摘要计数（§6.5） |
| `GET /quant/realtime/alerts/{alertId}` | `ALERT_VIEW` | 实时告警详情（仅 `ALT-`；§6.6） |
| `GET /quant/realtime/alerts/{alertId}/evidence` | `ALERT_VIEW` | 证据链（§6.7 / §7） |
| `GET /quant/realtime/rules` | `ALERT_VIEW` | 规则目录及版本/阈值/窗口（§6.8） |
| `GET /quant/realtime/eval-skips` | `ALERT_VIEW` | 未评估/超窗迟到记录（§6.9） |
| `POST /quant/realtime/alerts/{alertId}/dispositions` | 按 action（§5.1） | 追加处置（§6.10）；`requestId` 幂等 |

### 6.3 统一列表项视图模型（§6.4 的 `items[]`）

| 字段 | 类型 | REALTIME | LEGACY_AUDIT_FINDING | LEGACY_RISK_ALERT |
|---|---|---|---|---|
| `alertKey` | string | = alertId (`ALT-…`) | `LEGACY_AUDIT:<findingId>` | `LEGACY_RISK:<alertId>` |
| `alertId` | string | `ALT-…` | `findingId` | `alertId`（旧 id） |
| `source` | enum | `REALTIME` | `LEGACY_AUDIT_FINDING` | `LEGACY_RISK_ALERT` |
| `ruleCode` | string | `rule_code` | `rule_code` | `rule_type` |
| `ruleName` | string | `alert_rule.rule_name` | `rule_name` | 映射（`STOP_LOSS→止损` 等；缺失用 ruleCode） |
| `ruleVersion` | string/null | 有 | null | null |
| `family` | string/null | 有 | null | null |
| `severity` | string | 有 | `severity` | `severity` |
| `status` | string | 八态 | `OPEN/ACKNOWLEDGED/FALSE_POSITIVE/RESOLVED` | `OPEN/ACKNOWLEDGED` |
| `rawStatus` | string | 同 status | 旧值 `OPEN/ACK/FALSE_POSITIVE/RESOLVED` | 旧值 `OPEN/ACKED` |
| `title` | string | `title` | `rule_name` | `rule_type` + 标的（`message` 截断） |
| `summary` | string/null | `summary` | `detail` | `message` |
| `subjectType` / `subjectId` | string | 有 | `entity_type` / `entity_id` | `PORTFOLIO` / `portfolio_id` |
| `accountId` / `code` | string/null | 有 | null / null | `account_id` / `code` |
| `orderId` / `fillId` / `entryId` | string/null | 有（若规则主体涉及） | null（`entity_type=TRADE_FILL` 时 `fillId=entity_id`；`JOURNAL_ENTRY` 时 `entryId=entity_id`） | null |
| `owner` | string/null | `owner` | null | null |
| `dueAt` | string/null | `due_at` | null | null |
| `overdue` | boolean | `status 非终态 && now>due_at` | false | false |
| `firstSeenAt` | string | `first_seen_at` | `first_seen` | `created_at` |
| `firstPublishedAt` / `firstReceivedAt` | string/null | 有（创建时首个 occurrence 的 published/received） | null | null |
| `origin` | string/null | `LIVE` / `REPLAY`（首次来源，仅展示，不控制可见性） | null | null |
| `hasLiveOccurrence` | boolean/null | 是否存在任何 LIVE occurrence（默认列表/摘要可见性依据） | null | null |
| `lastSeenAt` | string/null | `last_seen_at` | `last_seen` | null |
| `occurrenceCount` | int/null | `occurrence_count` | **null（未知）** | **null（未知）** |
| `repeatCount` | int/null | max(0, occurrenceCount−1) | null | null |
| `reopenCount` | int | `reopen_count` | null | null |
| `dataAsOf` | string | `data_cutoff`（无则 `last_seen_at`） | `last_seen` | `created_at` |
| `actualImpact` / `potentialImpact` | object/null | 有（null=未知） | null | null |
| `expected` / `actual` | object/null | 有 | null | `{metricValue, limitValue, tradeDate}` 或 null |
| `escalated` | boolean | `escalated==1` | false | false |
| `overridden` | boolean | `status==OVERRIDDEN` | false | false |
| `suppressedUntil` | string/null | 有效/最近抑制到期 | null | null |
| `legacyReadOnly` | boolean | false | true | true |
| `superseded` | boolean | false | 规则被接管时 true | false |
| `legacyAsOfLimited` | boolean | false | true（asOf 时） | true（asOf 时） |
| `allowedActions` | string[] | allowed=true 的 action 名 | [] | [] |
| `legacy` | object/null | null | 原 finding 行关键字段（findingId, ruleCode, entityType, entityId, status, ackBy, ackTime, ackNote, firstSeen, lastSeen） | 原 risk_alert 行关键字段（alertId, portfolioId, accountId, code, ruleType, status, message, metricValue, limitValue, tradeDate, createdAt, ackedAt, ackedBy） |

- 所有 legacy 行的 `occurrenceCount/repeatCount/owner/dueAt/lastSeenAt` 未知 = null，不写 0。
- `allowedActions` 在列表仅返回字符串数组（allowed 的动作）；详情返回带 `{action,allowed,reason}` 的完整数组（§6.6）。

### 6.4 `GET /quant/realtime/alerts`

查询参数：

| 参数 | 说明 |
|---|---|
| `source` | `ALL`（默认）/ `REALTIME` / `LEGACY_AUDIT_FINDING` / `LEGACY_RISK_ALERT` |
| `status` | 逗号分隔的规范状态：`OPEN,ACKNOWLEDGED,IN_PROGRESS,PENDING_REVIEW,RESOLVED,FALSE_POSITIVE,DUPLICATE,OVERRIDDEN` |
| `severity` | 逗号分隔：`CRITICAL,HIGH,MEDIUM,LOW` |
| `ruleCode` | 精确匹配 |
| `accountId` / `code` | 精确匹配 |
| `owner` | 精确匹配（仅 realtime；不提供未分配筛选） |
| `overdue` | `true` 只返回 overdue；`false` 只返回非 overdue |
| `from` / `to` | 首次可见时间范围（`from` 含，`to` 不含） |
| `includeSuperseded` | 默认 false；true 时 `source=ALL` 也包含被接管规则的旧 finding |
| `includeReplay` | 默认 false：REALTIME 仅返回存在任何 LIVE occurrence 的告警（`has_live_occurrence=1`）；true 时包含回填专用（无 LIVE occurrence）告警 |
| `origin` | 可选 `LIVE` / `REPLAY`（按**首次来源**附加过滤，**不改变可见性**；默认可见性由 has_live_occurrence 决定） |
| `asOf` | 只读时点（§6.11） |
| `limit` / `offset` | 默认 20 / 0 |

`source=ALL` 默认组合：所有 `REALTIME` 中**存在任何 LIVE occurrence** 的告警（`has_live_occurrence=1`；纯回填 `has_live_occurrence=0` 默认不返回，`includeReplay=true` 才含）+ 非 superseded 的 `LEGACY_AUDIT_FINDING` + 全部 `LEGACY_RISK_ALERT`。`source=LEGACY_AUDIT_FINDING` 时默认包含 superseded（显式要求旧源）；`includeSuperseded=true` 使 ALL 也含 superseded。

响应示例（节选）：
```json
{ "resultCode": 0, "errorCode": null, "errorInfo": null, "data": {
  "items": [
    { "alertKey": "ALT-20261226143102-ab12cd", "alertId": "ALT-20261226143102-ab12cd", "source": "REALTIME",
      "ruleCode": "BIG_AMOUNT", "ruleName": "大额成交", "ruleVersion": "1.0", "family": "TRADE_FLOW",
      "severity": "MEDIUM", "status": "OPEN", "rawStatus": "OPEN",
      "title": "大额成交：FILL-20261226-001", "summary": "成交金额 1200000.00 ≥ 阈值 1000000",
      "subjectType": "TRADE_FILL", "subjectId": "FILL-20261226-001",
      "accountId": "SIM-001", "code": "600000", "orderId": "ORD-1", "fillId": "FILL-20261226-001", "entryId": null,
      "owner": null, "dueAt": "2026-12-27T14:31:03.000+08:00", "overdue": false,
      "firstSeenAt": "2026-12-26T14:31:03.000+08:00", "lastSeenAt": "2026-12-26T14:31:03.000+08:00",
      "origin": "LIVE", "hasLiveOccurrence": true, "firstPublishedAt": "2026-12-26T14:31:02.300+08:00", "firstReceivedAt": "2026-12-26T14:31:02.510+08:00",
      "occurrenceCount": 1, "repeatCount": 0, "reopenCount": 0,
      "dataAsOf": "2026-12-26T14:31:02.900+08:00",
      "actualImpact": {"type":"EXPOSURE","amount":"1200000.00","currency":"CNY","description":"单笔成交金额（已发生）"},
      "potentialImpact": null,
      "expected": {"threshold":"1000000","comparator":">="},
      "actual": {"amount":"1200000.00","code":"600000","side":"BUY"},
      "escalated": false, "overridden": false, "suppressedUntil": null,
      "legacyReadOnly": false, "superseded": false, "legacyAsOfLimited": false,
      "allowedActions": ["ACKNOWLEDGE","CLAIM","ASSIGN","START","COMMENT","ESCALATE","REQUEST_RECHECK","REQUEST_CLOSE","SUPPRESS"],
      "legacy": null },
    { "alertKey": "LEGACY_AUDIT:ST-abc123", "alertId": "ST-abc123", "source": "LEGACY_AUDIT_FINDING",
      "ruleCode": "CROSS_PERIOD", "ruleName": "成交与凭证跨期", "ruleVersion": null, "family": null,
      "severity": "MEDIUM", "status": "OPEN", "rawStatus": "OPEN",
      "title": "成交与凭证跨期", "summary": "成交日 2026-12-25 与凭证日 2026-11-30 跨期",
      "subjectType": "TRADE_FILL", "subjectId": "FILL-OLD-1", "accountId": null, "code": null,
      "orderId": null, "fillId": "FILL-OLD-1", "entryId": null,
      "owner": null, "dueAt": null, "overdue": false,
      "firstSeenAt": "2026-12-26T10:00:00.000+08:00", "lastSeenAt": "2026-12-26T10:05:00.000+08:00",
      "origin": null, "hasLiveOccurrence": null, "firstPublishedAt": null, "firstReceivedAt": null,
      "occurrenceCount": null, "repeatCount": null, "reopenCount": null,
      "dataAsOf": "2026-12-26T10:05:00.000+08:00", "actualImpact": null, "potentialImpact": null,
      "expected": null, "actual": null, "escalated": false, "overridden": false, "suppressedUntil": null,
      "legacyReadOnly": true, "superseded": false, "legacyAsOfLimited": false, "allowedActions": [],
      "legacy": {"findingId":"ST-abc123","ruleCode":"CROSS_PERIOD","entityType":"TRADE_FILL","entityId":"FILL-OLD-1","status":"OPEN"} }
  ],
  "limit": 20, "offset": 0, "total": 2, "asOf": null, "generatedAt": "2026-12-26T14:31:10.000+08:00"
} }
```

### 6.5 `GET /quant/realtime/alerts/summary`

可选 `asOf`（同 §6.11）、`includeReplay`（默认 false；排除无 LIVE occurrence 的实时告警，并返回 `realtime.replayExcluded`）。响应示例：
```json
{ "resultCode": 0, "data": {
  "generatedAt": "2026-12-26T14:31:10.000+08:00", "asOf": null,
  "realtime": {
    "active": 5, "open": 3, "acknowledged": 1, "inProgress": 0, "pendingReview": 1,
    "overdue": 2, "unacknowledged": 4, "escalated": 1,
    "bySeverity": {"CRITICAL": 0, "HIGH": 2, "MEDIUM": 3, "LOW": 0},
    "resolved": 10, "overridden": 1, "replayExcluded": 0
  },
  "legacy": {"auditFindingOpen": 4, "riskAlertOpen": 2, "supersededExcluded": 3},
  "byRule": [ {"ruleCode":"BIG_AMOUNT","ruleName":"大额成交","active":2,"overdue":1} ],
  "oldestUnhandled": [ {"alertKey":"ALT-...","severity":"HIGH","status":"OPEN","firstSeenAt":"...","overdue":true} ]
} }
```

- 计数口径：`active` = REALTIME 非终态（含 PENDING_REVIEW）；`unacknowledged` = active 中尚无 ACKNOWLEDGE 处置的（可用 disposition 或 occurrence ≤ now 判断）；`overdue` = 非终态且 due_at < now；`resolved`= status=RESOLVED；`overridden`=status=OVERRIDDEN。`legacy.auditFindingOpen` = 未被接管且 status=OPEN 的旧 finding（不含 superseded）；`legacy.riskAlertOpen` = risk_alert status=OPEN。**默认实时计数口径（v1.2）：仅 `has_live_occurrence=1`（存在任何 LIVE occurrence）的告警；`realtime.replayExcluded` = 被排除的纯回填实时告警数（has_live_occurrence=0）；`includeReplay=true` 时纳入计数且 replayExcluded 不变。**
- 失败：任何子查询失败 → 1000（不让单类降级）；FE-6 可整体重试。

### 6.6 `GET /quant/realtime/alerts/{alertId}`

- 仅接受实时告警 `ALT-…`；其它（含 legacy id / LEGACY_ 前缀）→ 1000 `告警不存在或非实时告警: <id>`（legacy 详情请用旧接口/旧页面，`legacyReadOnly=true`）。
- 查询参数：`asOf`（§6.11，可选）；`occurrenceLimit`（默认 20，1–100；按 `visible_at` 降序取最近 N 条；总数看 `occurrenceCount`）。

响应 `data` 字段：`alertKey, alertId, source, origin, hasLiveOccurrence, firstPublishedAt, firstReceivedAt, dedupeKey, ruleCode, ruleName, ruleVersion, family, severity, status, rawStatus, statusChangedAt, title, summary, subjectType, subjectId, accountId, code, orderId, fillId, entryId, owner, dueAt, overdue, escalated, escalatedAt, overridden, firstSeenAt, firstEventAt, lastSeenAt, lastEventAt, occurrenceCount, repeatCount, reopenCount, dataCutoff, evidenceAsOf, dataAsOf, expected, actual, actualImpact, potentialImpact, suppressedUntil, acknowledgedBy, acknowledgers[], pendingReview, closed, occurrences[], dispositions[], suppressions[], permissions, allowedActions[], legacyReadOnly=false`。

```json
{ "resultCode": 0, "data": {
  "alertKey": "ALT-...", "alertId": "ALT-...", "source": "REALTIME",
  "dedupeKey": "BIG_AMOUNT@1.0|TRADE_FILL:FILL-1",
  "ruleCode": "BIG_AMOUNT", "ruleName": "大额成交", "ruleVersion": "1.0", "family": "TRADE_FLOW",
  "severity": "MEDIUM", "status": "OPEN", "rawStatus": "OPEN", "statusChangedAt": "...",
  "title": "大额成交：FILL-1", "summary": "...",
  "subjectType": "TRADE_FILL", "subjectId": "FILL-1", "accountId": "SIM-001", "code": "600000",
  "orderId": "ORD-1", "fillId": "FILL-1", "entryId": null,
  "owner": null, "dueAt": "...", "overdue": false, "escalated": false, "escalatedAt": null, "overridden": false,
  "firstSeenAt": "...", "firstEventAt": "...", "lastSeenAt": "...", "lastEventAt": "...",
  "origin": "LIVE", "hasLiveOccurrence": true, "firstPublishedAt": "...", "firstReceivedAt": "...",
  "occurrenceCount": 1, "repeatCount": 0, "reopenCount": 0,
  "dataCutoff": "...", "evidenceAsOf": "...", "dataAsOf": "...",
  "expected": {"threshold":"1000000","comparator":">="},
  "actual": {"amount":"1200000.00","code":"600000","side":"BUY"},
  "actualImpact": {"type":"EXPOSURE","amount":"1200000.00","currency":"CNY","description":"..."},
  "potentialImpact": null, "suppressedUntil": null,
  "acknowledgedBy": null, "acknowledgers": [],
  "pendingReview": null,
  "closed": null,
  "occurrenceLimit": 20,
  "occurrences": [ {"occurrenceId":"AOC-...","eventId":"EVT-...","occurredAt":"...","publishedAt":"...","receivedAt":"...","detectedAt":"...","visibleAt":"...",
                    "lateArrival":false,"isReplay":false,"windowStart":null,"windowEnd":null,"observed":{...}} ],
  "dispositions": [ {"dispositionId":"ADP-...","action":"CREATED","fromStatus":null,"toStatus":"OPEN",
                     "result":null,"reason":null,"basis":null,"note":null,"operator":"system","createdAt":"...",
                     "overrideFlag":false,"requestId":null,"suppressionId":null,"duplicateOfAlertId":null,"toOwner":null} ],
  "suppressions": [],
  "permissions": {"alertView":true,"alertDispose":true,"alertCloseReview":false,"riskOverride":false},
  "allowedActions": [ {"action":"ACKNOWLEDGE","allowed":true,"reason":null},
                      {"action":"REVIEW_CLOSE","allowed":false,"reason":"当前状态不允许"} ],
  "legacyReadOnly": false
} }
```

- `pendingReview`（PENDING_REVIEW 时）：`{requestedBy, requestedAt, action, closeResult, reason, basis, duplicateOfAlertId}`；否则 null。
- `closed`（终态时）：`{result, reason, basis, by, at, reviewer, reviewedAt, reviewNote}`；否则 null。
- `acknowledgers`: 从 disposition 的 ACKNOWLEDGE 记录聚合 `[{operator, at}]`；`acknowledgedBy` = 最近一个。
- `occurrences[].observed` = `observed_json`（原样）；`occurrences[]` 按 `visible_at DESC` 取最近 `occurrenceLimit` 条（总数以 `occurrenceCount` 为准）。occurrence 字段：`occurrenceId, eventId, sourceEventIds, occurredAt, publishedAt, receivedAt, detectedAt, visibleAt, lateArrival, isReplay, windowStart, windowEnd, observed`。
- `dispositions[]` 全部（按 created_at 升序）；`suppressions[]` 全部（含 revoked/过期）。

### 6.7 `GET /quant/realtime/alerts/{alertId}/evidence`

可选 `asOf`。响应（节选字段，完整分节见 §7）：
```json
{ "resultCode": 0, "data": {
  "alertId": "ALT-...", "asOf": null,
  "rule": {"ruleCode":"FILL_WITHOUT_VOUCHER","ruleName":"成交无凭证","ruleVersion":"1.0","severity":"HIGH",
           "triggerType":"GRACE_TIMER","params":{"graceMs":120000},"window":null},
  "subject": {"type":"TRADE_FILL","id":"FILL-1","accountId":"SIM-001","code":"600000","orderId":"ORD-1","fillId":"FILL-1","entryId":null},
  "expected": {"voucherLink":"MISSING_AFTER_120000ms"},
  "actual": {"linkFound":false,"consumeLogStatus":"FAILED","amount":"120000.00","fees":"17.00"},
  "actualImpact": null,
  "potentialImpact": {"type":"UNBOOKED_AMOUNT","amount":"120017.00","currency":"CNY","description":"成交已发生但未生成凭证的金额（推断）"},
  "dataCutoff": "...", "evidenceAsOf": "...",
  "sourceEvents": [ {"eventId":"EVT-...","eventType":"ORDER_FILLED","source":"trade-service",
                     "occurredAt":"...","publishedAt":"...","receivedAt":"...","visibleAt":"...","topic":"trade-events","partitionNo":0,"kafkaOffset":123,
                     "data":{...},"rawPayload":"{...}","canonicalMissing":false} ],
  "order": {...} | null, "fill": {...} | null,
  "fees": {"commission":"5.00","stampDuty":"0.00","transferFee":"12.00","total":"17.00"} | null,
  "voucherLink": null, "voucher": null, "relatedEntries": [],
  "account": {"observed": {"cashTotal":"-12.00","observedAt":"..."}, "current": {"cashTotal":"-12.00","readAt":"..."}} | null,
  "consumeLog": {"eventId":"EVT-...","status":"FAILED","errorMsg":"PERIOD_CLOSED","entryId":null,"voucherNo":null} | null,
  "outbox": {"eventId":"EVT-...","status":"SENT","retryCount":0} | null,
  "tradeOpsLog": [ {"occurredAt":"...","operator":"...","action":"ORDER_EXECUTED","entityType":"TRADE_ORDER","entityId":"ORD-1","detail":"..."} ],
  "auditLog": [ {"logId":1,"operation":"TRADE_BOOKED","operator":"...","entityType":"JOURNAL_ENTRY","entityId":"...","detail":"...","createTime":"..."} ],
  "observations": [ {"occurrenceId":"AOC-...","detectedAt":"...","visibleAt":"...","observed":{...}} ],
  "dispositions": [...],
  "missing": ["voucherLink","voucher"]
} }
```

- 证据链分节/查询见 §7；无 asOf 时 `current` 存在；带 asOf 时 `current = null`。
- 不存在/无权限错误同 §6.1。

### 6.8 `GET /quant/realtime/rules`

返回 `data = {"items":[...], "asOf": null}`（规则通常 <20 条，不分页；按 rule_code, rule_version 排序）。item 示例：
```json
{"ruleCode":"BIG_AMOUNT","ruleVersion":"1.0","ruleName":"大额成交","family":"TRADE_FLOW","severity":"MEDIUM",
 "triggerType":"EVENT","subjectType":"TRADE_FILL",
 "params":{"amountGte":"1000000"},"window":null,
 "dedupeWindowMinutes":60,"reopenPolicy":"ACCUMULATE","dueMinutes":1440,
 "closeRequiresResult":true,"closeRequiresSecondReview":false,
 "legacyRuleCode":"BIG_AMOUNT","legacySuperseded":true,"enabled":true,"effectiveFrom":"2026-12-26T00:00:00.000+08:00"}
```

### 6.9 `GET /quant/realtime/eval-skips`

参数：`ruleCode?`、`reasonCode?`、`limit`（默认 20，1–100）、`offset`（默认 0）。返回：
```json
{ "resultCode": 0, "data": {"items":[{"skipId":1,"ruleCode":"MULTI_REVERSAL_5M","ruleVersion":"1.0",
  "eventId":"EVT-...","eventType":"AUDIT.REVERSE_ENTRY","reasonCode":"LATE_AFTER_WINDOW_CLOSED",
  "detail":"windowEnd=...; watermark=...","occurredAt":"...","windowStart":"...","windowEnd":"...",
  "detectedAt":"...","runId":"SJR-...","isReplay":false}], "limit":20,"offset":0,"total":1}}
```

### 6.10 `POST /quant/realtime/alerts/{alertId}/dispositions`

请求体（只列各 action 相关字段，其它可省略）：

```json
{
  "action": "REQUEST_CLOSE",
  "requestId": "b0f3c1d2-7a2e-4d5f-9c3b-6f0f0a2b9a10",
  "note": "可选备注",
  "owner": "可选：ASSIGN 的目标负责人",
  "closeResult": "RESOLVED",
  "reason": "必填（REQUEST_CLOSE / SUPPRESS / ESCALATE）",
  "basis": "必填（REQUEST_CLOSE）",
  "duplicateOfAlertId": "DUPLICATE 时必填",
  "suppressedUntil": "SUPPRESS 时必填，ISO 时间",
  "suppressionId": "REVOKE_SUPPRESSION 时必填",
  "reviewDecision": "REVIEW_CLOSE 时必填：APPROVE|REJECT",
  "reviewNote": "REJECT 时必填"
}
```

- `X-User-Name`、`X-User-Roles` 不在 body；必须由网关注入；直连测试需显式带 header。
- 请求体字段校验：未知字段忽略（Jackson 默认）；`action` 必填且必须在枚举内；`requestId` 必填。
- 响应 `data`：`{ "alertId": "ALT-...", "status": "PENDING_REVIEW", "disposition": { ...同 disposition 视图... }, "idempotent": false }`。
- 处置视图字段：`dispositionId, alertId, alertType, action, fromStatus, toStatus, result, reason, basis, note, operator, operatorRoles, requestId, toOwner, overrideFlag, suppressionId, duplicateOfAlertId, dueAt, createdAt`。
- 错误用例（全部 1000，不改变状态）：无权限、缺 `X-User-Name`、缺 requestId、告警不存在、非法状态迁移、缺必填字段、复核人==申请人、DUPLICATE 的 duplicateOf 不存在、抑制期限越界、legacy alertKey 调用、`OVERRIDDEN` 无 RISK_OVERRIDE、HIGH/CRITICAL `SUPPRESS` 无 RISK_OVERRIDE。
- 幂等：重复 `requestId` → 200 + 原 disposition + `idempotent:true`（不再执行副作用）。

### 6.11 `asOf` 只读时点语义（列表/摘要/详情/证据）

- 校验：`asOf` 解析失败或 > now+60s → 1000。
- **唯一 as-of 边界（v1.1 统一）**：occurrence 用 `visible_at`（不是 `detected_at`）；canonical 事件用 `visible_at`；告警/处置生命周期用 `created_at`（同一毫秒并列以自增 `seq` 为 tie-break）。`detected_at` 只用于展示评估时刻与 `data_cutoff`，**不用于任何 as-of 过滤**。**确定性前提（v1.2）**：同告警 disposition 写入都在事务内 `FOR UPDATE` 串行，`seq` 顺序=提交顺序，故 `created_at ≤ asOf` 取最大 seq 的 `state_after_json` 是唯一确定的。
- 列表/摘要：只计 `created_at ≤ asOf` 的 realtime 告警；**默认可见性按 asOf 时点是否存在 LIVE occurrence（`EXISTS(alert_occurrence WHERE alert_id=? AND is_replay=0 AND visible_at ≤ asOf)`）判断**（`includeReplay=true` 取消该条件；`origin` 仅附加过滤；此刻点之后的 LIVE occurrence 不计）；`occurrenceCount` 用 `alert_occurrence.visible_at ≤ asOf` 重新 COUNT；`lastSeenAt` 取 `MAX(visible_at ≤ asOf)`；**状态与 owner/escalated/closed/pendingReview/reopenCount 等由 `alert_disposition` 中 `created_at ≤ asOf` 且 `ORDER BY seq DESC LIMIT 1` 的 `state_after_json` 快照直接给出**（无 disposition → 仅当 alert.created_at ≤ asOf 视为 OPEN）——不通过 `to_owner` 非空等推断重置（REOPEN 清空 owner/escalated/closed 由快照显式给出）；`suppressedUntil` 取该快照的 suppressedUntil / 有效抑制窗口；`overdue` 以 asOf 时刻比较。
- 详情：`occurrences` 用 `visible_at ≤ asOf`、`dispositions` 与 `suppressions` 用 `created_at ≤ asOf`（顺序按 `seq` / `created_at`）；`allowedActions` 返回 `[]`；`permissions` 仍按角色返回；`asOf` 模式禁止任何写（写接口不接受 asOf）。
- 证据：`sourceEvents[].visibleAt ≤ asOf`；`observations[]` 来自 `alert_occurrence WHERE visible_at ≤ asOf`（**不再用 detected_at**）；`account.current`/其它 current 均为 null；`missing` 可因 asOf 过滤而增加。
- legacy 行：按 `first_seen/created_at ≤ asOf` 过滤，状态为当前值；`legacyAsOfLimited=true`。
- 实现：只读 SQL 在内存中按 disposition 快照回放状态（不在数据库中 UPDATE）；不产生任何写操作。判据：`created_at ≤ asOf` 的 disposition 中 `seq` 最大者的 `state_after_json`；`occurrenceCount/lastSeenAt` 来自 occurrence 聚合。

### 6.12 统一视图 SQL 形态（`AlertLegacyMapper`，只读）

- realtime 分支：`realtime_alert` 直接映射（`source` 常量 `REALTIME`；`status` 原样；`occurrenceCount` 原值）。
- legacy audit 分支（仅当 `source ∈ {ALL,LEGACY_AUDIT_FINDING}`）：
  `SELECT finding_id, rule_code, rule_name, severity, entity_type, entity_id, detail, status, first_seen, last_seen, ack_by, ack_time, ack_note FROM audit_finding WHERE ...`；status 用 CASE 映射；`superseded` = `EXISTS(SELECT 1 FROM alert_rule r WHERE r.legacy_superseded=1 AND r.legacy_rule_code=a.rule_code AND r.enabled=1)`（或参数化已接管规则集合）。
- legacy risk 分支（`source ∈ {ALL,LEGACY_RISK_ALERT}`）：
  `SELECT alert_id, portfolio_id, account_id, code, rule_type, severity, status, message, metric_value, limit_value, trade_date, created_at, acked_at, acked_by FROM risk_alert WHERE ...`。
- 组合：`(realtime UNION ALL legacy_audit UNION ALL legacy_risk) x` 外层按 `source` 过滤（`ALL` 时排除 `superseded=1` 的 legacy audit，除非 includeSuperseded）、按 `status/severity/ruleCode/accountId/code/owner/from/to` 过滤、按严重级别优先级（CRITICAL→HIGH→MEDIUM→LOW）与 `COALESCE(last_seen, first_seen)` 降序、`alert_key` 排序、`LIMIT ? OFFSET ?`；另执行 `SELECT COUNT(*)` 得 total。
- 说明：MySQL 的 UNION + 自定义排序需用派生表；`asOf` 模式对 realtime 走单独 SQL/应用层组装（含 occurrence 计数与 disposition 状态回放），legacy 简单时间过滤即可。实现可拆分为 mapper 方法，不强制一条 SQL。
- 性能：legacy 表量小（当前 dev），给 `source` 预过滤；`audit_finding` 有 `(status,last_seen)` 索引，`risk_alert` 有 `(portfolio_id,status)`；B1 不新增旧表索引（不改旧表）；如数据量大再评估（3-05）。

---
## 七、证据链装配（`AlertEvidenceService`，只读）

### 7.1 装配顺序与数据来源

输入：`alertId` + 可选 `asOf`。步骤：

1. 读 `realtime_alert`（asOf 时按 §6.11 计算时点视图；当前视图直接读行）；不存在 → 1000。
2. 读规则（`alert_rule` 当前行/告警自身 `rule_code@rule_version` 对应行）组装 `rule` 节点。
3. 读 `alert_occurrence`（按 `visible_at` 升序；asOf 过滤）→ `observations[]`；`sourceEvents[]` 用所有 `source_event_ids` ∪ `event_id` 去重后，按 `eventId` IN 查 `stream_event_record`；直接按 `alert_occurrence` 的 `occurred_at/visible_at` 排序。
4. 依 subject/字段取关联：

| 证据 | 用到的字段 | 查询（只读，PreparedStatement） |
|---|---|---|
| 原始事件 `sourceEvents[]` | `source_event_ids` / `event_id` | `SELECT event_id, event_type, source, schema_version, occurred_at, published_at, received_at, visible_at, topic, partition_no, kafka_offset, trade_date, raw_payload_hash, raw_payload, data_json, ingest_run_id, event_id_origin FROM stream_event_record WHERE event_id IN (...)`；**必须 select `published_at` 与 `received_at` 并在 `sourceEvents[]` 输出 `publishedAt`/`receivedAt`/`occurredAt`/`visibleAt`**；不存在 → `canonicalMissing=true` 且 `publishedAt/receivedAt/occurredAt/visibleAt` 为 null（不返回 raw） |
| `order` | `alert.order_id` | `SELECT order_id, account_id, code, side, order_type, price, qty, filled_qty, status, reject_reason, trade_date, create_time FROM trade_order WHERE order_id=?` |
| `fill` | `alert.fill_id`（或 source event data.fillId） | `SELECT fill_id, order_id, account_id, code, side, price, qty, amount, cost_basis, commission, stamp_duty, transfer_fee, trade_date, trade_time FROM trade_fill WHERE fill_id=?` |
| `fees` | `fill` 行或 ORDER_FILLED `data` | 由 fill 行取 commission/stampDuty/transferFee；total=三者之和（若 fill 缺失，用事件 data；缺失则 null） |
| `voucherLink` | `alert.fill_id` | `SELECT fill_id, entry_id, voucher_no, operator, create_time FROM trade_voucher_link WHERE fill_id=?` |
| `voucher` | link.entry_id / alert.entry_id | `SELECT entry_id, entry_date, voucher_no, description, total_debit, total_credit, status, version, create_time FROM journal_entry WHERE entry_id=?`；`journal_entry_line` by `(entry_id, entry_date)` 取行（line_no 排序）；冲销/作废等用 `audit_log` 取相关记录 |
| `relatedEntries[]` | `audit_log.detail` 的「冲销凭证=<voucherNo>」/`journal_entry.description` | 仅按明确 voucher_no 查询（`journal_entry` by voucher_no）或由 `trade_voucher_link` 反查；不做模糊猜测；找不到则空 |
| `account` | `alert.account_id` | `observed` 来自 occurrence.observed_json.lookups（trade_account）；`current`（仅当前视图）= `SELECT account_id, cash_total, cash_available, frozen_cash, update_time FROM trade_account WHERE account_id=?` |
| `consumeLog` | 主 eventId（或 fillId） | `SELECT event_id, event_type, biz_key, status, entry_id, voucher_no, retry_count, error_msg, created_at, updated_at FROM event_consume_log WHERE event_id=? OR biz_key=? ORDER BY updated_at DESC LIMIT 1` |
| `outbox` | 主 eventId | `SELECT event_id, event_type, status, retry_count, last_error, create_time, update_time FROM trade_event_outbox WHERE event_id=?` |
| `tradeOpsLog[]` | `order_id`/`fill_id`/`account_id` | `SELECT occurred_at, operator, action, entity_type, entity_id, detail FROM trade_ops_log WHERE (entity_type='TRADE_ORDER' AND entity_id=?) OR detail LIKE ? ...` 简单口径：按 orderId 与 fillId 精确匹配 entity_id，另按 `action IN ('ORDER_CREATED','ORDER_CANCELLED','ORDER_AMENDED','ORDER_EXECUTED','ORDER_FILLED','ACCOUNT_OPENED')` 且 entity_id 匹配；最近 20 条（按排序）；不做全表模糊搜索 |
| `auditLog[]` | `entry_id` / `fill_id` / `order_id` | `SELECT log_id, operation, operator, entity_type, entity_id, detail, create_time FROM audit_log WHERE entity_id IN (?) ORDER BY log_id DESC LIMIT 20`；对 `REVERSE_ENTRY` 等 audit 事件主体（entryId）可直接取；不按 operator 全表扫 |
| `observations[]` / `dispositions[]` | occurrence + disposition | 同 §6.6 |

5. 装配 `expected/actual/actualImpact/potentialImpact/dataCutoff/evidenceAsOf`（来自 alert 当前/时点值；impact 为 null 就保持 null）。
6. `missing[]`：记录缺失的**关键**证据节点：`voucherLink`（当规则是 FILL_WITHOUT_VOUCHER 且确实没有）、`voucher`、`fill`、`order`、`consumeLog` 等（仅列出业务上「本应有」而没查到的；不列 `relatedEntries` 等可选项）。是否「本应有」由规则语义决定（见 §7.3）。

### 7.2 observed（评估时）与 current（当前）

- `observations[]` 是每个 occurrence 写入 at detection 的 `observed_json`（含 `lookups[].observedAt`），**不可变**；`account.observed` 取最近一次 observation 的 account lookup。
- `account.current`、`order/fill/voucher/voucherLink` 是 **当前** 业务表只读值（`readAt=now`）；调用方必须把它当作「现在」而不是告警当时；无 asOf 时两者都返回，前端分别标注「评估时」与「当前」。
- 带 `asOf`：不返回 current（全部为 null），`sourceEvents` 只含 `visible_at ≤ asOf` 的；`observations[]` 只含 `visible_at ≤ asOf` 的（与 §6.11 同一 as-of 边界；`detected_at` 不过滤）；`dispositions[]` 只含 `created_at ≤ asOf`（以 `seq` 排序）。
- 证据装配只读：`SELECT`；不写任何表；查询失败不编造（节点 null + `missing` 记录如属关键）。

### 7.3 缺失/空值的语义（不编造）

- 金额/数量类型：JSON number？**统一字符串十进制**（`amount:"1200000.00"`）避免浮点；无值时 `null`，不写 0。
- `actualImpact`/`potentialImpact` 为 null 表示「未知」（FE 显示未知），不表示 0。
- `order` 在 `ORDER_NOT_FOUND` 时为 null，`missing` 包含 `order`；`voucherLink` 在 FILL_WITHOUT_VOUCHER 命中时为 null，`missing` 包含 `voucherLink`；`consumeLog` 无记录时为 null，`missing` 含 `consumeLog`（证据不完整要显示）。
- `sourceEvents[].canonicalMissing=true` 时仍返回 `eventId` 与 occurrence 的 observed 摘要；不伪造 raw payload。
- 所有 `LIMIT` 的列表（tradeOpsLog/auditLog）注明截断（`truncated: true` 可选字段）或不声明全量；不把「最近 20 条」说成全量。

---

## 八、运维脚本、配置、cutover 与健康检查

### 8.1 `scripts/realtime-ops.sh`（配套 `scripts/realtime_ops.py`）

原则同 `bigdata-ops.sh`：`set -euo pipefail`；仓库根定位；`docker compose` / `docker exec`；不硬编码新密码（环境变量可覆盖）；写账本必须带 `--triggered-by`（默认 `$USER`）；失败非 0 退出，不静默。

| 子命令 | 关键实现 |
|---|---|
| `risk-up [--savepoint <path>] [--triggered-by <user>] [--start-policy latest\|earliest]` | 默认 `--start-policy latest`（fresh group 从 latest 起，不回填历史）；1) 先调 `risk-reconcile-runs`；2) `curl http://127.0.0.1:18081/jobs/overview`（`FLINK_REST_URL` 默认 18081；B0 compose 实际映射 18081 到容器 8081 —— 脚本以 B0 实际值为准）检查 `b1-stream-risk-review` RUNNING 已存在则打印并退出 0；3) `docker exec hakira_ledger_flink_jobmanager flink run -d -m flink-jobmanager:8081 -c com.hakira.ledger.flink.risk.job.RiskReviewJob /opt/flink/hakira-ledger-flink/target/hakira-ledger-flink-job.jar --mode LIVE --triggeredBy ... [--savepoint ...]`；4) 轮询 `stream_job_run` 新 attempt RUNNING（≤30s）。 |
| `risk-status` | Flink REST 作业状态/checkpoint + `stream_job_run` 最近 3 个 attempt（SQL via docker exec mysql 或 API）+ 最近 24h `realtime_alert`/`alert_eval_skip` 计数。 |
| `risk-cancel [--savepoint]` | 查 REST 取 jobId；`flink cancel [-s /flink/savepoints/snap-<ts>] <jobId>`；轮询 REST 到 CANCELED → `risk-reconcile-runs --run-id <runId>`；打印 savepoint 路径。 |
| `risk-replay --from <json> --to <json> [--replay-key <key>]` | `docker exec hakira_ledger_flink_jobmanager flink run -m flink-jobmanager:8081 -c ...RiskReviewJob ... --mode REPLAY --replayKey <key> --startOffsets <from> --endOffsets <to> --triggeredBy ...`（前台 attached，不带 -d）；透传退出码；退出后再 `risk-reconcile-runs` 兜底；`--from/--to` 格式同 B0（to exclusive）。 |
| `risk-reconcile-runs [--run-id <id>] [--stale-seconds 120]` | 只对 `job_code='STREAM_RISK_REVIEW' AND status IN ('RUNNING','PENDING')`：读 `flink_job_id` 查 REST `/jobs/{jid}`：FINISHED→SUCCESS，FAILED→FAILED(`FLINK_JOB_FAILED`)，CANCELED→CANCELLED（写 finished_at）；REST 不可达/查无此 job 且心跳早于 now−stale → FAILED(`HEARTBEAT_TIMEOUT`)；PENDING 超时同 FAILED；只更新 RUNNING（或 PENDING 超时）行，不把 FAILED 改成 CANCELLED；打印每个 runId 前后状态。 |
| `rule-list [--enabled]` | 打印 `alert_rule` 行（SQL 只读）。 |
| `parity --rule <code> [--trade-date <T>] [--strict]` | 按规则调用旧 SQL 谓词（与 `AuditRule.ALL` 一致）与实时 occurrence/alert 的 subject 集比较（只读）；输出 `rule, batchCount, streamCount, onlyBatch[], onlyStream[], explained[]`；`--strict` 未解释差异 → 非 0。B1 实现 3 条：BIG_AMOUNT（`SELECT fill_id FROM trade_fill WHERE amount >= 1000000` vs `realtime_alert.subject_id WHERE rule_code='BIG_AMOUNT'`）、NEGATIVE_CASH（`SELECT account_id FROM trade_account WHERE cash_total < 0` vs NEGATIVE_CASH subject_id）、FILL_WITHOUT_VOUCHER（`SELECT f.fill_id FROM trade_fill f LEFT JOIN trade_voucher_link l ... WHERE l.fill_id IS NULL` vs subject_id；说明宽限中/非事件来源差异）。 |
| `sla-report [--from <ts>] [--to <ts>]` | `SELECT rule_code, COUNT(*), AVG(TIMESTAMPDIFF(MICROSECOND, occurred_at, visible_at))/1000 ...` 或导出后用 Python 计算 p50/p95；按 rule_code 输出；对 FILL_WITHOUT_VOUCHER 额外给出 `visible_at − (occurred_at + grace)`。只读。 |
| `outbox-retry [--limit 100]` | `UPDATE alert_event_outbox SET status='NEW', retry_count=0, last_error=NULL WHERE status='FAILED' ORDER BY created_at LIMIT ?`（人工确认后；打印行数）。 |
| `cutover-status` | 只读：打印 `alert_rule` 中被接管规则 enabled 与 `legacy_superseded`（cutover 前应全 0、cutover 后已接管规则为 1）；`docker compose config`/环境查 task AUDIT_KAFKA_ENABLED；查询最近 15 分钟已接管规则的 `audit_finding` 是否新增（`MAX(first_seen/last_seen)`）；给出「是否干净」布尔。 |

`scripts/realtime_ops.py` 用 `docker exec hakira_ledger_mysql mysql -N -B -e "..."` 执行只读 SQL（与 B0 `bigdata_ops.py` 同风格，来自 `MYSQL_CONTAINER/MYSQL_USER/MYSQL_PASS` 环境变量，默认容器名与 B0 一致）；写账本/重置 outbox 仅通过显式命令。

### 8.2 环境变量与配置（新增）

| 变量 / 配置 | 用于 | 默认 / 说明 |
|---|---|---|
| `HAKIRA_DB_URL` / `HAKIRA_DB_USER` / `HAKIRA_DB_PASSWORD` | Flink 作业 | 复用 B0（含 `useSSL=false&serverTimezone=Asia/Shanghai`） |
| `KAFKA_BOOTSTRAP_SERVERS` | Flink；quant（新增） | `kafka:9092`（compose 内）；quant 本地默认 `localhost:29092` |
| `CHECKPOINT_DIR` | Flink | `file:///flink/checkpoint`（复用 B0 共享卷） |
| `TZ` | 全部 | `Asia/Shanghai` |
| `spring.kafka.bootstrap-servers`（quant application.yml） | quant outbox relay | `${KAFKA_BOOTSTRAP_SERVERS:localhost:29092}` |
| `spring.kafka.producer.key-serializer` / `value-serializer` | quant | `StringSerializer` |
| `alert.events.topic` | quant | `alert-events` |
| `alert.events.relay-enabled` | quant | `${ALERT_EVENT_RELAY_ENABLED:true}` |
| `alert.events.relay-interval-ms` | quant | 2000（@Scheduled fixedDelay） |
| `alert.events.relay-batch-size` | quant | 50 |
| `alert.events.max-retries` | quant | 3 |

- Flink 作业不新增环境变量（规则目录来自 DB `alert_rule`；宽限/阈值在 `params_json`）。
- quant application.yml 需新增 `spring.kafka.*`（producer）；`@EnableScheduling` 由 application/配置类开启。
- 不在任何脚本/文档硬编码新密码（沿用 B0 的环境变量模式）。

### 8.3 docker-compose 变更

- `quant` 服务 `environment` 增加：`KAFKA_BOOTSTRAP_SERVERS: kafka:9092`；可选 `ALERT_EVENT_RELAY_ENABLED: "true"`。不新增容器（仍 17 个常驻）。
- `task` 的 `AUDIT_KAFKA_ENABLED`: **保持 true（默认）**；cutover 时才改为 `"false"`（只改 task，不改 entry；entry 的 `AUDIT_KAFKA_ENABLED` 是审计事件发布开关，必须保持 true）。
- Flink 作业不再新增服务：JM/TM 已有；`taskmanager.numberOfTaskSlots` 至少 2（B0 实现为 2；确认 B1 与 B0 并行作业各占 1 个 slot）。
- 不新增网络/卷/topic（`alert-events` B0 已建）。

### 8.4 `scripts/docker-healthcheck.py` 扩展（只读）

新增检查（失败 → 脚本非 0，输出原因）：

1. Flink REST `/jobs/overview` 存在名 `b1-stream-risk-review` 且 state=RUNNING（缺失 → FAIL 并提示 `realtime-ops.sh risk-up`）。
2. `stream_job_run` 最新 attempt（job_code=STREAM_RISK_REVIEW）：status=RUNNING 且 `heartbeat_at` 在 120s 内；有 checkpoint 时 `checkpoint_at` 在 300s 内（初始宽限用 started_at/heartbeat_at）。
3. 只读 API：带登录 token 的 `GET /quant/realtime/alerts/summary` 返回 200 / resultCode 0（需要 ALERT_VIEW；用现有 admin 登录方式）；无权限不应导致 healthcheck FAIL（可只检查连通/HTTP 200 且 resultCode 0，用 admin）。
4. 近 10 分钟 Flink JM/TM 容器 ERROR/Exception 日志扫描（B0 已纳入，沿用）与 quant 日志 ERROR 扫描（B0 healthcheck 是否已含 quant？实现时确认并纳入）。
5. 不新增容器计数（仍 17）；不新增 `docker compose` 服务。

### 8.5 cutover 与回滚（运维手工，脚本仅只读核对）

**前置**：B1 作业 LIVE RUNNING；`parity` 通过；验收（B1 章节 AC）通过；记录切换时间 `T0`；`legacy_superseded` 仍为种子值 0（未提前隐藏旧 finding）。

1. 停旧流消费者（STREAM-001/002）：修改 `docker-compose.yml` 的 `task.environment.AUDIT_KAFKA_ENABLED: "false"` → `docker compose up -d --no-deps task`（仅重建 task；entry 不动）。
2. 停已流化批规则：`docker exec -i hakira_ledger_mysql mysql -uroot -proot hakira_ledger_dev -e "UPDATE audit_rule SET enabled=0 WHERE rule_code IN ('BIG_AMOUNT','FILL_WITHOUT_VOUCHER','NEGATIVE_CASH')"`（只改 enabled；不删除、不改历史；执行前后 `SELECT rule_code, enabled FROM audit_rule` 留证）。
3. **置 superseded 标记（v1.1；停写后）**：`docker exec -i hakira_ledger_mysql mysql -uroot -proot hakira_ledger_dev -e "UPDATE alert_rule SET legacy_superseded=1 WHERE legacy_rule_code IN ('STREAM-001','STREAM-002','BIG_AMOUNT','FILL_WITHOUT_VOUCHER','NEGATIVE_CASH')"`。说明：种子初始 `legacy_superseded=0`，在停写完成之前旧 OPEN finding 一直留在默认统一视图；置 1 后默认 `source=ALL` 隐藏这些旧 finding（`source=LEGACY_AUDIT_FINDING` / `includeSuperseded=true` 仍可查）。
4. 等待 ≥5 分钟（批调度周期）+ 注入/正常事件：运行 `realtime-ops.sh cutover-status`；检查 `audit_finding` 对已接管规则无 `last_seen > T0` 的新行（`SELECT rule_code, COUNT(*), MAX(last_seen) FROM audit_finding WHERE rule_code IN (...) AND last_seen > 'T0' GROUP BY rule_code` 应为空；对 STREAM-001/002 应无新行）。
5. 统一视图验证：`GET /quant/realtime/alerts?source=ALL` 不应再出现 superseded 旧 finding；`source=LEGACY_AUDIT_FINDING&includeSuperseded=true` 可见旧行；`summary.legacy.supersededExcluded` 等于旧 finding 数。

**回滚**（任一步异常）：

1. `docker compose` 把 task `AUDIT_KAFKA_ENABLED` 改回 `"true"` → `docker compose up -d --no-deps task`；
2. `UPDATE audit_rule SET enabled=1 WHERE rule_code IN ('BIG_AMOUNT','FILL_WITHOUT_VOUCHER','NEGATIVE_CASH')`；
3. `UPDATE alert_rule SET legacy_superseded=0 WHERE legacy_rule_code IN ('STREAM-001','STREAM-002','BIG_AMOUNT','FILL_WITHOUT_VOUCHER','NEGATIVE_CASH')`（恢复默认统一视图显示旧源）；
4. （可选）`realtime-ops.sh risk-cancel` 停 B1 作业；新表数据保留（不删除）；
5. 验证旧 `audit_finding` 恢复新增（等待一个调度周期）；统一视图 `source=ALL` 恢复显示旧源；`cutover-status` 报告 `legacy_superseded` 全 0。

**注意**：`cutover` 不是自动事务；由运维按步骤执行并留证（命令输出/截图/SQL 结果）。`alert_rule.enabled` 是规则启用状态，不是历史数据；修改它不违反「不改旧数据」。

### 8.6 数据备份与回退

- 迁移前建议备份（`mysqldump` 相关 schema）——不属于脚本自动化范围（与现有 db-init 一致）。
- 回退 B1 功能：`risk-cancel` 停作业；quant 回退版本（`/quant/realtime/**` 新接口移除不影响旧 API）；新表可保留；不要 drop 旧表。
- 保留窗口限制：Kafka 30 天；audit 无 outbox（继承 B0），这些限制写入风险。

---
## 九、测试设计与验收命令

### 9.1 单元测试清单（新增；不依赖 Docker 的优先，可复用 B0 的 `RecordingJdbc` / `SchemaSql` 测试支撑）

| 模块 / 测试类 | 覆盖 |
|---|---|
| flink · `RiskRuleCatalogTest` | 12 条常量的 ruleCode/version/severity/params 与 §2.10 种子一致；`RULE_CATALOG_MISMATCH`（缺行/多行/字段不同）判定；definition 校验 |
| flink · `EventRuleEvaluatorTest` | STREAM-001/002 操作集；STREAM-002 上海时区边界 05:59:59（命中）/06:00:00（不命中）/21:59:59（不命中）/22:00:00（命中）；非 audit 事件不触发；BIG_AMOUNT 999999.99 不命中 / 1000000.00 命中；**BIG_AMOUNT expected = `{threshold:"1000000",comparator:">="}`**（契约唯一）；subject/occurrenceKey 生成；hit 带 publishedAt/receivedAt |
| flink · `WatermarkGeneratorTest` | onEvent 后 watermark=maxSeen−30s；周期 now 推进；单调不回退；REPLAY 不启用墙钟；`Long.MIN_VALUE` 初始；`lateArrival` 判定 |
| flink · `WindowRuleEvaluatorTest`（或 `WindowFunctionTest`，Flink harness） | 阈值边界（1/2/3 次；9/10/11 笔；4,999,999.99/5,000,000.00）；同窗口第二次命中不再产出；不同窗口独立；`DUPLICATE_FILL_EVENT` 同 eventId 重放不计新 distinct；**`seenEventIds` 聚合幂等：同一 eventId 投递两次（不足阈值）→ count/amountSum 不增、不告警；两个不同 eventId 达阈值 → 命中**（每条窗口规则均测；含 `DUPLICATE_FILL_EVENT` 同 eventId 两次不算 2）；`windowStart/windowEnd`（上海自然日、分钟桶）；`observed.window` 字段；`allowedLateness` 内迟到计入；超窗返回 skip（`LATE_AFTER_WINDOW_CLOSED`） |
| flink · `FillGraceFunctionTest` | 到点无 link → hit；有 link → 无 hit；同一 fillId 多 eventId 各自 timer；state 清理；processing-time timer 行为（harness） |
| flink · `ObservationRuleTest` | NEGATIVE_CASH `cash_total=-0.01` 命中 / `0` 不命中；账户缺失/DB 异常 → `LOOKUP_FAILED` 不误报；ORDER_FILL_CHAIN_INVALID 九个 reasonCode 分别触发、多个同时收集、`ORDER_NOT_FOUND` 仍 hit；ACCOUNT/CANCELED/LIMIT 边界（等于限价不越界）；`amount` 容差 0.01；**VOUCHER_BOOKING_MISMATCH：NOT_BALANCED / LINE_SUM_MISMATCH / BUY·SELL AMOUNT_MISMATCH / link·fill 取不到时跳过金额子项不误报；journal_entry 缺失走 gate（不是 Hit）** |
| flink · `CommitVisibilityGateTest`（harness） | **audit 已发但事务未提交（gate 查询 journal_entry=null）→ 不产生 Hit**；重试期间提交（下一轮查询找到 journal_entry）→ 正常评估并可命中（如 NOT_BALANCED）；重试耗尽仍不可见 → `EvalSkip(LOOKUP_NOT_VISIBLE)` 且无 Hit（不出现 VOUCHER_NOT_FOUND 告警）；查询异常 → `LOOKUP_FAILED` skip；同 entryId 多个 eventId 各自 pending；重放同 eventId 不重复 skip |
| flink · `DedupePlannerTest` | 无抑制时：活跃 → ACCUMULATE_ACTIVE；终态窗口内 REOPEN→REOPEN；终态窗口内 ACCUMULATE→ACCUMULATE_TERMINAL；窗口外→NEW(cycle+1)；无历史→NEW(1)。**有抑制时优先级最高：活跃+抑制 → SUPPRESSED、终态+抑制 → SUPPRESSED、都不新建/不重开**；suppression+latest==null → NEW；`<=` 边界（3600000ms 命中、+1ms 新建） |
| flink · `AlertSinkTest`（RecordingJdbc / H2 MySQL 模式） | 新 occurrence → NEW 新建 alert + CREATED disposition(with state_after_json) + RAISED outbox，写 origin/first_published_at/first_received_at/published_at/received_at；同 occurrence 重放 → 0 影响；活跃累计 → count++、UPDATED；终态 ACCUMULATE 不改状态；REOPEN → 清 close 字段、due 重算、REOPENED；**抑制期（活跃/终态）→ count++、`observed.suppressed=true`、无任何 outbox（无 UPDATED）**；**ON DUPLICATE KEY 仅吸收 duplicate-key；数据/约束错误（超长、非法 JSON）必须抛出并 rollback**；`(dedupe_key, cycle_no)` / `active_key` 冲突路径；REPLAY → origin=REPLAY、has_live_occurrence=0；**混合场景：REPLAY 建出告警（has_live_occurrence=0）后收到新插入 LIVE occurrence（ACCUMULATE/REOPEN/SUPPRESSED）→ has_live_occurrence 置 1（origin 仍 REPLAY），之后 REPLAY 命中不回退；REPLAY 已插入的 occurrence 后再来 LIVE duplicate（1062）不置 1** |
| flink · `RiskRunLedgerTest` | 新 job_code；attempt 递增；LIVE 不写终态；REPLAY 终态写者；reconcile 映射 FINISHED→SUCCESS / FAILED→FAILED / CANCELED→CANCELLED / 心跳超时→HEARTBEAT_TIMEOUT；只改 RUNNING；`metrics_json.startPolicy/freshStart` 记录 |
| quant · `AlertDispositionServiceTest` | 状态机全迁移（合法/非法）；缺 X-User-Name；权限（ALERT_DISPOSE / ALERT_CLOSE_REVIEW / RISK_OVERRIDE）；`requestId` 幂等（同请求不重复写）；复核人==申请人拒绝；APPROVE/REJECT/撤回；OVERRIDDEN 权限与二次复核；HIGH/CRITICAL SUPPRESS 需 RISK_OVERRIDE；SUPPRESS 期限校验；REVOKE；`DUPLICATE` 校验 |
| quant · `AsOfAlertQueryTest` | 状态由 `created_at ≤ asOf` 的最新 `seq` disposition 的 `state_after_json` 重建（**create→ack→close→reopen 各时点**，reopen 后 owner=null/escalated=false/closed=null）；并列 created_at 用 `seq` tie-break；occurrence 按 visible_at ≤ asOf 计数；**detectedAt < asOf < visibleAt 的 occurrence 不计入**；evidence 排除当前值；allowedActions 为空；未来 asOf 拒绝；legacy 时间过滤 |
| quant · `UnifiedAlertViewTest` | 三源映射（status 映射、occurrenceCount=null、legacyReadOnly=true）；superseded 默认排除 & `includeSuperseded`；**seed legacy_superseded=0 时旧 finding 默认可见；置 1 后隐藏、回滚置 0 后恢复**；**默认可见性按 has_live_occurrence=1 过滤（不是 origin）；纯回填（无 LIVE occurrence）默认排除、includeReplay=true 可见；origin 仅附加过滤**；**混合场景：REPLAY 建 + LIVE 命中 → 出现在默认列表/摘要（origin 仍 REPLAY）**；source 过滤；排序；真实 total；`alertId` 的 `ALT-` 约束；legacy 行不能被新 API 处置 |
| quant · `AlertEvidenceServiceTest` | 证据分节装配（stub mapper）；缺失节点 → `missing`；`observed` vs `current`；asOf 时 current=null；金额字符串；不伪造 |
| quant · `AlertEventRelayTest` | 发送成功→SENT；失败→retry_count 递增→FAILED；`ON DUPLICATE KEY UPDATE event_id=event_id` 幂等、非 duplicate-key 错误不吞；批次上限 |
| quant · `AlertPermissionTest` | 四个权限的 require 文案/行为；allowedActions 计算 |
| flink · `StartPolicyTest` | `--startPolicy latest`（默认）对应 `committedOffsets(LATEST)`：fresh group 无位点 → latest()、不消费历史；有 committed 则续读；`earliest` 仅显式；REPLAY 不受影响 |
| quant · `AssetDtosTest`（或 controller test） | 详情/证据/occurrence 输出 `publishedAt/receivedAt/occurredAt/visibleAt`（+ detail `firstPublishedAt/firstReceivedAt/dataAsOf`）；缺失为 null 不伪造四元组 |

- Flink 窗口/harness 测试用 `flink-test-utils-junit`（B0 已有依赖；`OneInputStreamOperatorTestHarness` / keyed harness；可用 processing-time service 的 harness 驱动计时）；不强制 Docker。
- quant 测试复用 spring-boot-starter-test/Mockito；数据库相关用 Mockito mapper 或 H2（若 H2 对 MySQL 生成列 / `INSERT IGNORE` 不兼容，则用 mock 断言 SQL 参数，不为测试改生产 DDL）。

---
### 9.2 验收命令示例（写操作仅限合成 TEST 事件 + 测试夹具；**不调用**真实凭证/委托等业务写接口；真实业务写验收需用户另行授权）

前置：17 容器 running；PHASE3-02 已验收；`file/phase41` 已迁移；`phase41_rbac` 已应用；admin 重新登录拿 token（gateway `/login` 返回 `data.token`）。

```bash
# 0) 构建 + 迁移（幂等复跑）+ RBAC
mvn -q -Dmaven.repo.local=.m2repo -pl hakira-ledger-flink,hakira-ledger-quant -am -DskipTests package
bash scripts/db-init.sh --env dev
bash scripts/db-init.sh --env dev
docker exec -i hakira_ledger_mysql mysql -uroot -proot < file/phase41_realtime_alert_rbac.sql

# 1) 起 B1 作业 + 观察账本
bash scripts/realtime-ops.sh risk-up
bash scripts/realtime-ops.sh risk-status
curl -s -H "Authorization: Bearer $TOKEN" http://localhost:9000/quant/bigdata/stream/jobs | python3 -m json.tool

# 2) 登录拿 token（RBAC 已更新，需要重新登录）
TOKEN=$(curl -s -X POST http://localhost:9000/login -d "username=admin&password=admin123" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["token"])')

# 3) 注入合成大额成交事件（occurredAt 用当前时间）
NOW=$(date +%Y-%m-%dT%H:%M:%S.000+08:00)
EVENT=$(python3 - "$NOW" <<'PY'
import json,sys
now=sys.argv[1]
print(json.dumps({"eventId":"TEST-B1-AMT-0001","type":"ORDER_FILLED","source":"acceptance-test",
 "occurredAt":now,"schemaVersion":"1.0",
 "data":{"fillId":"TEST-FILL-AMT-1","orderId":"TEST-ORD-AMT-1","accountId":"TEST-ACC-1","code":"600000",
         "side":"BUY","price":"100.0000","qty":12000,"amount":"1200000.00","commission":"0.00",
         "stampDuty":"0.00","transferFee":"0.00","tradeDate":"2026-12-26"}}))
PY
)
printf '%s' "$EVENT" | docker exec -i hakira_ledger_kafka /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server kafka:9092 --topic trade-events

# 4) 读接口（预期出现 BIG_AMOUNT 告警；记录注入时刻与 visibleAt 计耗时）
curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:9000/quant/realtime/alerts?ruleCode=BIG_AMOUNT&limit=5" | python3 -m json.tool
curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:9000/quant/realtime/alerts?severity=CRITICAL,HIGH&limit=20" | python3 -m json.tool

# 5) 审计事件合成（STREAM-001/002）：occurredAt 用今日 03:00（过去 → 非工作时间）；entityId 任取 TEST-
#    type=AUDIT.REVERSE_ENTRY, data.operation=REVERSE_ENTRY, entityType=JOURNAL_ENTRY, operator=tester

# 6) 重放幂等（offset 取 trade-events 当前位点；to exclusive）
bash scripts/realtime-ops.sh risk-replay --from '{"trade-events":[{"partition":0,"offset":START}]}' \
     --to '{"trade-events":[{"partition":0,"offset":END}]}'
bash scripts/realtime-ops.sh risk-reconcile-runs

# 7) 只读核对 / 回归
bash scripts/realtime-ops.sh parity --rule BIG_AMOUNT --trade-date 2026-12-26
bash scripts/realtime-ops.sh sla-report
python3 scripts/docker-healthcheck.py
bash scripts/ci-local.sh --no-smoke
bash scripts/doc-lint.sh
```

- 合成事件时间戳以实际环境为准；`occurredAt` 未来 >60s 会被 B0 `EVENT_TIME_FUTURE` DLQ（B1 也不消费）。合成 `TEST-` 事件会在 canonical 与 B1 告警表留下测试数据（验收后保留，不删除——告警不删除不变式；需要干净环境用独立测试库重建）。
- 测试夹具（仅 dev/测试库；不通过业务 API）：`trade_account` 增 `TEST-ACC-NEG`（cash_total<0）、`trade_voucher_link` 增 `TEST-FILL-WITH-LINK` 的 link 等。
- dev 只有 admin 用户时：权限 / 第二人复核用例用**直连 quant 9045** + 显式 `X-User-Name` / `X-User-Roles` 头模拟不同用户与权限（与 B0 AC-11 同法）；不修改 auth 库真实用户。
- 建议实现一个测试专用脚本 `scripts/realtime_acceptance.py`（合成事件注入 + API 轮询 + 耗时统计 + 断言），把上述命令自动化为可复现证据；它只生产 `TEST-` 事件，不调用业务写接口。
- **AC-21 / AC-22**：用合成 `ORDER_FILLED` / `AUDIT.TRADE_BOOKED` + 测试夹具（`trade_order`、`journal_entry`+`journal_entry_line`）验证；AC-22 的提交可见性用例按「对无 journal 的测试 entryId 注入 `AUDIT.TRADE_BOOKED` → 首轮 grace（3s）后仍无 journal（不 Hit）→ 在重试窗口内插入夹具 unbalanced journal → 下一轮 gate 评估命中 `NOT_BALANCED`」时序执行；另证「注入后始终无 journal → 重试耗尽 → `eval-skips` 出现 `LOOKUP_NOT_VISIBLE`，无 Hit」。不通过真实业务写接口。

---
### 9.3 逐项断言（对应总体设计 AC-01~22）

| AC | 断言（在 §9.2 步骤/对应注入后） |
|---|---|
| AC-01 | `GET /quant/realtime/alerts?ruleCode=BIG_AMOUNT` 出现 `subjectId=TEST-FILL-AMT-1`、`severity=MEDIUM`、`status=OPEN`；`occurrenceCount>=1`；`expected/actual` 为阈值 vs 金额；`GET .../{alertId}` 的 `occurrences[].eventId` 指向注入事件；`GET .../evidence` 的 `sourceEvents[]` 含 canonical 事件（或 canonicalMissing=true 且 evidence 标缺失）、`fill` 可能不存在（合成 fillId 无 `trade_fill`）→ `missing` 有 fill/order，不编造；`alerts.summary` 计数增加。 |
| AC-02 | 合成 `AUDIT.REVERSE_ENTRY`（上海时间 03:00，同一 entityId、operator）→ 分别出现 STREAM-001、STREAM-002 两条告警（dedupeKey 不同、ruleCode 不同）；`GET /audit/findings?limit=50` 不因 B1 新增行（B1 不写旧表）；cutover 后（§8.5）`audit_finding` 对 STREAM-001/002 无新增（`last_seen > T0` 为空）；旧 finding 行数不变。 |
| AC-03 | 无 link 的 `ORDER_FILLED` 注入后：宽限期（120s）内查询无 FILL_WITHOUT_VOUCHER；宽限期到点后 ≤60s 出现 HIGH 告警（`occurrenceKey` 为 `TIMER:<eventId>`；`evidence.voucherLink=null`、`missing` 含 voucherLink；`consumeLog` 状态如实）；有 link 的测试反例到点不告警（fixture link 存在）。 |
| AC-04 | 夹具 `TEST-ACC-NEG`（cash_total<0），注入其 `ORDER_FILLED` → NEGATIVE_CASH CRITICAL 告警；`occurrences[].observed.lookups[]` 有 `trade_account` + observedAt + cashTotal；`actual.cashTotal` 负值；`dueAt = firstSeenAt + 30min`（近似）；`GET .../evidence` 的 `account.observed` 与 `current` 分开。 |
| AC-05 | 窗口用例各自命中且**仅 1 个 occurrence**（同窗口再发不增加）；`occurrence.windowStart/windowEnd` 正确；`observed.window.count/amountSum` 为达到阈值时的值；五个规则分别（MULTI_REVERSAL_5M=2、HIGH_RISK_OPS_5M=5、TRADE_BURST_1M=10、ACCOUNT_DAILY_AMOUNT=5,000,000、DUPLICATE_FILL_EVENT=2 个不同 eventId）；`occurrence.source_event_ids` 包含窗口内事件。**幂等补充：同一 eventId 重复投递两次（阈值前）→ count/amountSum/eventIds 不增、不告警；不同 eventId 达阈值才告警；`DUPLICATE_FILL_EVENT` 同 eventId 两次不算 2 个 distinct。** |
| AC-06 | 注入 occurredAt 早于当前桶（如 now−10min）的 `AUDIT.REVERSE_ENTRY` → 无新 MULTI_REVERSAL 告警；`GET /quant/realtime/eval-skips?ruleCode=MULTI_REVERSAL_5M` 有 `reasonCode=LATE_AFTER_WINDOW_CLOSED` 的该 event；`stream_job_run.metrics_json.lateSkipCount` 增加；`alerts` 不出现该事件产生的 occurrence。 |
| AC-07 | 同 dedupeKey 二次命中（同 fillId 不同 eventId，在去重周期内）→ 仍 1 条 BIG_AMOUNT 告警且 `occurrenceCount` 增加、无新 alertId；对其 `REQUEST_CLOSE(RESOLVED)`（MEDIUM 直接终态）→ 再注入同 fillId 新 eventId（仍在窗口）→ 状态仍 RESOLVED、occurrenceCount+1（ACCUMULATE），无重开；用 HIGH 规则（STREAM-001）重复：关闭→窗口内再命中 → 同 alertId 状态回 OPEN、`reopenCount+1`、`dispositions` 有系统 `REOPENED`；窗口外（或用 SQL 将 last_seen 回拨超过 dedupe window 的测试夹具）→ 新 alertId、cycleNo+1。 |
| AC-08 | SUPPRESS（MEDIUM，ALERT_DISPOSE）→ `suppressions[]` 有记录、`suppressedUntil` 更新；期内同 dedupeKey 命中（**包括 latest 为活跃告警的情况**）→ 不新开/不重开、occurrenceCount 增、`observed_json.suppressed=true`、**无任何新 outbox（含无 ALERT.UPDATED）**；到期（或直接 REVOKE）后再命中 → 正常重开/新建；HIGH 用 ALERT_DISPOSE 调用 SUPPRESS → 1000「需要权限 RISK_OVERRIDE」；加 `X-User-Roles: ADMIN,...,RISK_OVERRIDE` 直连 → 成功且 `overrideFlag=true`；`audit_log` 有 `ALERT_SUPPRESS_OVERRIDE`。 |
| AC-09 | ACKNOWLEDGE → status=ACKNOWLEDGED、`acknowledgers` 增加；再次 ACK 另一用户 → 仍 ACKNOWLEDGED、acknowledgers 2 人；CLAIM（无 owner）→ owner=operator；ASSIGN → owner 变；START（ACK 后）→ IN_PROGRESS；COMMENT/ESCALATE/REQUEST_RECHECK → 状态不变、disposition 增加；终态后 ACKNOWLEDGE/START/REQUEST_CLOSE → 1000；`allowedActions` 与实际一致。 |
| AC-10 | 对 HIGH 告警 `REQUEST_CLOSE` 缺 basis → 1000；补齐（reason/basis）→ PENDING_REVIEW、`pendingReview` 有值；同一 operator 的 `REVIEW_CLOSE`（带 ALERT_CLOSE_REVIEW）→ 1000「复核人不能是申请人」；以另一 X-User-Name + `ALERT_CLOSE_REVIEW` 直连 APPROVE → 终态 RESOLVED、`dispositions` 有 REVIEW_CLOSE；另案 REJECT → 回 IN_PROGRESS（原状态）且 reviewNote 有值；WITHDRAW → 回原状态；MEDIUM `REQUEST_CLOSE` 直接终态。 |
| AC-11 | `REQUEST_CLOSE(OVERRIDDEN)` 以仅 `ALERT_DISPOSE` 直连 → 1000；带 `RISK_OVERRIDE` 提交 → PENDING_REVIEW（无论级别）；由另一用户带 `ALERT_CLOSE_REVIEW` approve → 终态 OVERRIDDEN、`overrideFlag=true`、`audit_log` 有 `ALERT_OVERRIDE`；`summary.realtime.overridden` +1、`resolved` 不变；对比操作前后 `CHECKSUM TABLE journal_entry, trade_fill, trade_account, trade_order` 不变；`trade_*` 行数不变。 |
| AC-12 | `GET /quant/realtime/alerts?source=ALL` 含 REALTIME + `LEGACY_RISK_ALERT`（若存在）+ 非 superseded 旧 finding；`includeSuperseded=true` 或 `source=LEGACY_AUDIT_FINDING` 时出现 STREAM-001 类旧 finding 且 `legacyReadOnly=true`、`occurrenceCount=null`；legacy `allowedActions=[]`；对 `LEGACY_AUDIT:...` 调新 disposition → 1000；B1 前后 `SELECT COUNT(*), MAX(last_seen) FROM audit_finding` / `risk_alert` 不变（除非旧生产方自身的操作）。 |
| AC-13 | 同 offset 区间 `risk-replay` 两次：第二次后 `alert_occurrence` 新增行数 = 0（`duplicate_count` 增加）、`realtime_alert` 行数/状态/occurrence_count 不变；两次 REPLAY run 均 SUCCESS + finished_at；LIVE run 不受影响；新 occurrence 若产生则 `isReplay=true`；**REPLAY 新建告警 `origin=REPLAY`、`has_live_occurrence=0`，默认 `GET /alerts` 与 summary 不含，`includeReplay=true` 才出现；若该告警后续得到**成功插入的** LIVE occurrence（ACCUMULATE/REOPEN）→ `has_live_occurrence=1`，默认视图出现（origin 仍 REPLAY）；同 occurrence_key 的 LIVE duplicate 不算**。 |
| AC-14 | 注入一条迟到但窗口未关闭的事件（如当前桶内 occurredAt 早于水印但未到 windowEnd+lateness）→ occurrence.lateArrival=true 且照常累计；`asOf` = create→ack→close→reopen 各阶段时点：状态/owner/escalated/closed/pendingReview 由最新 `seq` 的 `state_after_json` 快照给出（reopen 后 owner=null、escalated=false、closed=null），之后改动不改历史 asOf 结果；**夹具造 `detectedAt < asOf < visibleAt` 的 occurrence → asOf 视图不计入（按 visible_at）**；`asOf` 未来 +61s → 1000；asOf 详情 `allowedActions=[]`；证据无 `current`、无 `visibleAt > asOf` 的事件/观测；`dispositions` 并列 created_at 用 `seq` 排序。 |
| AC-15 | 无 `ALERT_VIEW` 的直连（`X-User-Roles: QUANT_VIEW` 或空）→ 1000 需 ALERT_VIEW；`ALERT_VIEW` 但无 `ALERT_DISPOSE` → 写 1000；缺 `X-User-Name` → 1000；重复 `requestId` 第二次 → `idempotent=true` 且 `alert_disposition` 行数不变；`DELETE /quant/realtime/alerts/{id}` → 404/405（无路由）；`GET /quant/realtime/alerts?asOf=2099-01-01T00:00:00%2B08:00` → 1000。 |
| AC-16 | 20 次合成高优事件（STREAM-001）记录注入前 T0 与 API 首见时间：`visible_at - occurred_at` 的 p95 ≤30s（目标）、最大 ≤60s；`sla-report` 输出同结论；FILL_WITHOUT_VOUCHER 的可见延迟按 `visible_at − (occurred_at + 120s)` 计；窗口规则从阈值首次达到事件计；若未达目标，在测试报告写实测值而非改口径。 |
| AC-17 | `docker compose ps` 17 running；`/jobs/overview` 有 `b1-stream-risk-review` RUNNING；`stream_job_run` job_code=STREAM_RISK_REVIEW 有 RUNNING 行且 heartbeat 新鲜；`docker-healthcheck` 0；`GET /quant/bigdata/stream/jobs` 仍返回 B0 作业且行为不变；`bash scripts/ci-local.sh --no-smoke` 通过（flink/quant 单测）；`bash scripts/doc-lint.sh` error=0（INDEX 未登记 warning 由 Lead 登记后消除）；B0 回归（注入一条 B0 事件仍入 canonical）。 |
| AC-18 | `realtime-ops.sh parity --rule BIG_AMOUNT --trade-date <T> --strict` 的 onlyBatch/onlyStream 为空（受控数据；或差异均有 `explained` 原因）；`NEGATIVE_CASH` 对当前状态一致；`FILL_WITHOUT_VOUCHER` 在宽限完成后与含 link 的数据一致；`FILL_WITHOUT_VOUCHER` 对宽限中的 fill 差异标为 expected (explained)。 |
| AC-19 | LIVE 首启：以新的 group（无已提交位点）启动 `risk-up`（默认 `--startPolicy latest`）；启动前已写入 `trade-events` 的 `TEST-` 历史事件不被消费（无新 occurrence/告警）；启动后新注入事件正常产生告警。随后 `risk-replay --from/--to` 回填该历史区间 → 产生 `is_replay=1` occurrence、`origin=REPLAY` 告警。账本 `metrics_json.startPolicy=latest, freshStart=true`；纯回填告警 `origin=REPLAY, has_live_occurrence=0` 默认 `/alerts` 与 summary 不含、`includeReplay=true` 可见；**再注入一条同 dedupeKey 的 LIVE 事件使其 ACCUMULATE/REOPEN → `has_live_occurrence=1`，默认视图出现（混合可见性，origin 仍 REPLAY）**；`--startPolicy earliest` 仅显式传入才从 earliest 起并留痕；验证不自动回填 30d 历史。 |
| AC-20 | 时间四元组：任一注入事件 → `GET .../evidence` 的 `sourceEvents[]` 含 `publishedAt`/`receivedAt`/`occurredAt`/`visibleAt`；detail 的 `occurrences[]` 同四字段，且 detail 有 `firstPublishedAt`/`firstReceivedAt`/`dataAsOf`。`stream_event_record` 查询 select `published_at` 并输出；四元组非空（旧事件缺 publishedAt 为 null 且 `missing` 说明，不编造）；`visibleAt` 为唯一 as-of 边界、`detectedAt` 不是；`dataCutoff/dataAsOf` 与 `visibleAt` 分列。 |
| AC-21 | **ORDER_FILL_CHAIN_INVALID 端到端**：注入 `ORDER_FILLED`（如 orderId=`TEST-ORD-MISSING`，无对应 trade_order）→ outbox 提交后即时评估产生 HIGH 告警；`occurrences[].observed.reasonCodes` 含 `ORDER_NOT_FOUND`（及可选 `AMOUNT_MISMATCH`）；证据 `order=null`、`missing` 含 order；再以测试夹具造 `trade_order`（如 LIMIT 限价单或被 CANCELLED）并注入不一致成交 → 命中对应 reasonCode（`LIMIT_PRICE_BREACH` / `ORDER_STATUS_INVALID`）；lookup 异常 → `LOOKUP_FAILED` skip 不误报。 |
| AC-22 | **VOUCHER_BOOKING_MISMATCH 端到端 + 提交可见性**：① 对无 journal 的测试 entryId 注入 `AUDIT.TRADE_BOOKED`（模拟 audit 先于事务提交）→ grace+重试窗口内**不产生 Hit/告警**，耗尽后 `GET /quant/realtime/eval-skips` 出现 `LOOKUP_NOT_VISIBLE`（无 VOUCHER_NOT_FOUND 告警）；② 对另一测试 entryId 先注入 `AUDIT.TRADE_BOOKED`（当时 journal 不存在），在重试窗口内插入夹具 `journal_entry`+`journal_entry_line`（不平时）→ 下一轮 gate 查到后正确命中 `NOT_BALANCED` HIGH 告警；③ 夹具平衡且金额相符 → 不命中；证据含 journal_entry/lines/link/fill。 |

- 验收记录写入 `docs/test/phase3/PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-TEST-REPORT.md`（Lead/测试者在实现后创建；本轮不建占位文件）。

---
## 十、实施顺序、回退与风险

### 10.1 实施顺序（每个小步可验证）

1. **DDL + 种子**：`phase41_realtime_alert.sql` → dev 复跑两次；`phase41_rbac.sql` 应用；核对 7 表、12 条规则、4 权限；不动旧表。
2. **规则评估纯函数**：`RiskRuleCatalog`、`EventRuleEvaluator`、`ObservationRuleEvaluator`、`WindowRuleEvaluator`、`DedupePlanner` + 单测（§9.1）。
3. **Flink 算子**：水印生成器、窗口函数、宽限函数 + harness 单测（阈值/迟到/超窗/计时）。
4. **AlertSink / EvalSkipSink / Ledger** + sink 单测（幂等/重开/抑制/新 cycle）。
5. **作业入口 + 账本 + ops 脚本**：LIVE 起流、REPLAY 有界、reconcile；`GET /quant/bigdata/stream/jobs` 看到新 job_code；先跑注入冒烟（AC-01）。
6. **quant 只读接口**：列表/摘要/详情/证据/规则/eval-skips + legacy 统一视图 + asOf + 单测；`allowedActions`。
7. **处置服务**：状态机/复核/覆盖/抑制/幂等/audit_log/outbox + relay + 单测；API 200/1000 用例。
8. **验收与收尾**：healthcheck/ci-local；注入验收（AC-01~22）、parity、SLA 报告；cutover 步骤执行与留证；测试报告/文档（Lead）。

- 可选增量（总体设计 §4.4）只在 1–7 通过后评估；不在首版验收范围内；不阻塞 G2。

### 10.2 回退

- 代码/设施：`realtime-ops.sh risk-cancel` 停 B1 作业；quant 回退版本（`/quant/realtime/**` 仅新增，回退不影响旧 API）；compose 撤 quant 的 `KAFKA_BOOTSTRAP_SERVERS`；新表数据保留（不删证据）。
- 旧生产方：按 §8.5 回滚（task `AUDIT_KAFKA_ENABLED=true`、`audit_rule.enabled=1`）；旧 finding 未动。
- 迁移：不自动 DROP；如需清除新表，必须先备份并人工确认；不动旧表。

### 10.3 风险与边界提醒（与总体设计 §15 一致）

- **范围**：3 周内做首版 12 条规则 + 告警/API/FE 契约；不铺全量审计/B2/B3；可选增量延后。
- **观测语义**：`NEGATIVE_CASH` / `ORDER_FILL_CHAIN_INVALID` / `FILL_WITHOUT_VOUCHER` 依赖当前业务表观测，as-of 只认固化 observed；重放可能因当前状态变化不再命中；`parity` 只按当前/受控数据解释。
- **无 savepoint 重启**：丢窗口聚合与未到期宽限计时；升级必须 `risk-cancel --savepoint` → `risk-up --savepoint`；补算用 `risk-replay`。
- **固定窗口**边界可能漏报（1m/5m 跨桶）；阈值需校准；`seenEventIds` 每窗口 5000 上限，超限记 `seenEventIdsTruncated`（不静默；小体量前提见 §3.5）。
- **`AUDIT.TRADE_BOOKED` 提交可见性**：必须经 `CommitVisibilityGate`（§4.7.1）；任何绕过 gate 的同步读库判定都可能误报 VOUCHER_NOT_FOUND——单测/AC-22 锁定。
- **回填/LIVE 混合可见性**：默认按 `has_live_occurrence=1`，不是 `origin`（REPLAY 建 + LIVE 命中 → 可见）；若实现误用 origin 过滤会漏真 LIVE 告警——UnifiedAlertViewTest/AC-19 锁定。
- **旧路径停用**：只通过 task `AUDIT_KAFKA_ENABLED=false`（不能动 entry）与 `audit_rule.enabled=0`；`cutover-status` 只读核对；回滚简单。
- **`superseded` 由 cutover 显式置位（v1.1）**：种子 `legacy_superseded=0`（未 cutover 时旧 finding 仍在默认视图）；停用旧生产方后按 §8.5 置 1；回滚置回 0（默认视图恢复旧源）。不靠规则归属隐式隐藏。
- **秒级时效**：`≤60s` 是目标不是 SLA 承诺；窗口/宽限/前端轮询分开计；未达目标如实记录。
- **无通知/无值班/无数据范围隔离**：列入未决；不假称已实现。
- **time zone**：统一 Asia/Shanghai；audit 事件 `trade_date` 用 occurredAt 上海日期（B0 规范化）；不拿 `occurred_at` 当交易日。
- **旧 `CASH_MISMATCH` 全局 1002 口径缺陷**：B1 不流化、不修改旧 SQL；3-05 修。

---

## 十一、决定记录与待确认

### 11.1 设计确定（供实现遵循）

1. 输入直连 Kafka、复用 B0 normalizer；canonical 只作证据；不改 B0 canonical 表/ingest 作业。
2. 首版 12 条规则（见 §3，含 v1.1 拉入 MUST 的 `VOUCHER_BOOKING_MISMATCH`）；可选增量（CROSS_PERIOD / VOUCHER_WITHOUT_FILL / DUPLICATE_VOUCHER / REVERSAL_DAILY）与移交 3-05 的清单见总体设计 §4.1/§4.4。
3. 时间语义：事件时间 + LIVE 空闲墙钟水印（REPLAY 只用事件时间）；固定窗口；allowLateness 60s/300s；阈值首次达到即命中；超窗写 `alert_eval_skip`；`visible_at` 为 as-of 边界。
4. 观测型规则记录 `observedAt` 固化观测；as-of 不重查 DB；证据区分 observed/current。
5. `dedupeKey=ruleCode@ruleVersion|subjectType:subjectId` 仅告警分组；**`occurrence_key` 是唯一幂等键**；窗口 `Agg` 按 `seenEventIds` 聚合幂等；dedupe 周期按可见时间；REOPEN/ACCUMULATE 按规则；**抑制优先（含活跃告警）且抑制期不发任何 outbox（observed.suppressed=true）**；抑制不删历史。
6. 状态机八态；ACK 仅知悉；HIGH/CRITICAL 关闭与所有 OVERRIDDEN 均需第二人复核（复核人≠申请人）；覆盖风控独立权限 `RISK_OVERRIDE`；无删除、无自动关闭。
7. 统一视图只读聚合三源；旧表零改动；`legacy_superseded` 种子 0（未 cutover 旧 finding 默认仍可见），cutover 停旧生产方后置 1、回滚置 0；cutover 停旧生产方（task 开关 + `audit_rule.enabled=0`）。
7.1 LIVE 默认 `--startPolicy latest`（fresh 从 latest 起、不回填）；历史回填仅走有界 `risk-replay`（`is_replay=1`、`origin=REPLAY`、`has_live_occurrence=0` 默认隐藏、`includeReplay=true` 可见；若之后成功插入 LIVE occurrence → `has_live_occurrence=1`，默认可见，origin 仍 REPLAY；duplicate LIVE 不改变）。
7.3 默认可见性：`realtime_alert.has_live_occurrence=1`（存在任何 LIVE occurrence）；`origin` 仅首次来源展示/筛选，不控制可见性；`includeReplay=true` 取消过滤；asOf 用 `EXISTS(alert_occurrence is_replay=0 AND visible_at ≤ asOf)`。
7.4 提交可见性：`AUDIT.TRADE_BOOKED` 触发的观测规则经 `CommitVisibilityGate`（grace 3000ms + 重试 `[2000,5000,10000]`）；不可见不产生 Hit，耗尽写 `EvalSkip(LOOKUP_NOT_VISIBLE)`。
7.2 as-of：occurrence/canonical 以 `visible_at` 为唯一边界；disposition 用 `created_at ≤ asOf` 的最新 `seq` 的 `state_after_json` 快照（非状态动作也写 to_status/快照）；`detected_at` 不作过滤；前提为同告警 `FOR UPDATE` 串行（seq 顺序=提交顺序）；`seq` 由 MySQL 生成、用 generated key/`LAST_INSERT_ID()` 取回。
8. 新表 7 张 + RBAC 4 权限；API 前缀 `/quant/realtime`；唯一处置写端点 `POST .../dispositions`；`requestId` 幂等；`asOf` 只读。
9. 运行：作业 `STREAM_RISK_REVIEW`（`b1-stream-risk-review`）；独立 LIVE/REPLAY group；复用 `stream_job_run`；不改容器数；quant 增加 Kafka 生产者 + outbox relay。
10. 时效目标：后端 `visible_at − occurred_at` p95 ≤30s、端到端（含 FE 轮询）≤60s 目标；宽限/窗口另行计。
11. 16 条风险、限制与未决见总体设计 §15（含新规则阈值、宽限 120s、角色授权、通知/值班、数据范围、legacy 治理、可选增量批准、观测语义确认等）。

### 11.2 待 Lead/用户确认（不阻塞评审；默认按本设计实施，如否定再改）

- 新窗口规则的初始阈值（2/5/10 笔、5,000,000 元、2 次重复事件）是否符合业务口径；宽限 120s 是否合适。
- `AUDITOR` 默认获得 `ALERT_DISPOSE` + `ALERT_CLOSE_REVIEW`、`RISK_OVERRIDE` 仅 ADMIN 的授权分配；是否新增独立 RISK 角色。
- 是否接受「观测型规则 as-of 只认固化观测，不重放历史 DB」的口径。
- 是否批准可选增量（§4.4）在首版验收后同阶段增量开启。
- 是否需要在 3-05 之外单独补审计 outbox 以突破 30 天重放限制。
- 通知渠道/值班/负责人分配（B1 不做，后续阶段）。
- LIVE 历史回填审批：默认不回填；是否/何时用有界 `risk-replay` 补切换前缺口、由谁审批（回填告警 `origin=REPLAY`、`has_live_occurrence=0`，默认视图排除；LIVE 命中后可见）。

---

## 十二、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-26 | 首版：PHASE3-03（B1）详细设计 — 实施范围/文件清单/不变量、7 张表 DDL 与 RBAC/规则种子、12 条规则详细定义（含可选增量摘要）、Flink 作业拓扑/水印/窗口/宽限/观测/AlertSink 事务/去重规划/账本、生命周期与处置服务（状态机/复核/覆盖/抑制/幂等/outbox/audit_log）、`/quant/realtime/**` API 契约与 view model、证据链装配、ops/compose/healthcheck/cutover、单测清单与 AC-01~22 验收命令/断言、实施顺序/回退/风险、决定与待确认 |
| v1.1 | 2026-12-26 | 按 Lead / b0-reviewer 独立评审修订（5 blocking + 7 non-blocking）：**B1** DedupePlanner 抑制优先（活跃+抑制→SUPPRESSED），sink 记 occurrence/计数、`observed_json.suppressed=true`、不发任何 outbox（含 ALERT.UPDATED），补单测/AC-08；**B2** 窗口 `Agg` 增加 `seenEventIds`（§3.5/§4.5），重复 eventId 不累加不触发阈值（DUPLICATE_FILL_EVENT 同 eventId 只算 1），补单测/AC-05；**B3** `alert_disposition` 加自增 `seq` + `state_after_json`，每条 disposition 写有效 `to_status` 与快照，as-of 取最新 seq 快照（REOPEN 清空显式回放），observations 统一 `visible_at` 过滤（不用 detected_at），补 create→ack→close→reopen 与 detected<asOf<visible 测试/AC-14；**B4** LIVE 默认 `--startPolicy latest`（committedOffsets(LATEST)，fresh 不回填），历史回填只走有界 `risk-replay` 且 `origin=REPLAY` 默认视图排除（`includeReplay`），`--startPolicy earliest` 仅显式测试，AC-19；**B5** occurrence/告警/证据补 `publishedAt`+`receivedAt`（`first_published_at/first_received_at`；canonical 查询 select `published_at`），AC-20 四元组。非阻塞：BIG_AMOUNT.expected 统一 threshold/comparator；`legacy_superseded` 种子 0、cutover 置 1/回滚置 0（§8.5）；`VOUCHER_BOOKING_MISMATCH` 入 MUST（§3.3.3，共 12 条）；`occurrence_key` 为唯一幂等键、dedupeKey 仅分组；运行期幂等插入改 ON DUPLICATE KEY no-op / 仅捕获 1062（§4.8.1）；补「转人工业务流程」动作映射（§5.1） |
| v1.2 | 2026-12-26 | 按 Lead v1.1 focused 复核（2 新 blocking + 5 小项）：**N1** 新增 §4.7.1 `CommitVisibilityGate`（`AUDIT.TRADE_BOOKED` 同事务内 publish 的提交可见性保护；VOUCHER_BOOKING_MISMATCH 移除 VOUCHER_NOT_FOUND reasonCode，seed 增 `visibilityGraceMs`/`visibilityRetryDelaysMs`，不可见不 Hit、耗尽 `EvalSkip LOOKUP_NOT_VISIBLE`；补 `CommitVisibilityGateTest` 与 AC-22）；**N2** `realtime_alert.has_live_occurrence` 作默认可见性（存在任何 LIVE occurrence 即显示；LIVE occurrence 置 1 永不复位；sink/API/`includeReplay`/`origin`/asOf 同步；混合场景单测与 AC-19 更新）；补 AC-21 `ORDER_FILL_CHAIN_INVALID` 端到端；删除 expected_json 的 `amountLt` 残留；补 seenEventIds 生命周期/小体量前提与每窗口 5000 上限；补 as-of 的 `FOR UPDATE` 串行前提与 `seq` 用 generated key/`LAST_INSERT_ID` 取回说明。 |
| v1.3 | 2026-12-26 | 按评审 APPROVE 后 3 项非阻断澄清：拓扑/分发补 CommitVisibilityGate 分支；`origin` 旧表述改为 has_live_occurrence 口径；重复键 0 行分支在 LIVE 命中时仅置 has_live_occurrence=1（不增计数/不改状态/不发 outbox）。 |
| v1.4 | 2026-12-26 | 实现 review 定稿：v1.3 的「duplicate LIVE 置 has_live_occurrence」与 asOf（EXISTS is_replay=0）矛盾，撤销；只有成功插入的 is_replay=0 occurrence 才算 LIVE occurrence；duplicate 分支不改 has_live_occurrence，current 与 asOf 一致。 |
