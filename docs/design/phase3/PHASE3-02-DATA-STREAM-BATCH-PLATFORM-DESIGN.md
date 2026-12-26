# PHASE3-02 数据与流批平台底座（B0）— 设计文档

> **文档 ID：** DOC-PHASE3-02-DESIGN
> **版本：** v1.4 · 2026-12-26
> **阶段：** PHASE3-02（三期 B0：数据与流批平台底座）
> **状态：** 🧪 实现完成，独立验证中（设计 v1.3 已评审 APPROVE；用户 2026-12-26 已批准开发）
> **模块：** hakira-ledger-flink · hakira-ledger-spark · hakira-ledger-quant（只读接口）· hakira-ledger-entry（审计事件信封补字段）· docker-compose · file/phase40_* · scripts
> **上游：** [第三期总体设计](QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md) · [三期 B 大数据与实时智能设计](BIG-DATA-REALTIME-INTELLIGENCE-DESIGN.md) · [第三期阶段步骤与排期](THIRD-PHASE-STAGE-PLAN-DESIGN.md)
> **关联：** [PHASE3-02 详细设计](../../detailed-design/phase3/PHASE3-02-DATA-STREAM-BATCH-PLATFORM-DETAILED-DESIGN.md) · [PHASE3-01 设计](PHASE3-01-SIM-EXECUTION-CONVENTION-DESIGN.md) · [ARCHITECTURE](../ARCHITECTURE.md) · [API-DOCUMENT](../API-DOCUMENT.md) · [ROADMAP](../../requirements/ROADMAP.md) · [PHASE1-06 详细设计](../../detailed-design/phase1/PHASE1-06-BIG-DATA-DETAILED-DESIGN.md) · [INDEX](../../INDEX.md)

> **阶段定位：** 三期 B（大数据与实时智能）的第一个切片。B0 只做“让第一条事件链路可用”的最小底座，**第一消费方是 PHASE3-03 的账簿实时风控与交易流水复核**（B1 另立设计），不建空平台。
> **用户约束（2026-12-26）：** 数据源只用官方公告 + 公开 POC（当前已配置 AkShare；东方财富作为 POC 来源），暂不付费。用户已批准开发；本阶段设计与评审通过后进入实现（v1.3 完成）。
> **Lead 确认（2026-12-26）：** 同意 B0 方向与最小垂直链路，8 项开放问题已确认为决定（详见 §十二；v1.1 把“待确认”改为决定）。
> **评审修订（v1.2，2026-12-26）：** b0-reviewer 的 3 项阻塞（B1 JDK17 镜像、B2 as-of DLQ 质量、B3 账本终态写者）与 9 项非阻塞均已修复，详见 §十三 变更记录。
> **实现状态（2026-12-26 补强后）：** Spark compose 镜像/JDK17/daily-close 已实测；新增 79 unit tests 与 healthcheck 补强。仍为已记录的实现偏差：dev compose 未设 user，Flink JM/TM 实际 root（非 root 不作为本次验收通过项）；列表 API 的 JSON 列仍为字符串（detail 解析）；audit 新信封 ENVELOPE 端到端未观察。详见 PHASE3-02 测试报告。
> **v1.3 澄清（2026-12-26）：** (1) REPLAY 被取消由 main 捕获 `JobCancellationException` 写 CANCELLED，reconcile 只更新 RUNNING 行、不把 FAILED 改 CANCELLED；(2) AC-17 失败 REPLAY 必须在账本 RUNNING 之后失败（格式合法但越界/无效 offset），main 写 FAILED 后 rethrow，脚本非 0；(3) AC-20 的 replay 只适用于时间依赖/瞬态 DLQ，格式/内容非法须修复后新发新 offset；(4) shade 同时排除 logback/log4j-to-slf4j（或 starter provided），normalize 伪代码显式传 nowMs。

---

## 0. 摘要

**B0 不是“把 Flink/Spark 集群搭起来”，而是用最小成本交付一条可验证、可重放、可追溯的数据链路，让 B1 的实时审计规则有可信输入、证据与运行底座。**

B0 只有一个流式作业（Flink `STREAM_INGEST_NORMALIZE`）和一个日终骨架作业（Spark `DAILY_STREAM_CLOSE`）：

1. `trade-events` / `audit-events` → Kafka → Flink：信封校验、规范化、事件时间/watermark、迟到标记、**按 eventId 幂等落库** → `stream_event_record`；坏事件落 `stream_dlq_event`；流作业每次启动/重试写 `stream_job_run`。
2. 同一条链路支持 **有界重放**（指定 offset 范围、同一份代码、同一份幂等 sink）：重放不重复、不改原记录。
3. 日终 Spark（**one-shot，local[2]，不常驻**）对 `stream_event_record` 的 `visible_at <= as_of` 切片做日终事件收口：生成不可变快照 `data_snapshot`（row_count + checksum）、质量结果 `data_quality_result`、血缘 `data_lineage`，并写 `quant_pipeline_run` + attempt；质量 HIGH 失败 → 运行 FAILED、快照不发布。
4. 新增 3 个**预留 topic**：`market-quote`、`announcement-events`、`alert-events`，只建 topic 与契约，不建消费者、不接任何新外部数据源（B2/B1 再做）。
5. 只读查询接口 `GET /quant/bigdata/**`（`QUANT_VIEW`）+ 运维脚本 `scripts/bigdata-ops.sh`；Flink JM/TM 纳入根 compose（容器 15 → 17）；没有空转的 Spark Master/Worker。

**关键决定（供评审）：**

| # | 决定 | 说明 |
|---|---|---|
| D1 | B0 只做 1 个 Flink 作业 + 1 个 Spark 骨架，**不做任何 B1 规则** | B1 的告警、去重/处置、统一告警视图全部留给 PHASE3-03 |
| D2 | 事件契约采用**增量信封**：`eventId/type/source/occurredAt/data/schemaVersion`；现有 `trade-events` 字段兼容，缺 `schemaVersion` 按 1.0 | 不重写已有事件；entry 审计事件增补**可空** eventId + 信封（仅追加字段），旧扁平字段保留以兼容 `AuditStreamConsumer` |
| D3 | event time = `occurredAt`；watermark = 最大已见 occurredAt − 30s；**迟到不丢弃**，只标记并计数 | 与 `tradeDate`、`receivedAt`、`visibleAt` 分开；as-of 以 `visible_at` 为边界 |
| D4 | 幂等身份 = `eventId`（PK）；`(topic, partition, offset)` 唯一；同 id 同 hash 忽略，同 id 不同 hash → DLQ 冲突 | Flink at-least-once + 幂等 MySQL sink = 有效一次；checkpoint 只恢复 offset/状态 |
| D5 | 运行账本：`stream_job_run` 按 attempt 记；`quant_pipeline_run` 逻辑唯一 + `quant_pipeline_run_attempt` | 状态词表 PENDING/RUNNING/SUCCESS/FAILED/CANCELLED/SKIPPED；RUNNING 心跳过期 → stale，运维对账置 FAILED |
| D6 | 部署：Flink JM + TM 常驻（2 容器，根 compose 内），**Spark 用一次性容器 local[2]**，不引入 Spark Master/Worker | 旧 `file/docker-compose-bigdata.yml` 不入根 compose，不再单独启动；不堆空平台 |
| D7 | Kafka 保留：trade/audit/announcement/alert 30 天，market-quote 7 天；不启用 compaction | 重放窗口 = 保留窗口；trade 有 outbox 可按 eventId 重投，audit 没有 outbox（超出保留不能重放，列为风险） |
| D8 | 只读接口放 `hakira-ledger-quant` 的 `/quant/bigdata/**`，要求 `QUANT_VIEW`；**B0 不提供 HTTP 写/重放接口** | 重放/建流/日终触发走主机侧 `scripts/bigdata-ops.sh`（记 `triggered_by`）；不新增 RBAC 权限 |
| D9 | 新增数据质量/快照/血缘/as-of 最小表：`data_quality_result`、`data_snapshot`、`data_lineage` | 不复用 `market_dataset`（它没有 as-of/checksum/offset）；日终 HIGH 质量失败必须进入 FAILED，不静默 |
| D10 | 不接新外部源、不付费；`market-quote` 等只预留 | POC 数据源（AkShare；东方财富）留到 PHASE3-04；B0 不承诺行情实时 |

---

## 一、背景、目标与非目标

### 1.1 现状基线（2026-12-26 仓库核查）

| 资产 | 现状 |
|---|---|
| Kafka | `file/docker-compose-infra.yml` 的 `hakira_ledger_kafka`（`apache/kafka:3.7.0`，KRaft 单 broker，`KAFKA_AUTO_CREATE_TOPICS_ENABLE=true`）；现有 `trade-events`、`audit-events` 自动创建（默认 1 分区、默认保留），没有显式 topic 配置 |
| `trade-events` | `TradeEventOutboxRelay` 扫描 `trade_event_outbox`，按 `eventId` 作 key 投递；`TradeBookingService` 写出的信封已有 `eventId/type/source/occurredAt/data`（已见 `ORDER_FILLED`、`ACCOUNT_OPENED`），**没有 schemaVersion**；entry 的 `TradeEventConsumer`（group `entry-trade-booking`）消费做幂等凭证 |
| `audit-events` | `entry` 的 `AuditEventPublisher` 只发**扁平字段**：`operation/entityType/entityId/detail/operator/occurredAt`，**没有 eventId/source/type/schemaVersion**；`task` 的 `AuditStreamConsumer`（group `audit-stream-task`）只做 `STREAM-001`、`STREAM-002` 两条规则并写 `audit_finding` |
| `audit_finding` / `risk_alert` | `audit_finding` 有 `UNIQUE(rule_code, entity_id)`、OPEN/ACK/FALSE_POSITIVE/RESOLVED；`risk_alert` 只有 OPEN/ACKED；B0 **不改**这两张表及其 Java 消费/扫描逻辑 |
| Flink / Spark | `hakira-ledger-flink`、`hakira-ledger-spark` 只有 `@SpringBootApplication` 启动类，无 Job、未进根 compose；`file/docker-compose-bigdata.yml` 是 PHASE1-06 的旧 4 容器草稿（`flink:1.18.0-scala_2.12` / `apache/spark:3.5.0`），不在根 compose；旧草稿镜像默认 JDK 11，B0 不复用（见 §5.1/§5.2） |
| 采集 | `data-collector` 每日 17:35 采集日历/日线/指数/分钟线；`AkShareSource` 日线源顺序：STOCK = 新浪→腾讯→东财，ETF = 腾讯→东财→新浪；东财批量易限流，只作回退/POC；已有 `market_dataset`、`market_quality_report`、`market_collect_job`（无 as-of/checksum） |
| 量化/账本 | 无 `stream_job_run`、无 `quant_pipeline_run`、无事件 canonical 表、无 quote/news、无 `alert_disposition` |
| 部署 | 根 compose `name: hakira-cloud-project` 共 15 容器；`scripts/docker-healthcheck.py` 检查 9 个应用/采集 + 5 个基础设施已列容器（列表式，不按总数）；`scripts/ci-local.sh` 构建时**显式排除了** `hakira-ledger-flink`、`hakira-ledger-spark`（`-pl '!hakira-ledger-flink,!hakira-ledger-spark'`） |

