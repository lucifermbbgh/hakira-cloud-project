# PHASE3-04 持仓/关注行情与官方公告事件中心（B2）— 详细设计

> **文档 ID：** DOC-PHASE3-04-DETAILED-DESIGN
> **版本：** v1.2 · 2026-12-27
> **阶段：** PHASE3-04 · 持仓/关注行情与官方公告事件中心（三期 B2）
> **状态：** 🧪 v1.2 设计评审通过；实现/独立实现 review APPROVE；待用户验收
> **维护人：** hakira
> **上游：** [PHASE3-04 设计](../../design/phase3/PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-DESIGN.md)
> **关联：** [PHASE3-02 详细设计](PHASE3-02-DATA-STREAM-BATCH-PLATFORM-DETAILED-DESIGN.md) · [PHASE3-03 详细设计](PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-DETAILED-DESIGN.md) · [FE-6 实时风险与运营中心 — 详细设计](../../frontend/detailed-design/FE-6-REALTIME-RISK-OPERATIONS-DETAILED-DESIGN.md) · [API-DOCUMENT](../../design/API-DOCUMENT.md) · [ARCHITECTURE](../../design/ARCHITECTURE.md) · [ROADMAP](../../requirements/ROADMAP.md)
>
> 本文给出 PHASE3-04（B2）的数据模型 DDL、采集器/适配器、Flink 作业、规则详细定义、B1 复用与兼容小改、API 契约、权限/幂等、运维/健康检查、测试与验收命令。目标/非目标/验收语义以总体设计为准。**本轮不实现代码；DDL/类名/路径为实现建议，实际命名以实现评审为准。**
>
> **评审修订（v1.1，2026-12-27）：** 按 Lead / b0-reviewer 5 条 blocking + 5 项澄清修改：C3 `RuleLookup extends java.io.Serializable`（无捕获静态方法引用）+ `AlertSinkSerializationTest`（`InstantiationUtil` 往返 + `env.getStreamGraph().getJobGraph()` 真实 job graph 构建）；revision 仅按当前有效范围 ∩ `data.codes` 处理 link（MISASSOCIATED 不复活、out-of-scope 保持）；新 link 必回 `PENDING_REVIEW`（清 reviewed 字段）；collector 游标 `announcementId|code|contentHash` 并明确不回溯窗口前公告；顶层 `isPoc/source/notice` + 字段扫描断言；注入 `Clock` 与 AC-03 固定 Clock=2027-01-04 日历未覆盖单测；pct 非法候选忽略不写 skip、`POSITION_FIELDS_INVALID` 只用于 cost/qty/成本字段不可用；AC-11 不再硬断言 404/405；§4.1 启动顺序先 ledger `newRun` 再校验/`finishFailed`；C4 B1 计数影响 + 上线/回滚顺序；`latest_fetched_at` 字段与 §4.7 同步。

---

## 一、实现范围、文件清单与不变量

### 1.1 变更清单（计划）

| 文件 / 模块 | 变更 | 说明 |
|---|---|---|
| `file/phase42_market_watch_announcement.sql` | 新增 | 7 张表（§2）+ B2 `alert_rule` v1.0 6 条种子；`CREATE TABLE IF NOT EXISTS` / `INSERT IGNORE`；不改旧表；登记 `scripts/db-init.sh`（phase41 之后）与 `docs/conventions/目录约定.md`（Lead） |
| `file/phase42_market_watch_announcement_rbac.sql` | 新增 | `hakira_auth`：`WATCHLIST_MANAGE`、`ANNOUNCEMENT_REVIEW` 及角色映射（§2.10）；手工执行，不入 db-init |
| `data-collector/requirements.txt` | 修改 | 增加 `kafka-python>=2.0.2,<3`（纯 Python；镜像构建需重装依赖） |
| `data-collector/daily_scheduler.py` | 修改 | 启动时按 `WATCH_ENABLED` 启 watch 后台线程（§3.1）；每日 17:35 采集循环不变 |
| `data-collector/market_collector/watch/__init__.py`、`scope.py`、`session.py`、`envelope.py`、`quote_adapter.py`、`announcement_adapter.py`、`state.py`、`publish.py`、`loops.py` | 新增 | watch 采集模块（§3） |
| `data-collector/tests/test_watch_*.py` | 新增 | 纯函数/夹具单测（不联网；unittest，与现有 tests 一致） |
| `hakira-ledger-flink/.../contract/CanonicalEventWriter.java`、`DlqEventWriter.java` | 新增（抽取） | 从 B0 `StreamEventJdbcSink`/`StreamDlqJdbcSink` 抽出 canonical/DLQ 写入 SQL 幂等 helper（行为不变）；B0/B2 共用（§4.4） |
| `hakira-ledger-flink/.../sink/StreamEventJdbcSink.java`、`StreamDlqJdbcSink.java` | 修改（小） | 改为调用上述 helper；B0 行为/计数不变 |
| `hakira-ledger-flink/.../risk/job/RuleCatalogLoader.java` | 修改（小） | `WHERE enabled=1 AND family IN (B1 四个 family)`（§6.2） |
| `hakira-ledger-flink/.../risk/rule/RiskRuleCatalog.java` | 修改（小） | 增加 `B1_FAMILIES` 常量；校验逻辑不变（§6.2） |
| `hakira-ledger-flink/.../risk/ledger/RiskRunLedger.java` | 修改（小） | 增加带 `jobCode` 的 `newRun` 重载；旧签名委托 `JOB_CODE` 常量，B1 不变（§6.2） |
| `hakira-ledger-flink/.../risk/sink/AlertJdbcSink.java` | 修改（小） | 增加规则查找注入（默认 `RiskRuleCatalog::get`），B1 旧构造不变（§6.2） |
| `hakira-ledger-flink/.../market/**` | 新增 | `job/MarketReviewJob`、`MarketReviewOptions`、`MarketRuleCatalogLoader`；`rule/MarketRuleCatalog`、`MarketRuleEvaluator`、`MarketBucketKey`、`PositionThresholdResolver`；`function/MarketIngestFunction`、`QuoteEvaluateFunction`、`AnnouncementLinkFunction`；`model/**`；`metrics/MarketMetrics`；`contract/CanonicalEventWriter`、`DlqEventWriter`（§3–§5） |
| `hakira-ledger-flink/src/test/java/com/hakira/ledger/flink/market/**` | 新增 | 规则/桶/公告关联/复用 sink/账本/DLQ 单测（§10.1） |
| `hakira-ledger-quant/.../market/**` | 新增 | `controller/MarketController`；`service/MarketWatchlistService`、`MarketQuoteService`、`MarketAnnouncementService`、`MarketAnnouncementReviewService`、`MarketSummaryService`、`MarketAlertEvidenceService`；`mapper/MarketWatchlistMapper`、`MarketQuoteMapper`、`MarketAnnouncementMapper`、`MarketSummaryMapper`；`security/MarketPermission`；`config/MarketClockConfig`（`Clock` bean，默认 Asia/Shanghai，测试可注入固定 Clock）；`dto/**`（§7） |
| `hakira-ledger-quant/.../alert/mapper/AlertMapper.java`、`service/RealtimeAlertService.java`、`controller/RealtimeAlertController.java` | 修改（可选 family 过滤） | `/quant/realtime/alerts` 与 `/summary` 增加可选 `family`；默认语义不变（§6.2/§7.6） |
| `hakira-ledger-quant/src/main/resources/application.yml` | 修改（小） | `market.quote-stale-after-seconds: ${MARKET_QUOTE_STALE_AFTER_SECONDS:300}`（与 collector 同默认） |
| `hakira-ledger-quant/src/test/java/.../market/**` | 新增 | 单测/控制器用例（§10.1） |
| `scripts/market-ops.sh` + `scripts/market_ops.py` | 新增 | market-up/status/cancel/replay/reconcile-runs/source-status/watchlist-dump/dlq-list/rule-list（§9.1） |
| `scripts/docker-healthcheck.py` | 修改 | 会话感知的来源健康 + B2 作业/账本/API/日志检查（§9.4） |
| `scripts/ci-local.sh` | 修改 | `py_compile market_ops.py`；collector 单测（容器/venv 可用时执行 `unittest`，见 §10.1） |
| `docker-compose.yml` | 修改 | `collector` 增加 watch 环境变量 + `KAFKA_BOOTSTRAP_SERVERS`；`quant` 增加 `MARKET_QUOTE_STALE_AFTER_SECONDS`；**不新增服务/卷**（§9.3） |
| `docs/design/API-DOCUMENT.md`、`docs/INDEX.md`、`docs/requirements/ROADMAP.md`、`docs/design/ARCHITECTURE.md`、`docs/conventions/目录约定.md`、测试报告 | Lead 负责 | 本轮不改；实现/验收后登记同步 |
| `hakira-ledger-trade` / `entry` / `stock` / `task`、旧 `risk_alert`/`audit_finding` 生产方 | **不改** | B2 只读业务表；旧风控扫描/旧告警保留（§6.4） |
| `frontend/` | **不改** | FE-6（Kimi）按 §7/总体设计 §13 契约实现 |

### 1.2 写范围与非范围

- **写范围**：`data-collector`（watch 模块/调度/依赖）、`hakira-ledger-flink`（market 包 + 上列小改）、`hakira-ledger-quant`（market 包 + family 过滤）、`file/phase42_*.sql`、`scripts/`、`docker-compose.yml`（collector/quant env）、文档（Lead）。
- **不写**：`hakira-ledger-trade`、`entry`、`stock`、`task`；`trade_*`、`journal_*`、`portfolio*`、`market_instrument`、`market_calendar`、`market_daily_bar`、`risk_alert`、`audit_finding`、`audit_rule`；B0 `KafkaOffsets.TOPICS`/ingest 作业订阅；B0/B1 既有表结构；B1 状态机/权限语义/既有 API 参数与响应字段（仅新增可选 `family`）。

### 1.3 不变量（实现时不可违反）

1. **只读关注/持仓来源**：有效范围 = `trade_position.qty_total>0` ∪ `market_watch_item.enabled=1`；不为持仓落「自动关注」副本；范围外不产告警、不展示为非关注行情。
2. **不制造假数据**：未知/缺失 = `null`，不写 0/不编造；`price` 无值不填 0；`weightPct` 无价时 null + 原因；公告代码只来自官方 `secCode`，不按名称/标题猜。
3. **来源与时间可追溯**：快照必须有 `quoteTime`（源）与 `fetchedAt`（采集）、`source`、`isPoc`；没有 `quoteTime` 不发布；不用 `fetchedAt` 冒充 `quoteTime`；`occurredAt=quoteTime`/`publishedAt`，不用当前时间。
4. **过期可见、不装实时**：开市时段过期快照（`stale=true`）仍可查但不触发新告警；API 返回 `freshness/sessionPhase/dataAgeSeconds`；休市不标 `FRESH`；源失败 `degraded` 可见；`isPoc=true` 全程可见；不静默切源。
5. **只对关注/持有**：规则在评估时再次检查有效范围与持仓；范围外不命中；持仓规则主体为 `POSITION:<accountId>:<code>`；只读业务表。
6. **复用 B1 告警/处置，不复制**：market 告警只写 B1 的 `realtime_alert`/`alert_occurrence`/`alert_disposition`（仅系统 CREATED/REOPENED）/`alert_event_outbox`/`alert_suppression`（经 B1 API）；无第二处置接口/状态机；不删除告警；ACK≠已解决；HIGH 抑制需 `RISK_OVERRIDE`。
7. **幂等裁决**：`alert_occurrence.occurrence_key` 唯一；`market_quote_snapshot` PK `event_id`；`announcement_event` PK/唯一、`announcement_revision` UNIQUE(announcement_key,content_hash)；`announcement_review_action` UNIQUE(announcement_key,request_id)；canonical `event_id` PK + `(topic,partition,offset)` 唯一；**只吸收 duplicate-key**（不得裸 `INSERT IGNORE` 吞约束/数据错误）。
8. **事件 eventId 载荷确定**：`eventId = 前缀 + sha256(canonical_json(data))[0:24]`（`MQ-`/`ANN-`；**同一 eventId ⇔ 同一载荷**，含 `fetchedAt`）；`contentHash`（公告修订身份）不含 code/fetchedAt；同内容重复采集不产假修订。
9. **公告待复核不是告警**：不设 severity、不算情绪/方向/目标价；`inferences` 恒空并有说明；只按官方代码关联；误关联/重开留痕；复核动作 append-only + `requestId` 幂等 + `state_after_json` + audit_log 镜像。
10. **四个时间不混用**：`occurredAt`（源时间/事件时间）、`receivedAt`（Kafka）、`visibleAt`（入库，as-of 边界）、`detectedAt`（评估时刻）分列；`asOf` 只读以 `visible_at ≤ asOf` 过滤；不用 `detectedAt` 作 as-of 过滤；`occurred_at` 不当交易日。
11. **不改旧世界**：不改旧表/旧接口/旧扫描；B2 不写 `risk_alert`/`audit_finding`/`trade_*`/`journal_*`；B1 兼容小改默认行为不变并有回归测试。
12. **数据源边界**：只官方公告+公开 POC 单源；限速/退避/受控并发，不绕限流、不抓全市场、不落 PDF 全文、不重分发；不接付费/授权外源。
13. **不新增常驻容器**（仍 17）；不加 topic/分区/保留；`stream_job_run` 用新 `job_code=STREAM_MARKET_REVIEW`；不写 `data_snapshot`/`data_quality_result`（PHASE3-05）。

### 1.4 对 B1 的兼容性小改（实现必须同时完成）

| # | 改动 | 原因 | 默认兼容性 / 回归 |
|---|---|---|---|
| C1 | `RuleCatalogLoader.loadEnabled` SQL 追加 `AND family IN (B1_FAMILIES)`（`AUDIT_STREAM`,`TRADE_FLOW`,`CASH_RISK`,`FREQUENCY`） | B1 `validateEnabledRules` 要求 enabled 行 = 12 条；B2 追加 MARKET_QUOTE 行后不能让 B1 起不来 | 现有 12 条全是 B1 family，行为不变；新增单测：DB 有 MARKET_QUOTE 行时 B1 校验通过；B1 12 条缺/错仍失败 |
| C2 | `RiskRunLedger.newRun(...)` 增加带 `jobCode` 的 overload；旧签名仍用 `JOB_CODE=STREAM_RISK_REVIEW`；默认 logical key 由 jobCode 生成 | B2 新作业复用同 `stream_job_run` SQL/attempt 机制 | B1 账本行 job_code/键/状态不变；B1 既有 `RiskRunLedgerTest` 保持；新增 B2 job_code 用例 |
| C3 | `AlertJdbcSink` 构造增加规则查找参数 `RuleLookup`（**`RuleLookup extends java.io.Serializable`**；`AlertRuleSpec` 可序列化）；旧构造默认无捕获静态 `RiskRuleCatalog::get` | B2 复用 `AlertSinkCore`/sink 的幂等事务，不复制；B2 的规则来自 `MarketRuleCatalog` | B1 旧构造行为不变；新增 `AlertSinkSerializationTest`（`InstantiationUtil.serializeObject` 往返 + `env.getStreamGraph().getJobGraph()` 真实 job graph 构建、B1 默认与 B2 构造均不抛 `NotSerializableException`）与 B2「market 规则可被 sink 解析」用例 |
| C4 | `AlertMapper`/`RealtimeAlertService`/`RealtimeAlertController`：列表与 summary 增加**可选** `family` 参数（逗号分隔、精确匹配、可多值）；为空时 SQL 结果含统一告警但新增 B2 告警会计入 B1 计数（见 §6.2 C4 计数影响/上线顺序） | FE-6 事件页只取 `MARKET_QUOTE`；风险页可按需过滤；B2 告警进统一告警列表 | 默认 null 不变；B1 既有参数/响应字段不动；新增 `family` 过滤测试；B1 依赖总数/计数的测试改为按 family 断言（测试报告注明）；上线须先部署 C1 代码再 seed（§6.2） |
| C5 | B0 `StreamEventJdbcSink`/`StreamDlqJdbcSink` 抽出 `CanonicalEventWriter`/`DlqEventWriter`（SQL/幂等/计数语义不变）；B2 作业调用同一 helper | 复用 B0 canonical/DLQ 语义；不复制 SQL；不修改 B0 订阅 | B0 既有 sink/规范化/幂等测试通过；B0 作业/账本行为不变；B0 表不改 |

- B1 的 `realtime_alert` 等表结构、状态机、动作矩阵、权限、`allowedActions`、证据接口、`alert-events` outbox、`RISK_OVERRIDE` 全不改；B2 通过复用而非分叉。
- B2 的规则目录：`MarketRuleCatalog` 启动校验只看 `alert_rule WHERE enabled=1 AND family='MARKET_QUOTE'`（6 条）；缺行/多行/字段不一致 → `RULE_CATALOG_MISMATCH` 并 FAILED（同 B1 风格）。

---

## 二、数据模型（DDL）

### 2.1 总则

- 迁移文件 `file/phase42_market_watch_announcement.sql`：`USE hakira_ledger;`；只 `CREATE TABLE IF NOT EXISTS` + `INSERT IGNORE` 规则种子（不 ALTER 旧表）；重复执行安全。MySQL 8.0（compose `mysql:8.0`）。
- 约定：`ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci`；`datetime(3)`（Asia/Shanghai 本地时间）；无外键（与现有库一致）；金额/价格用 `decimal`，JSON 中为字符串十进制；`json` 字段用 MySQL JSON；字符串长度按 B1 同风格。
- 不建数据库 VIEW；不建 `event_impact` / `quant_watchlist(_item)` / `news_event(_stock)` / 额外告警表（说明见总体设计 D11/D15/§6.4）。

### 2.2 `market_watch_item`（手工关注与阈值）

```sql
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
```

- 无行 = 该 code 未被手工关注；`enabled=0` 语义等同不生效（`PUT` 只写 enabled=1，`DELETE` 删行；如人工 SQL 置 0 则按未关注处理）。
- 该表只由 quant `MarketWatchlistService` 写；Flink/collector 只读。`created_by/updated_by` 来自 `X-User-Name`（写入必填）。

### 2.3 `market_quote_snapshot`（有效快照规范化投影）

```sql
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
```

- 只插不改（`ON DUPLICATE KEY UPDATE event_id=event_id`）；不建 `(code,quote_time)` 唯一（同 quoteTime 内容变化按 eventId 分开；不丢数据）。
- `trade_date` 取 `NormalizedEvent.tradeDate`（B0：优先 `data.tradeDate`）；`received_at` 取 `NormalizedEvent.receivedAt`；`visible_at`=本作业插入时刻；`is_replay`=runMode==REPLAY。
- 快照是规范化投影，canonical 是原始事实；证据通过 eventId 同时可回两者。

### 2.4 `market_data_source_state`（来源健康/降级）

```sql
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
```

- 只有 collector 写（upsert）；quant 只读。状态字段/转移规则见 §3.7。

### 2.5 `announcement_event`（一条官方公告）

```sql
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
```

- `announcement_key` 由 Flink 计算（source 固定 `CNINFO`）：`ANN-` + sha256(`source + "|" + source_announcement_id`).hex[0:20]。
- `codes_json` = 官方 `secCode` 的并集（同一公告被多个关注代码查询到时追加）；`unmappedCodes` 在读接口计算（非 `market_instrument` 的 code），不落表。
- `review_status` 与 `reviewed_*` 由 quant 复核动作/Flink 修订更新；`pending_since` 进入 PENDING_REVIEW 的时刻。

### 2.6 `announcement_revision`（内容修订，append-only）

```sql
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
```

### 2.7 `announcement_event_stock`（公告—代码关联）

```sql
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
```

- `link_role` 生成：仅持仓=`HOLDING`；仅手工=`WATCHLIST`；两者=`HOLDING_AND_WATCHLIST`。
- 误关联由 quant 复核服务更新 `link_status`/`misassociated_*`；`REOPEN_REVIEW` **仅对当前有效范围内被标 MISASSOCIATED 的 link** 恢复 ACTIVE 并清 misassociated_*（out-of-scope 旧 link 保留原状态；历史在 `announcement_review_action.state_after_json`）。

### 2.8 `announcement_review_action`（复核动作，append-only）

```sql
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
```

- `seq` 是 `AUTO_INCREMENT` 主键以外唯一键（同 B1 `alert_disposition`，用于排序/tie-break）；`action_id` 形如 `ANR-<timestamp>-<rand4>`。

### 2.9 `alert_rule` v1.0 B2 种子（6 条，`INSERT IGNORE`）

```sql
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
```

- 与 `file/phase41_realtime_alert.sql` 的 12 条 B1 规则并存于同一表，`family=MARKET_QUOTE` 区分；B1 由 C1 过滤后行为不变。`params_json` 与 `MarketRuleCatalog` 常量须逐字段一致（`MarketRuleCatalogLoader` 启动校验）。
- `window_json` 为 NULL（B2 不使用窗口运算；桶由 `dedupe_window_minutes` 与 `quoteTime` 推导，见 §5.7）。

### 2.10 RBAC 迁移 `file/phase42_market_watch_announcement_rbac.sql`（hakira_auth，手工执行）

```sql
USE hakira_auth;

INSERT INTO sys_permission (perm_code, perm_name, perm_type, parent_code, sort, status) VALUES
 ('WATCHLIST_MANAGE',    '持仓/关注列表与阈值维护', 'BUTTON', NULL, 13, 1),
 ('ANNOUNCEMENT_REVIEW', '官方公告事件复核',         'BUTTON', NULL, 14, 1)
ON DUPLICATE KEY UPDATE perm_name=VALUES(perm_name), perm_type=VALUES(perm_type), status=1;

-- ADMIN：两个新权限
INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r JOIN sys_permission p
  ON p.perm_code IN ('WATCHLIST_MANAGE','ANNOUNCEMENT_REVIEW')
WHERE r.role_code = 'ADMIN';

-- AUDITOR：两个新权限
INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r JOIN sys_permission p
  ON p.perm_code IN ('WATCHLIST_MANAGE','ANNOUNCEMENT_REVIEW')
WHERE r.role_code = 'AUDITOR';

-- TRADER：不授予（只读，ALERT_VIEW 在 phase41 已授予）
```

- 读 `/quant/market/**` 复用 `ALERT_VIEW`；market 告警处置复用 B1 四权限（`ALERT_VIEW`/`ALERT_DISPOSE`/`ALERT_CLOSE_REVIEW`/`RISK_OVERRIDE`）；规则种子无权限行。
- 执行：`docker exec -i hakira_ledger_mysql mysql -uroot -proot < file/phase42_market_watch_announcement_rbac.sql`；执行后需重新登录刷新角色权限（与 phase41 同口径）。

### 2.11 迁移执行、幂等与回退

- `scripts/db-init.sh` 在 phase41 之后追加 `run_sql file/phase42_market_watch_announcement.sql`；dev 连续执行两次确认幂等（表存在、6 条规则、旧表行数/checksum 不变）。
- 迁移前建议备份（同现有 db-init 习惯）；回退不自动 DROP；如需清理由用户确认并备份后手工处理；不动旧表。
- `docs/conventions/目录约定.md` 的 SQL 登记由 Lead 在实现/登记阶段补（本轮不改）。

---

## 三、采集器详细设计（data-collector，现有 `collector` 容器内）

### 3.1 模块与线程模型

| 模块 | 职责 |
|---|---|
| `watch/scope.py` | 只读查询：有效范围、持仓、手工关注/阈值、账户组合（`effective_codes`、`load_holdings`、`load_watch_item` 等）；只读连接，不写业务表 |
| `watch/session.py` | `calendar_state(conn, at)` / `session_phase(conn, at)`；Asia/Shanghai 交易时段判定（§3.2） |
| `watch/envelope.py` | 十进制规范化、`quote_event_id`/`announcement_event_id`、构造信封 `data`、`canonical_json`（sort_keys、紧凑） |
| `watch/quote_adapter.py` | 东财 push2 单标的请求、字段映射、错误分类、stale 计算（§3.3–3.4） |
| `watch/announcement_adapter.py` | CNINFO orgId 映射缓存、公告查询/分页、字段映射、官方 URL、contentHash、关键词归类（§3.5–3.6） |
| `watch/state.py` | `market_data_source_state` 轮次记录（attempt/success/failure/degraded/cursor） |
| `watch/publish.py` | `KafkaPublisher`（kafka-python；acks=all；发送失败重试/抛错） |
| `watch/loops.py` | `WatchConfig`、`WatchContext`、`quote_loop`、`announcement_loop`、`start_watch_threads` |
| `daily_scheduler.py`（改） | 进程启动后若 `WATCH_ENABLED=1` 调用 `start_watch_threads()`（daemon）；原 17:35 采集调度不变 |
| `data-collector/tests/test_watch_*.py` | 纯函数/夹具单测（unittest；不联网） |

**线程与进程**：

- `daily_scheduler.main()` 中的 `main-loop` 仍是唯一的前台调度循环；`start_watch_threads()` 创建两个 daemon 线程（`watch-quote`、`watch-announce`），各自独立异常捕获（单轮异常只记日志+状态，不杀线程），`WATCH_ENABLED=0` 时不启动/不 import kafka。
- 每类来源同一时刻只跑一个轮次（单轮）；报价轮内按 `WATCH_QUOTE_CONCURRENCY` 分片并发（默认 8，线程池）；公告仍顺序执行。
- `COLLECT_ON_START` 仅控制原有日终采集补采，不影响 watch 开关；`WATCH_ENABLED` 默认 `1`（POC），可在 compose 中关闭。
- DB 连接：复用 `market_collector.db` 的 pymysql 连接配置（`MARKET_DB_HOST/PORT/NAME/USER/PASSWORD`）；每次轮次/需要时开短连接，只读查询 + 状态 upsert；连接失败 → 本轮失败（不写半截）。
- Kafka 连接：线程内懒初始化 `KafkaPublisher`；连接/发送失败后下次轮次重建，不缓存坏连接。
- 线程退出：进程收到终止信号即退出（daemon），不做未完成轮次的强制落盘；未发送成功的轮次下一轮重试（新 `fetchedAt` → 新 eventId，业务层幂等）。

### 3.2 交易日历与会话阶段

