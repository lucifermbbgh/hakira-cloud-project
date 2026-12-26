# PHASE3-05 日终规模化底座（B3-lite）— 设计文档

> **文档 ID：** DOC-PHASE3-05-DESIGN
> **版本：** v1.1 · 2026-12-27
> **阶段：** PHASE3-05 · 日终规模化底座（三期 B3-lite）
> **状态：** ✅ 设计评审通过（v1.1；待实现/验收）
> **维护人：** hakira
> **模块：** hakira-ledger-spark（3 个 one-shot 作业）· hakira-ledger-quant（`/quant/bigdata/b3/**` 只读）· `file/phase43_daily_audit_quality_reconcile.sql` · `scripts/b3-ops.sh` · `scripts/docker-healthcheck.py`
> **上游：** [三期阶段步骤与排期 — 设计](THIRD-PHASE-STAGE-PLAN-DESIGN.md) · [三期 B 大数据与实时智能 — 设计](BIG-DATA-REALTIME-INTELLIGENCE-DESIGN.md) · [第三期量化研究分析与大数据平台 — 总体设计](QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md) · [PHASE3-02 数据与流批平台底座 — 设计](PHASE3-02-DATA-STREAM-BATCH-PLATFORM-DESIGN.md) · [PHASE3-03 实时账簿风控与交易流水复核 — 设计](PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-DESIGN.md) · [PHASE3-04 持仓/关注行情与官方公告事件中心 — 设计](PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-DESIGN.md)
> **关联：** [PHASE3-05 详细设计](../../detailed-design/phase3/PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-DETAILED-DESIGN.md) · [PHASE3-02 详细设计](../../detailed-design/phase3/PHASE3-02-DATA-STREAM-BATCH-PLATFORM-DETAILED-DESIGN.md) · [PHASE3-03 详细设计](../../detailed-design/phase3/PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-DETAILED-DESIGN.md) · [PHASE3-04 详细设计](../../detailed-design/phase3/PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-DETAILED-DESIGN.md) · [ARCHITECTURE](../ARCHITECTURE.md) · [API-DOCUMENT](../API-DOCUMENT.md) · [ROADMAP](../../requirements/ROADMAP.md) · [INDEX](../../INDEX.md) · [FE-6 实时风险与运营中心 — 总体设计](../../frontend/design/FE-6-REALTIME-RISK-OPERATIONS-DESIGN.md)
>
> **本轮约束：** 只新增本设计与详细设计两份文档；不改代码、不改 INDEX / ARCHITECTURE / ROADMAP / API-DOCUMENT、不改旧表或历史数据、不 commit。实现须等评审通过且 Lead/用户批准开工；DDL、类名、路径、脚本名均为设计建议，实际命名以实现评审为准。
> **依据（2026-12-27 只读核查，非验收）：** 当前根 compose 17 个常驻容器运行中；B1 有 12 条 MUST 规则启用，B2 有 6 条 MARKET_QUOTE 规则启用；旧 `audit_rule` 8 条仍全部启用，旧审计仍有 6 条 OPEN `audit_finding`，其中 4 条是旧 `CASH_MISMATCH` 的全局 1002 口径对 4 个账户的重复误报；按账户口径修正后为 0 条。dev 有 8 个有效关注代码，2026-12-25（周五）有 1 条关注域报价快照。
> **评审修订（v1.1，2026-12-27）：** 按 Lead 独立评审 REQUEST_CHANGES（3 阻断）：① 快照 checksum 升 `MARKET_QUOTE_DAILY_CHECKSUM_V2`（覆盖 scope/missing/selected/口径版本），复用前核对 `sourceRefs.scopeCodes`/`missingCodes`/`selectionRule`/版本；同 asOf 关注域变化返回 `FAILED SNAPSHOT_SCOPE_CHANGED`、不复用旧快照，要求新 asOf；补充增/删关注 code 的 AC-08/09/10。② 对账解释事件过滤 `canonical.is_replay=0`、`alert_eval_skip.is_replay=0`，纯 replay 给独立 `REPLAY_ONLY_EVENT`，不冒充 LIVE 触发；AC-12 补 replay 夹具。③ `subject_id` 一律裸值（fillId/accountId/voucherNo/`(NULL)`/`GLOBAL`），`subject_type` 独立列，DDL/规则/API/AC 明确断言。非阻断：CASH fallback 风险、API `scopeCapturedAt`、质量展示语义固定、scope 变化 AC。

---

## 0. 摘要与关键决定

**B3-lite 不是再造一个平台，而是把 B0/B1/B2 的底座收成可重复执行的日终批处理：全量审计、关注域行情质量与日终快照、已流化规则与全量审计的流批对账。** 不接新数据源、不做全市场因子/回测批、不新建告警生命周期、不新增常驻容器。

本阶段交付一条可验证的日终链路：

1. **全量审计 `AUDIT_FULL`**：Spark 对 8 条旧审计规则做当前业务表全量复核。3 条已由 B1 实时化的规则（`BIG_AMOUNT` / `FILL_WITHOUT_VOUCHER` / `NEGATIVE_CASH`）只产对账证据，不重复开卡；其余 5 条（`VOUCHER_WITHOUT_FILL` / `CROSS_PERIOD` / `DUPLICATE_VOUCHER` / `COST_MISMATCH` / `CASH_MISMATCH`）产当日全量异常明细。`CASH_MISMATCH` 按账户辅助维度修正为 `2.0`，旧 `audit_finding` 不改写。
2. **行情质量与日终快照 `MARKET_QUALITY_SNAPSHOT`**：只在 B2 已有的关注域快照（`WATCH_UNIVERSE`，POC）上按 `as_of` 切片、每 code 取可见最后一条报价，写质量结果与不可变 `MARKET_QUOTE_DAILY` 快照/明细/血缘。**不是全市场行情、不是官方收盘价、不是新的数据源回补**。
3. **流批对账 `RECONCILE_STREAM_BATCH`**：对 B1 与旧全量审计重叠的 3 条规则，按「最新一次成功全量审计的命中集（T 日口径按对象，现金规则按当前态）」对比 B1 LIVE 实时告警；每条差异带分类原因、是否可解释及证据，不修改任何告警/业务事实。
4. **运行底座**：复用 `quant_pipeline_run` / `quant_pipeline_run_attempt` 作为三个阶段账本；新增 4 张独立表和 5 个只读 API；`scripts/b3-ops.sh` 提供手工/宿主/A3 调用入口；按日 `GET_LOCK` 并发锁与孤儿 attempt 收口；healthcheck 追加只读检查。

**关键决定（供评审）：**

| # | 决定 | 说明 |
|---|---|---|
| D1 | **范围只做 B3-lite 三阶段** | 不做全市场因子/回测/实验评估（3-07/3-08）、不做自动日跑/自动确认/评估/全链复现（3-10）、不定义决策（3-06）、不新增前端页面；`daily` 只串 B3 三阶段，不重做 B0 的 `STREAM_DAILY_CLOSE`。 |
| D2 | **全量审计 8 条、分流 5+3、不新开告警** | 5 条 `DAILY_ANOMALY` 只写新表只读展示；3 条 `RECONCILE_ONLY` 仅作为日终复核/对账证据。所有发现按 attempt 追加，无处置状态机，不写旧 `audit_finding`、不写 `realtime_alert`。 |
| D3 | **`CASH_MISMATCH@2.0` 按账户修正** | 用 `journal_entry_line_aux(TRADE_ACCOUNT)` 归集每户 1002 余额；无辅助维度的历史行仅按现有账簿口径归属 `SIM-001`。旧的「全局 1002 对每个账户」谓词只保留为历史，不以 1:1 名义重犯已知缺陷。`COST_MISMATCH` 保持旧全局谓词，证据里附按账户拆解。 |
| D4 | **两种时间语义必须分清** | 全量审计/流批对账读的是**当前可变的业务表**，只记 `observedAt`（执行时观测），不冒充历史 as-of、不做历史时间旅行；行情快照读 `market_quote_snapshot` 的 `visible_at <= as_of` 切片。API 同时返回 `tradeDate` 与各自的时间字段。 |
| D5 | **复用账本/快照/质量/血缘，少建表** | 复用 `quant_pipeline_run*`、`data_snapshot`、`data_quality_result`、`data_lineage`；新增 `daily_audit_finding`、`market_daily_snapshot_item`、`stream_batch_reconcile_summary`、`stream_batch_reconcile_diff` 四表。`data_quality_result` 沿用 B0「按逻辑 run upsert」口径，逐 attempt 明细进 `metrics_json`；发现/差异/快照明细不可变。 |
| D6 | **只有 CLI 触发，无内建调度/HTTP 写** | 新脚本 `scripts/b3-ops.sh` 以 `--trade-date` 显式触发；无 `@Scheduled`、无常驻 Spark、无 HTTP 写接口；`triggered_by` 落账本。A3 以后按同样的 stage/CLI/账本契约接入。 |
| D7 | **同 T 的 B3 作业互斥 + 新 attempt 幂等** | 每个 B3 Spark 作业用独立 JDBC 连接持有 MySQL `GET_LOCK` 命名锁；拿不到锁退出 3 且不建 attempt；持锁后才把同 T 残留 RUNNING attempt 置 `FAILED(ORPHANED_ATTEMPT)`。每次重跑 = 新 attempt；旧 attempt/已发布快照不可改；同 `(type,T,asOf)` 的 PUBLISHED 快照仅在 checksum 相同且 `sourceRefs.scopeCodes`/`missingCodes`/`selectionRule`/版本一致时复用；同 asOf 关注域变化 → `SNAPSHOT_SCOPE_CHANGED`、必须新 asOf；既有 FAILED 不复用。 |
| D8 | **对账只比 3 条重叠规则，差异必须有原因** | `BIG_AMOUNT` / `FILL_WITHOUT_VOUCHER` 比 `trade_date=T` 的对象集，`NEGATIVE_CASH` 比当前账户集；流侧以 B1 LIVE occurrence 的 `visible_at <= audit.observedAt` 截断，用 canonical 的 `trade_date` 归属（不用 `occurred_at` 猜）；解释用事件只取 `canonical.is_replay=0`、skip 只取 `alert_eval_skip.is_replay=0`，纯 replay 给独立 `REPLAY_ONLY_EVENT`，不冒充 LIVE 触发；`subject_id` 为裸值才能让两侧相交；`PASS` 不是唯一成功，`CONSISTENT`/`EXPLAINED`/`NEEDS_REVIEW` 均可落账；`--strict` 遇未解释差异非 0。 |
| D9 | **行情快照只承诺「关注域最后可见快照」** | `MARKET_QUOTE_DAILY` 的 `coverageScope=WATCH_UNIVERSE`、`notFullMarket=true`、`isPoc` 原样保留；不宣称全市场、不宣称收盘价/可结算、不以 0 填缺失。当前未实现全市场采集，全市场/数据集版本留 3-07/3-08。 |
| D10 | **旧审计调度开关只影响旧调度** | B3 全量审计读固定 8 条目录，不读 `audit_rule.enabled`；实施后先在影子期并行，用户/Lead 验收后再把 5 条 B3 自有的旧规则在 `audit_rule` 置 `enabled=0`（可回滚），3 条 B1 接管的仍按 B1 §8.5 cutover。B3 不自动改开关。 |
| D11 | **只读 API、无新权限、无新容器** | 新端点归 `/quant/bigdata/b3/**`，统一 `QUANT_VIEW`；不新增 RBAC 权限、不新增 HTTP 写、不新增服务/卷（仍 17 容器）；只读视图供 FE-6 后续消费，本轮不改 `frontend/`。 |
| D12 | **不制造历史、不假装成功** | 只写 B3 新表与共享账本的允许字段；不更新业务/旧告警/旧审计/旧事件/既有快照；所有失败有非 0 退出和账本终态；`NEEDS_REVIEW` 不隐藏、不自动修数。 |