### 1.2 B0 目标

| 目标 | 可验证的结果 |
|---|---|
| G1 一条可信事件链路 | 一条 `trade-events` 事件经 Flink 落到 `stream_event_record`；**同 eventId 重放不重复**；坏事件落 `stream_dlq_event` 并带原因 |
| G2 时间语义与回放 | `occurredAt` 为事件时间，watermark 推进可见；迟到事件被标记不丢弃；可按 offset 有界重放，结果幂等 |
| G3 运行账本 | `stream_job_run` 可见成功/失败/重试/心跳/checkpoint/offset/计数；`quant_pipeline_run` + attempt 可见日终每次尝试 |
| G4 日终最小骨架 | Spark one-shot 生成 `data_snapshot`（row_count + checksum + as_of）、`data_quality_result`、`data_lineage`；质量 HIGH 失败 → 运行 FAILED，不静默 |
| G5 契约与 topic | 统一信封 v1.0；`trade-events`/`audit-events` 复用并完成规范化；`market-quote`/`announcement-events`/`alert-events` 建好但空置；topic 保留可查 |
| G6 部署、观测、权限 | 根 compose 启动 Flink（15 → 17 容器）；`bigdata-ops.sh` 可起流/重放/日终/对账；`/quant/bigdata/**` 只读接口带 `QUANT_VIEW`；healthcheck/ci-local 扩展 |
| G7 服务 B1 | canonical 事件库 + 事件证据查询 + 回放机制 + 运行账本，供 PHASE3-03 的规则与告警直接使用；B0 不实现规则 |

### 1.3 非目标（B0 明确不做）

- 不做 B1：不做任何实时审计规则（不迁移 `STREAM-001/002`，不流化 8 条批规则）、不做告警去重/知悉/处置（`alert_disposition`）、不做统一告警视图；不改 `AuditStreamConsumer`、`audit_finding`、`risk_alert`。
- 不做 B2：不做 watchlist、不做行情采集/快照表、不做公告接入、不做事件影响；**不接任何新的外部数据源，不付费**（`market-quote` 等只建 topic 与契约）。
- 不做 B3 全市场：不做全市场因子/回测/全量审计批；Spark 只做日终事件收口骨架。
- 不做 A3 日跑调度/自动确认/评估；不做 FE-6/FE-7 页面；不改 `frontend/`。
- 不引入 ClickHouse/Parquet/HDFS/KSQL/独立 Schema Registry；不引入 Prometheus/Grafana；不做 Flink HA / Kafka 多副本 / 多 broker。
- 不改 PHASE2 已验收数据、凭证、链与结论；不回写历史 `audit_finding`/`risk_alert`。
- 不做跨区域/多租户/通用 ML/LLM 摘要。

### 1.4 设计原则

1. **以 B1 为消费方**：每个 B0 产物都要能回答“B1 怎么用它”，否则不做（不建空平台）。
2. **先证据后规则**：先把事件存准、存全、存可回放，B1 再在其上做规则与告警。
3. **不制造未来函数**：as-of 以 `visible_at <= as_of` 为界；`occurredAt` 不等于交易日；异常事件时间必须暴露。
4. **失败可见**：坏数据进 DLQ；质量 HIGH 失败 → 运行 FAILED；心跳过期 → stale / 对账 FAILED；绝不静默。
5. **幂等优先于“exactly-once 口号”**：at-least-once + 业务键幂等 + 可重放；checkpoint 恢复状态与位点。
6. **最小增量**：新增表/字段可空或独立表；不改旧表旧语义；17 容器而不是 19+；一次性 Spark 不常驻。
7. **权限与边界**：平台只读业务事实，只写自己的新表；不做自动改账/自动交易；所有运维动作留痕（账本 triggered_by）。

---

## 二、总体架构与 B0 最小垂直链路

### 2.1 总体架构（B0 实线，B1/B2 虚线预留）

```text
                     ┌────────────── B0 实现（本阶段）─────────────────────────────┐
trade-events ────────┤                                                                 │
audit-events ────────┼──► Kafka ──► Flink STREAM_INGEST_NORMALIZE ──┬──► stream_event_record
                     │                ├─ 信封校验/规范化             │      （canonical，eventId PK，只插不改）
                     │                ├─ watermark + 迟到标记         ├──► stream_dlq_event（坏事件 + 原因）
                     │                ├─ 按 eventId 幂等               └──► stream_job_run（attempt 账本/心跳）
                     │                └─ checkpoint 30s（卷）
                     │
                     │            Spark DAILY_STREAM_CLOSE（one-shot local[2]）
                     │                读 stream_event_record（visible_at <= as_of）
                     │                ──► data_snapshot + data_quality_result + data_lineage
                     │                ──► quant_pipeline_run（+ quant_pipeline_run_attempt）
                     │
                     │  预留（只建 topic，无生产/消费）：market-quote · announcement-events · alert-events
                     └─────────────────────────────────────────────────────────────────┘
                       │ GET /quant/bigdata/**（QUANT_VIEW）        │ scripts/bigdata-ops.sh
                       ▼                                            ▼
                 PHASE3-03 B1 规则/告警（另立设计）          初始化 topic / 起流 / 重放 / 日终 / 对账
```

| 组件 | 职责（B0） | 不负责 |
|---|---|---|
| Kafka（现有） | 事件总线与回放日志；显式 topic 配置 | 不做 schema 注册中心；不切多 broker |
| `hakira-ledger-flink` | `STREAM_INGEST_NORMALIZE` 作业：契约校验、规范化、时间语义、迟到标记、幂等 sink、DLQ、账本 | 不实现 B1 规则、不写告警/业务表 |
| `hakira-ledger-spark` | `DAILY_STREAM_CLOSE` 骨架：日终事件快照 + 质量 + 血缘 + `quant_pipeline_run` | 不做全市场因子/回测/全量审计 |
| MySQL（现有） | canonical 事件、DLQ、账本、质量、快照、血缘；平台唯一事实存储（B0 规模） | 不做高速时序库；长期扩容再评估 |
| `hakira-ledger-quant` | 只读 API `/quant/bigdata/**`（账本、事件、DLQ、质量、快照、pipeline） | 不做写/重放；不写业务表 |
| `scripts/bigdata-ops.sh` | 运维入口：init-topics / init-volumes / stream-up / stream-status / stream-cancel / replay / daily-close / reconcile-runs / resolve-dlq | 不做调度（A3 负责） |
| `hakira-ledger-entry` | `AuditEventPublisher` 追加信封字段（eventId/type/source/schemaVersion，保留扁平字段） | 不改审计业务与 `AuditStreamConsumer` |

### 2.2 B0 最小垂直链路（按顺序）

1. **准备**：`bigdata-ops.sh init-topics` 确保 `trade-events`、`audit-events` 的保留/分区配置，并创建 3 个预留 topic。
2. **起流**：`bigdata-ops.sh stream-up` 向 Flink 提交 `STREAM_INGEST_NORMALIZE`（LIVE，并行度 1，group `flink-b0-stream-ingest-live`）。启动时读取 group 已提交位点写入账本 `committed_offsets` 并解析起始位点写入 `input_from_offsets`；首次无已提交位点时从 `earliest` 读保留窗口内事件；之后按 checkpoint 提交的 offset 续读。LIVE 的终态由 `reconcile-runs` 读 Flink REST 回写。
3. **入箱**：每条 Kafka 记录 → 解析/校验信封（或 audit 旧格式映射）→ 规范化 → 事件时间/迟到判定 → 幂等写 `stream_event_record`（同 eventId 同 hash 忽略、不同 hash → DLQ）→ 坏事件写 `stream_dlq_event` → `stream_job_run` 心跳/计数/checkpoint。
4. **回放**：`bigdata-ops.sh replay --from ... --to ...` 以前台 attached 方式提交同代码的有界作业（`run_mode=REPLAY`，独立 `logical_run_key`，对应作业参数 `--startOffsets/--endOffsets`）；**使用独立 group `flink-b0-stream-ingest-replay` 且不提交 group 位点**；main 等 `env.execute()` 返回后回写 SUCCESS/FAILED+finished_at；sink 幂等，不删除/不改写原记录。
5. **日终收口**：`bigdata-ops.sh daily-close --trade-date T [--as-of ...]` 启动一次性 Spark：读 `visible_at <= as_of` 的 T 日事件，写快照/质量/血缘 + `quant_pipeline_run`。
6. **查询**：`GET /quant/bigdata/**`（经 gateway 9000，JWT + `QUANT_VIEW`）查看运行账本、事件证据、DLQ、质量、快照。

**“服务 B1”体现在**：B1 的规则可以直接消费 `trade-events`/`audit-events`（拿到统一信封），并从 `stream_event_record` 按 eventId 取原始事件、topic/partition/offset 与 ingest run 作为证据；B1 的每次规则作业使用同一份 `stream_job_run` 账本与重放机制；B1 告警可以引用 `data_lineage` 的边表模型。B0 自己不产出任何告警。

### 2.3 B0 交付物

- 迁移：`file/phase40_data_stream_platform.sql`（暂拟编号，实现时按 phase39 之后顺延；8 张新表；幂等；登记 `scripts/db-init.sh` 与 `docs/conventions/目录约定.md`）。
- 代码：Flink 作业（含 contract/normalizer/sink/ledger/tests）、Spark 日终骨架（含 tests）、quant 只读接口、entry 审计事件信封补字段、`scripts/bigdata-ops.sh`、compose 增加 Flink（+ 一次性 spark-job）与卷、healthcheck/ci-local 扩展。
- 文档（Lead 负责）：`docs/design/API-DOCUMENT.md` 补 B0 接口、`INDEX.md`、`ROADMAP.md`、`ARCHITECTURE.md`、`AGENTS.md` 容器数（15 → 17）、测试报告 `/docs/test/phase3/PHASE3-02-...-TEST-REPORT.md`。
- 设计已获 Lead 2026-12-26 确认（8 项决定见 §十二）；实现任务见 task-4（已按决定扩展写范围）。