```text
calendar_state(conn, at):
  maxd = SELECT MAX(trade_date) FROM market_calendar  (无行 → UNKNOWN + calendarCovered=false)
  if at.date() > maxd           → UNKNOWN, calendarCovered=false     # 日历未覆盖今天（不猜交易日）
  row = SELECT is_open FROM market_calendar WHERE trade_date = at.date()
  if row 不存在 或 row.is_open = 0 → NON_TRADING_DAY                  # 该日历只存开市行（实测）
  t = at.timetz（Asia/Shanghai）
  t < 09:30                      → PRE_OPEN
  09:30 ≤ t < 11:30              → OPEN
  11:30 ≤ t < 13:00              → BREAK
  13:00 ≤ t < 15:00              → OPEN
  t ≥ 15:00                      → AFTER_CLOSE
```

- 所有时间用 Asia/Shanghai（`zoneinfo.ZoneInfo("Asia/Shanghai")`；容器 `TZ=CST-8` 也固定 +08）；不依赖进程本地时区。
- 日历缺少 `today` 但 `today ≤ maxd` → 视为非交易日（`market_calendar` 只存开市日，实测无周末行）；`today > maxd` → `UNKNOWN`（`calendarCovered=false`），**不轮询**，API `summary` 提示，healthcheck 给 WARN（不 FAIL，避免误报）。
- `quote_loop`：`session_phase(fetchedAt) == OPEN` 才进入轮询（`OPEN` 以外不请求）。`announcement_loop`：`at.time()` 在 `[WATCH_ANNOUNCEMENT_WINDOW_START, WATCH_ANNOUNCEMENT_WINDOW_END]`（默认 07:00–23:30）内轮询；v1 **仅在交易日查询**（`NON_TRADING_DAY` 跳过；周末补查为可选、不在 v1）。`UNKNOWN`（日历未覆盖）时跳过，不判轮次失败：state 记 `last_error_code=CALENDAR_UNKNOWN`（便于排查），保留上次 `last_success`/`last_ok_meta`，不增加 `consecutive_failures`。

### 3.3 行情适配器（东方财富 push2，`EASTMONEY_PUSH2`）

**请求**：

```text
GET https://push2.eastmoney.com/api/qt/stock/get
  ?secid={1|0}.{code}&fltt=2&invt=2
  &fields=f43,f44,f45,f46,f47,f48,f50,f51,f52,f57,f58,f60,f86,f169,f170,f168,f124
Headers: User-Agent: hakira-cloud-project/PHASE3-04-POC (internal); Accept: application/json
timeout = WATCH_HTTP_TIMEOUT_SECONDS（默认 10s）；单次请求；不做并发/自建代理/重试轰炸
```

- `secid`：`market_instrument.market == SSE → 1`；`SZSE → 0`；其他/缺失 → `MARKET_UNSUPPORTED`（不猜）。**不能**沿用 AkShare `stock_bid_ask_em` 的“6 开头=1”判断（会错判 5 开头的 SSE ETF）。
- 单标的接口（不是全市场列表）；只对有效范围代码请求。
- 并发与请求间隔：`WATCH_QUOTE_CONCURRENCY`（默认 8，范围 1–32）个 worker 分片并发；同一 worker 的相邻代码之间 `WATCH_QUOTE_REQUEST_INTERVAL_MS`（默认 500ms）。并发模式下 `WATCH_QUOTE_POLL_SECONDS` 按轮次 start-to-start 预算（扣本轮耗时）；失败退避仍完整等待。

**响应与错误分类**：

| 情况 | 处理 | error_code |
|---|---|---|
| HTTP 429 | 本轮该代码失败；整轮失败计数；后续退避 | `RATE_LIMITED` |
| 其他非 200 | 失败 | `HTTP_<status>` |
| 超时/连接错误 | 失败 | `HTTP_TIMEOUT` / `HTTP_ERROR` |
| 非 JSON / 不是对象 | 失败 | `PARSE_ERROR` |
| JSON `rc != 0`、`data` 空/缺 | 失败（**空响应多与限流相关，按 `RATE_LIMITED` 计并退避**） | `NO_DATA` / `RATE_LIMITED` |
| `data.f57 != code` | 视为异常响应，不发布 | `CODE_MISMATCH` |
| `f86` 缺失/≤0 | 不发布（缺来源时间） | `QUOTE_TIME_MISSING` |
| `quoteTime > fetchedAt + 60s` | 不发布（不让 B0 未来时间 DLQ） | `QUOTE_TIME_FUTURE` |
| `f43` 为 `"-"`/空/NaN | **仍可发布**（`price=null`，quoteTime 有）；规则不评估（skip） | —（meta: `noPriceCodes++`） |
| 其他字段空/`"-"` | 对应字段 null（不转 0） | — |

**字段映射**（`fltt=2`；数字用 `Decimal(str(v))`，规范化见 §3.4）：

| 响应字段 | 快照 `data` | 规则/说明 |
|---|---|---|
| `f57` | 校验 `code`（必须相等） | 用 `market_instrument.name` 展示名 |
| `f43` | `price` | 源无有效价 → null |
| `f60` | `prevClose` | null 允许 |
| `f170` | `changePct` | 百分数值（0.83 = 0.83%）；null 允许；**不用 price/prevClose 反推** |
| `f44` / `f45` | `high` / `low` | null 允许 |
| `f47` | `volume` | 单位：手（`volumeUnit=LOT`，不换算） |
| `f48` | `amount` | 元 |
| `f51` / `f52` | `limitUp` / `limitDown` | null 允许；规则据此判断涨跌停 |
| `f86` | `quoteTime` | epoch **秒**（实测）；实现按量级容错：>10^12 视为毫秒；转 Asia/Shanghai |
| （采后时刻） | `fetchedAt` | `datetime.now(Asia/Shanghai)`，在响应解析后取 |
| — | `halted` | v1 恒 `null`（无已证实停牌字段，不猜；f292 不使用） |
| — | `tradeDate` | `quoteTime.date().isoformat()` |
| — | `stale` / `staleReason` | 下文 `compute_stale` |
| — | `isPoc` | 恒 `true` |
| — | `source` | 恒 `EASTMONEY_PUSH2` |

**`stale` 计算（采集时，`compute_stale`）**：

```text
phase = session_phase(fetchedAt)                   # 取本轮开始时的 phase（一次）
if phase != "OPEN":            stale=False, staleReason=None   # 正常不会在非 OPEN 采集
elif quoteTime.date() != fetchedAt.date(): stale=True, staleReason="PREV_TRADING_DAY"
elif (fetchedAt - quoteTime).total_seconds() > WATCH_QUOTE_STALE_AFTER_SECONDS:
                               stale=True, staleReason="QUOTE_TIME_OLD"
else:                          stale=False, staleReason=None
```

- `quote_age_ms_at_fetch = int((fetchedAt - quoteTime).total_seconds() * 1000)`（可为负的微小钟差；负值仍记录；`quoteTime` 超前 >60s 已拒绝）。
- `stale` 是采集时判定并随事件传递；**Flink 规则评估只信这个 flag**（重放按原 flag 复算，不按重放时刻重判）；API 展示的 `freshness/stale` 由服务端按 `ref`（now 或 asOf）实时重算（§7.4），两者字段名区分（`snapshot.staleAtFetch`）。

**`watch/quote_adapter.py` 输出**：`QuoteRaw`（全部字段）或抛 `QuoteFetchError(code, msg)`；不做 DB 写。单测用固定 JSON 夹具（含 2026-12-27 实测响应样例，不联网）。

### 3.4 行情事件与确定性 eventId

- `data` 为 §3.3 字段（价格/金额/涨跌幅为规范化十进制**字符串**；`volume` 整数；`halted` null；`stale/staleReason`；`isPoc`；`source`；`tradeDate`；`quoteTime`/`fetchedAt` 为带 `+08:00` 的 ISO-8601 毫秒精度字符串）。
- 十进制规范化 `canon_dec(d)`：`format(d.normalize(), "f")`（无指数、去尾零；`0` → `"0"`）；`None` → null；`NaN`/空/`"-"` → null。
- **eventId**：`"MQ-" + sha256(canonical_json(data))[0:24]`（lower hex）。`canonical_json = json.dumps(obj, sort_keys=True, separators=(",", ":"), ensure_ascii=False)`。**同一 eventId ⇔ 同一 data 载荷**（含 `fetchedAt`、`stale`）。
  - 同一轮发送失败重试：payload 对象不变 → 同 eventId → 幂等；
  - 下一轮重新采集（`fetchedAt` 变）→ **新 eventId**（即使价格/quoteTime 未变）→ 新 canonical/快照；这是「新的一次采集观测」，不是业务重复；告警由 occurrence 桶幂等（§5.7）吸收、API 按 `visible_at`/`quote_time` 取最新；
  - **不得**让同一 eventId 携带不同载荷（B0 `raw_payload_hash` 会 EVENT_ID_CONFLICT）。
- 信封：

```json
{
  "eventId": "MQ-9f3a1c2b7d4e5f60a1b2c3d4",
  "type": "MARKET.QUOTE_SNAPSHOT",
  "source": "market-collector",
  "subject": "600000",
  "occurredAt": "2026-12-25T14:58:00.000+08:00",
  "publishedAt": "2026-12-25T14:58:02.120+08:00",
  "schemaVersion": "1.0",
  "correlationId": "MQ-9f3a1c2b7d4e5f60a1b2c3d4",
  "data": {
    "code": "600000", "market": "SSE", "price": "10.9", "prevClose": "10.81", "changePct": "0.83",
    "volume": 401138, "volumeUnit": "LOT", "amount": "438503617.0", "high": "11", "low": "10.81",
    "limitUp": "11.89", "limitDown": "9.73", "halted": null,
    "quoteTime": "2026-12-25T14:58:00.000+08:00", "fetchedAt": "2026-12-25T14:58:02.020+08:00",
    "tradeDate": "2026-12-25", "stale": false, "staleReason": null, "isPoc": true, "source": "EASTMONEY_PUSH2"
  }
}
```

- Kafka key=`code`；topic `market-quote`；UTF-8 JSON。`occurredAt` 必须是 `quoteTime`（B0 用它做 `occurred_at` 与未来时间校验）；信封 `publishedAt` 是采集器写出时刻。

### 3.5 公告适配器（巨潮 CNINFO，`CNINFO`）

**前置映射**：

- `GET http://www.cninfo.com.cn/new/data/szse_stock.json` → `stockList[{code, orgId, category, zwjc, ...}]`（实测 6276 条；600000 → orgId `gssh0600000`）；进程内缓存；启动后首次需要时获取，成功一天刷新一次；失败时用旧缓存（如有），无缓存 → 本轮失败 `ORG_MAP_UNAVAILABLE`。
- 只处理 `market_instrument.asset_type == STOCK` 且 `market in (SSE, SZSE)` 且该 code 在 orgId 映射中的代码；不在映射/非股票 → **不查询**，在状态 `last_ok_meta_json.uncoveredCodes` 列出（如 510300 及 7 个 ETF）。`market_instrument` 里北交所/其他市场 v1 不覆盖。
- 有效范围 = 持仓（qty>0）∪ 手工关注；取其中被公告覆盖的股票代码 = 本轮查询集合。若集合为空 → 本轮为非失败空轮（`noCoveredCodes=true`）。

**查询**（每代码一次；逐页）：

```text
POST http://www.cninfo.com.cn/new/hisAnnouncement/query
Content-Type: application/x-www-form-urlencoded; charset=UTF-8
User-Agent: hakira-cloud-project/PHASE3-04-POC (internal); Referer: http://www.cninfo.com.cn/

pageNum=<1..pageCap>, pageSize=30, column=szse, tabName=fulltext, plate=,
stock=<code>,<orgId>, searchkey=, secid=, category=, trade=,
seDate=<start>~<end>（yyyy-MM-dd~yyyy-MM-dd）, sortName=, sortType=, isHLtitle=true
```

- 查询窗口：`end = today`；`start = max(today − lookbackDays, last_success_date − 1 day)`，`lookbackDays=WATCH_ANNOUNCEMENT_LOOKBACK_DAYS`（默认 7）；`last_success_date` 取 `market_data_source_state.last_success_at` 的上海日期（首次启动回溯 7 天）；窗口重叠 1 天防跨日漏。
- 分页：先 `pageNum=1` 读 `totalAnnouncement`；`ceil(total/30)` 超过 `WATCH_ANNOUNCEMENT_PAGE_CAP`（默认 5）→ 只取前 cap 页并记 `truncated=true`（本轮计失败，**不静默**）；下一轮用重叠窗口重试，仍截断则继续暴露。
- 只接受 `secCode == 查询代码` 的条目（不一致计 `skippedMismatch`，不发布）；同一响应内按 `announcementId` 去重。
- 请求间隔 `WATCH_ANNOUNCEMENT_REQUEST_INTERVAL_MS`（默认 1000ms）；轮间隔 `WATCH_ANNOUNCEMENT_POLL_SECONDS`（默认 600s）；单代码失败继续其余代码，整轮记 `PARTIAL_FAILURE`。

**响应字段映射**（实测样例见总体设计 §2.4）：

| 响应 | `data` | 说明 |
|---|---|---|
| `announcementId` | `announcementId` | 官方 id，必填 |
| `secCode` | `code`（`codes=[code]`） | 只取 6 位代码；必须 = 查询代码 |
| `announcementTitle` | `title` | trim，≤500 |
| `announcementTime` (ms) | `publishedAt` | `datetime.fromtimestamp(ms/1000, Asia/Shanghai)`；**实测为上海 00:00（日期精度）**；`publishedAtPrecision="DATE"`；缺失 → 跳过该条 |
| `adjunctUrl` | `pdfUrl` | 若绝对 URL 用原值；否则 `http://static.cninfo.com.cn/` + lstrip("/")；host 白名单 `static.cninfo.com.cn`；缺失 → null |
| `orgId`、`secCode`、`announcementId`、ms | `url` | 官方详情：`http://www.cninfo.com.cn/new/disclosure/detail?stockCode=<secCode>&announcementId=<id>&orgId=<orgId>&announcementTime=<ms>`；host 白名单 `www.cninfo.com.cn` |
| `announcementTypeName` / `announcementType` | `category`、`categoryMethod` | 名称非空 → 截断 ≤64、`SOURCE`；为空 → 关键词归类 code（§下）`KEYWORD_V1`，`categoryRuleVersion=1.0`；都不中 → null |
| `announcementContent` 非空时 | `excerpt` | 去标签/压空白，≤1000；实测为空 → null；不抓 PDF |
| — | `contentHash` | 见 §3.6 |
| — | `fetchedAt` | 响应解析后当前时刻 |
| — | `isPoc` | true |

**关键词归类（只按官方标题，非影响判断）**：`PERFORMANCE`（业绩/预告/快报）、`PERIODIC_REPORT`（年度报告/半年度报告/季度报告/年报/半年报/季报）、`REGULATORY`（问询/监管/处罚/立案/警示）、`TRADING_HALT`（停牌/复牌）、`DIVIDEND`（分红/权益分派/派息）、`CONTRACT`（重大合同/中标）、`M_A`（收购/重组/重大资产）、`SHAREHOLDER_CHANGE`（减持/增持）、其他 → null（不硬填 `OTHER`）。命中即停（按上表顺序）。`categoryMethod`/`categoryRuleVersion` 随数据返回，FE 展示为“系统按标题归类（非影响判断）”。

**错误分类**：`HTTP_429`→`RATE_LIMITED`；非 200；超时/连接；非 JSON；`ORG_MAP_UNAVAILABLE`；`PARTIAL_FAILURE`；`TRUNCATED`；`PARSE_ERROR`（响应缺少 announcements 数组）。缺 `announcementId/title/announcementTime` 的条目跳过并计 `skippedInvalid`（计入 meta，不阻断该代码其它条目；若该代码所有条目均非法，则记 `PARSE_ERROR`）。

### 3.6 公告事件、eventId 与 contentHash

- `contentHash = sha256("CNINFO|" + announcementId + "|" + title + "|" + publishedAt("yyyy-MM-dd HH:mm:ss") + "|" + (pdfUrl or "")).hexdigest()`（**不含 code、fetchedAt**；标题/日期/PDF 稳定时同一公告不同查询代码得到同一 hash）。
- `data`：`announcementId, source:"CNINFO", code, codes:[code], title, url, pdfUrl, publishedAt, publishedAtPrecision:"DATE", fetchedAt, contentHash, excerpt, category, categoryMethod, categoryRuleVersion, isPoc:true`。
- **eventId**：`"ANN-" + sha256(canonical_json(data))[0:24]`（同 §3.4 的 canonical_json；**含 code 与 fetchedAt**）。同一公告同一代码同一采集 → 同 id；重新采集（新 fetchedAt）→ 新 id，但 `contentHash` 不变 → Flink `announcement_event`/revision 幂等（只增 `latest_event_id`/不新增 revision、不新增待复核）。
- 信封：`type=ANNOUNCEMENT.PUBLISHED`、`source=market-collector`、`subject="CNINFO:"+announcementId`、`occurredAt=publishedAt`（官方日期，上海 00:00）、`publishedAt`=采集器写出时刻、`schemaVersion=1.0`、`correlationId=eventId`；Kafka key=`announcementId`。
- **重复发布抑制（v1.1：按 code 维度）**：collector 在 `market_data_source_state.cursor_json.published` 保存已发布键 **`announcementId|code|contentHash`**（不是全局 `announcementId|contentHash`；按插入序，上限 5000；轮成功/发布后落库）→ 同 code 同内容不再发。**新加入关注/持仓的 code 不在该集合内 → 若公告仍落在本轮查询窗口（`last_success_date−1天` / lookback 7 天）会被重新查询并发布 → Flink 为其建新 link 并回 PENDING_REVIEW**；窗口之前的公告不回溯（§4.7）。状态丢失时重复发布仍安全（Flink 按 contentHash/code 幂等；新 code link 幂等为同一 pending 状态）。若同一 announcementId 的 contentHash 变了 → 新键 → 发布（Flink revision+1）。
- **不发布**：缺 `announcementId/title/announcementTime`、`secCode != code`、`publishedAt > fetchedAt+60s`（`ANNOUNCEMENT_TIME_FUTURE`，计失败/跳过条）；`url` 构造后 host 非白名单 → 不发布（错误 `URL_INVALID`）；绝不用 `fetchedAt` 当 `publishedAt`。
- 行样例（节选）：`{"eventId":"ANN-7a1f...","type":"ANNOUNCEMENT.PUBLISHED","source":"market-collector","subject":"CNINFO:1224905574","occurredAt":"2025-12-30T00:00:00.000+08:00","schemaVersion":"1.0","data":{"announcementId":"1224905574","source":"CNINFO","code":"600000","codes":["600000"],"title":"…","url":"http://www.cninfo.com.cn/new/disclosure/detail?stockCode=600000&announcementId=1224905574&orgId=gssh0600000&announcementTime=1767024000000","pdfUrl":"http://static.cninfo.com.cn/finalpage/2025-12-30/1224905574.PDF","publishedAt":"2025-12-30T00:00:00.000+08:00","publishedAtPrecision":"DATE","fetchedAt":"…","contentHash":"…","excerpt":null,"category":"REGULATORY","categoryMethod":"KEYWORD_V1","categoryRuleVersion":"1.0","isPoc":true}}`

### 3.7 `market_data_source_state` 更新与失败重试

**每轮结束的统一算法**（每类来源单线程，无并发）：

```text
prev = SELECT * FROM market_data_source_state WHERE source_key=? AND scope_key='WATCH'
attempt = now(CST)
if 本轮全部代码成功（无 HTTP/解析/发送/截断错误）:
    last_attempt_at=attempt, last_success_at=attempt, consecutive_failures=0,
    degraded=0, degraded_since=NULL, last_error_code=NULL, last_error_msg=NULL,
    last_ok_meta_json=meta, cursor_json=cursor
else:
    n = (prev ? prev.consecutive_failures : 0) + 1
    last_attempt_at=attempt, consecutive_failures=n,
    last_error_code=<first error code>, last_error_msg=<截断 500>,
    if n >= 3 and (prev 为空或 prev.degraded=0): degraded=1, degraded_since=attempt
    if prev.degraded=1: 保留 degraded_since
    last_success_at 保留 prev.last_success_at；last_ok_meta_json 保留 prev（不清空）
UPSERT (source_key, scope_key) — INSERT ... ON DUPLICATE KEY UPDATE 全部列
```

- 退避：失败轮后，`quote_loop` 下一轮至少等 `min(base * 2^(n-1), 300)s`（base=轮间隔）；`announcement_loop` 同理，上限 `WATCH_MAX_BACKOFF_SECONDS`（默认 1800s）：`min(600 * 2^(n-1), 1800)s`。退避时**跳过请求、仅等待**（不放宽限速、不快速重试）；`last_attempt_at` 只在真正尝试时更新。
- 恢复：一次全成功即清零 `consecutive_failures/degraded/degraded_since/last_error_*`，`last_success_at=now`。
- 错误码集合（落 `last_error_code`）：行情 `HTTP_TIMEOUT`/`HTTP_<status>`/`HTTP_ERROR`/`RATE_LIMITED`/`PARSE_ERROR`/`NO_DATA`/`CODE_MISMATCH`/`QUOTE_TIME_MISSING`/`QUOTE_TIME_FUTURE`/`MARKET_UNSUPPORTED`/`KAFKA_SEND_FAILED`/`CALENDAR_UNKNOWN`；公告 `HTTP_TIMEOUT`/`HTTP_<status>`/`HTTP_ERROR`/`RATE_LIMITED`/`PARSE_ERROR`/`NO_DATA`/`ORG_MAP_UNAVAILABLE`/`PARTIAL_FAILURE`/`TRUNCATED`/`ANNOUNCEMENT_TIME_FUTURE`/`URL_INVALID`/`KAFKA_SEND_FAILED`/`CALENDAR_UNKNOWN`。
- `last_ok_meta_json` 示例（行情）：`{"codesRequested":8,"codesOk":8,"codesFailed":0,"noPriceCodes":0,"staleQuotes":0,"published":8,"roundMs":4210}`；公告：`{"codesRequested":1,"codesOk":1,"codesFailed":0,"announcementsFetched":3,"announcementsPublished":0,"announcementsSkipped":3,"uncoveredCodes":["510300","159915",...],"truncated":false,"noCoveredCodes":false}`。
- 状态写入用 upsert；写状态失败 → 只记日志（不影响已发布的 Kafka 事件），下一轮重试（不会产生重复业务影响：同 fetchedAt 采集的新事件有业务幂等）。

### 3.8 Kafka 发布（`watch/publish.py`）

- `KafkaProducer(bootstrap_servers=[KAFKA_BOOTSTRAP_SERVERS], acks="all", retries=3, linger_ms=50, request_timeout_ms=10000, max_block_ms=10000)`；value 为 UTF-8 JSON（`ensure_ascii=False`、紧凑）；key 为 code/announcementId。
- 每条 `send(...).get(timeout=10)` 同步等待；异常：同一 payload 重试最多 3 次（退避 0.5s/1s/2s）；仍失败 → 本轮该代码失败、`last_error_code=KAFKA_SEND_FAILED`、下一轮重取（新 fetchedAt → 新 eventId）。同一轮重试复用同一 payload 对象（同 eventId）。
- 不启用 Kafka 事务；幂等由下游数据库唯一键 + 业务键（桶/contentHash）保证。
- 发布前不写任何 MySQL 业务表（快照/公告由 Flink 落）；仅写 `market_data_source_state`。

### 3.9 配置（collector / quant 共用常量）

| 环境变量 | 默认 | 用于 |
|---|---|---|
| `KAFKA_BOOTSTRAP_SERVERS` | `kafka:9092`（compose） | collector producer |
| `WATCH_ENABLED` | `1` | collector 启停 watch 线程 |
| `WATCH_QUOTE_ENABLED` / `WATCH_ANNOUNCEMENT_ENABLED` | `1` / `1` | 分来源启停 |
| `WATCH_QUOTE_POLL_SECONDS` | `60` | 行情轮询周期（仅 OPEN） |
| `WATCH_QUOTE_REQUEST_INTERVAL_MS` | `500` | 行情轮内请求间隔 |
| `WATCH_QUOTE_CONCURRENCY` | `8` | 行情并发 worker 数（1–32；每 worker 分片） |
| `MARKET_QUOTE_STALE_AFTER_SECONDS` | `300` | 采集 stale 判定（collector）与 API `freshness`（quant，application.yml 同名配置 `market.quote-stale-after-seconds`）须一致 |
| `WATCH_ANNOUNCEMENT_POLL_SECONDS` | `600` | 公告轮询周期 |
| `WATCH_ANNOUNCEMENT_REQUEST_INTERVAL_MS` | `1000` | 公告轮内请求间隔 |
| `WATCH_ANNOUNCEMENT_WINDOW_START` / `WATCH_ANNOUNCEMENT_WINDOW_END` | `07:00` / `23:30` | 公告查询窗口 |
| `WATCH_ANNOUNCEMENT_LOOKBACK_DAYS` | `7` | 首次/失败回看天数（seDate 起始） |
| `WATCH_ANNOUNCEMENT_PAGE_CAP` | `5` | 单代码单轮最多页数（超出记 truncated） |
| `WATCH_MAX_BACKOFF_SECONDS` | `1800` | 失败退避上限 |
| `WATCH_HTTP_TIMEOUT_SECONDS` | `10` | 单请求超时 |
| `MARKET_DB_HOST/PORT/NAME/USER/PASSWORD` | 现有 collector 值 | 只读查询 & 状态写（既有） |

### 3.10 collector 单测（不联网）

