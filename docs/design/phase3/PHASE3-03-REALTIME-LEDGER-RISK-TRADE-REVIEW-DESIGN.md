# PHASE3-03 实时账簿风控与交易流水复核（B1）— 设计文档

> **文档 ID：** DOC-PHASE3-03-DESIGN
> **版本：** v1.4 · 2026-12-26
> **阶段：** PHASE3-03（三期 B1：实时账簿风控与交易流水复核）
> **状态：** 🧪 设计 v1.4 评审通过；实现与独立实现 review 通过（首轮 3 blocking 已关闭）；待用户验收
> **维护人：** hakira
> **模块：** hakira-ledger-flink（新作业 `STREAM_RISK_REVIEW`）· hakira-ledger-quant（`/quant/realtime/**` 只读 + 处置写）· `file/phase41_realtime_alert*.sql` · `scripts/realtime-ops.sh` · docker-compose（quant 增加 Kafka 生产者环境变量）· 前端 FE-6 契约
> **上游：** [三期 B 大数据与实时智能 — 设计](BIG-DATA-REALTIME-INTELLIGENCE-DESIGN.md) · [第三期量化研究分析与大数据平台 — 总体设计](QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md) · [第三期阶段步骤与排期 — 设计文档](THIRD-PHASE-STAGE-PLAN-DESIGN.md) · [PHASE3-02 数据与流批平台底座 — 设计](PHASE3-02-DATA-STREAM-BATCH-PLATFORM-DESIGN.md)
> **关联：** [PHASE3-03 详细设计](../../detailed-design/phase3/PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-DETAILED-DESIGN.md) · [PHASE3-02 详细设计](../../detailed-design/phase3/PHASE3-02-DATA-STREAM-BATCH-PLATFORM-DETAILED-DESIGN.md) · [FE-6 实时风险与运营中心 — 总体设计](../../frontend/design/FE-6-REALTIME-RISK-OPERATIONS-DESIGN.md) · [ARCHITECTURE](../ARCHITECTURE.md) · [API-DOCUMENT](../API-DOCUMENT.md) · [ROADMAP](../../requirements/ROADMAP.md) · [INDEX](../../INDEX.md) · [PHASE2-03 审计规则引擎](../phase2/PHASE2-03-AUDIT-RULES-DESIGN.md) · [PHASE2-06 组合风控](../phase2/PHASE2-06-PORTFOLIO-RISK-DESIGN.md)

> **阶段定位：** 三期 B（大数据与实时智能）的第一垂直切片：用 B0 的事件底座，把「已有高价值审计规则 + 有状态窗口 + 订单→成交→凭证→账簿链路复核」做成可处置的实时告警产品，并提前落地 A5 的告警语义基础（去重 / 知悉 / 处置 / 关闭留痕 / 覆盖风控权限）。
> **本轮约束：** 只新增本设计与详细设计两份文档；不改代码、不改 INDEX/ROADMAP/ARCHITECTURE、不改 API-DOCUMENT、不 commit。实现须等 PHASE3-02 门禁通过且 Lead/用户批准开工。
> **前置交接：** PHASE3-02 B0 的事件契约 v1.0、`stream_event_record`、`stream_job_run`、`stream_dlq_event`、`data_lineage`、`/quant/bigdata/**` 只读接口与 `scripts/bigdata-ops.sh` 已按设计落地（实现完成、独立验证中，见 PHASE3-02 测试报告）。B1 不修改 B0 的 canonical 表结构与 ingest 作业。
> **评审修订（v1.1，2026-12-26）：** 按 Lead / b0-reviewer 的 5 条 blocking + 7 条非阻塞修订：① 抑制优先、全分支安静（活跃告警在抑制期也不写 ALERT.UPDATED）；② 窗口 Agg 增加 seenEventIds 按 eventId 聚合幂等；③ as-of 用 disposition `seq` + `state_after_json` 快照重建、observations 统一按 `visible_at` 过滤；④ LIVE fresh 从 latest() 起步不回填，历史回填仅走有界 risk-replay（`origin=REPLAY` 默认视图排除）；⑤ 补 `publishedAt` / `receivedAt` 契约与四元组验收。另：`VOUCHER_BOOKING_MISMATCH` 拉入 MUST（共 12 条）；`legacy_superseded` 种子改 0、由 cutover 置 1；统一 `occurrence_key` 为唯一幂等键（`dedupeKey` 仅告警分组）；幂等插入只吸收 duplicate-key；补充人工业务流程动作映射。
> **评审修订（v1.2，2026-12-26）：** 按 Lead v1.1 focused 复核（2 条新 blocking + 5 小项）：**N1** `AUDIT.TRADE_BOOKED` 在记账事务提交前就 publish，`VOUCHER_BOOKING_MISMATCH` 必须经 `CommitVisibilityGate`（processing grace 3000ms + 重试 `[2000,5000,10000]`）确认 `journal_entry` 已提交可见后才评估；不可见不产生 Hit，耗尽写 `alert_eval_skip(LOOKUP_NOT_VISIBLE)`；**N2** 默认可见性改按 `realtime_alert.has_live_occurrence`（存在任何 LIVE occurrence 即默认可见；REPLAY 建出的告警被 LIVE 命中后置 1，origin 仍 REPLAY）；`includeReplay`/`origin`/asOf 同步；另补 AC-21 `ORDER_FILL_CHAIN_INVALID` 与 AC-22 `VOUCHER_BOOKING_MISMATCH` 端到端、删 amountLt 残留、补 seenEventIds 生命周期/上限、as-of 串行前提与 seq 取回说明。

---

## 0. 摘要

**B1 不是「再堆一个 Flink 作业」，而是把账簿与交易链路里确定性最高的异常，从「手工/5 分钟批跑才发现」变为「有负责人、有证据、有时限、可处置、可回看」的实时告警。**

B1 的交付是一条垂直链路：

1. 新 Flink 作业 `STREAM_RISK_REVIEW` 直接消费 `trade-events` / `audit-events`，复用 B0 的 `EventEnvelopeNormalizer`，按事件时间/水印/窗口计算，产出命中 `AlertHit`。
2. 规则目录 v1.0 首版 12 条：既有 2 条流规则迁移（STREAM-001/002）、3 条批规则 1:1 流化（BIG_AMOUNT / FILL_WITHOUT_VOUCHER / NEGATIVE_CASH）、**2 条交易链路复核（ORDER_FILL_CHAIN_INVALID 订单→成交、VOUCHER_BOOKING_MISMATCH 凭证↔账簿）**、5 条有状态窗口规则（DUPLICATE_FILL_EVENT / MULTI_REVERSAL_5M / HIGH_RISK_OPS_5M / TRADE_BURST_1M / ACCOUNT_DAILY_AMOUNT）。**不默认 8 条批规则一次全流化**。
3. 实时告警数据模型：`alert_rule`、`realtime_alert`、`alert_occurrence`、`alert_disposition`、`alert_suppression`、`alert_eval_skip`、`alert_event_outbox` 七张新表（`file/phase41_realtime_alert.sql`）；dedupeKey + 去重周期 + occurrence 唯一键保证「同键窗口内不重复、重放不重复」。
4. 告警生命周期：OPEN → ACKNOWLEDGED → IN_PROGRESS → PENDING_REVIEW → RESOLVED / FALSE_POSITIVE / DUPLICATE / OVERRIDDEN；**ACK 只代表知悉**；高等级（HIGH/CRITICAL）关闭必须填结果 + 理由 + 依据并经第二人复核；**覆盖风控**需独立权限 `RISK_OVERRIDE` + 理由 + 审计；不提供删除告警；不自动改账/平仓。
5. 统一只读视图聚合 `realtime_alert`、旧 `audit_finding`、旧 `risk_alert` 三源；旧表不改，旧生产方在切换后停写（不再双写）；已接管的旧 finding 标 superseded；旧 `risk_alert` 的旧接口继续可用。
6. 首版 API 放 `hakira-ledger-quant` 的 `/quant/realtime/**`（经 gateway 9000）：只读列表/摘要/详情/证据/规则/评估跳过 + 一个通用处置写接口 `POST /quant/realtime/alerts/{alertId}/dispositions`；新增 RBAC 权限 `ALERT_VIEW`、`ALERT_DISPOSE`、`ALERT_CLOSE_REVIEW`、`RISK_OVERRIDE`。
7. 运行与验收：复用 `stream_job_run` 账本和 B0 的回放机制；新增 `scripts/realtime-ops.sh`；注入/回放验证 ≤60s 目标语义；只读观测业务表，**不写** `journal_entry`/`trade_*`/`audit_finding`/`risk_alert`/`stream_event_record`。

**关键决定（供评审）：**

| # | 决定 | 说明 |
|---|---|---|
| D1 | 输入直连 Kafka，复用 B0 normalizer | B1 新作业使用独立 group 消费 `trade-events` + `audit-events`；`stream_event_record` 只作证据与补偿查询；不改 canonical、不写 canonical。 |
| D2 | 规则分批：首版 12 条，不一次流化 8 条 | 2 条旧流 + 3 条批规则 1:1 + 2 条交易链路复核（订单→成交、凭证↔账簿）+ 5 条窗口；`CASH_MISMATCH`/`COST_MISMATCH` 等归 PHASE3-05 全量审计。 |
| D3 | 事件时间 + 自查水印 + 有界迟到 | 乱序容差 30s；空闲时按墙钟推进水印（不超过 now−30s）；窗口 tumbling；窗口关闭后迟到事件写 `alert_eval_skip`，不静默丢弃；命中在阈值首次达到时立即产生。 |
| D4 | 判定分两层：可复算事件 vs 观测 | 纯事件规则重放可复算；依赖业务表的规则记录 `observedAt` 与观测快照，as-of 只认固化的观测（不假装能还原当时 DB）。 |
| D5 | 去重身份与周期 | `dedupeKey = ruleCode@ruleVersion\|subjectType:subjectId`；`alert_occurrence.occurrence_key` 全局唯一是幂等裁决者；去重周期按可见时间；关单后再触发按规则 `REOPEN` 或 `ACCUMULATE`；超周期开新 cycle。 |
| D6 | 生命周期与权限 | 八态状态机；ACK≠已解决；HIGH/CRITICAL 关单必填结果+理由+依据、第二人复核；覆盖风控独立 `RISK_OVERRIDE`；无删除；处置 append-only。 |
| D7 | 统一视图只读聚合旧表 | 不改 `audit_finding`/`risk_alert`；`superseded` 旧 finding 默认排除；切换后旧生产方停写（task `AUDIT_KAFKA_ENABLED=false`、`audit_rule.enabled=0`）。 |
| D8 | 7 张新表 + 权限迁移 | `phase41_realtime_alert.sql`（ledger）与 `phase41_realtime_alert_rbac.sql`（hakira_auth 手工执行）；不 ALTER 旧表。 |
| D9 | API 归 quant、只读 + 一个处置写接口 | 前缀 `/quant/realtime`；`requestId` 幂等；支持只读 `asOf`；legacy 行只读，不可经新 API 处置。 |
| D10 | 运行形态 | 新作业 `STREAM_RISK_REVIEW`（`b1-stream-risk-review`）；独立 LIVE/REPLAY group；复用 `stream_job_run`；容器仍 17；quant 增加 Kafka 生产者 + outbox relay（消费 `alert-events` 留给后续）。 |
| D11 | ≤60s 目标语义 | 事件可判定 + 高优：业务提交 → API 可见后端 p95 ≤30s 目标，含 FE-6 轮询（15–30s）端到端 p95 ≤60s；宽限计时/窗口累计单独计。 |
| D12 | 硬边界 | 只告警/证据/处置记录；不自动改账/冲销/平仓/拒单/改限额；不做 B2 行情公告、B3 全量审计、A2/A3；无外部通知。 |

**第一版用户最少要看到：** 事件类型 / 严重级别 / 状态 / 首次与最近发生时间 / 重复次数；账户、标的、委托、成交、凭证定位；**实际影响与潜在影响分开**（未知显示未知，不写 0）；规则原因与「期望值 vs 实际值」；原始事件、成交、凭证、费用、操作记录证据链；负责人、处理时限、知悉人、处置记录、数据截止时间。

---

## 一、目标、非目标与边界

### 1.1 目标

| 目标 | 可验证的结果 |
|---|---|
| G1 高价值规则实时化 | 首版 12 条规则（2 旧流 + 3 批规则 1:1 + 2 条链路复核（订单→成交、凭证↔账簿） + 5 窗口）在 Flink 作业上运行；注入对应异常能在目标时效内产生告警。 |
| G2 证据链 | 每条告警可由 `alert_occurrence` 的 `eventId` 回到 `stream_event_record`，并装配关联订单 / 成交 / 费用 / 凭证及分录 / 操作记录 / 审计日志；区分「评估时观测」与「当前值」。 |
| G3 去重 / 抑制 / 生命周期 / 权限 | `dedupeKey` 窗口内不重复；关闭后按规则重开或累计；抑制不删历史；ACK 只代表知悉；高等级关单第二人复核；覆盖风控走独立权限；全动作留痕。 |
| G4 统一告警视图与兼容 | 一个只读列表聚合 `realtime_alert` + `audit_finding` + `risk_alert`；旧表零改动；切换后不双写；`superseded` 旧发现可查且默认不计。 |
| G5 运行与回放 | 复用 `stream_job_run` 账本（job_code=`STREAM_RISK_REVIEW`）；有界重放幂等（同 offset 区间重放不新增 occurrence/alert）；`realtime-ops.sh` 可启停/重放/对账。 |
| G6 首版 API 与 FE-6 契约 | `/quant/realtime/**` 只读接口 + 一个处置写接口；给出列表/摘要/详情/证据/规则字段与 `allowedActions`；FE-6 可独立实现风险中心。 |
| G7 验收证据 | 注入 / 回放用例可复现；高优事件端到端 p95 ≤60s 目标（分段测量）；业务表与旧表在不改数据的前提下校验前后一致；`doc-lint`、`ci-local`、healthcheck 通过。 |

### 1.2 非目标（B1 明确不做）

- 不流化全部 8 条批规则：`COST_MISMATCH`、`CASH_MISMATCH` 等需要全账/全局聚合的规则留 PHASE3-05；`DUPLICATE_VOUCHER`、`CROSS_PERIOD`、`VOUCHER_WITHOUT_FILL`、`REVERSAL_DAILY` 列为 B1 可选增量（见 §4.4），未实现不阻塞 B1。`VOUCHER_BOOKING_MISMATCH` 已在 v1.1 拉入 B1-MUST（§4.2）。
- 不做 B2：不接入 `market-quote` / `announcement-events`，不做 watchlist、行情快照、公告事件、事件影响评估；不新增外部数据源、不付费。
- 不做 B3 全量日终审计 / 流批全量对账 / Spark 批规则（PHASE3-05）；B1 的批流一致只覆盖已流化规则的 `parity` 报告。
- 不做 A2 决策绑定、A3 自动日跑、A4 研究数据底座；不做「转研究 / 转决策卡」（PHASE3-06 起）。
- 不做外部通知（邮件 / 企业微信 / 短信 / 电话）；不做 Prometheus/Grafana；不做推送订阅。
- 不自动改账、不自动冲销/作废/重分类、不自动改单/撤单/平仓/拒单、不自动改 `portfolio_risk_limit`；不自动关闭告警、不删除告警。
- 不修改旧 `audit_finding` / `risk_alert` / `audit_rule` 的结构与既有数据；不合并旧表；不迁移历史 finding；不改旧接口行为（旧接口仍按旧语义工作）。
- 不做账户级数据隔离（谁能看哪些账户）与多租户：`ALERT_VIEW` 即全量可见（后续阶段/未决项）。
- 不新增存储组件（ClickHouse/Parquet），不改 Flink HA，不新增常驻容器（仍 17）。
- 不修改 `AuditStreamConsumer` / `AuditRuleService` 代码：旧生产方停用只通过配置/`audit_rule.enabled` 开关（可回滚）。
- 本轮不实现 `frontend/` 页面（FE-6 由 Kimi 设计与实现；本阶段只给 API 契约）。

### 1.3 设计原则

1. **只提示与留痕，不改业务事实**：规则只产生告警/证据，绝不回写账务、交易、持仓、限额；处置也只写告警侧记录。
2. **先证据后告警**：任何告警必须能回到触发事件（`eventId`）与规则版本；证据缺失要显式标缺失，不编造、不把未知写 0。
3. **不制造未来函数**：事件时间窗口只用 ≤ 水印的事件；as-of 以 `visible_at` 为界；DB 观测记录 `observedAt`，不拿后来状态假装当时可见。
4. **幂等优先于 exactly-once 口号**：Kafka at-least-once + `occurrence_key` 唯一键 + 告警状态单写者（Flink 并行度 1）+ 处置 `requestId` 幂等。
5. **ACK 不是解决**：状态与文案严格区分「知悉」与「已解决」；关闭必须填结果、理由与依据。
6. **高等级例外要更重**：HIGH/CRITICAL 关闭第二人复核；覆盖风控（高等级抑制 / OVERRIDDEN）必须独立权限 + 理由 + 审计，不能是「多点一次确认」。
7. **对旧世界只读兼容**：旧表历史不改；旧生产方切换靠配置开关，可一键回滚；统一视图是读模型，不是数据迁移。
8. **最小增量**：尽量复用 B0 的 normalizer / ledger / replay / ops 模式；首版 12 条规则分阶段，验收不被「全部流化」绑住。

### 1.4 与其他阶段的边界