---

## 三、事件契约与 Topic

### 3.1 统一事件信封 v1.0（CloudEvents 风格，非严格 CloudEvents）

```json
{
  "eventId": "EVT-20261226143102-8f3a1c",
  "type": "ORDER_FILLED",
  "source": "trade-service",
  "subject": "SIM-001",
  "occurredAt": "2026-12-26T14:31:02.123+08:00",
  "publishedAt": "2026-12-26T14:31:02.300+08:00",
  "schemaVersion": "1.0",
  "correlationId": "EVT-20261226143102-8f3a1c",
  "data": { "fillId": "FILL-...", "orderId": "...", "accountId": "SIM-001", "tradeDate": "2026-12-26" }
}
```

| 字段 | 必填 | 语义 / 规则 | 缺失或非法时 |
|---|---|---|---|
| `eventId` | 是 | 全局唯一、不可变；生产者重试必须复用同一个值；≤80 字符；建议 `EVT-`/`AUD-` 前缀 | 走 legacy 判定或 `ENVELOPE_INVALID` DLQ |
| `type` | 是 | 业务事件类型（大写）；存量 `ORDER_FILLED`、`ACCOUNT_OPENED`；审计映射 `AUDIT.<operation>` | `ENVELOPE_INVALID` |
| `source` | 是 | 生产者标识：`trade-service` / `entry-service` / 以后的 `market-collector` 等 | `ENVELOPE_INVALID` |
| `occurredAt` | 是 | **事件时间**：业务事实发生时刻，ISO-8601 带偏移；无偏移按 `Asia/Shanghai` 解释并记 warning；超过当前时间 +60s 视为未来时间 | 缺失/非法 → `EVENT_TIME_INVALID`；`> now+60s` → `EVENT_TIME_FUTURE` DLQ |
| `data` | 是 | 业务载荷 JSON 对象（各 type 自定；B0 不改既有字段语义） | `ENVELOPE_INVALID` |
| `schemaVersion` | 否 | `MAJOR.MINOR`；缺省按 `1.0`；B0 只接受 `1.x` | 非 1.x → `SCHEMA_UNSUPPORTED` |
| `publishedAt` | 否 | 生产者写出时刻；缺省为 null | — |
| `subject` | 否 | 主体键（账户/标的/实体）；用于查询与证据展示 | — |
| `correlationId` | 否 | 链路关联 id | — |

**Schema 演进**：只增不改；加可选字段 = MINOR（消费者忽略未知字段）；改变/删除既有字段语义 = MAJOR（新增 consumer 版本，旧 major 保留兼容窗口）；未知 major → DLQ；不引入 Schema Registry，契约以本节 + 详细设计为 SSOT。

### 3.2 现有 topic 的兼容处理

**`trade-events`（继续用）**
- 生产：`trade_event_outbox` → `TradeEventOutboxRelay`（key = eventId）。现有信封已有 `eventId/type/source/occurredAt/data`。
- B0 改动：`TradeBookingService` 写 outbox 的信封追加 `schemaVersion: "1.0"`（及可选 `publishedAt`）；历史消息/历史 outbox 行无该字段按 1.0；`eventId` 幂等 key 不变。entry 的 `TradeEventConsumer` 不受影响（新增字段被 Jackson 忽略）。
- 重放：Kafka offset 范围（B0 `bigdata-ops.sh replay`）；超出 Kafka 保留可用既有 outbox 重投（按 eventId reset → NEW → relay）；两者都保持 eventId 不变。旧的 outbox 事件 payload 没有 schemaVersion 也能被 B0 规范化。

**`audit-events`（继续用）**
- 现状是扁平字段（无 eventId）。**B0 不改已有扁平字段**，让 `AuditStreamConsumer` 继续工作；规范化在 Flink 侧完成映射：
  - `type = "AUDIT." + operation`；`source = "entry-service"`；`data = {operation, entityType, entityId, detail, operator}`；`occurredAt` 原样。
  - **eventId 补齐（Lead 2026-12-26 已确认；B0 改 entry 生产侧）**：`AuditEventPublisher` 生成**可空**的 `AUD-...` eventId（发布时生成），并追加 `eventId/type/source/schemaVersion/data` 到顶层（扁平字段保留）；这样 B1 的审计事件才有稳定业务键。
  - **兼容兜底（历史消息/无 eventId 时）**：无 eventId 的审计事件按 `AUD-` + `sha256(topic|partition|offset)` 前 24 hex 派生 `eventId`，`event_id_origin=DERIVED_OFFSET`。它只保证“同一条 Kafka 记录”幂等，**不保证重复发布/跨 offset 去重**（已知限制，Lead 2026-12-26 已接受）；B1 若依赖审计事件去重，必须有生产侧 eventId。
- 审计事件没有 outbox：**超出 Kafka 保留窗口后不可重放**（记入风险；B0 不新建审计 outbox）。

### 3.3 新增预留 topic（B0 只建 topic + 契约，不生产不消费）

| topic | 预留生产方（阶段） | key | 保留 | 契约草案（envelope `type` + `data`） |
|---|---|---|---|---|
| `market-quote` | PHASE3-04（B2）`data-collector` 的行情快照适配器；**只用公开 POC**（AkShare 已配置；东方财富为 POC 来源之一，新浪/腾讯回退），只对关注/持仓标的 | `code` | 7 天 | `type=MARKET.QUOTE_SNAPSHOT`；data: `code, market, price, prevClose, changePct, volume, amount, high, low, limitUp, limitDown, halted, quoteTime, fetchedAt, source, stale, isPoc` |
| `announcement-events` | PHASE3-04（B2）官方公告采集（巨潮/上交所/深交所/北交所官网；不付费） | announcementId | 30 天 | `type=ANNOUNCEMENT.PUBLISHED`；data: `announcementId, source, url, title, codes[], category, publishedAt, fetchedAt, contentHash, excerpt` |
| `alert-events` | PHASE3-03（B1）实时告警/处置生命周期 | dedupeKey | 30 天 | `type=ALERT.RAISED/UPDATED/ACKED/DISPOSITIONED/CLOSED`；data: `alertType, alertId, dedupeKey, severity, status, subject, ruleCode, ruleVersion` |

- `market-quote` 只承诺“平台收到快照后可见”，不承诺数据源实时；每条快照必带 `quoteTime`、`fetchedAt`、`source`、`stale`；`isPoc=true` 时页面/接口必须显示 POC 标识与数据年龄（B2 做 UI）。**不付费，不接 Tushare Pro/交易所授权/L1 等商业源**。
- `announcement-events` 必须带官方来源 URL 与 `publishedAt`；第一版只做“官方公告 + 关联持仓/关注 + 待复核”，不做情绪分数。
- `alert-events` 是 B1 的告警生命周期事件，B0 只建 topic；B1 必须按本表契约生产，告警本身仍以 `dedupeKey` 幂等。
- B0 不建这 3 个 topic 的任何消费者/生产者代码；契约若在 B1/B2 设计中调整，必须保持 §3.1 信封字段不变。

### 3.4 Topic 配置、保留与回放窗口

| topic | 分区（B0） | 副本 | cleanup.policy | retention.ms | 说明 |
|---|---|---|---|---|---|
| `trade-events` | 1 | 1 | delete | 2592000000（30 天） | 现有自动创建 topic，由 `init-topics` 显式设置保留 |
| `audit-events` | 1 | 1 | delete | 2592000000（30 天） | 同上；无 outbox，保留窗口即回放上限 |
| `market-quote` | 1 | 1 | delete | 604800000（7 天） | 预留；B2 启用前无消息 |
| `announcement-events` | 1 | 1 | delete | 2592000000（30 天） | 预留 |
| `alert-events` | 1 | 1 | delete | 2592000000（30 天） | 预留 |

- **不启用 compaction**：事件日志需要完整历史才能回放；全部 `cleanup.policy=delete`。
- 当前单 broker、单分区：同一分区内按 offset 有序；B0 明确**不依赖全局到达顺序**，只依赖 event time + watermark。扩分区是容量决策（后续只增不减），B0 不需要。
- 现有 `KAFKA_AUTO_CREATE_TOPICS_ENABLE=true` 保留（不破坏旧链路）；`init-topics` 先等 Kafka 就绪，再对 **5 个 topic 一律 `--create --if-not-exists`（全新环境也可用）**，随后用 **`kafka-configs.sh --alter --entity-type topics --entity-name ... --add-config retention.ms=...`** 显式固化（Kafka 3.7 的 `kafka-topics.sh` 无 `--add-config`，实现已改用 kafka-configs），最后 `--describe` 为证。broker 不可达/命令失败必须非 0 退出，不得静默。
- 回放窗口：等于保留窗口。**超出 30 天的 `audit-events` 无法重放**（无源端 outbox）；`trade-events` 可由 outbox 按 eventId 重投。B0 不承诺无限期重放。
- 回放边界使用 **offset**（精确）为主，可选 Kafka record timestamp 作为便利；不用 `occurredAt` 当回放边界（事件时间可能乱序）。

---

## 四、时间语义、幂等、重放与 Checkpoint

### 4.1 四个时间与交易日（不可混用）

| 时间 | 定义（规范化后存 `Asia/Shanghai`，MySQL `datetime(3)`） | 用途 |
|---|---|---|
| `occurred_at`（event time） | 信封 `occurredAt`：业务事实发生时刻 | watermark、迟到判定、按事件时间排序/窗口（B1） |
| `received_at`（ingest time） | Kafka record timestamp（缺省元数据时间） | 观测采集延迟、排障 |
| `visible_at`（可见时间） | 首次成功写入 `stream_event_record` 的服务端时间 | **as-of 边界**：一切“当时可见”查询用 `visible_at <= as_of` |
| `published_at` | 生产者写出时间（可选） | 观测生产到接收延迟 |
| `trade_date` | 业务交易日：优先 `data.tradeDate`（`yyyy-MM-dd`），否则 `occurred_at` 的上海日期（B0 恒有值） | 按交易日聚合（日终快照）、与 `market_calendar` 对齐 |

- **事件时间 ≠ 交易日**：`ORDER_FILLED` 的 `occurredAt` 是成交记账时刻（现有生产者为 `OffsetDateTime.now()`），`tradeDate` 才是成交归属交易日。水印用事件时间；日终按 `trade_date`。**Lead 确认（2026-12-26）：** `occurredAt` 沿用 `OffsetDateTime.now()`（事件发生/发布时间，非 `trade_date` 09:30）；`occurredAt` 不等同交易日/业务时间，`trade_date` 为单独字段。
- **不得用 `now()` 猜交易日**：日终必须传 `tradeDate`，并用 `market_calendar.is_open` 校验；as-of 必须显式或由快照记录。