| 测试类 | 覆盖 |
|---|---|
| `test_watch_envelope.py` | `canon_dec`（去尾零/无指数/`0`/None/NaN）；`canonical_json` 稳定；`quote_event_id` 同 data 同 id、改 fetchedAt/price/stale 变 id；`announcement_event_id` 同 data 同 id、code/fetchedAt 变 id；`content_hash` 对 code/fetchedAt 不敏感、对 title/publishedAt/pdfUrl 敏感 |
| `test_watch_session.py` | 日历只存开市日：周末行缺失→NON_TRADING_DAY（≤max）；`today > max`→UNKNOWN；09:29:59/09:30/11:30/13:00/15:00 边界；`PRE_OPEN/BREAK/AFTER_CLOSE`；时区固定 +08 |
| `test_watch_quote_adapter.py`（夹具：实测 push2 JSON，去敏） | f43/f60/f51/f52/f86/f170 等映射；`fltt=2`；secid：SSE→1、SZSE→0（ETF 510300 走 1）；`f86` 秒→+08 datetime；ms 容错；`"-"`/NaN→null；`rc!=0`/data 空→错误；CODE_MISMATCH；QUOTE_TIME_MISSING；QUOTE_TIME_FUTURE；price 为 null 仍可发布；`halted=None`；`stale`：OPEN 下 299s→false/301s→true、前一日→PREV_TRADING_DAY、非 OPEN→false |
| `test_watch_announcement_adapter.py`（夹具：实测 CNINFO 响应，去敏） | announcementId/secCode/title/announcementTime/publishedAt(DATE 00:00)/adjunctUrl→pdfUrl/detail URL；只接受 secCode==query；分页与 `truncated`；orgId 映射缺失/缓存；`announcementTypeName` 空→关键词归类（各 code 边界/不命中 null）；`contentHash` 稳定；同 code 同 hash 已发布不重发（游标键 `announcementId\|code\|contentHash`）；新 code/新加入关注窗口内仍可发布 → 新 link→PENDING_REVIEW；新 hash 重发；`publishedAt>fetchedAt+60s` 跳过；url host 白名单；重复轮询无重复发布（cursor published 集合） |
| `test_watch_scope.py` | 有效范围=持仓(qty>0)∪手工(enabled=1)；qty=0 不在；enabled=0 不在；重复 code 去重；持仓+手工=HOLDING_AND_WATCHLIST；portfolio 只读查询 |
| `test_watch_state.py` | 轮成功清零；连续失败 1/2 不 degraded、3 次 degraded（degraded_since 保持首次）；成功恢复清 degraded；部分失败=失败；`cursor_json` 保留；last_ok_meta 在失败时保留 |
| `test_watch_publish.py`（fake producer） | 同 payload 重试同 eventId、失败计数/`KAFKA_SEND_FAILED`、成功游标写入、不写 DB 业务表 |

---

## 四、Flink 作业 `STREAM_MARKET_REVIEW` 详细设计

### 4.1 入口、参数与运行形态

| 项 | 值 |
|---|---|
| `job_code` | `STREAM_MARKET_REVIEW` |
| Flink 作业名（REST） | `b2-stream-market-review` |
| 主类 | `com.hakira.ledger.flink.market.job.MarketReviewJob` |
| 输入 | Kafka `market-quote` + `announcement-events`（`KafkaSource<RawKafkaRecord>`，复用 B0 `KafkaRecordDeserialization`）；**不订阅 trade/audit** |
| 并行度 | 1（单写者；无 keyed window 状态） |
| LIVE group / logical_run_key | `flink-b2-market-review-live` / `STREAM_MARKET_REVIEW:LIVE` |
| REPLAY group / logical_run_key | `flink-b2-market-review-replay`（不提交位点、不读 LIVE 位点）/ `STREAM_MARKET_REVIEW:REPLAY:<replayKey>` |
| 启动策略 | 默认 `--startPolicy latest`（fresh group `committedOffsets(OffsetResetStrategy.LATEST)`，不回填历史）；`earliest` 仅显式测试用并留痕；REPLAY 有界 offset |
| Checkpoint | interval 30s、EXACTLY_ONCE、timeout 120s、max-concurrent 1、unaligned 关、externalized RETAIN_ON_CANCELLATION、`CHECKPOINT_DIR=file:///flink/checkpoint`（B0 共享卷） |
| 重启 | fixed-delay 3 次 × 10s；耗尽 → 作业 FAILED → `market-reconcile-runs` 回写 |
| 终态写者 | 同 B0/B1：REPLAY 前台 attached，main 写 SUCCESS/FAILED/CANCELLED；LIVE `flink run -d` 只写 RUNNING，终态由 `market-reconcile-runs` 读 Flink REST/心跳回写；只改 RUNNING（(及超时 PENDING)）行 |
| 参数 | `--mode LIVE\|REPLAY`、`--replayKey`、`--startOffsets <json>`、`--endOffsets <json>`、`--startPolicy latest\|earliest`、`--triggeredBy`、`--parallelism 1`（同 B1 `RiskReviewOptions` 风格） |
| 环境变量 | `HAKIRA_DB_URL/USER/PASSWORD`（含 `useSSL=false&serverTimezone=Asia/Shanghai`）、`KAFKA_BOOTSTRAP_SERVERS`、`CHECKPOINT_DIR`、`TZ=Asia/Shanghai`（无新增） |

- 启动顺序（v1.1，与 B1 一致）：① **先** `RiskRunLedger.newRun(jobCode="STREAM_MARKET_REVIEW", …)` 建 attempt（PENDING），取得 ledger（失败时才有 `finishFailed` 可写）；② 再加载 `alert_rule WHERE enabled=1 AND family='MARKET_QUOTE'` → `MarketRuleCatalog.validateEnabledRules`（失败 → ledger `finishFailed("RULE_CATALOG_MISMATCH", …)` 并抛错；账本留 FAILED 行）；③ ledger → RUNNING；④ 构 env/拓扑；⑤ `env.execute()`；⑥ 终态按 runMode 写（同 B1）。
- `run_id` 形如 `SJR-YYYYMMDD-HHmmss-<4hex>`（复用 B1 ledger 生成）；`job_version=phase3-04-v1.0.0`（示例）。
- 心跳 ≤30s；`stale` 由读接口按 `RUNNING 且 heartbeat_at < now−120s` 计算（B0 `/quant/bigdata/stream/jobs` 按 job_code 可见，实现时确认其不硬编码 B1）。

### 4.2 拓扑与类职责

```text
KafkaSource(market-quote, announcement-events; group 见 §4.1; RawKafkaRecord)
   ▼
MarketIngestFunction (ProcessFunction<RawKafkaRecord, NormalizedEvent>)
   ├─ 复用 B0 EventEnvelopeNormalizer.normalize(raw, nowMs) → NormalizedEvent | DlqRecord
   ├─ 信封有效：type ∈ {MARKET.QUOTE_SNAPSHOT, ANNOUNCEMENT.PUBLISHED}，否则 Dlq(EVENT_TYPE_UNSUPPORTED)
   ├─ 写 canonical：CanonicalEventWriter（§4.4；ingest_run_id=B2 run；is_replay=runModeREPLAY）
   │    canonical duplicate 只计数（不 emit 两次）；EVENT_ID_CONFLICT → Dlq
   ├─ 信封无效：DlqEventWriter → stream_dlq_event；计数
   └─ 输出 NormalizedEvent（主输出）
        ├─ filter(type=MARKET.QUOTE_SNAPSHOT) → QuoteEvaluateFunction (ProcessFunction<NormalizedEvent, AlertHit>)
        │     ├─ 语义校验（失败 → DlqEventWriter + 计数）
        │     ├─ market_quote_snapshot upsert（幂等；PK event_id）
        │     ├─ stale/scope/持仓/阈值只读查询 → MarketRuleEvaluator（纯函数）→ List<AlertHit>
        │     ├─ 未评估/缺字段/查询失败 → alert_eval_skip（复用 B1 EvalSkipJdbcSink / 同 SQL helper）
        │     └─ 输出 AlertHit → AlertJdbcSink（B1 复用 + C3 注入 MarketRuleCatalog）
        │            └─ AlertSinkCore.process：realtime_alert / alert_occurrence / alert_disposition(system) / alert_event_outbox
        └─ filter(type=ANNOUNCEMENT.PUBLISHED) → AnnouncementLinkFunction (ProcessFunction<NormalizedEvent, Void>)
              └─ 语义校验 → announcement_event / announcement_revision / announcement_event_stock 事务 upsert（§4.7）

每个算子 open() 建立 JDBC 连接（复用 B1 RiskJdbc.connect / 断开重连策略）；parallelism=1 ⇒ 单写者，事务串行。
```

| 类（建议） | 职责 |
|---|---|
| `market/job/MarketReviewJob` | 入口/参数/账本/拓扑/终态/checkpoint 监听 |
| `market/job/MarketReviewOptions` | 参数解析/默认值/校验（mode、offsets、startPolicy、replayKey、triggeredBy） |
| `market/job/MarketRuleCatalogLoader` | `SELECT … FROM alert_rule WHERE enabled=1 AND family='MARKET_QUOTE'` 并映射 `AlertRuleSpec`（复用 B1 的 `AlertRuleSpec` 结构） |
| `market/rule/MarketRuleCatalog` | 6 条规则常量（§2.9 一一对应）；`get(ruleCode)`；`validateEnabledRules(rows)`（缺/多/字段不一致 → `RuleCatalogMismatchException`） |
| `market/function/MarketIngestFunction` | 规范化、eventId/canonical、DLQ、计数（§4.3–4.4） |
| `market/function/QuoteEvaluateFunction` | 快照落表、范围/持仓/阈值查询、规则评估、skip（§4.5） |
| `market/rule/MarketRuleEvaluator` | 纯函数：`evaluate(QuoteFacts, rules) -> List<AlertHit> + skips`（§5） |
| `market/rule/MarketBucketKey` | 上海自然日对齐的桶起止/occurrenceKey/window_start/window_end（§5.7） |
| `market/rule/PositionThresholdResolver` | 组合阈值候选解析/最早触发合并（§5.6） |
| `market/function/AnnouncementLinkFunction` | 公告校验、event/revision/link upsert、review 重置（§4.7） |
| `market/metrics/MarketMetrics` | B2 自有 metrics_json 键（§4.8）；告警计数复用 B1 `RiskMetrics` |
| `contract/CanonicalEventWriter`、`contract/DlqEventWriter` | 从 B0 sink 抽出的 JDBC 写入 helper（§4.4） |
| `market/model/*` | `QuoteData`、`QuoteSnapshotRow`、`PositionFact`、`ThresholdCandidate`、`AnnouncementData` 等（Serializable） |

### 4.3 解析、规范化与语义校验

- **信封**：复用 B0 `EventEnvelopeNormalizer`（含 `eventId/type/source/occurredAt/data/schemaVersion` 校验、未来时间 60s 闸门、`schemaVersion` 1.x、payload ≤1MiB、legacy 不适用 → 无 eventId 的 `market-quote`/`announcement-events` 记录 → `ENVELOPE_INVALID` DLQ）。`nowMs` 由调用时取（同 B1）。
- 之后按 `eventType`：未知 → `stream_dlq_event` reason `EVENT_TYPE_UNSUPPORTED`；不进入后续。
- **行情 data 校验**（`QuoteEvaluateFunction` 开头；失败 → DLQ（topic/partition/offset 必填）+ 计数）：
  - 必填：`code`（6 位数字字符串）、`market`（SSE/SZSE）、`quoteTime`（ISO，且与 `NormalizedEvent.occurredAt` 差 ≤1000ms）、`fetchedAt`（ISO）、`source`（=`EASTMONEY_PUSH2`）、`isPoc`（bool）、`stale`（bool）。缺失/非法 → `MARKET_QUOTE_FIELD_MISSING` / `MARKET_QUOTE_FIELD_INVALID`；`source` 非白名单 → `MARKET_SOURCE_UNSUPPORTED`；`quoteTime` 与 occurredAt 不一致 → `MARKET_QUOTE_TIME_MISMATCH`。
  - 可空：`price/prevClose/changePct/high/low/limitUp/limitDown`（十进制字符串或 null；非法字符串 → DLQ `MARKET_QUOTE_FIELD_INVALID`，不静默转 null）；`volume`（整数/null）、`amount`（十进制/null）、`halted`（bool/null）、`staleReason`（≤48 或 null）、`tradeDate`（应与 occurredAt 上海日期一致）。
  - `data.quoteTime` 解析后与 `occurredAt` 同源；落表 `quote_time` 用 `occurredAt`（B0 已按 Asia/Shanghai 存 datetime(3)）。
- **公告 data 校验**（`AnnouncementLinkFunction` 开头；失败 → DLQ）：
  - 必填：`announcementId`（非空 ≤64）、`source`（=`CNINFO`）、`title`（非空 ≤500）、`url`（http/https，host=`www.cninfo.com.cn`）、`publishedAt`（ISO，与 occurredAt 差 ≤1000ms）、`fetchedAt`、`contentHash`（64 hex）、`codes[]`（数组，1 个或多个 6 位代码；`code` 可兼作单值）。缺 → `ANNOUNCEMENT_FIELD_MISSING`；`source` 非 CNINFO → `ANNOUNCEMENT_SOURCE_UNSUPPORTED`；url/pdfUrl host 非法或协议非 http/https → `ANNOUNCEMENT_URL_INVALID`；时间不一致 → `ANNOUNCEMENT_TIME_MISMATCH`。
  - 可空：`pdfUrl`（host=`static.cninfo.com.cn` 或 `www.cninfo.com.cn`）、`excerpt`（≤1000）、`category`（≤64）、`categoryMethod`/`categoryRuleVersion`。
  - `published_at` 用 `data.publishedAt` 的 Asia/Shanghai 值（日期 00:00）；`data.publishedAtPrecision` 默认 `DATE`。
- DLQ 写入：`DlqEventWriter.write(conn, topic, partition, offset, eventId?, reasonCode, reasonDetail, payloadHash, rawPayload, ingestRunId)`，SQL 同 B0 `stream_dlq_event`（`INSERT … ON DUPLICATE KEY UPDATE last_seen_at=CURRENT_TIMESTAMP(3), ingest_run_id=VALUES(ingest_run_id), reason_detail=VALUES(reason_detail)`；只允许该幂等语义，不 `INSERT IGNORE` 吞其它错误）；对已存在于 `stream_dlq_event` 的同一 (topic,partition,offset,reason_code) 再次写 → 幂等更新（计 dlq 新增数用 affectedRows）。`reason_detail` 截 1000；`raw_payload` 有就填。

### 4.4 复用 B0 canonical / DLQ（`CanonicalEventWriter` / `DlqEventWriter`）

- 从 B0 `StreamEventJdbcSink` 抽出插入 `stream_event_record` 的 SQL + 重复 eventId 的 hash 比较逻辑为 `CanonicalEventWriter.write(conn, normalizedEvent, ingestRunId, isReplay)`，返回 `{inserted, duplicate, conflictDlq}`；B0 sink 改为调用该 writer（B0 行为/计数不变）。
- 语义（与 B0 §4.5 完全相同）：`INSERT`；若 `eventId` 已存在：读 `raw_payload_hash`：相同 → duplicate（不写、`duplicate_count++`）；不同 → 回滚该行并按 `EVENT_ID_CONFLICT` 写 DLQ（保留原行）。`(topic,partition_no,kafka_offset)` 唯一键冲突同 B0 口径。**只吸收 duplicate-key**（`SQLException` 错误码 1062 或 `ON DUPLICATE KEY UPDATE event_id=event_id` 影响行 0），其它 SQL 错误必须抛出。
- B2 写入字段：`event_id`、`event_type`、`source`、`schema_version`、`event_id_origin=ENVELOPE`、`topic`、`partition_no`、`kafka_offset`、`occurred_at`、`published_at`、`received_at`、`visible_at=now`、`trade_date`、`late_arrival=0`（B2 无 watermark/窗口）、`is_replay`、`subject`、`correlation_id`、`raw_payload_hash`、`raw_payload`、`data_json`、`ingest_run_id`=B2 run_id。
- `data_lineage` 不强制写（证据直接以 occurrence.eventId 关联）；如需可后续补 `ALERT ← EVENT`（不阻塞）。
- **canonical duplicate 不禁用评估**：`MarketIngestFunction` 对有效事件照常发往下游（即使 canonical 已存在）；业务表/告警由 `occurrence_key`、快照 PK、公告 contentHash 幂等裁决（避免「canonical 已写、告警未写」的半完成状态在重放时丢告警）。

### 4.5 行情处理（`QuoteEvaluateFunction`）

```text
1) validateQuote(ev) 失败 → DlqEventWriter + dlqCount++；return
2) INSERT market_quote_snapshot … ON DUPLICATE KEY UPDATE event_id=event_id
     affectedRows==1 → snapshotsStored++；==0 → snapshotDuplicates++（不 return，继续评估）
3) if data.stale == true → quotesStale++；return               # 过期快照不触发新告警
4) scope = SELECT (COUNT trade_position qty>0) holdingCount, (enabled watch item 存在) manualCount
     both 0 → quotesOutOfScope++；return
5) manual = market_watch_item WHERE code=? AND enabled=1（1 行或 null）
6) positions = trade_position WHERE code=? AND qty_total>0 ORDER BY account_id
7) 规则评估（纯函数，§5）：SECURITY 规则 + 每个 POSITION 账户的 POSITION 规则
     - 需要而未取的只读查询失败 → 对受影响规则写 alert_eval_skip(LOOKUP_FAILED) + metrics.evalSkips++
     - 字段缺失/非法：按 §5 规则写 skip（QUOTE_PRICE_MISSING / QUOTE_CHANGE_PCT_MISSING / QUOTE_LIMIT_UNKNOWN / POSITION_FIELDS_INVALID）
8) 每个 AlertHit → 交给下游 AlertJdbcSink（RiskMetrics.recordRuleHit 等由 sink 内做）
```

**快照 upsert SQL**（列顺序固定；`ON DUPLICATE KEY UPDATE event_id=event_id`；禁止 `INSERT IGNORE`）：

```sql
INSERT INTO market_quote_snapshot
 (event_id, code, trade_date, price, prev_close, change_pct, volume, amount, high, low, limit_up, limit_down, halted,
  quote_time, fetched_at, source, is_poc, stale, stale_reason, quote_age_ms_at_fetch, received_at, visible_at, is_replay, run_id)
 VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
 ON DUPLICATE KEY UPDATE event_id = event_id;
```

- 时间/值转换：`quote_time=ev.occurredAt`（Asia/Shanghai datetime(3)）；`fetched_at=parse(data.fetchedAt)`；`received_at=ev.receivedAt`；`visible_at=now`；`quote_age_ms_at_fetch=round((fetched_at−quote_time)*1000)`；`trade_date=ev.tradeDate`；`is_poc=1`；`is_replay=runMode==REPLAY`；`run_id=ledger.getRunId()`。
- 快照写入与后续规则评估同算子内先后执行，但**不在同一事务**：若规则评估时崩溃，重放会再次 upsert 快照（幂等）并重新评估（occurrence 幂等）。
- 有效范围查询失败（SQL 异常）：本事件不评估，对 6 条规则各写一条 `alert_eval_skip(event_id, reason=LOOKUP_FAILED)`，`evalSkips++`，日志 ERROR；不产生 hit；作业继续（连接断开型异常由 Flink 重启后重放）。

**只读查询（SQL 草案）**：

```sql
-- 范围判定
SELECT
  (SELECT COUNT(*) FROM trade_position WHERE code=? AND qty_total>0) AS holding_count,
  (SELECT COUNT(*) FROM market_watch_item WHERE code=? AND enabled=1) AS manual_count;
-- 手工关注（阈值）
SELECT code, enabled, alert_below_price, alert_above_price, change_pct_abs, note
  FROM market_watch_item WHERE code=? AND enabled=1;
-- 持仓（每账户）
SELECT account_id, qty_total, qty_available, cost_price
  FROM trade_position WHERE code=? AND qty_total>0 ORDER BY account_id;
```

**持仓阈值候选（每个账户，多次小查询；POC 量小）**：

```sql
SELECT p.portfolio_id,
       prl.default_stop_loss_pct, prl.default_take_profit_pct,
       pi.stop_loss_pct AS item_stop, pi.take_profit_pct AS item_take,
       (pi.code IS NOT NULL AND pi.enabled = 1) AS item_enabled
FROM portfolio p
LEFT JOIN portfolio_risk_limit prl ON prl.portfolio_id = p.portfolio_id
LEFT JOIN portfolio_item pi ON pi.portfolio_id = p.portfolio_id AND pi.code = ?
WHERE p.account_id = ? AND p.status = 'ACTIVE'
ORDER BY p.portfolio_id;
```

- 候选生成（纯函数 `PositionThresholdResolver`）：对每个组合：若 `item_enabled` 且对应 item 值非空 → 用 item 值（source=`ITEM`）；否则用该组合默认值（source=`DEFAULT`，非空时）；否则无候选。止损候选需 pct < 0、止盈候选需 pct > 0（不满足则忽略该候选）。合并：止损取**最大** pct（最接近 0→触发价最高、最早触发）；止盈取**最小**正 pct（最早触发）；`selectedPortfolioId` = 选中候选的组合；相同 pct 时取 `portfolio_id` 升序第一个（确定性）。`observed.threshold.candidates[]` 记录全部候选（含未选）与各自 source。
- `portfolio_item.enabled=0` 的 item 不生效（回落 default）；与既有 `PortfolioService` 若使用不同过滤口径 → 待确认（§16/§12.2），默认按本设计。

### 4.6 告警写入复用（`AlertJdbcSink` + `AlertSinkCore`）与 B1 小改

- B2 用 `new AlertJdbcSink(ledger, riskMetrics, MarketRuleCatalog::get)`（C3：新增带查找函数的构造；旧构造默认 `RiskRuleCatalog::get`，B1 不变；`RuleLookup extends Serializable`，仅用无捕获静态方法引用，测试见 §6.2 C3）。
- `AlertJdbcSink.invoke(hit)` → `AlertSinkCore.process(conn, hit, rule, ledger.getRunId())`：写 `alert_occurrence`（occKey 唯一，duplicate-key 吸收）、`realtime_alert` 新建/累计/重开、系统 `alert_disposition`（CREATED/REOPENED）、`alert_event_outbox`、更新 `has_live_occurrence`（仅成功插入的 LIVE occurrence）、suppression 优先逻辑等——全部 B1 既有语义，B2 不复制不修改（除 C3 查找注入）。
- `RiskMetrics` 复用（`recordInput` 不由 B2 混用，以免与 B2 自有计数重复）：B2 用 `RiskMetrics` 的 `recordRuleHit/recordOutput/recordCreated/recordReopened/recordAccumulated/recordDuplicate`；其 flush 写 `ruleHits`、`alertsCreated`、`alertsReopened`、`alertsAccumulated`、`output_count`、`duplicate_count`。B2 自己用 `MarketMetrics` 写其余 metrics_json 键（§4.8），并维护 `input_count/dlq_count`。
- **B2 规则的 `alert_rule` 行**必须在启动时通过 `MarketRuleCatalog` 校验（缺/多/字段不一致 → `RULE_CATALOG_MISMATCH` FAILED）；`AlertSinkCore` 读取 rule 的 `due_minutes/reopen_policy/dedupe_window_minutes/close_requires_second_review`（B2 seed：`close_requires_second_review=0`）。
- `hit.isReplay=runMode==REPLAY`；`hit.lateArrival=false`（B2 不计算水印）；`hit.eventId=quote eventId`；`hit.sourceEventIds=[eventId]`；`hit.detectedAt=now`；`hit.occurredAt=quoteTime`；`hit.publishedAt=信封 publishedAt`；`hit.receivedAt=ev.receivedAt`。

### 4.7 公告处理（`AnnouncementLinkFunction`）

**事务（`autoCommit=false`；`FOR UPDATE` 锁 `announcement_event` 行；异常回滚，只留完整状态）**：

```text
0) validateAnnouncement(ev) 失败 → DLQ；return
1) announcement_key = "ANN-" + sha256(source + "|" + announcementId)[0:20]
   content_hash = data.contentHash（校验 64 hex）
2) SELECT * FROM announcement_event WHERE announcement_key=? FOR UPDATE
3) 分支：
   a) 不存在：
      INSERT announcement_event（title/url/pdf_url/published_at/published_at_precision/category/category_method/
        category_rule_version/excerpt/codes_json=[code]/first_fetched_at=data.fetchedAt/first_visible_at=now/
        latest_fetched_at=data.fetchedAt/latest_content_hash/latest_revision_no=1/latest_event_id=ev.eventId/
        review_status=NOT_LINKED/pending_since=NULL）
      INSERT announcement_revision(revision_no=1, content_hash, event_id=ev.eventId, title, excerpt, fetched_at, visible_at=now, is_replay)
      revisionAdded = true
   b) 已存在且 latest_content_hash == content_hash（同内容重复采集）：
      codes_json 合并 code（已有则不变）；不新增 revision；无 newLink 则不清 review（有 newLink 时按 5 回 PENDING_REVIEW 并清 reviewed 字段）
      latest_event_id = ev.eventId, latest_fetched_at = data.fetchedAt（仅更新最近处理）
      revisionAdded = false
   c) 已存在且 hash 不同（新 revision）：
      newNo = latest_revision_no + 1
      INSERT announcement_revision(newNo, content_hash, event_id=ev.eventId, title, excerpt, fetched_at, visible_at=now, is_replay)
      UPDATE announcement_event SET latest_content_hash=?, latest_revision_no=newNo, latest_event_id=?, latest_fetched_at=?,
        title/url/pdf_url/published_at/.../excerpt/category... 更新, codes_json 合并 WHERE announcement_key=?
      revisionAdded = true
      # 不再批量 UPDATE announcement_event_stock SET link_status='ACTIVE'（见 4/5 的按范围/人工状态规则）
4) 关联（对 data.codes[] 的每个 code）：
   inv = SELECT code,name,market,asset_type FROM market_instrument WHERE code=?
   if inv 存在 && asset_type=STOCK && market ∈ (SSE,SZSE)：
        holdingCount = SELECT COUNT(*) FROM trade_position WHERE code=? AND qty_total>0
        manual = SELECT ... FROM market_watch_item WHERE code=? AND enabled=1
        inScope = holdingCount>0 || manual 存在
        if inScope：
            link = SELECT * FROM announcement_event_stock WHERE announcement_key=? AND code=?
            if link 为空：
                 holdings_json = [ {accountId,qtyTotal,qtyAvailable,costPrice,portfolioIds,portfolioItemIds,
                   marketValue,weightPct,weightBasis,weightNullReason,priceUsed,priceQuoteTime,priceSource,priceStale} ... ]
                 watch_json = {enabled, alertBelowPrice, alertAbovePrice, changePctAbs, note}（无手工行则 null）
                 link_role = holdingCount>0 && manual ? HOLDING_AND_WATCHLIST : (holdingCount>0 ? HOLDING : WATCHLIST)
                 why = 生成文字（"持有：SIM-001 600 股；组合 PF-001；手工关注"）
                 INSERT announcement_event_stock(..., link_status='ACTIVE', linked_at=now)
                 newLink = true
            elif link.link_status == 'MISASSOCIATED':
                 # 人工误关联决定不因 revision 自动复活；仅 REOPEN_REVIEW 可由人恢复；其余字段不动
                 keep MISASSOCIATED
            else：保持 ACTIVE（不改 misassociated_*/linked_at）
   else → 不建 link、不改已有 link（out-of-scope 旧 link 保留原状态；code 仍保留在 codes_json，详情可算 unmappedCodes）
5) 计算并更新 review_status：
   pendingLinks = SELECT COUNT(*) FROM announcement_event_stock s
       WHERE s.announcement_key=? AND s.link_status='ACTIVE' AND s.code IN (data.codes[])
         AND (<当前有效范围：trade_position qty_total>0 OR market_watch_item enabled=1> 对该 s.code 成立)
   misLinks = SELECT COUNT(*) FROM announcement_event_stock WHERE announcement_key=? AND link_status='MISASSOCIATED'
   if revisionAdded:
        if pendingLinks > 0: review_status=PENDING_REVIEW, pending_since=now, reviewed_by=NULL, reviewed_at=NULL, review_note=NULL
        elif misLinks > 0:   review_status=MISASSOCIATED, pending_since=NULL（不自动恢复 ACTIVE、不清人工 reviewed 字段）
        else:                review_status=NOT_LINKED, pending_since=NULL
   elif newLink:
        # 新 link（含同 hash 重复采集因新加入关注而补 link）：必须回待复核，即便原为 REVIEWED/MISASSOCIATED
        review_status=PENDING_REVIEW, pending_since=now, reviewed_by=NULL, reviewed_at=NULL, review_note=NULL
   else: 保持不变（同 hash 且无新 link：不清 review/reviewed 字段）
   UPDATE announcement_event.latest_event_id=ev.eventId, latest_fetched_at=data.fetchedAt, review_status=?, pending_since=?（按上述）
6) COMMIT；metrics：announcementsNew（新 key）/ Revised（新 hash）/ Duplicate（同 hash）/
   announcementLinksCreated / pendingReviewCreated
```