| 领域 | 归属 | B1 的动作 |
|---|---|---|
| 事件契约、canonical、ingest、DLQ、日终快照 | PHASE3-02（B0） | 只读使用；复用 normalizer 与 `stream_job_run`；不改 B0 表结构、不写 `stream_event_record`。 |
| 行情、watchlist、官方公告事件 | PHASE3-04（B2） | 不接入、不消费 `market-quote` / `announcement-events`。 |
| 日终全量审计、全量因子/回测、流批全量对账 | PHASE3-05 / 3-08 | B1 只做已流化规则的 `parity` 报告；`CASH_MISMATCH` / `COST_MISMATCH` 等移交 3-05。 |
| 手工决策、decision→order→fill 绑定、决策 360 | PHASE3-06（A2） | 不做；「转研究 / 转决策」不在 B1 动作集。 |
| 自动日跑、全链复现 | PHASE3-10（A3） | B1 无调度器；`realtime-ops.sh` 手工/宿主 cron 触发。 |
| FE-6 实时风险与运营中心、今日决策台 | FE-6（Kimi） | B1 定义 `/quant/realtime/**` 契约与 `allowedActions`；不改 `frontend/`。 |
| A5 告警语义（统一告警 / 处置） | 三期整体；A5 基础提前到 B1 | 新实时告警落地完整语义；旧 `audit_finding` / `risk_alert` 只在统一视图只读呈现，完整治理留后续。 |

---

## 二、现状盘点（2026-12-26 仓库核查）

### 2.1 B0（PHASE3-02）已提供可复用的底座

| 资产 | 现状 / B1 用法 |
|---|---|
| `stream_event_record` | canonical 事件：`event_id` PK、唯一 `(topic, partition_no, kafka_offset)`、`event_id_origin`（ENVELOPE/DERIVED_OFFSET）、`occurred_at`、`visible_at`、`trade_date`、`late_arrival`、`raw_payload`、`data_json`、`ingest_run_id` 等；只插不改。B1 只读它作证据与补偿，不写。 |
| `stream_job_run` | 流作业 attempt 账本：`job_code`、`job_version`、`run_mode`（LIVE/REPLAY）、`logical_run_key`、`attempt`、`status`、`flink_job_id`、`checkpoint_no/at`、`watermark_at`、`input_from_offsets`、`committed_offsets`、`input_count`、`output_count`、`duplicate_count`、`late_count`、`dlq_count`、`heartbeat_at`、`error_code/error_msg`、`replay_of_run_id`、`triggered_by`、`metrics_json`。B1 用同一表、新 `job_code=STREAM_RISK_REVIEW`。 |
| `stream_dlq_event` | B0 ingest 的坏事件 DLQ（OPEN/RESOLVED）。B1 不重复写 DLQ：非法信封 B0 已记；B1 只计数并跳过。 |
| `data_lineage` | 轻量血缘边表（target_type/target_id ← source_type/source_id, relation, job_code, run_id）；B1 的首版证据由 occurrence 的 eventId / 关联表装配，不依赖血缘表（可后续扩展 `ALERT ← EVENT`）。 |
| `/quant/bigdata/**` | 只读：stream jobs/runs、event 详情、DLQ、snapshots、quality、pipeline-runs（`QUANT_VIEW`）。B1 的 `stream_job_run` 可直接被 `GET /quant/bigdata/stream/jobs`（按 job_code 分组）与 `/stream/runs?jobCode=STREAM_RISK_REVIEW` 看到（需在实现时确认该接口不硬编码单一 job）。 |
| `scripts/bigdata-ops.sh` | init-topics / init-volumes / stream-up / stream-status / stream-cancel / replay / daily-close / reconcile-runs / resolve-dlq；B0 的 ops 实现硬编码 `STREAM_INGEST_NORMALIZE` 与 job 名 `b0-stream-ingest-normalize`，不能直接用于 B1；B1 新写 `scripts/realtime-ops.sh`。 |
| 事件契约 v1.0 | 信封 `eventId/type/source/occurredAt/data/schemaVersion`；`trade-events` 的 `ORDER_FILLED` / `ACCOUNT_OPENED` 已带 `schemaVersion`；`audit-events` 的 `AuditEventPublisher` 已追加拿可空 `AUD-…` eventId + `type=AUDIT.<operation>` + `source=entry-service` + `data{operation,entityType,entityId,detail,operator}`，并保留旧扁平字段。 |
| topic | `trade-events`、`audit-events`、`market-quote`、`announcement-events`、`alert-events` 已建（1 分区 / 1 副本 / delete；trade/audit/announcement/alert 30 天，market-quote 7 天）；`alert-events` 只建未生产未消费。 |
| 时间语义 | `occurred_at`（事件时间）、`received_at`、`visible_at`（as-of 边界）、`published_at`、`trade_date`；watermark = 最大已见 occurredAt − 30s，`withIdleness(60s)`；迟到只标记不丢弃；未来时间 > now+60s 进 DLQ。 |
| 重放 | `bigdata-ops.sh replay --from/--to` 以前台 attached 有界作业、独立 group、不提交 group 位点；幂等 sink 以 `eventId` 为裁决；REPLAY 由 main 写终态；LIVE 终态由 `reconcile-runs` 读 Flink REST 回写。 |
| 只读证据接口 | `GET /quant/bigdata/stream/events/{eventId}` 返回 canonical 事件 + lineage（data 为 JSON 对象）；B1 证据链可复用该响应模型。 |

### 2.2 审计规则现状（8 条批规则 + 2 条流规则）

`AuditRule.ALL`（`hakira-ledger-entry/.../rule/AuditRule.java`）的 8 条批规则是只读 SQL；`AuditRuleService.runAll` 由 `@Scheduled`（默认每 5 分钟，`initialDelay=60s`）和 `POST /audit/run` 触发；逐条执行后 `AuditRuleMapper.upsertFinding` 写 `audit_finding`（唯一 `(rule_code, entity_id)`，重复命中只更新 `last_seen/detail/severity`）。是否执行由 `audit_rule.enabled` 按规则控制。

| # | rule_code | 名称 | 级别 | entity_type | 批 SQL 谓词（摘要） | B1 流式化评估 |
|---|---|---|---|---|---|---|
| 1 | `FILL_WITHOUT_VOUCHER` | 成交无凭证 | HIGH | TRADE_FILL | `trade_fill f LEFT JOIN trade_voucher_link l ... WHERE l.fill_id IS NULL` | **B1-MUST**（ORDER_FILLED + 宽限计时 + 观测 link） |
| 2 | `VOUCHER_WITHOUT_FILL` | 凭证无成交 | HIGH | TRADE_VOUCHER_LINK | `trade_voucher_link l LEFT JOIN trade_fill f ... WHERE f.fill_id IS NULL` | B1-MAY（TRADE_BOOKED 触发 + 观测 fill 存在性） |
| 3 | `NEGATIVE_CASH` | 账户现金为负 | CRITICAL | TRADE_ACCOUNT | `trade_account.cash_total < 0` | **B1-MUST**（ORDER_FILLED 触发 + 观测 account.cash_total） |
| 4 | `COST_MISMATCH` | 持仓成本与账簿不符 | HIGH | GLOBAL | 1101 科目余额合计 vs `SUM(trade_position.cost_amount)`，差 > 0.005 | 不在 B1（全账 + 全局聚合）→ PHASE3-05 |
| 5 | `CROSS_PERIOD` | 成交与凭证跨期 | MEDIUM | TRADE_FILL | `trade_fill.trade_date` 与关联 `journal_entry.entry_date` 的 `YYYYMM` 不同 | B1-MAY（TRADE_BOOKED 触发 + link 观测） |
| 6 | `DUPLICATE_VOUCHER` | 凭证号重复 | HIGH | JOURNAL_ENTRY | `journal_entry GROUP BY voucher_no HAVING COUNT(*) > 1` | B1-MAY / 可移交 PHASE3-05（需全历史 voucher_no 统计） |
| 7 | `CASH_MISMATCH` | 账户现金与账簿不符 | HIGH | TRADE_ACCOUNT | 每个 `trade_account.cash_total` vs 全库 `SUM(1002 借-贷)`，差 > 0.005 | 不在 B1 → PHASE3-05（**现 SQL 对每个账户都用全局 1002 余额**，多账户下存在口径缺陷，需按账户辅助维度修正） |
| 8 | `BIG_AMOUNT` | 大额成交 | MEDIUM | TRADE_FILL | `trade_fill.amount >= 1000000` | **B1-MUST**（ORDER_FILLED 事件内 `data.amount` 1:1） |

**既有两条流规则（`hakira-ledger-task` 的 `AuditStreamConsumer`，PHASE1-06）：**

- 消费 `audit-events`（group `audit-stream-task`，`auto-offset-reset: latest`），`audit.kafka.enabled` 控制（`AUDIT_KAFKA_ENABLED`，缺省 true）；对 `operation ∈ {REVERSE_ENTRY, VOID_ENTRY, APPROVAL_CALLBACK}` 写 `STREAM-001`（HIGH）；同一集合且 `occurredAt` 小时 <6 或 ≥22 写 `STREAM-002`（HIGH）→ `audit_finding`（`finding_id` 以 `ST-` 开头，`entityType/entityId` 来自事件）。
- 已知缺陷（B1 设计需修正）：① 只在存在 OPEN finding 时跳过；若同 `(rule_code, entity_id)` 已有 ACK/RESOLVED/FALSE_POSITIVE 行，新事件会执行 INSERT 触发 `uk_rule_entity` 冲突（异常只被 catch 记日志）→ **旧路径无法重开告警**。② `parseHour` 解析失败回退 `OffsetDateTime.now().getHour()`，不是事件时间。③ 无去重周期、无计数、无负责人/时限/处置记录。
- `audit_finding` 字段：`finding_id, rule_code, rule_name, severity, entity_type, entity_id, detail, status(OPEN/ACK/FALSE_POSITIVE/RESOLVED), first_seen, last_seen, ack_by, ack_time, ack_note`；唯一 `(rule_code, entity_id)`。
- `audit_run`：`run_id, start_time, end_time, rule_count, hit_count, new_count, status, error_msg`。
- `audit_rule` 种子仅 8 条规则名/级别/entity_type；`enabled=1`。`AuditRuleScheduler` 的 `audit.rule.enabled` 默认 true（entry `application.yml` 未用环境变量占位）。

**生产事件的实际载荷（B1 规则与证据的依据）：**

- `ORDER_FILLED`（`TradeBookingService`，`trade-events`）：`data` 含 `fillId, orderId, accountId, code, side, price, qty, amount, commission, stampDuty, transferFee, fees, costBasis, tradeDate, operator, description`；事件信封含 `eventId/type/source/occurredAt/publishedAt/schemaVersion`。**不含** 凭证号/凭证 ID/借贷金额。
- `ACCOUNT_OPENED`（`TradeAccountService`）：`data` 含 `accountId, name, initialCash, tradeDate, operator`；`initialCash` 必须 > 0。
- `audit-events`（`AuditEventPublisher`）：`type=AUDIT.<operation>`、`data{operation, entityType, entityId, detail, operator}`；`occurredAt` 为 `OffsetDateTime.now()`；`operation` 现有 `POST_ENTRY / REVERSE_ENTRY / VOID_ENTRY / SUBMIT_ENTRY / APPROVE_ENTRY / REJECT_ENTRY / APPROVAL_CALLBACK / TRADE_BOOKED / TRADE_ACCOUNT_OPENED` 等；`entityType` 多为 `JOURNAL_ENTRY`，`entityId` 为 entryId。`TRADE_BOOKED` 的 `detail` 文本含“成交号 <fillId>”，但**不是结构化字段**，B1 不解析文本建立关联，改为用 `trade_voucher_link.entry_id → fill_id` 观测。
- `trade_events` 由 `trade_event_outbox` → `TradeEventOutboxRelay`（`@Scheduled` 约 2s）投递，key = eventId；`trade_event_outbox` 同库事务写入；`audit-events` 无 outbox。

### 2.3 既有 `risk_alert`（PHASE2-06/14）

- 表字段：`alert_id, portfolio_id, account_id, code, rule_type, severity, status(OPEN/ACKED), message, metric_value, limit_value, trade_date, created_at, acked_at, acked_by`。`rule_type`：`STOP_LOSS / TAKE_PROFIT / MAX_SINGLE_WEIGHT / MAX_TOTAL_POSITION / MAX_ORDER_AMOUNT / INSUFFICIENT_CASH / INSUFFICIENT_POSITION`。
- 生成：`POST /trade/risk/scan`（手工/脚本）与 `TradeBookingService.book` 成交后 `portfolioRiskService.onFill(accountId)`；同 `(portfolio_id, rule_type, code)` 已有 OPEN 时不重复创建。
- 处置：`POST /trade/risk/alerts/{alertId}/ack`（仅 OPEN→ACKED，记录 acked_by/at）；**无**负责人、时限、处置结果、关闭原因、去重周期；**ACKED 后再次 scan 会再建新告警**（去重只查 OPEN）→ 既有语义不完整（A5 要解决）。
- B1 立场：不做破坏性修改；只在统一视图做只读归一化（`OPEN→OPEN`、`ACKED→ACKNOWLEDGED`；其他字段原样透传）；旧接口与旧数据保留。B1 的完整处置语义只作用于新 `realtime_alert`。

### 2.4 证据与观测用到的业务表（只读）

| 表 | 关键列 | 证据用途 |
|---|---|---|
| `trade_event_outbox` | `event_id, event_type, payload, status(NEW/SENT/FAILED), retry_count, last_error, create_time, update_time` | 原始事件发件箱状态、投递时间 |
| `trade_order` | `order_id, account_id, code, side, order_type(MARKET/LIMIT), price, qty, filled_qty, status(NEW/PARTIAL/FILLED/CANCELLED/REJECTED), reject_reason, trade_date, create_time` | 订单↔成交一致性；订单层证据 |
| `trade_fill` | `fill_id, order_id, account_id, code, side, price, qty, amount, cost_basis, commission, stamp_duty, transfer_fee, trade_date, trade_time` | 成交 & 费用证据（`commission/stamp_duty/transfer_fee`） |
| `trade_account` | `account_id, cash_total, cash_available, frozen_cash, version, update_time` | NEGATIVE_CASH 观测、账户证据 |
| `trade_voucher_link` | `fill_id(PK), entry_id(UNIQUE), voucher_no, operator, create_time` | 成交↔凭证关联（`FILL_WITHOUT_VOUCHER` 观测） |
| `journal_entry` | `entry_id, entry_date, voucher_no, description, total_debit, total_credit, status(POSTED/REVERSED/VOID/DRAFT/PENDING), create_time` | 凭证头/账簿证据（`entry_date`、合计、状态） |
| `journal_entry_line` | `line_id, entry_id, entry_date, line_no, subject_code, subject_name, debit_amount, credit_amount` | 凭证分录明细证据 |
| `event_consume_log` | `event_id(PK), event_type, biz_key(fillId), status(PROCESSING/SUCCESS/FAILED), entry_id, voucher_no, retry_count, error_msg` | 判断成交事件是否成功记账 / 失败原因 |
| `trade_ops_log` | `id, occurred_at, operator, action, entity_type, entity_id, detail` | 操作记录（ORDER_CREATED/CANCELLED/AMENDED/EXECUTED/FILLED、ACCOUNT_OPENED 等） |
| `audit_log` | `log_id, operation, operator, entity_type, entity_id, detail, create_time` | 审计操作记录（TRADE_BOOKED、REVERSE_ENTRY、VOID_ENTRY、APPROVAL_CALLBACK 等） |
| `stream_event_record` | 见 §2.1 | canonical 原始事件（`raw_payload`/`data_json`/`visible_at`） |
| `stream_job_run` | 见 §2.1 | 运行账本 / 重放记录 |

### 2.5 B1 要闭合的缺口

1. 8 条批规则只有手工/5 分钟跑批；`audit_finding` 不能承载计数、负责人、时限、关闭结果、证据快照。
2. 旧 `AuditStreamConsumer` 的 STREAM-001/002 无去重周期、不可重开、hour 回退 now、无处置记录。
3. 没有统一的告警视图：`audit_finding` 与 `risk_alert` 两张旧表字段/状态不一致，`REALTIME` 告警尚未存在。
4. 没有有状态窗口规则（重复事件 / 频次 / 多次冲销 / 日累计），无法识别短时间异常模式。
5. 没有订单→成交→凭证→账簿链路的实时复核（成交无凭证只靠 5 分钟批；订单-成交一致性无规则）。
6. 没有 `alert_disposition`（A5 基础）：ACK 之后无处置与结果，没有第二人复核/覆盖风控权限模型。
7. 没有「数据截至 / as-of」的告警查询语义：无法回答「当时是否已可见、当时是什么状态」。

---

## 三、总体架构

### 3.1 组件与数据流

```text
                           ┌─────────────────────── B1 新增（实线）───────────────────────────┐
 trade-events ──┐          │                                                                   │
 audit-events ──┼─► Kafka ─► Flink STREAM_RISK_REVIEW (job_code=STREAM_RISK_REVIEW, p=1)       │
                │          │   ├─ 复用 B0 EventEnvelopeNormalizer（信封校验/规范化/DERIVED_OFFSET）
                │          │   ├─ 事件型规则（STREAM-001/002、BIG_AMOUNT、窗口阈值）             │
                │          │   ├─ 观测型规则（NEGATIVE_CASH、ORDER_FILL_CHAIN_INVALID）          │
                │          │   ├─ 宽限计时（FILL_WITHOUT_VOUCHER：processing timer + lookup）    │
                │          │   └─ 窗口规则（1m / 5m / 日；event time + watermark + allowed lateness）
                │          │           │                                                           │
                │          │           ▼  AlertSink（幂等 JDBC 事务）                              │
                │          │   realtime_alert · alert_occurrence · alert_disposition(系统)         │
                │          │   alert_suppression · alert_eval_skip · alert_event_outbox            │
                │          │   stream_job_run（STREAM_RISK_REVIEW，复用 B0 账本）                  │
                │          ├── stream_event_record（只读：canonical 证据 / 补偿）                   │
                │          ├── trade_* / journal_* / event_consume_log / trade_ops_log / audit_log（只读观测与证据）
                │          └─ alert_event_outbox → quant AlertEventRelay → Kafka alert-events（30d，无 B1 消费者）
                │                                                                                   │
                │        hakira-ledger-quant  /quant/realtime/**  （经 gateway 9000，JWT→X-User-*）    │
                │          ├─ 只读：alerts / summary / detail / evidence / rules / eval-skips         │
                │          ├─ 写：POST /alerts/{id}/dispositions（alert_disposition 追加；audit_log 镜像）
                │          └─ 只读聚合旧表：audit_finding + risk_alert（统一视图，不改旧表）           │
                │                                                                                   │
                └──────────── FE-6 实时风险中心 / 今日决策台（Kimi 实现，轮询 15–30s） ─────────────┘
```