### 4.2 Watermark 与迟到

- 事件时间提取：`occurredAt` → epoch ms；水印：`forBoundedOutOfOrderness(30s)`（可配 `watermarkOutOfOrderMs`，默认 30000）；空闲分区 `withIdleness(60s)`。单分区时水印 = 已见最大 occurredAt − 30s。
- **迟到定义**：记录处理时若 `occurred_at < 当前 watermark`，标记 `late_arrival=1` 并累加 `late_count`。**B0 永不因迟到丢弃记录**：canonical store 照常幂等写入，便于审计与补算。
- **未来时间**：规范化时若 `occurredAt > now + 60s`（`maxFutureSkewMs` 默认 60000）→ DLQ `EVENT_TIME_FUTURE`，不进 canonical、不进 watermark；不把未来时间当事件时间。
- B0 不做窗口聚合；窗口/允许迟到（allowedLateness）是 B1 规则的职责。B1 必须自行说明：窗口关闭后到达的迟到事件如何补算或标记，不能假定 B0 会补发。
- watermark 可观测：checkpoint 完成时把当前 watermark（若为有限值）写入 `stream_job_run.watermark_at`；无事件时水印不前进（单分区），B1 的窗口不能只靠水印触发。
- 乱序容差 30s、空闲判定 60s 均不是产品 SLA；按数据源/联调结果可调，但改参数要写入与账本 `metrics_json` 并记录版本。

### 4.3 幂等

- **业务身份**：`eventId`。`stream_event_record` 主键 `event_id`；另有唯一键 `(topic, partition_no, kafka_offset)`（同一 Kafka 记录不落两次）。
- **写入语义**：`INSERT ... ON DUPLICATE KEY UPDATE event_id = event_id`；若主键冲突，读取已有 `raw_payload_hash`：
  - hash 相同 → 幂等重复，不写、`duplicate_count++`；
  - hash 不同 → `EVENT_ID_CONFLICT` 进 `stream_dlq_event`（保留原始行不被覆盖），`dlq_count++`。
- **Flink 层**：Kafka source 为 at-least-once；checkpoint 恢复后可能重放上次 checkpoint 之后的消息，靠上面的幂等 sink 吸收。B0 不把去重放在 Flink keyed state（避免状态增长与恢复复杂度），数据库唯一键是唯一裁决者。
- **下游**：B1 的告警用 `dedupeKey` 幂等（B1 负责）；B0 canonical store 不写任何告警。
- 对账口径（B0 验收）：`stream_event_record` 内 `event_id` 唯一；同 `eventId` 行数恒为 1；重放后行数不增；DLQ 冲突记录可查。

### 4.4 重放

| 方式 | 范围 | 入口 | 结果 |
|---|---|---|---|
| Kafka offset 范围（B0 主方式） | `--from {"topic":[{"partition":0,"offset":100}]}` 到 `--to {"topic":[{"partition":0,"offset":200}]}`（to 不含） | `scripts/bigdata-ops.sh replay` 提交同代码有界 Flink 作业（`--startOffsets/--endOffsets`），`run_mode=REPLAY` | 同 eventId 幂等；ledger 新 logical run，`duplicate_count` 可见；不改原记录 |
| trade outbox 按 eventId 重投 | 单个/批量 outbox 事件（超保留也能用） | 既有 outbox reset→NEW→relay（eventId 不变） | 同 eventId 幂等 |
| Checkpoint/Savepoint 恢复 | 作业升级/故障恢复 | Flink savepoint（B0 只做运维文档，不自动） | 状态/位点回退；sink 幂等保证不重复 |
| 日终快照重建 | 指定 `tradeDate` + 新的 `as_of` | `daily-close --trade-date ... --as-of ...` | 新快照版本；旧快照不可变；同一 (type,date,as_of) 同 checksum |

- 重放参数（offset 边界）记入 `stream_job_run.input_from_offsets/input_to_offsets`；`replay_of_run_id` 可指向被重放的 LIVE run（可选）。
- **禁止**：重放时修改/删除 `stream_event_record` 原行；用重放绕过业务权限去写 `journal_entry`/`trade_*`；B0 不提供告警重放。
- 运行中的 LIVE 与 REPLAY 可以并存；二者都只写幂等 canonical store。
- **REPLAY 使用独立 group `flink-b0-stream-ingest-replay`**：不读取 LIVE group 的已提交位点，不提交 group 位点（`commit.offsets.on.checkpoint=false`）；LIVE 的 group 是 `flink-b0-stream-ingest-live`。

### 4.5 Checkpoint 与恢复（Flink）

- Checkpoint：interval **30s**、mode EXACTLY_ONCE、min-pause 10s、timeout 120s、max-concurrent 1、unaligned 关闭、externalized **RETAIN_ON_CANCELLATION**；存储 `file:///flink/checkpoint`（JM/TM 共享命名卷）。
- 重启策略：fixed-delay 3 次、每次 10s；仍失败 → 作业 FAILED。**账本终态写者按 run_mode 区分**：REPLAY 前台 attached 提交，main 在 `env.execute()` 返回/抛异常后写 SUCCESS/FAILED+finished_at，**捕获 `JobCancellationException` 时写 CANCELLED**（然后 rethrow 使脚本退出码非 0）；LIVE 用 `flink run -d`，main 只建 RUNNING 行、不写 SUCCESS，终态由 `reconcile-runs`（或 `stream-cancel`）读 Flink REST 回写：FINISHED→SUCCESS、FAILED→FAILED(`FLINK_JOB_FAILED`)、CANCELED→CANCELLED；REST 不可达且心跳 >120s → FAILED(`HEARTBEAT_TIMEOUT`)。**reconcile 只更新 `status='RUNNING'` 的行，不能把已 FAILED 的行改成 CANCELLED。**
- 提交/升级流程：新作业从 Kafka 已提交 offset（`committedOffsets(EARLIEST)`）起步，`commit.offsets.on.checkpoint=true`；启动时把 group 已提交位点写入账本 `committed_offsets`、解析后的起始位点写入 `input_from_offsets`；升级可 `flink cancel -s` 后 `-s <savepoint>` 恢复（可选运维手册，不自动）。
- 状态极小（B0 无可变业务状态；sink 幂等靠 DB），主机重启后 `bigdata-ops.sh stream-up` 从已提交 offset 重提即可无损（重复由 sink 吸收）。**B0 不做 Flink HA / JobManager 自动重启提交**。
- Savepoint/checkpoint 路径、Flink job id、checkpoint 编号/时间写账本（`checkpoint_no`、`checkpoint_at`）。

---

## 五、Flink / Spark 运行与部署

### 5.1 Flink 运行（常驻 2 容器）

- 根 compose 增加 `flink-jobmanager`、`flink-taskmanager`（**`image: flink:1.18.0-scala_2.12-java17`**；本机 Docker Hub 不可达，实现以 `docker/Dockerfile.flink` 构建本地 `hakira-ledger-flink:1.18.0-java17`（Temurin17 覆盖 flink 1.18.0 的 JDK11），已实测 `java -version`=17；宿主 8081 被占用 → compose 改映射 `127.0.0.1:18081:8081`，脚本/healthcheck 用 `FLINK_REST_URL` 默认 18081；容器名 `hakira_ledger_flink_jobmanager`、`hakira_ledger_flink_taskmanager`；**hostname 用连字符** `flink-jobmanager` / `flink-taskmanager`——历史坑：下划线 hostname 导致 Flink/Spark URI 解析失败）。**JDK 17 硬要求**：模块 `java.version=17` 且 Spring Boot 3 需 Java17，镜像 `java -version` 必须为 17，否则 `UnsupportedClassVersionError`；**不得退回默认 JDK11 镜像，也不得把模块降到 Java11**。若该 tag 不可用，用自定义 Dockerfile 固定 Temurin 17 + Flink 1.18.0 并在 task-4 实测；验收含 `java -version`。
- JM：`command: jobmanager`，`JOB_MANAGER_RPC_ADDRESS=flink-jobmanager`，`jobmanager.memory.process.size: 1024m`；TM：`command: taskmanager`，`taskmanager.numberOfTaskSlots: 4`、`taskmanager.memory.process.size: 2048m`；两者 `TZ=Asia/Shanghai`、同一 `hakira_ledger_net`、`restart: unless-stopped`。**实现注记**：本机 Docker VM 7.7GiB，按上述值启动后 Nacos 被 OOM 杀掉；task-4 已把 JM 调为 512m、TM 768m、slots 2（细节见详细设计 §7.4），实测 Nacos 稳定。
- 端口：JM Web UI/REST `127.0.0.1:8081`（仅本机；不要 0.0.0.0 对外开放）；不占用 Spark 的 8080/7077。
- `FLINK_PROPERTIES` 用 YAML 块或单引号字符串（历史坑：未加引号的冒号会被 compose 解析成 map）；checkpoint/savepoint 目录配到共享卷。
- 作业 jar：`hakira-ledger-flink` 用 `maven-shade-plugin` 产出 **job jar**，**三处路径统一**为 `hakira-ledger-flink/target/hakira-ledger-flink-job.jar` → 挂载目录 `./hakira-ledger-flink:/opt/flink/hakira-ledger-flink:ro`（容器内 `/opt/flink/hakira-ledger-flink/target/hakira-ledger-flink-job.jar`，避免单文件 bind 重建后 inode 过旧）→ `stream-up` 提交同路径（`finalName=hakira-ledger-flink-job`，`outputDirectory=target`）。Flink core `provided`，**shade 排除 `org.springframework.boot:*` / `org.springframework:*`（Spring Boot starter）；同时排除 `ch.qos.logback:*` / `org.apache.logging.log4j:*`（logback / log4j-to-slf4j；或把 starter 设 `provided`）**；包含 kafka-connector、MySQL Driver、Jackson；**不能用 Spring Boot fat jar 当 Flink 用户 jar**。
- 并行度 1（B0）；Kafka source 2 个 topic、1 分区；单作业足够，B1 的规则作业另发（PHASE3-03）。
- 容器启动 ≠ 作业启动：compose up 只起 JM/TM，**必须** 再执行 `stream-up`；healthcheck 检查作业状态，不能只看容器。

### 5.2 Spark 日终骨架（one-shot，不常驻）