- 并发：`SELECT … FOR UPDATE` + 唯一键（announcement_key、revision hash）；quant 复核动作也先 `SELECT … FOR UPDATE` 同一行 → 串行。唯一键冲突（1062）才重试/幂等；其它 SQL 错误抛出回滚。
- **时间**：`first_visible_at=now`（首次）；`announcement_revision.visible_at=now`；`fetched_at=data.fetchedAt`；`is_replay=runMode==REPLAY`（revision 行记录；同 hash 已存在不新增 revision）。
- `codes_json`：`JSON_ARRAY` 合并去重（`JSON_CONTAINS` 或 Java 端读改写；在行锁内）。`latest_event_id` 更新用带锁行。
- **不回溯与新 link（v1.1）**：新加入关注/持仓**不回溯查询窗口之前的公告**（不重扫历史库；仅当该公告仍在当前 `seDate` 窗口内被采到，同 hash 分支才为 in-scope 且无 link 的 code 建 link）。**新 link（含同 hash 新 code / 新加入关注）→ `review_status=PENDING_REVIEW` 并清 reviewed_by/at/note、pending_since=now，即使此前已 REVIEWED/MISASSOCIATED**（新关联需要重新复核）。新 revision 仅按 §4/§5 规则处理 link：只对 `data.codes[]` 中当前 in-scope 的 code 保持/新建 ACTIVE；MISASSOCIATED 不因 revision 复活；out-of-scope 旧 link 保留原状态。`cursor_json.published` 按 `announcementId|code|contentHash`（§3.6），因此新 code 可在查询窗口内被重新发布以产生新 link。
- 关联与权重为**评估时观测**（`linked_at` 记录）；重放按当时的持仓/快照计算（不还原历史持仓）；证据中 `observedAt`/`linkedAt` 明示。
- **权重计算**（`holdings_json`）：对每个持有账户：`equity = trade_account.cash_total + Σ_{该账户持仓 code}(qty_total × latest_price(code))`；`latest_price(code)` 取 `market_quote_snapshot WHERE code=? AND visible_at ≤ now ORDER BY quote_time DESC, visible_at DESC LIMIT 1`；`marketValue=price×qty`（2 位）；`weightPct = marketValue/equity`（4 位 ratio，字符串）；若任一持仓缺快照或 price=null 或 equity≤0 → `weightPct=NULL`，`weightNullReason=QUOTE_MISSING:<codes>` 或 `EQUITY_NON_POSITIVE`（不写 0）；`priceUsed/priceQuoteTime/priceSource/priceStale` 记所用快照。`portfolioIds` = 该账户所有 ACTIVE 组合 ID（如 SIM-001：PF-001、PF-PAPER）；`portfolioItemIds` = 其中 `portfolio_item` 含该 code 且 enabled=1 的组合。

### 4.8 账本与 `metrics_json`

- 复用 `stream_job_run`（job_code `STREAM_MARKET_REVIEW`，attempt 递增，heartbeat ≤30s，checkpoint 回写 `checkpoint_no/at`，`watermark_at` 可为 null——无窗口）。
- `input_count` = Kafka 记录数（有效+无效）；`output_count` = 新增告警 occurrence 数（B1 `RiskMetrics`）；`duplicate_count` = 重复 occurrence 数（B1 `RiskMetrics`；不含 canonical duplicate，后者在 metrics_json）；`dlq_count` = 新增 `stream_dlq_event` 行数；`late_count` = 0。
- `metrics_json`（B2 自有键，`RiskRunLedger.incrementMetric`/一次性写入；避免与 `RiskMetrics` 已有键冲突）：
  - `startPolicy`（`latest`/`earliest`）、`freshStart`（true/false）、`ruleCatalogVersion`（`phase3-04-v1.0.0`）；
  - `canonicalInserted`、`canonicalDuplicates`、`snapshotDuplicates`、`snapshotsStored`；
  - `quotesSeen`、`quotesStale`、`quotesOutOfScope`、`quotesEvaluated`；
  - `announcementsSeen`、`announcementsNew`、`announcementsRevised`、`announcementsDuplicate`、`announcementLinksCreated`、`pendingReviewCreated`；
  - `evalSkips`、`dlqCount`；`ruleHits`（经 `RiskMetrics`/`incrementRuleHit`）、`alertsCreated/alertsReopened/alertsAccumulated`（`RiskMetrics`）；
  - `lastWriteAt`。
- 心跳/终态/`stale`/reconcile 同 B0/B1（reconcile 只改 `job_code=STREAM_MARKET_REVIEW AND status=RUNNING`；PENDING 超时也置 FAILED 同 B1）。

### 4.9 Checkpoint、恢复、重放与顺序边界

- 作业无 Flink keyed state（桶由 `quoteTime` 纯函数推导，无窗口/累加器），所以无 savepoint 状态丢失风险；checkpoint 仍启用（offset 提交 + at-least-once + 幂等 sink）。升级可 `market-cancel --savepoint` → `market-up --savepoint`（checkpoint 恢复兼容即可）。
- **重放**：`market-ops.sh market-replay --from <json> --to <json>` 以前台 attached 有界 REPLAY（独立 group、不提交位点、to exclusive）；`is_replay=1` 传至 canonical/snapshot/revision/occurrence；B1 sink 的 `has_live_occurrence`/`origin` 语义不变（纯回填 `has_live_occurrence=0` 默认 `/quant/realtime/alerts` 不显示，`includeReplay=true` 可见；后续 LIVE 命中置 1）。`--to` 为 null/未给某 topic 时按当前位点截止（同 B1/B0 约定）。
- 重放/重算的公告关联按**重放时**持仓/最新快照计算（观测语义；非历史还原）；`is_replay` 标识可辨。
- **不依赖跨 topic 顺序**：两个 topic 的到达顺序不重要；公告关联只读处理时刻的持仓/关注；行情规则只依赖自身快照。单分区内同 topic 有序但不是语义前提。
- **迟到**：无 watermark；晚到的旧 `quoteTime` 快照按自身桶评估（occurrenceKey 幂等）；`visible_at` 是 as-of 边界；`late_arrival=0` 仅为字段默认（B2 不判定迟到）。
- **重复/重启**：checkpoint 失败重启 → 重放未提交部分 → canonical/snapshot/occurrence/announcement/revision 全部幂等；不会重复告警/重复修订。

### 4.10 打包与依赖

- 同一个 `hakira-ledger-flink/target/hakira-ledger-flink-job.jar`；新增 `com.hakira.ledger.flink.market.*`；无新 Maven 依赖（kafka connector、MySQL driver、Jackson、flink-test-utils 已有）。
- B0 `StreamEventJdbcSink`/`StreamDlqJdbcSink` 抽 helper 时保持其构造/行为/测试；B0 作业仍只订阅 `KafkaOffsets.TOPICS`（不改）。
- 测试：`hakira-ledger-flink/src/test/java/com/hakira/ledger/flink/market/**` + 现有 B1/B0 测试全跑。

---

## 五、规则详细定义（v1.0）

### 5.1 公共输入、精度与 `AlertHit` 构造

- 规则评估输入 `QuoteFacts`：规范化快照（§4.5）+ `scope`（inScope、manual 是否、holdings 账户）+ `manual` 阈值行 + `positions`（code 的持仓列表：accountId/qtyTotal/qtyAvailable/costPrice）+ 每账户的阈值候选 + `bucket`（§5.7）+ 评估时刻。
- 数值用 `BigDecimal`（字符串解析）；比较用原精度；`price`/`cost` 用 6 位精度比较；输出字符串：价格 4 位（源 3 位 ETF 不丢：输入 `3.978` 输出 `3.9780`）、pct 4 位、金额 2 位；用 `setScale(…, RoundingMode.HALF_UP)`。
- 公共 `AlertHit`（复用 B1 类）：`ruleCode`、`ruleVersion="1.0"`、`severity`（规则）、`subjectType`（`SECURITY`/`POSITION`）、`subjectId`（code / `accountId:code`）、`accountId`（SECURITY 为 null）、`code`、`occurrenceKey`（§5.7）、`eventId`=quote eventId、`sourceEventIds=[eventId]`、`occurredAt`=quoteTime、`publishedAt`=信封 publishedAt、`receivedAt`=ev.receivedAt、`detectedAt`=now、`windowStart/windowEnd`=桶起止、`lateArrival=false`、`isReplay`、`title`、`summary`、`expectedJson`、`actualJson`、`actualImpactJson`（未知 null）、`potentialImpactJson`（null）、`observedJson`；`title` 截断 ≤256、`summary` ≤1000（B1 列宽）。
- 公共 `observedJson` 顶层（所有规则）：`{domain:"MARKET_QUOTE", ruleCode, bucket:{start,end,minutes}, evaluatedAt, quote:{eventId,code,price,prevClose,changePct,high,low,limitUp,limitDown,volume,volumeUnit:"LOT",amount,quoteTime,fetchedAt,tradeDate,source,isPoc,stale,staleReason}, scope:{inScope,holding,manual(boolean),holdingAccounts[],manualThresholds:{alertBelowPrice,alertAbovePrice,changePctAbs}}, positions:[{accountId,qtyTotal,qtyAvailable,costPrice}], threshold:{…规则见下…}}`。
- 公共：`actualImpact` 仅在 POSITION_* 规则按公式估算（§5.5），其他规则 `null`；`potentialImpact` 全为 `null`（未知，不写 0）。
- 未命中不算错误；`alert_eval_skip` 仅记录「本应评估但未评估」的原因（§5.8）。

### 5.2 `WATCH_PRICE_THRESHOLD`（关注价阈值触发，MEDIUM）

- **适用**：有效范围（manual 或 holding）；必须有 enabled 手工行且至少一个阈值；`price` 非 null。
- **阈值**：`alertBelowPrice`（可空，>0）、`alertAbovePrice`（可空，>0）。
- **谓词**：`belowHit = below != null && price ≤ below`；`aboveHit = above != null && price ≥ above`；任一 true → 1 个 hit；若两个都 true（人为非法阈值已拒绝）`hitSide` 取 `BELOW`（确定性，observed 记录两个判定）。
- **expectedJson**：`{"alertBelowPrice":"9.80","alertAbovePrice":null,"comparator":"price<=alertBelowPrice"}`（若只 above：`price>=alertAbovePrice`）；**actualJson**：`{"code":"600000","price":"9.75","hitSide":"BELOW"}`。
- **observed.threshold**：`{"declaredBelowPrice":"9.80","declaredAbovePrice":null,"hitSide":"BELOW"}`。
- **subject/dedupe**：`SECURITY:<code>`；title `关注价触发：600000 9.75 ≤ 9.80（跌破关注价）`；summary 含 compare。
- **边界**：`price == below` 命中；`price == above` 命中；无手工行/无阈值 → 不命中（不写 skip，非错误）；`price=null` → 按 §5.8 `QUOTE_PRICE_MISSING` skip（仅对本应可评估的规则）。

### 5.3 `QUOTE_DAILY_MOVE`（日内大幅波动，MEDIUM）

- **适用**：有效范围；`changePct` 非 null；`price` 非 null（用于展示；缺失则 `QUOTE_PRICE_MISSING` skip）。
- **阈值**：`manual.enabled && manual.changePctAbs != null → threshold=manual.changePctAbs, source=WATCH_ITEM`；否则 `threshold=params.changePctAbsGte`（默认 `5.0`，字符串）；`abs(changePct) ≥ threshold` → hit。
- **expectedJson**：`{"changePctAbsGte":"5.0","comparator":">=","source":"RULE_DEFAULT"}`；**actualJson**：`{"code":"600000","price":"10.90","changePct":"0.83","direction":"UP"}`（`direction`: `UP` if changePct>0 else `DOWN`；0 不可能命中正阈值）。
- **observed.threshold**：`{"changePctAbsGte":"5.0","source":"RULE_DEFAULT","watchItemChangePctAbs":null}`。
- **边界**：`abs=5.0` 命中；`4.9999` 不命中；涨跌两个方向都命中；无手工覆盖时用规则默认。
- 不自动豁免涨跌停（可同时命中 `QUOTE_LIMIT_REACHED`；不同 ruleCode/不同告警，FE 按 severity 展示）。

### 5.4 `QUOTE_LIMIT_REACHED`（触及涨跌停，HIGH）

- **适用**：有效范围；`price` 非 null；`limitUp` 或 `limitDown` 至少一个非 null（都 null → `QUOTE_LIMIT_UNKNOWN` skip）。
- **阈值**：`eps = params.priceEpsilon`（默认 `0.0001`）；`hitUp = limitUp != null && price ≥ limitUp − eps`；`hitDown = limitDown != null && price ≤ limitDown + eps`。两都成立（异常数据）取 `LIMIT_UP`，observed 记录两判定。
- **expectedJson**：`{"limitUp":"11.89","limitDown":"9.73","priceEpsilon":"0.0001"}`；**actualJson**：`{"code":"600000","price":"11.89","hit":"LIMIT_UP"}`。
- **observed.threshold**：`{"limitUp":"11.89","limitDown":"9.73","priceEpsilon":"0.0001","hit":"LIMIT_UP"}`。
- **边界**：`price == limitUp` 命中；`limitUp−eps` 以上命中（容差）；`limitUp=null` 只判跌停侧。`halted=true`（v1 恒 null）不影响本规则。
- **severity HIGH**（`dedupe_window_minutes=240`，`due_minutes=240`，`close_requires_second_review=0`）。

### 5.5 持仓成本 / 止损 / 止盈（POSITION 规则）

**前置**：`positions` 中每个 `qty_total>0` 的账户各评估一次；`price` 非 null；`cost_price>0` 且 `qty_total>0`（否则 `POSITION_FIELDS_INVALID` skip）；`subjectId = accountId + ":" + code`，`accountId=accountId`，`code=code`。

**实际影响（actualImpact，仅这三条 POSITION 规则）**：

```json
{"type":"UNREALIZED_PNL_ESTIMATE","amount":"-408.00","currency":"CNY","qtyTotal":600,"price":"9.9000",
 "costPrice":"10.580000","formula":"(price-costPrice)*qtyTotal","estimated":true,
 "description":"按快照价估算的浮动盈亏（未计费用，非已实现）"}
```

`amount=(price−costPrice)×qtyTotal`（2 位 HALF_UP）；`unrealizedPnlPct=(price−costPrice)/costPrice`（5 位 HALF_UP，示例 −0.06427，放 actualJson；已与实现 review 对齐）。`potentialImpactJson=null`。

**`POSITION_COST_BREAK`（跌破持仓成本线，MEDIUM）**：
- 谓词：`price < cost_price`（严格小于）；`price == cost` 不命中。
- **expectedJson**：`{"costPrice":"10.580000","comparator":"price<costPrice"}`；**actualJson**：`{"accountId":"SIM-001","code":"600000","price":"9.9000","qtyTotal":600,"unrealizedPnlAmount":"-408.00","unrealizedPnlPct":"-0.06427"}`。
- observed.threshold：`{"costPrice":"10.580000","comparator":"price<costPrice"}`；title `跌破持仓成本线：SIM-001 600000 9.90 < 10.58`。

**`POSITION_STOP_LOSS`（触及持仓止损线，HIGH）/ `POSITION_TAKE_PROFIT`（触及持仓止盈线，MEDIUM）**：
- 阈值解析（§4.5）：候选 `candidates[]={portfolioId,pct,source}`；止损（pct<0）选最大 pct；止盈（pct>0）选最小 pct；`thresholdPrice = cost_price × (1+pct)`（当 `pct` 为比例值如 -0.06）；无候选 → 不命中（不写 skip，未配置不是错误；observed 仍在命中时记录）。
- 谓词：`POSITION_STOP_LOSS`：`price ≤ thresholdPrice`（含等号）；`POSITION_TAKE_PROFIT`：`price ≥ thresholdPrice`。
- **expectedJson**：`{"costPrice":"10.580000","effectiveStopLossPct":"-0.0600","thresholdPrice":"9.9452","selectedPortfolioId":"PF-PAPER","mergePolicy":"EARLIEST_TRIGGER","comparator":"price<=thresholdPrice"}`（止盈将字段换成 `effectiveTakeProfitPct` / `comparator:">=thresholdPrice"`）。
- **actualJson**：`{"accountId":"SIM-001","code":"600000","price":"9.9000","qtyTotal":600,"unrealizedPnlAmount":"-408.00","unrealizedPnlPct":"-0.06427"}`。
- **observed.threshold**：`{"costPrice":"10.580000","effectiveStopLossPct":"-0.0600","thresholdPrice":"9.9452","selectedPortfolioId":"PF-PAPER","mergePolicy":"EARLIEST_TRIGGER","candidates":[{"portfolioId":"PF-001","pct":"-0.0800","source":"DEFAULT"},{"portfolioId":"PF-PAPER","pct":"-0.0600","source":"DEFAULT"}]}`（止盈同理用 take 字段）。
- **边界**：`price == thresholdPrice` 命中；多组合同 pct → 取 `portfolioId` 升序第一个（确定性）；item 值为空 → default；item enabled=0 → default；**pct 符号非法的候选一律忽略、不写 skip**（若因此无候选 → 按未配置，不命中、不写 skip）；`cost_price=0`/成本缺失 → 不评估并写 `POSITION_FIELDS_INVALID` skip。
- title 示例：`触及持仓止损线：SIM-001 600000 9.90 ≤ 9.9452（-6.0%）`；summary 含候选/选中组合。

### 5.6 `MarketRuleCatalog`（规则目录校验）

- 常量：§2.9 的 6 行（`ruleCode`、`ruleVersion`、`ruleName`、`family=MARKET_QUOTE`、`severity`、`triggerType=EVENT`、`subjectType`、`paramsJson` 原文、`windowJson=null`、`dedupeWindowMinutes`、`reopenPolicy=REOPEN`、`dueMinutes`、`closeRequiresResult=true`、`closeRequiresSecondReview=false`、`legacyRuleCode=null`、`legacySuperseded=false`、`enabled=true`）。
- 启动：`MarketRuleCatalogLoader` 查 `enabled=1 AND family='MARKET_QUOTE'` → `MarketRuleCatalog.validateEnabledRules(rows)`：每个 rule_code 恰好一行、字段与常量逐项相等（`paramsJson` 结构相等用 `RiskJson.jsonEquals`，同 B1）、无未知 rule_code、无遗漏；失败 → `RuleCatalogMismatchException` → `finishFailed("RULE_CATALOG_MISMATCH", …)` → 作业退出非 0。
- 支持新版本：改阈值/参数 = 新 `rule_version` 行，旧行由 SQL 置 `enabled=0`；`MarketRuleCatalog` 常量同步更新（同一版本两行同时 enabled → mismatch）。
- **B2-MAY 规则**（`QUOTE_MOVE_5M`、`QUOTE_VOLUME_SURGE`、`QUOTE_NEW_HIGH_LOW`、`QUOTE_HALTED`、`QUOTE_RESUMED`、`PORTFOLIO_WEIGHT_BREACH`）只作为后续新 `rule_version`/新 seed；v1 不 seed、不启用、不验收。

### 5.7 桶、occurrenceKey 与 window

```text
zone = Asia/Shanghai
local = quoteTime.atZone(zone)
midnight = local.toLocalDate().atStartOfDay(zone)
secSinceMidnight = Duration.between(midnight, local).getSeconds()
bucketSeconds = dedupeWindowMinutes * 60
bucketStart = midnight.plusSeconds( (secSinceMidnight / bucketSeconds) * bucketSeconds )
bucketEnd = bucketStart.plusSeconds(bucketSeconds)
bucketStartEpochSec = bucketStart.toEpochSecond()
occurrenceKey = ruleCode + "@" + ruleVersion + "|QB:" + subjectId + ":" + bucketStartEpochSec
```

- 例：240 分钟桶 → 08:00–12:00、12:00–16:00（覆盖上午/下午）；1440 分钟 → 上海自然日 00:00–24:00。桶边界按上海本地午夜对齐（不是 UTC 对齐）。
- `window_start=bucketStart`、`window_end=bucketEnd`（Asia/Shanghai datetime(3) 字符串，同 B1）；`occurredAt` 仍是 `quoteTime`（非桶起点）。
- 同一桶内同 rule+subject 只有一个 `occurrence_key`（重复即 duplicate，不增计数/不改状态）；下一桶命中是新的 occurrence（B1 sink 按活跃/终态/抑制规则处理）；跨日/跨桶的 `dedupe_window_minutes` 也是 B1 `DedupePlanner` 使用的窗口（同值）。
- `subjectId`：`SECURITY` → `<code>`（如 `600000`）；`POSITION` → `<accountId>:<code>`（如 `SIM-001:600000`）。

### 5.8 `alert_eval_skip`（未评估/缺字段/查询失败，不静默）

| reason_code | 何时 | rule_code 填写 |
|---|---|---|
| `QUOTE_PRICE_MISSING` | `price=null` 且该规则需要价格（SECURITY 全部阈值/涨跌停/持仓 3 条） | 需要价格的规则逐一；若整条 quote 无价可对 6 条各写 1（唯一键去重） |
| `QUOTE_CHANGE_PCT_MISSING` | `QUOTE_DAILY_MOVE` 且 `changePct=null` | `QUOTE_DAILY_MOVE` |
| `QUOTE_LIMIT_UNKNOWN` | `QUOTE_LIMIT_REACHED` 且 limitUp/limitDown 都 null | `QUOTE_LIMIT_REACHED` |
| `LOOKUP_FAILED` | 范围/行情查询异常 | 受影响规则（至少 6 条各 1 条；或按已确定范围相关规则） |
| `POSITION_LOOKUP_FAILED` | 持仓/阈值候选查询异常 | 3 条 POSITION 规则 |
| `WATCH_ITEM_LOOKUP_FAILED` | 手工关注查询异常 | `WATCH_PRICE_THRESHOLD`、`QUOTE_DAILY_MOVE` |
| `POSITION_FIELDS_INVALID` | **仅**持仓事实不可用：`cost_price≤0`、`qty≤0`、持仓/成本字段缺失等（**pct 符号非法的候选忽略、不写 skip；无候选=未配置不命中**，见 §5.5） | 相关 POSITION 规则 |

- 写入 `alert_eval_skip`（B1 表；唯一键 `(rule_code, rule_version, event_id, reason_code)`；`event_id=quote eventId`；`occurred_at=quoteTime`；`detected_at=now`；`run_id=B2 run`；`is_replay`；`detail` 截 500）。复用 B1 `EvalSkipJdbcSink` 的 SQL/唯一键幂等；重复写 → 0 行（不重复计数）。
- 正常「未配置阈值/无候选/不在范围/stale」**不**写 skip（它们是正常的“不适用/不评估”，由 metrics_json/state 计数，避免 skip 表被噪音淹没）；stale 由 `quotesStale` 与 API 的 `freshness=STALE` 可见，out-of-scope 由 `quotesOutOfScope` 可见。**口径（v1.1）**：`POSITION_FIELDS_INVALID` 只用于 cost/qty/成本字段不可用；pct 符号非法的候选被忽略、不写 skip（不计错误）。
- `alert_eval_skip` 可经 B1 `GET /quant/realtime/eval-skips?ruleCode=…` 查询（B2 不新增接口）。

---

## 六、B1 复用、生命周期与兼容改动

### 6.1 复用矩阵（不新造第二套告警/处置）