**评审优先核对：** §4 的规则分流（尤其 `CASH_MISMATCH@2.0`）、§4.3 的流批对账口径、§5 的 `GET_LOCK`/重试语义、§6 的 4 张新表、§10 的 16 条 AC、§13.3 的开放项。

---

## 一、背景、目标与非目标

### 1.1 背景

B0 已有一次性 Spark 日终骨架（`DAILY_STREAM_CLOSE`：`STREAM_EVENT_DAILY` 快照/质量/血缘 + `quant_pipeline_run*`）。B1 已把 12 条 MUST 规则流化到 `realtime_alert`/`alert_occurrence`，但只覆盖「事件发生→告警」；8 条旧批审计规则仍由 entry 的 5 分钟调度写旧的、按 `(rule_code, entity_id)` upsert 的 `audit_finding`；B2 已有 `market_quote_snapshot`（只限于关注域、POC）与行情来源健康，但没有日终质量/快照。阶段计划把 B3 缩小为日终底座（W6–W8），全市场因子/回测批移 PHASE3-08。

### 1.2 目标（可验证）

| 目标 | 可验证结果 |
|---|---|
| G1 全量审计可重复 | 8 条旧规则按 `AUDIT_FULL` 跑完并落 5+3 分流；每次执行有账本、质量/数量摘要；重跑不重复同一 attempt 的 finding、不改旧 attempt/旧表；`CASH_MISMATCH` 按账户口径正确。 |
| G2 行情质量与日终快照基础 | `MARKET_QUOTE_DAILY` 在关注域上按 `as_of` 切片；7 条质量规则 PASS/WARN/FAIL 可解释；快照不可变、checksum 可复算、明细可查、血缘可追；不冒充全市场/收盘价。 |
| G3 流批对账可解释 | 3 条重叠规则的 batch/stream 集合、交集、差集、逐条原因与证据可见；`CONSISTENT`/`EXPLAINED`/`NEEDS_REVIEW` 可区分；`--strict` 可验收；不会修改 B1 告警。 |
| G4 触发/失败/重试可运营 | 命令行显式 `--trade-date` 触发；同 T 并发锁；成功/失败/跳跃（非交易日/无关注）可见；重试是新 attempt；崩溃残留 RUNNING 会在同 T 下一次持锁启动时收口为 `ORPHANED_ATTEMPT`。 |
| G5 只读视图与约束 | 新 API 返回三阶段账本摘要、审计发现、快照明细、对账摘要/差异；`QUANT_VIEW` 权限、空态、真实分页、无 HTTP 写；B0/B1/B2 行为和表不受破坏。 |
| G6 证据充分 | AC-01~16 全部有命令、断言与前后不变性证据；`doc-lint`/`ci-local`/healthcheck/17 容器回归通过；未验/风险明确。 |

### 1.3 非目标（明确不做）

- **不做**全市场因子/回测/因子目录/实验评估（3-07/3-08/3-09）、不做全市场行情采集或「全市场快照」；`MARKET_QUOTE_DAILY` 只覆盖 B2 已采的关注域。
- **不做**自动日跑编排、调度器、自动确认、自动重试循环、自动复核/评估/锚定（3-10）——B3 只给 CLI/账本/读接口，`daily` 是手工便利入口，不是调度系统。
- **不做**人工决策、decision→order→fill 绑定、Decision 360（3-06）、不做决策建议；发现/差异不是决策。
- **不重定义 B1 规则/阈值/窗口/生命周期**：不改 `alert_rule` 种子、不写 `realtime_alert`/`alert_occurrence`/`alert_disposition`；不改 B2 的 6 条行情规则/公告复核；不做 B2 告警的日终复评。
- **不补写**旧 `audit_finding` / `audit_run` / `risk_alert` / `journal_*` / `trade_*` / `stream_event_record` / `market_quote_snapshot` / `announcement_*`；不做旧调度迁移、不改历史数据/凭证/链。
- **不新增/不修改** Kafka topic、Flink 作业、常驻 Spark Master/Worker、MySQL 对象/外键/触发器、新容器/卷；不改 `frontend/`。
- 不做账户级数据隔离（沿用 B1 `ALERT_VIEW` 全量可见现实；B3 读接口用 `QUANT_VIEW` 也是全量）。不做外发通知/值班/自动升级。

### 1.4 设计原则

1. **先边界后能力**：只写 `quant_pipeline_run*`、`data_snapshot`、`data_quality_result`、`data_lineage` 与 4 张新表；业务事实永远只读。
2. **证据优先于告警**：全量审计发现/对账差异都是可追溯的只读证据；不造新告警去抢 B1 已经定义的生命周期。
3. **诚实时间**：当前态表没有 as-of；不制造「历史可复算」假象。快照只对有 `visible_at` 的数据做 as-of。
4. **幂等 > exactly-once 口号**：每次重跑新 attempt，唯一键吸收重复；发布快照不覆盖；失败可见、状态可收口。
5. **最小新增**：能复用 B0/B1/B2 就不新建；四张新表每个都有不可替代的用途；无锁表（MySQL 命名锁）。
6. **开关可回滚**：旧调度开关只控制旧调度，cutover 是否执行由用户/Lead 决定；新发现不改旧结果，回滚无需删数据。

---

## 二、现状盘点与缺口（只读，2026-12-27）

### 2.1 可复用的 B0/B1/B2 资产

| 资产 | 现状（摘要） | B3 用法 |
|---|---|---|
| B0 `stream_event_record` / `stream_dlq_event` | canonical/坏事件，`visible_at`、`trade_date`、`raw_payload_hash` 可追溯 | 对账时用 canonical 的 `trade_date` 归属 `ORDER_FILLED`；不写 |
| B0 `quant_pipeline_run` / `quant_pipeline_run_attempt` | 逻辑唯一 `(pipeline_definition_id, trade_date, stage)`；attempt 唯一 `(run_id, attempt)`；状态 PENDING/RUNNING/SUCCESS/FAILED/CANCELLED/SKIPPED | B3 三阶段共用；流程与重试/跳过/失败落账 |
| B0 `data_snapshot` | 不可变清单（type/date/as_of/row_count/checksum/quality_status/status/run_id）；UNIQUE(type,date,as_of)；仅 PUBLISHED 可消费 | 新增 `MARKET_QUOTE_DAILY`；沿用复用/FAILED 不复用规则 |
| B0 `data_quality_result` | `scope=BATCH`，UNIQUE `(dataset,target_date,rule_code,run_id)`；同一逻辑 run 重试 upsert | 用 dataset `MARKET_QUOTE_DAILY`；attempt 明细进 `metrics_json` |
| B0 `data_lineage` | 边 `(target,source,relation,job_code,run_id)` | 写快照↔run、快照↔行情、质量↔快照的边 |
| B1 `realtime_alert` / `alert_occurrence` / `alert_rule` / `alert_eval_skip` / `stream_job_run` | 12 条 MUST 规则启用；occurrence 唯一键；`has_live_occurrence`、`visible_at`、`is_replay`、canonical `event_id`；`alert_rule` 有 family/version | 对账的流侧唯一来源；只读；不改 B1 语义/告警 |
| B2 `market_quote_snapshot` | PK `event_id`、只插不改；`code/trade_date/price/.../quote_time/fetched_at/source/is_poc/stale/visible_at/is_replay`；当前仅关注域 | `MARKET_QUOTE_DAILY` 的输入；只读 |
| B2 `market_data_source_state` | `source_key/scope_key`，`degraded/last_*`（当前态，无 as-of） | 质量规则 `MARKET_SOURCE_DEGRADED` 只当当前观测；不改 |
| B2 watch/positions/calendar | 有效关注 = `trade_position(qty_total>0)` ∪ `market_watch_item(enabled=1)`；`market_calendar` 仅存开市日（覆盖到 2026-12-31） | 取当前关注域集合；交易日历守卫；只读 |
| B0 `scripts/bigdata-ops.sh`、B1 `realtime-ops.sh`、B2 `market-ops.sh` | 均只做手工/宿主触发、写账本带 triggered_by，脚本风格一致 | 新写 `b3-ops.sh`，不改旧脚本 |
| B0 `DailyStreamCloseJob` | Spark one-shot `local[2]`，JDK17；已有 `STREAM_DAILY_CLOSE` | B3 新作业同运行形态、同 `spark-job` profile；不改 B0 作业 |

### 2.2 旧审计调度与近况证据

- `entry` 的旧 `AuditRuleService.runAll` 由 `@Scheduled`（默认每 5 分钟）执行，读取 `audit_rule.enabled=1` 后跑 8 条只读 SQL，再按 `(rule_code, entity_id)` upsert 旧 `audit_finding`（只更新 `last_seen/detail/severity`，不能按 run 留证）；`audit_run` 记旧调度跑批。
- 只读核查：旧 `audit_rule` 8 条仍 `enabled=1`；旧 `audit_finding` 有 6 条 OPEN，其中 4 条 `CASH_MISMATCH` 是旧 SQL 用全库 1002 余额去对 4 个账户造成的系统性误报；`CASH_MISMATCH` 按账户/辅助维度重算后为 0。`VOUCHER_WITHOUT_FILL` 1 条、`COST_MISMATCH` 1 条仍存在。这些数字仅作设计依据，**不是验收数据**。
- `journal_entry_line_aux` 有 `TRADE_ACCOUNT` 维度；`TradeBookingService` 给交易凭证的全部行写该维度；历史上没有维度的 1002/1101 行按现有 `TradeMapper.subjectBalanceByAccount` 口径默认归 `SIM-001`。当前 4 个账户按此口径 1002 全部相等。**非 SIM-001 的无辅助维度历史行会被 fallback 归到 SIM-001，可能造成 SIM-001 误报+真实账户漏报——列为风险/未验，不猜、不自动修旧账。**
- `audit_rule.enabled` 是旧调度器开关，不是 B3 目录；B3 全量审计必须固定包含 8 条（否则 B1 接管的 3 条会被漏掉），不能因旧调度关闭而缩水。

### 2.3 要闭合的缺口

1. 没有不可变、按 attempt 留证的日终全量审计；旧 `audit_finding` 只保留最新 `last_seen`，且 8 条仍只在旧调度每 5 分钟/手工跑。
2. `CASH_MISMATCH` 多账户口径已知错误；`COST_MISMATCH` 只有全局单主体；无按 rule/error 的账本级复核证据。
3. 没有关注域行情日终质量（覆盖/字段/过期/源降级）与 `data_snapshot` 级的 `MARKET_QUOTE_DAILY` 快照/明细/血缘；B2 仅实时引用 `market_quote_snapshot`。
4. B1 `realtime-ops.sh parity` 只读打印、单规则、可选日期；无持久 summary/diff、无统一版本校验/原因分类、无 daily 可追溯。
5. 没有 B3 的三阶段账本/锁/重试/孤儿收口/只读汇总 API/healthcheck；B0 的 Spark 手工入口只覆盖 `STREAM_DAILY_CLOSE`。

---

## 三、总体架构与写入边界