- **B0 不引入常驻 Spark Master/Worker**：`spark-submit --master local[2]` 由一次性容器（compose profile `jobs` 的 `spark-job`）执行；**镜像由 `docker/Dockerfile.sparkjob` 固定 JDK 17**（`apache/spark:3.5.0` 默认镜像是 JDK11，不可直接用；推荐以 `eclipse-temurin:17-jre-jammy` 为基、多阶段从 `apache/spark:3.5.0` 拷贝 `/opt/spark`，或选用已实测为 JDK17 的 Spark 3.5.0 tag；构建后必须 `java -version`=17、`spark-submit --version` 通过）。spark job jar 三处路径统一为 `hakira-ledger-spark/target/hakira-ledger-spark-job.jar` → 镜像 `/opt/spark/jars/hakira-ledger-spark-job.jar` → `spark-submit` 参数；shade 排除 Spring Boot starter 及 logback/log4j-to-slf4j（或 starter 设 provided）。容器退出即结束，不占常驻内存。
- 旧 `file/docker-compose-bigdata.yml`（4 容器）**不纳入根 compose、不单独启动**；Lead 2026-12-26 已确认**标为历史、不删除**，由 Lead 在文件顶部注明被 PHASE3-02 根 compose 的 Flink 服务取代（`NAMING-CONVENTIONS` 的 8080/8081/7077 说明不动）。
- 触发：**B0 不新增调度器**；`bigdata-ops.sh daily-close --trade-date T [--as-of ...]` 手工/宿主 cron 触发。自动日跑编排是 PHASE3-10（A3）职责，届时复用同一 `quant_pipeline_run`。
- 依赖：MySQL Connector/J 必须显式指定 driver `com.mysql.cj.jdbc.Driver`（历史坑）；Spark session `spark.sql.session.timeZone=Asia/Shanghai`；JDBC URL `useSSL=false&serverTimezone=Asia/Shanghai`。
- 退出码：SUCCESS 0；FAILED/质量门槛失败 1；SKIPPED（非交易日）0 并写明原因。

### 5.3 Compose 变更与容器数

- 根 compose 从 **15** 个常驻容器变为 **17**（+ `hakira_ledger_flink_jobmanager`、`hakira_ledger_flink_taskmanager`）；`spark-job` 是 profile `jobs` 下的一次性服务，不计常驻容器、`docker compose up -d` 不启动它。
- 新命名卷：`hakira_ledger_flink_ckpt`、`hakira_ledger_flink_savepoints`（挂 JM/TM）；JM 只读挂 job jar 文件（`hakira-ledger-flink-job.jar`）。**Flink 镜像以非 root 用户 `flink` 运行**，命名卷必须先归其所有：增加一次性 `flink-volume-init`（busybox，`user: "0:0"`，`chown -R <FLINK_UID>:<FLINK_GID>`，UID/GID 以镜像 `id flink` 实测为准，通过环境变量 `FLINK_UID/FLINK_GID` 注入），JM/TM `depends_on: condition: service_completed_successfully`；并验收 `docker exec ... id` 与 checkpoint 可写。一次性 init 容器不计常驻（常驻仍 17）。
- 环境变量（与现有应用同口径）：`HAKIRA_DB_URL`（含 `useSSL=false&serverTimezone=Asia/Shanghai`）、`HAKIRA_DB_USER`、`HAKIRA_DB_PASSWORD`、`KAFKA_BOOTSTRAP_SERVERS=kafka:9092`、`TZ=Asia/Shanghai`。B0 增加的大数据表读写账号建议单独最小权限（生产必须）；dev 可沿用现有 compose 根账号。
- 实施时必须同步（Lead）：`AGENTS.md` 的“共 15 容器”相关表述、`docs/design/phase2/PHASE2-11-MARKET-DAILY-DOCKER-DESIGN.md` 不再扩写历史阶段、healthcheck 的容器/作业检查。
- 回退：停掉/删除 Flink 服务即可；新增表独立，不动旧表旧数据。

### 5.4 观测与 Ops

| 观测点 | 来源 | 阈值/动作 |
|---|---|---|
| Flink 作业状态 | `GET http://127.0.0.1:8081/jobs/overview`（作业名 `b0-stream-ingest-normalize`）；JM/TM 容器状态 | 不 RUNNING → healthcheck FAIL；ops `stream-up` |
| Checkpoint | Flink REST `/jobs/{id}/checkpoints`；`stream_job_run.checkpoint_no/at` | 超过 5 分钟无新 checkpoint → 查 JM/TM 日志；连续失败 → 重启策略耗尽后 FAILED |
| 心跳 | `stream_job_run.heartbeat_at`（≤30s 更新） | RUNNING 且 >120s 无心跳 → API `stale=true`；`reconcile-runs` 读 Flink REST：终态→FAILED/CANCELLED，REST 不可达且心跳过期→FAILED（`HEARTBEAT_TIMEOUT`） |
| 终态回写 | `reconcile-runs`（LIVE）、`stream-cancel`（取消后轮询 REST）、REPLAY 前台 main | LIVE 不存在“main 返回→SUCCESS”；REPLAY 成功/失败/取消由 main 落终态（取消为 `JobCancellationException` → CANCELLED）；reconcile 仅更新 RUNNING 行，不把 FAILED 改 CANCELLED |
| DLQ 处理 | `bigdata-ops.sh resolve-dlq --dlq-id ... --reason ...` | OPEN→RESOLVED（写 resolved_at/resolved_by/resolve_reason）；不自动重放，修复后用 `replay` 按 offset 重投；as-of 质量按 resolved_at 判定当时是否 OPEN |
| 位点/计数 | `stream_job_run.input_from_offsets/input_to_offsets/input_count/output_count/duplicate_count/late_count/dlq_count` | 计数不涨而 Kafka 有积压 → 查 source/日志 |
| DLQ | `stream_dlq_event`（OPEN）/ API | 出现 OPEN 即需查看；日终质量 `DAILY_DLQ_OPEN` HIGH → 失败 |
| 质量/快照 | `data_quality_result`、`data_snapshot`、API | `status=FAIL` 必须人工看；快照不可变，重建用新 as_of |
| Kafka | `kafka-topics.sh --describe`（retention/分区）、`kafka-consumer-groups.sh --describe`（group 位点，若启用） | topic 缺失/保留不符 → `init-topics` |
| 日志 | `docker logs --since 5m hakira_ledger_flink_jobmanager|taskmanager` 的 ERROR/Exception | 持续 ERROR 必须查根因，不能视为刷屏 |

- 扩展 `scripts/docker-healthcheck.py`：新增 Flink JM/TM 容器、作业 RUNNING、checkpoint 新鲜度、stream_job_run 心跳（通过 API 或账本查询）、B0 只读 API 200；错误日志扫描加入 Flink 容器。**日终快照存在性在 B0 无自动调度时只做提示**（因为 daily-close 是手工触发）。
- 不引入 Prometheus/Grafana/Alertmanager（B0 不做通知渠道）；告警通知是 B1/后续。
- **B0 内部时效目标**：Kafka 记录追加 → `stream_event_record` 可见 p95 ≤ 10s（sink 每 1s / 50 条 flush，不含源端延迟）；AC-01 以 ≤30s 作为验收上限。这不是产品 SLA（B1 的“事件提交→风险卡片 ≤60s”另计，并拆分平台/数据源延迟）。
- `scripts/ci-local.sh` 去掉对 `hakira-ledger-flink`、`hakira-ledger-spark` 的构建排除，把两模块的单测纳入本地门禁（依赖需要预先拉取到 `.m2repo`，实施时确认可离线构建）。

---

## 六、数据质量、快照、血缘与数据截至

### 6.1 数据质量

- **流式层（逐条）**：坏信封/坏时间/未知 schema/eventId 冲突 → `stream_dlq_event`，带 `reason_code`；计数进入 `stream_job_run.dlq_count`；作业不因单条坏事件失败（但问题可见，不静默吞）。
- **日终层（批）**：`data_quality_result` 存每条规则的 `severity/status/checked_count/failed_count/detail/run_id/as_of`；`scope=BATCH`（B0 只写批规则）。规则见 §6.4。
- **质量门槛**：任一 HIGH 规则失败 → `quant_pipeline_run` / attempt = FAILED（`error_code=QUALITY_GATE_FAILED`）；`data_snapshot` 记为 `status=FAILED`（可查证据，但**不是 PUBLISHED**，下游不得消费）；MEDIUM 失败 → `quality_status=WARN` 且继续 SUCCESS；全部 PASS → `PASS`。
- “失败不静默”：Spark 进程非 0 退出；账本/质量/快照三处可查失败；不允许把失败写成成功或吞异常。

### 6.2 快照（`data_snapshot`）

- 一次快照 = `snapshot_type`（B0：`STREAM_EVENT_DAILY`）+ `target_date` + `as_of` 的不可变清单：`row_count`、`checksum`、`source_refs_json`、`quality_status`、`status`（PUBLISHED/FAILED）、`run_id`。
- **as-of 切片**：`stream_event_record` 中 `trade_date = target_date` 且 `visible_at <= as_of`；快照只代表那个时刻“当时可见”的数据；之后才可见的事件不进旧快照。
- **checksum 算法**：按 `event_id` 升序，拼接 `event_id + "|" + raw_payload_hash + 换行`，取 SHA-256 hex。同一 (type, date, as_of) 重跑必须得到相同 checksum；不同 → 质量规则 `SNAPSHOT_CHECKSUM_REPRODUCIBLE` HIGH 失败。
- **不可变**：旧快照不更新；数据修订/补数据 → 用新的 `as_of` 生成新快照（新 id）。同一 (type,date,as_of) 重跑**仅当既有快照 status=PUBLISHED 且 checksum 相同**才复用同一 snapshot_id 并记录新 attempt；既有 FAILED 快照不得复用/覆盖，本次 run FAILED（`SNAPSHOT_ASOF_FAILED`），需换新 as_of 重建。
- 与现有 `market_dataset` 的关系：B0 不复用/不改 `market_dataset`（它是 collector 的数据集版本，没有 as_of/checksum）；`data_snapshot` 是平台通用快照清单，后续 PHASE3-05 可扩展。

### 6.3 血缘与 data-as-of