| B1 资产 | B2 用法 | 语义 |
|---|---|---|
| `alert_rule` | 追加 6 条 `family=MARKET_QUOTE` 行（§2.9） | 规则版本/阈值唯一来源；B1 loader 过滤（C1），B2 `MarketRuleCatalog` 校验 |
| `realtime_alert` | 经 `AlertSinkCore` 新建/累计/重开/抑制 | `rule_code`/`rule_version`/`severity` 来自规则；`subject_type`=`SECURITY`/`POSITION`；`subject_id`=code/`accountId:code`；`account_id`/`code`；`expected_json`/`actual_json`/`actual_impact_json`/`potential_impact_json`；`first/last_seen_at`、`data_cutoff`=detectedAt；`origin`/`has_live_occurrence` 同 B1 |
| `alert_occurrence` | 经 `AlertSinkCore` 写 | `occurrence_key` 唯一（`…\|QB:…`）；`event_id`=quote eventId；`source_event_ids=[eventId]`；`occurred_at`/`published_at`/`received_at`/`detected_at`/`visible_at`/`window_start/end`/`observed_json`/`is_replay`；`late_arrival=0` |
| `alert_disposition` | Flink 只写系统 `CREATED`/`REOPENED`；用户动作只走 B1 处置 API | 状态机/复核/覆盖/抑制/请求幂等全同 B1；`alert_type=REALTIME_ALERT` 默认 |
| `alert_suppression` | 经 B1 `SUPPRESS`/`REVOKE_SUPPRESSION` 写 | HIGH/CRITICAL 需 `RISK_OVERRIDE`；抑制期命中仍记 occurrence、`observed.suppressed=true`、无 outbox（B1） |
| `alert_event_outbox` | `AlertSinkCore` 写；B1 `AlertEventRelay` 发 `alert-events` | 不新增消费者；`ALERT.RAISED/UPDATED/…` 同 B1 |
| `alert_eval_skip` | B2 写字段缺失/查询失败（§5.8） | 唯一键幂等；B1 `GET /quant/realtime/eval-skips` 可查 |
| `GET /quant/realtime/alerts`、`/{id}`、`/dispositions`、`/rules`、`/eval-skips`、`/summary` | 原样复用 + 可选 `family`（C4） | 列表项字段/排序/分页/`allowedActions` 同 B1；market 告警 `ruleName`/`family` 经 `alert_rule` 解析 |
| `RiskMetrics`、`AlertSinkCore`、`DedupePlanner`、`AlertRuleSpec`、`EvalSkipJdbcSink`、`AlertJdbcSink`（C3） | Flink 复用 | 事务、幂等、抑制优先、重开策略、去重窗口等不重写 |
| `audit_log` | 仅 quant 写镜像行（watchlist/公告复核） | 同 B1 风格（`operation`/`operator`/`entity_type`/`entity_id`/`detail` ≤500） |

### 6.2 B1 兼容改动（精确到方法）

**C1 `RuleCatalogLoader` + `RiskRuleCatalog`（Flink）**

```java
// RiskRuleCatalog
public static final java.util.Set<String> B1_FAMILIES =
    java.util.Set.of("AUDIT_STREAM", "TRADE_FLOW", "CASH_RISK", "FREQUENCY");
// RuleCatalogLoader.loadEnabled：SQL 追加
" FROM alert_rule WHERE enabled=1 AND family IN ('AUDIT_STREAM','TRADE_FLOW','CASH_RISK','FREQUENCY')"
```

- `RiskRuleCatalog.validateEnabledRules(rows)` 不变（rows 只剩 B1 规则）；缺/多/字段不一致仍 `RULE_CATALOG_MISMATCH`。
- B2 `MarketRuleCatalogLoader` 用 `family='MARKET_QUOTE'` 独立加载/校验。
- B1 新增测试：`rule_catalog_ignores_market_family`（混入 MARKET_QUOTE 行仍通过）、`market_family_missing_b1_row_still_fails`。

**C2 `RiskRunLedger`（Flink）**

```java
public static RiskRunLedger newRun(String runMode, String logicalRunKey, String jobVersion,
                                   String triggeredBy, String replayOfRunId) {
    return newRun(JOB_CODE, runMode, logicalRunKey, jobVersion, triggeredBy, replayOfRunId);
}
public static RiskRunLedger newRun(String jobCode, String runMode, String logicalRunKey, String jobVersion,
                                   String triggeredBy, String replayOfRunId) {
    // 同现有实现；INSERT 第 2 列用 jobCode；logicalRunKey 为空时默认 jobCode + ":LIVE"；JOB_CODE 常量保留
}
```

- B2 传 `jobCode="STREAM_MARKET_REVIEW"`，`logicalRunKey` 显式 `STREAM_MARKET_REVIEW:LIVE` / `STREAM_MARKET_REVIEW:REPLAY:<key>`；B1 旧调用不变。
- 其他账本方法（heartbeat/checkpoint/addCounts/incrementMetric/incrementRuleHit/finish*）不改。

**C3 `AlertJdbcSink`（Flink）**

```java
public interface RuleLookup extends java.io.Serializable { AlertRuleSpec get(String ruleCode); }
public AlertJdbcSink(RiskRunLedger ledger, RiskMetrics metrics) { this(ledger, metrics, RiskRuleCatalog::get); }
public AlertJdbcSink(RiskRunLedger ledger, RiskMetrics metrics, RuleLookup lookup) { ... }
// invoke: AlertRuleSpec rule = lookup.get(hit.ruleCode);（其余同 B1）
```

- **序列化（v1.1 review B1）**：`AlertJdbcSink` 是 Flink operator 字段，`RuleLookup` 会被 job graph 序列化；**`RuleLookup` 必须 `extends java.io.Serializable`**（`AlertRuleSpec`、`RiskRunLedger`、`RiskMetrics` 已 Serializable）。默认构造用无捕获静态方法引用 `RiskRuleCatalog::get`；B2 用无捕获静态 `MarketRuleCatalog::get`；**禁止**捕获非 Serializable 外部对象/匿名内部类。仅加 `@FunctionalInterface` 不够（会 `NotSerializableException`，B1 默认构造也坏）。
- B1 构造/行为不变；B2 传 `MarketRuleCatalog::get`。
- **测试**：新增 `AlertSinkSerializationTest`：① `InstantiationUtil.serializeObject/deserializeObject` 往返 `new AlertJdbcSink(ledger, metrics)`（B1 默认构造）、3 参构造（`RiskRuleCatalog::get` 与 `MarketRuleCatalog::get`），反序列化后 lookup 能解析对应规则（B1/B2）；② `StreamExecutionEnvironment.fromElements(new AlertHit()).addSink(sink)` 构建 `env.getStreamGraph().getJobGraph()`（真实 job graph 构建，触发 closure/operator 序列化）不抛 `NotSerializableException`（B1 默认构造与 B2 构造各一次）；③ B1 旧构造仍用 `RiskRuleCatalog`。

**C4 `AlertMapper` / `RealtimeAlertService` / `RealtimeAlertController`（quant，可选 family）**

- 新可选查询参数 `family`（CSV，精确匹配 `alert_rule.family`；去重去空；可多值）。校验：值须非空且存在于 `alert_rule.family`（查不到 → 1000 `未知 family: X`）。
- 列表：`family` 非空 → 只保留 REALTIME 且 `EXISTS (SELECT 1 FROM alert_rule ar WHERE ar.rule_code=… AND ar.rule_version=… AND ar.family IN (…))`；**不加入 legacy 段**（legacy 无 family）；`family` 为空 → 沿用既有 SQL（不附加 family 条件；仍包含 MARKET_QUOTE 告警，见下 C4 计数影响）。真实 `total` 为过滤后 COUNT。
- 摘要：`family` 非空 → `realtime` 各计数/`byRule` 仅统计匹配 family；`legacy` 的 `auditFindingOpen`/`riskAlertOpen`/`supersededExcluded` 返回 0，并回显 `family`（响应新增字段 `family` 可为 null；`legacyExcludedByFamily` 可选）。`family` 为空 → 原逻辑（但含 MARKET_QUOTE 的统一计数，见下）。
- `/quant/realtime/rules` 也可加可选 `family`（无则全部）；`/eval-skips` 同理（可选）。
- `family` 与 `source` 同时给：`source=LEGACY_…` + `family` 非空 → 无结果（legacy 无 family），不报错。
- 未传 `family` 时 B2 告警出现在统一列表/摘要中（整体告警中心语义，D8/总体设计 §12.3）；FE-6 风险页如需只看账簿类，传 B1 四 family（或实现按需）。
- **C4 对 B1 计数的影响（v1.1 补充）**：`family` 为空（默认）时 `/quant/realtime/alerts` 与 `/summary` 的结果把 `MARKET_QUOTE` 告警计入 `realtime` 计数与 `byRule`。B2 尚无告警时计数不变；B2 产生告警后 `active/open/acknowledged/inProgress/pendingReview/overdue/unacknowledged/escalated`、`byRule` 增加 market 规则项，列表 `total` 含 market 行；`legacy` 三计数不受影响。使用 `family` 时：只统计匹配 family 的 REALTIME，legacy 三段返回 0。`/quant/realtime/rules` 默认从 12 条变 18 条（6 条 MARKET_QUOTE），带 `family` 可只看 12 条。B1 既有依赖总数/计数的测试须改为传 `family=`（或按新统一口径断言），测试报告注明。
- **上线/回滚顺序（因 C1/C4，v1.1 补充）**：① 先构建并部署含 C1–C5 的 Flink jar（含 B2 job 类但**不启动 B2 作业**）与 quant（含 family 过滤），用 savepoint 重启 B1 作业使其运行 C1 代码（此时 `alert_rule` 仍只有 B1 12 条，行为不变）；② 再执行 `phase42` 迁移（7 表 + MARKET_QUOTE 种子）与 RBAC；③ 起 B2 作业/collector（collector 先 `WATCH_ENABLED=0` 验证后再启用）；④ 验证 B1 回归；FE/读方按需传 `family` 过滤。**不得**在 B1 仍运行未含 C1 的旧版本时执行 seed 后重启它（旧 `RiskRuleCatalog` 会因多出 enabled 的 MARKET_QUOTE 行 `RULE_CATALOG_MISMATCH`）。回滚顺序相反：停 B2 作业/collector → `UPDATE alert_rule SET enabled=0 WHERE family='MARKET_QUOTE'`（B1 旧 loader 只看 enabled=1，此步后旧代码可启动）→ 回退 Flink/quant 代码；新表数据保留不删。

**C5 B0 canonical/DLQ helper 抽取**

- 新增 `contract/CanonicalEventWriter`、`contract/DlqEventWriter`，参数显式 `Connection`/`ingestRunId`/`isReplay`；B0 `StreamEventJdbcSink`/`StreamDlqJdbcSink` 调用它们，保持原来的计数回调（Ledger/计数方法仍由 B0 sink 做）。
- B0 现有单测/验收（幂等、EVENT_ID_CONFLICT、DLQ 唯一键）必须保持；B2 新增用例覆盖同一 writer。
- 不改 `KafkaOffsets.TOPICS`（B0/B1 仍只消费 trade/audit）；B2 作业用 `MarketTopics.TOPICS = ["market-quote","announcement-events"]`。

### 6.3 market 告警生命周期要点（复用 B1，不改）

- `allowedActions` 由 B1 `AlertPermission` 按状态/owner/角色/级别计算；B2 不另算。`SUPPRESS` 对 HIGH 需 `RISK_OVERRIDE`；`REQUEST_CLOSE` 缺 `closeResult/reason/basis` 被拒；`OVERRIDDEN` 永远需第二人复核。
- B2 规则 `close_requires_second_review=0`：非 `OVERRIDDEN` 的 REQUEST_CLOSE 直接终态（`RESOLVED`/`FALSE_POSITIVE`/`DUPLICATE`）；`DUPLICATE` 仍需有效 `duplicateOfAlertId`。
- `dueAt`：`now + due_minutes`（HIGH 240 / MEDIUM 1440）；`overdue` 展示/筛选；逾期无自动升级/通知。
- 去重/重开：同桶 duplicate 不增计数；新桶命中（无抑制）→ 活跃告警累计 occurrence；已终态且 `visible_at − last_seen_at ≤ dedupe_window_minutes` → `REOPEN`（B2 全部规则）；超窗口 → 新 cycle。抑制优先：有效抑制期内（活跃或终态）一律 SUPPRESSED，`observed.suppressed=true`，无 outbox，状态/计数不改；到期恢复。
- 无删除；不自动关闭；无自动交易/改单/平仓。

### 6.4 market 告警证据装配（`MarketAlertEvidenceService`）

见 §7.7；固定分节、缺失标 `missing`，`observed`（评估时）与 `current`（当前，仅无 asOf）分开；未知 null 不写 0。

### 6.5 B1 回归验证点（实现 review 必须）

1. B1 12 条规则/窗口/宽限/提交可见性门/抑制/复核/覆盖/`has_live_occurrence`/`includeReplay` 全部原有单测通过。
2. B1 作业在 `alert_rule` 有 MARKET_QUOTE 行时仍能通过 `RiskRuleCatalog` 校验并启动（C1 用例）。
3. `/quant/realtime/alerts` 不带 `family` 时既有参数（`source/status/severity/ruleCode/accountId/code/owner/overdue/from/to/includeSuperseded/includeReplay/origin/asOf`）行为不变；新增 `family` 才过滤。
4. `/quant/realtime/alerts/{id}/evidence` 的 B1 固定分节不变；market 证据走 `/quant/market/alerts/{id}/evidence`。
5. B1 `AlertJdbcSink` 旧构造测试、`RiskRunLedger` 旧签名测试、B0 sink 测试通过。
6. `/quant/realtime/alerts` 默认列表/摘要现在含 MARKET_QUOTE 告警（预期统一口径）；B1 测试若断言固定计数/规则数 12，应改为按 family 断言并记录。
7. **序列化回归（v1.1）**：`AlertSinkSerializationTest` 必须覆盖 B1 默认构造（`RiskRuleCatalog::get`）与 B2（`MarketRuleCatalog::get`）的 `InstantiationUtil` 往返和 `env.getStreamGraph().getJobGraph()` 真实 job graph 构建；B1 sink 不得因 `RuleLookup` 未 Serializable 而 `NotSerializableException`。

---

## 七、API 契约（`hakira-ledger-quant`，经 gateway 9000）

### 7.1 通用约定

- 服务：`hakira-ledger-quant`（9045）；网关 `/quant/**` 已路由（不改 gateway）。鉴权 JWT + `X-User-Roles` / `X-User-Name`（gateway 注入）。
- 权限：读 `/quant/market/**` 一律 `ALERT_VIEW`；写 watchlist `WATCHLIST_MANAGE`；写公告复核 `ANNOUNCEMENT_REVIEW`；market 告警处置走 B1 API 的权限（`ALERT_DISPOSE` 等）。缺权限 → `BizException(BIZ_ERROR, "无权限: 需要权限 <PERM>（请重新登录以刷新权限）")` → `resultCode=1, errorCode="1000"`。
- 响应：`Result<T>` = `{resultCode:0, errorCode:null, errorInfo:null, data:...}`；业务失败 `{resultCode:1, errorCode:"1000", errorInfo:"<message>"}`。参数非法/未知枚举/格式错误统一 1000，不 500。
- 时间：ISO-8601 带 `+08:00`（如 `2026-12-26T14:31:02.123+08:00`）；日期 `yyyy-MM-dd` 按 Asia/Shanghai；`asOf` 接受 ISO 或 `yyyy-MM-dd HH:mm:ss`（缺时区按 Asia/Shanghai，同 B1）。
- 列表：`limit` 默认 20/100/500（按端点约定）且 1–max；`offset` ≥0；`total` 真实 COUNT；排序明确；不伪造分页。时间范围 `from`(含) / `to`(不含)。
- 金额/价格/权重：字符串十进制；未知/缺失 null；不写 0。响应里的 `notice`/`isPoc`/`source` 始终带 POC 说明。
- 写接口：`X-User-Name` 必填（缺 → 1000 `缺少 X-User-Name`）；`requestId` 仅公告复核（必填）；watchlist PUT/DELETE 天然幂等（不要求 requestId）。
- 无 DELETE 公告/告警；无批量写入；无 HTTP 重放/重算接口（运维走 `market-ops.sh`）。

### 7.2 端点清单

| 方法与路径 | 权限 | 说明 |
|---|---|---|
| `GET /quant/market/watchlist` | `ALERT_VIEW` | 有效关注列表（§7.3） |
| `PUT /quant/market/watchlist/{code}` | `WATCHLIST_MANAGE` | upsert 手工关注/阈值（§7.3） |
| `DELETE /quant/market/watchlist/{code}` | `WATCHLIST_MANAGE` | 删除手工关注行（§7.3） |
| `GET /quant/market/quotes` | `ALERT_VIEW` | 有效范围每代码最新快照+新鲜度（§7.4） |
| `GET /quant/market/summary` | `ALERT_VIEW` | 行情/公告中心摘要（§7.5） |
| `GET /quant/market/announcements` | `ALERT_VIEW` | 公告列表（§7.8） |
| `GET /quant/market/announcements/summary` | `ALERT_VIEW` | 公告计数（§7.8） |
| `GET /quant/market/announcements/{announcementKey}` | `ALERT_VIEW` | 公告详情（§7.8） |
| `POST /quant/market/announcements/{announcementKey}/review-actions` | `ANNOUNCEMENT_REVIEW` | 公告复核动作（§7.9） |
| `GET /quant/market/alerts/{alertId}/evidence` | `ALERT_VIEW` | market 告警证据（§7.7） |
| `GET /quant/realtime/alerts`（B1 + 可选 family） | `ALERT_VIEW` | 统一告警列表；`family=MARKET_QUOTE` 取异动（§7.6） |
| `GET /quant/realtime/alerts/{alertId}`（B1） | `ALERT_VIEW` | 详情/`allowedActions` |
| `POST /quant/realtime/alerts/{alertId}/dispositions`（B1） | B1 权限 | 认领/知悉/开始/评论/请求复核/关闭/抑制等（§7.6） |
| `GET /quant/realtime/alerts/summary`（B1 + 可选 family） | `ALERT_VIEW` | 摘要计数（§7.6） |

### 7.3 `GET/PUT/DELETE /quant/market/watchlist`

**`GET /quant/market/watchlist`** 参数：`source`=`ALL`(默认)/`HOLDING`/`MANUAL`（`HOLDING`=有持仓，`MANUAL`=有启用手工行）；`limit` 默认 100（1–500）；`offset` 默认 0。排序 `code ASC`。`total` 为匹配的有效范围代码数（去重后）。

```json
{ "resultCode":0, "data": {
  "items": [{
    "code":"600000", "name":"浦发银行", "market":"SSE", "assetType":"STOCK", "inScope":true,
    "sources":["HOLDING","MANUAL"],
    "holdings":[{"accountId":"SIM-001","accountName":"模拟账户01","qtyTotal":600,"qtyAvailable":600,
                 "costPrice":"10.580000","portfolioIds":["PF-001","PF-PAPER"],"portfolioItemIds":["PF-001"]}],
    "manual":{"enabled":true,"alertBelowPrice":"9.80","alertAbovePrice":null,"changePctAbs":null,
              "note":"观察","updatedBy":"admin","updatedAt":"2026-12-27T10:00:00.000+08:00"},
    "thresholds":{"alertBelowPrice":"9.80","alertAbovePrice":null,"changePctAbs":null,
                  "changePctAbsEffective":"5.0","changePctAbsSource":"RULE_DEFAULT"}
  }],
  "limit":100, "offset":0, "total":8, "generatedAt":"2026-12-27T10:00:00.000+08:00"
} }
```

- `sources` 顺序固定 `["HOLDING","MANUAL"]` 的子集；`manual` 无行 → null；`holdings` 按 `accountId` 升序（无持仓 → `[]`）；`name` 取 `market_instrument.name`（未知则 null 但代码来自有效范围/表内）。
- `thresholds`：`alertBelowPrice`/`alertAbovePrice`/`changePctAbs` 来自 manual；`changePctAbsEffective`=manual 值或规则默认 `5.0`；`changePctAbsSource`=`WATCH_ITEM`/`RULE_DEFAULT`。
- `source=HOLDING` 仅含 `holdings` 非空；`source=MANUAL` 仅含 `manual` 非 null；无范围代码（`total=0`）返回空数组，不 500。

**`PUT /quant/market/watchlist/{code}`**（`WATCHLIST_MANAGE`）：

- 请求体：`{"alertBelowPrice": "9.80", "alertAbovePrice": "12.50", "changePctAbs": "3.5", "note": "观察"}`；字段可省略/`null` = 清空（**整体替换**阈值与 note）；空对象 `{}` = 仅关注无阈值。
- 校验：`code` 必须存在于 `market_instrument`（否则 1000 `代码不存在: <code>`）；`alertBelowPrice>0`、`alertAbovePrice>0`；同时给时 `alertBelowPrice < alertAbovePrice`（否则 `阈值不合法：alertBelowPrice 必须小于 alertAbovePrice`）；`changePctAbs ∈ (0,50]`；`note ≤500`；价格/阈值最多 4 位小数，超长 → 1000。
- 行为：`INSERT INTO market_watch_item (code, enabled=1, …created_by) VALUES … ON DUPLICATE KEY UPDATE enabled=1, …updated_by=…`（`created_by` 只在首次插入）；事务内同时写 `audit_log` 镜像（`MARKET_WATCHLIST_UPSERT`）。返回 `{code, action:"CREATED"|"UPDATED", manual:{…}}`。幂等：同 body 重放只更新时间，不产生额外行/无重复 audit?（可每次 audit，或者 `updated_by` 同值；可接受重复 audit 记录——审计写每次请求）。
- 不存在的 code 尝试写入不会产生「手工关注但不在 market_instrument」；若 code 存在但非 SSE/SZSE（如北交所）→ 允许关注但 quote/announcement 采集会显示不支持/未覆盖（不猜市场）。

**`DELETE /quant/market/watchlist/{code}`**（`WATCHLIST_MANAGE`）：删除手工行（`DELETE FROM market_watch_item WHERE code=?`），返回 `{code, deleted:true|false}`；`deleted=false` 仍 200（幂等）；持仓不受影响（持仓自动范围仍在）；写 `audit_log`（`MARKET_WATCHLIST_DELETE`）。

### 7.4 `GET /quant/market/quotes`

参数：`code`（可选，逗号分隔，仅有效范围内才返回）；`stale`（可选 `true`/`false`，按实时 `freshness==STALE`）；`asOf`（可选，见 §7.11）；`limit` 默认 100（1–500）；`offset`；排序 `code ASC`；`total` 为当前有效范围（经 code/stale 过滤后）的代码数（含没有快照的代码项）。仅返回当前有效范围代码，不返回全市场/范围外代码。

```json
{ "resultCode":0, "data": {
  "generatedAt":"2026-12-27T10:00:05.000+08:00", "asOf":null,
  "source":"EASTMONEY_PUSH2", "isPoc":true,
  "sessionPhase":"NON_TRADING_DAY", "calendarCovered":true,
  "sourceHealth":{"quotes":{"sourceKey":"EASTMONEY_PUSH2_QUOTE","degraded":false,"degradedSince":null,
      "lastAttemptAt":"2026-12-25T14:59:00.000+08:00","lastSuccessAt":"2026-12-25T14:59:00.000+08:00",
      "consecutiveFailures":0,"lastErrorCode":null,"lastErrorMsg":null,"lastOkMeta":{}}},
  "coverage":{"mode":"STOCK_ONLY","uncoveredCodes":["159915","510300","510500","510880","511010","512880","518880"]},
  "notice":"行情来源为公开 POC（EASTMONEY_PUSH2，isPoc=true），非交易所实时授权，无 SLA；数据年龄以 quoteTime 为准；不构成投资建议。",
  "items":[{
    "code":"600000","name":"浦发银行","market":"SSE","assetType":"STOCK","inScope":true,
    "sources":["HOLDING"], "holdings":[{…}], "manual":null, "thresholds":{…},
    "snapshot":{ "eventId":"MQ-…","price":"10.9000","prevClose":"10.8100","changePct":"0.8300",
       "volume":401138,"volumeUnit":"LOT","amount":"438503617.00","high":"11.0000","low":"10.8100",
       "limitUp":"11.8900","limitDown":"9.7300","halted":null,"quoteTime":"2026-12-25T16:11:51.000+08:00",
       "fetchedAt":"2026-12-25T16:12:02.000+08:00","tradeDate":"2026-12-25","source":"EASTMONEY_PUSH2",
       "isPoc":true,"staleAtFetch":false,"staleAtFetchReason":null,"visibleAt":"2026-12-25T16:12:03.000+08:00",
       "receivedAt":"2026-12-25T16:12:02.100+08:00","isReplay":false },
    "dataAgeSeconds": 194762, "fetchedAgeSeconds": 194721,
    "sessionPhase":"NON_TRADING_DAY", "freshness":"CLOSED_MARKET", "stale":false, "staleReason":null
  }],
  "limit":100, "offset":0, "total":8
} }
```

- **快照选取**：`market_quote_snapshot` 中该 code、`asOf` 为 null 或 `visible_at ≤ asOf`，按 `quote_time DESC, visible_at DESC, event_id DESC` 取第 1 条作为 `snapshot`；没有 → `snapshot=null`。
- **参考时刻** `ref = asOf ?? now`；`freshness`（§5.2 总体设计）：`UNKNOWN`（`sessionPhase=UNKNOWN`）→ `UNKNOWN`；无快照 → `NO_DATA`；`sessionPhase != OPEN` → `CLOSED_MARKET`；OPEN 且（`snapshot.tradeDate != ref.date` → `STALE`/`PREV_TRADING_DAY`；`snapshot.staleAtFetch` → `STALE`/`SOURCE_MARKED_STALE`；`ref−quoteTime > staleAfter` → `STALE`/`QUOTE_TIME_OLD`；当日无 snapshot → `NO_SNAPSHOT_TODAY`（若仅有旧日快照，则 `snapshot` 仍返回旧值、`freshness=STALE`/`PREV_TRADING_DAY`））；否则 `FRESH`。`stale = freshness=="STALE"`；`staleReason` 对应 `PREV_TRADING_DAY`/`SOURCE_MARKED_STALE`/`QUOTE_TIME_OLD`/null。
- `dataAgeSeconds = max(0, ref − quoteTime)`（秒，取整）；`fetchedAgeSeconds = max(0, ref − fetchedAt)`；无快照 → null。
- `sessionPhase` 与 `calendarCovered`：`sessionAt(ref)`（同 §3.2；`today` 取 `ref` 的上海日期）；`calendarCovered=false` 时 `sessionPhase=UNKNOWN`。
- **可注入 Clock（v1.1，review B5）**：quant market 服务通过构造注入 `java.time.Clock`（默认 Spring bean `Clock.system(ZoneId.of("Asia/Shanghai"))`；测试可替换为固定 Clock）；`now`（`asOf` 未来校验、`sessionAt(ref)`、`dataAgeSeconds`/`fetchedAgeSeconds`、summary 当前时刻）统一取 `clock.instant()` 转 Asia/Shanghai，不在 service 内散落 `LocalDateTime.now()`。单测可注入固定 Clock（如 2027-01-04，> 日历 max 2026-12-31；或 2026-12-27 09:45 等）验证「日历未覆盖 → UNKNOWN」「asOf 未来拒绝」边界，不改系统时间/不改 `market_calendar` 数据。
- `asOf` 未来（> now+60s，now 来自注入 Clock）→ 1000 `asOf 不能晚于当前时间 + 60s`（同 B1）。
- 只读取/返回有效范围代码（当前），不返回全市场；`code` 过滤到范围外 → 空数组。
- **顶层 POC 标识（v1.1，AC-14）**：`data.source="EASTMONEY_PUSH2"`、`data.isPoc=true`、`data.notice`（非交易所实时/POC 声明）**必须返回**（即使 items 为空/错误也由成功响应带出）；与 `snapshot.source/isPoc` 冗余但用于字段扫描断言。