```text
  scripts/b3-ops.sh（手工/宿主/A3 调用，写账本带 triggered_by）
      │  audit-full                │  market-quality             │  reconcile
      ▼                            ▼                             ▼
  Spark DailyFullAuditJob     Spark DailyMarketQualityJob    Spark DailyReconcileJob
      │ 只读业务表                 │ 只读 B2 快照/来源状态             │ 只读审计 findings + B1 告警 + canonical
      ▼                            ▼                             ▼
  daily_audit_finding         data_quality_result             stream_batch_reconcile_summary
  + quant_pipeline_run*       data_snapshot(MARKET_QUOTE_DAILY) stream_batch_reconcile_diff
                              market_daily_snapshot_item      + quant_pipeline_run*
                              + data_lineage + ledger

  只读视图：GET /quant/bigdata/b3/** (QUANT_VIEW)；既有 /quant/bigdata/pipeline-runs|quality|snapshots 复用
  共享底座：B0 quant_pipeline_run* · data_snapshot · data_quality_result · data_lineage；B1/B2 表只读
```

| 组件 | 本阶段职责 | 不负责 |
|---|---|---|
| `hakira-ledger-spark` | 3 个 one-shot 作业（`local[2]`、JDK17、复用 `spark-job` profile）、规则计算、账本收口、命名锁、孤儿收口 | 不做调度器/常驻、不做全市场因子/回测、不改 B0 作业/旧审计 |
| `hakira-ledger-quant` | `/quant/bigdata/b3/**` 只读 API；读取新表+共享账本 | 不提供 HTTP 写/触发；不写业务表/告警 |
| `scripts/b3-ops.sh` + `b3_ops.py` | 手工/A3 入口，参数校验、调用 Spark、透传退出码、status/cutover-status | 不自动调度、不写业务、不改旧脚本 |
| `scripts/docker-healthcheck.py` | 只读检查新 API/最新 B3 账本状态/孤儿与锁 | 不重试、不修数、不写库 |
| `scripts/db-init.sh` + `file/phase43_*.sql` | 幂等建 4 张新表；登记 | 不改旧表/不写业务种子 |
| `frontend/` | 本轮不改；FE-6 后续可消费新 API | 不在 B3 内造新页面 |

**写边界（硬约束）：**

- 只写：`quant_pipeline_run`、`quant_pipeline_run_attempt`、`daily_audit_finding`、`data_quality_result`（`dataset=MARKET_QUOTE_DAILY`）、`data_snapshot`（`snapshot_type=MARKET_QUOTE_DAILY`）、`market_daily_snapshot_item`、`data_lineage`、`stream_batch_reconcile_summary`、`stream_batch_reconcile_diff`。
- 永远只读：`journal_entry(_line/_line_aux)`、`trade_fill`、`trade_account`、`trade_position`、`trade_voucher_link`、`trade_order`、`audit_rule`、`audit_finding`、`audit_run`、`stream_event_record`、`stream_dlq_event`、`stream_job_run`、`realtime_alert`、`alert_occurrence`、`alert_eval_skip`、`alert_rule`、`market_quote_snapshot`、`market_watch_item`、`market_data_source_state`、`market_calendar`、`market_instrument` 等。
- 禁止：`INSERT/UPDATE/DELETE` 任何业务事实或旧审计/旧告警/事件表；不改 `stream_job_run`；不改 B1/B2 规则；不写 Kafka；不调用任何业务写 HTTP API。
- 账本的 `quant_pipeline_run` 头行/attempt 状态与 `data_quality_result` 按 B0 既有语义更新（见 §6）；已发布 `data_snapshot`、已写 finding/diff、旧 attempt 的 `metrics_json` 不更新。

---

## 四、日终任务拆解

### 4.1 全量审计 `AUDIT_FULL`（8 条旧规则复核、5+3 分流）

**口径：** 对 T 日执行一次**当前业务表全量**只读复核，结果记 `observedAt`（执行时观测），不是历史 T 日时点数据；`trade_date=T` 只是本次日终运行的归属日。若今天仍有历史遗留问题，`AUDIT_FULL` 仍会命中（「当日异常」= 今天这次全量复核发现的问题，不要求首次出现）。

| 规则@版本 | 名称 | 级别 | 主体（subject_type / 裸 subject_id）与旧谓词摘要 | B3 分流 `deliveryClass` |
|---|---|---|---|---|
| `BIG_AMOUNT@1.0` | 大额成交 | MEDIUM | `TRADE_FILL` / `<fillId>`（裸值）；`trade_fill.amount >= 1000000` | `RECONCILE_ONLY`（B1 实时告警负责） |
| `FILL_WITHOUT_VOUCHER@1.0` | 成交无凭证 | HIGH | `TRADE_FILL` / `<fillId>`（裸值）；`trade_fill` 无 `trade_voucher_link` | `RECONCILE_ONLY`（B1 实时告警负责） |
| `NEGATIVE_CASH@1.0` | 账户现金为负 | CRITICAL | `TRADE_ACCOUNT` / `<accountId>`（裸值）；`trade_account.cash_total < 0` | `RECONCILE_ONLY`（B1 实时告警负责） |
| `VOUCHER_WITHOUT_FILL@1.0` | 凭证无成交 | HIGH | `TRADE_VOUCHER_LINK` / `<fillId>`（裸值）；link 无对应 `trade_fill` | `DAILY_ANOMALY` |
| `CROSS_PERIOD@1.0` | 成交与凭证跨期 | MEDIUM | `TRADE_FILL` / `<fillId>`（裸值）；`trade_fill.trade_date` 与关联 `journal_entry.entry_date` 的 `yyyyMM` 不同 | `DAILY_ANOMALY` |
| `DUPLICATE_VOUCHER@1.0` | 凭证号重复 | HIGH | `JOURNAL_ENTRY` / `<voucherNo>`（裸值）；`journal_entry` 按 `voucher_no` 分组 `COUNT(*) > 1` | `DAILY_ANOMALY` |
| `COST_MISMATCH@1.0` | 持仓成本与账簿不符 | HIGH | `GLOBAL` / `GLOBAL`（裸值）；全部 1101 行借贷净额 vs `SUM(trade_position.cost_amount)`，差 `> 0.005` | `DAILY_ANOMALY` |
| `CASH_MISMATCH@2.0` | 账户现金与账簿不符（账户口径修正） | HIGH | `TRADE_ACCOUNT` / `<accountId>`（裸值）；**每户** `trade_account.cash_total` vs 该户 1002 借贷净额，差 `> 0.005` | `DAILY_ANOMALY` |

- **为什么 5+3：** B1 已流化的 3 条（`BIG_AMOUNT` / `FILL_WITHOUT_VOUCHER` / `NEGATIVE_CASH`）不再造第二套告警/待办；B3 全量复核只提供 daily 证据并与 B1 对账。其余 5 条没有 B1 实时责任方，B3 产出只读的全量异常清单。8 条全部可在同一次 `AUDIT_FULL` 中查证，不因分流漏跑。
- **为什么不写旧 `audit_finding`：** 旧表是 `(rule_code, entity_id)` upsert 的最新态，无法按 attempt 留历史，且写它会改变 B1 统一视图/旧接口结果；B3 写独立的不可变 `daily_audit_finding`，旧表零改动。
- **不新建告警：** B3 finding 无 `OPEN/ACK/…` 生命周期、无处置接口；发现仍是只读证据。若用户后续要把某类纳入处置，另立设计/阶段（不由 B3 偷跑）。
- **`subject_id` 裸值约定（硬约束）：** `subject_type`（TRADE_FILL/TRADE_ACCOUNT/TRADE_VOUCHER_LINK/JOURNAL_ENTRY/GLOBAL）单独列，`subject_id` 只存旧 `entity_id`/B1 `subject_id` 的同一裸值（fillId/accountId/voucherNo/`(NULL)`/`GLOBAL`），**绝不**存 `TRADE_FILL:<fillId>` 之类前缀；否则流批主体集合无法相交。

**`CASH_MISMATCH@2.0`（唯一修正旧谓词的规则）：**

旧 SQL 对每个账户都拿「全库 1002 余额」比较，账户数 > 1 时必然失真（只读核查的 4 条旧告警即此）。`2.0` 的归属口径与现有交易账簿代码 `TradeMapper.subjectBalanceByAccount` 一致：

1. 取 `journal_entry_line` 中 `subject_code='1002'` 的行；用 `journal_entry_line_aux(dimension_code='TRADE_ACCOUNT')` 的 `value_code` 归到账户；
2. 没有 `TRADE_ACCOUNT` 辅助维度的历史行，按现有账簿口径（`COALESCE(aux.value_code,'SIM-001')`）**一律**归属 `SIM-001`；若其中实际有属于非 SIM-001 账户但未标 `TRADE_ACCOUNT` 的历史行，会同时造成 SIM-001 误报和真实账户漏报（见 §13.1 风险，不猜不自动修复）；
3. 与 `trade_account.cash_total` 比较，`ABS(diff) > 0.005` 才命中；`subject_type=TRADE_ACCOUNT`、`subject_id=<account_id>`（裸值），证据含 `cashTotal` / `ledger1002` / `diff` / 归属口径版本；
4. 不按凭证状态过滤（与现有账簿报表/旧规则的 `journal_entry_line` 全量合计口径一致；冲销通过反向凭证抵销，故原 REVERSED + 反向 POSTED 行都计入）。这是继承的旧口径，不在 B3 修改报表定义。

该修正以新版本号 `2.0` 标记，**不把 1:1 当作不变式**；旧 `audit_finding` 中的 `CASH_MISMATCH` 历史行继续只读存在，B3 不更新/不删除。`COST_MISMATCH` 保持旧全局谓词；为便于定位，证据中附各账户 1101 vs 成本拆解（仅解释，不改主体/命中条件）。

**分流/开关矩阵：**

| 规则 | 旧调度责任 | B3 输出 | B3 是否读 `audit_rule.enabled` | 建议 cutover（验收后，人工） |
|---|---|---|---|---|
| `BIG_AMOUNT` / `FILL_WITHOUT_VOUCHER` / `NEGATIVE_CASH` | B1 已实时化；旧调度按 B1 §8.5 关闭 | `RECONCILE_ONLY` | **否**，始终参与 full audit 与对账 | B3 不改旧开关；仍由 B1 cutover 处理 |
| `VOUCHER_WITHOUT_FILL` / `CROSS_PERIOD` / `DUPLICATE_VOUCHER` / `COST_MISMATCH` / `CASH_MISMATCH` | 旧 5 分钟调度仍可写旧 `audit_finding` | `DAILY_ANOMALY` | **否**，8 条目录固定 | 影子期验收后把这 5 条旧 `audit_rule.enabled=0`；回滚改回 1；旧行保留 |

- `audit.rule.enabled` / `interval-ms` 是旧 entry 调度的全局配置，B3 不读取、不更改；B3 无调度器。是否整体停旧调度器另议，不在本轮（见 §13）。
- `audit_rule.enabled` 关掉 5 条不会关掉 B3 的 8 条目录；反过来，旧调度开着也不会让 B3 改走旧表。
- B3 `AUDIT_FULL` 每次新 attempt 写一组新 `daily_audit_finding`（`attempt_id` 唯一），旧 attempt 的 findings/指标不可变；同一 attempt 重试不会发生（重试是新 attempt）。

### 4.2 行情质量与日终快照 `MARKET_QUALITY_SNAPSHOT`

**范围（必须先说清）：** 输入仅是 B2 已落到 `market_quote_snapshot` 的**关注域公开 POC 行情**；`WATCH_UNIVERSE = trade_position(qty_total>0) ∪ market_watch_item(enabled=1)`（执行时读取，记 `scopeCapturedAt`），不是全市场。输出叫 `MARKET_QUOTE_DAILY`，永远保留 `coverageScope=WATCH_UNIVERSE`、`notFullMarket=true`、`isPoc`；它不是交易所收盘价、不能当结算/估值基准，下游若引用必须显示 POC 与覆盖范围。