- **记录内嵌来源**（canonical store 每行）：`topic`、`partition_no`、`kafka_offset`、`raw_payload_hash`、`ingest_run_id`、`visible_at`、`occurred_at` —— 从一条规范化事件回到 Kafka 原记录与运行；B1 告警只要保存 eventId 就能回到证据。
- **边表 `data_lineage`**：`target_type/target_id` ← `source_type/source_id`，`relation`（DERIVED_FROM / AGGREGATES / CHECKS），`job_code`、`run_id`。B0 写：`SNAPSHOT ← RUN`、`SNAPSHOT ← STREAM_EVENT_RECORD(trade_date=T)`、`QUALITY ← SNAPSHOT` 等；B1 预留 `ALERT ← EVENT`、`DISPOSITION ← ALERT`。
- **一切带 as-of**：快照 `as_of`、质量 `as_of`、pipeline `data_cutoff`、事件 `visible_at`；只读 API 返回中包含 `asOf` 字段（无则 null）。
- 不能把“当前表里的数据”当“当天当时可见的数据”：历史评估/重放只能用 `visible_at <= as_of` + 对应运行账本。

### 6.4 B0 日终质量规则（初版）

| rule_code | 严重级 | 检查 | FAIL 条件 |
|---|---|---|---|
| `DAILY_HAS_EVENTS` | HIGH | T 日 as-of 前 canonical 事件数 > 0 | row_count = 0 |
| `DAILY_DLQ_OPEN` | HIGH | as-of 时点 T 日 OPEN 的 DLQ 数为 0：`first_seen_at` ∈ [T 00:00, T+1 00:00) 且 `first_seen_at <= as_of` 且（`resolved_at IS NULL` 或 `resolved_at > as_of`） | count > 0 |
| `DAILY_LATE_EVENTS` | MEDIUM | T 日快照内 `late_arrival=1` 的事件数为 0 | count > 0 → WARN |
| `SNAPSHOT_CHECKSUM_REPRODUCIBLE` | HIGH | 同一 (type,T,as_of) 已有快照时 checksum 必须一致 | 不一致 |
| `AS_OF_RANGE_VALID` | HIGH | `as_of` ≥ T 00:00:00 且 ≤ 当前时间 +60s（容差 60 秒） | 越界 |

- 规则集合/严重级在 B0 实现时固化到 Spark 代码与文档；新增规则必须留版本并在 `data_quality_result.detail` 中可解释。
- 空 T 日（无事件）被判 FAIL 是有意的：交易日没有事件是数据缺口，不应“成功空跑”。非交易日由日历判定 SKIPPED，不算失败；但 `market_calendar` **缺 T 行是数据缺口 → FAILED（`CALENDAR_MISSING`）**，不得当作 SKIPPED。
- 除 `AS_OF_RANGE_VALID` 的 now 容差判定外，其余质量规则只依赖 `(T, as_of)` 与 as-of 切片；DLQ 用 `resolved_at` 还原当时是否 OPEN；asOf 之后新增或关闭的 DLQ 不得影响旧 asOf 重跑。
- 既有 `status=FAILED` 快照不得复用；同 (type,T,as_of) 重跑不覆盖、不 PUBLISHED，run FAILED（`SNAPSHOT_ASOF_FAILED`），换新 as_of 重建。

---

## 七、运行账本

### 7.1 `stream_job_run`（流式作业，按 attempt 一行）

- 关键字段：`run_id`(PK)、`job_code`（`STREAM_INGEST_NORMALIZE`）、`job_version`、`run_mode`（LIVE/REPLAY）、`logical_run_key`、`attempt`（`UNIQUE(logical_run_key, attempt)`）、`status`、`flink_job_id`、`checkpoint_no/checkpoint_at`、`watermark_at`、`input_from_offsets/input_to_offsets`(JSON)、**`committed_offsets`(JSON，LIVE 启动时 group 已提交位点)**、`input_count/output_count/duplicate_count/late_count/dlq_count`、`started_at/heartbeat_at/finished_at`、`error_code/error_msg`、`replay_of_run_id`、`triggered_by`、`metrics_json`。
- **状态**：PENDING → RUNNING → SUCCESS / FAILED / CANCELLED。Flink 内部自动重启不新建 attempt（同一 run 行，`metrics_json` 可记 restart 数）；人工重试/重提 = 新 attempt（旧 attempt 终态不被改写）。
- **stale**：RUNNING 且 `heartbeat_at` 早于 3×心跳间隔（120s）→ 读接口计算 `stale=true`；`reconcile-runs` 将其置 FAILED（`HEARTBEAT_TIMEOUT`）。
- 写入方：Flink 作业启动时插入并随 checkpoint 更新；**REPLAY** 以前台 attached 运行，main 在 `env.execute()` 返回/抛异常后写 SUCCESS/FAILED + finished_at；**被取消时 main 捕获 `JobCancellationException` 写 CANCELLED 并 rethrow**；**LIVE** 用 `flink run -d`，main 只建 RUNNING、不写 SUCCESS，终态由 `reconcile-runs`（或 `stream-cancel` 后轮询）读 Flink REST 回写：FINISHED→SUCCESS、FAILED→FAILED(`FLINK_JOB_FAILED`)、CANCELED→CANCELLED；REST 不可达且心跳 >120s → FAILED(`HEARTBEAT_TIMEOUT`)，均写 finished_at。**reconcile 只更新 RUNNING 行，绝不把已 FAILED 改成 CANCELLED。** 读：quant API。

### 7.2 `quant_pipeline_run` + `quant_pipeline_run_attempt`（日终/批）

- `quant_pipeline_run`：逻辑运行，`UNIQUE(pipeline_definition_id, trade_date, stage)`；字段 `run_id`、`status`、`attempt`（当前最新尝试号）、`current_attempt_id`、`data_cutoff`、`triggered_by`、`created_at/updated_at`。
- `quant_pipeline_run_attempt`：每次尝试一行（`UNIQUE(run_id, attempt)`）：`attempt_id`、`status`、`started_at/finished_at`、`data_cutoff`、`input_snapshot_ids`、`output_snapshot_id`、`metrics_json`、`error_code/error_msg`、`triggered_by`。
- B0 只写一个 stage：`pipeline_definition_id=P3_B0_DAILY_CLOSE`、`stage=STREAM_DAILY_CLOSE`、`trade_date=T`；`run_mode` 先支持 NORMAL/BACKFILL（B0 中手动触发记 NORMAL）。PHASE3-10（A3）沿用同一账本与状态词表。
- 状态词表：PENDING / RUNNING / SUCCESS / FAILED / CANCELLED / SKIPPED（非交易日）；质量门槛失败 → FAILED。

---

## 八、权限与安全

1. **读接口**：`/quant/bigdata/**` 一律 `QuantPermission.require(roles, "QUANT_VIEW")`（角色来自网关 JWT → `X-User-Roles`）；缺权限 → 现有 1000 文案“无权限: 需要权限 QUANT_VIEW…”。`QUANT_VIEW`、`QUANT_MANAGE` 已在 `file/phase36_quant_rbac.sql` 初始化，**B0 不新增 RBAC 权限**。
2. **写/运维**：B0 不提供 HTTP 写接口（无 replay/submit 写端点；需要时另立设计）。`scripts/bigdata-ops.sh` 只能由有主机 Docker 权限的运维执行；每次触发把 `triggered_by`（`$USER` 或 `--triggered-by`）写入账本；重放/取消/日终均有账本行。`resolve-dlq` 必须带 `--reason` 并写 `resolved_by/resolved_at/resolve_reason`；`reconcile-runs` 只按 Flink REST/心跳回写账本终态。
3. **平台写边界**：Flink/Spark 只写 B0 新表（`stream_*`、`data_*`、`quant_pipeline_*`）；**绝不写** `journal_entry`、`trade_*`、`audit_finding`、`risk_alert`；对业务表只读。不会自动改账、自动平仓、自动交易。
4. **入口**：前端只能经 gateway 9000（B0 无前端改动）；Flink UI 绑 127.0.0.1；Kafka 只在内网 `kafka:9092`；MySQL 只在内网。
5. **凭据**：沿用 compose 环境变量模式，不在脚本/文档硬编码新密码；生产要求专用最小权限账号（dev 可沿用现有）。
6. **数据源**：不接付费源；POC 数据必须标 `source`/`isPoc`/`quoteTime`/`fetchedAt`（B2 落实）。

---

## 九、接口与表结构（概要，字段与 DDL 见详细设计）

### 9.1 新表（8 张，独立新表，不改旧表）

| 表 | 用途 | 关键键 |
|---|---|---|
| `stream_event_record` | canonical 事件（规范化、不可变；幂等） | PK `event_id`；UNIQUE `(topic, partition_no, kafka_offset)` |
| `stream_dlq_event` | 坏事件与原因 | UNIQUE `(topic, partition_no, kafka_offset, reason_code)` |
| `stream_job_run` | 流作业 attempt 账本 | UNIQUE `(logical_run_key, attempt)` |
| `quant_pipeline_run` | 日终/批逻辑账本 | UNIQUE `(pipeline_definition_id, trade_date, stage)` |
| `quant_pipeline_run_attempt` | 批每次尝试 | UNIQUE `(run_id, attempt)` |
| `data_quality_result` | 日终质量结果 | UNIQUE `(dataset, target_date, rule_code, run_id)` |
| `data_snapshot` | 不可变快照清单 | UNIQUE `(snapshot_type, target_date, as_of)` |
| `data_lineage` | 轻量血缘边 | UNIQUE `(target_type,target_id,source_type,source_id,relation)` |

- 迁移：`file/phase40_data_stream_platform.sql`（暂拟；幂等 `CREATE TABLE IF NOT EXISTS`；登记 `scripts/db-init.sh` 与 `目录约定.md`）。
- 预留但**不在 B0 建**：`market_quote_snapshot`、`news_event`/`news_event_stock`、`alert_disposition`、实时告警表（B1/B2 各自设计）；`alert_finding`/`risk_alert` 不动。

### 9.2 只读 API（gateway 9000 → quant 9045，`QUANT_VIEW`）

| 方法与路径 | 用途 |
|---|---|
| `GET /quant/bigdata/stream/jobs` | 每个 job 的最新 attempt + 计算 `stale` |
| `GET /quant/bigdata/stream/runs?jobCode=&status=&limit=` | 流作业 attempt 列表 |
| `GET /quant/bigdata/stream/runs/{runId}` | 流作业 attempt 详情（offset/计数/checkpoint/metrics） |
| `GET /quant/bigdata/stream/events/{eventId}` | canonical 事件 + 血缘（证据查询） |
| `GET /quant/bigdata/stream/dlq?limit=` | DLQ 列表（`OPEN`） |
| `GET /quant/bigdata/snapshots?type=&tradeDate=` / `GET /quant/bigdata/snapshots/{snapshotId}` | 快照清单/详情（含 as_of、checksum、lineage） |
| `GET /quant/bigdata/quality?dataset=&targetDate=` | 质量结果 |
| `GET /quant/bigdata/pipeline-runs?pipelineDefinitionId=&tradeDate=` / `GET /quant/bigdata/pipeline-runs/{runId}` | 日终账本 + attempts |