### 7.5 `GET /quant/market/summary`

不带 asOf（当前快照；当前无 asOf 参数）。响应：

```json
{ "resultCode":0, "data": {
 "generatedAt":"2026-12-27T10:00:05.000+08:00", "sessionPhase":"NON_TRADING_DAY", "calendarCovered":true,
 "source":"EASTMONEY_PUSH2+CNINFO", "isPoc":true,
 "watchlist":{"holdingCodes":8,"manualCodes":0,"effectiveCodes":8},
 "quotes":{"withSnapshot":8,"stale":0,"noSnapshotToday":0,"noData":0},
 "sourceHealth":{"quotes":{…同上…},"announcements":{"sourceKey":"CNINFO_ANNOUNCEMENT","degraded":false,…}},
 "alerts":{"active":2,"bySeverity":{"CRITICAL":0,"HIGH":1,"MEDIUM":1,"LOW":0},"overdue":0},
 "announcements":{"pendingReview":0,"reviewed":5,"misassociated":0,"notLinked":3,
                  "coverage":"STOCK_ONLY","uncoveredCodes":["159915","510300",…]},
 "notice":"行情来源为公开 POC（非交易所实时授权）；不构成投资建议。"
} }
```

- `alerts`：`realtime_alert` 中 `rule family=MARKET_QUOTE` 且 `has_live_occurrence=1` 的告警：`active`=非终态（8 态同 B1）；`bySeverity`；`overdue`=非终态且 `due_at<now`；**不含纯 REPLAY 告警**（同 B1 默认可见性）。若 `rule family` 查不到规则（数据异常）按 0。
- `announcements`：对 `announcement_event` 计数（按 `review_status`）；`notLinked`=`NOT_LINKED`；`pendingReview`=`PENDING_REVIEW`；`uncoveredCodes`=当前有效范围里无公告覆盖的代码（ETF 等；来自 coverage 计算，同 §7.4）。
- `quotes.stale`=按当前时刻/会话实时 `freshness==STALE` 的代码数；`withSnapshot`=有快照的代码数；`noSnapshotToday`=今日开放但无当日快照；`noData`=无任何快照。
- `sourceHealth`：直接读 `market_data_source_state`（`lastOkMeta` 解析为 JSON 对象）；没有行 → null 字段并 `degraded=false`? 用 null 并 `present=false`。
- **顶层 POC 标识（v1.1，AC-14）**：`isPoc=true`（含行情 POC 与公告公开源）、`source="EASTMONEY_PUSH2+CNINFO"`（合并标识；分来源见 `sourceHealth.quotes.sourceKey`/`announcements.sourceKey`）、`notice` 必返；字段扫描断言。
- 失败：任一子查询失败 → 1000（不部分降级）。

### 7.6 B1 告警 API 的 `family` 扩展与复用

- `GET /quant/realtime/alerts` 新增可选 `family`（CSV）。例：`GET /quant/realtime/alerts?family=MARKET_QUOTE&status=OPEN&severity=HIGH,MEDIUM&limit=20&offset=0`。响应/字段/排序/分页/`allowedActions` 同 B1 列表项（`family` 字段已存在）。`family` 非空时 legacy 段不返回（legacy 无 family）。
- `GET /quant/realtime/alerts/summary?family=MARKET_QUOTE`：返回 `realtime` 计数与 `byRule` 只含匹配 family；`legacy` 三计数为 0；回显 `"family":"MARKET_QUOTE"`（未传时 `family:null`）。
- `GET /quant/realtime/alerts/{alertId}`：无需改；`ruleName`/`family`/`allowedActions` 由 B1 现有逻辑解析（B2 规则在 `alert_rule` 中，`AlertMapper.listRules` 全表返回）。
- `POST /quant/realtime/alerts/{alertId}/dispositions`：B1 原接口（动作矩阵/权限/复核/覆盖/抑制/幂等）；B2 不新增动作。B2 规则 `close_requires_second_review=0` 影响的是该告警的 `REQUEST_CLOSE` 是否直接终态（B1 代码按 rule 行判定）。
- market 告警的 `subjectType`=`SECURITY`/`POSITION`、`subjectId` 与 `code`/`accountId` 已填；`expected/actual/actualImpact/potentialImpact` 见 §5；`dataCutoff=detected_at`；`occurrenceCount/reopenCount` 等由 B1 sink 维护。
- `/quant/realtime/rules` 返回全部（含 MARKET_QUOTE，可加 `family` 过滤）；`/eval-skips` 可查 B2 的 skip（ruleCode 过滤同 B1）。

### 7.7 `GET /quant/market/alerts/{alertId}/evidence`

- 仅接受 `realtime_alert` 且其规则 `family=MARKET_QUOTE` 的 `alertId`；否则 → 1000 `该告警不是行情异动告警，请使用 /quant/realtime/alerts/{id}/evidence` 或 `告警不存在: <id>`。
- 参数：`asOf`（可选，§7.11）；`occurrenceLimit` 默认 20（1–100）。

```json
{ "resultCode":0, "data": {
  "alertId":"ALT-…", "alertKey":"ALT-…", "family":"MARKET_QUOTE",
  "rule":{"ruleCode":"POSITION_STOP_LOSS","ruleVersion":"1.0","ruleName":"触及持仓止损线",
          "family":"MARKET_QUOTE","severity":"HIGH","params":{…}},
  "shared": false,
  "occurrences":[{ "occurrenceId":"AOC-…","ruleCode":"POSITION_STOP_LOSS","occurrenceKey":"POSITION_STOP_LOSS@1.0|QB:SIM-001:600000:…",
      "eventId":"MQ-…","occurredAt":"…","publishedAt":"…","receivedAt":"…","detectedAt":"…","visibleAt":"…",
      "windowStart":"…","windowEnd":"…","isReplay":false,"lateArrival":false,
      "observed":{"domain":"MARKET_QUOTE","quote":{…},"scope":{…},"positions":[{…}],"threshold":{…},"bucket":{…}} }],
  "quotes":[ { "eventId":"MQ-…","code":"600000",
      "snapshot":{…同 §7.4 snapshot…},
      "canonical":{"eventId":"MQ-…","type":"MARKET.QUOTE_SNAPSHOT","source":"market-collector",
                   "occurredAt":"…","receivedAt":"…","visibleAt":"…","topic":"market-quote","partition":0,"offset":123} | null,
      "canonicalMissing":false, "missing":[] } ],
  "scopeAtEval": { "inScope":true,"holding":true,"manual":false,"holdingAccounts":["SIM-001"], "manualThresholds": null },
  "positionsAtEval":[{ "accountId":"SIM-001","qtyTotal":600,"qtyAvailable":600,"costPrice":"10.580000" }],
  "current": { "holdings":[…当前持仓…],"manual":{…}|null,"thresholds":{…} } | null,
  "dispositions":[{ "seq":…,"action":"CREATED","operator":"system","toStatus":"OPEN","createdAt":"…" }, …],
  "suppressions":[…],
  "missing":[], "notes":["行情来源为公开 POC（EASTMONEY_PUSH2，isPoc=true），非交易所实时；数据年龄以 quoteTime 为准；observed 为评估时观测。"],
  "dataAsOf":"…", "evidenceAsOf":"…", "asOf":null, "generatedAt":"…"
} }
```

- `asOf` 语义：`occurrences` 按 `visible_at ≤ asOf`；`quotes` 的 snapshot/canonical 按 `visible_at ≤ asOf`（canonical 不存在 → `canonicalMissing=true` + missing 注记）；`dispositions` 按 `created_at ≤ asOf`；`asOf≠null` 时 `current=null`（不把当前状态伪装为当时）。**告警状态/计数 as-of 以 B1 详情 `GET /quant/realtime/alerts/{id}?asOf=` 为准**（本证据接口不重算 alert 状态）。未来 asOf → 1000。
- `scopeAtEval`/`positionsAtEval` 取最新一条 occurrence 的 `observed`；没有 occurrence → null。缺失字段 `null` 并列入 `missing[]`（不编造）。
- 不出现情绪/预测字段。

### 7.8 公告列表 / 摘要 / 详情

**`GET /quant/market/announcements`** 响应顶层：`generatedAt, limit, offset, total, source:"CNINFO", isPoc:true, notice`（列表项见下）。参数：`status`（CSV：`PENDING_REVIEW,REVIEWED,MISASSOCIATED,NOT_LINKED`；缺省=`PENDING_REVIEW,REVIEWED,MISASSOCIATED`（有 link 的）；`includeUnlinked=true` 等价于加 `NOT_LINKED`）；`code`（关联代码，精确）；`from`/`to`（`published_at` 范围 `[from,to)`）；`limit` 默认 20（1–100）、`offset` 默认 0；排序 `published_at DESC, announcement_key ASC`；`total` 真实 COUNT。

ListItem：`announcementKey, source, sourceAnnouncementId, title, url, pdfUrl, publishedAt, publishedAtPrecision, latestFetchedAt, firstVisibleAt, revisionNo, latestContentHash, category, categoryMethod, reviewStatus, pendingSince, reviewedBy, reviewedAt, reviewNote, codes[], linkCount, linkedCodes[]`。

- `linkCount` = ACTIVE link 数（SQL/子查询；`linkedCodes` = ACTIVE code 数组）；`reviewStatus` 当前值；`pendingSince` 仅 PENDING_REVIEW 有意义。
- 缺省不返回 `NOT_LINKED`（无关联）公告；`includeUnlinked=true` 或 `status=NOT_LINKED` 要显式加。

**`GET /quant/market/announcements/summary`**：`{generatedAt, source:"CNINFO", isPoc:true, notice, pendingReview, reviewed, misassociated, notLinked, coverage:{mode:"STOCK_ONLY", uncoveredCodes:[…]}}`；计数为全表当前值（不按 code 过滤；如需要可按 `status`）。真 COUNT。

**`GET /quant/market/announcements/{announcementKey}`**：

```json
{ "resultCode":0, "data": {
  "announcementKey":"ANN-…", "source":"CNINFO", "isPoc":true, "sourceAnnouncementId":"1224905574",
  "title":"…", "url":"http://www.cninfo.com.cn/new/disclosure/detail?…", "pdfUrl":"http://static.cninfo.com.cn/finalpage/…PDF",
  "publishedAt":"2025-12-30T00:00:00.000+08:00", "publishedAtPrecision":"DATE",
  "latestFetchedAt":"2026-12-27T09:00:01.000+08:00", "firstVisibleAt":"2026-12-27T09:00:02.000+08:00",
  "firstFetchedAt":"2026-12-27T09:00:01.000+08:00", "revisionNo":1, "latestContentHash":"…",
  "category":"REGULATORY", "categoryMethod":"KEYWORD_V1", "categoryRuleVersion":"1.0", "excerpt":null,
  "codes":["600000"], "unmappedCodes":[],
  "reviewStatus":"PENDING_REVIEW", "pendingSince":"2026-12-27T09:00:02.000+08:00",
  "reviewedBy":null, "reviewedAt":null, "reviewNote":null,
  "links":[{ "code":"600000","name":"浦发银行","market":"SSE","linkStatus":"ACTIVE","linkRole":"HOLDING",
      "linkedAt":"2026-12-27T09:00:02.000+08:00","why":"持有：SIM-001 600 股；组合 PF-001",
      "holdings":[{"accountId":"SIM-001","accountName":"模拟账户01","qtyTotal":600,"qtyAvailable":600,
          "costPrice":"10.580000","portfolioIds":["PF-001","PF-PAPER"],"portfolioItemIds":["PF-001"],
          "marketValue":"6540.00","weightPct":"0.1234","weightBasis":"EQUITY=cash_total+Σ(qty×最新快照价)","weightNullReason":null,
          "priceUsed":"10.9000","priceQuoteTime":"2026-12-25T16:11:51.000+08:00","priceSource":"EASTMONEY_PUSH2","priceStale":false}],
      "watch":null,
      "misassociatedBy":null,"misassociatedAt":null,"misassociatedReason":null }],
  "inferences":[],
  "inferenceNotice":"第一版不做影响判断、情绪分数、涨跌预测或目标价；本栏为空。",
  "evidence":{"quoteContext":[{"code":"600000","snapshot":{…},"freshness":"CLOSED_MARKET","note":"相关性不代表因果"}],
              "sectorComparison":null,"sectorComparisonUnavailableReason":"行业数据将在 PHASE3-07 接入",
              "disclaimer":"相关性不代表因果；不构成投资建议"},
  "actions":[
    {"action":"OPEN_ORIGINAL","allowed":true,"reason":null,"method":"LINK","url":"http://www.cninfo.com.cn/…"},
    {"action":"MARK_REVIEWED","allowed":true,"reason":null},{"action":"MARK_MISASSOCIATED","allowed":true,"reason":null},
    {"action":"ADD_TO_WATCHLIST","allowed":false,"reason":"需要权限 WATCHLIST_MANAGE 或已手工关注"},
    {"action":"CREATE_DECISION_DRAFT","allowed":false,"reason":"PHASE3-06 提供"}],
  "reviews":[{ "seq":1,"actionId":"ANR-…","action":"MARK_REVIEWED","code":null,"operator":"admin",
               "note":"已阅读原文","reason":null,"fromStatus":"PENDING_REVIEW","toStatus":"REVIEWED","createdAt":"…" }],
  "revisions":[{ "revisionNo":1,"contentHash":"…","title":"…","fetchedAt":"…","visibleAt":"…","eventId":"ANN-…" }],
  "generatedAt":"…", "notice":"公告来源为巨潮资讯网公开查询（CNINFO）；第一版只覆盖沪深股票；不构成投资建议。"
} }
```

- `evidence.quoteContext`：每个 link code 使用**当前**（非 asOf）最新快照（§7.4 取法），带 `freshness/stale/dataAgeSeconds`；无快照 → `snapshot=null` + 原因（不编造）。不展示行业/历史同类事件对照（`sectorComparison=null`）。
- `actions` 由后端按状态/角色计算（`permissions` 也可同 B1 一样给出布尔组）；`OPEN_ORIGINAL` 恒 allowed（url 存在）；`MARK_REVIEWED`/`MARK_MISASSOCIATED` allowed 当 `ANNOUNCEMENT_REVIEW` 且有该状态条件；`REOPEN_REVIEW` 在 REVIEWED/MISASSOCIATED 时作为 action 列出（`allowed` 视权限）；`ADD_TO_WATCHLIST` allowed 当 `WATCHLIST_MANAGE` 且存在无手工行的 link code（只用其中一个 code 调用 watchlist PUT）；`CREATE_DECISION_DRAFT` 恒 false。
- 未知 announcementKey → 1000 `未知公告: <key>`。
- `unmappedCodes` = `codes` 中不在 `market_instrument` 或非 STOCK/非 SSE、SZSE 的代码；仍在 `codes` 中展示。
- 无 `sentimentScore`/`targetPrice`/`forecast`/方向 字段。
- **顶层 POC 标识（v1.1，AC-14）**：公告详情顶层 `source="CNINFO"`、`isPoc=true`、`notice` 必须返回；字段扫描断言（不能用「没有情绪字段」代替「有 POC 字段」）。

### 7.9 `POST /quant/market/announcements/{announcementKey}/review-actions`

请求体：

```json
{"action":"MARK_MISASSOCIATED","requestId":"0e8f7b9c-1f2d-4b6a-9c0d-8e7f6a5b4c3d","code":"600000","reason":"公告涉及的是另一家公司，代码不相关","note":"复核备注"}
```

| 字段 | 必填 | 说明 |
|---|---|---|
| `action` | 是 | `MARK_REVIEWED` / `MARK_MISASSOCIATED` / `REOPEN_REVIEW` |
| `requestId` | 是 | 客户端 UUID，≤64；`(announcement_key, request_id)` 唯一；重复返回原结果（`idempotent=true`） |
| `code` | `MARK_MISASSOCIATED` 必填 | 必须是该公告 ACTIVE link；否则 1000 `公告未关联该代码: <code>` |
| `reason` | `MARK_MISASSOCIATED`、`REOPEN_REVIEW` 必填；其他可选 | ≤500 |
| `note` | 可选 | ≤500 |

- 状态前置：`MARK_REVIEWED`/`MARK_MISASSOCIATED` 仅 `PENDING_REVIEW`；`REOPEN_REVIEW` 仅 `REVIEWED`/`MISASSOCIATED`；其他 → 1000 `当前状态 <S> 不允许动作 <ACTION>`；`NOT_LINKED` → 1000 `公告未关联任何持仓/关注，不能复核: <key>`。
- 效果：§7.8/总体设计 §7.4。`MARK_MISASSOCIATED`：该 link `MISASSOCIATED` + misassociated 字段；公告 `MISASSOCIATED`；`reviewed_by/at` = operator/now；`REOPEN_REVIEW`：公告 `PENDING_REVIEW`、清 reviewed 字段、pending_since=now，**仅当前有效范围内被标 MISASSOCIATED 的 link 恢复 ACTIVE 并清 misassociated_*（out-of-scope 旧 link 保留原状态）**；`MARK_REVIEWED`：`REVIEWED`、reviewed_by/at、review_note=note。**新 revision 不自动恢复 MISASSOCIATED；新 link（同 hash 新 code / 新加入关注）→ PENDING_REVIEW 并清 reviewed 字段（§4.7）。**
- 事务：`@Transactional`；`SELECT … FROM announcement_event WHERE announcement_key=? FOR UPDATE`；先查 `announcement_review_action WHERE announcement_key=? AND request_id=?`（命中 → 直接返回原 action + `idempotent:true`，不校验新 body）；再校验状态与 action；插入 action（`seq` 自增，`state_after_json`）；更新 event/link；写 `audit_log` 镜像；提交。`requestId` 唯一键冲突（并发重复）→ 捕获 duplicate-key（仅 1062）后重读原 action 返回（idempotent:true），不重复写。其它 SQL 错误回滚并 1000。

响应：

```json
{ "resultCode":0, "data": {
  "announcementKey":"ANN-…", "action":"MARK_MISASSOCIATED", "actionId":"ANR-…", "seq":12, "idempotent":false,
  "reviewStatus":"MISASSOCIATED", "pendingSince":null, "reviewedBy":"admin", "reviewedAt":"…", "reviewNote":"复核备注",
  "code":"600000", "linkStatus":"MISASSOCIATED",
  "stateAfter":{"reviewStatus":"MISASSOCIATED","reviewedBy":"admin","reviewedAt":"…","reviewNote":"…",
                 "pendingSince":null,"linkStatuses":{"600000":"MISASSOCIATED"}}
} }
```

- 幂等重复请求：`idempotent=true`，其余字段为原动作（actionId/seq/reviewStatus/stateAfter）原值；不再写 action/audit。
- 状态非法/权限不足/缺 header/未知 key → 1000 且无副作用。

### 7.10 错误文案（示例）

- `无权限: 需要权限 ALERT_VIEW（请重新登录以刷新权限）` / `…WATCHLIST_MANAGE…` / `…ANNOUNCEMENT_REVIEW…`
- `缺少 X-User-Name`、`代码不存在: 999999`、`阈值不合法：alertBelowPrice 必须小于 alertAbovePrice`、`changePctAbs 必须在 (0,50] 内`、`note 过长（最多 500）`
- `未知公告: <key>`、`公告未关联任何持仓/关注，不能复核: <key>`、`当前状态 REVIEWED 不允许动作 MARK_REVIEWED`、`公告未关联该代码: <code>`、`MARK_MISASSOCIATED 必须填写 reason`、`REOPEN_REVIEW 必须填写 reason`、`requestId 不能为空`
- `告警不存在: <id>`、`该告警不是行情异动告警，请使用 /quant/realtime/alerts/{id}/evidence`、`未知 family: X`、`asOf 不能晚于当前时间 + 60s`、`asOf 格式非法`
- `limit 必须在 1–500`（watchlist/quotes）/`1–100`（announcements/alerts）、`offset 不能为负`、`status 非法: X`、`code 格式非法: X`

### 7.11 `asOf` 语义（只读）

- `GET /quant/market/quotes?asOf=…`：快照按 `visible_at ≤ asOf` 取（仍取 `quote_time` 最新一条）；`ref=asOf` 计算 `sessionPhase/freshness/dataAgeSeconds/fetchedAgeSeconds/stale`（会话由 `sessionAt(asOf)` 计算；`today` 为 asOf 的上海日期）；`generatedAt` 为 now；`asOf` 回显。
- `GET /quant/market/alerts/{id}/evidence?asOf=…`：§7.7 所述过滤；`current=null`。告警状态/计数的 asOf 用 B1 详情接口（`/quant/realtime/alerts/{id}?asOf=…`，B1 既有）。
- `asOf` 未来（`> now+60s`，now 来自注入 Clock，见 §7.4）→ 1000；格式非法 → 1000；`asOf` 过去任意早 → 返回空/无快照（不伪造）。
- 公告、watchlist、`/quant/market/summary` v1 **不支持** `asOf`（传了忽略或 1000 按实现约定；文档写不支持，避免误用）；其数据带 `firstVisibleAt/fetchedAt/publishedAt`。

---

## 八、权限、审计、幂等与并发

### 8.1 权限清单与执行

| 权限 | 使用端点/动作 | 默认授予（§2.10） | 校验方式 |
|---|---|---|---|
| `ALERT_VIEW`（B1 既有） | 所有 `/quant/market/**` 读；B1 告警读 | ADMIN、AUDITOR、TRADER（phase41） | `AlertPermission.require(roles, ALERT_VIEW)` |
| `ALERT_DISPOSE` / `ALERT_CLOSE_REVIEW` / `RISK_OVERRIDE`（B1 既有） | market 告警处置（B1 API） | 同 B1 | B1 原逻辑 |
| `WATCHLIST_MANAGE`（新） | `PUT`/`DELETE /quant/market/watchlist/{code}` | ADMIN、AUDITOR | `MarketPermission.require(roles, WATCHLIST_MANAGE)` |
| `ANNOUNCEMENT_REVIEW`（新） | `POST …/announcements/{key}/review-actions` | ADMIN、AUDITOR | `MarketPermission.require(roles, ANNOUNCEMENT_REVIEW)` |

- `MarketPermission` 与 B1 `AlertPermission` 同实现风格（`has(roles, perm)` 按逗号分隔精确匹配；缺权限抛 `BizException(BIZ_ERROR, "无权限: 需要权限 " + perm + "（请重新登录以刷新权限）")` → 1000）。
- `X-User-Name`：写接口必填（缺 → 1000 `缺少 X-User-Name`）；`X-User-Roles` 缺失按无权限处理；读接口不要求 name。
- `allowedActions` 在公告详情由后端按角色/状态计算（§7.8）；即使前端绕过，写接口仍按状态/权限校验并返回 1000。
- 缺权限/非法状态/非法参数 → 1000 且**不改数据**；权限检查在任何 DB 写之前。

### 8.2 `audit_log` 镜像（新行，不 UPDATE/DELETE）

| operation | entity_type | entity_id | detail（≤500，截断） |
|---|---|---|---|
| `MARKET_WATCHLIST_UPSERT` | `MARKET_WATCH_ITEM` | code | `{"alertBelowPrice":…,"alertAbovePrice":…,"changePctAbs":…,"note":"…","created":true\|false}` |
| `MARKET_WATCHLIST_DELETE` | `MARKET_WATCH_ITEM` | code | `{"deleted":true\|false}` |
| `ANNOUNCEMENT_MARK_REVIEWED` | `ANNOUNCEMENT` | announcement_key | `{"action":"MARK_REVIEWED","requestId":"…","note":"…"}` |
| `ANNOUNCEMENT_MARK_MISASSOCIATED` | `ANNOUNCEMENT` | announcement_key | `{"action":"MARK_MISASSOCIATED","code":"600000","reason":"…","requestId":"…"}` |
| `ANNOUNCEMENT_REOPEN_REVIEW` | `ANNOUNCEMENT` | announcement_key | `{"action":"REOPEN_REVIEW","reason":"…","requestId":"…"}` |

- `operator`=`X-User-Name`，`create_time` 默认当前；与业务写同一事务（失败回滚）。只镜像写操作，读不写。
- B2 的告警处置审计仍由 B1 `AlertDispositionService` 写（`ALERT_*`，不改）。

### 8.3 幂等、事务与并发

| 写操作 | 幂等键 | 事务/并发 | 重复行为 |
|---|---|---|---|
| `PUT watchlist/{code}` | PK `code`（upsert） | 单条 upsert + audit_log 同事务 | 重复同 body：仍一条行，更新时间；不重复审计豁免（可多一条 audit 记录，属正常请求） |
| `DELETE watchlist/{code}` | PK `code` | delete + audit_log 同事务 | 已删 → `deleted=false` 200 |
| `POST review-actions` | UNIQUE `(announcement_key, request_id)` | `@Transactional` + `SELECT … FOR UPDATE` 公告行；先查 requestId 命中直接返回原结果（不查新 body）；插 action（seq/state_after_json）+ 更新 event/link + audit_log 同事务；并发 duplicate-key 仅 1062 捕获后重读返回 idempotent；其他错误回滚 | 重复 requestId：`idempotent=true`，原 action 字段；不新增 action/audit |
| Flink announcement upsert | `announcement_key` 唯一；`announcement_revision(announcement_key,content_hash)` 唯一；`announcement_event_stock` PK | `FOR UPDATE` 公告行 + 事务 | 同 hash 事件无新增 revision；重复建 link 唯一键幂等（只 1062） |
| Flink quote snapshot/occurrence/alert | snapshot PK event_id；`alert_occurrence.occurrence_key` 唯一；B1 sink 其余唯一键 | 每 hit 一个事务（B1 `AlertSinkCore`）；snapshot 单语句 | duplicate-key 吸收；其它错误抛出回滚 |
| canonical/DLQ | `stream_event_record.event_id` + `(topic,partition,offset)`；DLQ 唯一键 | helper 内 | 同 hash duplicate；不同 hash 进 DLQ 不覆盖原行 |