| 组件 | B1 职责 | 不负责 |
|---|---|---|
| Flink 作业 `STREAM_RISK_REVIEW` | 规则计算、去重/窗口状态、告警/occurrence 写入、系统处置记录、outbox 写入、账本计数 | 不写 canonical；不写业务表；不做通知；不做全量日终审计 |
| `hakira-ledger-quant` | `/quant/realtime/**` 只读 + 处置写（`alert_disposition` / `alert_suppression` / outbox / `audit_log` 镜像）；统一视图；证据装配；`alert-events` outbox relay | 不计算规则；不做重放；不写业务表；不自动改账 |
| Kafka | 输入 `trade-events` / `audit-events`；输出 `alert-events`（B1 只生产，不消费） | 无新 topic；无 Schema Registry |
| 既有旧生产方 | 切换前照旧；切换后 `STREAM-001/002` 由 task 关旧消费者、已流化的批规则 `audit_rule.enabled=0` | 不改旧表数据与旧接口 |
| `scripts/realtime-ops.sh` | 启停/状态/重放/对账/parity/sla 报告；写 `stream_job_run.triggered_by` | 不自动调度（A3 负责）；不做业务写入 |
| FE-6 | 消费 `/quant/realtime/**`：风险中心 + 今日决策台卡片 | 不直连 Kafka/Flink/DB；不发明动作；不展示未经契约的字段 |

### 3.2 写入边界（硬约束）

| 写者 | 可写 | 绝不写 |
|---|---|---|
| Flink `STREAM_RISK_REVIEW` | `stream_job_run`（新 job_code）、`realtime_alert`、`alert_occurrence`、`alert_disposition`（仅系统 `CREATED`/`REOPENED`）、`alert_eval_skip`、`alert_event_outbox` | `stream_event_record`、`stream_dlq_event`、`journal_entry*`、`trade_*`、`audit_finding`、`risk_alert`、`audit_rule` |
| quant 服务 | `alert_disposition`、`alert_suppression`、`realtime_alert`（状态/负责人/时限/关闭字段）、`alert_event_outbox`、`audit_log`（镜像行） | `journal_entry*`、`trade_*`、`audit_finding`、`risk_alert`、`stream_*` |
| 既有旧生产方 | 切换前照旧写 `audit_finding`；切换后停写（配置开关） | B1 不修改其代码 |

### 3.3 一次告警的端到端旅程（以 `BIG_AMOUNT` 为例）

1. 业务侧 `TradeBookingService.book` 写 `trade_fill` + `trade_event_outbox`（`ORDER_FILLED`，含 amount）；relay 投递 `trade-events`。
2. B1 作业用 B0 `EventEnvelopeNormalizer` 解析信封 → 校验必填字段（`fillId/orderId/accountId/code/side/price/qty/amount/tradeDate`）→ 生成 `AlertHit`（`ruleCode=BIG_AMOUNT@1.0`、subject `TRADE_FILL:<fillId>`、occurrenceKey `BIG_AMOUNT@1.0|EVT:<eventId>`、observed={expected,actual}）。
3. `AlertSink` 事务：`alert_occurrence` 以 `occurrence_key` insert-ignore；新建或累计 `realtime_alert`（dedupeKey `BIG_AMOUNT@1.0|TRADE_FILL:<fillId>`）；写 `alert_disposition` 系统 `CREATED` / `REOPENED`；写 `alert_event_outbox`；更新 `stream_job_run` 计数。
4. quant 的 `AlertEventRelay` 将 outbox 投递 `alert-events`（`ALERT.RAISED/UPDATED`），`dedupeKey` 为 Kafka key。
5. FE-6 轮询 `GET /quant/realtime/alerts` 看到告警（列表字段含 severity/status/occurrenceCount/owner/dueAt/dataAsOf）；详情 `GET /quant/realtime/alerts/{alertId}`、证据 `…/evidence`。
6. 用户 `ACKNOWLEDGE`（`POST …/dispositions`，`requestId`）→ `ACKNOWLEDGED`（仍不是解决）；`CLAIM/ASSIGN`、`START`、`COMMENT`、`ESCALATE`、`REQUEST_RECHECK` 等写入 `alert_disposition` 与 `audit_log`。
7. HIGH/CRITICAL 或规则配置需复核：`REQUEST_CLOSE`（`closeResult`+`reason`+`basis`）→ `PENDING_REVIEW`；另一名有 `ALERT_CLOSE_REVIEW` 的用户 `REVIEW_CLOSE` 批准 → 终态；驳回回到原状态。
8. 关闭后再次命中：按规则 `reopen_policy` 在去重周期内 `REOPEN`（同 alertId，`reopen_count++`，`alert_disposition` 记系统 `REOPENED`）或 `ACCUMULATE`（追加 occurrence、状态不变）；超过去重周期新建 `cycle_no+1` 的新告警实例。
9. 所有写动作在 `alert_disposition` 留痕；覆盖风控 / 抑制记录 `override_flag`；`audit_log` 镜像（`operation=ALERT_*`）供既有审计追溯；`sla` 由 occurrence 的 `occurred_at/detected_at/visible_at` 计算。

### 3.4 部署与容器

- 不新增常驻容器：B1 作业提交到 B0 已有的 `flink-jobmanager` / `flink-taskmanager`，jar 仍为 `/opt/flink/hakira-ledger-flink/target/hakira-ledger-flink-job.jar`（B0 已挂载）。根 compose 仍 17 个常驻容器。
- `quant` 服务新增 Kafka 生产者依赖（`spring-kafka`）与 `KAFKA_BOOTSTRAP_SERVERS=kafka:9092` 环境变量，用于 `alert-events` outbox relay（`spring.kafka.producer` 字符串序列化）；默认 topic `alert-events`（`alert.events.topic`）。quant 增加 `@EnableScheduling`（当前未启用）。
- 新增迁移：`file/phase41_realtime_alert.sql` 入 `scripts/db-init.sh`；`file/phase41_realtime_alert_rbac.sql` 写 `hakira_auth`（与 PHASE2-14/18 同口径，手工执行，不入 db-init）。
- 新环境变量：无强制新增（Flink 复用 `HAKIRA_DB_URL/USER/PASSWORD`、`KAFKA_BOOTSTRAP_SERVERS`、`CHECKPOINT_DIR`、`TZ`）；quant 仅新增 `KAFKA_BOOTSTRAP_SERVERS`（及可选 `ALERT_EVENT_RELAY_ENABLED`，默认 true）。
- 无 HA、单 broker、单 JM 的既有现实不变：LIVE 作业由 `realtime-ops.sh risk-up` 手工/宿主 cron 拉起；升级用 savepoint；作业失败心跳超时由 `risk-reconcile-runs` 置 FAILED。

---

## 四、规则体系

### 4.1 「8 条批规则」的可流式化评估与取舍

| 规则 | 输入需求 | 流式化判定 | B1 处置 |
|---|---|---|---|
| `BIG_AMOUNT` | `ORDER_FILLED.data.amount` | 纯事件 | **首版**：EVENT，阈值 1,000,000，1:1 |
| `FILL_WITHOUT_VOUCHER` | `ORDER_FILLED` + `trade_voucher_link` 观测 | 事件 + 有界等待（宽限 120s） | **首版**：GRACE_TIMER；谓词 1:1（fill 无 link），时点为宽限到点 |
| `NEGATIVE_CASH` | `ORDER_FILLED` + `trade_account.cash_total` 观测 | 事件 + 观测 | **首版**：OBSERVATION；谓词 1:1（`cash_total < 0`）；当前代码中 `cash_total` 唯一业务改动来自 `TradeBookingService.book`（开户要求 initialCash>0） |
| `CROSS_PERIOD` | `TRADE_BOOKED`（entryId）+ link + `trade_fill.trade_date` + `journal_entry.entry_date` | 事件 + link 观测 | 可选增量（§4.4） |
| `VOUCHER_WITHOUT_FILL` | `TRADE_BOOKED` + link + `trade_fill` 存在性 | 事件 + 观测 | 可选增量 |
| `DUPLICATE_VOUCHER` | voucher_no 的跨历史计数 | 需全历史状态（事件不含 voucherNo，需 DB 观测 voucher_no） | 可选增量 / 移交 PHASE3-05 |
| `CASH_MISMATCH` | 全部 `trade_account.cash_total` 与 1002 科目余额 | 全账聚合；现有 SQL 用全局 1002 余额对每个账户，需先修口径 | **不在 B1** → PHASE3-05 |
| `COST_MISMATCH` | 1101 科目余额合计 vs `SUM(trade_position.cost_amount)` | 全账 + 全局聚合 | **不在 B1** → PHASE3-05 |

**结论：** B1 首版流化 3 条高价值批规则（`BIG_AMOUNT`、`FILL_WITHOUT_VOUCHER`、`NEGATIVE_CASH`）+ 迁移 2 条旧流规则 + 新增 2 条交易链路复核（`ORDER_FILL_CHAIN_INVALID` 订单→成交、`VOUCHER_BOOKING_MISMATCH` 凭证↔账簿；后者 v1.1 从可选增量拉入 MUST）+ 5 条窗口规则 = **12 条 MUST**。其余批规则：`CROSS_PERIOD` / `VOUCHER_WITHOUT_FILL` / `DUPLICATE_VOUCHER` 及新增 `REVERSAL_DAILY` 为 B1-MAY；`CASH_MISMATCH` / `COST_MISMATCH`（全账聚合、含旧全局 1002 口径缺陷）移交 PHASE3-05 全量审计；不擅自修改旧 SQL。

### 4.2 B1 首版规则清单 v1.0（**B1-MUST**，共 12 条）

| rule_code | 名称 | 族 | 级别 | 触发类型 | 主体（subject） | 条件 / 阈值（params v1.0） | 窗口（v1.0） | 去重周期 | 重开策略 | 时限 | 二次复核 |
|---|---|---|---|---|---|---|---|---|---|---|---|
| `STREAM-001` | 高危操作实时审计 | AUDIT_STREAM | HIGH | EVENT | JOURNAL_ENTRY:{entityId} | `operation ∈ {REVERSE_ENTRY, VOID_ENTRY, APPROVAL_CALLBACK}`（`data.operation`） | — | 60m | REOPEN | 240m | 是 |
| `STREAM-002` | 非工作时间高危操作 | AUDIT_STREAM | HIGH | EVENT | JOURNAL_ENTRY:{entityId} | 同 STREAM-001 且 **Asia/Shanghai** 小时 <6 或 ≥22 | — | 60m | REOPEN | 240m | 是 |
| `BIG_AMOUNT` | 大额成交 | TRADE_FLOW | MEDIUM | EVENT | TRADE_FILL:{fillId} | `ORDER_FILLED.data.amount ≥ 1000000` | — | 60m | ACCUMULATE | 1440m | 否 |
| `FILL_WITHOUT_VOUCHER` | 成交无凭证 | TRADE_FLOW | HIGH | GRACE_TIMER | TRADE_FILL:{fillId} | `ORDER_FILLED` 后宽限 120s（`graceMs=120000`）仍无 `trade_voucher_link(fill_id)` | 宽限 120s | 60m | REOPEN | 240m | 是 |
| `NEGATIVE_CASH` | 账户现金为负 | CASH_RISK | CRITICAL | OBSERVATION | TRADE_ACCOUNT:{accountId} | `ORDER_FILLED` 触发；观测 `trade_account.cash_total < 0` | — | 60m | REOPEN | 30m | 是 |
| `ORDER_FILL_CHAIN_INVALID` | 委托-成交链路不一致 | TRADE_FLOW | HIGH | OBSERVATION | TRADE_FILL:{fillId} | `ORDER_FILLED` → `trade_order`：不存在 / account·code·side 不一致 / `filled_qty>qty` 或本笔 `qty>order.qty` / LIMIT 价越界 / `amount` 与 `price×qty` 差 >0.01 / 订单状态为 REJECTED·CANCELLED | — | 60m | REOPEN | 240m | 是 |
| `VOUCHER_BOOKING_MISMATCH` | 凭证金额与成交不一致（凭证↔账簿） | TRADE_FLOW | HIGH | OBSERVATION | JOURNAL_ENTRY:{entryId} | `AUDIT.TRADE_BOOKED` **经提交可见性门（grace 3s + 重试 `[2s,5s,10s]`）确认 journal_entry 已提交可见后**：借贷不平 / 合计与明细合计不符 / BUY 合计≠amount+fees / SELL 合计≠max(amount,costBasis)（取不到 link/fill 时跳过金额子项）；**journal_entry 不可见 → `alert_eval_skip(LOOKUP_NOT_VISIBLE)`，不产生 Hit**（详见详设 §4.7.1） | — | 60m | REOPEN | 240m | 是 |
| `DUPLICATE_FILL_EVENT` | 同一成交重复事件 | TRADE_FLOW | HIGH | WINDOW | TRADE_FILL:{fillId} | 同一 `trade_date` 内同一 `fillId` 的 `ORDER_FILLED` 出现 ≥2 个**不同 eventId** | 1d（tradeDate）· lateness 300s | 1440m | REOPEN | 240m | 是 |
| `MULTI_REVERSAL_5M` | 短期多次冲销 | FREQUENCY | HIGH | WINDOW | JOURNAL_ENTRY:{entityId} | 同一 entryId 的 `AUDIT.REVERSE_ENTRY` 在 5m 窗口 ≥2 次 | 5m · lateness 60s | 60m | REOPEN | 240m | 是 |
| `HIGH_RISK_OPS_5M` | 高危操作频次异常 | FREQUENCY | HIGH | WINDOW | OPERATOR:{operator} | 同一 operator 的高危操作在 5m 窗口 ≥5 次 | 5m · lateness 60s | 60m | REOPEN | 240m | 是 |
| `TRADE_BURST_1M` | 成交频次异常 | FREQUENCY | MEDIUM | WINDOW | TRADE_ACCOUNT:{accountId} | 同一 accountId 的 `ORDER_FILLED` 在 1m 窗口 ≥10 笔 | 1m · lateness 60s | 60m | ACCUMULATE | 1440m | 否 |
| `ACCOUNT_DAILY_AMOUNT` | 账户日累计成交额超限 | FREQUENCY | MEDIUM | WINDOW | TRADE_ACCOUNT:{accountId} | 同一 accountId、同一 tradeDate 的 `ORDER_FILLED.amount` 合计 ≥5,000,000 | 1d（tradeDate）· lateness 300s | 1440m | ACCUMULATE | 1440m | 否 |

- 「高危操作」集合沿用旧 `AuditStreamConsumer`：`{REVERSE_ENTRY, VOID_ENTRY, APPROVAL_CALLBACK}`。
- 时限来自级别默认（CRITICAL 30m / HIGH 240m / MEDIUM 1440m），写入 `alert_rule.due_minutes`，可按规则覆盖；时限用自然时间，不按交易日历顺延。
- 未列出的规则（`CROSS_PERIOD` 等）不在首版；新增规则必须走规则版本流程（§4.5）。

### 4.3 规则版本 / 阈值与变更管理

- **规则版本 = `rule_code` + `rule_version`**（首版全部 `1.0`）；`alert_rule` 以 `(rule_code, rule_version)` 为主键，已被引用的版本**不可修改**（阈值、窗口、级别、去重周期、重开策略、时限、复核要求、触发条件都是版本的一部分）。
- 代码内的规则实现（`RiskRuleCatalog` 常量 + 评估函数）与 `alert_rule` 种子必须匹配同一 `rule_version`。作业启动时加载 `enabled=1` 的规则，与代码常量逐字段比对 `params_json/window_json` 等；**不一致 → 启动失败**（账本 `FAILED`，`error_code=RULE_CATALOG_MISMATCH`），不静默降级。
- 变更流程：代码新实现 + 新迁移 SQL 插入新 `rule_version` 行（`enabled=1`）并 `UPDATE` 旧行 `enabled=0`；旧告警保留其原 `rule_version`。`dedupeKey` 含 `rule_version`，因此新版规则首条命中会开新告警（旧版未关闭的告警保留，由运维/用户决定关闭或忽略）。评审/用户确认新的阈值后发布；回滚 = 旧版本 `enabled=1`、新版本 `0` + 作业重启（或按 §15 风险记录）。
- 阈值取值依据：`BIG_AMOUNT` 100 万沿用现有批阈值；`NEGATIVE_CASH` 沿用「<0」；其余频次阈值（2/5/10 等）为首版保守初值，须在试运行期校准后以新版本发布。

### 4.4 可选增量规则（**B1-MAY**，不阻塞 B1 验收）

以下规则在首版 12 条验收通过、进度有余量时按同一规则框架/同一作业增量开启；未完成则在 PHASE3-05 或后续版本交付，不在 B1 验收中声称完成。