- 返回统一 `Result<T>`（`resultCode/errorCode/errorInfo/data`）；列表 `data.items` + `limit`/`total`，**不伪造分页**。
- B0 无 HTTP 写接口；查询空态返回空数组而非 500。实现时由 Lead 更新 `docs/design/API-DOCUMENT.md`。

---

## 十、实施步骤、验收与风险

### 10.1 实施顺序（W1–W3，参照阶段排期）

1. 迁移 SQL + 8 表 + 验证幂等（`scripts/db-init.sh` 登记）——先让数据模型可评审。
2. 事件信封规范化（纯函数）+ 单测：trade 现行信封、audit 旧格式、eventId 派生、拒绝码。
3. Flink 作业 LIVE：Kafka source → 校验/规范化 → watermark/迟到 → 幂等 sink/DLQ → 账本 → checkpoint；compose 加 JM/TM/卷；`init-topics` + `stream-up`；跑 AC-01~07（含 AC-16~18 终态）。
4. 有界重放 job（REPLAY）+ `replay` 命令；幂等验收 AC-02。
5. Spark `daily-close`：快照/质量/血缘 + `quant_pipeline_run` + attempt；AC-08~10（含 AC-15、AC-19、AC-21）。
6. quant 只读 API + `QUANT_VIEW`（AC-11）；healthcheck/ci-local 扩展（AC-12/13）。
7. Lead 同步 INDEX/ROADMAP/ARCHITECTURE/API-DOCUMENT/AGENTS（容器 17）、测试报告；用户验收。

### 10.2 验收用例（详细命令/断言见详细设计 §8）

| ID | 场景 | 期望 |
|---|---|---|
| AC-01 | 向 `trade-events` 注入一条新 `eventId` 的 `ORDER_FILLED` 事件 | ≤30s 内 `stream_event_record` 可见；`GET /quant/bigdata/stream/events/{eventId}` 返回规范化记录（topic/partition/offset/occurredAt/visibleAt）；账本 `output_count++` |
| AC-02 | 对同一 offset 区间执行 replay（前台 attached） | 行数不增；账本 REPLAY run SUCCESS（`finished_at` 非空、独立 replay group 未提交位点）、`duplicate_count>0`；无新增 DLQ；退出码 0 |
| AC-03 | 同 eventId 不同 payload 再发送 | `stream_dlq_event` 出现 `EVENT_ID_CONFLICT`；原 canonical 行不变 |
| AC-04 | 缺 eventId / 缺 occurredAt / 未知 schemaVersion / 非 JSON / occurredAt 超 now+60s | DLQ 分别带 `ENVELOPE_INVALID` / `EVENT_TIME_INVALID` / `SCHEMA_UNSUPPORTED` / `JSON_INVALID` / `EVENT_TIME_FUTURE`；作业仍 RUNNING；`dlq_count++` |
| AC-05 | 注入事件时间早于当前 watermark 的事件 | 仍入库，`late_arrival=1`，`late_count++`；账本 `watermark_at` 可见 |
| AC-06 | 完成一次 checkpoint 后重启 TM 或取消重提 | 作业恢复；无事件丢失；canonical 无重复；`checkpoint_no` 前进；`heartbeat_at` 新鲜 |
| AC-07 | LIVE 失败/取消后 reconcile；RUNNING 心跳过期 | 终止的 LIVE attempt 由 `reconcile-runs` 读 Flink REST 写 FAILED/CANCELLED（含 finished_at）；REST 不可达且心跳过期 → FAILED(`HEARTBEAT_TIMEOUT`)；重试生成 attempt 2、attempt 1 保留；API `stale=true` |
| AC-08 | `daily-close --trade-date T` | `quant_pipeline_run`（STAGE `STREAM_DAILY_CLOSE`）SUCCESS、attempt 1；`data_snapshot` 有 row_count/checksum/as_of；质量和血缘行存在；重跑同 as_of → attempt 2、同 checksum、仅复用 PUBLISHED snapshot、不新增 snapshot |
| AC-09 | as-of 后新增同 trade_date 事件，再查旧快照；换新 as_of 重建 | 旧快照 row_count/checksum 不变；新 as_of 生成新 snapshot_id；API 带 asOf |
| AC-10 | T 日无任何事件（或存在 OPEN DLQ）时 daily-close | `DAILY_HAS_EVENTS`/`DAILY_DLQ_OPEN` FAIL；run FAILED、snapshot `status=FAILED`（不 PUBLISHED）；脚本退出码非 0 |
| AC-11 | 无 `QUANT_VIEW` 调 `/quant/bigdata/**`；有 `QUANT_VIEW` 调 | 前者 1000 无权限；后者成功（经 gateway 9000 登录 token） |
| AC-12 | `docker compose up -d` 后 `docker compose ps`、topic describe、healthcheck、`java -version`、stream-up、replay 冒烟 | 根 compose 单项目 17 个常驻容器（15 + JM/TM），`spark-job` 不常驻；Flink JM/TM 与 spark-job 镜像 `java -version` 均为 17；`init-topics` 全新环境也可用；stream-up 与 replay 无 `UnsupportedClassVersionError` 且账本落终态；`flink` 非 root 用户可写 `/flink/checkpoint` 并有 checkpoint 成功；5 个 topic 的 retention 如 §3.4；Flink 作业 RUNNING；healthcheck 0 |
| AC-13 | 回归：trade→entry 记账、`AuditStreamConsumer`、PHASE2 基线/链、迁移幂等、`ci-local.sh`（含 flink/spark 构建）、`doc-lint.sh` | 全部通过；旧 `audit_finding`/`risk_alert` 语义与数据不变；15 个旧容器无新增 ERROR |
| AC-14 | 数据源边界 | 没有新增外部数据源/付费源；3 个预留 topic 无生产/消费代码；B0 无告警规则作业 |
| AC-15 | asOf 后新增 1 条 OPEN DLQ（`first_seen_at>asOf`）再重跑旧 asOf | 旧 asOf 的 `DAILY_DLQ_OPEN` 结果、退出码、checksum 不变、快照不变；新 asOf 才计入；该 DLQ 被 resolve（`resolved_at>asOf`）后旧 asOf 仍按当时 OPEN 计 |
| AC-16 | 成功 REPLAY 终态 | 前台 attached 结束 → `stream_job_run` REPLAY 行 `SUCCESS` + `finished_at` 非空；LIVE 账本不受影响 |
| AC-17 | 失败 REPLAY：**账本已写 RUNNING 之后**失败（如格式合法但越界/无效 offset，或临时停 DB 的隔离测试） | REPLAY 行 `FAILED` + `finished_at` + `error_code/error_msg`；main 写 FAILED 后 rethrow，`bigdata-ops.sh replay` 退出码非 0；不残留 RUNNING |
| AC-18 | 取消 LIVE（`stream-cancel`）以及取消 REPLAY（main 捕获 `JobCancellationException`） | LIVE：Flink REST `CANCELED` 后账本 `CANCELLED` + `finished_at`（reconcile 仅改 RUNNING 行）；REPLAY：main 写 `CANCELLED`；两者无 RUNNING 残留；后续 `stream-up` 新 attempt |
| AC-19 | 既有同 as_of FAILED 快照后重跑 | 不复用/不覆盖 FAILED 快照；run `FAILED`（`SNAPSHOT_ASOF_FAILED`）；换新 as_of 可成功 PUBLISHED |
| AC-20 | `resolve-dlq` | OPEN DLQ 带 reason resolve → `status=RESOLVED`、`resolved_at/by/reason` 落库；缺 reason 拒绝；不自动重放。**只有时间依赖/瞬态 DLQ（如 `EVENT_TIME_FUTURE`、DB 中断）可按原 offset 重放修复**；`JSON_INVALID`/`ENVELOPE_INVALID` 等内容非法原样重放仍进 DLQ，须修复生产者后新发新 offset/新 eventId |
| AC-21 | 日历行缺失 | `market_calendar` 无 T 行 → FAILED（`CALENDAR_MISSING`），非 SKIPPED；`is_open=0` → SKIPPED（`NON_TRADING_DAY`） |

### 10.3 风险与缓解

| 风险 | 级别 | 缓解 |
|---|---|---|
| W1–W3 三周范围偏大（8 表 + Flink + Spark + API + compose） | 高 | 严格只做本设计范围；不做 B1 规则/前端/调度；按 §10.1 顺序实施，垂直链路与账本优先；单测保底 |
| `audit-events` 无 eventId 的历史消息（仅 offset 派生，不能跨 offset 去重重复发布） | 高 | 已确认：B0 改 `AuditEventPublisher` 追加拿可空 eventId + 信封（保留旧扁平）；历史/无 eventId 事件仍 `DERIVED_OFFSET`，重复发布无跨 offset 去重为已知限制、不阻塞 B0 |
| 审计事件无 outbox，超出 30 天保留不可重放 | 中 | Lead 2026-12-26 已接受：保留 30 天并写入文档；B0 只承诺保留窗口内重放；需要更长留待后续 |
| Flink 打包/运行坑（Spring Boot fat jar、provided 依赖、JDBC 驱动、共享 checkpoint 卷、下划线 hostname、FLINK_PROPERTIES 冒号） | 高 | 详细设计写明 shade job jar、驱动随 jar、卷挂载、连字符 hostname、YAML 块；联调先跑 WordCount 式冒烟再上作业 |
| 容器数/健康检查/文档漂移（15 → 17） | 中 | 已确认 15→17；实现同步 healthcheck/ci-local；Lead 负责同步 AGENTS/ARCHITECTURE/测试报告 |
| 时区/时钟不一致导致迟到/as-of 误判 | 中 | 统一 `Asia/Shanghai`、DB URL `serverTimezone`、Spark session tz；所有时间用 offset 解析并落库 datetime(3)；未来 occurredAt（>now+60s）→ DLQ；AS_OF 容差收紧到 60s |
| 镜像默认 JDK11 与模块 Java17 不兼容（UnsupportedClassVersionError） | 阻断（v1.2 设计已修） | Flink 用 `flink:1.18.0-scala_2.12-java17`（tag 不可用则 Dockerfile 固定 Temurin17 + Flink 1.18.0）；Spark 由 Dockerfile 固定 JDK17；验收 `java -version`=17 与 stream-up/replay 冒烟；**不降 Java11** |
| LIVE 账本无终态写者（detached 下 main 立即返回） | 高（v1.2 设计已修） | REPLAY 前台 attached，main 写 SUCCESS/FAILED；LIVE 由 `reconcile-runs`/`stream-cancel` 读 Flink REST 回写终态；补 AC-16~18 |
| DLQ 无关闭路径 / 用当前状态判历史 as-of | 中（v1.2 设计已修） | 新增 `resolve-dlq`（必填 reason，写 resolved_at/by）；`DAILY_DLQ_OPEN` 用 `first_seen_at <= as_of` 且 `(resolved_at IS NULL OR resolved_at > as_of)`；AC-15/AC-20 |
| Flink 非 root 卷属主不可写 checkpoint | 中（v1.2 设计已修） | 一次性 `flink-volume-init` 以 root chown 到镜像 flink UID/GID，JM/TM `depends_on` completed；验收 `id` 与 checkpoint 成功 |
| MySQL 作为事件存储的容量/查询压力 | 低（B0） | B0 事件量小；加索引；预留未来评估 ClickHouse/Parquet，不提前引入 |
| B1 与 B0 耦合/重复告警 | 中 | B0 不产出告警；B1 设计必须声明旧 `AuditStreamConsumer` 的迁移/停用时机；共享账本与契约而非复制 |
| Spark 无自动调度，日常可能忘记跑 | 中 | B0 仅骨架，`daily-close` 运维命令 + healthcheck 提示；自动日跑是 PHASE3-10（A3）里程碑 |
| 单 broker / 无 Flink HA | 中 | 文档化；重启后 `stream-up` 从 committed offsets 恢复 + sink 幂等；非 B0 目标 |
| B0 写范围（原未含 quant/entry）**已关闭** | 中 → 已关闭 | Lead 2026-12-26 已同意扩展 T4：quant（只读 API）、entry（信封/eventId）、trade（schemaVersion）、API-DOCUMENT（仅 B0） |
| 预留 topic 契约与 B1/B2 设计不一致 | 低 | 契约以 §3.1 信封为准，预留数据字段草案可随 B1/B2 细化，不改信封 |