- 事务里的 `state_after_json`（复核动作）与 `alert_disposition.state_after_json`（B1）分开，不混用。
- 禁止 `INSERT IGNORE` 吞所有错误；`ON DUPLICATE KEY UPDATE` 只对明确幂等键且在事务内；duplicate-key 判定用 MySQL 1062 / 影响行 0（同 B1 约定）。
- 并发：Flink parallelism=1；quant review 用行锁 `FOR UPDATE` 串行；watchlist upsert 并发由 PK 保证最后写者胜（无版本号；POC 可接受；`updated_at/updated_by` 记录）。

### 8.4 数据范围

- 沿用 B1：`ALERT_VIEW` 即全量可见（所有账户/关注列表），**没有账户级数据隔离/用户级关注列表**；关注范围是全局共享的设置。已在总体设计 §16 列为限制/未决；不假称已隔离。

---

## 九、运维脚本、配置、Compose、健康检查与回退

### 9.1 `scripts/market-ops.sh`（配套 `scripts/market_ops.py`）

原则同 B0/B1：`set -euo pipefail`、仓库根定位、`docker compose`/`docker exec`、不硬编码新密码（`MYSQL_CONTAINER/MYSQL_USER/MYSQL_PASS` 可用 env）、写账本带 `--triggered-by`（默认 `$USER`）、失败非 0、不静默。`market_ops.py` 用 `docker exec hakira_ledger_mysql mysql -N -B` 做只读 SQL（`FLINK_REST_URL` 默认 `http://127.0.0.1:18081` 同 B0/B1 实际）。

| 子命令 | 关键实现 |
|---|---|
| `market-up [--savepoint <path>] [--start-policy latest\|earliest] [--triggered-by <u>]` | ① `market-reconcile-runs` 收口旧 LIVE；② `curl $FLINK_REST_URL/jobs/overview` 查是否有 `b2-stream-market-review` RUNNING（有则打印退出 0）；③ `docker exec hakira_ledger_flink_jobmanager flink run -d -m flink-jobmanager:8081 -c com.hakira.ledger.flink.market.job.MarketReviewJob /opt/flink/hakira-ledger-flink/target/hakira-ledger-flink-job.jar --mode LIVE --startPolicy … --triggeredBy … [--savepoint …]`；④ 轮询 `stream_job_run` 新 attempt RUNNING（≤30s）并打印 runId。 |
| `market-status` | Flink REST 作业/checkpoint；`stream_job_run` 最近 3 attempt（job_code=STREAM_MARKET_REVIEW）；近 24h 快照/告警/公告计数（只读 SQL）。 |
| `market-cancel [--savepoint]` | 取 REST jobId → `flink cancel [-s /flink/savepoints/snap-<ts>] <jobId>` → 轮询 CANCELED → `market-reconcile-runs --run-id <runId>`；打印 savepoint 路径。 |
| `market-replay --from <json> --to <json> [--replay-key <key>]` | 前台 attached `flink run -m flink-jobmanager:8081 -c …MarketReviewJob …jar --mode REPLAY --replayKey <key> --startOffsets <from> --endOffsets <to> --triggeredBy …`；不带 `-d`；透传退出码；完成后兜底 `market-reconcile-runs`。`--from/--to` 格式同 B0（`{"market-quote":[{"partition":0,"offset":100}]}`；to exclusive）。 |
| `market-reconcile-runs [--run-id] [--stale-seconds 120]` | 只扫 `job_code='STREAM_MARKET_REVIEW' AND status IN ('RUNNING','PENDING')`：读 `flink_job_id` 查 REST `/jobs/{jid}`：FINISHED→SUCCESS、FAILED→FAILED(`FLINK_JOB_FAILED`)、CANCELED→CANCELLED（写 finished_at）；REST 不可达/查无此 job 且心跳早于 now−stale → FAILED(`HEARTBEAT_TIMEOUT`)；PENDING 超时同 FAILED；**只改 RUNNING（或超时 PENDING）行**，不把 FAILED 改 CANCELLED。 |
| `source-status` | 读 `market_data_source_state` 打印 source_key/last_attempt/last_success/consecutive_failures/degraded/degraded_since/last_error/last_ok_meta；加近 24h 快照/公告/待复核计数（只读）。 |
| `watchlist-dump [--source HOLDING\|MANUAL]` | 打印有效范围（持仓∪手工 enabled）及阈值（只读 SQL：同 §3 范围 SQL + watch item）。 |
| `dlq-list [--limit 50]` | `SELECT dlq_id,topic,partition_no,kafka_offset,event_id,reason_code,status,first_seen_at FROM stream_dlq_event WHERE topic IN ('market-quote','announcement-events') AND status='OPEN' ORDER BY dlq_id DESC LIMIT ?`（只读）。 |
| `rule-list [--enabled]` | `SELECT rule_code,rule_version,rule_name,severity,dedupe_window_minutes,reopen_policy,due_minutes,enabled FROM alert_rule WHERE family='MARKET_QUOTE'`（只读）。 |

- 复用：`realtime-ops.sh outbox-retry`（B1，通用）、`bigdata-ops.sh resolve-dlq --dlq-id … --reason …`（B0，通用）用于 B2 的 outbox 重试/DLQ 处理；不复制。
- 不自动调度（PHASE3-10 A3）；可由宿主 cron 调 `market-up`/`market-reconcile-runs` 并带 `--triggered-by`。

### 9.2 环境变量与配置

| 变量 / 配置 | 用于 | 默认 / 说明 |
|---|---|---|
| `KAFKA_BOOTSTRAP_SERVERS` | collector（新增）、quant（B1 已有） | compose `kafka:9092`；quant 本地默认 `localhost:29092` |
| `WATCH_ENABLED` / `WATCH_QUOTE_ENABLED` / `WATCH_ANNOUNCEMENT_ENABLED` | collector | `1`/`1`/`1` |
| `WATCH_QUOTE_POLL_SECONDS` / `WATCH_QUOTE_REQUEST_INTERVAL_MS` | collector | `60` / `500` |
| `WATCH_QUOTE_CONCURRENCY` | collector | `8`（1–32，默认 8 并发 worker） |
| `WATCH_ANNOUNCEMENT_POLL_SECONDS` / `WATCH_ANNOUNCEMENT_REQUEST_INTERVAL_MS` | collector | `600` / `1000` |
| `WATCH_ANNOUNCEMENT_WINDOW_START` / `WATCH_ANNOUNCEMENT_WINDOW_END` | collector | `07:00` / `23:30` |
| `WATCH_ANNOUNCEMENT_LOOKBACK_DAYS` / `WATCH_ANNOUNCEMENT_PAGE_CAP` | collector | `7` / `5` |
| `WATCH_HTTP_TIMEOUT_SECONDS` / `WATCH_MAX_BACKOFF_SECONDS` | collector | `10` / `1800` |
| `MARKET_QUOTE_STALE_AFTER_SECONDS` | collector + quant | `300`；quant `application.yml: market.quote-stale-after-seconds: ${MARKET_QUOTE_STALE_AFTER_SECONDS:300}`（同一默认，采集与 API 一致） |
| `HAKIRA_DB_URL/USER/PASSWORD` | Flink 作业 | 复用 B0/B1（含 `useSSL=false&serverTimezone=Asia/Shanghai`） |
| `CHECKPOINT_DIR` / `TZ` | Flink | `file:///flink/checkpoint` / `Asia/Shanghai` |

- 无新密码；`data-collector` 的 `MARKET_DB_*` 沿用现有 compose 值。

### 9.3 docker-compose 变更（不新增服务）

- `collector.environment` 增加：

```yaml
KAFKA_BOOTSTRAP_SERVERS: kafka:9092
WATCH_ENABLED: "${WATCH_ENABLED:-1}"
WATCH_QUOTE_ENABLED: "${WATCH_QUOTE_ENABLED:-1}"
WATCH_ANNOUNCEMENT_ENABLED: "${WATCH_ANNOUNCEMENT_ENABLED:-1}"
WATCH_QUOTE_POLL_SECONDS: "60"
WATCH_QUOTE_REQUEST_INTERVAL_MS: "500"
WATCH_QUOTE_CONCURRENCY: "8"
MARKET_QUOTE_STALE_AFTER_SECONDS: "300"
WATCH_ANNOUNCEMENT_POLL_SECONDS: "600"
WATCH_ANNOUNCEMENT_REQUEST_INTERVAL_MS: "1000"
WATCH_ANNOUNCEMENT_WINDOW_START: "07:00"
WATCH_ANNOUNCEMENT_WINDOW_END: "23:30"
WATCH_ANNOUNCEMENT_LOOKBACK_DAYS: "7"
WATCH_ANNOUNCEMENT_PAGE_CAP: "5"
WATCH_HTTP_TIMEOUT_SECONDS: "10"
WATCH_MAX_BACKOFF_SECONDS: "1800"
```

- `quant.environment` 增加 `MARKET_QUOTE_STALE_AFTER_SECONDS: "300"`；`quant` 已有 `KAFKA_BOOTSTRAP_SERVERS`（B1）。
- **需重建 `collector` 镜像**（`requirements.txt` 加 kafka-python）：`docker compose build collector && docker compose up -d --no-deps collector`；quant 重建/重启同现有方式（`docker compose up -d --no-deps quant`，如镜像内构建 jar 需按仓库现有流程）。
- 不新增 service/volume/network/topic/分区/保留；常驻容器仍 17；不启 Spark。

### 9.4 `scripts/docker-healthcheck.py` 扩展（只读、会话感知）

1. 容器仍 17 running（既有逻辑）；Flink JM/TM 既有检查；B0 `b0-stream-ingest-normalize`、B1 `b1-stream-risk-review` 仍 RUNNING。
2. `b2-stream-market-review` 在 `/jobs/overview` RUNNING；`stream_job_run`（job_code=STREAM_MARKET_REVIEW）最新 attempt RUNNING 且 `heartbeat_at` 在 120s 以内；`checkpoint_at` 300s 宽限（未产生 checkpoint 前按 started_at/heartbeat_at）。
3. 登录 admin（现有方式）拿 token：`GET /quant/market/summary` HTTP 200 且 `resultCode==0`；`GET /quant/market/quotes?limit=1` 200；`GET /quant/realtime/alerts?family=MARKET_QUOTE&limit=1` 200。
4. 来源健康（读 `market_data_source_state`，或 summary.sourceHealth）：用 API 的 `sessionPhase` 判定：
   - `sessionPhase==OPEN` 时，`EASTMONEY_PUSH2_QUOTE` 必须 `degraded=0` 且 `last_attempt_at`/`last_success_at` 不早于 `now − (3×WATCH_QUOTE_POLL_SECONDS + 60s)`；否则 FAIL（提示查 `market-ops.sh source-status`/collector 日志）。
   - `WATCH_ANNOUNCEMENT_WINDOW_START..END` 且为交易日时，`CNINFO_ANNOUNCEMENT` 必须 `degraded=0` 且 `last_attempt_at` 不早于 `now − (2×600 + 60s)`（实现按 env 默认/可配）；否则 FAIL。
   - 窗口外/非交易日 → 只 WARN（不把收盘后无请求当失败）；`sessionPhase==UNKNOWN`（日历未覆盖）→ WARN（不 FAIL）。
5. 日志扫描：近 10 分钟 `hakira_ledger_collector`、`hakira_ledger_quant`、Flink JM/TM 的 `ERROR`/`Exception:`（沿用 B0 模式；B1 已含 Flink，实现时确认 `quant` 已纳入 healthcheck 日志扫描）；`[watch-quote]`/`[watch-announce]` ERROR 计入。
6. 不新增「临时」容器；`docker compose ps` 仍 17。

- 注：健康检查仅只读；不自动重启/不写库；失败退出非 0 并打印可执行下一步（如 `market-ops.sh market-up`）。

### 9.5 回退与备份

- 功能回退：`bash scripts/market-ops.sh market-cancel` 停 B2 作业；`WATCH_ENABLED=0` 停 collector watch（`docker compose up -d --no-deps collector`）；quant 回退版本（`/quant/market/**` 仅新增，B1 既有接口仍工作）；B1 的 C1–C5 为兼容小改，回退需同版本一起回退（B1 旧版本仍能跑，因为 DB 有 B2 规则行时旧 B1 loader 会 MISMATCH——**若只回退代码不回退规则种子会失败**：回退步骤须先把 `alert_rule` 的 MARKET_QUOTE 行 `enabled=0`，或回退到含 C1 的版本）。
- 数据：新表保留（不删证据）；不 DROP 旧表/新表；如必须清空需备份并人工确认；`market_watch_item`/公告表可保留只读。
- 迁移前备份（`mysqldump hakira_ledger_dev` 相关表）按现有习惯；db-init 复跑幂等。

---

## 十、测试设计与验收命令

### 10.1 单元测试清单（新增）

**Flink（`hakira-ledger-flink/src/test/java/com/hakira/ledger/flink/market/**`）**：

| 测试类 | 覆盖 |
|---|---|
| `MarketRuleCatalogTest` | 6 条常量与 §2.9 seed 字段一致；缺行/多行/字段不一致 → `RuleCatalogMismatchException`；`B1_FAMILIES` 过滤后 B1 12 条校验仍通过（C1）；`MarketRuleCatalog.get` 未知 rule → null |
| `MarketBucketKeyTest` | 240/1440 分钟桶上海午夜对齐（08:00–12:00、12:00–16:00、00:00–24:00）；边界整点属于新桶；跨日；`occurrenceKey` 形如 `RULE@1.0\|QB:SECURITY:600000:<epoch>`、`POSITION` 的 `SIM-001:600000`；`window_start/window_end` 格式 |
| `QuoteRuleEvaluatorTest` | 6 条规则逐条阈值边界（`≤`/`≥`/严格 `<`/`>`、eps）；`WATCH_PRICE_THRESHOLD` below/above 两侧/都满足取 BELOW；`QUOTE_DAILY_MOVE` 5.0 命中、4.9999 不命中/负向/手工覆盖阈值；`QUOTE_LIMIT_REACHED` 涨停/跌停/eps/null limit；`POSITION_*` cost=0/price=null 不命中与 skip、cost 线严格小于、止损含等号、止盈含等号；`expected/actual/observed` 字段；`actualImpact` 公式/`estimated=true`；`potentialImpact=null`；title/summary；同事件多规则命中 |
| `PositionThresholdResolverTest` | item 覆盖 default；item 空→default；item enabled=0→default；无候选→不命中；多组合止损取最大 pct、止盈取最小 pct；同 pct 取 portfolioId 升序；候选列表/选中组合；pct 符号非法忽略；§2.2 实际数据：600000 → 止损 -6%/PF-PAPER，止盈 +15%/PF-001 |
| `MarketQuoteSnapshotWriterTest`（RecordingJdbc） | upsert SQL 参数/时间/`stale`/`is_replay`/`run_id`；重复 eventId 行 0 → duplicate 计数且继续评估；非 duplicate 错误抛出；`visible_at`/`received_at` 正确 |
| `MarketIngestFunctionTest` | B0 normalizer 复用；未知 type → DLQ `EVENT_TYPE_UNSUPPORTED`；信封无效/未来时间 DLQ；canonical 写入（insert/duplicate/conflict DLQ）；`ingest_run_id`=B2 run；`is_replay`；canonical duplicate 仍发下游；计数器 |
| `MarketQuoteProcessTest` | stale 快照不评估（不产生 hit，`quotesStale++`）；范围外不评估（`quotesOutOfScope++`）；scope/position lookup 异常 → `alert_eval_skip(LOOKUP_FAILED/POSITION_LOOKUP_FAILED/WATCH_ITEM_LOOKUP_FAILED)` 不误报；`QUOTE_PRICE_MISSING`/`QUOTE_CHANGE_PCT_MISSING`/`QUOTE_LIMIT_UNKNOWN`；重复 occurrence 经 sink 为 duplicate；多账户各一 hit |
| `AnnouncementLinkTest` | `announcement_key` 计算；首见事件/revision 1；同 hash 重复不新增 revision（codes 并集；**因新加入关注/新 code 补 link → PENDING_REVIEW，即便原 REVIEWED/MISASSOCIATED，并清 reviewed 字段**）；新 hash → revision+1、**仅 in-scope 且 data.codes 命中的 ACTIVE link 保持/新建；out-of-scope 旧 link 原状态不动；MISASSOCIATED 不因 revision 复活**；无 in-scope ACTIVE link 时 `MISASSOCIATED` 保持/`NOT_LINKED`；`REOPEN_REVIEW` 仅恢复 in-scope 的 MISASSOCIATED link；只按官方 code 关联（不在范围/非 STOCK/未知 code 不建 link、unmapped 不猜）；多 code 分别 link；`link_role`；holdings_json（账户/数量/成本/组合/权重/缺快照 null+原因）；`why`；`codes_json` 并集；唯一键；`is_replay`；**卖出后再 revision 旧 link 状态不变（不复活/不改写）；MISASSOCIATED 后再 revision 保持 MISASSOCIATED** |
| `MarketLeadSignTest`（复用 B1 sink） | `AlertJdbcSink` 新构造用 MarketRuleCatalog 解析 B2 rule；`AlertSinkCore` 新建/累计/重开/抑制/outbox；`has_live_occurrence`/`is_replay`；重复 occurrence duplicate；B1 旧构造仍用 RiskRuleCatalog（C3） |
| `AlertSinkSerializationTest`（v1.1） | `RuleLookup extends Serializable`；`InstantiationUtil.serializeObject/deserializeObject` 往返 B1 默认构造、3 参（Risk/Market 查找）后仍可解析规则；`env.getStreamGraph().getJobGraph()`（真实 job graph 构建）不抛 `NotSerializableException`（B1 默认与 B2 构造各一次）；捕获外部对象的 lambda 被禁止（代码审查/测试） |
| `RiskRunLedgerJobCodeTest` | `newRun` 带 `STREAM_MARKET_REVIEW` 写 job_code；旧签名默认 STREAM_RISK_REVIEW（C2）；attempt 递增；reconcile 文案 |
| `MarketDlqTest` | 行情/公告语义校验失败各 reason_code；DLQ 唯一键重复幂等；`raw_payload`/`ingest_run_id`；B0 DLQ writer 抽取不改变 B0 测试 |
| `B1CompatTest` | C1 过滤；C4 的 `family` 过滤在 service 层（可用 mock mapper）；默认无 family 行为；B1 12 条常量/规则测试仍通过 |

**quant（`hakira-ledger-quant/src/test/java/.../market/**`）**：

| 测试类 | 覆盖 |
|---|---|
| `MarketWatchlistServiceTest` | 有效范围合成（持仓+手工，qty=0/disabled 排除）；sources；thresholds 有效值；PUT 校验（代码不存在、below≥above、负价格、change 范围、note 长）；upsert 创建/更新、created_by/updated_by；DELETE deleted true/false；audit_log 镜像；缺权限/缺 X-User-Name → 1000 |
| `MarketQuoteServiceTest` | 快照选取（quote_time DESC, visible_at DESC, event_id DESC）；`asOf` 过滤；freshness 全枚举边界（OPEN 300s/301s、非 OPEN CLOSED_MARKET、周末 NON_TRADING_DAY、**注入固定 `Clock` 到 2027-01-04（> 日历 max 2026-12-31）验证 `asOf=2027-01-04` 不被 now+60s 拒且 `sessionPhase=UNKNOWN`/`calendarCovered=false`**、NO_DATA/NO_SNAPSHOT_TODAY、PREV_TRADING_DAY、SOURCE_MARKED_STALE）；dataAgeSeconds/fetchedAgeSeconds；只返回有效范围；stale 过滤；limit/total；**顶层 `source/isPoc/notice` 字段扫描** |
| `MarketSummaryServiceTest` | watchlist/quotes 计数；sourceHealth 映射；alerts 只计 MARKET_QUOTE 且 has_live_occurrence=1 非终态/overdue/bySeverity；announcements 计数；coverage unset—uncoveredCodes；空库不 500；**顶层 `source="EASTMONEY_PUSH2+CNINFO"`/`isPoc=true`/`notice` 字段扫描** |
| `MarketAnnouncementServiceTest` | 列表默认排除 NOT_LINKED/status/code/from/to/排序/真实 total；列表/summary/详情顶层 `source="CNINFO"`/`isPoc=true`/`notice` 字段扫描；summary 计数；详情 links（holdings/watch/why）、inferences=[]、无 sentiment/targetPrice/forecast 字段（JSON key 断言）、unmappedCodes、quoteContext 缺快照 null、actions allowed 按角色/状态（含 CREATE_DECISION_DRAFT=false）、reviews/revisions；未知 key 1000 |
| `MarketAnnouncementReviewServiceTest` | 状态机（PENDING→REVIEWED/MISASSOCIATED；REVIEWED/MIS→REOPEN；非法状态 1000）；MARK_MISASSOCIATED 缺 code/reason、code 非 ACTIVE link → 1000；requestId 幂等（同 request 返回原 action、不重复写）；并发 duplicate-key 1062 重读；audit_log 镜像；state_after_json；缺 X-User-Name/权限 → 1000；REOPEN 恢复 links/清 reviewed 字段；`NOT_LINKED` 拒绝复核 |
| `MarketAlertEvidenceServiceTest` | 仅 MARKET_QUOTE 告警；occurrences/quotes/dispositions 的 asOf 过滤；`current=null` on asOf；`canonicalMissing`；missing 标注；不伪造；scopeAtEval/positionsAtEval 来自最新 occurrence observed |
| `MarketAlertFamilyFilterTest` | `/quant/realtime/alerts?family=MARKET_QUOTE` 列表/总数/排序；summary 的 realtime/byRule 过滤且 legacy 0；无 family 原行为（B1 测试保持）；未知 family → 1000；C4 SQL 单元测试（若 mapper SQL 有测试） |
| `MarketPermissionTest` | 新两权限 require 文案/行为；allowedActions 公告动作；读 ALERT_VIEW |

**collector**：§3.10 的 7 个 `test_watch_*` 类；`python3 -m py_compile` watch 模块；`data-collector` 现有 tests 不回归。

- `ci-local.sh`：追加 `python3 -m py_compile scripts/market_ops.py scripts/docker-healthcheck.py`；若环境可得（`data-collector/.venv/bin/python` 存在或在容器内）运行 collector 单测：例如 `(cd data-collector && .venv/bin/python -m unittest discover -s tests -p 'test_watch_*.py')` 或 `docker compose exec -T collector python -m unittest discover -s /app/data-collector/tests -p 'test_watch_*.py'`；不联网。实现时按 CI 环境二选一并在脚本/测试报告说明。`mvn -pl hakira-ledger-flink,hakira-ledger-quant test` 已含新单测。

### 10.2 验收命令示例（写操作仅合成 TEST 事件/测试夹具/只读原生 API；不调用真实凭证/委托等业务写接口）

前置：17 容器 running；B0/B1 已验收；phase42 迁移 + RBAC 已应用；collector 已重建；admin 重新登录。所有测试事件投递到**新的 Kafka offset**（避免 B0 canonical `(topic,partition,offset)` 冲突）。

```bash
# 0) 构建、迁移（复跑两次幂等）、RBAC、重建 collector/quant
mvn -q -Dmaven.repo.local=.m2repo -pl hakira-ledger-flink,hakira-ledger-quant -am -DskipTests package
docker compose build collector && docker compose up -d --no-deps collector
docker compose up -d --build --no-deps quant   # 或仓库现有 quant 重建方式
bash scripts/db-init.sh --env dev
bash scripts/db-init.sh --env dev
docker exec -i hakira_ledger_mysql mysql -uroot -proot < file/phase42_market_watch_announcement_rbac.sql

# 1) 起 B2 作业 + 观察账本/状态
bash scripts/market-ops.sh market-up
bash scripts/market-ops.sh market-status
bash scripts/market-ops.sh source-status
curl -s http://127.0.0.1:18081/jobs/overview | python3 -m json.tool   # 应出现 b2-stream-market-review RUNNING

# 2) 登录拿 token（RBAC 更新后需重新登录）
TOKEN=$(curl -s -X POST http://localhost:9000/login -d "username=admin&password=admin123" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["token"])')

# 3) 关注列表 / 阈值（先看有效范围；PUT 600000 阈值；DELETE 幂等）
curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:9000/quant/market/watchlist" | python3 -m json.tool
curl -s -X PUT -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"alertBelowPrice":"9.80","note":"验收用"}' "http://localhost:9000/quant/market/watchlist/600000" | python3 -m json.tool

# 4) 向 market-quote 注入合成快照（新 offset；eventId 含 fetchedAt；时间用验收时实际值）
QUOTE='{"eventId":"TEST-B2-Q-0001","type":"MARKET.QUOTE_SNAPSHOT","source":"market-collector","subject":"600000","occurredAt":"2026-12-25T14:58:00.000+08:00","publishedAt":"2026-12-27T10:00:00.000+08:00","schemaVersion":"1.0","correlationId":"TEST-B2-Q-0001","data":{"code":"600000","market":"SSE","price":"9.90","prevClose":"10.81","changePct":"-8.42","volume":401138,"volumeUnit":"LOT","amount":"397000000.00","high":"10.90","low":"9.85","limitUp":"11.89","limitDown":"9.73","halted":null,"quoteTime":"2026-12-25T14:58:00.000+08:00","fetchedAt":"2026-12-25T14:58:01.000+08:00","tradeDate":"2026-12-25","stale":false,"staleReason":null,"isPoc":true,"source":"EASTMONEY_PUSH2"}}}'
printf '%s' "$QUOTE" | docker exec -i hakira_ledger_kafka /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server kafka:9092 --topic market-quote

# 5) 读接口（预期 600000 快照 + MARKET_QUOTE 告警：≥ QUOTE_DAILY_MOVE / POSITION_COST_BREAK / POSITION_STOP_LOSS）
curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:9000/quant/market/quotes?code=600000" | python3 -m json.tool
curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:9000/quant/realtime/alerts?family=MARKET_QUOTE&limit=20" | python3 -m json.tool
curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:9000/quant/realtime/alerts/summary?family=MARKET_QUOTE" | python3 -m json.tool
# 取 alertId 后查 market 证据、B1 详情/处置（示例）
ALERT=$(curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:9000/quant/realtime/alerts?family=MARKET_QUOTE&limit=1" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["items"][0]["alertId"])')
curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:9000/quant/market/alerts/$ALERT/evidence" | python3 -m json.tool
curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:9000/quant/realtime/alerts/$ALERT" | python3 -m json.tool

# 6) 向 announcement-events 注入合成公告（contentHash 需 64 hex；eventId 可按 §3.6 计算）
HASH=$(python3 -c 'import hashlib;print(hashlib.sha256(b"CNINFO|9000000001|\u6d4b\u8bd5\u516c\u544a\uff1a\u5173\u4e8e\u793a\u4f8b\u4e8b\u9879\u7684\u516c\u544a|2026-12-25 00:00:00|").hexdigest())')
ANN='{"eventId":"TEST-B2-ANN-0001","type":"ANNOUNCEMENT.PUBLISHED","source":"market-collector","subject":"CNINFO:9000000001","occurredAt":"2026-12-25T00:00:00.000+08:00","publishedAt":"2026-12-27T10:00:00.000+08:00","schemaVersion":"1.0","correlationId":"TEST-B2-ANN-0001","data":{"announcementId":"9000000001","source":"CNINFO","code":"600000","codes":["600000"],"title":"测试公告：关于示例事项的公告","url":"http://www.cninfo.com.cn/new/disclosure/detail?stockCode=600000&announcementId=9000000001&orgId=gssh0600000&announcementTime=1798214400000","pdfUrl":null,"publishedAt":"2026-12-25T00:00:00.000+08:00","publishedAtPrecision":"DATE","fetchedAt":"2026-12-27T09:59:59.000+08:00","contentHash":"'"$HASH"'","excerpt":null,"category":null,"categoryMethod":null,"categoryRuleVersion":null,"isPoc":true}}}'
printf '%s' "$ANN" | docker exec -i hakira_ledger_kafka /opt/kafka/bin/kafka-console-producer.sh --bootstrap-server kafka:9092 --topic announcement-events

# 7) 公告读 + 复核动作（经网关；X-User-Name 由网关注入；权限/缺头测试用直连 9045 + 显式 X-User-*）
curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:9000/quant/market/announcements?status=PENDING_REVIEW&limit=20" | python3 -m json.tool
KEY=$(curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:9000/quant/market/announcements?status=PENDING_REVIEW&limit=1" | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["items"][0]["announcementKey"])')
curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:9000/quant/market/announcements/$KEY" | python3 -m json.tool
curl -s -X POST -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"action":"MARK_REVIEWED","requestId":"00000000-0000-4000-8000-000000000001","note":"验收：已阅读"}' \
  "http://localhost:9000/quant/market/announcements/$KEY/review-actions" | python3 -m json.tool
# 重发同 requestId 应 idempotent=true；再 MARK_MISASSOCIATED 需 code+reason；REOPEN_REVIEW 恢复

# 8) 只读回归 / 健康 / 测试
curl -s -H "Authorization: Bearer $TOKEN" "http://localhost:9000/quant/market/summary" | python3 -m json.tool
bash scripts/market-ops.sh source-status
python3 scripts/docker-healthcheck.py
bash scripts/ci-local.sh --no-smoke
bash scripts/doc-lint.sh
```