| rule_code | 名称 | 级别 | 触发/条件 | 主体 | 说明 |
|---|---|---|---|---|---|
| `CROSS_PERIOD` | 成交与凭证跨期 | MEDIUM | `AUDIT.TRADE_BOOKED` → entityId=entryId → `trade_voucher_link(entry_id)` → `trade_fill.trade_date` 与 `journal_entry.entry_date` 的 `YYYYMM` 不同 | TRADE_FILL:{fillId} | 需 link 观测；沿用 1:1 谓词 |
| `VOUCHER_WITHOUT_FILL` | 凭证无成交 | HIGH | `AUDIT.TRADE_BOOKED` → link → 对应 `trade_fill` 不存在 | TRADE_VOUCHER_LINK:{fillId} | 观测型 |
| `REVERSAL_DAILY` | 日内多次冲销 | HIGH | 同一 tradeDate 同一 entryId 的 `AUDIT.REVERSE_ENTRY` ≥3 | JOURNAL_ENTRY:{entityId} | 日窗口；与 `MULTI_REVERSAL_5M` 互补 |
| `DUPLICATE_VOUCHER` | 凭证号重复 | HIGH | `TRADE_BOOKED`/`TRADE_ACCOUNT_OPENED` → `journal_entry.voucher_no` → 同 voucher_no 计数 >1 | VOUCHER:{voucherNo} | 观测型；与批 SQL 1:1（全历史计数需全表查询） |

`ORDER_FILL_CHAIN_INVALID` 与 `VOUCHER_BOOKING_MISMATCH` 属新增「交易流水复核」（订单→成交→凭证→账簿），不改变旧 8 条批规则；`VOUCHER_BOOKING_MISMATCH` 已移入 B1-MUST（§4.2）。

### 4.5 批流一致（parity）口径

- 「1:1」指**判定谓词与主体相同**：`BIG_AMOUNT` 的 `amount ≥ 1,000,000`；`NEGATIVE_CASH` 的 `cash_total < 0`；`FILL_WITHOUT_VOUCHER` 的「fill 无 voucher_link」。区别只在评估时点：批是按 5 分钟轮询的当前状态，流是事件触发（+ 宽限）的观测时点。
- `FILL_WITHOUT_VOUCHER` 的宽限（120s）是**有界的业务等待**，不属于平台延迟；「≤60s」从宽限到期起算。`NEGATIVE_CASH` 是观测型：同一事件重放时若账户现金已被人工/后续流程修正，可能不再命中（记录 `is_replay=1`、`observedAt`）。
- B1 不新增 Spark 全量批作业；`realtime-ops.sh parity --rule <code> --trade-date <T>` 只读比较：旧批规则 SQL 的命中 entity 集 vs 流式规则在对应范围（occurrence/alert）的 subject 集，输出 `batchCount/streamCount/onlyBatch/onlyStream` 与可解释差异（宽限中、观测时点、`is_replay`）。验收用受控数据集要求一致（见 §14 AC-18）。
- 全量日终审计与流批结果对账（含 `CASH_MISMATCH/COST_MISMATCH` 口径修正）属 PHASE3-05。

---
## 五、时间语义、窗口、迟到与 as-of（不能未来函数）

### 5.1 时间字段（B1 新增与复用）

| 字段 | 来源 | 语义 |
|---|---|---|
| `occurredAt` / `occurred_at` | 信封 occurredAt（B0 规范化，Asia/Shanghai） | 事件时间；窗口归属、`<水印` 迟到判定、时序展示 |
| `publishedAt` | 信封可选；B1 occurrence 表 `published_at`、告警 `first_published_at` | 生产者写出时间（观测生产延迟）；详情/证据返回 `publishedAt` |
| `receivedAt` / `received_at` | Kafka record timestamp；B0 canonical、B1 occurrence 表 `received_at`、告警 `first_received_at` | 采集时间（观测采集延迟）；详情/证据返回 `receivedAt` |
| `visibleAt` / `visible_at` | 首次成功写入 `stream_event_record`（B0）；B1 occurrence 的入库时间 `visible_at` | **as-of 边界**：一切「当时可见」以此为准；B1 的 occurrence/告警以自己的 `visible_at`/`created_at` 为可见时间 |
| `tradeDate` / `trade_date` | `data.tradeDate` 否则 occurredAt 的上海日期（B0 规范化） | 交易日归属（日窗口分桶）；不是事件时间 |
| `detectedAt` / `detected_at` | B1 规则处理时刻（Flink 处理时间，服务器墙钟） | 评估时间；`data_cutoff` 取此值；宽限/观测语义的时间锚点；**不是 as-of 边界**（as-of 过滤一律用 `visible_at` / disposition `created_at`+`seq`） |
| `firstSeenAt` / `lastSeenAt` | `realtime_alert` | 告警/occurrence 首次与最近可见时间（B1 系统时间） |
| `dueAt` / `due_at` | 生成时计算（`first_seen_at + due_minutes`） | 处置时限（自然时间） |
| `dataCutoff` / `data_cutoff` | = 最近一次评估的 `detected_at` | 「该判断只使用此刻之前可见的信息」的声明 |
| `evidenceAsOf` / `evidence_as_of` | = 同上（或查询 asOf） | 证据装配的截止时间 |

- **不得混用**：`occurredAt` 不等于交易日，也不等于记账日；不能用 `now()` 猜交易日；日窗口用 `tradeDate`（ORDER_FILLED 来自信封，audit 事件来自 B0 规范化 `trade_date` = occurredAt 上海日期）。
- 全链路时区 `Asia/Shanghai`（DB URL `serverTimezone=Asia/Shanghai`；Flink `TZ`；时间落库 `datetime(3)`）。

### 5.2 水印、窗口与允许迟到

**水印（B1 自己的）**：B1 不依赖 B0 的 watermark 推进（两作业独立消费；B0 也提醒「无事件时水印不前进」）。B1 用水印生成器：

- `onEvent` 记录 `maxOccurredAt = max(maxOccurredAt, event.occurredAtEpochMs)`；
- `onPeriodicEmit`（每 1s）发出 `watermark = max(maxOccurredAt, nowMs) − 30000`，取历史最大、单调不回退；
- LIVE 的水印 = max(maxSeen, now) − 30s（单调）；**REPLAY 只用 maxSeen − 30s，不启用墙钟推进**（否则重放历史事件会被判为全部超窗）。LIVE 在轻微未来事件（B0 允许 ≤ now+60s）下可能略高于 now−30s，但不会超过「已见事件时间 − 30s」。因墙钟推进的部分记入 `stream_job_run.metrics_json.watermarkIdleAdvances`。有效范围可配（`watermarkOutOfOrderMs=30000`、`watermarkEmitIntervalMs=1000`）。

**窗口**：首版使用**固定（tumbling）事件时间窗口**（边界见 §4.2 的 window 列；1m → 60s，5m → 300s，1d → 以 `tradeDate` 分桶，即 Asia/Shanghai 的自然日）。允许迟到（allowedLateness）：1m/5m 窗口 60s，日窗口 300s。

- **归属**：`bucketStart = floor(occurredAtMs / windowMs) * windowMs`（分钟窗口）；日窗口 `windowKey = tradeDate`，窗口 `[tradeDate 00:00:00 +08, 次日 00:00:00 +08)`。
- **窗口聚合幂等（v1.1）**：每个窗口 `Agg` 维护已见 `seenEventIds` 集合——同一 eventId 重复投递（Kafka at-least-once / checkpoint 回放 / REPLAY）直接忽略，count、sum、eventIds 都不变、不触发阈值。`occurrence_key` 唯一键只是命中后的兜底，不能替代聚合幂等。`DUPLICATE_FILL_EVENT` 按不同 eventId 计数，同 eventId 重复只算 1。**生命周期/上限（v1.2）**：`seenEventIds` 随窗口 Agg 在 `windowEnd+allowedLateness` 的 event-time timer 中整条删除（不跨窗口保留）；小体量前提（1m/5m 窗口 ≤ 数十条、日窗口按账户 ≤ 千级），每窗口上限 5000 条，超限不再新增并记 `metrics_json.seenEventIdsTruncated`（不静默）。
- **命中时点（提前触发）**：所有窗口规则都是「≥ 阈值」型，**在聚合值首次达到阈值的事件到达时立刻产出一个 occurrence**（不等窗口关闭）；同一窗口后续事件只更新状态/不进新 occurrence（每窗口最多 1 个 occurrence，key `WIN:<subjectId>:<windowStart>`）。命中的 occurrence 的 `occurred_at` = 触发事件 occurredAt，`window_start/window_end` = 该窗口边界，`observed_json.window` = 首次命中时的计数/累计与 distinct eventIds。
- **关闭与清理**：对每个 key 注册事件时间定时器 `windowEnd + allowedLateness`；水印越过时清理该窗口状态（flink State TTL 兜底）。
- **窗口关闭后的迟到**：若事件到达时 `windowEnd + allowedLateness ≤ 当前水印`（该窗口状态已关闭），**不重开窗口、不计数、不产生/修改告警**；写 `alert_eval_skip`（`reason_code=LATE_AFTER_WINDOW_CLOSED`，含 rule/event/window/detectedAt/runId）并把 `stream_job_run.metrics_json.lateSkipCount` 加 1。这样迟到事件可查、可补算（`risk-replay`），不静默。
- **窗口内迟到**（`occurredAt < 当前水印` 但窗口未关闭）：照常计入窗口，occurrence 的 `late_arrival=1`；ledger `late_count` 累加。
- **逐事件规则**不做窗口：迟到也照常评估（occurrence `late_arrival=1`），不因迟到丢弃。
- **选择固定窗口的取舍**：每窗口一个 occurrence key，去重/重放确定；代价是跨窗口边界的突发可能被拆开（如 00:59 与 01:01 各 7 笔不触发 1m 阈值）。首版接受该限制；阈值要按真实分布校准，不靠把窗口调大掩盖。
- **状态恢复**：窗口状态与定时器随 checkpoint 恢复；无 savepoint 重启会丢未关闭窗口与未到期宽限计时（见 §10 与风险）。

### 5.3 迟到与重放（幂等裁决）

- **迟到定义**：事件到达处理时 `occurredAt < 当前 B1 水印` → `late_arrival=1`（B0 的 `late_arrival` 是 ingest 时的判定；B1 自己另判，两者可不同，各自记录）。
- **重放**：`realtime-ops.sh risk-replay --from/--to` 提交同代码有界作业（`run_mode=REPLAY`，独立 group `flink-b1-risk-review-replay`，不提交 group 位点、不读 LIVE 位点）；**幂等靠 DB 的 `alert_occurrence.occurrence_key` 唯一键**：同 occurrence 已存在 → 忽略（`duplicate_count++`），不改告警状态、不新增 disposition/outbox。重放可能补出新 occurrence（例如 LIVE 丢状态/漏处理），此时 `is_replay=1` 并走正常 sink 流程。
- 重放对**观测型**规则重新读取当前 DB：观测定格为「重放时的观测」，与 `is_replay=1` 一并记录；若已有 occurrence 则不会改写。
- **eventId 重复**：同 eventId 重投（at-least-once）由 B0 canonical 幂等吸收；B1 侧 occurrence key `EVT:<eventId>` 也会幂等忽略。同 fillId 不同 eventId（重复发布）是 `DUPLICATE_FILL_EVENT` 规则要发现的问题，不作为幂等去重。

### 5.4 观测语义（依赖业务表的规则）

依赖 `trade_account` / `trade_voucher_link` / `trade_order` / `trade_fill` 等的规则没有历史版本；B1 的定义：

- 在 evaluate 时读取一次业务表，记录 `observed_json.lookups[] = {table, key, observedAt, values...}`；occurrence 的 `data_cutoff=detected_at`。
- **这些规则不可用事件时间回溯复算**：历史 as-of 查询只返回已固化的 occurrence/observed 快照；不重新查当前 DB 来「重建当时」。
- `GET …/evidence` 无 asOf 时同时返回「observed（评估时快照）」与「current（当前实时只读状态）」并显式区分；带 asOf 时**不返回 current**，只返回 `visible_at ≤ asOf` 的 occurrence/observed。
- 读业务表失败（DB 瞬时异常）时不产生告警、不写假数据：该事件记 `alert_eval_skip`（`reason_code=LOOKUP_FAILED`，带 detail）与账本计数；下次重放可补。
- **同事务审计事件的提交可见性（v1.2，N1）**：`TradeEventBookingService.book()` 在 `transactionTemplate` 内调 `auditService.record("TRADE_BOOKED")` → `AuditEventPublisher` 立即发 Kafka，而事务要等 lambda 返回后才提交；**收到 `AUDIT.TRADE_BOOKED` 时不得立即读库判 VOUCHER_NOT_FOUND（会稳定误报）**。`VOUCHER_BOOKING_MISMATCH`（及 MAY 中 TRADE_BOOKED 触发的 CROSS_PERIOD/VOUCHER_WITHOUT_FILL/DUPLICATE_VOUCHER）必须经 `CommitVisibilityGate`：processing-time grace 3000ms + 有界重试 `[2000,5000,10000]` 确认 `journal_entry` 已提交可见后才评估；重试耗尽仍不可见 → 不产生 Hit，写 `alert_eval_skip(LOOKUP_NOT_VISIBLE)`。`ORDER_FILLED`/`ACCOUNT_OPENED` 经 outbox 在提交后投递，无此问题。

### 5.5 as-of 只读查询

`GET /quant/realtime/alerts?asOf=…` 与 `GET /quant/realtime/alerts/{alertId}?asOf=…` 提供**只读时点视图**（不修改任何数据；`asOf` 缺省即当前）：

- 列表：只包含 `realtime_alert.created_at ≤ asOf` 的告警（legacy 源按各自时间字段过滤；**默认可见性同当前视图：按 asOf 时点是否存在 LIVE occurrence（`EXISTS(alert_occurrence is_replay=0 AND visible_at ≤ asOf)`）判断**；`includeReplay=true` 取消；`origin` 仅附加过滤），`occurrenceCount` 仅统计 `alert_occurrence.visible_at ≤ asOf` 的记录，`lastSeenAt` 取该时点之前最后发生时间；**告警状态、owner、dueAt、escalated、closed、pendingReview 等一律取 `alert_disposition` 中 `created_at ≤ asOf` 且 `ORDER BY seq DESC LIMIT 1` 的 `state_after_json` 快照**（`seq` 自增为并列时间 tie-break；无 disposition → 仅当 alert.created_at ≤ asOf 视为 OPEN）。REOPEN 清空 owner/escalated/closed 由快照显式表达，**不再用 `to_owner` 非空值推断**。
- 详情：同上 + `occurrences`（`visible_at ≤ asOf`）/`dispositions`（`created_at ≤ asOf`，按 `seq`）/`suppressions` 仅列该时点前；`allowedActions` 在 asOf 模式返回空（历史视图不可写）。
- **唯一 as-of 边界**：occurrence 与 canonical 事件均以 **`visible_at`** 为界（`detected_at` 只显示评估时刻，不用于过滤）；disposition 用 `created_at ≤ asOf` + `seq` 取最新快照。证据：canonical 事件 `visible_at ≤ asOf`；`observations[]` 取 `alert_occurrence.visible_at ≤ asOf` 的固化 observed_json；不读 current；若某证据在 asOf 时不可见则不出现（字段为 null/缺失），不编造。
- 每一条 disposition（含 COMMENT/CLAIM/ASSIGN/ESCALATE/SUPPRESS 等非状态动作）都记录有效 `to_status` 与 `state_after_json` 快照（见详细设计 §2.5/§5.1）；非状态动作也产生可回放的快照。**确定性前提（v1.2）**：同一告警的 disposition 都在事务内 `FOR UPDATE` 锁行串行写入，`seq`（MySQL 自增，用 generated key/`LAST_INSERT_ID()` 取回）顺序=提交顺序，故 `created_at ≤ asOf` 取最大 `seq` 的快照唯一确定。**asOf 的默认可见性**：`EXISTS(alert_occurrence is_replay=0 AND visible_at ≤ asOf)`（与当前视图的 `has_live_occurrence` 对应；`includeReplay=true` 取消；`origin` 仅附加过滤）。
- **legacy 限制**：`audit_finding` / `risk_alert` 只有当前状态、没有状态历史，asOf 对 legacy 只按 `first_seen/created_at ≤ asOf` 过滤并展示当前状态（API 标注 `legacyAsOfLimited=true`）。
- `asOf` 超过 `now+60s` → 1000 参数错误；格式 `yyyy-MM-ddTHH:mm:ss.SSS+08:00`（也接受 `yyyy-MM-dd HH:mm:ss` 按 Asia/Shanghai）。

### 5.6 不制造未来函数的硬检查

1. 窗口只用 `occurredAt` 归属；LIVE 水印由已见事件与当前时间减容差构成（见 §5.2）；不读「将来的事件」。
2. 所有 as-of 过滤以 `visible_at`（canonical 与 occurrence 各自）为准；不以 `occurred_at` 代替。
3. DB 观测值带 `observedAt` 固化；as-of 不重查 DB。
4. 告警状态在 asOf 下由 disposition 最新快照（`created_at ≤ asOf`，`seq` 最大者的 `state_after_json`）重建，而不是用当前状态覆盖；`detected_at` 不参与 as-of 过滤。
5. 规则实现禁止 `System.currentTimeMillis()` 参与除水印/观测/时限之外的条件判断（窗口归属、阈值比较用事件字段）。

---

## 六、去重、抑制、告警生命周期与权限

### 6.1 dedupeKey、去重周期与 occurrence