**交易日历与空范围：** 使用 B2 的覆盖感知语义：T 有行且 `is_open=0` → `SKIPPED NON_TRADING_DAY`；无行且 T 在日历覆盖范围内（T ≤ `MAX(trade_date)`）→ 非交易日 → `SKIPPED NON_TRADING_DAY`；T > 日历最大开市日 → `FAILED CALENDAR_NOT_COVERED`；T > 今天（Asia/Shanghai）→ `FAILED TRADE_DATE_IN_FUTURE`。当前日历只存开市日，故「覆盖内缺行」不是数据缺口；这与 B0 的 `CALENDAR_MISSING` 判定不同，本阶段不修改 B0，只在 B3 使用此守卫并在契约里写明。关注域为空 → `SKIPPED WATCH_SCOPE_EMPTY`（不伪造空快照）。非交易日/空范围仍建 attempt 并落账本。

**输入切片：** `market_quote_snapshot` 中 `trade_date=T` 且 `visible_at <= as_of` 的行（`as_of` 显式或触发时冻结；`as_of` 必须在 `[T 00:00, 本次执行 now+60s]` 内，否则 `MARKET_AS_OF_VALID` FAIL）。每 code 选 `quote_time DESC, visible_at DESC, event_id DESC` 第一条作为「截至 as_of 最后可见快照」——不筛掉 stale，保留 `staleAtFetch`/`staleReason`；不用未来行，不造 0 价。

**质量规则（7 条，写 `data_quality_result`，dataset=`MARKET_QUOTE_DAILY`）：**

| rule_code | 级别 | 检查/FAIL-WARN 条件 |
|---|---|---|
| `MARKET_AS_OF_VALID` | HIGH | `as_of ∈ [T 00:00, now+60s]`；越界 FAIL |
| `MARKET_HAS_QUOTES` | HIGH | 关注域非空时关注域内 T 切片行数 > 0；为 0 FAIL |
| `MARKET_SCOPE_COVERAGE` | MEDIUM | 期望 = 关注域 code 数；`missingCodes` = 应覆盖但无 T 切片/最终快照的 code；>0 WARN，detail 记缺失样例/数量 |
| `MARKET_FIELD_VALID` | HIGH | 逐行：`code/quote_time/fetched_at` 非空；`trade_date = DATE(quote_time)`；`quote_time ≤ fetched_at+60s`；非负价格/量额、非空 price > 0；`high≥low`，price 在 `[low,high]`（±0.0001）、`limitUp≥limitDown` 时成立；`price/high/low/limit` 为 null 允许，不判 invalid |
| `MARKET_STALE_PRESENT` | MEDIUM | 入选快照中 `stale=1` 的行数；>0 WARN（仍可 PUBLISHED/WARN） |
| `MARKET_SOURCE_DEGRADED` | MEDIUM | 当前 `EASTMONEY_PUSH2_QUOTE/WATCH` 来源状态缺失或 `degraded=1` → WARN（当前态，无 as-of；在 detail 说明） |
| `MARKET_SNAPSHOT_REPRODUCIBLE` | HIGH | 同 `(MARKET_QUOTE_DAILY,T,as_of)` 已有 PUBLISHED 快照、scope 元数据一致且 v2 checksum 不同 → FAIL；不改旧快照。scope 元数据不符另走 `SNAPSHOT_SCOPE_CHANGED` 门（不是本规则） |

- 每条质量结果写 `severity/status/checked_count/failed_count/detail/as_of/run_id`；整体 `overall`：任一 FAIL→FAIL，否则任一 WARN→WARN，否则 PASS。FAIL → attempt `FAILED(QUALITY_GATE_FAILED)`，新建快照 `status=FAILED`（仅证据、不可消费）；PASS/WARN → `SUCCESS`、快照 `PUBLISHED`。
- 质量结果按 B0 语义以逻辑 run upsert；**逐 attempt 的每条规则结果同时完整记入 attempt `metrics_json`（不可变）**，所以旧 attempt 的质量摘要不丢。`/quant/bigdata/quality?dataset=MARKET_QUOTE_DAILY&targetDate=T` 展示逻辑 run 最新值，`/pipeline-runs/{runId}` 查 attempts。

**日终快照（`data_snapshot` + `market_daily_snapshot_item`）：**

- `snapshot_type='MARKET_QUOTE_DAILY'`、`target_date=T`、`as_of`、`row_count`=入选 code 数、`checksum` 见下；`quality_status`=overall、`status`=PUBLISHED/FAILED、`run_id`=MARKET_QUALITY_SNAPSHOT 逻辑 run_id。
- 快照明细：每个入选 code 一行，仅存 `snapshot_id + code + event_id`（可回原 `market_quote_snapshot` 行）；PK `(snapshot_id, code)`。缺失 code 不进 item，在 `source_refs_json.missingCodes` 与质量 detail 中可见。
- `source_refs_json` 至少固定：`dataset=MARKET_QUOTE_DAILY`、`table=market_quote_snapshot`、`tradeDate=T`、`visibleAtLte=asOf`、`checksumVersion=MARKET_QUOTE_DAILY_CHECKSUM_V2`、`qualityRulesVersion=MARKET_QUOTE_DAILY_QUALITY_V1`、`coverageScope=WATCH_UNIVERSE`、`notFullMarket=true`、`scopeCapturedAt`、`scopeCodes[]`、`missingCodes[]`、`selectionRule`、`isPoc=true`、`snapshotKind=LAST_OBSERVED_QUOTE`。
- **checksum（v2，详见 §5.4）与复用门槛：** SHA-256 hex(UTF-8(canonical JSON))；规范固定含 `checksumVersion=MARKET_QUOTE_DAILY_CHECKSUM_V2`、`tradeDate`、`asOf`、`coverageScope`、`notFullMarket`、`isPoc`、`snapshotKind`、`selectionRule`、`qualityRulesVersion=MARKET_QUOTE_DAILY_QUALITY_V1`、`scopeCodes`（升序）、`missingCodes`（升序）、`selected`（按 code 升序的 `{code,eventId}`）；不包含 `scopeCapturedAt`。**复用前除 checksum 相同外，还必须逐项比较 `sourceRefs.scopeCodes`/`missingCodes`/`selectionRule`/`checksumVersion`/`qualityRulesVersion` 与本次一致。** 同 asOf 任一项不符 → `FAILED SNAPSHOT_SCOPE_CHANGED`（不写新快照、不篡改旧快照，必须新 as_of）；scope 相同但 checksum 不同 → `MARKET_SNAPSHOT_REPRODUCIBLE` FAIL；已有 FAILED → `SNAPSHOT_ASOF_FAILED`；全部相同才复用 snapshot_id/items。
- **质量展示语义（v1.1 固定）：** `data_quality_result`（dataset=`MARKET_QUOTE_DAILY`）与既有 `/quality` 是逻辑 run **最新 attempt** 的 upsert 7 行；逐 attempt 规则明细在不可变 `metrics_json.rules[]`。`data_snapshot.quality_status` 是快照创建时的不可变属性，复用旧快照不随新 attempt 更新。`/b3/overview.marketDaily.qualityStatus` = 最新 attempt `metrics.qualityOverall`（其 `status` = 输出快照 manifest 状态）；`/b3/market-daily/{id}`、`/snapshots/{id}` 返回 manifest 的 `qualityStatus`。不得用一个字段混读两套值。
- **血缘（`data_lineage`）：** `(SNAPSHOT,snapshotId) DERIVED_FROM (RUN,runId)`、`(SNAPSHOT,snapshotId) AGGREGATES (MARKET_QUOTE_SNAPSHOT, "MARKET_QUOTE_DAILY:<T>:<asOf>")`、`(QUALITY,"MARKET_QUOTE_DAILY:<T>") CHECKS (SNAPSHOT,snapshotId)`。其他阶段用 `attempt_id + evidence_json` 留引用，不铺关系图。
- 只读快照详情除 B0 `/quant/bigdata/snapshots/{id}` 外，新 API 返回 `items[]`（code、eventId、quoteTime、fetchedAt、source、isPoc、stale、price/prevClose/changePct/volume/amount/high/low/limitUp/limitDown/halted、visibleAt）。

### 4.3 流批对账 `RECONCILE_STREAM_BATCH`

**只比三条重叠规则：** `BIG_AMOUNT@1.0`、`FILL_WITHOUT_VOUCHER@1.0`、`NEGATIVE_CASH@1.0`。它们是 B1 与旧批审计**谓词/主体一一对应**的规则；B1 的其余窗口/链路/审计流规则、B2 的 MARKET_QUOTE 规则不在 B3 对账范围（不重定义 B1 规则，也不为 B2 造批复评）。

**输入与同一观测截止：**

- batch 侧：T 的最新 `AUDIT_FULL` attempt 必须 `status=SUCCESS`；若缺失 → `FAILED AUDIT_PREREQUISITE_MISSING`，若最新 attempt 非 SUCCESS → `FAILED AUDIT_PREREQUISITE_NOT_SUCCESS`（不允许拿旧成功 attempt 掩盖最新失败）。
- stream 侧：B1 `realtime_alert` + `alert_occurrence`（只读）。对 `BIG_AMOUNT` / `FILL_WITHOUT_VOUCHER`，按 `alert_occurrence.event_id → stream_event_record.event_id` 取 `stream_event_record.trade_date=T` 的 **LIVE occurrence**（`is_replay=0`）；对 `NEGATIVE_CASH`，取存在 LIVE occurrence 的告警，不按日期过滤。**LIVE occurrence 的 `visible_at ≤ audit.observedAt`**（同一观测截止），不使用 `DATE(occurred_at)` 猜交易日，不用 `alert.has_live_occurrence` 代替 occurrence 查询。
- stream 规则版本必须与 B3 支持版本一致（每条规则 `alert_rule.enabled=1` 恰为 1 条且 `rule_version=1.0`）；否则 `FAILED RULE_VERSION_MISMATCH`，不改 B1 规则、不硬比。
- batch 命中集来自 audit findings：`BIG_AMOUNT`/`FILL_WITHOUT_VOUCHER` 只取 `entity_date=T`，`NEGATIVE_CASH` 取该 attempt 全部（当前账户态）。不重新定义/重算 B1 的阈值；`CASH_MISMATCH` 不参与对账。

**输出：** 每规则 `stream_batch_reconcile_summary` 一行（batch/stream/交集/两侧差/explained/unexplained/`CONSISTENT|EXPLAINED|NEEDS_REVIEW`），每条差异 `stream_batch_reconcile_diff` 一行（`diff_type=BATCH_ONLY|STREAM_ONLY`、`reason_code`、`explained`、`explanation`、`evidence_json`）。`CONSISTENT`=无差异；`EXPLAINED`=有差异且全有确定性原因；`NEEDS_REVIEW`=存在 `explained=0` 的 `UNEXPLAINED`。整体取三规则汇总，写 attempt `metrics_json`。

**可解释原因（完整条件/优先级见详细设计 §6.3）：** B1 LIVE 未启动、事件在当前观测截止前不可见、B1 首启前的历史事件、宽限期未到、`alert_eval_skip`（仅 live skip）已记录跳过、B1 只按 ORDER_FILLED 事件触发而账户没有事件、当前业务态已变、对象不存在（如合成 TEST 事件/缺 fixture）、**只有 replay canonical 而无 live 事件**（`REPLAY_ONLY_EVENT`，不算 LIVE 触发）。解释用 `orderEvents`/`skipped` 必须过滤 `is_replay=0`（canonical 与 skip）。每个差异都必须有 reason_code；`explained=1` 仅当有持久化证据支持该归类；否则 `UNEXPLAINED`/`explained=0`。

**成功与退出：** 对账作业算完（哪怕 `NEEDS_REVIEW`）attempt 仍 `SUCCESS`，因为账已如实记录；`--strict` 时 `unexplainedCount>0` 退出 1（脚本验收用），不影响 ledger。B3 不对任何告警/账户做自动修改或自动关闭。