---

## 十一、与 PHASE3-03（B1）的边界

| 事项 | B0（PHASE3-02） | B1（PHASE3-03，另立设计） |
|---|---|---|
| 事件契约、topic、规范化 | **定义并实现**（§3）；audit 事件信封补字段 | 使用同一信封；可新增 `alert-events` 生产方（按 §3.3 契约） |
| Flink 作业 | 1 个：`STREAM_INGEST_NORMALIZE`（校验/幂等/watermark/迟到） | 规则作业：8 条可流式化规则 + 状态窗口；`STREAM-001/002` 迁移/旧 Java 消费者停用时机 |
| canonical 事件库 / DLQ / 账本 / 回放 | **提供**；B1 的 job 也用 `stream_job_run` | 只读使用；不修改 canonical 记录；按 eventId 取证据 |
| 告警/去重/统一视图/处置 | **不做** | 实时告警、`dedupeKey`、去重周期、`alert_disposition`、统一告警视图、证据链、权限（覆盖风控需独立权限 + 理由） |
| `audit_finding` / `risk_alert` | 不改 | 统一展示/兼容；不强行合并旧表 |
| 日终快照/质量/血缘 | `STREAM_EVENT_DAILY` 骨架 | 流批结果对账、规则流批一致性（B1/B3 边界） |
| 数据源 | 无新外部源；预留 3 topic | 只用已有事件；公告/行情是 B2（PHASE3-04） |
| 前端 | 无 | FE-6 实时风险与运营中心 |
| 调度/自动确认 | 无 | 无（PHASE3-10 A3） |

**B0 → B1 交接条件**：AC-01~21 通过；B0 设计与详细设计评审通过；`/quant/bigdata/**` 只读接口可用；LIVE ingest 对 `trade-events`、`audit-events` 都有效；B1 设计的规则只消费 B0 契约/账本/回放，不绕过幂等与权限。**B1 不得修改 B0 的 canonical 表结构**（需要时先升 schemaVersion/另立设计）。

---

## 十二、决定记录（Lead 2026-12-26 已确认 8 项）

> 2026-12-26 设计评审：Lead 同意 B0 方向与最小垂直链路，并将 v1.0 的 8 项开放问题确认为以下决定（均不阻塞 B0）。以下“待确认”已全部关闭。

| # | 决定（Lead 2026-12-26） | 对设计的影响 |
|---|---|---|
| 1 | 同意扩展 T4 写范围：`hakira-ledger-quant`（只读 API）、`hakira-ledger-entry`（`AuditEventPublisher` 补信封/eventId，向后兼容）、`hakira-ledger-trade`（`schemaVersion`）、`docs/design/API-DOCUMENT.md`（仅 B0）。 | §1.1/§2.3 的写范围提醒改为已确认决定；详细设计 §1.1 同步 |
| 2 | API 归 quant 服务，只读 `/quant/bigdata/**`（`QUANT_VIEW`）；B0 不做 HTTP 写/重放，重放与启停走 `scripts/bigdata-ops.sh` 并记账本。 | D8、§8、§9.2 确认不变 |
| 3 | `trade-events`/`audit-events` 显式 30 天；新建 `market-quote`(7d)、`announcement-events`(30d)、`alert-events`(30d) 三个预留 topic（1 分区/1 副本/delete）；B0 只建、不生产不消费。 | §3.3/§3.4 确认 |
| 4 | Spark 用一次性 `local[2]` 容器，不常驻 Master/Worker；旧 `file/docker-compose-bigdata.yml` **标为历史、不删除**，顶部注明被替代（Lead 处理该文件）。 | §5.2 与详细设计 §1.1 表更新为“标历史” |
| 5 | 容器 15 → 17（Flink JM/TM）；`AGENTS.md`/healthcheck/文档收口由 Lead 负责。 | §5.3 确认 |
| 6 | `audit-events` 增补 `eventId`（可空）+ 信封，保留旧扁平字段；legacy audit 仍按 `topic|partition|offset` 派生稳定 eventId，重复发布该兜底无跨 offset 去重（已知限制）。 | §3.2/§3.4 与详细设计 §3.4/§3.5 措辞更新 |
| 7 | `occurredAt` 沿用 `OffsetDateTime.now()`（事件发生/发布时间，非 `trade_date` 09:30）；文档明确它不等同交易日/业务时间，`trade_date` 是单独字段。 | §4.1 明确确认 |
| 8 | 接受 30 天/7 天保留及 audit 无 outbox 的重放窗口限制，记入风险；不阻塞 B0。 | §3.4、§10.3 风险记录 |

**遗留（不阻塞 B0，实现期验证/后续阶段处理）：**

- Flink connector 的 offset 形式 bounded 读（`setBounded(OffsetsInitializer.offsets(...))`）等实现细节在 task-4 联调时验证；不支持则按详细设计 §4.3 的替代写法（需单测覆盖）。
- 预留 topic 的 `data` 字段草案可在 PHASE3-03/04 设计时细化，不得改动 §3.1 信封字段。
- 超出保留窗口的 audit 重放、重复发布去重等已知限制按决定 6/8 接受，后续需要时另立设计（如审计 outbox）。

> **v1.2 评审修订：** b0-reviewer 的 B1–B3 与 9 项非阻塞已全部落实（详见 §十三 与详细设计 §1.1/§4/§5/§7/§8）。

---

## 十三、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-26 | 首版：PHASE3-02 B0 总体设计（目标/非目标、B0 最小垂直链路、事件契约与 topic 预留、时间语义/watermark/迟到/幂等/重放/checkpoint、Flink/Spark 运行与部署、质量/快照/血缘/as-of、运行账本、权限、接口与表概要、验收用例、风险、与 B1 边界、开放问题） |
| v1.1 | 2026-12-26 | 按 Lead 2026-12-26 确认的 8 项决定收口：T4 写范围扩展（quant/entry/trade/API-DOCUMENT）；API 归 quant 只读且无 HTTP 写；Kafka 30d/7d 与 3 个预留 topic；Spark one-shot local[2] 与旧 bigdata compose 标历史不删除；容器 15→17（Lead 同步文档）；audit eventId 可空+信封（legacy offset 派生，已知限制）；occurredAt 语义确认；§十二“开放问题”改为“决定记录”，风险表同步 |
| v1.2 | 2026-12-26 | 按 b0-reviewer 评审修订：**B1** Flink/Spark 镜像固定 JDK17（`flink:1.18.0-scala_2.12-java17`；Spark 用 Dockerfile 固定 JDK17，不降 Java11），验收加 `java -version` + stream-up + replay 冒烟；**B2** `DAILY_DLQ_OPEN` 加 `first_seen_at <= as_of` 且 `resolved_at > as_of`（全部质量规则按 (T,as_of) 切片，AS_OF 容差收紧 60s），新增 AC-15；**B3** 账本终态按 run_mode 明确（REPLAY 前台 main 写终态；LIVE 由 reconcile-runs / stream-cancel 读 Flink REST 回写），新增 AC-16~18；**非阻塞**：快照只复用 PUBLISHED（FAILED 不复用，SNAPSHOT_ASOF_FAILED）、`committed_offsets`/启动位点落库、REPLAY 独立 group 不提交、job jar 路径三处统一且 shade 排除 Spring Boot、全新环境 init-topics `--create --if-not-exists`、日历缺行 FAILED、`resolve-dlq`、未来 occurredAt 进 DLQ（EVENT_TIME_FUTURE）、Flink 非 root 卷 `flink-volume-init` chown、AS_OF 容差 60s；新增 AC-19~21 |
| v1.3 | 2026-12-26 | 按 Lead 4 条澄清：REPLAY 取消由 main 捕获 JobCancellationException 写 CANCELLED（reconcile 仅更新 RUNNING 行、不把 FAILED 改 CANCELLED）；AC-17 失败 REPLAY 须在账本 RUNNING 后失败（格式合法但无效/越界 offset），main 写 FAILED 后 rethrow、脚本非 0；AC-20 原 offset replay 仅限时间依赖/瞬态 DLQ，格式/内容非法须修好后新发新 offset；shade 追加排除 logback/log4j-to-slf4j（或 starter provided）；详设 normalize 伪代码显式传 nowMs（与 §3.1 对齐） |
| v1.4 | 2026-12-26 | 实现补验：Spark compose 镜像/JDK17/daily-close 已实测；B0 tests 从 23→79；healthcheck 补 Flink 日志扫描与 checkpoint 新鲜度；reconcile 加 PENDING 超时；移除 --runId 死参数；记录非 root、列表 JSON 等实现偏差 |