- **dedupeKey**：`{ruleCode}@{ruleVersion}|{subjectType}:{subjectId}`（例：`BIG_AMOUNT@1.0|TRADE_FILL:FILL-20261226-001`）。规则版本进 key：版本变化 = 新口径告警，不混在旧版本告警里。
- **occurrence_key**（**唯一幂等键**，`alert_occurrence` 唯一键）：`{ruleCode}@{ruleVersion}|EVT:{eventId}`（逐事件）、`…|TIMER:{sourceEventId}`（宽限计时）、`…|WIN:{subjectId}:{windowStart}`（窗口）。`INSERT ... ON DUPLICATE KEY UPDATE occurrence_id=occurrence_id` 的 affectedRows>0（新插入）才更新告警状态/计数；重复（affectedRows==0）只加 `duplicate_count`。**只允许 duplicate-key 被吸收**（禁止裸 `INSERT IGNORE` 吞数据/约束错误，见详细设计 §4.8.1）。`dedupeKey` 只是告警分组维度，不承担幂等（总体硬规则 11 的「重复按 key 幂等」在 B1 = `occurrence_key` / eventId）。
- **活跃告警**：同一 `dedupe_key` 只允许一个非终态告警（DB 生成列 `active_key` 唯一约束；Flink 并行度 1 保证告警创建只有单一写者）。
- **命中进入已有活跃告警（无有效抑制时）**：新 occurrence 直接挂到该告警（`occurrence_count++`、`last_seen_at`、`last_event_at`、`data_cutoff`、`expected/actual` 更新为最新）；不新建告警。有有效抑制时一律走 SUPPRESSED（见本节末尾）。
- **命中时没有活跃告警（且无有效抑制）**（最新告警为终态或不存在）：
  - 无历史告警 → 新建 `cycle_no=1`，状态 OPEN；
  - 最新告警为终态且 `occurrence.visible_at − latest.last_seen_at ≤ dedupe_window_minutes`（按**可见时间**，不是事件时间）：
    - `reopen_policy=REOPEN`（HIGH/CRITICAL 默认）→ 同一 `alert_id` 重新打开为 OPEN（`reopen_count++`，清空 owner/closed 字段/`due_at` 重新计算为 `now + due_minutes`，写入系统 disposition `REOPENED` + outbox ALERT.UPDATED）；
    - `reopen_policy=ACCUMULATE`（MEDIUM 默认）→ 同一告警保持终态，仅追加 occurrence（`occurrence_count++`、`last_seen_at`），不重开、不发新卡；
  - 最新告警为终态且已超过去重周期 → **新告警实例**（同 `dedupe_key`，`cycle_no=latest.cycle_no+1`，新 `alert_id`，OPEN）。
- 告警在终态期间被 `ACCUMULATE` 追加 occurrence 后，若之后再有触发且距 `last_seen_at` 超过去重周期，同样新建 cycle。
- **抑制中的命中（v1.1 修正：抑制优先、全分支安静）**：存在有效抑制时，**无论是否已有活跃告警**，命中一律走 SUPPRESSED 分支——仍写 occurrence、累计 occurrence_count（observed_json 记 `suppressed=true`），但不改状态、不新开、不 REOPEN、**不发任何 outbox（包括活跃告警的 ALERT.UPDATED）**；抑制结束后下一次命中按正常规则处理。抑制优先于活跃累计/重开/新建。历史 occurrence 不删。
- **回填可见性（v1.2，N2）**：默认列表/摘要按 `realtime_alert.has_live_occurrence=1`（存在**任何 LIVE occurrence**）过滤，而不是按 `origin`：`NEW` 时 has_live_occurrence = !isReplay；此后任何分支（ACCUMULATE_ACTIVE / ACCUMULATE_TERMINAL / REOPEN / SUPPRESSED）只要插入 `is_replay=0` 的 occurrence 就把 has_live_occurrence 置 1（永不复位）；REPLAY occurrence 不改。因此 REPLAY 建出的告警被后续 LIVE 命中后**默认视图可见（origin 仍 REPLAY）**；纯回填（无 LIVE occurrence）默认隐藏，`includeReplay=true` 才显示；`origin` 参数只按首次来源附加过滤，不控制可见性。`hasLiveOccurrence` 在列表/详情返回。

### 6.2 抑制窗口（`alert_suppression`）

- 维度：`dedupe_key`（同规则同主体）；`suppressed_from=now`，`suppressed_until`（1 分钟 < 期限 ≤ now+72 小时，超过拒绝）；必填 `reason`，记录 `operator/created_at`，可 `revoked_at/by/reason`。历史告警、occurrence、disposition 不删除。
- 权限：MEDIUM/LOW → `ALERT_DISPOSE`；**HIGH/CRITICAL → `RISK_OVERRIDE`（独立权限）** + 理由（这是「覆盖风控」的一个受控入口）；全量审计（`alert_disposition` action=SUPPRESS `override_flag=1` + `audit_log` 镜像）。
- 生效：`AlertSink` 在任何分支判定前查询未过期且未撤销的抑制；抑制有效且存在 latest 告警时一律 SUPPRESSED（包括已有活跃告警的命中）——只记 occurrence/计数且 `observed_json.suppressed=true`，不改状态、不新建/不重开、不发任何 outbox；若抑制存在但无 latest 告警（异常）按无抑制处理。
- 撤销：`REVOKE_SUPPRESSION`（suppressionId）；权限同 SUPPRESS。撤销后下一次命中恢复正常。

### 6.3 状态机

```text
   OPEN ──ACKNOWLEDGE──► ACKNOWLEDGED ──START──► IN_PROGRESS
     │                       │                       │
     └─────── START ─────────┴───────────────────────┘
   （CLAIM / ASSIGN 可发生在非终态，只改 owner，不改状态）

   任意非终态：COMMENT / ESCALATE / REQUEST_RECHECK / SUPPRESS 均不改状态（抑制另记）

   任意非终态（PENDING_REVIEW 另见下）：ACKNOWLEDGE 可追加知悉人（不改状态）
   PENDING_REVIEW：仅 REVIEW_CLOSE / WITHDRAW_CLOSE_REQUEST / COMMENT / ACKNOWLEDGE（追加知悉人，不改状态）

   OPEN / ACKNOWLEDGED / IN_PROGRESS ──REQUEST_CLOSE──┬─（MEDIUM/LOW 且 closeResult≠OVERRIDDEN）→ 终态
                                                     └─（HIGH/CRITICAL 或规则要求复核 或 closeResult=OVERRIDDEN）→ PENDING_REVIEW
   PENDING_REVIEW ──REVIEW_CLOSE(APPROVE)──► RESOLVED / FALSE_POSITIVE / DUPLICATE / OVERRIDDEN
   PENDING_REVIEW ──REVIEW_CLOSE(REJECT) / WITHDRAW_CLOSE_REQUEST──► pending_review_from_status
   终态（RESOLVED / FALSE_POSITIVE / DUPLICATE / OVERRIDDEN）：无用户动作；新命中按 §6.1 处理
```

| 状态 | 含义 | 可否用户处置 |
|---|---|---|
| `OPEN` | 新告警，未认领/待处置 | 是 |
| `ACKNOWLEDGED` | 至少一人知悉（**不代表已解决**） | 是 |
| `IN_PROGRESS` | 已开始处置（有负责人） | 是 |
| `PENDING_REVIEW` | 高等级关闭/覆盖申请待第二人复核 | 仅复核、撤回、评论 |
| `RESOLVED` | 已解决（填结果+理由+依据） | 否（可被新命中重开/新 cycle） |
| `FALSE_POSITIVE` | 误报（填理由+依据） | 否 |
| `DUPLICATE` | 重复告警（填 `duplicateOfAlertId`+理由+依据） | 否 |
| `OVERRIDDEN` | 覆盖风控关闭（独立权限+理由+依据+审计） | 否 |

### 6.4 动作矩阵（`POST /quant/realtime/alerts/{alertId}/dispositions`）

| action | 适用状态 | 权限（`X-User-Roles`） | 必填 | 效果 |
|---|---|---|---|---|
| `ACKNOWLEDGE` | OPEN / ACKNOWLEDGED / IN_PROGRESS / PENDING_REVIEW | `ALERT_DISPOSE` | — | OPEN→ACKNOWLEDGED；其余状态只追加知悉人（不改状态） |
| `CLAIM` | OPEN / ACKNOWLEDGED / IN_PROGRESS | `ALERT_DISPOSE` | — | `owner=operator`（仅当 owner 为空或已为本人；否则用 ASSIGN） |
| `ASSIGN` | OPEN / ACKNOWLEDGED / IN_PROGRESS | `ALERT_DISPOSE` | `owner` | 改负责人为指定用户（不改状态） |
| `START` | OPEN / ACKNOWLEDGED | `ALERT_DISPOSE` | —（无 owner 时 owner=operator） | → IN_PROGRESS（记录开始时间） |
| `COMMENT` | 任意状态（含终态） | `ALERT_DISPOSE` | `note` | 只加备注 |
| `ESCALATE` | 任意非终态 | `ALERT_DISPOSE` | `reason`（或 note） | `escalated=1`；不改状态、不自动通知 |
| `REQUEST_RECHECK` | 任意非终态 | `ALERT_DISPOSE` | `note` | 记录「请求重新对账/复核原始流水」；不改状态、不自动执行对账 |
| `REQUEST_CLOSE` | OPEN / ACKNOWLEDGED / IN_PROGRESS | `ALERT_DISPOSE`；`closeResult=OVERRIDDEN` 需 `RISK_OVERRIDE` | `closeResult` + `reason` + `basis`；`DUPLICATE` 需 `duplicateOfAlertId` | 规则/级别需复核 → PENDING_REVIEW；否则直接终态 |
| `REVIEW_CLOSE` | PENDING_REVIEW | `ALERT_CLOSE_REVIEW`（且 operator ≠ `pending_review_by`） | `reviewDecision`（APPROVE/REJECT）；REJECT 需 `reviewNote` | 批准→终态；驳回→回 `pending_review_from_status` |
| `WITHDRAW_CLOSE_REQUEST` | PENDING_REVIEW | `ALERT_DISPOSE` | — | 撤回申请，回 `pending_review_from_status` |
| `SUPPRESS` | 任意状态 | MEDIUM/LOW：`ALERT_DISPOSE`；HIGH/CRITICAL：**`RISK_OVERRIDE`** | `suppressedUntil` + `reason` | 新建 `alert_suppression`；不改当前状态；高等级 `override_flag=1` |
| `REVOKE_SUPPRESSION` | 任意状态 | 同 SUPPRESS（按告警级别） | `suppressionId` | 撤销抑制 |

- `REQUEST_CLOSE` 的 `closeResult ∈ {RESOLVED, FALSE_POSITIVE, DUPLICATE, OVERRIDDEN}`，对应终态；`DUPLICATE` 必须提供另一个存在的 `duplicateOfAlertId`（不等于自己）。
- `OVERRIDDEN` 只能通过 `closeResult=OVERRIDDEN` 走 `REQUEST_CLOSE`；无论级别都要求 `RISK_OVERRIDE`、`reason`+`basis`，且**一律进入 PENDING_REVIEW 由第二人复核**（`ALERT_CLOSE_REVIEW`，复核人≠申请人）后才是终态（见 §6.6）。
- 所有动作 `requestId` 必填（客户端 UUID，`(alert_id, request_id)` 唯一；重复提交返回原处置，不产生重复副作用）；缺 `X-User-Name` 拒绝。
- **动作映射（阶段计划「转人工业务流程」等对照）**：`REQUEST_RECHECK`=请求重新对账/复核原始流水（只记录，不自动执行）；「跳转改单/撤单/冲销」= 不新增业务写接口，FE-6 按 `subjectType/subjectId`（orderId/fillId/entryId）跳转既有交易/凭证页面，用户另行确认（B1 不写业务表）；「转研究/转决策卡」延后到 PHASE3-06+（不在 B1 动作集）；`COMMENT`=添加备注；`ESCALATE`=升级（无自动通知）；`CLAIM`/`ASSIGN`=认领/分派；`SUPPRESS`=抑制。
- **快照与排序**：每条 disposition（含 COMMENT/CLAIM/ASSIGN/ESCALATE/SUPPRESS 等非状态动作）都写校验后的有效 `to_status` 与 `state_after_json` 快照；`seq` 自增（并列时间 tie-break）。as-of 回放取 `created_at ≤ asOf` 的最新 `seq` 快照，REOPEN 的清空语义也由快照显式给出（不依赖 `to_owner`）。

### 6.5 负责人、时限、知悉人

- **owner**：初始 NULL；`CLAIM`/`ASSIGN`/`START` 设置；列表/详情显示「未认领」；无自动派单/值班表（未决项）。
- **dueAt**：告警创建/重开时 `now + rule.due_minutes`（CRITICAL 30m / HIGH 240m / MEDIUM 1440m）；重开时重算；`overdue = now > due_at && status 非终态`。逾期只展示/筛选（`?overdue=true`），B1 不做自动升级或通知。
- **知悉人**：`ACKNOWLEDGE` 处置记录的 operator 集合（可多人）；告警行不存单一 ack 字段，API 以 `acknowledgers` 返回（`operator, at`），`acknowledgedBy` 为最近知悉人。
- **系统动作**：`CREATED`（告警创建，operator=system，to_status=OPEN）、`REOPENED`（重开，operator=system，to_status=OPEN）也写 `alert_disposition`，使时间线完整并可做 as-of 状态重建。

### 6.6 关闭结果、原因、第二人复核

- 关闭必须填：`closeResult`（= 终态）、`reason`（为什么结束，非空，≤500）、`basis`（依据/证据/已执行的人工流程，非空，≤500）。缺任一 → 1000 错误，不改变状态。
- 需要第二人复核：规则 `close_requires_second_review=1`（首版 = 级别 HIGH/CRITICAL，或 `closeResult=OVERRIDDEN` 时）→ `REQUEST_CLOSE` 只进入 `PENDING_REVIEW`，记录 `pending_review_*`；由**另一名**持 `ALERT_CLOSE_REVIEW` 的用户 `REVIEW_CLOSE` 批准/驳回；同人复核一律拒绝（1000，「复核人不能是申请人」）。
- 复核驳回 → 回 `pending_review_from_status`（保留原因/依据在处置记录与 reviewNote）；清空 `pending_review_*`（历史在 `alert_disposition`）。
- 非高等级（MEDIUM/LOW 且非 OVERRIDDEN）`REQUEST_CLOSE` 直接终态，写 `closed_by/closed_at/close_*` 与 `alert_disposition`。
- `close_result`/`close_reason`/`close_basis` 同时保留在告警行（最新一次关闭），历史在 disposition；重开时清空关闭字段（历史 disposition 留着）。

### 6.7 覆盖风控（`RISK_OVERRIDE`，独立权限）

覆盖风控**不是**「多点一次确认」，B1 的落地：

1. 独立 RBAC 权限 `RISK_OVERRIDE`（默认只 ADMIN；是否授予其他角色由管理员决定，不能靠普通 `ALERT_DISPOSE` 自批）。
2. 两个受控入口：① `REQUEST_CLOSE` 且 `closeResult=OVERRIDDEN`（最终终态 `OVERRIDDEN`）；② 对 HIGH/CRITICAL 告警设置 `SUPPRESS` 抑制。两者均要求 `reason`（SUPPRESS 还需期限 ≤72h），OVERRIDDEN 还需 `basis`，`override_flag=1`。
3. 审计：`alert_disposition` 记录 + `audit_log` 镜像（`operation=ALERT_OVERRIDE` / `ALERT_SUPPRESS`）+ `alert_event_outbox`（`ALERT.CLOSED` / `ALERT.DISPOSITIONED`）；不提供「一键强制账实平衡」「自动修账」「删除告警」。
4. `OVERRIDDEN` 的告警在统一视图与列表强标 `overridden=true`、不纳入「已解决」正向统计（summary 单列）。
5. 覆盖风控**不改变**任何业务事实与规则判定：若条件仍在，后续命中仍会按去重/重开策略触发新告警（不会因为覆盖而永久静默；要静默必须显式设置有限期的抑制）。

### 6.8 权限清单与角色种子（`file/phase41_realtime_alert_rbac.sql`，hakira_auth 手工执行）

| 权限 | 说明 | 默认授予 |
|---|---|---|
| `ALERT_VIEW` | 查看实时告警、证据、规则、评估跳过、统一视图 | ADMIN、AUDITOR、TRADER |
| `ALERT_DISPOSE` | 认领/分派/知悉/开始/评论/升级/请求复核/申请关闭/撤回/非高等级抑制 | ADMIN、AUDITOR |
| `ALERT_CLOSE_REVIEW` | 高等级告警关闭/覆盖申请的第二人复核 | ADMIN、AUDITOR |
| `RISK_OVERRIDE` | 覆盖风控（OVERRIDDEN 关闭；HIGH/CRITICAL 抑制） | ADMIN（默认仅 ADMIN；普通处置权限不能替代） |

- 校验：沿用 `QuantPermission.require(roles, "<PERM>")`（`X-User-Roles` 来自网关 JWT）；缺权限 → `BizException(BIZ_ERROR, "无权限: 需要权限 <PERM>（请重新登录以刷新权限）")` → `resultCode=1, errorCode=1000`。
- 补充校验：`X-User-Name` 必填（缺 → 1000「缺少 X-User-Name」）；复核人 ≠ 申请人；`requestId` 幂等。
- 数据范围：`ALERT_VIEW` 即可看全部账户告警（未做账户级隔离，列未决）。
- 旧接口 `/audit/findings/{id}/ack`、`/trade/risk/alerts/{id}/ack` 的权限不变；B1 不赋予新 API 处置旧表记录的能力（legacy 只读）。

### 6.9 审计留痕与不变式

- `alert_disposition` 只追加（无 UPDATE/DELETE 接口；系统只在状态推进时插入新行）；每次状态迁移 `from_status → to_status` 必在 disposition 中留一条（系统动作 `CREATED/REOPENED` 也记）。
- 用户写动作镜像 `audit_log`（`operation` 为 `ALERT_<ACTION>`，`entity_type` 为 `REALTIME_ALERT`，`entity_id=alert_id`，`detail` 含 action/result/operator 截断到 500）；`OVERRIDDEN`/高等级 `SUPPRESS` 用 `ALERT_OVERRIDE`/`ALERT_SUPPRESS` 以突出。
- 告警不删除：不提供 DELETE；没有任何自动关闭；没有「条件消除即关闭」的自动逻辑（证据 API 可显示 current 状态供人决定）。
- 所有写入事务内完成（状态 + disposition + outbox + audit_log）；失败回滚并返回 1000，不留半截。