### 4.4 Stage / 账本身份映射

| stage | 主类（建议） | 业务输出 | 依赖/前置 | `attempt.data_cutoff` 语义 |
|---|---|---|---|---|
| `AUDIT_FULL` | `com.hakira.ledger.spark.job.DailyFullAuditJob` | `daily_audit_finding` + metrics | 日历/范围守卫 | `observedAt`（当前态观测） |
| `MARKET_QUALITY_SNAPSHOT` | `com.hakira.ledger.spark.job.DailyMarketQualityJob` | `data_quality_result` + `data_snapshot` + items + lineage | 日历；关注域全集 | `asOf`（可见时间切片，唯一真 as-of） |
| `RECONCILE_STREAM_BATCH` | `com.hakira.ledger.spark.job.DailyReconcileJob` | summary + diff + metrics | 最新 AUDIT_FULL=SUCCESS；规则版本校验 | 输入 `AUDIT_FULL` 的 `observedAt`（对账观测截止） |

`pipeline_definition_id=P3_B3_DAILY_LITE`；`run_id=QPR-<yyyyMMdd>-<stage>`；`attempt_id=QPA-<yyyyMMdd>-<stage>-<4 位 attempt>`；`run_key=P3_B3_DAILY_LITE|<T>|<stage>`。规则/逻辑语义变更必须升 `pipeline_definition_id`（如 `P3_B3_DAILY_LITE_V2`）或另立新阶段，不复用旧名混历史。`run_mode` v1.1 仅允许 `NORMAL`（审计/对账为当前态，不支持 `BACKFILL`；市场快照也先只做正常日终触发，历史 as-of 需另评）。

---

## 五、触发、调度、幂等、重试与并发锁

### 5.1 触发入口（无内建调度器）

```bash
bash scripts/b3-ops.sh audit-full    --trade-date 2026-12-25 [--triggered-by ops]
bash scripts/b3-ops.sh market-quality --trade-date 2026-12-25 [--as-of 2026-12-25T18:00:00+08:00] [--triggered-by ops]
bash scripts/b3-ops.sh reconcile      --trade-date 2026-12-25 [--strict] [--triggered-by ops]
bash scripts/b3-ops.sh daily          --trade-date 2026-12-25 [--as-of ...] [--triggered-by ops]
bash scripts/b3-ops.sh status         [--trade-date 2026-12-25]
bash scripts/b3-ops.sh cutover-status
```

- B3 不做数据就绪探测/等待：调用方须确认 T 日业务数据与行情采集已完成（不能把 17:35 时钟当作数据就绪）；`daily` 不轮询、不等待，宿主 cron 仅是临时调用方式，正式编排归 A3。
- `--trade-date T` 必填（`yyyy-MM-dd`，Asia/Shanghai）。`daily` 固定顺序：`AUDIT_FULL → MARKET_QUALITY_SNAPSHOT → RECONCILE_STREAM_BATCH`，任一步非 0 即停并原样退出；只串 B3 三阶段，**不调用** B0 `STREAM_DAILY_CLOSE`、不做全链总编排——A3 日跑需先调既有 `bigdata-ops.sh daily-close`，再调 B3 stages 或 `daily`。
- `market-quality` 的 `--as-of` 缺省 = 本次触发冻结时刻（Asia/Shanghai，精确到毫秒）；为了重复验证可复现，重跑同一快照请显式传同一 `--as-of`。`daily` 在启动时冻结一次 `as_of` 并传给行情阶段；审计/对账各自用真实 `observedAt`，不能被 `--as-of` 改成历史。
- 所有命令默认无内置 cron / `@Scheduled`；可由有主机 Docker 权限的运维手工执行，或由宿主 cron/A3 按交易日后调用。触发不经过 HTTP，B3 不提供 HTTP 写/启动/重试接口。`triggered_by` 写入 `quant_pipeline_run.triggered_by` 与 attempt（默认 `$USER`；`--triggered-by` 可覆盖）；不写密码。
- `scripts/b3-ops.sh` 复用 `docker compose --profile jobs run --rm spark-job ... spark-submit --master local[2] ...`，不启动常驻 Spark；不新增容器、卷或 Compose 服务。改 Spark jar 后需 `docker compose --profile jobs build spark-job`（运维 runbook 写明）。
- 失败/跳过退出码统一：`0`=SUCCESS 或 SKIPPED（含 `--strict` 无未解释差异）；`1`=FAILED / 参数外业务错误 / `--strict` 存在未解释差异；`2`=参数错误（含 T 格式、`as-of` 格式非法、拒绝的 `--run-mode`）；`3`=`LOCK_BUSY`（未创建新 attempt，须等当前作业结束或收口）。

### 5.2 幂等与重试（attempt 是唯一不可变历史单位）

| 场景 | 语义 | 结果 |
|---|---|---|
| 首次/正常执行 | 取/建逻辑 run，`attempt=当前+1` | 新 attempt 与结果；逻辑 run 头指向最新 attempt |
| 全量审计重复调用（T 同） | 新 attempt；发现按 `(attempt_id,rule,subject)` 唯一 | 旧 attempt/findings 完全不改；最新结果若数据未变则一致 |
| 行情快照同 `(T,as_of)` 复用 | 已有 PUBLISHED + checksum 同 + `sourceRefs.scopeCodes`/`missingCodes`/`selectionRule`/版本全同 → 复用 snapshot_id/items | 新 attempt 指向旧 snapshot_id，`snapshotReused=true`；不改旧快照/items；不新增 `data_snapshot` |
| 同 `(T,as_of)` 关注域增/删 code（selected 仍相同） | `sourceRefs.scopeCodes`/`missingCodes`/版本与本次不一致 | 本次 FAILED `SNAPSHOT_SCOPE_CHANGED`；不写新快照、不改旧快照；必须新 `as_of` 重建 |
| 行情快照同 `(T,as_of)` checksum 不同 | `MARKET_SNAPSHOT_REPRODUCIBLE` FAIL | 本次 attempt FAILED；旧 PUBLISHED 快照不动、不覆盖 |
| 行情质量 FAIL 后同 as_of 再跑 | 首次已建 `status=FAILED` 快照作为证据 | 再跑 `SNAPSHOT_ASOF_FAILED`；需换新 `as_of` 重建；同样不改旧失败证据 |
| 行情新 `as_of` | 新快照 `(type,T,as_of)` 未存在 | 新 snapshot_id；旧快照/items/checksum 仍可查 |
| 对账重复调用 | 读取**最新 AUDIT_FULL attempt**（必须 SUCCESS）；新 attempt | 旧 summary/diff 保留；如无新审计则结果一致；`NEEDS_REVIEW` 不阻止成功落账 |
| 并发第二次触发 | 命名锁被占 | 退出 3，**不建 attempt**；不会因为撞锁把正在跑的 attempt 标失败 |
| 进程崩溃留下 RUNNING | 下次同 T 任 B3 作业拿到锁后先收口 | 旧 attempt → `FAILED ORPHANED_ATTEMPT` + `finished_at`；旧逻辑 run 状态更新；再建新 attempt |
| 非交易日 / 无关注域 | 仍建 attempt | `SKIPPED` + `error_code=NON_TRADING_DAY` / `WATCH_SCOPE_EMPTY`，退出 0；不产快照/审计/差异 |

- 一次 attempt 的结果写入与终态更新在同一 DB 事务中完成（财务/质量/对账的最终清单先算好再写）；异常时回滚结果，attempt 置 `FAILED(SPARK_JOB_FAILED)` 并写非 0 退出。异常失败重试是新 attempt。
- 重跑**不是**在原 attempt 上补写：绝不 UPDATE 旧 findings/diff/snapshot/item，绝不改旧 attempt 的 `metrics_json`。`quant_pipeline_run_attempt` 的终态修正只限本次流程的终态写入和孤儿 RUNNING 收口（不改终态为其他终态）。

### 5.3 并发锁、孤儿收口与持锁协议

- 每个 B3 Spark 作业在开始前，用**独立 JDBC 连接**执行 `SELECT GET_LOCK('hakira:b3:daily:<T>', 0)`（MySQL 命名锁，同一 `T` 的 3 个 B3 阶段共用一把）。返回非 1 → 打印 `LOCK_BUSY` 并退出 3，不建 attempt、不改任何行。
- 锁连接必须在整个作业期间保持存活；获取锁后、写结果前再复核 `IS_USED_LOCK(name)=CONNECTION_ID()`；不得用连接池把锁连接「归还」而提前释放。作业结束/异常在 `finally` 中 `RELEASE_LOCK`；进程被杀时 MySQL 自动释放连接锁。**不建锁表**（避免陈旧锁/清理服务）。
- 持锁后开新 attempt 前：把 `pipeline_definition_id=P3_B3_DAILY_LITE`、`trade_date=T` 下所有仍是 `RUNNING` 的旧 attempt 置 `FAILED`、`error_code=ORPHANED_ATTEMPT`、`finished_at=NOW(3)`（只改状态/结束时间/错误码；不改其 metrics/结果），并把相应逻辑 run 头若仍指向该 attempt 则置 `FAILED`。因为同 T 锁在本连接手里，这些 RUNNING 必无存活进程。
- 规则：同 T 的 B3 作业串行；不同 T 可以并行（不互相阻塞）。B3 `daily` 的阶段间会释放并重新获取同一把锁，所以另一进程理论上可在阶段间插入新的同 T attempt；这是顺序的「手工重跑」语义，不产生同时写，不损坏数据；要严格整段互斥请由 A3 调度层串行调用。
- 锁命名、字段语义与 SQL 复核见详细设计 §3。

---

## 六、数据模型、迁移与复用

### 6.1 新增 4 张表（独立新表，不改旧表）

| 表 | 用途 | 关键约束/不可变规则 |
|---|---|---|
| `daily_audit_finding` | 按 attempt 的全量审计命中（含 5+3 分流） | `UNIQUE(attempt_id,rule_code,rule_version,subject_type,subject_id)`；写后不改；`attempt_id/run_id` 关联账本；保存 `evidence_json` |
| `market_daily_snapshot_item` | `MARKET_QUOTE_DAILY` 快照下每个入选 code 的引用行 | PK `(snapshot_id,code)`；只存 `snapshot_id,code,event_id,trade_date,created_at` 等引用；只插不改；PK 保证一 code 一行 |
| `stream_batch_reconcile_summary` | 每 attempt × 重叠规则汇总 | `UNIQUE(attempt_id,rule_code,rule_version)`；含 batch/stream/交集/两侧差/explained/unexplained/状态；只插不改 |
| `stream_batch_reconcile_diff` | 每条流批差异 | `UNIQUE(attempt_id,rule_code,rule_version,subject_type,subject_id)`；`diff_type`、`reason_code`、`explained`、`explanation`、`evidence_json`、`observed_at`；只插不改 |

- 完整 DDL、长度、索引、时间字段以详细设计 §2 为准。新表无外键/触发器（项目约定），全部 `utf8mb4_unicode_ci`、`datetime(3)`；金额/阈值语义用 `decimal`，JSON 中字符串十进制。
- 迁移：`file/phase43_daily_audit_quality_reconcile.sql`（`USE hakira_ledger;`，`CREATE TABLE IF NOT EXISTS`，无数据种子、无 ALTER），登记到 `scripts/db-init.sh`（phase42 之后）与 `docs/conventions/目录约定.md`（Lead 负责）；重复执行安全。

### 6.2 复用既有共享对象的语义