- 若验收环境在非交易日（如 2026-12-27 周日），`sessionPhase=NON_TRADING_DAY`、`freshness=CLOSED_MARKET` 属正常；合成快照 `stale=false` 仍会评估（`quoteTime` 为过去的交易日）。若想复现 `OPEN` 时效/过期，可在开市时段做，或用 `asOf` 查快照；不要修改系统时间。
- 测试数据保留（告警不删除不变式）；需要干净环境用独立测试库重建；不改旧表数据。
- `HASH` 命令行仅为示意：`contentHash` 公式见 §3.6；实际可用 Python 按公式算并替换 `ANN` 的 `contentHash`（避免手工拼接误差）。
- 权限/第二人/缺 header 用例：直连 `http://localhost:9045/quant/market|realtime/...` 并带 `X-User-Name`/`X-User-Roles`（同 B1 验收方式）；不修改 auth 库真实用户。

### 10.3 逐项断言（对应总体设计 AC-01~15）

| AC | 断言（在 §10.2 步骤/对应注入后） |
|---|---|
| AC-01 | `GET /quant/market/watchlist` 含 600000（`sources=["HOLDING"]`，holdings 有 SIM-001 600 股/成本 10.58/portfolioIds）；PUT 后 `sources=["HOLDING","MANUAL"]`、`thresholds.alertBelowPrice=9.80`；DELETE 后 manual 消失但 600000 仍在（持仓）；用**无持仓且无手工**的代码（如 000001，若未持有）注入快照 → 无 market 告警，`quotesOutOfScope` 增加（`/quant/market/quotes` 不含该代码）；watchlist 不含范围外代码 |
| AC-02 | 注入合成 quote 后：`GET /quant/bigdata/stream/events/{eventId}` 可查（source=market-collector、data_json 含 quote 字段、ingest_run_id 为 B2 run）；`GET /quant/market/quotes?code=600000` 返回 `snapshot.quoteTime/fetchedAt/source=EASTMONEY_PUSH2/isPoc=true`、`dataAgeSeconds`；`GET /market/summary` 的 sessionPhase/coverage 正确；注入缺 quoteTime 的 data → 不产生快照（DLQ `MARKET_QUOTE_FIELD_MISSING`）；`occurredAt` 未来 >60s → DLQ `EVENT_TIME_FUTURE` |
| AC-03 | 注入 `stale=true` 的 quote（有效 code）→ `market_quote_snapshot.stale=1`、`/quotes` 的 `staleAtFetch=true`/`freshness` 按需；无新 occurrence；`stream_job_run.metrics_json.quotesStale` 增加；开市 `asOf` 或开市时用旧 quoteTime 的快照 → `freshness=STALE`、`staleReason=QUOTE_TIME_OLD/PREV_TRADING_DAY`；用测试夹具把 `market_data_source_state` 置 `degraded=1` → `/quant/market/summary.sourceHealth.quotes.degraded=true`（显示 error/时间）；非交易日（12-27）`sessionPhase=NON_TRADING_DAY` 且 `freshness=CLOSED_MARKET`（不 FRESH）；**日历未覆盖 → `UNKNOWN` 由注入固定 `Clock`=2027-01-04 的单元测试验证（`asOf=2027-01-04` 与 Clock 同刻 → 不被 now+60s 未来校验拒；`sessionPhase=UNKNOWN`、`calendarCovered=false`），不改系统时钟、不用 2027 的 asOf 做集成验收** |
| AC-04 | PUT 600000 `alertBelowPrice=9.80` 后注入 price 9.75 的快照 → 出现 `WATCH_PRICE_THRESHOLD` MEDIUM（family=MARKET_QUOTE）告警；`expected.alertBelowPrice=9.80`、`actual.price=9.75`、`hitSide=BELOW`；同桶再注入同价快照 → 仍 1 个 occurrence（`occurrenceCount` 不增，`duplicate_count` 增）；注入 `changePct=5.0`（price 非空）→ `QUOTE_DAILY_MOVE` 命中；`4.99` 不命中；`PUT changePctAbs=3.5` 后 `3.5` 命中（observed.source=WATCH_ITEM） |
| AC-05 | 注入 price 9.90（changePct 自洽为 -8.42）→ `POSITION_STOP_LOSS` HIGH（subjectId `SIM-001:600000`；expected.effectiveStopLossPct=-0.0600、selectedPortfolioId=PF-PAPER、thresholdPrice=9.9452；observed.threshold.candidates 含 PF-001 -0.08 与 PF-PAPER -0.06）；`POSITION_COST_BREAK` MEDIUM（price<10.58）；`actualImpact.amount`= (9.90−10.58)×600 = `-408.00`、estimated=true；`potentialImpact=null`；注入 price 12.20（≥12.167=10.58×1.15）→ `POSITION_TAKE_PROFIT` MEDIUM（selectedPortfolioId=PF-001，+15%）；无持仓/无组合阈值测试（夹具账户）→ 不产生 STOP/TAKE |
| AC-06 | 注入 price=11.89（limitUp 11.89）→ `QUOTE_LIMIT_REACHED` HIGH（hit=LIMIT_UP）；iprice 9.73 且 limitDown 9.73 → LIMIT_DOWN；limitUp/limitDown 均为 null 的快照 → 无该告警，`GET /quant/realtime/eval-skips?ruleCode=QUOTE_LIMIT_REACHED` 有 `QUOTE_LIMIT_UNKNOWN`；让某 code 变为范围外（DELETE 手工 + 无持仓）后再注入 → 无新 occurrence，`quotesOutOfScope` 增 |
| AC-07 | 同桶重复不新增 occurrence；下一桶（可构造 quoteTime 跨桶）→ occurrence_count 增；MEDIUM 告警 `POST /quant/realtime/alerts/{id}/dispositions` `SUPPRESS`（ALERT_DISPOSE，≤72h）→ 抑制期内同 rule+subject 新桶命中仍 SUPPRESSED（occurrence 记录、无新告警/无 outbox：查 `alert_event_outbox` 无新增）；HIGH `QUOTE_LIMIT_REACHED` 用无 `RISK_OVERRIDE` 直连 SUPPRESS → 1000；直连带 `RISK_OVERRIDE` 成功；`REQUEST_CLOSE(RESOLVED)`（MEDIUM）→ 终态；新桶命中且窗口内 → `REOPEN` 回 OPEN（disposition 有系统 REOPENED）；dueAt 约 = firstSeen + 240/1440；`/alerts?family=MARKET_QUOTE` 能看到（`allowedActions` 非空） |
| AC-08 | `market-replay --from/--to` 同区间两次：第二次 `stream_job_run.duplicate_count>0`（occurrence 重复），`stream_event_record`/`market_quote_snapshot`/`realtime_alert`/`alert_occurrence` 行数不增、告警状态/计数不变；两次 REPLAY run SUCCESS + finished_at；LIVE run 不受影响；REPLAY 新建的告警 `origin=REPLAY`、`has_live_occurrence=0` → 默认 `/alerts`/summary 不含、`includeReplay=true` 可见；随后 LIVE 同 dedupeKey 成功插入→默认可见（B1 语义）；`market_quotes`/snapshot 的 `is_replay` 正确 |
| AC-09 | 注入合成公告（600000、官方 url、publishedAt 2026-12-25T00:00+08）→ `GET /quant/bigdata/stream/events/{eventId}` 可查；`GET /quant/market/announcements?status=PENDING_REVIEW` 出现（`revisionNo=1`、`publishedAtPrecision=DATE`、`url` host=www.cninfo.com.cn、`source=CNINFO`、`codes=["600000"]`）；同 announcementId 同 contentHash 再注入（新 fetchedAt/新 eventId）→ 仍 1 条、revisionNo 不增；同 announcementId 新 title → contentHash 新 → revisionNo=2 且 reviewStatus 回 PENDING_REVIEW；url 改 `https://evil.example/…` 注入 → DLQ `ANNOUNCEMENT_URL_INVALID`、不落公告 |
| AC-10 | 公告 codes 含 600000 与未关注 000001 → 仅为 600000 建 link；detail.links[0].holdings 含 SIM-001/600/10.58/portfolioIds；when weights 可算有 `weightPct` 与 `priceUsed/priceQuoteTime/priceSource`，若删掉某持仓快照（夹具/新库）→ `weightPct=null` + `weightNullReason`（不为 0）；仅含 510300（ETF 未覆盖）的公告注入 → 不建 link，`reviewStatus=NOT_LINKED`（默认列表不出现）；`unmappedCodes` 显示未知代码，不猜名称；`coverage.mode=STOCK_ONLY`、`uncoveredCodes` 含 ETF |
| AC-11 | 待复核详情 `inferences=[]`、无 `sentimentScore/targetPrice/forecast`（JSON 字段扫描）；`MARK_REVIEWED`（requestId R1）→ REVIEWED、pending 列表消失；重发 R1 → `idempotent=true`、`announcement_review_action` 行数不变、`audit_log` 不增；`MARK_MISASSOCIATED` 缺 code/reason → 1000；补齐 → 该 link MISASSOCIATED、公告 MISASSOCIATED；`REOPEN_REVIEW` 带 reason → PENDING_REVIEW、link 回 ACTIVE、reviewed 字段清空；状态非法动作 → 1000；缺 X-User-Name 直连 → 1000；调用类似 `DELETE /quant/market/announcements/{key}` / `…/review-actions` 的删除请求：**不受支持且无副作用**（不硬断言 404/405；可 404/405 或 1000，断言公告/复核记录/审计无变化） |
| AC-12 | 直连 quant 9045 带 `X-User-Roles: QUANT_VIEW`（无 ALERT_VIEW）→ `/quant/market/**` 读 1000；`ALERT_VIEW` 无 `WATCHLIST_MANAGE` → PUT/DELETE 1000；无 `ANNOUNCEMENT_REVIEW` → review 1000；market 告警 disposition 按 B1 权限（无 ALERT_DISPOSE → 1000）；缺 X-User-Name → 1000；B1 既有 API/权限/状态机回归（B1 单测） |
| AC-13 | 注入 ≥20 条合成 quote（记录 t0 与轮询首见），`visibleAt − receivedAt` p95 ≤60s（目标）、记录实测；公告注入 `fetchedAt` 至 `firstVisibleAt`/`linkedAt` ≤300s（目标）；`/quotes` 返回的 `dataAgeSeconds` 与 `ref−quoteTime` 一致；未达目标如实写测试报告，不篡改口径；源延迟（`quoteTime→fetchedAt`）另列 |
| AC-14 | `/quotes`、`/summary`、公告 detail 均含 `isPoc=true`/source/`notice`；公告 detail 的 JSON 无情绪/预测字段；模拟 CNINFO 失败（如 `market_data_source_state` 标 degraded 并停外网/改 mock）→ 页面/接口显示 sourceHealth 异常、不切其他源、不伪造公告；`/quotes` 仍标 POC；`coverage`/uncoveredCodes 正确；`sourceHealth.lastErrorCode/Msg` 可见 |
| AC-15 | `docker compose ps` 17 running；`/jobs/overview` 有 `b2-stream-market-review` RUNNING；`stream_job_run` 有 `STREAM_MARKET_REVIEW` RUNNING 且心跳/checkpoint 新鲜；B0/B1 作业仍 RUNNING；`python3 scripts/docker-healthcheck.py` 退出 0（非活跃时段仅 WARN）；`bash scripts/ci-local.sh --no-smoke` 通过（含 B2 单测/collector 单测）；`bash scripts/doc-lint.sh` 0 error；对 `trade_account/trade_position/trade_fill/trade_order/journal_entry/risk_alert/audit_finding` 在操作前后 `CHECKSUM TABLE`/行数不变（`audit_log` 新增除外）；无新增持续 ERROR；**B1 不带 family 的统一计数含 MARKET_QUOTE，带 `family=` 时 B1 原子集计数隔离（C4）** |

- 验收记录写入 `docs/test/phase3/PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-TEST-REPORT.md`（Lead/测试者在实现后创建；本轮不创建占位文件）。

### 10.4 数据源联调清单（只读、需网络；不进入 CI 门禁）

1. 交易时段启用 collector 10–15 分钟：`source-status` 应 `degraded=0`，`last_success_at` 新鲜，`last_ok_meta_json` 的 `codesOk`=有效范围数；`/quant/market/quotes` 的 snapshot 带 `quoteTime`/`fetchedAt`/`source`/`isPoc`，`dataAgeSeconds` 合理。
2. 关注一个不受支持市场的代码：quote 适配器标 `MARKET_UNSUPPORTED`（不猜、不请求）→ 不产生行情；关注一个不在 CNINFO 映射的 ETF：公告不查询，`coverage.uncoveredCodes` 列出。
3. 公告查询：对 600000 在一次查询窗口内验证 `announcements` 返回、`announcementTime` 日期换算、detail URL 可打开（HTTP 200）、PDF 链接（若有）host 正确；核对 `uncoveredCodes` 含 ETF。
4. 限流行为：连续快速请求后确认 collector 退避与 `degraded`，不重试风暴；恢复后自动清零。
5. 以上实测结果（时间/字段/误差）写入测试报告；源字段/条款变化导致失败时如实记录为未验/顺延，不伪造。

---

## 十一、实施顺序、回退与风险

### 11.1 实施顺序（每个小步可验证）

1. **DDL + 种子 + RBAC**：`phase42` 迁移两次幂等（7 表 + 6 规则）；`phase42_rbac` 应用；登记 `db-init.sh`；实现 C1–C5 的 B1 兼容小改 + 回归单测（先保证 B1 作业在 B2 seed 存在时仍能启动）。
2. **collector watch 模块**：scope/session/envelope/adapters/state/publish/loops + `daily_scheduler` 线程 + requirements + compose env + 单测；`WATCH_ENABLED=0` 可完全关闭。
3. **Flink 骨架**：`MarketReviewJob`/options/catalog loader/ingest function/canonical writer（C5）/快照 writer/账本/ops `market-up/status/reconcile`；LIVE RUNNING、canonical/快照可查。
4. **规则与告警**：`MarketRuleCatalog`（校验）/`MarketRuleEvaluator`/`MarketBucketKey`/`PositionThresholdResolver` + `QuoteEvaluateFunction` + `AlertJdbcSink`（C3）+ skip；AC-04~08。
5. **公告**：`AnnouncementLinkFunction`（事件/修订/link/review 重置）+ 单测；AC-09~10。
6. **quant 只读 + watchlist 写**：controllers/services/mappers（watchlist/quotes/summary/market evidence）+ C4 family 过滤 + application.yml；AC-01~07。
7. **公告复核 API**：review service/状态机/幂等/audit_log + 权限 + RBAC；AC-11~12。
8. **运维与收口**：healthcheck、ci-local、验收 AC-01~15、回退步骤、测试报告；Lead 更新 API-DOCUMENT/INDEX/ROADMAP/ARCHITECTURE/目录约定；FE-6 联调（只读）；门禁 G3 证据。

### 11.2 回退

- 停 B2 作业 `market-cancel`；collector `WATCH_ENABLED=0`；quant 回退版本；B1 兼容改动的回退需同时处理 `alert_rule` MARKET_QUOTE 行的 enabled（见 §9.5）。
- 新表数据保留不删；不自动 DROP；不修改旧表；B0 作业仅订阅 trade/audit 不受影响。

### 11.3 风险与边界提醒（与总体设计 §16 一致）

- 单源 POC：东财 push2 限流/字段（f86 语义、f292、halted）未经正式文档；CNINFO 无正式开放 API、只覆盖股票；ETF 不覆盖（dev 持仓多为 ETF）；条款/授权未审。
- 两周排期：只做 6 条 MUST 规则 + 单源；MAY 延后；源不可用/变更可顺延并如实记录。
- 过期/降级：stale 不触发新告警；API freshness 实时重算；不承诺实时。
- B1 回归：C1–C5 小改必须覆盖 B1 单测；`family` 过滤默认 null 保持原行为；默认统一列表会含 MARKET_QUOTE（统一告警口径）。
- 旧 `risk_alert` 并存（日终/成交后 vs 盘中快照）；不写旧表；是否停旧扫描未决。
- 观测语义：公告关联/权重/行情评估都是评估时观测（`observedAt`/`linkedAt`），重放不还原历史持仓；`is_replay` 可辨。
- 无账户隔离/无通知/无自动调度（沿用 B1）；公告 as-of 未提供（quotes/evidence 支持）。

---

## 十二、决定记录与待确认

### 12.1 设计确定（供实现遵循）

1. 单源 POC：行情 `EASTMONEY_PUSH2`（`isPoc=true`），公告 `CNINFO`；不接第二源/付费源；降级=stale/degraded 明示，不静默切源。
2. 关注范围 = `trade_position.qty_total>0`（全账户）∪ `market_watch_item.enabled=1`；持仓不落副本；`market_watch_item` 只存手工关注/阈值；剔除/卖出后不再触发新告警。
3. 快照：`quoteTime`（源 f86）/`fetchedAt`/`receivedAt`/`visibleAt` 分列；`eventId` 由完整 data 载荷的 canonical JSON 哈希（含 fetchedAt；同一 eventId⇔同一载荷）；`stale` 采集时判定、Flink 只信该 flag；API 实时重算 freshness；`quoteTime` 缺失不发布；未来 >60s 拒收。
4. 6 条 v1.0 规则（§5）；桶 `QB:<subjectId>:<bucketStartEpochSec>` 上海自然日对齐，`dedupe_window_minutes` 即桶大小；全部 `REOPEN`、`close_requires_second_review=0`；HIGH 抑制需 `RISK_OVERRIDE`（B1 既有）。
5. 规则目录追加进 `alert_rule`（`family=MARKET_QUOTE`），B1 loader 按 4 个 B1 family 过滤（C1）；B2 `MarketRuleCatalog` 校验；不建第二规则表。
6. 告警/处置复用 B1（`realtime_alert` 等 5 表 + `AlertSinkCore` + `/quant/realtime/**`）；不新建表/接口；B1 仅 C1–C5 兼容小改；`/quant/realtime/alerts`/summary 增加可选 `family`；新增 `/quant/market/alerts/{id}/evidence`。
7. 公告：`CNINFO` 单源、只查有效范围的沪深股票；`announcement_key=ANN-<sha256(source|announcementId)[0:20]>`；revision 按 contentHash（不含 code/fetchedAt）；eventId 由 data（含 fetchedAt/code）哈希；只按官方 `secCode` 关联；不覆盖 ETF、不猜代码；新 revision 只按当前有效范围 ∩ `data.codes` 处理 link（MISASSOCIATED 不复活、out-of-scope 保留）；新 link（含同 hash 新 code / 新加入关注窗口内）必回 PENDING_REVIEW 并清 reviewed 字段；collector 游标 `announcementId|code|contentHash`、不回溯窗口前。
8. 公告待复核=独立 review 状态（`NOT_LINKED/PENDING_REVIEW/REVIEWED/MISASSOCIATED`）+ append-only `announcement_review_action`（requestId 幂等、seq/state_after_json、audit_log）；不是告警、无 severity/sentiment/targetPrice/forecast；`inferences=[]`；`CREATE_DECISION_DRAFT` 禁用（PHASE3-06）。
9. 新表 7 张 + RBAC 2 权限（`WATCHLIST_MANAGE`、`ANNOUNCEMENT_REVIEW`；ADMIN/AUDITOR 默认，TRADER 只读）；读复用 `ALERT_VIEW`；审计镜像操作名见 §8.2。
10. Flink 新作业 `STREAM_MARKET_REVIEW`（`b2-stream-market-review`），LIVE/REPLAY 独立 group，账本复用 `stream_job_run`，canonical/DLQ 复用 B0 语义（抽 helper）；collector 现有容器内 watch 线程，不新增容器；`market-ops.sh`；healthcheck 会话感知。
11. 行情数据源为公开 POC，非交易所实时；不承诺源延迟；平台目标：`visibleAt−receivedAt` p95 ≤60s、公告 `firstVisibleAt−fetchedAt` ≤300s（目标，未达如实记录）；源时间/采集时间/数据年龄可见。
12. 旧表/旧接口/旧扫描不改；`risk_alert` 与 B2 新告警并存，FE 按 family 区分；多组合阈值取最早触发；**不改旧** `risk_alert`。

### 12.2 待 Lead/用户确认（不阻塞评审；默认按本设计，如否定再改）

- 东财 push2 字段/限速/条款；若 `f86` 不可靠，是否允许改用另一公开 POC 源（当前单源约束）。
- 公告只覆盖沪深股票、ETF 不覆盖是否接受；是否后续接交易所基金公告或授权。
- 多组合阈值「最早触发」合并口径；`portfolio_item.enabled=0` 是否回落 default（与既有 `PortfolioService` 口径对齐）。
- 新权限默认 ADMIN/AUDITOR、TRADER 只读是否接受（是否允许 TRADER 管理关注/复核）。
- B2 告警默认进入 `/quant/realtime/alerts` 统一列表/摘要（`family` 可选过滤）是否接受；FE-6 风险页默认是否排除 `MARKET_QUOTE`。
- 旧 `risk_alert` 的 STOP_LOSS/TAKE_PROFIT 扫描与 B2 新告警并存/何时停旧扫描。
- `halted`/停牌复牌、5 分钟窗口、放量、新高/新低、组合权重等 MAY 规则是否在首版后追加。
- 公告 as-of、用户级关注列表、账户级隔离、通知渠道 → 后续阶段。
- 轮询/过期默认值（60s/600s/300s/500ms/1000ms/退避 1800s）是否可接受；是否更保守。
- `secNameList` 实测 null → 多标的公告仅按 `secCode` 关联的限制是否接受。

---

## 十三、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版：PHASE3-04（B2）详细设计 — 实现范围/文件清单/不变量、7 张新表 + B2 alert_rule 种子 + RBAC DDL、collector watch 线程/会话/东财 push2 适配/CNINFO 适配/状态降级/Kafka、Flink STREAM_MARKET_REVIEW 拓扑/规范化/canonical/DLQ/快照/规则/公告关联/修订/账本/重放、6 条规则定义与桶 occurrenceKey、B1 复用与 C1–C5 兼容小改、`/quant/market/**` API 与 `family` 扩展、权限/审计/幂等、market-ops/healthcheck/回退、单测与 AC-01~15 命令/断言、实施顺序与待确认 |
| v1.1 | 2026-12-27 | 按 Lead/b0-reviewer 独立评审（5 blocking + 5 澄清）：C3 RuleLookup extends Serializable + AlertSinkSerializationTest（InstantiationUtil/JobGraph）；revision 仅 in-scope∩data.codes 处理 link（MISASSOCIATED 不复活/out-of-scope 保留）；新 link 必回 PENDING_REVIEW；collector 游标改 announcementId\|code\|contentHash + 不回溯窗口前；quotes/summary/公告顶层 isPoc/source/notice + 字段扫描；注入 Clock/AC-03 固定 Clock=2027-01-04 单测；pct 非法候选忽略不写 skip、POSITION_FIELDS_INVALID 仅 cost/qty/成本缺失；AC-11 不硬断言 404/405；§4.1 先 ledger newRun 再 validate/finishFailed；C4 B1 计数影响 + 上线/回滚顺序；latest_fetched_at 入 DDL/伪代码 |
| v1.2 | 2026-12-27 | 实现 review 定稿：observed scope 用 manual:boolean + manualThresholds:object（原 manual 对象改名）；unrealizedPnlPct 明确 5 位 HALF_UP（示例 -0.06427）；其余不变 |