### 6.10 通知（B1 不做）

- 不做邮件/企业微信/短信/电话/站内推送；「卡片可见」= API 可见 + FE 轮询（15–30s）。`alert-events` 只是平台内生命周期事件，B1 无消费者；将来可用它接通知。

---

## 七、证据链与统一告警视图

### 7.1 证据链（`GET /quant/realtime/alerts/{alertId}/evidence`）

固定分节，未知/缺失字段为 `null` 并标注 `missing`，不写 0、不编造：

| 分节 | 来源 | 说明 |
|---|---|---|
| `sourceEvents[]` | `stream_event_record` by eventId（`occurrence.source_event_ids`） | 原始事件：eventId、type、source、occurredAt、**publishedAt、receivedAt**、visibleAt、topic/partition/offset、rawPayload、data；不存在时 `canonicalMissing=true` 但仍列出 occurrence 中保存的 eventId/observed |
| `order` | `trade_order` by `orderId` | 订单（side/orderType/price/qty/filledQty/status/rejectReason/tradeDate） |
| `fill` | `trade_fill` by `fillId` | 成交（price/qty/amount/costBasis/tradeDate/tradeTime） |
| `fees` | `trade_fill`（或事件 `data` 的 `commission/stampDuty/transferFee/fees`） | 费用明细与合计；缺失 null |
| `voucherLink` | `trade_voucher_link` by fillId | 成交→凭证关联 |
| `voucher` | `journal_entry` + `journal_entry_line` by entryId | 凭证头（entryDate/voucherNo/status/totalDebit/totalCredit）+ 分录行；另有 `relatedEntries`（冲销凭证等，只按明确的 voucher_no/description 取，不猜） |
| `account` | `trade_account` by accountId | 评估时观测（occurrence.observed_json）+ 当前只读值（无 asOf 时） |
| `consumeLog` | `event_consume_log` by eventId（或 fillId） | 记账消费状态（SUCCESS/FAILED/PROCESSING、错误、voucherNo） |
| `outbox` | `trade_event_outbox` by eventId | 发件箱状态与重试 |
| `tradeOpsLog[]` | `trade_ops_log`（按 orderId / fillId / accountId 关联的最近 N 条） | 操作记录 |
| `auditLog[]` | `audit_log`（entity_id = entryId/fillId/orderId 的相关记录） | 审计操作记录（TRADE_BOOKED、REVERSE_ENTRY、VOID_ENTRY…） |
| `observations[]` | `alert_occurrence.observed_json`（全部 occurrence） | 期望值 / 实际值 / 观测快照 / 窗口计数 |
| `dispositions[]` | `alert_disposition` | 处置历史（同详情） |

- **实际影响 / 潜在影响分开**：`realtime_alert.actual_impact_json` / `potential_impact_json` 独立列；未知为 `NULL`（API `null` → FE 显示「未知」）；不写 0。例如 `BIG_AMOUNT` 实际影响 = 成交金额（已发生敞口），潜在影响 NULL；`FILL_WITHOUT_VOUCHER` 实际影响 NULL（尚未量化），潜在影响 = `amount + fees`（未记账金额，文字注明推断）；`NEGATIVE_CASH` 实际影响 = 负现金缺口（绝对值），潜在影响 NULL。
- **期望值 vs 实际值**：`expected_json` / `actual_json` 顶层列（最近一次命中）+ occurrence 的 observed 保留每次。
- **数据截止**：`dataCutoff` = 最近评估 `detected_at`；`evidenceAsOf` 同上；每个 canonical 事件带 `visibleAt`。

### 7.2 统一告警视图

`GET /quant/realtime/alerts`（`source` 默认 `ALL`）把三源归一为同一 view model（列表项字段见详细设计 §6）：

| 源 | 识别 | 状态映射 | 字段策略 |
|---|---|---|---|
| `REALTIME` | `alertKey=alertId=ALT-…` | 原文八态 | 全字段；`legacyReadOnly=false`；可经新 API 处置 |
| `LEGACY_AUDIT_FINDING` | `alertKey=LEGACY_AUDIT:<findingId>`、`alertId=findingId` | `OPEN→OPEN`、`ACK→ACKNOWLEDGED`、`FALSE_POSITIVE→FALSE_POSITIVE`、`RESOLVED→RESOLVED` | `ruleCode/ruleName/severity/entityType/entityId/detail→summary/firstSeenAt/lastSeenAt/ackBy`；`occurrenceCount=null`（未知）；`owner=null`；`dueAt=null`；`legacyReadOnly=true` |
| `LEGACY_RISK_ALERT` | `alertKey=LEGACY_RISK:<alertId>`、`alertId=alertId` | `OPEN→OPEN`、`ACKED→ACKNOWLEDGED` | `ruleCode=rule_type`、`subjectType=PORTFOLIO`、`subjectId=portfolio_id`、`accountId/code/message/metricValue/limitValue/tradeDate`；`firstSeenAt=created_at`；`lastSeenAt=null`；`occurrenceCount=null`；`owner=null`；`dueAt=null`；`legacyReadOnly=true` |

- `superseded`：`alert_rule.legacy_superseded=1` 的规则（首版：STREAM-001、STREAM-002、BIG_AMOUNT、FILL_WITHOUT_VOUCHER、NEGATIVE_CASH）对应的旧 `audit_finding` 行标 `superseded=true`（API 按规则集合计算，不改旧表）。`source=ALL`（默认）**不包含** superseded 的旧 finding；`source=LEGACY_AUDIT_FINDING` 或 `includeSuperseded=true` 时返回。旧 `risk_alert` 不被接管，始终包含。**v1.1：`legacy_superseded` 种子初始为 0（不预置 1）；只有 cutover 真正停掉旧生产方后，才在 §7.3 的 cutover 步骤把已接管规则置 1——未 cutover 时旧 OPEN finding 仍在默认 `source=ALL` 可见；回滚时置回 0。**
- 统一列表分页：`limit`（1–100，默认 20）+ `offset`（≥0）+ `total`（真实 COUNT，SQL UNION 查询，不伪造分页）；排序：严重级别优先（CRITICAL→HIGH→MEDIUM→LOW）、同级按 `lastSeenAt` 倒序、再按 `alertKey`。`summary` 的计数不含 superseded 旧 finding，另给 `legacySupersededExcluded`。
- **不跨源合并**：同主体的 legacy finding 与实时告警不做自动合并/去重（切换后旧生产方停写是主要去重手段）；不修改旧处置接口的行为。

### 7.3 旧数据兼容策略与切换（cutover）

1. **不改旧数据**：`audit_finding`、`audit_run`、`risk_alert`、`audit_rule` 的历史行保持不变；B1 不向 `audit_finding`/`risk_alert` 写新行。
2. **切换前（双轨期）**：`legacy_superseded` 种子为 0，旧 finding 仍在默认 `source=ALL` 可见；B1 作业可启动、新告警只进新表；旧消费者/批规则照旧运行；先完成 parity 验证，再执行停写（第 3 步）。此时想看旧源可用 `source=LEGACY_AUDIT_FINDING`（始终包含旧行）。
3. **旧生产方停写（切换）**：对 STREAM-001/002：把 `task` 的 `AUDIT_KAFKA_ENABLED=false`（只关 task 的旧消费者；**不能关 entry 的 AUDIT_KAFKA_ENABLED**——那是审计事件发布方）。对已流化的批规则（`BIG_AMOUNT`、`FILL_WITHOUT_VOUCHER`、`NEGATIVE_CASH`）：把 `audit_rule.enabled=0`（按 rule_code，只改 enabled 配置，不改历史 finding）；未流化规则保持 enabled 让旧批继续运行。停写完成后执行 **`UPDATE alert_rule SET legacy_superseded=1 WHERE legacy_rule_code IN ('STREAM-001','STREAM-002','BIG_AMOUNT','FILL_WITHOUT_VOUCHER','NEGATIVE_CASH')`**，默认统一视图自此隐藏这些旧 finding（`source=LEGACY_AUDIT_FINDING` / `includeSuperseded=true` 仍可查）。
4. **验证**：切换后观察 ≥ 一个批处理周期（5 分钟）+ 新事件：`audit_finding` 不再新增已流化规则的 finding；统一视图 `source=ALL` 无 superseded 行；`source=LEGACY_AUDIT_FINDING&includeSuperseded=true` 仍可见旧行；实时告警正常。
5. **回滚**：`AUDIT_KAFKA_ENABLED=true`（task）、`audit_rule.enabled=1`（已流化规则）、**`UPDATE alert_rule SET legacy_superseded=0 WHERE legacy_rule_code IN (...)`**，停 B1 作业；旧路径恢复；新表数据保留（不删除）；统一视图恢复展示旧源（旧 finding 重新进入默认 `source=ALL`）。旧 `audit_finding` 行未动。
6. **存量 OPEN finding**：不改状态；`source=LEGACY_AUDIT_FINDING` 可查；其旧处置接口仍可用；新实时告警重新开始（不迁移 old finding 的 ack/状态）。

---

## 八、数据模型与迁移（概要；字段/DDL 见详细设计 §2）

| 表 | 用途 | 关键约束 |
|---|---|---|
| `alert_rule` | 规则目录与版本（阈值/窗口/去重/时限/复核要求） | PK `(rule_code, rule_version)`；`enabled`；`legacy_rule_code`/`legacy_superseded` |
| `realtime_alert` | 实时告警实例（按 dedupeKey + cycle） | PK `alert_id`；`UNIQUE(dedupe_key, cycle_no)`；生成列 `active_key` UNIQUE（同 dedupeKey 仅一个非终态）；`status` 八态；owner/due/close/pending_review 字段；`actual/potential_impact_json`；**`origin`（首次来源，仅展示）、`has_live_occurrence`（存在任何 LIVE occurrence；默认可见性依据，永不复位）、`first_published_at`、`first_received_at`** |
| `alert_occurrence` | 每次命中（幂等） | PK `occurrence_id`；**`UNIQUE(occurrence_key)` 为唯一幂等键**；occurred/**published_at/received_at**/detected/visible/window/observed_json/run_id/is_replay/late |
| `alert_disposition` | 处置与生命周期记录（append-only） | PK `disposition_id`；**自增 `seq`（as-of 排序/tie-break）**；`UNIQUE(alert_id, request_id)`；每条都写有效 `to_status` 与 **`state_after_json` 快照**；action/from/to/result/reason/basis/note/operator/override_flag/suppression/duplicateOf/dueAt/to_owner |
| `alert_suppression` | 抑制窗口 | PK `suppression_id`；dedupe_key/alert_id/suppressed_until/reason/operator/revoked_* |
| `alert_eval_skip` | 超窗迟到 / 字段缺失 / 观测失败等未评估记录 | PK `skip_id`；UNIQUE `(rule_code, rule_version, event_id, reason_code)`；不静默丢弃 |
| `alert_event_outbox` | 告警生命周期事件 outbox（→ `alert-events`） | PK `event_id`；status NEW/SENT/FAILED；retry_count；payload |

- 迁移：`file/phase41_realtime_alert.sql`（ledger；`CREATE TABLE IF NOT EXISTS`，不改旧表；规则种子 v1.0 12 条 + `INSERT IGNORE` 幂等）；登记 `scripts/db-init.sh` 与 `docs/conventions/目录约定.md`（Lead 负责文档登记）。
- 权限：`file/phase41_realtime_alert_rbac.sql`（`hakira_auth`；4 个新权限 + 角色映射；手工执行，不入 db-init）。
- 旧表 `audit_finding` / `risk_alert` / `audit_rule` / `audit_run` **不 ALTER、不写新行**（`audit_rule.enabled` 配置切换除外，属切换操作）。
- 持久性：告警不删除；不建归档/清理（后续阶段再议）。

---

## 九、API 概要（`hakira-ledger-quant`，经 gateway 9000，前缀 `/quant/realtime`）

| 方法与路径 | 权限 | 用途 |
|---|---|---|
| `GET /quant/realtime/alerts` | `ALERT_VIEW` | 统一只读列表（REALTIME + legacy），过滤 `source/status/severity/ruleCode/accountId/code/owner/overdue/from/to/includeSuperseded/includeReplay/origin/asOf`，`limit/offset/total`；默认排除无 LIVE occurrence 的纯回填告警（`has_live_occurrence=0`；`includeReplay=true` 包含；`origin` 仅附加过滤） |
| `GET /quant/realtime/alerts/summary` | `ALERT_VIEW` | 待处置/逾期/按级别/按规则/legacy 计数（今日决策台卡片数据） |
| `GET /quant/realtime/alerts/{alertId}` | `ALERT_VIEW` | 实时告警详情（含 occurrence 最近 N 条、dispositions、pendingReview、closed、acknowledgers、allowedActions；支持 `asOf`） |
| `GET /quant/realtime/alerts/{alertId}/evidence` | `ALERT_VIEW` | 证据链（原始事件/订单/成交/费用/凭证/分录/审计日志/观测；支持 `asOf`） |
| `GET /quant/realtime/rules` | `ALERT_VIEW` | 规则目录与版本/阈值/窗口/去重/时限 |
| `GET /quant/realtime/eval-skips` | `ALERT_VIEW` | 未评估记录（超窗迟到、字段缺失、观测失败） |
| `POST /quant/realtime/alerts/{alertId}/dispositions` | 按 action（见 §6.4） | 追加一条处置（认领/知悉/开始/评论/升级/请求复核/申请关闭/复核/撤回/抑制/撤销抑制）；`requestId` 幂等 |

- 统一 `Result<T>`（`resultCode/errorCode/errorInfo/data`）；错误用 `BizException(BIZ_ERROR, …)`（1000）；时间 ISO-8601 带 `+08:00`；`asOf` 缺省 null。
- 只读列表的 SELECT 聚合（UNION ALL）与真实 `total`；列表不返回大字段（`rawPayload`、完整证据只在详情/证据接口）。
- 详细字段/示例/错误用例、`allowedActions`、`asOf` 语义见详细设计 §6。
- `API-DOCUMENT.md` 更新与 OpenAPI/前端 typegen 由 Lead/后续实现负责（本轮不改）。

---
## 十、Flink 作业、运行账本与运维

### 10.1 作业与运行形态

| 项 | 值 |
|---|---|
| 作业代码 `job_code` | `STREAM_RISK_REVIEW` |
| Flink 作业名（REST 可见） | `b1-stream-risk-review` |
| 主类 | `com.hakira.ledger.flink.risk.RiskReviewJob` |
| 输入 | Kafka `trade-events`、`audit-events`；复用 `EventEnvelopeNormalizer` / `KafkaRecordDeserialization` |
| 并行度 | 1（与 B0 同；告警创建单一写者，窗口状态按 key 分区） |
| LIVE group / logical_run_key | `flink-b1-risk-review-live` / `STREAM_RISK_REVIEW:LIVE` |
| REPLAY group / logical_run_key | `flink-b1-risk-review-replay`（不提交位点、不读 LIVE 位点） / `STREAM_RISK_REVIEW:REPLAY:<replayKey>` |
| Checkpoint | interval 30s、EXACTLY_ONCE、timeout 120s、max-concurrent 1、unaligned 关、externalized RETAIN_ON_CANCELLATION、`CHECKPOINT_DIR=file:///flink/checkpoint`（共享卷，复用 B0） |
| 重启 | fixed-delay 3 次 × 10s（与 B0 同）；耗尽 → 作业失败，由 reconcile 回写 |
| jar | 同一个 `hakira-ledger-flink/target/hakira-ledger-flink-job.jar`；新增包 `com.hakira.ledger.flink.risk.*`（无新依赖；沿用 connector/MySQL/Jackson） |
| 输出 | 7 张新表中的 6 张（规则表只读）+ `stream_job_run` |

### 10.2 运行账本（复用 `stream_job_run`）

- `job_code=STREAM_RISK_REVIEW`，`job_version=phase3-03-v1.0.0`（示例），`logical_run_key` 如 §10.1；`attempt` 由 `(logical_run_key, attempt)` 唯一约束递增；`run_id` 形如 `SJR-…`。
- 字段复用：`status`（PENDING/RUNNING/SUCCESS/FAILED/CANCELLED）、`flink_job_id`、`checkpoint_no/at`、`watermark_at`、`input_from_offsets`、`input_to_offsets`、`committed_offsets`、`input_count`、`output_count`（新 occurrence 数）、`duplicate_count`（重复 occurrence 忽略数）、`late_count`（B1 判定迟到的事件数）、`dlq_count`（评估跳过的事件数，含字段缺失/观测失败/非法信封）、`heartbeat_at`、`started_at/finished_at`、`error_code/error_msg`、`replay_of_run_id`、`triggered_by`、`metrics_json`。
- `metrics_json`（B1 扩展）：`evaluatedCount`、`invalidCount`、`lateSkipCount`、`watermarkIdleAdvances`、`ruleHits`（按 ruleCode）、`alertsCreated`、`alertsReopened`、`alertsAccumulated`、`ruleCatalogVersion`、`startPolicy` 与 `freshStart`（是否无已提交位点首启）。
- **LIVE 首启（v1.1）**：默认 `--startPolicy latest` → `committedOffsets(OffsetResetStrategy.LATEST)`；fresh group 从 latest() 起，**不回填 30 天历史**；`--startPolicy earliest` 仅显式测试/受控使用并留痕。历史回填只能走有界 `risk-replay --from/--to`（`is_replay=1`、`origin=REPLAY`；**纯回填 has_live_occurrence=0 默认列表/摘要不含，includeReplay=true 才显示**；若该告警后续有 LIVE occurrence，则 has_live_occurrence=1 默认可见）。
- 终态写者与 B0 同口径：**REPLAY** 前台 attached，main 在 `env.execute()` 返回/异常后写 SUCCESS/FAILED/CANCELLED 并 rethrow；**LIVE** `flink run -d`，main 只写 RUNNING，终态由 `realtime-ops.sh risk-reconcile-runs` 读 Flink REST 回写（FINISHED→SUCCESS、FAILED→FAILED、CANCELED→CANCELLED；REST 不可达且心跳 >120s → FAILED(`HEARTBEAT_TIMEOUT`)）；reconcile 只改 `status=RUNNING` 的行。
- 心跳 ≤30s；`stale` 由读接口按 `RUNNING 且 heartbeat_at < now−120s` 计算（复用 B0 的 `GET /quant/bigdata/stream/jobs` 即可看到新 job_code —— 实现时确认该接口按 job_code 分组，B0 已按 `PARTITION BY job_code`）。
- 不修改 B0 `stream_job_run` 表结构；如需新列走 metrics_json。