| 对象 | B3 写入 | 不变式 |
|---|---|---|
| `quant_pipeline_run` / `_attempt` | 3 个逻辑 run；新 attempt；按流程切换 RUNNING/SUCCESS/FAILED/SKIPPED；`metrics_json` 保存逐 attempt 明细；`output_snapshot_id` 仅行情阶段；`data_cutoff` 按 §4.4 | 逻辑唯一 `(pipeline_definition_id,trade_date,stage)`；`(run_id,attempt)` 唯一；旧 attempt 的 metrics/输出不变；终态不回退 |
| `data_snapshot` | `MARKET_QUOTE_DAILY` 的 manifest；`row_count/checksum/quality_status/status/source_refs_json` | 不可变；仅 PUBLISHED 且同 as-of/同 v2 checksum/`sourceRefs` scope+missing+selection+版本一致才复用；scope 变化→`SNAPSHOT_SCOPE_CHANGED`（需新 asOf）；FAILED 永不消费/不复用；旧 snapshot 不改 |
| `data_quality_result` | dataset=`MARKET_QUOTE_DAILY` 的 7 条规则（run_id 逻辑） | 同 B0：按逻辑 run upsert 最新；**逐 attempt 质量明细另存 attempt.metrics_json**，不丢历史可解释性 |
| `data_lineage` | 仅 `MARKET_QUOTE_DAILY` 快照链（RUN/DERIVED、MARKET_QUOTE_SNAPSHOT/AGGREGATES、QUALITY/CHECKS） | `INSERT IGNORE` 同 B0；唯一键去重；不改既有边 |

### 6.3 不可变/历史不变量

1. 旧业务事实/旧审计/旧告警/旧事件/已有快照和旧 attempt 结果一律不 UPDATE/DELETE；唯一例外是账本状态机当前行的合法状态流转与 RUNNING 孤儿收口。
2. 重跑只新增 attempt/新结果行，不改旧 finding/diff/item/snapshot；相同输入产生相同集合，但 attempt 不同。
3. 结果用 `attempt_id` 隔离；API 默认最近 attempt，历史必须显式 `attemptId`；禁止用旧成功 attempt 静默覆盖最新失败。
4. `data_snapshot` 的 checksum/明细可由 `snapshot_id` 回查；`market_daily_snapshot_item` 的 event 必须在 `market_quote_snapshot` 存在；不存在应报错，不写假行。

---

## 七、只读 API 与运营视图

**前缀** `/quant/bigdata/b3`（quant 服务，经 gateway 9000）；所有端点先 `QuantPermission.require(roles, "QUANT_VIEW")`；响应沿用 `Result<T>`；时间 ISO-8601 带 `+08:00`。**无任何 HTTP 写/触发端点。**

| 方法与路径 | 参数 | 用途 / 关键返回 |
|---|---|---|
| `GET /quant/bigdata/b3/overview` | `tradeDate`（必填） | 三阶段最新 attempt 状态+metrics 摘要；审计 5+3 计数；最新行情快照 manifest 摘要（含 `scopeCapturedAt`）；对账 overall/rules 摘要；A3/FE-6 入口。 |
| `GET /quant/bigdata/b3/audit/findings` | `tradeDate`、`attemptId?`、`ruleCode?`、`deliveryClass?`、`limit/offset` | 默认最新 `AUDIT_FULL` attempt；返回 `{tradeDate,attemptId,attemptStatus,observedAt,items[],limit,offset,total}`；`deliveryClass` 为 `DAILY_ANOMALY` 或 `RECONCILE_ONLY`；items 含证据。 |
| `GET /quant/bigdata/b3/market-daily/{snapshotId}` | 路径 id；`limit/offset` | 仅 `MARKET_QUOTE_DAILY`：manifest + `sourceRefs`（scope/missing/coverageScope/notFullMarket/isPoc）+ `items[]`（每 code 一行，join 原 quote）；非该类型返回 1000。 |
| `GET /quant/bigdata/b3/reconcile/summary` | `tradeDate`、`attemptId?` | 对账 overall/每规则计数+状态+`auditAttemptId`/cutoff/`reconciledAt`；无 attempt 时 200 空态（attemptId=null, overallStatus=NOT_RUN）。 |
| `GET /quant/bigdata/b3/reconcile/diffs` | `tradeDate`、`attemptId?`、`ruleCode?`、`explained?`、`limit/offset` | 差异列表；items 含 `diffType/reasonCode/explained/explanation/evidence`；`total` 为真实 COUNT；空态 200。 |

- 新列表端点使用真实 SQL `LIMIT/OFFSET` 与 `COUNT(*)`（`limit` 默认 20 / 最大 100；快照 items 默认 100 / 最大 500）；绝不返回伪造分页。`attemptId` 如传必须属于该 `tradeDate` 且对应 stage，否则 1000。
- 复用既有 B0 接口查看账本/质量/快照 manifest：`GET /quant/bigdata/pipeline-runs?pipelineDefinitionId=P3_B3_DAILY_LITE&tradeDate=T`、`/pipeline-runs/{runId}`、`quality?dataset=MARKET_QUOTE_DAILY&targetDate=T`、`snapshots?type=MARKET_QUOTE_DAILY&tradeDate=T`、`/snapshots/{snapshotId}`。B3 只增加新 package/controller，不改旧 controller 行为。
- 前端：本轮不改 `frontend/`，也不新造「大屏」；FE-6 后续可在既有 `BigDataOperationsView`/运营视图消费以上 API（需自行做运行时适配，非本阶段验收）。
- 权限：仅 `QUANT_VIEW`（既有）；无新增 RBAC；不提供 HTTP 写。运维触发只能走主机侧 `scripts/b3-ops.sh`，依赖主机 Docker 权限；`triggered_by` 留账。没有账户级隔离，沿用既有全量可见。

---

## 八、运维、健康检查、指标与切换

### 8.1 运维入口

- `scripts/b3-ops.sh` + `b3_ops.py`（Python 标准库，与现有一致）：`audit-full` / `market-quality` / `reconcile` / `daily` / `status` / `cutover-status`。`status` 只读打印最近账本/质量/对账摘要；`cutover-status` 只读打印 5 条旧开关与最近 `AUDIT_FULL` 成功情况，不自动改开关。
- 运行前置：迁移已执行；Spark jar 已重打且 `docker compose --profile jobs build spark-job` 已更新镜像（镜像内是该 jar 的副本，非挂载）；MySQL/Kafka/quant 等既有环境可访问。`b3-ops.sh` 不自动建 schema、不自动重建镜像；缺前置时直接说明下一步并退出非 0。
- 不新增服务/卷/定时任务/外发通知；旧 `bigdata-ops.sh` / `realtime-ops.sh` / `market-ops.sh` 不改。

### 8.2 健康检查（`scripts/docker-healthcheck.py`，只读）

1. 保留 17 容器、Flink JM/TM、B0/B1/B2 作业/checkpoint/心跳/API/日志扫描等全部既有检查；B3 不新增常驻作业，不改变既有断言。
2. 以 admin 登录拿 `QUANT_VIEW` token，调 `GET /quant/bigdata/b3/overview?tradeDate=T*`（以及至少一个 findings/reconcile 查询）要求 HTTP 200、`resultCode=0`；无 B3 记录时 overview 仍 200，空态字段应为 `null`/空（不得 500）。T* 取最近有 B3 账本的交易日；若从未跑过，仅 WARN（B3 无内建调度器，不能因此判 FAIL）。
3. 账本状态：T* 的最新阶段 attempt 若 `FAILED` → FAIL 并输出 `errorCode`；若 RUNNING 且对应 `GET_LOCK` 未持有超过 30 分钟 → FAIL（孤儿，提示任一同 T stage 重跑即可收口）；若 RUNNING 且锁仍持有 → 视为运行中（如 >30 分钟可 WARN 慢作业）；若缺阶段/仅部分完成 → WARN。最新 `RECONCILE_STREAM_BATCH` 为 `NEEDS_REVIEW`（unexplainedCount>0）→ WARN，不自动修、不判失败（可选 `--b3-strict-reconcile` 才 FAIL；为待确认项）。
4. 非交易日/没有 B3 记录的日期不误报：不要求今天一定有日终记录；只检查**已有 B3 账本记录**的最新日期与状态。
5. 不新增容器/日志扫描对象（Spark one-shot 日志随命令输出，真相以账本/API 为准）；healthcheck 不重试、不解锁、不写入任何表。

### 8.3 指标与可观测性

- 三阶段 attempt `metrics_json` 固定含 `engineVersion`、`ruleCatalogVersion`、`observedAt`/`asOf`、`durationMs` 及各自摘要：审计 `ruleCount/totalHits/dailyAnomalyHits/reconcileOnlyHits/rules[]`；行情 `scopeCount/sliceRowCount/selectedRowCount/missingCount/qualityOverall/rules[]/snapshotId/snapshotReused/checksum`；对账 `auditAttemptId/firstLiveStartAt/rules[]/diffCount/explainedCount/unexplainedCount/overallStatus/reconciledAt`。逐字段 JSON 约定见详设 §3/§4/§5/§6。
- `/quant/bigdata/b3/overview` 从最新 attempt 的 metrics+summary 拼装；既有 `/pipeline-runs` 提供全量 attempts 历史。无 Prometheus/Grafana；不新增告警/通知通道。
- 任何持续 ERROR/Exception 仍需按项目约定查根因（日志见命令输出/容器日志），不得视为刷屏；失败结论必须来自账本，不以命令看起来成功为准。

### 8.4 旧调度切换（验收后，人工/可回滚）

1. **影子期**：旧调度保持现状，B3 三阶段先验收；对照 B3 full audit 与旧 `audit_finding`/B1 alert 结果，确认无漏/误；不自动改任何开关。
2. **B3 自有的 5 条旧规则**：`UPDATE audit_rule SET enabled=0 WHERE rule_code IN ('VOUCHER_WITHOUT_FILL','CROSS_PERIOD','DUPLICATE_VOUCHER','COST_MISMATCH','CASH_MISMATCH');`（人工执行，先备份；只改 `enabled`，不改旧 finding 数据）。之后旧调度不再为这 5 条 upsert `audit_finding`，B3 `DAILY_ANOMALY` 成为其日终只读清单。回滚把 `enabled=1` 改回即可（B3 结果保留，不删）。
3. **B1 接管的 3 条**：只按 B1 设计 §8.5 的 cutover 关闭相应旧规则；B3 不代为修改。`audit.rule.enabled` 全局 stop 旧 entry 调度及 `audit_run` 清理/改造不在 B3 本轮实现，列开放项。
4. 切换不影响 B3 执行（B3 固定读 8 条目录，不读 `audit_rule.enabled`），也不删旧行；`cutover-status` 可核对当前旧开关与 B3 最近成功。

---

## 九、失败恢复与补偿

| 失败点/场景 | 可见状态 | 恢复动作 |
|---|---|---|
| 参数错/日期格式错 | 命令退出 2，不建 attempt；`as-of` 时间越界按质量规则 FAIL 落账 | 修正参数后重跑 |
| 并发锁占用 | 退出 3，不建 attempt，日志 `LOCK_BUSY` | 等当前作业结束/查其账本；无需手工清锁（连接断自动释放） |
| 日历未覆盖/未来日期 | attempt `FAILED`（`CALENDAR_NOT_COVERED`/`TRADE_DATE_IN_FUTURE`） | 修日历/换 T；不把缺数据当 SKIPPED |
| 非交易日/无关注域 | attempt `SKIPPED`（`NON_TRADING_DAY`/`WATCH_SCOPE_EMPTY`），退出 0 | 无需补偿；不伪造数据 |
| Spark/DB 异常、结果事务回滚 | attempt `FAILED SPARK_JOB_FAILED`，非 0；无半截输出（事务回滚） | 修复后同 T 重跑（新 attempt）；旧失败留证 |
| 进程被杀，attempt 停在 RUNNING | 锁已自动释放；API 可见 RUNNING | 同 T 再跑任意 B3 stage：持锁后先收口旧 RUNNING → FAILED `ORPHANED_ATTEMPT`，再建新 attempt；无需手工解锁/删行 |
| 行情质量 FAIL | 新 `data_snapshot` FAILED（若新建）+ attempts FAILED `QUALITY_GATE_FAILED`；`data_quality_result` 最新规则 FAIL | 修数据后**新 `as_of`** 重建；同 as_of 重跑被 `SNAPSHOT_ASOF_FAILED` 拒绝 |
| 同 as-of 已有 FAILED 快照 | attempt FAILED `SNAPSHOT_ASOF_FAILED` | 使用新 `as_of`；旧失败证据保留 |
| 同 as-of 关注域增/删（selected 不变） | attempt FAILED `SNAPSHOT_SCOPE_CHANGED`；旧 snapshot 不变 | 用新 `as_of` 重建；不得沿用旧 snapshot |
| checksum 与既有 PUBLISHED 不同 | `MARKET_SNAPSHOT_REPRODUCIBLE` FAIL、attempt FAILED；旧快照不变 | 查数据切片/代码版本；不改旧快照，不强行复用 |
| 无成功 `AUDIT_FULL` 或最新非 SUCCESS | 对账 attempt FAILED `AUDIT_PREREQUISITE_MISSING` / `_NOT_SUCCESS` | 先修/重跑 `AUDIT_FULL`，再对账；不允许拿旧成功掩盖 |
| B1 规则版本漂移 | 对账 attempt FAILED `RULE_VERSION_MISMATCH` | 对齐 B1 规则版本/发布新 B3 目录，不硬比；不修改 B1 |
| 对账有未解释差异 | attempt SUCCESS + `overallStatus=NEEDS_REVIEW`；`--strict` 退出 1 | 人工查证据/重跑审计/修前置；不自动改 B1 告警/业务数据 |

**补偿原则：** 只重跑、补新 attempt、换新 `as_of`；不手工改旧结果、不删除旧失败证据、不跳过质量门槛；不自动修补业务表。回退：停用 `b3-ops` 调用即可（无后台作业）；新表保留不自动 drop，如需清理由用户确认并备份后人工处理；旧调度开关按 §8.4 恢复。

---

## 十、测试方案与验收标准（AC-01~16）

- **单元测试（不依赖 Docker）**：审计 8 条谓词主体、`CASH_MISMATCH` 账户归集/`SIM-001` 回退、质量 7 条规则边界、快照排序/切片/checksum、对账分类与优先级、日历守卫、锁/孤儿 SQL helper、API 控制器/服务字段。
- **集成/验收（只读为主）**：用既有 dev 数据/专门夹具（不调用凭证/委托/交易/冲销等业务写 API）；自动化只验证只读产物，真实业务写验收需用户另行授权。测试写入只限 B3 新表/共享账本和测试夹具；不改历史业务数据。
- **回归**：B0/B1/B2 既有测试/API/作业不受影响；`ci-local.sh`（含 Spark 新测试）通过、`doc-lint.sh` 无 error（INDEX/测试报告待 Lead 登记）、`docker-healthcheck.py` 退出 0；17 容器不变。
- 详细命令、夹具与断言见 [详细设计 §9](../../detailed-design/phase3/PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-DETAILED-DESIGN.md)。

| ID | 场景 | 期望（详细断言见详设 §9.3） |
|---|---|---|
| AC-01 | 全量审计 8 条覆盖与 5+3 分流 | `AUDIT_FULL` SUCCESS；metrics `ruleCount=8`；3 条 `RECONCILE_ONLY`、5 条 `DAILY_ANOMALY`；finding 与 8 规则实际命中一致；`subject_type` 独立、`subject_id` 为裸值（如 `TRADE_FILL`/`FILL-...`、`TRADE_ACCOUNT`/账户、`JOURNAL_ENTRY`/凭证号、`GLOBAL`/`GLOBAL`，无 `TYPE:` 前缀，可与 B1 直接相交）；旧 `audit_finding` 无新写。 |
| AC-02 | `CASH_MISMATCH@2.0` 账户口径 | 可控夹具：1002 按 `TRADE_ACCOUNT` 辅助维度归集、无维度归 `SIM-001`；差额 >0.005 才命中；不再出现全局 1002 的重复误报；证据含 cashTotal/ledger1002/diff；旧表不动。 |
| AC-03 | 审计重复执行与历史不变 | 同一 T 连跑两次：attempt 递增、最新结果集合一致（数据未变时）；attempt 1 findings/metrics 字节级/字段级不变；同 attempt 无重复；运行头指向 attempt 2。 |
| AC-04 | 日历/非交易日/未来日 | 覆盖内无开市行或 is_open=0 → 三阶段 SKIPPED `NON_TRADING_DAY` 且无快照/发现/差异；超日历覆盖 → FAILED `CALENDAR_NOT_COVERED`；T>今天 → FAILED `TRADE_DATE_IN_FUTURE`。 |
| AC-05 | 同 T 并发锁 | 两个同 T job 并发：后到者退出 3 `LOCK_BUSY` 且不建 attempt/不改行；先到者完成后锁释放，新触发成功产生新 attempt。 |
| AC-06 | 崩溃孤儿 attempt 恢复 | 模拟作业崩溃后留下 RUNNING；下一次同 T 触发先置旧为 `FAILED ORPHANED_ATTEMPT`+finishedAt，再建新 attempt 成功；无 RUNNING 残留，旧结果不变。 |
| AC-07 | 行情质量+日终快照成功 | T 交易日有夹具报价：7 条质量结果可查；`MARKET_QUOTE_DAILY` PUBLISHED（PASS/WARN），row_count=入选 code 数；items 每 code 一条可见最后快照；scope/scopeCapturedAt/isPoc/notFullMarket/missing 信息齐全；v2 checksum 可重算（含 scope/missing/selected/口径版本）；lineage 三边存在。 |
| AC-08 | 快照复跑幂等 + 同 asOf 边界/scope 变更 | 同 T/asOf 重跑（scope 未变）：attempt+1、snapshot_id 复用、无新快照/新 items、checksum 不变；之后可见的新 quote（visible_at>asOf）不进入旧快照；随后**同 asOf 增加或删除一个手工关注 code**（selected 仍不变）→ exit1、FAILED `SNAPSHOT_SCOPE_CHANGED`、旧 snapshot/items/sourceRefs 不动、不写新快照，必须新 asOf。 |
| AC-09 | 新 asOf（scope 变更后）与质量失败阻断 | 增/删关注 code 后：新 asOf 成功新增快照，sourceRefs 的 `scopeCodes`/`missingCodes`/checksum 反映新 scope，旧 PUBLISHED 仍不动；字段非法 → `MARKET_FIELD_VALID` FAIL、attempt FAILED `QUALITY_GATE_FAILED`、新快照 FAILED 不 PUBLISHED；同 asOf 重跑 → `SNAPSHOT_ASOF_FAILED`；新 asOf 可重建。 |
| AC-10 | 质量 WARN 不阻断 + 空范围 + scope 变化 | 缺覆盖/有 stale/源降级/缺来源状态 → MEDIUM WARN、attempt SUCCESS、快照 PUBLISHED/WARN；null price 不判 invalid；关注域为空 → SKIPPED `WATCH_SCOPE_EMPTY`，无空快照/假数据；scope 增/删导致的 missingCount/覆盖 WARN 变化只在新 asOf 快照/质量中体现（同 asOf 仍 `SNAPSHOT_SCOPE_CHANGED`、旧快照不改）；始终标注 POC/关注域/scopeCapturedAt。 |
| AC-11 | 流批一致受控集合 | 三条规则的 batch/stream 对象集一致：`batchCount=streamCount=bothCount`，diffCount=0，overall `CONSISTENT`，`--strict` 0；summary 三行与 expected 一致。 |
| AC-12 | 流批差异可解释 | 受控夹具覆盖宽限期未到（FILL_WITHOUT_VOUCHER）、`STATE_CHANGED_AFTER_STREAM`（BIG_AMOUNT/NEGATIVE_CASH）、`EVENT_TRIGGERED_ONLY`、以及**仅 canonical `is_replay=1` 的 ORDER_FILLED（无 live 事件/无 live alert）→ `REPLAY_ONLY_EVENT`** 等；每条 diff 有 reason/explained=1；overall `EXPLAINED`、unexplained=0、strict 0；B1 告警不变。 |
| AC-13 | 未解释差异/严格模式 | 受控夹具：live event 已过宽限、规则版本匹配、B1 应有 alert 但无 → `UNEXPLAINED`/explained=0；overall `NEEDS_REVIEW`，attempt 仍 SUCCESS；默认退出 0、`--strict` 退出 1；不自动改告警。 |
| AC-14 | 运行账本与只读 API | `overview` 三阶段/最新 attempt/metrics 正确；findings 默认最新、`attemptId` 可回旧；market-daily items 正确；reconcile summary/diffs 过滤/真实 total/分页正确；空态 200；`pipeline-runs?pipelineDefinitionId=P3_B3_DAILY_LITE` 可见三阶段；无 HTTP 写路由。 |
| AC-15 | 权限与只读/范围不变量 | 无 `QUANT_VIEW` → 1000；有权限 200；B3 前后业务表、旧审计/旧告警/旧事件/既有快照行数与 checksum 不变；仅允许的新表/共享账本行变化；输出含 `isPoc`/`coverageScope=WATCH_UNIVERSE`/`notFullMarket=true`；不写新告警；17 容器不变。 |
| AC-16 | 回归、运维与健康检查 | 17 容器 running；B0/B1/B2 作业与 API 无回归；最新 B3 FAILED → healthcheck FAIL，无 B3 记录 → WARN 不 FAIL，孤儿 RUNNING → FAIL，explained 差异不误报；`b3-ops.sh` 退出码 0/1/2/3 符合约定，`daily` 按序停错；`ci-local.sh`（含新 Spark 单测）、doc-lint（无 error）通过。 |

---

## 十一、与相邻阶段及既有资产的边界

| 相邻项 | B3-lite 做 | 明确不做/留给对方 |
|---|---|---|
| PHASE3-02 B0 | 复用 `quant_pipeline_run*`、`data_snapshot`、`data_quality_result`、`data_lineage`、canonical；新增 stage 与快照 type；只读使用 Spark `spark-job` 形态 | 不修改 B0 作业/表结构/`STREAM_DAILY_CLOSE`/`bigdata-ops.sh`；不替代 B0 事件收口，不新增 Kafka/Flink；B0 既有只读 API 的未筛选结果会增量多出 B3 dataset/snapshot type/stage（不是改旧表；调用方可用既有过滤参数） |
| PHASE3-03 B1 | 只读 `realtime_alert`/`alert_occurrence`/`alert_eval_skip`/`alert_rule`；对账三条重叠规则；仍用 `stream_job_run` 的事实 | 不重定义阈值/窗口/生命周期、不写告警/处置、不改 `alert_rule`、不做 B1 MAY 规则流化；B1 的 `parity` 仍可手工用，B3 持久化结果不复用它做副作用 |
| PHASE3-04 B2 | 只读 `market_quote_snapshot`、`market_data_source_state`、watch/positions/calendar/market_instrument；日终质量与快照 | 不改 B2 表/采集线程/来源状态；不重评 B2 的 6 条行情规则/公告；不采全市场、不发新公告/报价、不新增源 |
| PHASE3-06 A2 | 无 | 不从 full audit/diff 自动造 `quant_decision`/手工决策/委托/成交/复盘；不让发现成为交易动作；需要时另行设计引用入口 |
| PHASE3-07 A4+R1 | 无 | 不做时点行业/全市场 universe/数据集版本/因子目录；`MARKET_QUOTE_DAILY` 不是研究数据集版本，不承诺全市场 |
| PHASE3-08 R2+B3-scale | 提供可读的日终快照/质量证据（不强制被研究消费） | 不做全市场因子计算/回测/实验预登记/Experiment/全市场批量评估 |
| PHASE3-09 R3 | 无 | 不做评估指标/样本门槛/EXPLORATORY 报告 |
| PHASE3-10 A3 | 提供 3 个稳定的 stage、CLI 命令、退出码与账本/API 契约；允许宿主 cron/A3 调用 `b3-ops.sh` | **B3 不提供调度器/自动循环/自动确认/评估/全链回放**；A3 负责整日顺序（含先调用 B0 `daily-close`）、失败重试策略与自己的外层运行记录；A3 不得把审计/对账当历史时点复算 |
| FE-6 / 前端 | 提供只读 API（可由既有运营视图后续消费） | 本轮不改 `frontend/`；不做新大页面/图表/推送；`BigDataOperationsView` 的改造归 FE-6 后续 |