### 10.3 运维脚本 `scripts/realtime-ops.sh`（配套 `scripts/realtime_ops.py`）

与 `bigdata-ops.sh` 同风格（`set -euo pipefail`、用 `docker compose`/`docker exec`、不硬编码密码、写 `triggered_by`）。B0 的脚本硬编码 `STREAM_INGEST_NORMALIZE`，B1 独立脚本，不改 B0 脚本。

| 子命令 | 动作 |
|---|---|
| `risk-up [--savepoint <path>] [--triggered-by]` | 先 `risk-reconcile-runs` 收口旧 LIVE；查 Flink REST 是否已有 `b1-stream-risk-review` RUNNING；否则 `docker exec hakira_ledger_flink_jobmanager flink run -d -m flink-jobmanager:8081 -c com.hakira.ledger.flink.risk.RiskReviewJob /opt/flink/hakira-ledger-flink/target/hakira-ledger-flink-job.jar --mode LIVE ...`；等账本出现 RUNNING + flink_job_id。可选 `--savepoint` 恢复。 |
| `risk-status` | Flink REST 作业/checkpoint + 账本最近 attempt + 最近告警计数（只读） |
| `risk-cancel [--savepoint]` | `flink cancel [-s <dir>]`，轮询 REST 到 CANCELED 后调 reconcile 写 CANCELLED + finished_at |
| `risk-replay --from <json> --to <json> [--replay-key <key>]` | 前台 attached 有界 REPLAY（独立 group，不提交位点；main 写终态）；to 为 exclusive；失败非 0 退出 |
| `risk-reconcile-runs [--run-id <id>] [--stale-seconds 120]` | 与 B0 reconcile 同逻辑，但只扫 `job_code=STREAM_RISK_REVIEW` 的 RUNNING/PENDING 行（PENDING 超时置 FAILED HEARTBEAT_TIMEOUT） |
| `rule-list [--enabled]` | 打印 `alert_rule` 当前启用版本/阈值/窗口（只读） |
| `parity --rule <code> [--trade-date <T>] [--strict]` | 只读对比旧批 SQL 命中 entity 集 vs 流式告警 subject 集（§4.5）；输出差异 + 可解释项；`--strict` 有差异非 0 |
| `sla-report [--from <ts>] [--to <ts>]` | 由 occurrence 的 `occurred_at/detected_at/visible_at` 计算每规则 p50/p95（后端可见延迟）；只读 |
| `outbox-retry [--limit 100]` | 把 `alert_event_outbox` 的 FAILED 且 retry_count 未超限的行重置为 NEW（运维确认后；非必须但便于恢复） |
| `cutover-status` | 只读检查：`audit_rule` 已流化规则 enabled 值、compose 中 task 的 AUDIT_KAFKA_ENABLED、最近 audit_finding 是否有已流化规则新增（判定切换是否干净） |

- 不提供自动调度（PHASE3-10 A3）；`risk-up`/`risk-reconcile-runs` 可由宿主 cron 调用，记录 triggered_by。
- cutover 的 SQL/配置由运维按详细设计 §8.5 手工执行（脚本 `cutover-status` 只读核对）；不自动停旧生产方。

### 10.4 健康检查（`scripts/docker-healthcheck.py` 扩展，只读）

- 常驻容器仍 17（不新增）；Flink JM/TM 既有检查保留。
- 新增：Flink 作业 `b1-stream-risk-review` 在 `/jobs/overview` 中 RUNNING（缺失 → FAIL，提示 `risk-up`）；最新 `stream_job_run`（job_code=STREAM_RISK_REVIEW）RUNNING 且心跳新鲜（>120s → FAIL）；checkpoint 新鲜度（≤300s 宽限，参照 B0 实现）；`GET /quant/realtime/alerts/summary`（带 token/权限）返回 200；近 10 分钟 Flink 容器 ERROR/Exception 扫描（B0 已加入，沿用）。
- 无通知渠道，因此 healthcheck 只做退出码/输出，不做推送。

### 10.5 运行期恢复与补偿

- LIVE 升级用 `risk-cancel --savepoint` → `risk-up --savepoint <path>`（保存窗口状态、未到期宽限计时、水印）；新提交建立新 attempt。
- **无 savepoint 重启**（例如意外丢状态）：未关闭的窗口累计与未到期的宽限计时丢失；需要补算时，用 `risk-replay --from/--to` 重放对应 offset 区间（独立 REPLAY 组）；已有 occurrence 幂等忽略；重放的宽限计时重新计时 120s（再观测当前 DB）。
- **canonical 缺失**：B1 不自行补偿 canonical 缺失的事件；证据接口对缺失事件标 `canonicalMissing`（见 §7）。
- `alert_event_outbox` 的 relay 在 quant 服务中（`@Scheduled` 约 2s 扫描 NEW/批量 50/`kafkaTemplate.send().get(5s)` 后 mark SENT，失败 retry_count++ 至 3 次置 FAILED，记录 last_error），模式同 `TradeEventOutboxRelay`。`alert-events` key = `dedupeKey`。

---
## 十一、时效目标（≤60s 的口径）

B 设计（BIG-DATA §1.1 / §5.3）的目标：「账簿/交易高优告警 = 业务事件提交成功 → 风险卡片可见 p95 ≤60s」，并拆分四段。B1 的落地口径：

| 段 | 含义 | B1 目标 / 测量 |
|---|---|---|
| A 生产→总线 | 业务提交成功 → Kafka 可读 | 现有 outbox relay 约 2s（audit 事件直接发送）；用信封 `publishedAt`/`occurredAt` 与 canonical `receivedAt` 观测，不纳入 B1 承诺的「平台处理」 |
| B 总线→规则落库 | Kafka → B1 处理 → occurrence/alert 写入 | 事件型规则即时评估（不等水印/窗口）；目标 p95 ≤10s（B1 backend）；`detected_at − occurred_at` 可测 |
| C 落库→API 可见 | alert 写入 → 读接口返回 | 立即可见（同库查询）；`visible_at`/`created_at` 与查询 |
| D 前端显示 | 前端轮询 15–30s → 卡片渲染 | FE-6 实现；`CardVisibleAt` 埋点；目标 p95 ≤30s |

- **B1 验收口径**：对「事件可判定」的高优规则（STREAM-001/002、NEGATIVE_CASH、ORDER_FILL_CHAIN_INVALID、以及达到阈值的窗口规则）注入/回放：`visible_at − occurred_at` 后端 p95 ≤30s（目标）、单次最大 ≤60s；含 D 段的端到端 p95 ≤60s 目标由 FE-6 联调验证（不在 B1 后端验收内假称完成）。
- **宽限计时（FILL_WITHOUT_VOUCHER）**：`ORDER_FILLED` → 宽限 120s → 观测 → 告警；「≤60s」从宽限到期（评估时刻）起算，即 `visible_at − (occurred_at + grace)`；宽限本身是业务等待，不计入平台延迟。
- **窗口规则**：从「阈值首次达到的那个事件」的 `occurred_at` 起算（提前触发设计），不等到窗口关闭；所以 1m/5m 窗口不天然违反 ≤60s。
- **观测型**：`detected_at` 为评估时刻；`observedAt` 固化。
- 测量：`realtime-ops.sh sla-report`（按 ruleCode 的 p50/p95）或验收脚本轮询 API（首见时间戳）。B1 不引入 Prometheus；指标来自表字段。
- 若目标达不到（如注入批量/重放导致排队），记录为 **未达目标** 并说明；不把宽限/窗口累计/前端轮询时间藏进「平台延迟」。

---

## 十二、FE-6 联动（契约范围；前端由 FE-6 实现）

FE-6（[设计](../../frontend/design/FE-6-REALTIME-RISK-OPERATIONS-DESIGN.md)）的「实时风险与运营中心 / 今日决策台」消费 B1 的只读 API；B1 不改 `frontend/`。

| FE-6 需求 | B1 提供 |
|---|---|
| 风险列表（严重度/状态/账户/规则/时间过滤） | `GET /quant/realtime/alerts`（过滤参数见 §9 / 详细设计 §6.4；真实分页） |
| 今日决策台「未处置高优风险」卡片 | `GET /quant/realtime/alerts?status=…&severity=CRITICAL,HIGH&overdue=…` + `GET …/summary`（计数、逾期、按规则） |
| 卡片统一字段 id/type/severity/title/status/occurredAt/dataAsOf/subjectRef/actualImpact/potentialImpact/accountId/owner/deadline/actions | 列表项提供 `alertKey/source/ruleCode/severity/status/title/subjectType/subjectId/accountId/code/firstSeenAt/lastSeenAt/dataAsOf/actualImpact/potentialImpact/owner/dueAt/overdue/allowedActions/legacyReadOnly`；未知为 null → 显示「未知/--」 |
| 只展示可实现动作 | 详情 `allowedActions: [{action, allowed, reason}]` 由后端按状态+角色权限+`X-User-Roles` 计算；前端只渲染 allowed=true 的按钮（FE 可再做一次权限交集） |
| 知悉 ≠ 解决、去重不删历史 | 状态/文案来自八态；`occurrenceCount / reopenCount / dispositions / suppressions` 可查；`ACKNOWLEDGE` 只到 ACKNOWLEDGED |
| 高优关闭必填结果、第二人复核 | `REQUEST_CLOSE` → `PENDING_REVIEW` → `REVIEW_CLOSE`；不需要前端自己判定（`allowedActions` + 错误文案） |
| 覆盖风控独立权限 + 理由 | `RISK_OVERRIDE` 权限；`closeResult=OVERRIDDEN` 或高等级 `SUPPRESS`；`override_flag` / `overridden` 展示 |
| 证据详情按时间顺序：原始事件 → 委托/成交 → 凭证/账簿 → 规则判断 → 用户处置 | `GET …/evidence` 固定分节（§7.1）+ `GET …/{alertId}` 的 `occurrences/dispositions` |
| 数据截至 / 数据年龄 | 列表/详情 `dataAsOf` / `dataCutoff`；`firstSeenAt/lastSeenAt`；前端用浏览器时间算年龄，不伪造 |
| 回填与时间四元组 | `hasLiveOccurrence`（默认可见性：存在 LIVE occurrence 即可见；`includeReplay=true` 才显示纯回填）、`origin`（首次来源，仅展示）、`firstPublishedAt/firstReceivedAt` 与 occurrence/sourceEvents 的 `publishedAt/receivedAt/occurredAt/visibleAt` 一并展示（缺失显示未知） |
| 轮询 15–30s、隐藏暂停、失败保留旧数据 | FE-6 既有设计；API 幂等只读 |
| legacy 统一视图 | 列表 `source=LEGACY_AUDIT_FINDING / LEGACY_RISK_ALERT` 行 `legacyReadOnly=true`，不出现处置按钮（可给旧页面链接）；`superseded` 默认排除 |
| 空态 | 无待办 → 返回空列表/0 计数；前端显示「今天无需行动」 |

- 本阶段不改 FE-6 设计文档与前端实现；B1 API 实装后由 FE-6 执行 typegen/typecheck/unit/build/E2E（真实网关只读，写处置需单独授权）。
- `allowedActions` 不替代后端校验；即使前端绕过，后端仍按 §6.4 校验并返回 1000。

---
## 十三、实施步骤与排期（W3–W5，参照阶段计划）

| 步骤 | 内容 | 产出 / 自检 |
|---|---|---|
| 1 | DDL `phase41_realtime_alert.sql`（7 表 + 规则种子）+ RBAC 迁移 + 登记 db-init / 目录约定；dev 复跑两次确认幂等 | 表存在；种子 12 条；`audit_rule` 未被修改 |
| 2 | Flink 规则目录 / 纯函数评估器 + 窗口 / 水印 / 宽限计时 + 单测（Flink harness） | 单测覆盖阈值/边界/迟到/窗口 |
| 3 | `AlertSink`（occurrence 幂等 → 告警 cycle / 重开 / 抑制 / 系统 disposition / outbox）+ 单测 | 同 occurrence 重复不重复计数；dedupe 规则测试 |
| 4 | Flink 作业入口 + 账本 + `scripts/realtime-ops.sh`（up / status / cancel / replay / reconcile）+ compose quant env | LIVE RUNNING、REPLAY 终态与幂等 |
| 5 | quant：统一列表 / 摘要 / 详情 / 证据 / 规则 / eval-skips + 处置写（状态机 / 复核 / 覆盖 / 抑制 / 幂等）+ 权限 + outbox relay + 单测 | API 200/1000 用例；无权限被拒 |
| 6 | 健康检查 / ci-local 扩展；注入验收（合成事件 + 测试夹具）+ parity + SLA 报告 | AC-01~22 证据 |
| 7 | cutover：停旧流（task `AUDIT_KAFKA_ENABLED=false`）与已流化批规则 `audit_rule.enabled=0`；核对 `cutover-status`；记录回滚步骤 | 旧 finding 不新增；统一视图 superseded 生效 |
| 8 | Lead：API-DOCUMENT / INDEX / ROADMAP / ARCHITECTURE 同步、测试报告、验收；FE-6 联调 | 门禁 G2 证据 |

- 3 周偏紧的前提：只做首版 12 条规则；可选增量（§4.4）只在步骤 1–6 都通过后考虑；不铺全量审计 / B2 / B3。
- 每个步骤先可验证再往下；不把「规则全部流化」当成本阶段验收条件。

---

## 十四、验收标准

（详细命令、注入 JSON、断言见详细设计 §9；自动化注入只用合成 `TEST-` 事件 + 测试夹具，不调用凭证保存/提交/审核/冲销/作废/委托等业务写接口；真实业务写验收需用户另行授权。）