**给 A3 的接口契约（建议）：** 以 stage 名 `AUDIT_FULL` / `MARKET_QUALITY_SNAPSHOT` / `RECONCILE_STREAM_BATCH` 和 `scripts/b3-ops.sh <stage> --trade-date T` 调用；看 `/quant/bigdata/b3/overview?tradeDate=T` 的 latest attempts 与退出码；必须遵循 §5.3 锁（并发出错为 3），不要直接写 B3 新表；B3 全量审计/对账是当前态，A3 重放旧日期必须记 `observedAt`。

---

## 十二、实施步骤与排期（W6–W8，参照阶段计划）

| 步骤 | 内容 | 产出/自检 |
|---|---|---|
| 1 | `file/phase43_daily_audit_quality_reconcile.sql`（4 新表）+ `db-init.sh` 登记 + 复跑幂等 | 表/索引存在；旧表行数/checksum 不变 |
| 2 | Spark 公共 `B3RunLedger`/`B3Lock`/日历守卫 + 单元测试（持锁、孤儿、attempt、跳过） | 新 attempt 可见；锁冲突/崩溃恢复可控 |
| 3 | `DailyFullAuditJob`：8 条规则（含 `CASH_MISMATCH@2.0`）+ findings + metrics | AC-01~06；旧表无写 |
| 4 | `DailyMarketQualityJob`：7 规则 + 关注域选择 + 快照/items/lineage + metrics | AC-07~10；同 as-of 幂等/失败阻断 |
| 5 | `DailyReconcileJob`：受控三规则、版本校验、原因分类、summary/diff | AC-11~13 |
| 6 | quant 只读 API（overview/findings/market-daily/reconcile）+ 单测 | AC-14/15；空态/权限/分页 |
| 7 | `scripts/b3-ops.sh`+`b3_ops.py`、healthcheck、ci-local；验收证据与文档（Lead: API-DOCUMENT/INDEX/ROADMAP/ARCHITECTURE、测试报告） | AC-16；`doc-lint`/`ci-local`/healthcheck/17 容器回归 |

- 每一步先跑单测/只读验证再下一步；实现不得以「全量」名义做全市场因子/回测或新告警。
- W6–W8 跨春节按阶段计划缓冲；以上为设计建议顺序，不新增阶段编号/不改 ROADMAP。
- 影子期 cutover（§8.4）在验收后由用户/Lead 决定，不自动执行。

---

## 十三、风险、未验与待确认

### 13.1 风险与缓解

| 风险 | 级别 | 缓解 |
|---|---|---|
| 把 `MARKET_QUOTE_DAILY` 误称「全市场快照/收盘价」，误导研究/结算 | 高 | 强制 `coverageScope=WATCH_UNIVERSE`、`notFullMarket=true`、`isPoc=true`、`snapshotKind=LAST_OBSERVED_QUOTE`；文档/API 契约/代码注释一致；全市场留 3-07/3-08 |
| 把审计/对账当历史 as-of：业务表可变更，重跑旧 T 会得到不同结果 | 高 | 只用 `observedAt` 并显式返回；不提供 `--as-of` 给审计/对账；不接受 `BACKFILL`；API 以 attempt 固化证据；风险文档/验收写明 |
| 旧 `CASH_MISMATCH` 口径修正引入认知不一致 | 中 | `CASH_MISMATCH@2.0` 显式新版本；证据带口径字段；旧 audit_finding 不改；新旧结果差异在文档/AC-02 解释；影子期对账 |
| 无 `TRADE_ACCOUNT` 历史行 fallback：若实际属非 SIM-001，会归到 SIM-001 → SIM 误报 + 真实账户漏报 | 中 | SQL 与现有 `TradeMapper.subjectBalanceByAccount` 一致（`COALESCE(aux.value_code,'SIM-001')`）；当前只读 4 账户按此口径相等，但不是普遍保证；不按摘要/描述猜账户、不自动改旧账；出现疑似行先人工核对，另立数据修复治理 |
| 审计/对账读可变表无跨表事务快照，运行中业务写入可能导致混合观测 | 中 | 日终在闭市/低写入窗口执行；`observedAt` 并记录起止；可重跑新 attempt；evidence 保留实际读到的数；不宣称 serializable |
| Spark 全表扫描/日报规模增长性能未实测 | 中 | 当前数据小；逐规则 timer/metrics、索引；设置超时/运维窗口；放大数据前先压测；失败可见不拖垮既有作业 |
| 日历覆盖/周末语义与 B0 不同，误把未覆盖当非交易日 | 中 | 显式 `CALENDAR_NOT_COVERED` vs `NON_TRADING_DAY`；只对 B3 用覆盖感知守卫；测试 AC-04；不改 B0 |
| 来源降级检查是当前态，不是快照当时态 | 低 | 结果 detail 写 `observedAt`/当前来源状态，`MARKET_SOURCE_DEGRADED` 只 WARN，不冒充 as-of；不作为阻断 PASS 的硬门槛 |
| B1 规则版本升级/禁用导致对账口径漂移 | 中 | 启动时校验三条 enabled 版本必须 1.0，否则 `RULE_VERSION_MISMATCH` FAILED；不擅自比较不同版本；升级需新 B3 stage/definition 版本 |
| 重跑导致 attempt/数据膨胀；无自动清理 | 低 | 首批量小，attempt 保留用于审计；不自动删除证据；后续另议归档/保留策略 |
| 旧调度开关/影子期操作错误（误关/忘关）导致旧页面不再更新或重复 | 中 | B3 不自动改开关；`cutover-status` 只读核对；人工 SQL + 备份 + 回滚；B3 结果独立；验收清单列明 |
| 多个并发入口绕过锁或长任务持锁连接断开 | 中 | 锁连接专用于 GET_LOCK 并持有全程；写前复核 `CONNECTION_ID`；锁冲突退出 3；A3/ops 唯一入口 |
| 依赖既有 `market_quote_snapshot` 但 POC 数据覆盖稀少/非交易日误用 | 中 | 空范围/非交易日 SKIPPED；覆盖 MEDIUM WARN；缺失列表可见；不造数据、不补源；用有交易日历的夹具验收 |

### 13.2 未验（明确写下，不藏）

- 未在真实全量数据规模下压测 8 条 SQL / Spark JDBC 读取与 join；当前只有 dev 小数据观察。
- 未验证 `GET_LOCK` 在 Spark one-shot（`docker compose run`）下与连接池/驱动生命周期的真实行为（详细设计给出实现要求与失败点；编码阶段必须做并发/杀死作业实测）。
- 未验证 MySQL 默认隔离级别下跨表读取的观察一致性；本设计不承诺一致快照，需按风险执行闭市窗口/记录 observedAt。
- 未验证非 SIM-001 历史无 `TRADE_ACCOUNT` 辅助维度行的分布（只读观察当前 4 账户按现有口径一致）；未做数据修复。
- 未验证全部 B2 真实来源在日终的质量阈值/告警噪音（只设计初值；需试运行校准，不经 B3 改 B1/B2 规则）。
- 未接入全市场行情源，无法验证全市场快照/全市场覆盖；本阶段有意不做。

### 13.3 待 Lead/用户确认（不阻塞评审；默认按本设计）

1. **范围确认**：B3-lite 行情日终快照是否只限 B2 关注域 `WATCH_UNIVERSE`、不追全市场快照（默认：是；全市场留 3-07/3-08）？
2. **`CASH_MISMATCH` 修正**：接受以 `CASH_MISMATCH@2.0` 按账户辅助维度修正、不再保留旧全局误报谓词（默认：是；B1 设计已要求修口径）。`COST_MISMATCH` 默认保持旧全局主体，仅证据拆账户。
3. **发现定位**：全量发现只做只读证据、不新建告警/处置生命周期（默认：是）；后续是否在 FE-6 另做待办不在本轮。
4. **旧调度 cutover**：验收后是否按 §8.4 关闭 5 条 B3 自有的旧 `audit_rule.enabled`、以及是否在本阶段另加全局停旧调度配置（默认：只做 5 条影子后人工关闭；全局开关另议）。
5. **对账严格性**：`NEEDS_REVIEW` 时 attempt 仍 SUCCESS、healthcheck WARN、`--strict` 退出 1（默认）。若要求未解释差异直接令健康检查 FAIL，请明确。
6. **阈值**：`MARKET_SCOPE_COVERAGE`/`MARKET_STALE_PRESENT`/`MARKET_SOURCE_DEGRADED` 为 MEDIUM WARN 不阻断，字段合法性 HIGH 才阻断（默认）；是否要对覆盖缺失也改 HIGH 阻断？
7. **`daily` 范围**：B3 `daily` 只串三个 B3 stage，不调用 B0 `daily-close`；A3 全链需另行先跑 B0（默认）。是否要求 B3 立即包一个完整「B0+B3」日终包装命令？（默认不做，避免越界/重定义 B0）
8. **运行模式**：B3 v1.1 只支持 `NORMAL`，审计/对账拒绝 `BACKFILL`；历史 `as-of` 回填超出本轮（默认）。

---

## 十四、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版：PHASE3-05 B3-lite 总体设计（背景/目标/非目标、B0/B1/B2 资产与缺口、三阶段任务拆解、5+3 分流与 `CASH_MISMATCH@2.0`、行情质量 7 规则与 `MARKET_QUOTE_DAILY` 快照/血缘、三规则流批对账、账本/锁/重试/孤儿、4 新表与复用、5 新只读 API、权限、健康检查/运维、失败恢复、测试与 AC-01~16、边界、风险/未验/待确认）；本轮只写两份文档、不碰代码/INDEX、不 commit |
| v1.1 | 2026-12-27 | 按独立评审 REQUEST_CHANGES：快照 checksum 升 `MARKET_QUOTE_DAILY_CHECKSUM_V2`（含 scopeCodes/missingCodes/selected/口径版本；复用前比对 scope 元数据）；同 asOf 关注域增/删导致 `FAILED SNAPSHOT_SCOPE_CHANGED`（不复用旧快照、需新 asOf）；AC-08/09/10 补 scope 增/删用例；对账解释用事件/skip 过滤 `is_replay=0`，新增 `REPLAY_ONLY_EVENT`，AC-12 补 replay 夹具；`subject_id` 固定裸值（禁止 TYPE 前缀）；CASH fallback 风险、API `scopeCapturedAt`、质量展示语义（latest attempt vs manifest）固定；版本 v1.1 |