| ID | 场景 | 期望 |
|---|---|---|
| AC-01 | 向 `trade-events` 注入一条 `TEST-` 前缀的大额 `ORDER_FILLED`（amount ≥ 1,000,000） | 目标时效内出现 `BIG_AMOUNT` 告警（MEDIUM）；有 occurrence（`occurrenceCount` / `repeatCount`）、`expected/actual`（阈值 vs 金额）、来源事件可回查；subject = `TRADE_FILL:<fillId>` |
| AC-02 | 注入 `AUDIT.REVERSE_ENTRY`（上海时间 23:00，合成）→ STREAM-001/002 告警；完成 cutover 后核对旧消费者 | 两条告警分别产生（不同 dedupeKey）；切换后 task 不再新增 STREAM-001/002 的 `audit_finding`；旧 finding 仍在（superseded 默认排除） |
| AC-03 | `FILL_WITHOUT_VOUCHER`：注入无 link 的 `ORDER_FILLED`，等宽限 120s；以及宽限内已有 link 的反例 | 前者在宽限到期后 ≤60s 出现 HIGH 告警，证据含 link 缺失观测；后者不告警（测试库夹具/合成事件） |
| AC-04 | `NEGATIVE_CASH`：测试夹具账户 `cash_total<0`，注入对应账户 `ORDER_FILLED` | CRITICAL 告警；`observed_json` 固化 cash_total 与 observedAt；`dataCutoff` 非空；时限按 CRITICAL |
| AC-05 | 窗口：同一 5m 窗口 2 次 `AUDIT.REVERSE_ENTRY`（同一 entry）→ `MULTI_REVERSAL_5M`；同一 1m 窗口 10 笔 `ORDER_FILLED` → `TRADE_BURST_1M`；同 tradeDate 同 fillId 两个不同 eventId → `DUPLICATE_FILL_EVENT`；同 tradeDate 累计 amount ≥5,000,000 → `ACCOUNT_DAILY_AMOUNT`；同 operator 5 次高危 → `HIGH_RISK_OPS_5M`；**同 eventId 重复投递两次（不足阈值）不累加、不告警；不同 eventId 达到阈值才告警** | 每条规则在阈值首次达到时产生 1 个 occurrence；同窗口再增事件不产生第 2 个 occurrence；**`seenEventIds` 聚合幂等：重复 eventId 的 count/amountSum/eventIds 不变**；`windowStart/windowEnd/observed.window` 正确 |
| AC-06 | 窗口超窗迟到：在窗口已关闭后注入该窗口的迟到事件 | 不重开窗口、不新增/修改告警；`alert_eval_skip` 有 `LATE_AFTER_WINDOW_CLOSED` 行；ledger `metrics_json.lateSkipCount` 增加；API `eval-skips` 可查 |
| AC-07 | 去重/重开：同规则同主体在去重窗口内多次命中 → 1 条告警且 occurrence_count 累计；关闭后在窗口内再命中：HIGH → 同 alertId REOPEN（reopen_count++，系统 `REOPENED`），MEDIUM → ACCUMULATE 保持终态并累计；超过去重周期 → 新 cycle_no 新 alertId | 满足 dedupeKey 去重；无重复卡片；`alert_occurrence` 唯一键不重复插入 |
| AC-08 | 抑制：MEDIUM 告警 `SUPPRESS`（ALERT_DISPOSE）→ 期内命中（**含已有活跃告警的命中**）不新开/不重开、仍记 occurrence 与计数、`observed_json.suppressed=true`、**无任何新 outbox（含无 ALERT.UPDATED）**；到期恢复；HIGH 告警用 ALERT_DISPOSE 抑制被拒（1000），持 RISK_OVERRIDE 可；`REVOKE_SUPPRESSION` 生效；历史不删 | 权限/审计/覆盖标记正确；抑制优先于活跃累计 |
| AC-09 | 生命周期：`ACKNOWLEDGE` → ACKNOWLEDGED（非终态）；`ACKNOWLEDGE/CLAIM/ASSIGN/START/COMMENT/ESCALATE/REQUEST_RECHECK` 均留 disposition；非法状态动作（终态除 COMMENT 外）被拒 | 状态机与动作矩阵一致；`allowedActions` 与后端一致 |
| AC-10 | 高等级关闭：`REQUEST_CLOSE` 缺 reason/basis 被拒；补齐 → PENDING_REVIEW；同人 REVIEW_CLOSE 被拒；另一名 ALERT_CLOSE_REVIEW 用户 APPROVE → 终态；REJECT → 回原状态；撤回；非高等级（MEDIUM）直接关闭 | 终态/回退/复核字段/复核记录正确；`DUPLICATE` 必须带有效 `duplicateOfAlertId` |
| AC-11 | 覆盖风控：无 RISK_OVERRIDE 的 `closeResult=OVERRIDDEN` 被拒；有权限 + reason + basis 后仍为 PENDING_REVIEW，须另一名 ALERT_CLOSE_REVIEW 用户 approve → OVERRIDDEN，`override_flag=1`，`audit_log` 有 `ALERT_OVERRIDE`；验证业务表/持仓/账务未被改动 | 覆盖不纳入「已解决」统计；不自动改账/平仓 |
| AC-12 | 统一视图：dev 中已有 legacy `audit_finding` / `risk_alert` 行可见；view model 字段正确（legacy 只读、occurrenceCount=null、状态映射）；被接管规则的旧 finding 需 `includeSuperseded=true` 或 `source=LEGACY_AUDIT_FINDING` 才出现；旧表行数/checksum 在 B1 操作前后不变 | 三源归一；旧表零改动；旧接口行为不变 |
| AC-13 | 重放幂等：`risk-replay` 同一 offset 区间两次 | 第二次不新增 occurrence/alert（duplicate_count>0）；已有告警状态/occurrenceCount 不变；REPLAY run SUCCESS + finished_at；不影响 LIVE run；`is_replay` 正确；REPLAY 新产生的告警 `origin=REPLAY`、`has_live_occurrence=0`，默认 `/alerts` 与 summary 不含，`includeReplay=true` 才出现（AC-19）；若该告警后续获**成功插入的** LIVE occurrence → `has_live_occurrence=1`，默认可见；同 occurrence_key 的 LIVE duplicate 不算（v1.4） |
| AC-14 | 迟到 + asOf：迟到但未超窗的事件照常计入并标 `late_arrival=1`；`asOf=T` 查询在 create→ack→close→reopen 后仍返回 T 时点状态（状态/计数/owner，由 disposition 最新 `seq` 的 `state_after_json` 快照给出；REOPEN 后的 owner=null/escalated=false/closed=null 可正确回放）；`detectedAt < asOf < visibleAt` 的 occurrence 不出现在 asOf 视图；证据只含 `visible_at ≤ T` 的事件/观测，asOf 详情 `allowedActions` 为空；asOf 未来时间被拒 | as-of 只读，不改数据；唯一界 = visible_at |
| AC-15 | 权限边界：无 ALERT_VIEW → 1000；无 ALERT_DISPOSE 写被拒；legacy alertKey 经新 disposition 接口被拒（1000，只读）；无 DELETE 路由；请求缺 X-User-Name 被拒；重复 `requestId` 幂等返回 | 权限/只读/幂等 |
| AC-16 | ≤60s：注入 ≥20 条事件可判定的高优测试事件，记录 t0→API 首见；另测宽限/窗口命中时点 | 后端 `visible_at − occurred_at` p95 ≤30s（目标）、最大 ≤60s；宽限/窗口按 §11 从评估/阈值命中起算；未达标如实记录 |
| AC-17 | 回归与运行：17 容器 running；`b1-stream-risk-review` RUNNING；`stream_job_run` 心跳/checkpoint 新鲜；`docker-healthcheck` 退出 0；B0 的 `/quant/bigdata/**` 与 ingest 行为不变；`ci-local.sh`、`doc-lint.sh` 通过（doc-lint 对新增文档的 INDEX 未登记 warning 在 Lead 登记后消除） | 无回归；无新增 ERROR |
| AC-18 | 批流一致：`realtime-ops.sh parity` 对 `BIG_AMOUNT` / `NEGATIVE_CASH`（以及宽限后的 `FILL_WITHOUT_VOUCHER`）在受控测试数据上比较 | 主体集合一致；差异列明原因（宽限中/观测时点/is_replay）；`--strict` 无未解释差异 |
| AC-19 | LIVE 首启策略：无已提交位点（fresh group）启动 LIVE → 启动前写入的 `TEST-` 事件不被消费、不产生告警；启动后新事件正常产生。`risk-replay` 有界回填后产生 `origin=REPLAY` 告警；**再以同 dedupeKey 的 LIVE 事件成功插入新 occurrence（ACCUMULATE/REOPEN；非 duplicate）测试混合可见性** | 默认 `--startPolicy latest`（不回填历史）；纯回填告警（`has_live_occurrence=0`）默认列表/摘要不含、`includeReplay=true` 出现；**LIVE 新 occurrence 后 `has_live_occurrence=1`、默认视图出现（origin 仍 REPLAY）；duplicate LIVE 不算（v1.4）**；账本 `metrics_json.startPolicy=latest, freshStart=true`；`--startPolicy earliest` 仅显式传入时生效并留痕 |
| AC-20 | 时间四元组：对任一注入事件，`GET .../evidence` 的 `sourceEvents[]` 与 detail 的 `occurrences[]` 同时含 `publishedAt`（publish）/`receivedAt`（collect）/`occurredAt`（event）/`visibleAt`（data as-of），且 detail 有 `firstPublishedAt`/`firstReceivedAt`/`dataAsOf` | `stream_event_record` 的 `published_at` 被 select 并输出；四元组字段非空（旧事件缺 publishedAt 时为 null 并注明）；`dataAsOf`/`dataCutoff` 与 `visibleAt` 分开；`detectedAt` 不充当 as-of 边界 |
| AC-21 | `ORDER_FILL_CHAIN_INVALID` 端到端：注入 `ORDER_FILLED`（如 orderId 无对应 trade_order）→ 即时评估产生 HIGH 告警（`reasonCodes` 含 `ORDER_NOT_FOUND`），证据 `order=null`；以夹具造 LIMIT/CANCELLED 订单注入不一致成交 → 对应 reasonCode 命中；lookup 异常 → `LOOKUP_FAILED` skip | 命中、reasonCodes、证据缺失标注正确；不因订单不存在而静默或 500 |
| AC-22 | `VOUCHER_BOOKING_MISMATCH` 端到端 + 提交可见性：对无 journal 的测试 entryId 注入 `AUDIT.TRADE_BOOKED` → **不产生 Hit**（耗尽后 eval-skips 有 `LOOKUP_NOT_VISIBLE`）；在重试窗口内提交夹具 unbalanced journal_entry/lines → gate 下一轮查到后正确命中 `NOT_BALANCED`；平衡凭证不命中 | 不得在 audit 已发但事务未提交时 hit；提交后重试可正确命中；无 VOUCHER_NOT_FOUND 告警 |

---
## 十五、风险、限制与未决

### 15.1 风险与缓解

| 风险 | 级别 | 缓解 |
|---|---|---|
| 3 周 W3–W5 内首版 12 条规则 + 告警/API/FE 契约偏大 | 高 | 首版只做 12 条必做规则；可选增量可延后；不碰 B2/B3；按 §13 分步可验证；cutover 可在验收后单独执行 |
| 观测型规则的「1:1」被误解为可复算 | 中 | 文档与 API 显式分层（observed vs current）；重放 `is_replay` + `observedAt`；parity 只承诺当前/受控数据集 |
| 业务表状态在重放/观测时已变 → 与旧批结果不一致 | 中 | 观测语义写明；parity 解释差异；不把当前状态伪装成历史；3-05 全量审计收口 |
| 无 savepoint 重启丢窗口/宽限计时 | 中 | 运维必须带 savepoint 升级（`risk-cancel --savepoint` → `risk-up --savepoint`）；补算用 `risk-replay`；风险文档化 |
| 固定窗口的边界拆分漏报 | 中 | 阈值校准（新 rule_version）；文档明确；不隐蔽 |
| 宽限 120s 对 entry 消费延迟是否够 | 中 | 默认 120s 可配（新版本）；观测 `event_consume_log` 状态入证据；试运行校准 |
| 旧 `AuditStreamConsumer` 停用/回滚配置（task `AUDIT_KAFKA_ENABLED`） | 中 | 只关 task（不关 entry）；`cutover-status` 只读核对；回滚开关；旧行未动 |
| `audit-events` 无 outbox，30 天后不可重放；legacy audit 无 eventId → DERIVED_OFFSET 不能跨 offset 去重 | 中 | 继承 B0 已知限制；B1 仅依赖保留窗口内重放；文档化 |
| 观察期间新规则误报/噪声（阈值初值） | 中 | 首版阈值保守；试运行观察；改阈值走 rule_version；不自动通知 |
| `AUDIT.TRADE_BOOKED` 早于记账事务提交发布 → VOUCHER_BOOKING_MISMATCH 误报 | 高（v1.2 已修） | `CommitVisibilityGate`（§4.7.1）：processing grace 3000ms + 重试 [2000,5000,10000]，确认 `journal_entry` 可见后才评估；不可见不 Hit，耗尽写 `alert_eval_skip(LOOKUP_NOT_VISIBLE)`；补单测/AC-22 |
| LIVE 首次启动不回填 → 切换前历史异常缺口不会被自动发现 | 中 | 历史回填只走有界 `risk-replay --from/--to`（单独审批、`is_replay=1`、纯回填 `origin=REPLAY, has_live_occurrence=0` 默认视图排除）；LIVE 命中后可见；3-05 全量审计兜底 |
| 抑制优先静默：活跃告警在抑制期内不推 `ALERT.UPDATED` | 低 | 评审确定的一致口径（抑制=安静）；occurrence/计数仍记、`observed.suppressed=true`；到期恢复；单测 + AC-08 锁定 |
| 告警表增长、无归档 | 低 | 索引 + 首版量小；后续阶段再议归档；不删除 |
| 无账户级数据隔离；ALERT_VIEW 即全量 | 中（安全） | 记录为未决；B1 沿用现有系统无数据范围隔离的现实；不假称已隔离 |
| 旧 `CASH_MISMATCH` 多账户口径缺陷未修 | 中 | 不在 B1 流化，3-05 全量审计时按账户辅助维度修正并留版本 |
| 缺通知渠道 → 高优告警只能靠人工看页面 | 中 | 本阶段只承诺 API 可见 + FE 轮询；通知与值班表列未决 |
| 规则目录种子与代码常量漂移 | 中 | 启动时逐字段校验，不一致 FAILED（`RULE_CATALOG_MISMATCH`）；单测校验 |
| `alert-events` 成为无人消费的事件 | 低 | 契约保留 30d；用于回调/通知/审计的起点；B1 不依赖其正确性（告警真相在 MySQL） |
| 状态机/复核逻辑测试不足 | 中 | state machine / 幂等 / 复核 / 覆盖单元测试 + API 集成用例（§9）；只读与实际处置分权 |

### 15.2 限制（明确写下，不藏）

- B1 只覆盖「事件发生 → 告警」的可判定异常；**不是**完整对账/全量审计（3-05 负责）。
- 窗口是固定桶；接近边界的频次可能漏报（见 §5.2）。
- 告警不自动关闭；即使证据后来补齐/条件消除，也需要人工关闭（API 展示 current 证据辅助判断）。
- 无外部通知/无值班表/无自动升级；逾期只在列表与 summary 可见。
- legacy 表的 asOf 只是时间过滤，不重建状态历史。
- 观测型规则的历史 as-of 只读固化快照。

### 15.3 未决 / 待确认

1. **新规则阈值**：`MULTI_REVERSAL_5M=2/5m`、`HIGH_RISK_OPS_5M=5/5m`、`TRADE_BURST_1M=10/1m`、`ACCOUNT_DAILY_AMOUNT=5,000,000/日`、`DUPLICATE_FILL_EVENT=2/日` 为首版初值，是否接受/需调整为业务认可值（调整 = 新 rule_version）。
2. **宽限 120s**（`FILL_WITHOUT_VOUCHER`）：是否足够覆盖 entry 记账消费延迟（试运行校准）。
3. **角色与授权**：默认 AUDITOR 有 `ALERT_DISPOSE` + `ALERT_CLOSE_REVIEW`、`RISK_OVERRIDE` 仅 ADMIN、TRADER 只读——是否符合「谁能处置/复核/覆盖」；没有独立 RISK 角色（是否新增角色由用户决定）。
4. **通知与负责人**：无外部通知、无自动派单；是否需要值班/负责人名单与升级规则（后续阶段）。
5. **数据范围**：是否要求按账户/组合隔离可见范围（B1 未做）。
6. **legacy 治理**：旧 `audit_finding` / `risk_alert` 何时归档/迁移为统一模型（B1 只读统一视图；A5 后续）。
7. **是否批准** 可选增量规则（§4.4）在首版验收后同阶段增量开启，或一律移交 3-05。
8. **观测语义接受度**：`NEGATIVE_CASH` / `ORDER_FILL_CHAIN_INVALID` 等依赖当前业务表观测，as-of 只认固化观测——请确认此口径（不假装历史可复算）。
9. **`alert-events` 消费者**：B1 只生产不消费；由谁消费（通知/其他服务）留给后续阶段。
10. **历史 audit 无 outbox 的 30 天限制** 继承 B0；是否要在 3-05 补审计 outbox。
11. **LIVE 历史回填审批**：默认 fresh 从 latest() 起不回填；是否/何时用有界 `risk-replay` 补切换前缺口、由谁审批（回填告警 `origin=REPLAY, has_live_occurrence=0`，默认视图排除，需单独确认后执行）。

---

## 十六、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-26 | 首版：PHASE3-03（B1）总体设计 — 目标/非目标、现状盘点、总体架构、规则体系（首版 12 条 + 可选增量 + 8 条批规则取舍）、时间/窗口/迟到/as-of、去重/抑制/生命周期/权限、证据链/统一视图/兼容与 cutover、7 张新表、API 概要、Flink 作业与账本、≤60s 口径、FE-6 契约、实施步骤、AC-01~22、风险与未决 |
| v1.1 | 2026-12-26 | 按 Lead / b0-reviewer 独立评审修订（5 blocking + 7 non-blocking）：抑制优先且活跃告警抑制期亦不发 outbox（observed.suppressed=true）；窗口 Agg 按 seenEventIds 聚合幂等；as-of 用 `seq` + `state_after_json` 快照重建、observations 统一 `visible_at` 边界（`detected_at` 不作过滤）；LIVE fresh 从 latest() 起不回填（历史回填仅 `risk-replay`，`origin=REPLAY` 默认视图排除，`includeReplay`）；补 `publishedAt`/`receivedAt` 契约与 AC-20 四元组（AC-19 首启/回填）；`VOUCHER_BOOKING_MISMATCH` 拉入 MUST（12 条）；`legacy_superseded` 种子 0、cutover 置 1/回滚置 0；`occurrence_key` 统一为唯一幂等键；幂等插入仅吸收 duplicate-key；补人工业务流程动作映射；BIG_AMOUNT.expected 统一 threshold/comparator |
| v1.2 | 2026-12-26 | 按 Lead v1.1 focused 复核（2 条新 blocking + 5 小项）：**N1** `AUDIT.TRADE_BOOKED` 在记账事务提交前发布 → 新增 `CommitVisibilityGate`（processing grace 3000ms + 重试 `[2000,5000,10000]` 确认 `journal_entry` 已提交可见后才评估；不可见不 Hit，耗尽 `alert_eval_skip(LOOKUP_NOT_VISIBLE)`；VOUCHER_BOOKING_MISMATCH 移除 VOUCHER_NOT_FOUND Hit）；**N2** 默认可见性改按 `realtime_alert.has_live_occurrence`（存在任何 LIVE occurrence；REPLAY 建出的告警被 LIVE 命中后置 1，origin 仍 REPLAY）；`includeReplay`/`origin`/asOf（EXISTS live occurrence `visible_at ≤ asOf`）同步；补 AC-21 ORDER_FILL_CHAIN_INVALID、AC-22 VOUCHER_BOOKING_MISMATCH 端到端；删 amountLt 残留；补 seenEventIds 生命周期/小体量前提与 5000 上限；补 as-of 的 FOR UPDATE 串行前提与 seq 取回说明 |
| v1.3 | 2026-12-26 | 按评审 APPROVE 后 3 项非阻断澄清：拓扑/分发补 CommitVisibilityGate 分支；`origin` 旧表述改为 has_live_occurrence 口径；重复键 0 行分支在 LIVE 命中时仅置 has_live_occurrence=1（不增计数/不改状态/不发 outbox）。 |
| v1.4 | 2026-12-26 | 实现 review 定稿：撤销 v1.3 的 duplicate LIVE 置 has_live_occurrence；只有成功插入的 is_replay=0 occurrence 才计 LIVE occurrence，current 与 asOf 一致；相应 AC 文案同步。 |
