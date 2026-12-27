# PHASE3-10 自动化日跑与全链复现（A3）— 详细设计

> **文档 ID：** DOC-PHASE3-10-DETAILED-DESIGN
> **版本：** v1.2 · 2026-12-27
> **阶段：** PHASE3-10 · 自动化日跑与全链复现（A3）
> **状态：** 📝 设计中（v1.2 按 Lead focused review 修订；未实现）
> **维护人：** hakira
> **模块：** hakira-ledger-quant（`automation/**` 新增）· `file/phase47_automated_daily_run.sql`（拟）· `scripts/daily-run-ops.sh` + `scripts/daily_run_ops.py`（拟）· `scripts/docker-healthcheck.py`（增量）· quant 配置 / docker-compose 环境变量（小改）
> **上游：** [PHASE3-10 总体设计](../../design/phase3/PHASE3-10-AUTOMATED-DAILY-RUN-FULL-CHAIN-REPLAY-DESIGN.md) · [PHASE3-09 详细设计](PHASE3-09-EVALUATION-STANDARD-REPORT-DETAILED-DESIGN.md) · [PHASE3-08 详细设计](PHASE3-08-FACTOR-VALIDATION-BACKTEST-EXPERIMENT-DETAILED-DESIGN.md) · [PHASE3-06 详细设计](PHASE3-06-DECISION-CLOSURE-2.0-DETAILED-DESIGN.md) · [PHASE3-05 详细设计](PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-DETAILED-DESIGN.md) · [PHASE3-02 详细设计](PHASE3-02-DATA-STREAM-BATCH-PLATFORM-DETAILED-DESIGN.md) · [PHASE3-01 设计](../../design/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-DESIGN.md)
> **配套：** [PHASE3-09 总体设计](../../design/phase3/PHASE3-09-EVALUATION-STANDARD-REPORT-DESIGN.md) · [FE-6 设计](../../frontend/design/FE-6-REALTIME-RISK-OPERATIONS-DESIGN.md) · [FE-7 设计](../../frontend/design/FE-7-RESEARCH-EXPERIMENT-WORKBENCH-DESIGN.md) · [API-DOCUMENT](../../design/API-DOCUMENT.md)（Lead 收口） · [ARCHITECTURE](../../design/ARCHITECTURE.md) · [ROADMAP](../../requirements/ROADMAP.md)

> **本轮约束：** 只新增总体设计与本详细设计两份文档；不改 INDEX / ARCHITECTURE / ROADMAP / API-DOCUMENT / 代码 / 前端 / 旧数据，不 commit。文中类名、方法名、SQL 文件、CLI 子命令与字段均为实现建议；实现须评审通过、Lead 分配迁移编号与写范围后开始。
> **设计基线（2026-12-27 只读）：** `quant_pipeline_run` / `quant_pipeline_run_attempt` 定义为 `file/phase40_data_stream_platform.sql`；B3 阶段与锁见 `hakira-ledger-spark/.../b3/`；R2 的 `R2RunLedger` 只作风格参考；3-09 v1.1 已落盘（`POST /quant/research/evaluations`、`EvaluationReportService.generate`、F-01–F-08、`stopping.fired`）；A2 `QuantDecisionService.create/confirm` 与 trade `POST /trade/orders` 为既有调用面。**不假设 dev 已应用 phase47、不写 dev 数据。**
> **与总体设计一致性：** 本详设实现总体设计 D1–D20 / §3–§12；与 3-09 v1.1 的接口契约引用 3-09 总体 §8.1、3-09 详设 §9.2，F-01–F-08 reason 与 `asOfEnd` 规则以 3-09 v1.1 为准。
> **v1.2 修订（2026-12-27，按 Lead focused review）：** 修 WAITING 分支先判 `pending==0` 导致默认 OFF 下人工全确认后被直接置 SUCCESS、跳过 ORDER_CREATE 的 bug：改为**先判 `hasActionableNewConfirmation`** → 只对 `ORDER_CREATE` 新建 attempt 续跑；否则 pending==0→SUCCESS；否则 no-op；tick 同改。初始已 SUCCESS 的 `EVALUATION/ANCHOR/CHAIN_VERIFY` **不新建 attempt**（复用原 attempt/action，不重调 3-09）；新增 `A3WaitingResumeTest` 等 pending=0+actionable 用例。
> **v1.1 修订（2026-12-27，按 Lead 独立 review 4 blocking + 非阻断）：** ① phase47；② §6.1 FormalGate 对齐 3-09 v1.1（frozen_at≤asOfEnd、空值 reasons、signal_date 空跳过、asOfEnd 语义）；③ 新增 §6.9 跨日确认/asOf 报告契约 + tick/EVALUATION 保证（早盘不建未就绪 run、跨日 WAITING 续跑）；④ ORDER_CREATE 停闸（含既有/收养订单）+ probe 合规字段校验；⑤ 3-09 v1.1 契约矩阵与测试/AC 更新。

---

## 一、实现范围、文件清单与不变量

### 1.1 变更清单（计划；最终由 Lead 定写范围）

| 文件/目录（拟） | 类型 | 内容 |
|---|---|---|
| `file/phase47_automated_daily_run.sql` | 新增 | 5 张新表 + 索引（见 §2）；`CREATE TABLE IF NOT EXISTS`；无 ALTER/seed/DROP；Lead 已定：3-09=`phase46_evaluation_report.sql`，本阶段=phase47 |
| `hakira-ledger-quant/src/main/java/com/hakira/ledger/quant/automation/AutomationController.java` | 新增 | `/quant/automation/**` 读/写端点（见 §5） |
| `.../automation/service/DailyPipelineDefService.java` | 新增 | 定义 CRUD、JSON 校验、canonical hash、版本 |
| `.../automation/service/DailyRunService.java` | 新增 | ensure&advance / retry / cancel / tick（控制面、锁、attempt、状态机） |
| `.../automation/service/DailyStageExecutor.java`（或 stage/*） | 新增 | stage 分发与 11 个执行器；`DailyStage` 接口 + 固定顺序 bean 列表 |
| `.../automation/service/DailyActionTxService.java` | 新增 | quant 侧 action+effect 同事务的独立 Bean（避免 Spring 自调用事务失效） |
| `.../automation/service/DailyReplayService.java` | 新增 | CHAIN_VERIFY / verify：manifest、checks、replay 写入、lineage |
| `.../automation/service/DailyTickService.java` | 新增 | tick 遍历、过期、续跑 |
| `.../automation/service/DailyQueryService.java` | 新增 | overview / detail / list / attention / experiment status |
| `.../automation/gate/A3FormalGate.java` | 新增 | F-01–F-08 同口径纯函数（见 §6.1） |
| `.../automation/gate/AutoConfirmGate.java`、`ExperimentStopGate.java` | 新增 | 自动确认闸门 / stopping 查询（§6.2–§6.3） |
| `.../automation/client/TradeClient.java`、`EntryClient.java` | 新增 | RestTemplate 内部直连调用（§3.7/§4）；固定路径、超时、系统头 |
| `.../automation/support/A3Constants.java`、`A3Ids.java`、`A3Time.java`、`A3CanonicalJson.java`、`A3Lock.java`、`A3ErrorCodes.java` | 新增 | 常量、ID、09:30 边界、canonical hash、MySQL 命名锁、稳定错误码 |
| `.../automation/mapper/AutomationMapper.java`（或按表拆） | 新增 | 新表 CRUD + 只读查询（`JdbcTemplate`/MyBatis 均可，跟随现有风格） |
| `.../automation/dto/*`（若用 DTO） | 新增 | 请求/响应对象（或 Map）；保证 JSON 键与 §5 一致 |
| `hakira-ledger-quant/src/main/resources/application.yml` | 改写 | 新增 `a3.auto-confirm.mode`、upstream URLs/timeouts；Clock 复用 `MarketClockConfig` |
| `docker-compose.yml` | 改写（小） | quant 增加 `HAKIRA_A3_TRADE_BASE_URL`、`HAKIRA_A3_ENTRY_BASE_URL`、`A3_AUTO_CONFIRM_MODE=OFF`（最终由 Lead 确认） |
| `scripts/daily-run-ops.sh`、`scripts/daily_run_ops.py` | 新增 | 宿主 CLI（§9）：prereq/run/tick/retry/cancel/verify/status |
| `scripts/docker-healthcheck.py` | 增量 | A3 只读检查（§9.4）；不动旧检查 |
| `hakira-ledger-quant/src/test/java/com/hakira/ledger/quant/automation/**` | 新增 | 单测/契约测试（§10.1） |
| `python3 -m unittest scripts/test_daily_run_ops.py`（或同现有 ops 测试位置） | 新增 | CLI 解析/退出码/参数测试（§10.1） |

**未改（硬边界）**：`quant_pipeline_run` / `_attempt` 表结构、B0/B3/R1/R2 的 job/API/SQL、A2 决策表/字段/状态机、trade/entry 表与接口、`frontend/**`、`docs/INDEX.md`/`ROADMAP`/`ARCHITECTURE`/`API-DOCUMENT`（Lead 收口）、旧测试的既有断言。**不改** `scripts/bigdata-ops.sh`、`b3-ops.sh`、`research-ops.sh` 的既有子命令。**不改**旧 `scripts/paper-trade-daily.sh` / `trade-sim`。

### 1.2 不变量（实现/测试必须逐条覆盖）

1. **唯一**：`quant_pipeline_run` 逻辑 run 唯一 `(pipeline_definition_id, trade_date, stage)`；attempt 唯一 `(run_id, attempt)`；A3 不新建第二个同 key 行，旧 attempt 除孤儿 RUNNING→FAILED 外不修改。
2. **阶段序**：NORMAL 固定 11 阶段顺序；FAILED 后不跑下游；BACKFILL 只走 6 阶段子序；不受外部时区影响（Clock Asia/Shanghai）。
3. **终态只前进**：attempt SUCCESS/FAILED/SKIPPED 不回到 RUNNING；daily_run 终态不回到 RUNNING（除 WAITING→新 attempt 的续跑语义外，均按状态机；见 §3.4）。
4. **幂等**：同一 `(daily_run_id, stage, action_type, subject_key)` 只有一个 action；重试只复用 SUCCESS/SKIPPED，不重复 rule run / decision / confirmed / order / report；订单先探测 `decision_id+code+side='BUY'`。
5. **不重复**：同 `def+T` 重复 `start` 不新建逻辑 run、不重复已成功阶段 attempt、不新增 rule run/decision/order；同 `requestId` 同 hash 返回既有 run，异 hash 拒绝。
6. **自动确认**：默认 OFF；只有 EXPERIMENT_ONLY + 预登记实验 flag + 规则对齐 + 窗口 + 未停止 + 闸门 + 事务复检全过；无其他自动确认入口；`confirmed_by` 必为 `system:a3-auto-confirm`。
7. **前瞻边界**：A3 自动确认/建单只在 `now ≤ formal_deadline_at`；A3FormalGate 与 3-09 F-01–F-08 同口径；不传 gate 给 3-09；不把 EXPLORATORY 当正式。
8. **停止**：任一 `quant_evaluation_report.stopping_json.fired=true` → `quant_daily_experiment_stop` + 后续 `DECISION_CREATE`（绑定该实验）、`AUTO_CONFIRM` 与 `ORDER_CREATE`（含既有订单路径）不再新增/确认/自动建单；不自动平仓/撤单。
9. **B3 前置只读**：GUARD 读 B0/B3 账本，不写 B3 表；`WATCH_SCOPE_EMPTY` 可接受；B3 audit 当前态不被当历史时点。
10. **全链回放只读**：CHAIN_VERIFY/verify 不改决策/委托/成交/凭证/链；只写 `quant_chain_replay` + audit + attempt；valid=false → stage FAILED；manifest hash 幂等。
11. **权限**：读 QUANT_VIEW；写 QUANT_MANAGE + 非空 X-User-Name；自动内部写固定 system actor；不改 gateway 路由/权限码。
12. **跨域写**：trade/entry 只经 HTTP API（不直接写对方表）；quant 只读所需表作展示/校验。
13. **不改历史**：不回填/不更新旧 `quant_decision`、`trade_order`、旧账本、旧告警、旧快照；只新增 A3 新表、A3 ledger 前缀行、audit、决策/委托等由既有 service 新建的行。
14. **失败可见**：stage FAILED 必有 error_code/error_msg + attempt；daily_run FAILED 可供 overview/attention/healthcheck；不静默跳过。
15. **迁移安全**：两遍执行幂等；所有新表/索引存在；无 ALTER/seed；不修改旧基线数据。

### 1.3 现实现锚点（只读，改造要避开）

- `quant_pipeline_run` 列与唯一键：见 `file/phase40_data_stream_platform.sql:97-135`；`run_id` 48、`pipeline_definition_id` 64、`stage` 40、`run_key` 220；当前没有 `daily_run_id`，**不要加列**——A3 用 `ledger_pipeline_definition_id` 映射（`quant_daily_run`）。
- B0 run id `QPR-<yyyyMMdd>-STREAM_DAILY_CLOSE`；B3 run id `QPR-<yyyyMMdd>-<stage>`（`B3RunLedger`）→ A3 用带 8hex 的 run id 避免撞号；A3 只操作 `ledger_pipeline_definition_id` 下的行。
- `QuantRuleService.run`（quant service）**不幂等**、无 `@Transactional`：每次新 `QRUN-…`；内部调用 `metricService.compute`；`getRun` 返回 `{run:{runId,...},results:[...]}`。→ `RULE_RUN` 必须包在 `DailyActionTxService` 事务中，与 action 一起提交。
- `QuantDecisionService.create` 返回 `detail(decisionId)` → `{decision:{decisionId,...},items,...}`；非回溯要求 `run.tradeDate == LocalDate.now(clock)`（`MarketClockConfig` 的 Clock）；`confirm(decisionId, operator)` 在 DRAFT 才冻结快照/memo；`review-precheck` 有 `canReview/state`；`review` 对 READY/ALREADY_REVIEWED 结构化返回。
- `quant_decision` 有 `source`/`experiment_id varchar(40)`/`backfill`/`confirmed_by/at`/`data_cutoff`；`quant_decision_snapshot` 有 `capture_stage`/`frozen_at`；`quant_decision_review` 一决策一条（唯一）。`quant_decision_item.planned_qty` 可能 null/0。
- `quant_experiment`（phase45）：`status` REGISTERED、`registered_at` datetime(3)、`window_start_date/window_end_date`、`strategy_version_id`、`spec_json`（`autoConfirmAllowed`、`stoppingRules`）、`definition_hash`；`quant_strategy_version` 有 `source_rule_id`/`source_rule_version`（可空）；`quant_experiment.experiment_id` 48 字 vs `quant_decision.experiment_id` 40 字 → A3 lane 校验 ≤40。
- `trade_order` 有 `decision_id`、`signal_date`、`execution_policy`、`tif`、`portfolio_id`、`create_time`、`created_by`、`strategy`、`source`；`POST /trade/orders` 对带 decisionId 的委托在 trade 事务内 `FOR UPDATE` 做决策/账户/数量/signalDate 校验；`POST /trade/orders/execute?tradeDate=T` 返回 `{filled[],rejected[],skipped[],expired[],filledCount,rejectedCount,skippedCount,expiredCount}`；`strategy` 非空使 source=STRATEGY（仅显示）。
- `trade_voucher_link(fill_id PK → entry_id UNIQUE)`；`trade_fill.order_id`；`journal_entry(entry_id)`；`chain_record(record_type,biz_key)`；`chain_verify` 返回 `valid, chainValid, unanchoredVouchers, unanchoredAuditEvents, mismatchedVouchers/Audit/Periods, issues, checkedAt`；`POST /chain/anchor` 无待锚定抛 1000「没有需要锚定的记录…」；`/chain/records/VOUCHER/{entryId}` 返回 `proofValid/currentMatches`。
- `GET /trade/reconcile?accountId=` 返回 `diffCash/diffCost/diffPnl`（BigDecimal）；`market_calendar` 只存开市行、无时刻；`market_daily_bar` 按 `trade_date`；`market_collect` 无全量质量门。`QuantMetricService.members(industryCode)` 取当前 `quant_industry_member` 最新快照（非 PIT，已知限制）。
- 3-09 契约：`POST /quant/research/evaluations` / `EvaluationReportService.generate(String experimentId, LocalDate asOfDate, String operator, String requestId)` 返回报告详情（`reportId, reportHash, conclusionLevel, sampleStatus, verdict, verdictReason, stopping:{fired,...}, counts:{sampleCount,formalSampleCount,reviewedCount,...}`） + `reused`（POST）；unique `(experiment_id, report_hash)` + request_id；`CONCURRENT_EVALUATE_RETRY` 可重试；EXPLORATORY 200。`quant_evaluation_report` 的 `report_hash`/`report_id`/`conclusion_level`/`sample_status`/`stopping_json` 已存在。
- Healthcheck 已有 17 容器/B0/B1/B2/B3/R1/R2 检查；quant 已 `@EnableScheduling`（AlertEventRelay 等）但 **A3 不新增 @Scheduled**。

### 1.4 命名 / 常量 / 公共约定

| 项 | 值 |
|---|---|
| `STAGES_NORMAL` | `["GUARD","EXECUTE_ORDERS","REVIEW","METRIC","RULE_RUN","DECISION_CREATE","AUTO_CONFIRM","ORDER_CREATE","EVALUATION","ANCHOR","CHAIN_VERIFY"]` |
| `STAGES_BACKFILL` | `["GUARD","METRIC","RULE_RUN","DECISION_CREATE","EVALUATION","CHAIN_VERIFY"]` |
| 定义 ID | `^P3_A3_[A-Z0-9_]{2,57}$`（≤64）；保留 `P3_A3_BACKFILL:` 仅系统用 |
| `daily_run_id` | `QDR-yyyyMMdd-<8hex>`（21） |
| `ledger_pipeline_definition_id` | NORMAL = 定义 ID；BACKFILL = `P3_A3_BACKFILL:<daily_run_id>`（≤64） |
| `run_id` | `QPR-<dailyRunId 去掉 QDR- 的 yyyyMMdd-8hex>-<stage>`（≤42） |
| `attempt_id` | `QPA-<同 yyyyMMdd-8hex>-<stage>-<4 位 attempt>`（≤48） |
| `replay_id` | `QCR-<tradeDate yyyyMMdd>-<8hex>`（21） |
| `action_type` | `RULE_RUN` / `DECISION_CREATE` / `AUTO_CONFIRM` / `ORDER_CREATE` / `EVALUATION` |
| `subject_key` | 见 §2.4（laneKey / decisionId / `decisionId\|code` / experimentId） |
| 系统操作者 | `system:a3-daily`（步骤写）；`system:a3-auto-confirm`（确认）；`triggered_by`=调用者（X-User-Name / CLI operator） |
| 时区/时间 | 一律 `ZoneId.of("Asia/Shanghai")` + 注入的 `Clock`（`MarketClockConfig.marketClock()`；测试 @Primary 固定）；`LocalDateTime` 在 DB `datetime(3)`（无时区）；JSON 输出 ISO-8601 带 +08:00 |
| 开盘时刻 | `LocalTime.of(9,30)`（A 股开盘；同 PHASE3-01 trade_time=09:30；日历无时刻列，不引入别的时刻） |
| canonical JSON | 复用 `com.hakira.ledger.quant.research.r2.support.R2CanonicalJson.canonical(...)`（键升序、无空白、十进制规范化）；`definition_hash`/`manifest_hash`/`request_hash` 均 SHA-256 hex（64） |
| HTTP 客户端 | Spring `RestTemplate`（或 `RestClient`），直连 `http://trade:9040` / `http://entry:9020`；connect 3s/read 30s（可配）；`X-User-Name`/`X-User-Roles` 仅内部固定头，不接受外部透传 |
| 权限 | 读 `QUANT_VIEW`；写 `QUANT_MANAGE` + `X-User-Name` 非空（`QuantPermission.require` / `DecisionSupport.requireOperator` 风格） |

---

## 二、数据模型（DDL）

### 2.1 总则

- 迁移 `file/phase47_automated_daily_run.sql`（Lead 已定；3-09 为 phase46）：首行注释 + `USE hakira_ledger;`（db-init 按 schema 替换）+ 5 个 `CREATE TABLE IF NOT EXISTS`；无 ALTER、无 seed、无存储过程/触发器、无 DROP。登记 `scripts/db-init.sh`（phase45 后）与 `docs/conventions/目录约定.md`（Lead）。
- 所有表 `ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci`、时间 `datetime(3)`、JSON 列按项目惯例；无外键；金额用 decimal 字符串；索引名唯一（库级必须唯一！不与其他表冲突）。**索引名**建议带表前缀 `idx_qdpd_*/idx_qdr_*/idx_qda_*/idx_qcr_*`，下文字段名即约束；实现时在 `information_schema.statistics` 核对唯一性。
- 幂等：脚本连跑两次无错、`SHOW TABLES` 有 5 新表、`SHOW INDEX` 有唯一键；跑前/跑后旧表行数（如 `quant_decision`、`trade_order`、`quant_pipeline_run`）不变；临时 schema 可用 `sed 's/USE hakira_ledger/USE .../'` 验证（沿用 phase43/45 做法）。

### 2.2 `quant_daily_pipeline_def`

```sql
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
```

- `version_no`：每次 `PUT` 只要实际变更（名称/定义/状态）就 +1（可用 `definition_hash` 未变时不变更定义；简单起见任何 PUT 都 +1，测试按此）；`definition_hash` 只对 `definition_json` 的 canonical 求 SHA-256。
- `definition_json` 结构/校验见 `1.4、`3.1；无 seed（默认 ID 由调用者提供或服务生成；不存在默认定义）。

### 2.3 `quant_daily_run`

```sql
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
    trigger_source                 varchar(16)  NOT NULL DEFAULT 'MANUAL' COMMENT 'MANUAL/API/SCHEDULE',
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
```

- 约束/语义：`run_mode=NORMAL` → `run_seq=0`、`ledger_pipeline_definition_id=pipeline_definition_id`；`run_mode=BACKFILL` → 每次新 run `run_seq = COALESCE(MAX(run_seq),0)+1`（同 def/T、backfill）、ledger id=`P3_A3_BACKFILL:<daily_run_id>`。`request_id` 可为 NULL（多 NULL 允许）；同 `request_id` 只能出现一次（同 id 同 hash 复用）。
- `definition_snapshot_json`：仅 `definition_json`（不含 def 元数据），与 `definition_hash` 对应；`pipeline_def_version` 记版本。重跑/续跑不重新读 def 的 definition_json（用快照中的 lanes）。
- `current_stage` 更新时机：每次创建 attempt 时写 stage；失败时写失败 stage；后续成功不强制改（可以保留最后 stage）。查询接口用它显示/判定 retry 起点。
- `trigger_source`：`MANUAL`（人来 CLI/API）/ `SCHEDULE`（tick 建/推进）；`triggered_by`：请求 operator 或 tick 的 operator（见 §9.2）。`request_hash = SHA-256(canonical({pipelineDefinitionId, tradeDate, runMode, backfillReason}))`（backfillReason 为空统一 null）。
- 时间：`data_cutoff`/`formal_deadline_at` 在 GUARD 冻结（首次非空即保留；若重试且为 null 才补算）；`started_at` 首个 attempt 时；`finished_at` 只在终态（FAILED/SKIPPED/CANCELLED/EXPIRED/SUCCESS）写；WAITING 期间为空；恢复 RUNNING 时清 `finished_at`/`waiting_reason`。
- `confirmationWindowClosed` 非存储列：读接口 = `status=WAITING_CONFIRMATION && now > formal_deadline_at`（除非读前 tick 已置 EXPIRED）。

### 2.4 `quant_daily_action`

```sql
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
```

- `subject_key` 约定：`RULE_RUN` = laneKey；`DECISION_CREATE` = laneKey；`AUTO_CONFIRM` = decisionId；`ORDER_CREATE` = `<decisionId>|<code>`（本设计只有 BUY，side 不入 key）；`EVALUATION` = experimentId。长度 ≤ 160（decisionId 40 + 1 + code 16 远小于）。实现不要把 null 拼成 "null"。
- 状态语义/写入时机见 §6.4。`RUNNING` 仅用于 `ORDER_CREATE` 的跨服务预约（quant 侧动作在同事务提交，不持久化 RUNNING）。`adopted=1` 表示该动作不是本次创建的产物（例如已有手工订单/旧 SUCCESS 被收养）；重试读取既有 SUCCESS 不计新 adopted。
- `detail_json`：固定 schema 见 §4 各 stage / §6.4；长度控制（≤~4KB/条），不要把整份报告塞入。`attempt_id` = 最近一次触达该 action 的 attempt；旧 attempt 的 metrics 仍保留每次汇总。
- 对 SKIPPED（业务）与 FAILED（基础设施/未知）的区分和 error_code 表见 §7.1；`error_code` 非空时 `error_msg` 简要。

### 2.5 `quant_daily_experiment_stop`

```sql
CREATE TABLE IF NOT EXISTS quant_daily_experiment_stop (
    experiment_id  varchar(48) NOT NULL,
    stopped_at     datetime(3) NOT NULL,
    report_id      varchar(48) NOT NULL,
    report_hash    char(64)    NOT NULL,
    triggered_json json        NULL COMMENT 'stopping.triggered[] 原样',
    created_at     datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (experiment_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='PHASE3-10 A3 实验停止闸（derived from 3-09 report; INSERT IGNORE 不改）';
```

- 只在 EVALUATION 成功且 `stopping.fired=true` 时 `INSERT IGNORE`；已有行不覆盖（首次触发报告保留）。**派生状态**，3-09 报告仍是权威；闸门读取时同时查 `quant_evaluation_report` 的 `stopping_json.fired=true`（§6.3），防绕过。
- 其他表不存 triggered 细节；`triggered_json` 存 3-09 `stopping.triggered` 数组（如 `["STOP_IF_DRAWDOWN_EXCEEDS"]`）。

### 2.6 `quant_chain_replay`

```sql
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
```

- 只 INSERT（INSERT IGNORE 由唯一键兜底），不 UPDATE/DELETE；`manifest_json` 不含易变字段（见 §7.4）；`valid = issues 为空`；`issues_json` 与 manifest.issues 一致（查询方便）；`created_by` = 触发 CHAIN_VERIFY/verify 的 system/人工 operator。
- 幂等查询：`SELECT replay_id, valid, ... FROM quant_chain_replay WHERE daily_run_id=? AND manifest_hash=?` → 存在则复用（不写 audit 第二次），`reused=true`（响应层，不入表）。`replay_id` 用服务 `IdGeneratorUtil` 生成并保证与 hash 一致；`manifest_hash` 冲突（并发时）重读。

### 2.7 复用 `quant_pipeline_run` / `_attempt` 的映射（不改结构）

- `pipeline_definition_id = daily_run.ledger_pipeline_definition_id`；`trade_date=T`；`stage` ∈ `STAGES_NORMAL` / `STAGES_BACKFILL`；`run_key = ledger|T|stage`；`run_id`/`attempt_id` 见 §1.4；`run_mode = daily_run.run_mode`；`triggered_by` = 当前调用 operator（供 UI 显示「谁触发」）；`data_cutoff = attempt startedAt`（本地时钟，Clock）。
- `quant_pipeline_run.attempt` = 最新 attempt 号；`current_attempt_id` 指向最新；`status` 与 attempt 状态同步（与 B3/R2 风格一致，终态不回退）。
- **A3 不写** `input_snapshot_ids` / `output_snapshot_id`（置 NULL）；所有引用放 `metrics_json` 与 `quant_daily_action`（不改 B0 只读接口的语义）。`metrics_json` 固定 schema：

```json
{
  "schemaVersion": "a3-attempt-v1",
  "stage": "ORDER_CREATE",
  "engineVersion": "A3_ORCH_V1",
  "tradeDate": "2026-12-28",
  "runId": "QPR-20261228-a1b2c3d4-ORDER_CREATE",
  "attempt": 1,
  "attemptId": "QPA-20261228-a1b2c3d4-ORDER_CREATE-0001",
  "durationMs": 123,
  "counts": { "created": 3, "adopted": 1, "skipped": 1, "failed": 0, "pendingConfirmation": 2 },
  "inputs": { "stateBefore": "..." },
  "outputs": { "decisionIds": ["QD-..."], "reportIds": ["EV-..."], "replayId": null },
  "warnings": [],
  "knownLimitations": ["LEGACY_RULE_MEMBERS_NOT_PIT", "LEGACY_RULE_DEFINITION_NOT_HISTORIZED"]
}
```

  各 stage 专属键：
  - `GUARD`: `executionDate, formalDeadlineAt, barCount, minBarRows, b0:{pipelineDefinitionId,stage,runId,attemptId,status}, b3:[{stage,runId,attemptId,status,errorCode}], lanesValid`.
  - `EXECUTE_ORDERS`: `filledCount,rejectedCount,skippedCount,expiredCount,resultDigest`.
  - `REVIEW`: `candidateCount,readyCount,reviewedCount,alreadyReviewedCount,notReadyCount,notReadyByBlocker`.
  - `METRIC`: `industries:[{industryCode,universeSize,codesWithMetrics,valueRows}]`.
  - `RULE_RUN`: `lanes:[{laneKey,runId,ruleId,ruleVersion,industryCode,universeSize,hitCount}]`, `actionSummary`.
  - `DECISION_CREATE`: `decisions:[{laneKey,decisionId,status}], skipped:[{laneKey,reason}], pendingConfirmation, actionSummary`.
  - `AUTO_CONFIRM`: `mode, consideredCount, autoConfirmedCount, ineligibleByReason, pendingConfirmation, actionSummary`.
  - `ORDER_CREATE`: `createdCount, adoptedCount, rejectedCount, skippedCount, pendingConfirmation, decisionsWithOrders, actionSummary`.
  - `EVALUATION`: `experimentCount, reportCount, reusedCount, failedCount, reports:[{experimentId,reportId,reportHash,conclusionLevel,sampleStatus,verdict,stoppingFired,reused}], stoppedExperiments`.
  - `ANCHOR`: `verifyBefore{unanchoredVouchers,unanchoredAuditEvents}, anchors:[{blockHeight,recordCount}], verifyAfter{valid,chainValid,mismatchedVouchers,mismatchedAudit,mismatchedPeriods}, reconcile{...}, noop`.
  - `CHAIN_VERIFY`: `replayId, manifestHash, valid, issueCount, issueCountByCode, counts`.
- 旧的 attempt `metrics_json` 在终态后不改；重试会产生新 attempt 的行，旧行保留。

### 2.8 迁移/回滚/验证（计划命令）

```bash
# 临时 schema 验证（实现后；不在本轮执行）：
sch="a3_ddl_test_$(date +%s)"
docker exec -i hakira_ledger_mysql mysql -uroot -proot -e "CREATE DATABASE $sch CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci"
sed "s/USE hakira_ledger;/USE $sch;/" file/phase47_automated_daily_run.sql | docker exec -i hakira_ledger_mysql mysql -uroot -proot
sed "s/USE hakira_ledger;/USE $sch;/" file/phase47_automated_daily_run.sql | docker exec -i hakira_ledger_mysql mysql -uroot -proot
docker exec -i hakira_ledger_mysql mysql -uroot -proot -N -e "SELECT table_name FROM information_schema.tables WHERE table_schema='$sch' ORDER BY 1"
docker exec -i hakira_ledger_mysql mysql -uroot -proot -e "DROP DATABASE $sch"
```

- 期望：2 次无错；5 张表；`SHOW INDEX` 含上述唯一键；旧 db 表数量/旧关键表行数不变（只读前后 `COUNT(*)` 对拍）。回滚：停 cron/API；不自动 DROP；清理需备份+用户确认（与既有约定一致）。

---


## 三、控制面：定义、锁、attempt 与状态机（实现级）

### 3.1 日跑定义（`DailyPipelineDefService`）

**创建/更新校验（保存时任何一项失败 → 1000 + 稳定 code）：**

1. `pipelineDefinitionId` 省略时生成 `P3_A3_<8 位大写 hex>`；否则必须匹配 `^P3_A3_[A-Z0-9_]{2,57}$`（`DAILY_PIPELINE_INVALID`）。不得以 `P3_A3_BACKFILL:` 开头/含 `:`（保留）。`pipelineName` 1..128。
2. `definition` 必须为 JSON 对象；`schemaVersion == "a3-daily-def-v1"`；仅允许键 `schemaVersion, lanes, dataReadiness`（未知键 1000 `DAILY_PIPELINE_INVALID`）。
3. `lanes` 数组 1..20；每条仅允许键 `laneKey, ruleId, accountId, portfolioId, totalBudget, maxItems, exitPolicy, experimentId, note, enabled`：
   - `laneKey` `^[A-Za-z0-9_.-]{1,32}$` 且同定义唯一；`ruleId` 必须在 `quant_rule` 存在（只读查询；不存在 → 1000 `RULE_NOT_FOUND`）；`accountId` 在 `trade_account` 存在；`portfolioId` 在 `portfolio` 存在且 `account_id=accountId`（**只读** SQL）；`totalBudget` 必须是正数（字符串 2 位小数规范或数值正规化）、≤ 999999999999.99 与列一致；`maxItems` 1..100（缺省 10）；`exitPolicy` 为 null 或对象（透传 A2 默认，不在此重新定义）；`experimentId` null 或 1..40 字符（可不存在，运行期检查）；`note` null 或 ≤1000 字；`enabled` 必须布尔（缺省 true）。
   - 至少 1 条 `enabled=true`（否则 1000 `NO_ACTIVE_LANES`）。
4. `dataReadiness`：`minBarRows` 整数 ≥1（缺省 1；上限可宽松）、`requireB0DailyClose`/`requireB3Daily` 布尔（缺省 true）；只允许这 3 键。
5. 规范化：用 `R2CanonicalJson.canonical`（键升序、无空白）计算 `definition_hash = sha256Hex(canonical(definitionJson))`。`definition_json` 原样按规范化 JSON 入库（保留数值字符串语义）。读回时 `definitionJson` 可直接返回对象。
6. 写 `quant_daily_pipeline_def`（`version_no=1` 创建；PUT 时 `version_no+1`）并写 `audit_log`：`A3_PIPELINE_CREATED` / `A3_PIPELINE_UPDATED`（`entity_type='DAILY_PIPELINE'`，`entity_id=pipelineDefinitionId`）。`PUT` 可选字段 `pipelineName/definition/status`；缺省保持原值；至少提供一个。`status` 只能 ACTIVE/PAUSED。PUT 一律重新校验完整 definition（若未提供则用原 definition）。更新后，**既有 daily_run 快照不再变化**；下一次新建 run 使用新定义。`pipelineDefinitionId` 不可改。
7. 读取：`GET /pipelines` 按 `created_at DESC`；detail 返回 `definitionJson`、`definitionHash`、`versionNo`、`status`、`updatedBy/At`。不存在 → 1000 `DAILY_PIPELINE_NOT_FOUND`。

**冻结快照**：新建 daily_run 时从 def 取 `definition_json` 写入 `definition_snapshot_json`、`definition_hash`、`pipeline_def_version`；后续阶段**只**读快照里的 lanes/dataReadiness（不回查 def 变更）；定义更新不影响进行中的 run。暂停只阻止新 run（`ensure&advance` 对已有 run 不查 def.status）。

### 3.2 `ensureAndAdvance`（`POST /quant/automation/daily-runs` 的内部步骤）

```text
advance(req, operator, triggerSource):
  validateReq: tradeDate yyyy-MM-dd; pipelineDefinitionId exists & ACTIVE; runMode ∈ {NORMAL,BACKFILL};
               BACKFILL → backfillReason 1..500; requestId ≤64; request_hash 计算
  if requestId != null:
     row = SELECT * FROM quant_daily_run WHERE request_id=?
     if row != null: if row.request_hash != reqHash → 1000 REQUEST_ID_CONFLICT; else return detail(row)   // 不再推进
  lock = A3Lock.acquire("hakira:a3:" + sha256(pipelineDefinitionId+"|"+T)[:16])   // 0 等待
  if !lock.ok: throw 1000 DAILY_RUN_LOCK_BUSY
  try:
    if runMode==NORMAL:
       run = find(pipelineDefinitionId, T, "NORMAL", 0)
       if run == null: run = createRun(...); // snapshot; status=PENDING; triggerSource
    else:
       seq = COALESCE(MAX(run_seq),0)+1 for (def,T,'BACKFILL'); run = createRun(seq)
    // requestId 唯一兜底：insert run; DuplicateKey on uk_qdr_request → re-read + hash check
    reconcileOrphans(run.ledger_pipeline_definition_id, run.trade_date)   // 见 §3.3
    reload(run)
    if run.status == PENDING or RUNNING:
        # RUNNING 说明上次崩溃（持锁说明无活进程）；orphan cleanup 后继续
        for stage in stageList(run.run_mode) starting at firstNeedingAttempt(run):
            executeStage(run, stage, operator, triggerSource)   // 见 §3.4
            if stage ended FAILED → finalize daily FAILED; return detail
            if stage ended SKIPPED (GUARD only) → daily SKIPPED; return detail
        finalizeDailyStatus(run); return detail
    elif run.status == WAITING_CONFIRMATION:
        if now > run.formal_deadline_at:
            set EXPIRED + waiting_reason=CONFIRMATION_DEADLINE_PASSED + finished_at=now; audit; return
        // v1.2：必须先判 actionable（不是先判 pending==0）：
        if hasActionableNewConfirmation(run):             // confirmed、尚无 ORDER_CREATE action、now<=deadline
            executeStage(run, "ORDER_CREATE", operator, triggerSource)   // 只对 ORDER_CREATE 新 attempt
            if FAILED → daily FAILED; return
            // 后续若 latest attempt 已 SUCCESS/SKIPPED → 不新建 attempt（复用原 attempt/action，见下方说明）
            for stage in ["EVALUATION", "ANCHOR", "CHAIN_VERIFY"]:
                if latestAttemptStatus(run, stage) not in (SUCCESS, SKIPPED):
                    executeStage(run, stage, operator, triggerSource)
                    if FAILED → daily FAILED; return
            finalizeDailyStatus(run); return
        pending = countPendingDraft(run)                  // 见 §3.4
        if pending == 0: set SUCCESS + finished_at=now; audit; return
        else: return detail(run)                          // 仍有 DRAFT 且无可动作新确认 → no-op
    elif run.status == FAILED: return detail(run)        // 不自动 retry
    else: return detail(run)                              // SUCCESS/SKIPPED/CANCELLED/EXPIRED → no-op
  finally: release lock
```

- `firstNeedingAttempt(run)` = 按 `stageList(run.run_mode)` 顺序，取第一个「无 latest attempt 或 latest attempt 非 SUCCESS/SKIPPED」的 stage。对 `RUNNING` 的 run 崩溃恢复时，孤儿已被置 `FAILED ORPHANED_ATTEMPT`，因此该 stage 的 latest 变为 FAILED，落入此逻辑创建 **新 attempt**（非重写）。
- `hasActionableNewConfirmation(run)` 例如：
  `EXISTS(decisions produced by this run's DECISION_CREATE SUCCESS actions, d.status='CONFIRMED', 且本 run 的 ORDER_CREATE action 中不存在 subject_key LIKE CONCAT(d.decision_id,'|%') 的行)`；可按决策批量查询后判断。仅当 `now ≤ formal_deadline_at`。
- **v1.2 修正（pending=0 但有新确认）：** 必须先 `hasActionableNewConfirmation` 再 `pending==0`：默认 OFF 的初始 run（全部 DRAFT、全 stage 已跑完 → WAITING）在人工全部 confirm 后，pending==0 但仍存在本 run 的新确认且尚无 ORDER_CREATE action，此时必须继续建单，不能置 SUCCESS 跳过。符合 `pending=0 且 actionable 为真` → 执行 `ORDER_CREATE` 新 attempt；无 actionable 且无 DRAFT 才 SUCCESS；有 DRAFT 且无 actionable → no-op 等待。
- **成功阶段不重做（避免重复 attempt）：** 初始 run 在 WAITING 前已把 ORDER_CREATE/EVALUATION/ANCHOR/CHAIN_VERIFY 跑完（latest attempt SUCCESS）。v1.2 续跑**只给 ORDER_CREATE 建新 attempt**；`EVALUATION`/`ANCHOR`/`CHAIN_VERIFY` 的 latest attempt 已是 SUCCESS，保持原 attempt（**不新建 attempt**），EVALUATION 的 action 仍为 SUCCESS、不重调 3-09；ANCHOR 不重复；CHAIN_VERIFY 保留初次 SUCCESS 时的 manifest 快照（需要反映新建订单时通过 `POST .../verify` 只读重算并追加 replay，不新建 stage attempt）。只有后序 stage 不是 SUCCESS/SKIPPED 时才补跑。
- **并发幂等**：`request_id` 唯一约束在并发下兜底；若插入冲突 → 重读 → hash 比对；同一自然日同 def 并发 → 只有一个进程能拿锁，另一个 1000 `DAILY_RUN_LOCK_BUSY`（不建 attempt）。
- **No autopilot retry**：`FAILED` 状态只有 `retry` 能推进；`tick` 不把 FAILED 当 start。
- `triggerSource`：POST `daily-runs` 经 `X-…` 进来记 `MANUAL`（或由 `tick` 记 `SCHEDULE`）；写 `audit_log`：`A3_DAILY_RUN_STARTED`（新建时）/`A3_DAILY_RUN_COMPLETED`/`A3_DAILY_RUN_FAILED` 等（§3.4）。


### 3.3 MySQL 命名锁、孤儿收口与持锁协议（`A3Lock`）

- **锁名**：`"hakira:a3:" + lower(hex(sha256(pipelineDefinitionId + "|" + tradeDate)))[0:16]` → 总 25 字符（MySQL GET_LOCK 上限 64）。同一 `(pipelineDefinitionId, tradeDate)` 的 NORMAL 与 BACKFILL 共用一把（同一日不允许两模式同时写链）。不同 def/date 不互相阻塞。
- **拿锁**：用独立 **非池化** JDBC 连接（`DriverManager.getConnection(url,user,password)`；不要用应用 Hikari 连接池，避免归还连接后锁意外保留/连接复用边界）；`SELECT GET_LOCK(?, 0)` 返回 1 才算成功（0 → `DAILY_RUN_LOCK_BUSY`，不捕获取锁异常为成功）。连接 `autoCommit=true` 即可；**不得**把该连接用于业务 SQL。
- **持锁**：整个 `advance/retry/tick` 内该 run 的所有阶段（包含 HTTP 调用）都在锁内顺序执行；写前可用 `SELECT IS_USED_LOCK(?) = CONNECTION_ID()` 复核（1=仍是本连接）。在 `finally` 中 `SELECT RELEASE_LOCK(?)` 并 `close()`；进程死/连接断 MySQL 自动释放。锁忙不建 attempt/不改行（响应 1000，CLI 3）。
- **孤儿收口**（拿锁后、新 attempt 前，只针对本次 `ledger_pipeline_definition_id + trade_date`）：
  ```sql
  SELECT a.attempt_id, a.run_id, r.current_attempt_id, r.status
  FROM quant_pipeline_run_attempt a JOIN quant_pipeline_run r ON r.run_id=a.run_id
  WHERE r.pipeline_definition_id=? AND r.trade_date=? AND a.status='RUNNING' FOR UPDATE;

  UPDATE quant_pipeline_run_attempt SET status='FAILED', error_code='ORPHANED_ATTEMPT',
         error_msg='previous A3 process lost lock/connection; finalized on next lock acquisition',
         finished_at=NOW(3) WHERE attempt_id=? AND status='RUNNING';
  -- 若孤儿是其逻辑 run 的 current_attempt_id：把该 run 头 status 置 FAILED（不改其 metrics/输出）
  UPDATE quant_pipeline_run SET status='FAILED', updated_at=NOW(3)
  WHERE run_id=? AND current_attempt_id=? AND status='RUNNING';
  ```
  之后 `reload`：若 daily_run.status=RUNNING 且存在 failed（孤儿）stage → 走「重启续跑」路径（§3.2），以新 attempt 重试该 stage（不把孤儿 attempt 当成功/不改它的 metrics）。若 daily_run 早已终态则不做。
- **不建锁表**（沿用 B3/R2），不手工清锁；不删/不重写旧 attempt 的 metrics/输出；`ORPHANED_ATTEMPT` 是唯一允许把 RUNNING 改为 FAILED 的终态写入。
- **超时**：GET_LOCK 立即 0 返回（不等待），HTTP 有 connect/read timeout；无无限等待。

### 3.4 Stage attempt 引擎与状态机（`DailyRunService` / `DailyStageExecutor`）

**stage 处理顺序（每次 attempt）：**

1. 校验应开始该 stage（前一 stage SUCCESS/SKIPPED；run_mode 的 stageList 内）。若不应执行 → 跳过（不建 attempt）。
2. 事务 A：`SELECT ... FOR UPDATE` 该 `daily_run` 行（防同时读），确认状态为 `PENDING/RUNNING`；新建 attempt：**先取 run 头最新 attempt 号 + 1**；`INSERT quant_pipeline_run_attempt(attempt_id,run_id,attempt,status='RUNNING',started_at=NOW(3),data_cutoff=?,triggered_by=?)`；若逻辑 run 不存在则先按 `run_id`/`run_key` 插入（PENDING→）；`UPDATE quant_pipeline_run SET status='RUNNING', attempt=?, current_attempt_id=?, run_mode=?, data_cutoff=?, triggered_by=?, updated_at=NOW(3)`。`daily_run`：`status=RUNNING, current_stage=stage, waiting_reason=NULL, finished_at=NULL, started_at=COALESCE(started_at, now)`。提交。
3. 执行 stage handler（§4）：返回 `StageOutcome{status∈SUCCESS/FAILED/SKIPPED, errorCode, errorMsg, metrics, outputs?}`。handler 内对 action 的写入各自独立事务（§4/§6.4）；远程调用不放在 DB 事务内（避免长事务），只有 quant 同库动作的 action+effect 同事务。
4. 事务 B：写 attempt 终态（`status, finished_at=NOW(3), metrics_json, error_code/error_msg`）；`UPDATE quant_pipeline_run SET status=?（仅当 current_attempt_id 仍是本 attempt）`；写 `daily_run.current_stage=stage`；写 `audit_log`（成功/失败/跳过；detail ≤500 字）；若 stage FAILED → `daily_run.status='FAILED', finished_at=NOW(3)`；若 SKIPPED（仅 GUARD）→ `daily_run.status='SKIPPED', finished_at=NOW(3)`；若 SUCCESS 且还有下一 stage → 返回 RUNNING；若最后一个 stage → 调用 `finalizeDailyStatus`（同一事务内）。提交。
5. 继续下一 stage，或返回。

**`finalizeDailyStatus(run)`（所有 stage SUCCESS 之后）：**

- BACKFILL：`status=SUCCESS, waiting_reason=NULL, finished_at=NOW(3)`（backfill 的 DRAFT 不进入等待确认语义）。
- NORMAL：
  - `pending = countPendingDraft(run)`（SQL：本 run 的 `DECISION_CREATE SUCCESS` action→`quant_decision` 且 `status='DRAFT'`）。
  - `expiredSkip` = count of AUTO_CONFIRM/ORDER_CREATE actions with `error_code='FORMAL_WINDOW_CLOSED'`（本次 run）`> 0`。
  - 若 `now > formal_deadline_at` 且（`pending>0` 或 `expiredSkip>0`）：`status=EXPIRED, waiting_reason='CONFIRMATION_DEADLINE_PASSED', finished_at=NOW(3)`。
  - 否则若 `pending>0`：`status=WAITING_CONFIRMATION, waiting_reason='PENDING_HUMAN_CONFIRMATION'`，`finished_at=NULL`。
  - 否则：`status=SUCCESS, finished_at=NOW(3)`, waiting_reason=NULL。
- 在 `audit_log` 写 `A3_DAILY_RUN_COMPLETED`/`A3_DAILY_RUN_FAILED`（try 一次即可；不把 audit 失败当业务失败——按项目既有决定，可容忍 audit 写入失败时 log）。**注意**：写 `daily_run` 与 `audit` 尽量同事务；若实现限制，audit 在终态写后补写并 log。

**`cancel`：** 持锁后 `SELECT ... FOR UPDATE`；仅 `PENDING/WAITING_CONFIRMATION/EXPIRED/FAILED`；置 `status='CANCELLED', waiting_reason='CANCELLED_BY_OPERATOR', finished_at=NOW(3), current_stage 不变`；写 `A3_DAILY_RUN_CANCELLED`（detail: reason, priorStatus）。`RUNNING`（无锁）→ 先收口孤儿？取消正在运行不可行（有锁会被 DAILY_RUN_LOCK_BUSY）；无锁的 RUNNING 说明崩溃，可收口后取消（或返回 invalid state）。建议：`cancel` 不改变任何 stage attempt/action/业务行；`SUCCESS` 已完成的 run 取消返回 1000 `DAILY_RUN_INVALID_STATE`（避免误解）；`CANCELLED` 再次取消 1000。

**`retry`：** 仅 `FAILED`（或崩溃 `RUNNING` 经收口后视作可续）；持锁→收口孤儿→确认状态；`stage = daily_run.current_stage`（若为空或不在 stageList → 取 firstNeedingAttempt）；`daily_run.status='RUNNING', finished_at=NULL, waiting_reason=NULL`；新建 attempt 执行 `stage` 及后续 stage 的新 attempt（前面 SUCCESS stage 不动）；成功则 `finalizeDailyStatus`。写 `A3_DAILY_RUN_RETRIED` audit（detail 含 fromStage, prior errorCode, attempt）。若 `current_stage` 是 GUARD → 重跑 GUARD。**回到 past date 的 retry**：GUARD 可能通过（数据旧），但后续 DECISION_CREATE 因 `T!=today` FAILED `NON_BACKFILL_DATE_CHANGED`；正确路径是新建 BACKFILL，文档说明。

**`verify`：** 持锁（可选：非 RUNNING 可直接）→ 调 `DailyReplayService.verify(run, operator)` 计算 manifest；写 `quant_chain_replay` 若新 hash（复用否则），写 `audit_log` `A3_DAILY_RUN_VERIFIED`（detail: replayId、valid、issueCount、reused）；**不改** daily_run/attempt 状态；返回 replay 摘要+manifest。若 run 是 RUNNING（有人在跑）→ 1000 `DAILY_RUN_LOCK_BUSY` 或 `DAILY_RUN_RUNNING`。

**`tick`（v1.1 修正）：** `DailyTickService.tick(pipelineDefinitionId?, operator)`：
```text
now = LocalDateTime.now(clock); today = now.toLocalDate()
results = []
1) 过期：SELECT daily_run WHERE status='WAITING_CONFIRMATION' AND formal_deadline_at < now
        → 逐条（加锁）置 EXPIRED + audit；results add {pipeline, outcome:"EXPIRED", dailyRunId}
2) defs = ACTIVE（或指定 1 个）
3) for def in defs (deterministic by id):
     3a) 该 def 的未终态 run（所有 trade_date，不只 today）：
         - status in PENDING/RUNNING → 确保锁后 ensureAndAdvance({def, tradeDate=run.trade_date, NORMAL}, "SCHEDULE")
                                          （孤儿收口→续跑）
         - status=WAITING_CONFIRMATION（now<=deadline）→ 先判 hasActionableNewConfirmation：
                 有 → 只对 ORDER_CREATE 新 attempt 续跑（后续已 SUCCESS 的 stage 不新建 attempt）；
                 否则若 pending==0 → SUCCESS；
                 否则 no-op
         - FAILED/SUCCESS/SKIPPED/CANCELLED/EXPIRED → no-op（FAILED 不自动 retry）
     3b) 若无 (def, today, NORMAL) 的 run，且 today 是该日历时开市日：
           若 readinessPrecheck(def, today) 通过 → ensureAndAdvance(create + advance)
           否则 results add {pipelineDefinitionId, outcome:"NOOP", reason:"NOT_READY", detail}
         若 today 非开市/不在覆盖 → results add {pipelineDefinitionId, outcome:"NOOP", reason:"NOT_TRADING_DAY"/"CALENDAR_NOT_COVERED"}
         若今天已有 run → 由 3a 处理（不新建）
  return {asOf: now, results}
```
- **v1.1 修正点 1（避免早盘建 FAILED run）**：`tick` 只在 `readinessPrecheck` 通过时创建 today 的 NORMAL run；预检为只读、与 GUARD 同条件（calendar 开市 + next trading day、barCount≥minBarRows、requireB0/B3 的前置账本可接受、enabled lanes 非空）；不通过则 no-op `NOT_READY`（不建 attempt、不写 daily_run；不产生 FAILED）。这样 00:00–09:30 的 tick 不会在盘前数据未到时创建 FAILED run，从而不会挡住收盘后的正式日跑。
- **v1.1 修正点 2（跨日 WAITING 续跑）**：`tick` 扫描所有未终态 run（含前一交易日 T 的 `WAITING_CONFIRMATION`），这样 T+1 00:00–09:30 人工确认后，下一次 tick 会自动对 `ORDER_CREATE` 新建 attempt 续跑 T 的 run（已 SUCCESS 的 `EVALUATION`/`ANCHOR`/`CHAIN_VERIFY` 不新建 attempt）；过期仍统一在 step 1 处理。`ensureAndAdvance` 对 `WAITING` 仍只在有可动作新确认时进新 attempt。
- `isOpenTradingDayCovered(today)`：同 GUARD 的覆盖感知语义（today 在覆盖内且 is_open=1 才 true）；today > max(calendar) → false（reason `CALENDAR_NOT_COVERED`）；留待运维同步日历。`tick` 不自动补日历。
- `tick` **不**自动调用 `bigdata-ops/b3-ops`/采集；不自动 `retry` `FAILED`；不复活 `CANCELLED/EXPIRED`；不为历史日建 BACKFILL。
- `tick` 的 `trigger_source=SCHEDULE`；`triggered_by` 来自请求 `X-User-Name`（推荐 `system:a3-tick`）。结果只是本次操作摘要，不落新账本（daily_run/attempt 仍是唯一记录）。
- `readinessPrecheck` 必须在持锁前/在 tick 内纯只读实现（不能写 attempt）；若预检与 `GUARD` 共享同一 `GuardChecks` 纯函数最佳（避免口径漂移）。

### 3.5 事务边界、错误与幂等处理（实现约定）

- **事务工具**：Spring `TransactionTemplate` 或 `@Transactional` 的独立 service；**不要**在同一个 Bean 内自调用带 `@Transactional` 方法（用 `DailyActionTxService`/`DailyRunTxService` 分开 Bean）。quant 侧 `action + effect` 在**一个**事务内（`RULE_RUN`/`DECISION_CREATE`/`AUTO_CONFIRM`）；这样崩溃时两者一起回滚，不留“有结果无 action”。
- **远程调用**（EXECUTE_ORDERS / ANCHOR / EVAL 内的 3-09 service? evals 同进程）不在 DB 事务中：先读/准备 → HTTP call → 再写 action（ORDER_CREATE 是预约 RUNNING→HTTP→SUCCESS）。其他 stage 的 metric/rule/decision action 用事务。EVALUATION 的 `generate` 自有事务；成功后在独立事务里 upsert action；重试先用 `requestId/reportHash` 幂等返回。
- **异常分类**：`BizException`（resultCode=1, errorCode=1000）在 stage 内按 §7.1 映射：预期业务 → SKIPPED 或计数（不 fail stage）；其它业务拒绝 → FAILED（error_code 可来自 `errorInfo` 的稳定前缀，若无用通用 `*_REJECTED`）。网络 IO/超时/HTTP 5xx/解析失败 → FAILED `UPSTREAM_*`。**不要**吞掉异常；FAILED 必须写 attempt error_code/error_msg 并返回 daily FAILED。
- **重试幂等**：重试时先为本 stage 已存在的 action 做 `resumeAction`（§6.4）；action `SUCCESS/SKIPPED` 复用；`RUNNING`（仅 ORDER）先探测；`FAILED` 重做；其他 stage 的副作用是领域幂等（execute/review/metric/eval/anchor）。成功 stage 不重跑。
- **返回语义**：`POST /daily-runs` 等写接口在「业务流已处理」时 HTTP 200 + `Result.resultCode=0` + detail（即使 daily_run.status=FAILED）；只有请求校验失败/锁忙/状态不合法/不存在才 1000（resultCode=1）。CLI 按 detail 的 status 映射退出码。
- **不把旧 attempt 的 `metrics_json` 覆写**：终态后的 UPDATE 仅限 operator 审计字段? 没有；只有孤儿 `RUNNING→FAILED` 可改 `status/finished/error_code/msg`。
- **daily_run 头更新**：所有对头状态的写都要 `WHERE daily_run_id=? AND status IN (...)` 的条件更新或事务内 `FOR UPDATE`，避免晚到写覆盖终态。重试只允许当前 FAILED。并发由锁串行化。

---


## 四、阶段执行（实现级）

所有 stage 的 `StageOutcome` = `{status: SUCCESS|FAILED|SKIPPED, errorCode, errorMsg, metrics}`；事务与 attempt 生命周期见 §3.4。`metrics` 在公共键（`schemaVersion, stage, engineVersion, tradeDate, runId, attempt, attemptId, durationMs, counts, warnings, knownLimitations`）之外追加本节各 stage 的专属键（§2.7）。`operator` 为当前调用者（`triggered_by` 同值），实际写业务行的 operand 用系统操作者 `system:a3-daily`（自动确认 `system:a3-auto-confirm`）。

### 4.1 `GUARD`

**步骤（按序；遇错即停）：**

1. `T = daily_run.trade_date`；`today = LocalDate.now(clock)`。若 `T > today` → FAILED `TRADE_DATE_IN_FUTURE`。
2. 日历覆盖：`SELECT MAX(trade_date) FROM market_calendar`；若 `max == null || T > max` → FAILED `CALENDAR_NOT_COVERED`。
3. `SELECT is_open FROM market_calendar WHERE trade_date=T`：无行（且 T ≤ max，按 B3 覆盖语义=非开市日）或 `is_open != 1` → **SKIPPED** `NON_TRADING_DAY`（daily_run=SKIPPED，后续 stage 不建）；有下一交易日 `next = SELECT MIN(trade_date) FROM market_calendar WHERE trade_date > T AND is_open=1`，为空 → FAILED `NEXT_TRADING_DAY_MISSING`。
4. 行情就绪：`barCount = SELECT COUNT(*) FROM market_daily_bar WHERE trade_date=T`；若 `barCount < dataReadiness.minBarRows`（缺省 1）→ FAILED `MARKET_BAR_NOT_READY`（detail 带 barCount/minBarRows）。
5. 若 `run_mode=NORMAL`：按 §7.1 读 B0/B3 最新账本（B0 `P3_B0_DAILY_CLOSE/STREAM_DAILY_CLOSE` 必须 SUCCESS；B3 `AUDIT_FULL`/`RECONCILE_STREAM_BATCH` 必须 SUCCESS；`MARKET_QUALITY_SNAPSHOT` 为 SUCCESS 或 SKIPPED+`WATCH_SCOPE_EMPTY`）；不满足 → FAILED `PREREQ_B0_NOT_READY` / `PREREQ_B3_NOT_READY`（metrics 带各 stage 状态）；`requireB0DailyClose`/`requireB3Daily=false` 时跳过对应检查。BACKFILL 不做此检查。
6. lanes 校验（用 `definition_snapshot_json`）：enabled lanes 为空 → SKIPPED `NO_ACTIVE_LANES`；任一 lane 的 `ruleId` 不存在 → FAILED `LANE_PRECONDITION_FAILED`（laneKey/ruleId）；账户/组合已不存在或归属不符 → 同上（只读 SQL）。缺省字段补齐（maxItems=10）。
7. 冻结/复用：若 `execution_date==null` 写 `next`；若 `formal_deadline_at==null` 写 `LocalDateTime.of(next, LocalTime.of(9,30))`；若 `data_cutoff==null` 写 `now`（Clock）；重试且已非空则沿用（不因重跑改正式截止）。`current_stage` 已在 attempt 开始时写。
8. SUCCESS：metrics：`executionDate, formalDeadlineAt, barCount, minBarRows, b0:{...}, b3:[...], lanesValid`。

**关键 SQL：读 B0/B3 前置（只读）**

```sql
SELECT r.run_id, r.current_attempt_id, a.status, a.error_code
FROM quant_pipeline_run r
LEFT JOIN quant_pipeline_run_attempt a ON a.attempt_id = r.current_attempt_id
WHERE r.pipeline_definition_id = ? AND r.trade_date = ? AND r.stage = ?;
-- 调用方用 (pipeline_definition_id, trade_date, stage) 唯一键定位；无行/current_attempt_id NULL → NOT_READY
```

**错误码**：`TRADE_DATE_IN_FUTURE`、`CALENDAR_NOT_COVERED`、`NON_TRADING_DAY`（SKIP）、`NEXT_TRADING_DAY_MISSING`、`MARKET_BAR_NOT_READY`、`PREREQ_B0_NOT_READY`、`PREREQ_B3_NOT_READY`、`LANE_PRECONDITION_FAILED`、`NO_ACTIVE_LANES`（SKIP）。另见 §7.1。

### 4.2 `EXECUTE_ORDERS`

- 仅 NORMAL。调用 trade（内部直连）：
  `POST {tradeBaseUrl}/trade/orders/execute?tradeDate={T}`，无 body，header `X-User-Name: system:a3-daily`、`X-User-Roles: TRADE_ORDER`。**不传 accountId**（全账户日终执行；trade 对 NEXT_OPEN 只撮合 trade_date=T 的单，同日重复幂等）。参与率用 trade 缺省 0.10（不改 trade 默认）。
- 解析 `Result`：`resultCode != 0` 或 HTTP 非 2xx/超时 → FAILED `TRADE_EXECUTE_FAILED`（errorMsg=errorInfo/HTTP 摘要，截断 500）。
- 成功读 `data`：`filled[], rejected[], skipped[], expired[]` 与 4 个 `*Count`；metrics 记 4 计数 + `resultDigest`（canonical 的 id 排序后 SHA-256 或精简摘要）。不需要把每个对象落库（成交/凭证由 trade/entry 落）。
- 不改任何订单/成交表；失败重试安全：trade 的 `execute` 对同日重复执行按已成交数量/状态/参与率额度处理，不产生重复 fill/凭证。
- 重试是**新 attempt** 重调同一 API（无 action）；`execute` 的同日幂等是领域保证（PHASE3-01）。

### 4.3 `REVIEW`

- 仅 NORMAL。候选（只读 SQL；`:accountIds` = 快照里 `enabled=true` lanes 的 `account_id` 去重集合；空则不查）：
  ```sql
  SELECT d.decision_id
  FROM quant_decision d
  WHERE d.status='CONFIRMED'
    AND d.account_id IN (:accountIds)
    AND d.decision_date <= :T
    AND NOT EXISTS (SELECT 1 FROM quant_decision_review r WHERE r.decision_id=d.decision_id)
  ORDER BY d.decision_date ASC, d.decision_id ASC;
  ```
- 对每个候选：`precheck = decisionService.precheck(decisionId)`（只读）。若 `Boolean.TRUE.equals(precheck.canReview)`：
  - 构造 `QuantDecisionReviewRequest`：`reviewDate=T`；其余（exitReason/followUp/followUpNote）留空（由 review 服务按默认/凭据处理；不编造原因）。调用 `decisionService.review(decisionId, req, "system:a3-daily")`。
  - 若结构化结果显示 NOT_READY / ALREADY_REVIEWED → 对应计数，不 fail；成功 → `reviewedCount++`。
  - 若抛 BizException → 以异常文案记录/抛出 → stage FAILED `REVIEW_FAILED`。若返回 5xx/异常 → FAILED。
- 若 `canReview=false`：`notReadyCount++` 并按 `primaryBlocker` 计数（Aggregate map；不逐条存储）。**不算失败**。
- 无 action 表行（review 本身幂等，且候选过滤已排除有 review 的决策）。重试会重新选取候选；已 review 的被排除；ALREADY_REVIEWED 安全。
- metrics：`candidateCount, readyCount, reviewedCount, alreadyReviewedCount, notReadyCount, notReadyByBlocker`。
- 不改任何 A2 状态机；review 只按既有正常流程写 `quant_decision_review`、audit、状态 CLOSED（由 review service 做）。

### 4.4 `METRIC`

- 对 `enabled` lanes 的 `ruleId` 查 `quant_rule.industry_code` 得去重行业集合（字典序）；对每个 `industryCode` 调 `quantMetricService.compute(T.toString(), industryCode)`（幂等 upsert；返回 `{tradeDate, industryCode, universeSize, codesWithMetrics, valueRows}` 由现有 service 输出）。
- 调用顺序：industryCode 升序；每个结果写入 `industries[]`。任一抛错（`BizException` 含“行业股票池为空” → `METRIC_UNIVERSE_EMPTY`；其它 → `METRIC_COMPUTE_FAILED`）→ stage FAILED（已 upsert 的值可留；重试幂等覆盖同样值）。
- 这里**不**自行改指标算法（沿用 PHASE2-18/P3-07 抽取的 `FactorCalculator`）；`quant_metric_value` 为 legacy 表。daily run 在 `knownLimitations` 记 `LEGACY_RULE_MEMBERS_NOT_PIT`。
- 注：`RULE_RUN` 内的 `QuantRuleService.run` 会再次调用 compute（同结果 upsert）；重复幂等，保留它是为 RULE_RUN 的既有行为不受影响。


### 4.5 `RULE_RUN`

- 仅针对 `enabled` lanes（按 laneKey 升序）。每 lane 的 action 键：`(daily_run_id, 'RULE_RUN', 'RULE_RUN', laneKey)`。
- `DailyActionTxService.runRule(lane)`（**一个事务**，内联 `@Transactional`；与 action 同提交）：
  1. `SELECT ... FROM quant_daily_action WHERE daily_run_id=? AND stage='RULE_RUN' AND action_type='RULE_RUN' AND subject_key=? FOR UPDATE`：
     - 存在 `SUCCESS` → 直接返回 target_id（adopt；不再 run）；存在 `SKIPPED` → 返回 skipped；存在 `FAILED`/`RUNNING` → 继续（重做；成功后 SUCCESS）。
     - 无行 → 插入一条 `RUNNING` 占位（同事务可见；失败回滚）。**注意**：此 action 与 rule run 同事务，正常失败会一起回滚；若进程崩溃则事务回滚 → 无行；因此一般不会留下 RUNNING；如存在也按 FAILED 重做。
  2. 重新读 `quant_rule`（确认存在；不存在 → 抛 BizException → stage FAILED `RULE_NOT_FOUND`）。
  3. `Map run = quantRuleService.run(lane.ruleId, T.toString())` → `run.run.runId`、`ruleVersion`、`universeSize`、`hitCount`、`avgScore`、`topN`。
  4. 同事务 upsert action：`status=SUCCESS, target_type='RULE_RUN', target_id=runId, attempt_id=当前 attempt, detail_json={ruleId, ruleVersion, tradeDate, industryCode, universeSize, hitCount, avgScore, topN}`。
- 若任一 lane 抛异常 → 该 lane 的 action/ruleRun 回滚 → 外层 stage 捕获 → FAILED `RULE_RUN_FAILED`（或 `RULE_NOT_FOUND`）；其他 lane 继续处理（最后统一 FAILED）。每个 lane 单独事务；最终若有失败 → stage FAILED `RULE_RUN_FAILED`，errorCode 带首个原因。
- metrics：`lanes:[{laneKey,runId,ruleId,ruleVersion,industryCode,universeSize,hitCount}]`、`actionSummary:{success,skipped,failed,reused}`。
- **不**复用操作者/其他方式产生的 `quant_rule_run`；只有本 run 的 action 指向的 runId 用于下一 stage；重试复用同 runId。

### 4.6 `DECISION_CREATE`

- 仅 NORMAL/BACKFILL 均执行（BACKFILL 用 `backfill=true`）。按 laneKey 升序，action 键 `(daily_run_id,'DECISION_CREATE','DECISION_CREATE',laneKey)`。
- **stage 前置**：`run_mode=NORMAL && T != today(clock)` → **整 stage FAILED** `NON_BACKFILL_DATE_CHANGED`（A2 既有限制，见总体 §6.3）。BACKFILL 允许历史日期；`backfillReason` 必须非空（API 已校验）。
- 每 lane：
  1. 既有 action：SUCCESS → 取 target_id 并（可选）校验决策存在，否则 FAILED `ACTION_TARGET_MISSING`；SKIPPED → 跳过。
  2. 取 `RULE_RUN` action（必须 SUCCESS 且有 target `runId`）→ 无 → stage FAILED `RULE_RUN_TARGET_MISSING`。
  3. 若 `lane.experimentId != null`：读 `quant_experiment` + `quant_strategy_version` + stop 查询：
     - 不存在 → SKIPPED `EXPERIMENT_NOT_FOUND`；
     - 非 REGISTERED → SKIPPED `EXPERIMENT_NOT_REGISTERED`；
     - `T < DATE(registered_at)` → SKIPPED `EXPERIMENT_NOT_YET_REGISTERED`；
     - `T < window_start_date` 或 `T > effectiveWindowEnd`（=min(window_end_date, stopAfterDate)）→ SKIPPED `EXPERIMENT_WINDOW_CLOSED`；
     - 命中 `ExperimentStopGate.isStopped` → SKIPPED `EXPERIMENT_STOPPED`。
     （这些为可预期业务结果；写 action SKIPPED + error_code + detail reason；不重试该 action。）
  4. 组装 `QuantDecisionCreateRequest`：`runId`（上一步）、`accountId=lane.accountId`、`totalBudget=lane.totalBudget`、`maxItems=lane.maxItems`（缺省 10）、`exitPolicy=lane.exitPolicy`（null → A2 默认）、`experimentId=lane.experimentId`、`note=lane.note`、`backfill=(run_mode==BACKFILL)`、`backfillReason=run.backfill_reason（BACKFILL）`。NORMAL 不传 backfill 或 false。
  5. `DailyActionTxService.createDecision(lane, req)`（一个事务）：
     - 先 `SELECT ... FOR UPDATE` 该 action 唯一键；若已 SUCCESS 则返回；否则调用 `QuantDecisionService.create(req, "system:a3-daily")` → 读 `detail.decision.decisionId`（以及 `status`=DRAFT、`backfill`）。
     - 同事务 upsert action `SUCCESS`：`target_type='DECISION', target_id=decisionId, detail={laneKey, runId, decisionId, experimentId, backfill, decisionStatus}`。
     - 若 create 抛 `BizException`（业务拒绝，如无 triggered 结果、实验校验竞态、run 不是 today 等）→ 本 lane 记 SKIPPED `DECISION_CREATE_REJECTED` + error_msg（可用 `DECISION_CREATE_REJECTED` 或更具体）；**不**把整个 stage fail（业务）。但若异常是数据/系统异常（DataSource/超时）→ fail stage `DECISION_CREATE_FAILED`。
- 结果：成功 action 的 decisionIds 进 metrics `decisions`；其它进 `skipped`。`pendingConfirmation` 暂为成功数（DRAFT）。
- 同一决策不会被重复创建：action 唯一 + 同事务；无额外自然键（A2 无请求幂等）。回滚/崩溃 → action 无存 → 重试再建（无孤儿决策）；若事务提交而响应丢失 → action 有 SUCCESS → 收养。
- metrics：`decisions[]`、`skipped[]`、`actionSummary`。

### 4.7 `AUTO_CONFIRM`

- 仅 NORMAL。先读 `daily_run.auto_confirm_policy_json.mode`（快照）：
  - `OFF`（默认）：不查/不写 action；metrics：`mode=OFF, consideredCount=DRAFT数, autoConfirmedCount=0, pendingConfirmation=DRAFT数, ineligibleByReason:{}` → SUCCESS。
  - `EXPERIMENT_ONLY`：取本 run `DECISION_CREATE SUCCESS` actions 的目标决策（按 decisionId 升序）；对其中 `status=DRAFT` 的逐个：
    1. 若已存在 `AUTO_CONFIRM` action：SUCCESS → 视为已确认（复用）；SKIPPED → 跳过（带原 error_code）；FAILED/RUNNING → 重试（一般无 RUNNING）。
    2. 组装 `GateResult`（`AutoConfirmGate.evaluate`；纯函数 + 读取）：
       - `run_mode=NORMAL`；`decision.source='RULE'`、`status=DRAFT`、`backfill=0`、`decision_date=T`；
       - `experimentId` 非空且 `== lane.experimentId`（由产生它的 lane 确定；lane 从 action detail 或 def snapshot 取）；
       - 实验 `status=REGISTERED`、`DATE(registered_at) <= T`、`window_start <= T <= effectiveWindowEnd`；
       - `spec_json.autoConfirmAllowed == true`；
       - 规则对齐：`strategy.source_rule_id == decision.rule_id` 且 `strategy.source_rule_version == decision.rule_version`（否则 `STRATEGY_NOT_RULE_LINKED`/`STRATEGY_RULE_VERSION_MISMATCH`）；
       - `!ExperimentStopGate.isStopped(experimentId)`；
       - `A3FormalGate.preConfirm`：snapshot 存在且 `capture_stage='CREATE'`，`data_cutoff <= T 23:59:59`，`now ≤ formal_deadline_at`（`F-01/F-02/F-03'/F-04'`）。
    3. 任一条件不满足 → 写 `AUTO_CONFIRM` action `SKIPPED`（`error_code` 用稳定原因：`AUTO_CONFIRM_NOT_ALLOWED`、`AUTO_CONFIRM_NO_EXPERIMENT`、`AUTO_CONFIRM_OUT_OF_WINDOW`、`AUTO_CONFIRM_EXPERIMENT_STOPPED`、`AUTO_CONFIRM_STRATEGY_NOT_RULE_LINKED`、`AUTO_CONFIRM_STRATEGY_RULE_VERSION_MISMATCH`、`AUTO_CONFIRM_NOT_REGISTERED`、`AUTO_CONFIRM_BEFORE_REGISTRATION`、`FORMAL_WINDOW_CLOSED`、`FORMAL_GATE_FAILED`、`AUTO_CONFIRM_ALREADY_CONFIRMED`）并继续；不算 stage FAILED。
    4. 全部通过 → `DailyActionTxService.autoConfirm`（一个事务）：
       - `FOR UPDATE` 重读 decision → 若已 `CONFIRMED` → action SKIPPED `AUTO_CONFIRM_ALREADY_CONFIRMED`（或 SUCCESS？以 SKIPPED 表示本次未执行）；若已非 DRAFT → SKIPPED；
       - 重查实验/stop 闸（A9）；
       - `QuantDecisionService.confirm(decisionId, "system:a3-auto-confirm")`（A2 做冻结/审计；该 service @Transactional 加入本事务）；
       - 同事务写 action `SUCCESS`：`target_type='DECISION', target_id=decisionId, detail={decisionId, experimentId, experimentDefinitionHash, ruleId, ruleVersion, runId, policyMode, gates:{...}, confirmedBy, confirmedAt}`；
       - 同事务 `audit_log` `A3_AUTO_CONFIRMED`（operator `system:a3-auto-confirm`、detail 含 dailyRunId/decisionId/experimentId/policyMode/autoConfirmAllowed/ruleId/ruleVersion/runId/triggeredBy）。
    - 捕获 `BizException`：若因状态竞态（已 CONFIRMED/CANCELLED）→ SKIPPED；否则 stage FAILED `AUTO_CONFIRM_FAILED`。
  - metrics：`mode=EXPERIMENT_ONLY, consideredCount, autoConfirmedCount, pendingConfirmation, ineligibleByReason{code:count}, actionSummary`。
- 自动确认不等于下单；后续 `ORDER_CREATE` 还要过 gate。`action detail` 的 `gates` 包含 `autoConfirmAllowed/experimentDefinitionHash/formalDeadlineAt` 等，供审计。
- **无**其他路由调用 confirm 的 "auto" 模式；正常 `POST /quant/decisions/{id}/confirm` 仍按 A2 人工。

### 4.8 `ORDER_CREATE`

- 仅 NORMAL。候选：本 run `DECISION_CREATE` SUCCESS 的决策且当前 `status='CONFIRMED'`（不含 `CANCELLED/CLOSED`）；按 decisionId 升序；每决策 items 按 code 升序，`plannedQty>0` 的逐项处理；`plannedQty null/0` 的 item 不建单（也不写 action）。
- **每个决策进入逐项之前先过 stopping 闸（v1.1 blocking 4）：** 若 `decision.experiment_id != null` 且 `ExperimentStopGate.isStopped(experimentId)`（= `quant_daily_experiment_stop` 有行，或任一 `quant_evaluation_report.stopping_json.fired=true`）：
  - 该决策所有 item 的 `ORDER_CREATE` action（**无论是否已有既有订单**；不存在 / FAILED / RUNNING 的）一律写 `SKIPPED` `error_code='EXPERIMENT_STOPPED'`（detail: experimentId、stopReportId/triggered、gateBlocked=true）；**不探测、不收养既有订单，不调用 trade 建单**。
  - 已存在 `SUCCESS` 的 action（更早 attempt 已建/收养的订单）**不改**（已发生事实保留；不自动撤单/删单）；计入 `stopBlockedCount`。
  - 继续下一决策；stage 仍 SUCCESS（业务跳过，不是 FAILED）。无实验绑定的决策（`experiment_id=null`）不受此闸影响。**stopping 检查先于 order 探测/收养/建单，任何路径不能绕过。**
- 对每项（subject_key=`<decisionId>|<code>`，action_type `ORDER_CREATE`）：
  1. 既有 action：SUCCESS → 复用（`adopted` 按记录）；SKIPPED → 跳过；FAILED → 重新尝试；RUNNING → 探测（见下）。
  2. 探测已有订单（即使 action 不存在也先探测）：`SELECT order_id, status, execution_policy, order_type, tif, signal_date, account_id FROM trade_order WHERE decision_id=? AND code=? AND side='BUY' ORDER BY order_id LIMIT 1`。有候选时**先校验合规字段**：`execution_policy='NEXT_OPEN' AND order_type='MARKET' AND tif='DAY' AND signal_date=T AND account_id=decision.account_id`；随后以该决策的 as-of 订单集合执行 `A3FormalGate.ordersPrecheck`（`asOfDate=execution_date`、`asOfEnd=execution_date 23:59:59.999`；另含 `now≤deadline`）。
     - 任一字段不合规 → **不收养、也不新建第二张单**（否则会绕过 gate/可能超额）；写 action `FAILED` `error_code='ORDER_EXISTING_NON_COMPLIANT'`（detail 列 field/reason），stage FAILED（供人工处理既有单）。绝不写 SUCCESS。
     - 字段合规但 formal gate 不通过 → action `SKIPPED`（仅时间超 `FORMAL_WINDOW_CLOSED`，其它 `FORMAL_GATE_FAILED`，detail formalReasons；不收养、不改既有单）→ 继续下一项。
     - 合规且 gate 通过 → action `SUCCESS`、`adopted=1`、`target_type='ORDER'`、`target_id=orderId`，detail `{orderId, orderStatus, adopted:true, formalGate:true}`；不调用 trade create；继续下一项。
  3. 无既有订单：执行 `ordersPrecheck`（orders=该决策已有订单的 as-of 集合；完整 F-01–F-08）与 `now ≤ formal_deadline_at`。不通过 → action `SKIPPED` `FORMAL_WINDOW_CLOSED`（仅超时）或 `FORMAL_GATE_FAILED`（detail reasons）→ 继续（不再建单）。若此前该决策其他 code 已建单，保留；不再为此 code 重试。
  4. 通过后：写 action `RUNNING`（独立事务，`attempt_id=当前`）→ HTTP `POST {tradeBaseUrl}/trade/orders`（body/headers 同 v1.0：accountId、portfolioId=lane、code、side BUY、orderType MARKET、qty=plannedQty、tif DAY、executionPolicy NEXT_OPEN、signalDate=T、decisionId、strategy=`A3:<dailyRunId>`；不传 price/tradeDate）→ 成功 `resultCode=0`：action `SUCCESS` target `ORDER` orderId、detail formalGate true；`resultCode=1`（业务拒绝，如风控/资金）→ action `SKIPPED` `ORDER_CREATE_REJECTED`（stage 仍成功）；超时/IO/5xx → action `FAILED` `ORDER_CREATE_UPSTREAM_ERROR`（stage 待汇总 FAILED，可 retry）。
  5. 崩溃窗口：action RUNNING 响应丢失 → 下次重试走 2) 探测（合规收养 / 不合规 FAILED / 不存在则重发）；成功响应后写 SUCCESS 前崩溃靠探测自愈。
- 不处理 `DRAFT/CANCELLED/CLOSED` 决策、不处理非本次 run 的决策（只用本 run DECISION_CREATE actions 的 targets）、不自动生成 SELL/退出单。
- 对 `DRAFT` 决策数计入 `pendingConfirmation`（供 finalize）。metrics：`createdCount, adoptedCount, rejectedCount, skippedCount, stopBlockedCount, pendingConfirmation, decisionsWithOrders, actionSummary`。
- 幂等/顺序保证：同 decision+code 只有一个 action；重试复用；探测在创建前；trade 事务里 A2 的 `FOR UPDATE` 与占用数量校验继续保护“不超额”；**stopping 闸先于探测/收养/建单**。

### 4.9 `EVALUATION`

- 选择（所有 enabled/disabled lane 无关；只读 `quant_experiment`）：
  ```sql
  SELECT experiment_id FROM quant_experiment
  WHERE status='REGISTERED' AND DATE(registered_at) <= :T AND window_start_date <= :T
  ORDER BY experiment_id;
  ```
  （`tradeDate` 必须交易日已由 GUARD 保证；不满足 `asOfDate` 条件的实验被排除，不会对 3-09 发已知非法请求。）
- **asOfDate = run.trade_date**；每个 NORMAL daily run 都必须执行本 stage 并调用 3-09 生成 asOf=T 报告：**不因前日 asOf 报告存在或 action reused 而跳过**。不同 asOf 的报告独立新增（旧报告不改）；T+1 的 NORMAL run 以 asOf=T+1 调用时，T 日决策于 T+1 00:00–09:30 确认的样本才进入 sampleCount（详见 §6.9；tick 须保证 T+1 日跑会创建/执行，§3.4）。
- 对每个 experiment（subject_key=experimentId；action_type `EVALUATION`）：
  1. 若 action SUCCESS → 复用（记录 reportId/reportHash/结论等）；SKIPPED → 跳过；FAILED/RUNNING → 重试。
  2. `requestId = "a3-" + yyyy-MM-dd(T) + "-" + sha256Hex(dailyRunId + "|" + attemptId + "|" + experimentId).substring(0,16)`（≤64；每个 attempt 都不同，避免 3-09 requestId 锁死旧报告）。
  3. 调用 `EvaluationReportService.generate(experimentId, T, "system:a3-daily", requestId)`（同进程；`X-User-Roles` 的等价权限已在 A3 controller 校验；或经内部 HTTP 走 gateway，带 `X-User-Roles: QUANT_MANAGE` + `X-User-Name: system:a3-daily`——二选一由实现定，同进程优先）。
  4. 成功：读取并记录（缺失键容错为 null/0）：`reportId, reportHash, conclusionLevel, sampleStatus, verdict, verdictReason, stopping.fired, stopping.triggered, counts.sampleCount/formalSampleCount/reviewedCount, reused`。写 action `SUCCESS` `target_type='EVALUATION_REPORT'` `target_id=reportId` detail 含上述 + `requestId`。
     - `EXPLORATORY` / `WINDOW_OPEN` 属正常结果 → 仍 SUCCESS。
     - 若 `stopping.fired=true` → `INSERT IGNORE quant_daily_experiment_stop(experiment_id, stopped_at=NOW(3), report_id, report_hash, triggered_json=canonical(triggered))`（同事务 optional；独立事务也可）。
  5. 异常：`BizException` 且 `errorInfo` 前缀 `CONCURRENT_EVALUATE_RETRY` → action `FAILED` + error_code `CONCURRENT_EVALUATE_RETRY`（可重试）；其它 1000 → action `FAILED`（error_code 取稳定前缀如 `AS_OF_NOT_TRADING_DAY` 等，无则 `EVALUATION_REJECTED`）；HTTP/IO → `EVALUATION_UPSTREAM_ERROR`。继续其它实验；最后若有失败 → stage FAILED（errorCode = 第一个失败）。
  - 失败 action 在下次 retry 会重新走（仍请求 3-09；reportHash/requestId 幂等保证不重复）。
- 注意 3-09 的 `requestId` 语义：同 requestId 同 payload 返回旧报告（即使数据已变）；因此 A3 **每次 attempt 换新 requestId**（用 attemptId 参与 hash）；同数据由 reportHash reused 兜底。
- metrics：`experimentCount, reportCount, reusedCount, failedCount, reports[], stoppedExperiments`。
- 不修改 3-09 EVAL_STD/阈值/样本；不把 report 结论当「验证通过」；不调用 3-09 之外的评估逻辑。

### 4.10 `ANCHOR`

- 仅 NORMAL（BACKFILL 无新凭证/链，不做）。调用 entry（内部直连）：
  1. `GET /chain/verify` → 取 `unanchoredVouchers, unanchoredAuditEvents, valid, chainValid`（记 verifyBefore）。
  2. 若 `unanchoredVouchers + unanchoredAuditEvents > 0`：循环至多 5 轮：`POST /chain/anchor` body `{"includeAudit":true,"limit":2000}` → 记录 `blockHeight/recordCount`（按实际响应字段）；再 `GET /chain/verify` 看是否仍 >0；若 5 轮后仍有 → 建议 FAILED `ANCHOR_BACKLOG_UNRESOLVED`（供人工查积压）。
  3. 无待锚定（第 1 步即 0）→ `noop=true`，不调用 anchor（避免 1000「没有需要锚定」）。
  4. `POST /chain/reconcile` → 记结果（valid/matched/mismatched/unanchored 等）；HTTP/BizException → FAILED `CHAIN_RECONCILE_FAILED`。
  5. 末尾 `GET /chain/verify` → 记 verifyAfter（valid/chainValid/mismatched*）。anchor 阶段不必因 verifyAfter.valid=false 直接失败（CHAIN_VERIFY 会判）；但记入 metrics。
- metrics：`verifyBefore, anchors[], verifyAfter, reconcile, noop`。
- 幂等：anchor 只存未存证凭证/审计；重复调用不重复存证（既有 chain_record 唯一键）；reconcile 只追加对账记录；不改业务表。

### 4.11 `CHAIN_VERIFY`

- 调用 `DailyReplayService.buildAndVerify(daily_run, operator)`（§7.4），产出 `manifestJson/manifestHash/valid/issues/replayId/reused`。若已有同 `(daily_run_id, manifest_hash)` → 复用 replayId（`reused=true`），否则插入 `quant_chain_replay`（`created_by="system:a3-daily"` 或 operator）。
- 写 attempt metrics：`replayId, manifestHash, valid, issueCount, issueCountByCode, counts`。
- `valid=true` → SUCCESS；`valid=false` → FAILED `CHAIN_VERIFY_INVALID`（errorMsg 带前 3 个 issue code / issueCount；所有 issues 在 manifest）。若回放构建时上游 API 失败（如 chain verify HTTP 错）→ FAILED `CHAIN_VERIFY_UPSTREAM_ERROR`。
- 该 stage 自己不在 manifest 的 `stages` 完整性检查里（避免自指）；`CHAIN_VERIFY` 的 attempt 在 stage 完成时正常写终态。
- 若本 run 还没有到 CHAIN_VERIFY（如 FAILED 在 ANCHOR），手动 `verify` 仍可生成 manifest（缺 stage → `STAGES_COMPLETE` issue → valid=false）。

---

## 五、API 契约（经 gateway 9000 → quant 9045）

### 5.1 通用约定

- 路径前缀 `/quant/automation`；统一 `Result<T>`：成功 `{resultCode:0, data:...}`，业务失败 `resultCode:1,errorCode:1000,errorInfo:"<STABLE_CODE>: …"`；HTTP 200 承载业务错误（沿用项目）。权限不足用 `QuantPermission` 既有格式。
- 读接口 `QUANT_VIEW`；写接口 `QUANT_MANAGE` + 非空 `X-User-Name`（缺失 → 1000 `MISSING_OPERATOR`）；写接口把 `X-User-Name` 记 `triggered_by`。日期 `yyyy-MM-dd`；时间 JSON 用 `ISO_LOCAL_DATE_TIME + "+08:00"`（实现用固定 formatter，不用 Jackson 默认时区）。
- 分页：`limit`（默认 20，最大 100）、`offset`（默认 0），响应 `{items,total,limit,offset}`，`total` 为 SQL `COUNT(*)` 真值；无数据 200 空态（`items:[]`, `total:0`）。不返回伪造分页。
- 写请求可选 `requestId` ≤64（`daily-runs` 支持；`request_hash` 见 §2.3）；同 id 同 hash → 返回既有 detail（不推进）；异 hash → 1000 `REQUEST_ID_CONFLICT`。
- 所有 `daily-runs` 相关写返回同一种 **daily-run detail**（§5.4）；即使 detail.status=FAILED 也 `resultCode=0`（业务流已处理）。`tick` 返回结果数组。`verify` 返回 replay。
- 缺对象：`DAILY_PIPELINE_NOT_FOUND` / `DAILY_RUN_NOT_FOUND` / `REPLAY_NOT_FOUND`；1000；不返回 404 页面。
- 无独立 `resume`：重复 `POST /daily-runs` / `tick` 即 ensure&advance。
- 权限：不改 gateway（`/quant/**` 已有路由）；不新增权限码；读接口不写业务数据（除 GET 无副作用）。
- 既有复用接口（不改）：`/quant/bigdata/pipeline-runs?pipelineDefinitionId=&tradeDate=`、`/quant/bigdata/pipeline-runs/{runId}`（attempt 历史）、`/quant/research/evaluations**`、`/quant/decisions/**`。响应中尽量带 `runId`（如 `stages[].runId`）便于前端跳转。

### 5.2 端点总表

| # | 方法/路径 | 权限 | 请求 | 响应要点/错误 |
|---|---|---|---|---|
| 1 | `GET /quant/automation/overview` | QUANT_VIEW | `tradeDate?`（缺省=最近有 run 的日；无记录 ok 空）、`pipelineDefinitionId?` | `{tradeDate, asOf, generatedAt?, pipelines:[{pipelineDefinitionId,pipelineName,definitionVersion,status,latestRun?}], counts?}`；每 `latestRun` = 摘要（见 §5.3） |
| 2 | `GET /quant/automation/pipelines` | QUANT_VIEW | `status?`、`limit/offset` | `{items:[pipeline summary],total,limit,offset}` |
| 3 | `GET /quant/automation/pipelines/{pipelineDefinitionId}` | QUANT_VIEW | — | 完整定义 + 元数据；不存在 1000 |
| 4 | `POST /quant/automation/pipelines` | QUANT_MANAGE + X-User-Name | `{pipelineDefinitionId?, pipelineName, definition}` | 新建 detail；重复 id 1000 `DAILY_PIPELINE_EXISTS`；校验错误 `DAILY_PIPELINE_INVALID` 等 |
| 5 | `PUT /quant/automation/pipelines/{pipelineDefinitionId}` | 同上 | `{pipelineName?, definition?, status?}`（至少 1） | `version_no+1` 的新 detail；不改既有 run |
| 6 | `GET /quant/automation/daily-runs` | QUANT_VIEW | `tradeDate?` `pipelineDefinitionId?` `status?` `runMode?` `experimentId?` `limit/offset` | `{items:[summary], total, limit, offset}`；`experimentId` 过滤：本 run 的 EVALUATION action/detail 或 DECISION_CREATE→decision.experiment_id 包含该 id |
| 7 | `GET /quant/automation/daily-runs/{dailyRunId}` | QUANT_VIEW | — | **detail**（§5.4）；不存在 1000 |
| 8 | `POST /quant/automation/daily-runs` | QUANT_MANAGE + X-User-Name | `{pipelineDefinitionId, tradeDate, runMode?="NORMAL", backfillReason?, requestId?}` | **ensure&advance**；同 `def+T+mode` 幂等（返回既有）；响应 detail（status 可能 FAILED/WAITING 等）；锁忙 1000 `DAILY_RUN_LOCK_BUSY`；缺失原因 1000 `BACKFILL_REASON_REQUIRED` |
| 9 | `POST /quant/automation/daily-runs/{dailyRunId}/retry` | 同上 | 空 body 或 `{requestId?}` | 仅 `FAILED`（RUNNING 崩溃按收口续跑也可）；否则 1000 `DAILY_RUN_INVALID_STATE`；返回 detail |
| 10 | `POST /quant/automation/daily-runs/{dailyRunId}/cancel` | 同上 | `{reason}`（1..500 必填） | 置 CANCELLED；非法状态 1000；返回 detail |
| 11 | `POST /quant/automation/daily-runs/{dailyRunId}/verify` | 同上 | 空 body | 计算/复用 replay；`{replayId, valid, issueCount, manifestHash, reused, manifest}`；RUNNING 1000 `DAILY_RUN_LOCK_BUSY` |
| 12 | `GET /quant/automation/daily-runs/{dailyRunId}/replays` | QUANT_VIEW | `limit/offset` | `items[]`（replayId, manifestHash, valid, issueCount, createdAt, createdBy）, total |
| 13 | `GET /quant/automation/replays/{replayId}` | QUANT_VIEW | — | replay 全量（含 manifestJson、issuesJson、valid）；不存在 1000 `REPLAY_NOT_FOUND` |
| 14 | `GET /quant/automation/daily-runs/{dailyRunId}/lineage` | QUANT_VIEW | `limit?`（节点上限，默认 2000） | `{nodes[], edges[], truncated, nodeCount, edgeCount}` |
| 15 | `GET /quant/automation/attention` | QUANT_VIEW | `tradeDate?`（缺省今天/最近） | `{tradeDate, asOf, cards:[...]}`（总体 §11.2 的卡片） |
| 16 | `GET /quant/automation/experiments/{experimentId}/status` | QUANT_VIEW | — | `{experimentId, stopped, stopsAt?, stopReportId?, stopTriggered[], latestReport:, latestRunRefs:[...]}` |
| 17 | `POST /quant/automation/tick` | QUANT_MANAGE + X-User-Name | `{pipelineDefinitionId?}`（可选） | `{asOf, results:[{pipelineDefinitionId,outcome,dailyRunId?,status?,reason?}]}`；outcome ∈ `ADVANCED/NOOP/EXPIRED/SKIPPED/FAILED/LOCK_BUSY` 等 |

### 5.3 摘要/定义对象（响应 JSON 字段）

```json
// Pipeline summary（GET pipelines items / detail 共有 + detail 多）
{
  "pipelineDefinitionId": "P3_A3_DAILY_DEFAULT",
  "pipelineName": "默认日跑",
  "versionNo": 1,
  "status": "ACTIVE",
  "definitionHash": "9d1f...64hex",
  "definition": {
    "schemaVersion": "a3-daily-def-v1",
    "lanes": [{"laneKey":"score_med","ruleId":"QR-MED-SCORE-V1","accountId":"SIM-001",
               "portfolioId":"PF-PAPER","totalBudget":"100000.00","maxItems":10,
               "exitPolicy":null,"experimentId":null,"note":null,"enabled":true}],
    "dataReadiness": {"minBarRows":1,"requireB0DailyClose":true,"requireB3Daily":true}
  },
  "createdBy": "a3-operator", "createdAt": "2026-12-27T22:00:00+08:00",
  "updatedBy": "a3-operator", "updatedAt": "2026-12-27T22:00:00+08:00"
}
// Daily run summary（list / overview.latestRun）
{
  "dailyRunId": "QDR-20261228-a1b2c3d4",
  "pipelineDefinitionId": "P3_A3_DAILY_DEFAULT",
  "tradeDate": "2026-12-28",
  "runMode": "NORMAL",
  "status": "WAITING_CONFIRMATION",
  "currentStage": "CHAIN_VERIFY",
  "waitingReason": "PENDING_HUMAN_CONFIRMATION",
  "executionDate": "2026-12-29",
  "formalDeadlineAt": "2026-12-29T09:30:00+08:00",
  "pendingConfirmationCount": 1,
  "confirmationWindowClosed": false,
  "triggeredBy": "system:a3-tick",
  "triggerSource": "SCHEDULE",
  "startedAt": "2026-12-28T17:46:02.123+08:00",
  "finishedAt": null,
  "latestReplay": {"replayId":"QCR-20261228-9abcdef0","manifestHash":"...","valid":true,"issueCount":0}
}
```

### 5.4 `GET /quant/automation/daily-runs/{dailyRunId}` 的 detail

```json
{
  "dailyRun": {
    "dailyRunId": "QDR-20261228-a1b2c3d4",
    "pipelineDefinitionId": "P3_A3_DAILY_DEFAULT",
    "pipelineDefVersion": 1,
    "ledgerPipelineDefinitionId": "P3_A3_DAILY_DEFAULT",
    "tradeDate": "2026-12-28",
    "executionDate": "2026-12-29",
    "runMode": "NORMAL",
    "runSeq": 0,
    "status": "WAITING_CONFIRMATION",
    "currentStage": "CHAIN_VERIFY",
    "waitingReason": "PENDING_HUMAN_CONFIRMATION",
    "dataCutoff": "2026-12-28T17:46:02.123+08:00",
    "formalDeadlineAt": "2026-12-29T09:30:00+08:00",
    "definitionHash": "9d1f...",
    "triggeredBy": "system:a3-tick",
    "triggerSource": "SCHEDULE",
    "backfillReason": null,
    "requestId": null,
    "startedAt": "2026-12-28T17:46:02.123+08:00",
    "finishedAt": null,
    "createdAt": "2026-12-28T17:46:02.100+08:00",
    "updatedAt": "2026-12-28T17:47:10.456+08:00",
    "confirmationWindowClosed": false,
    "canRetry": false,
    "canCancel": true
  },
  "definitionSnapshot": { "schemaVersion": "a3-daily-def-v1", "lanes": ["..."], "dataReadiness": {} },
  "autoConfirmPolicy": { "mode": "OFF", "capturedAt": "2026-12-28T17:46:02.123+08:00", "source": "CONFIG" },
  "stages": [
    { "stage": "GUARD", "runId": "QPR-20261228-a1b2c3d4-GUARD",
      "attempt": 1, "attemptId": "QPA-20261228-a1b2c3d4-GUARD-0001", "status": "SUCCESS",
      "startedAt": "2026-12-28T17:46:02.123+08:00", "finishedAt": "2026-12-28T17:46:02.180+08:00",
      "durationMs": 57, "errorCode": null, "errorMsg": null,
      "metrics": { "schemaVersion": "a3-attempt-v1", "executionDate": "2026-12-29", "barCount": 5223 } }
  ],
  "pendingDecisions": [
    { "decisionId": "QD-20261228174605012345", "ruleId": "QR-MED-SCORE-V1", "accountId": "SIM-001",
      "decisionDate": "2026-12-28", "status": "DRAFT", "experimentId": null }
  ],
  "reports": [
    { "experimentId": "EXP-20261227-ac066181", "reportId": "EV-20261228-1a2b3c4d",
      "reportHash": "3c4d...", "conclusionLevel": "EXPLORATORY", "sampleStatus": "WINDOW_OPEN",
      "verdict": null, "stoppingFired": false, "reused": true }
  ],
  "latestReplay": { "replayId": "QCR-20261228-9abcdef0", "manifestHash": "…", "valid": true, "issueCount": 0 },
  "counts": { "decisions": 1, "pendingConfirmation": 1, "orders": 0, "reviews": 0, "evaluations": 1 },
  "links": { "lineage": "/quant/automation/daily-runs/QDR-.../lineage",
             "replays": "/quant/automation/daily-runs/QDR-.../replays" }
}
```

- `stages` 默认给每一 stage 的 **latest attempt** 摘要（status/attempt/attemptId/runId/error/+metrics精选或全量）；完整 attempts 历史用既有 `GET /quant/bigdata/pipeline-runs/{runId}`。历史 attempt 的 metrics 不在这里全量展开（避免过大）；可选 `?includeMetrics=false` 未定，默认给精选。
- `pendingDecisions` 只列本 run 产生且 DRAFT 的；`reports` 从本 run EVALUATION actions 取（非 3-09 全量）；`counts` 从 actions/attempt metrics 汇总。

### 5.5 错误码（稳定前缀，`errorInfo` 形如 `CODE: 说明`）

- 请求/状态：`MISSING_OPERATOR`、`DAILY_PIPELINE_NOT_FOUND`、`DAILY_PIPELINE_EXISTS`、`DAILY_PIPELINE_NOT_ACTIVE`、`DAILY_PIPELINE_INVALID`、`DAILY_RUN_NOT_FOUND`、`DAILY_RUN_INVALID_STATE`、`DAILY_RUN_LOCK_BUSY`、`DAILY_RUN_RUNNING`、`REQUEST_ID_CONFLICT`、`BACKFILL_REASON_REQUIRED`、`REPLAY_NOT_FOUND`、`INVALID_TRADE_DATE`、`INVALID_RUN_MODE`、`INVALID_PAGE`。
- 阶段 error_code：见 §4 各段与 §7.1（新增 `ORDER_EXISTING_NON_COMPLIANT`、ORDER_CREATE 的 `EXPERIMENT_STOPPED`）；`GUARD` 的 `TRADE_DATE_IN_FUTURE/CALENDAR_NOT_COVERED/NEXT_TRADING_DAY_MISSING/MARKET_BAR_NOT_READY/PREREQ_B0_NOT_READY/PREREQ_B3_NOT_READY/LANE_PRECONDITION_FAILED`；`NON_TRADING_DAY/NO_ACTIVE_LANES`（SKIP）；`TRADE_EXECUTE_FAILED`；`REVIEW_FAILED`；`METRIC_COMPUTE_FAILED/METRIC_UNIVERSE_EMPTY`；`RULE_NOT_FOUND/RULE_RUN_FAILED`；`NON_BACKFILL_DATE_CHANGED/DECISION_CREATE_FAILED`；`AUTO_CONFIRM_FAILED`；`ORDER_CREATE_UPSTREAM_ERROR`；`EVALUATION_FAILED/CONCURRENT_EVALUATE_RETRY`；`ANCHOR_BACKLOG_UNRESOLVED/CHAIN_RECONCILE_FAILED`；`CHAIN_VERIFY_INVALID/CHAIN_VERIFY_UPSTREAM_ERROR`；`UPSTREAM_TIMEOUT/UPSTREAM_HTTP_ERROR`；`INTERNAL_ERROR`；`ORPHANED_ATTEMPT`（attempt 级）。
- 业务 action（SKIPPED，不算 stage 失败）：`EXPERIMENT_NOT_FOUND/NOT_REGISTERED/NOT_YET_REGISTERED/WINDOW_CLOSED/STOPPED`；`AUTO_CONFIRM_*`（见 §4.7）；`ORDER_CREATE_REJECTED`；`DECISION_CREATE_REJECTED`；`FORMAL_WINDOW_CLOSED/FORMAL_GATE_FAILED`；`AUTO_CONFIRM_ALREADY_CONFIRMED`。
- 未列出的错误沿用 `BizException` 文案并截断；CLI 用 `errorInfo` 前缀或 detail.status 映射退出码。

### 5.6 权限/审计落点（实现）

- `AutomationController` 方法上：`QuantPermission.require(roles,"QUANT_VIEW")` 或 `require(roles,"QUANT_MANAGE")`；写方法取 `operator = DecisionSupport.requireOperator(xUserName)`（若其可复用；否则等价判空）。写权限失败/缺 operator 的异常语义与 A2 一致。
- 写操作审计（与主业务同事务或紧跟；`detail` ≤500 字）：`A3_PIPELINE_CREATED/UPDATED`、`A3_DAILY_RUN_STARTED`（新建；detail: tradeDate/runMode/definitionHash）、`A3_DAILY_RUN_RETRIED`、`A3_DAILY_RUN_CANCELLED`、`A3_DAILY_RUN_EXPIRED`、`A3_DAILY_RUN_COMPLETED`、`A3_DAILY_RUN_FAILED`、`A3_DAILY_RUN_VERIFIED`、`A3_AUTO_CONFIRMED`（`entity_type='DECISION'`, entity_id=decisionId）、`A3_ORPHAN_RECOVERED`（可选）。`entity_type='DAILY_RUN'`/`entity_id=dailyRunId` 对 run 级；`operator` 写对应操作者（系统操作者或调用者）。审计 detail 不写 token；不写敏感信息。
- **不改** `audit_log` 既有消费方的语义；`operation` 前缀 `A3_` 为 A3 新操作，旧查询不会误解。

---


## 六、闸门、幂等与并发（实现级）

### 6.1 `A3FormalGate`（与 PHASE3-09 v1.1 F-01–F-08 同口径）

**asOf 口径（v1.1）：** `asOfEnd = asOfDate.atTime(23,59,59,999_000_000)`（Asia/Shanghai，与 3-09 v1.1 详设 §3.4 相同）。3-09 在日跑 T 的报告是 `asOfDate=T`；A3 的动作闸门为了判断「该样本在最早能纳入它的报告里是否正式」，用 `asOfDate = execution_date = nextTradingDay(T)`、`asOfEnd = execution_date 23:59:59.999`（BACKFILL 仍按该 T 的 execution_date；backfill 本就被 F-01 拦）。因此：

- `AUTO_CONFIRM` 之前只用 `preConfirm` 子集（尚无 confirmed_at / frozen_at；confirm 自己会写）；不用完整 gate 误判。
- `ORDER_CREATE` 用完整 `evaluate(..., asOfDate=execution_date(T), asOfEnd=...)` 且 `now ≤ formal_deadline_at`。
- `CHAIN_VERIFY` manifest 的 `formalEligible/formalReasons` 也用 execution_date 作为 asOf（表示「最早能纳入它的报告」的资格），**不是** `asOfDate=T` 的当日报表（T 当天该决策在 3-09 是 `pendingDue`；见 §6.9）。

```java
public final class A3FormalGate {
  record GateResult(boolean eligible, List<String> reasons) {}

  // 与 3-09 v1.1 F-01–F-08 相同的条件 / 稳定 reason（dedupe；一个订单多因都保留）
  GateResult evaluate(DecisionRow d, SnapshotRow snap, List<OrderRow> orders,
                      LocalDate asOfDate, LocalDateTime asOfEnd,
                      CalendarPort calendar) {
      LinkedHashSet<String> reasons = new LinkedHashSet<>();
      if (d.backfill != 0) reasons.add("BACKFILL");                                      // F-01
      if (d.dataCutoff == null) reasons.add("DATA_CUTOFF_MISSING");                     // F-02（空值不能 NPE）
      else if (d.dataCutoff.isAfter(d.decisionDate.atTime(23,59,59))) reasons.add("DATA_CUTOFF_AFTER_DECISION_DAY");
      if (snap == null) reasons.add("SNAPSHOT_MISSING");                                 // F-03
      else if (!"CREATE".equals(snap.captureStage)) reasons.add("SNAPSHOT_NOT_CREATE");
      else if (snap.frozenAt == null) reasons.add("SNAPSHOT_NOT_FROZEN");
      else if (snap.frozenAt.isAfter(asOfEnd)) reasons.add("SNAPSHOT_FROZEN_AFTER_ASOF");
      if (d.confirmedAt == null) reasons.add("CONFIRMED_AT_MISSING");                    // F-04
      else {
         LocalDateTime open = calendar.executionOpen(d.decisionDate);
         if (open == null) reasons.add("CALENDAR_NOT_COVERED");
         else if (d.confirmedAt.isAfter(open)) reasons.add("CONFIRMED_AFTER_EXECUTION_OPEN");
      }
      for (OrderRow o : orders) {                                                        // orders = 3-09 as-of 订单集合
         if (!"NEXT_OPEN".equals(o.executionPolicy)) reasons.add("ORDER_POLICY_NOT_NEXT_OPEN"); // F-05
         if (!"MARKET".equals(o.orderType)) reasons.add("ORDER_TYPE_NOT_MARKET");
         if (!"DAY".equals(o.tif)) reasons.add("ORDER_TIF_NOT_DAY");
         if (o.signalDate == null) { reasons.add("ORDER_SIGNAL_DATE_MISSING"); continue; }        // F-06 空值：跳过该单后续（不 NPE）
         LocalDate next = calendar.nextTradingDay(o.signalDate);
         if (next == null) reasons.add("CALENDAR_NOT_COVERED");
         else if (!next.equals(o.tradeDate)) reasons.add("ORDER_TRADE_DATE_MISMATCH");
         LocalDateTime oo = calendar.executionOpen(o.signalDate);
         if (oo != null && (o.createTime == null || o.createTime.isAfter(oo)))
             reasons.add("ORDER_CREATED_AFTER_EXECUTION_OPEN");                        // F-07
         if ("BUY".equals(o.side) && !o.signalDate.equals(d.decisionDate))
             reasons.add("BUY_SIGNAL_DATE_MISMATCH");                                  // F-08
      }
      return new GateResult(reasons.isEmpty(), List.copyOf(reasons));
  }
}
```

- `preConfirm`（AUTO_CONFIRM 用）：F-01、F-02（null-safe）、`snapshot` 存在且 `captureStage=CREATE`（**不**检查 `frozen_at`/`confirmed_at`，confirm 将写入）、`now ≤ formal_deadline_at`。返回的原因与完整 gate 一致；不得把 `SNAPSHOT_NOT_FROZEN`/`CONFIRMED_AT_MISSING` 当成 preConfirm 不通过。
- `ordersPrecheck`（ORDER_CREATE 建单前）：完整 `evaluate`（`asOfDate=execution_date`、`asOfEnd=execution_date 23:59:59.999`；orders = 目前已有的该决策订单，按 3-09 as-of 订单集合过滤）+ `now ≤ formal_deadline_at`。通过才可建单或收养既有 order。失败时 action `SKIPPED`：仅超时用 `FORMAL_WINDOW_CLOSED`，其它用 `FORMAL_GATE_FAILED`（detail 带 `formalReasons` 原列表）。
- **空值/边界规则（测试必覆盖）**：`data_cutoff` null → `DATA_CUTOFF_MISSING`；`confirmed_at` null → `CONFIRMED_AT_MISSING`；`snapshot` null / 非 CREATE / `frozen_at` null / `frozen_at > asOfEnd` 分别 `SNAPSHOT_MISSING` / `SNAPSHOT_NOT_CREATE` / `SNAPSHOT_NOT_FROZEN` / `SNAPSHOT_FROZEN_AFTER_ASOF`；`order.signal_date` null → `ORDER_SIGNAL_DATE_MISSING` 且 `continue`（F-06 的 trade_date 比较、F-07、F-08 跳过；F-05 仍检查）；`nextTradingDay` 缺失 → `CALENDAR_NOT_COVERED`（稳定失败码，非 3-09 formalReason）；绝不能在 null 上调 `isAfter`/`equals`（NPE）。`create_time` null 按 F-07 失败（列 NOT NULL，防御性）。
- `executionOpen(d)`：`SELECT MIN(trade_date) FROM market_calendar WHERE trade_date > d AND is_open=1` → `atTime(9,30)`；无 → null；查询可按请求缓存。**Asia/Shanghai Clock/LocalDateTime**。
- 边界：`≤ 09:30:00` 通过（同 3-09 v1.1），`09:30:01` 不通过；`frozen_at ≤ asOfEnd` 含相等；**所有「A3 自己的自动动作时间门」用 `now ≤ daily_run.formal_deadline_at`**；`now` 用 `LocalDateTime.now(clock)` 并在阶段内固定一次（可注入 Clock 测试）。**不使用**「当前时刻」改写 `decision.data_cutoff`。
- `A3FormalGate` **不是** 3-09 的输入；3-09 独立重算，任何差异以 3-09 为准（A3 记录差异 → 可能 CHAIN_VERIFY issue）。**v1.1 已按 3-09 v1.1（总体 §4.3、详设 §3.4）逐条对拍 reason：见 §10.6 契约矩阵；未改 3-09 文档。**
- 测试新增/调整见 §10.1 `A3FormalGateTest`（null、跨午夜、asOfEnd、稳定 reasons、signal_date 空跳过后续）与 AC-05。

### 6.2 `AutoConfirmGate` 实现与事务（默认 OFF）

**读取的 SQL 片段（只读）：**

```sql
-- 实验 + 策略对齐（lane.experimentId 已校验 <= 40；decision.experiment_id 是 varchar(40)）
SELECT e.experiment_id, e.status, e.registered_at, e.window_start_date, e.window_end_date,
       e.strategy_version_id, e.spec_json, e.definition_hash,
       sv.source_rule_id, sv.source_rule_version
FROM quant_experiment e
LEFT JOIN quant_strategy_version sv ON sv.strategy_version_id = e.strategy_version_id
WHERE e.experiment_id = ?;
-- autoConfirmAllowed：JSON_UNQUOTE(JSON_EXTRACT(e.spec_json, '$.autoConfirmAllowed')) = 'true'
-- stopAfterDate：JSON_UNQUOTE(JSON_EXTRACT(e.spec_json, '$.stoppingRules.stopAfterDate'))（null 则 window_end_date）
```

- `effectiveWindowEnd`：若 `stopAfterDate` 非空且 < `window_end_date` 用它，否则 `window_end_date`；比较日期（`LocalDate`）。
- 条件失败顺序固定（结果可重复）：A1 mode/runMode → A2 decision → A3 experiment 存在/REGISTERED/登记日 → A4 autoConfirmAllowed → A5 窗口 → A6 stopped → A7 规则对齐 → A8 preConfirm gate（含 deadline）→ A9 事务内复检。每条对应 `error_code` 列表见 §4.7。
- `stopping` 检查：`ExperimentStopGate.isStopped(experimentId)` = `EXISTS(quant_daily_experiment_stop) OR EXISTS(quant_evaluation_report where experiment_id=? and JSON_UNQUOTE(JSON_EXTRACT(stopping_json,'$.fired'))='true')`（COALESCE/空 JSON 处理为 false）。SQL 不依赖 3-09 的易变字段以外的缓存；A3 表只加速/可视化。
- 通过后事务（`DailyActionTxService.autoConfirm`，`TransactionTemplate` + `@Transactional` 独立 Bean）：
  `① SELECT decision FOR UPDATE → ② 若 status != DRAFT → 写 SKIPPED (AUTO_CONFIRM_ALREADY_CONFIRMED) 并 commit → ③ 重新查 stop/experiment（防并发）→ ④ QuantDecisionService.confirm(id,"system:a3-auto-confirm") → ⑤ upsert action SUCCESS → ⑥ INSERT audit A3_AUTO_CONFIRMED`（⑤⑥同事务；若 audit 插入失败则整个 confirm 回滚，保持可重试）。
  - A2 `confirm` 自己会校验 DRAFT、冻结 snapshot/memo、写 `DECISION_CONFIRMED`。A3 不绕过。
  - 自动确认后仍不创建订单，直到 `ORDER_CREATE`；若期间 deadline 过 → 后续 SKIPPED `FORMAL_WINDOW_CLOSED`。
- 若 `a3.auto-confirm.mode=OFF`：完全不进入本 gate（无 action rows）；只有 metrics 统计待确认数。不允许在请求里覆盖 mode。
- 建议测试 `AutoConfirmGateTest` 全组合（见 §10.1），含同一决策多次评估、human 已确认竞态、stop 同时触发等。

### 6.3 `ExperimentStopGate`（停止闸）

```sql
-- ① 3-09 最新报告任一 fired / A3 落过的首条
SELECT 1 FROM quant_daily_experiment_stop WHERE experiment_id = ?
UNION ALL
SELECT 1 FROM quant_evaluation_report
WHERE experiment_id = ?
  AND COALESCE(JSON_UNQUOTE(JSON_EXTRACT(stopping_json, '$.fired')), 'false') = 'true'
LIMIT 1;
```

- `DECISION_CREATE`（绑定该实验的 lane）、`AUTO_CONFIRM` 与 `ORDER_CREATE`（绑定实验且 CONFIRMED 的决策，含既有订单路径）都调用；任何命中 → SKIPPED `EXPERIMENT_STOPPED`（ORDER_CREATE 不得探测/收养/建单，见 §4.8）。其他实验/无实验 lane 不受影响。
- `EVALUATION` 在每次 `generate` 成功后若 `stopping.fired=true` → `INSERT IGNORE` 写入 stop 行（若已存在保留首次）；这意味着当天 EVALUATION 生成的新 stop 在**随后**的 run 才生效（同 run 的决策已创建/确认，不追溯撤回）。文档/测试说明该时序。
- 人工解除停止：**不提供 API**；如确需恢复需新的实验（新 experimentId，重新预登记/定义）；不得删除 stop 行或改报告来绕过（不变量 8）。

### 6.4 action 幂等协议（按类型）

| action_type | subject_key | 执行方式 | 成功 target | 失败/跳过（error_code 示例） | 重试行为 |
|---|---|---|---|---|---|
| `RULE_RUN` | laneKey | **同事务**：action + `QuantRuleService.run` | `RULE_RUN` / `runId` | 异常 → 回滚 → stage FAILED `RULE_RUN_FAILED` / `RULE_NOT_FOUND` | 无 action（回滚）→ 再跑；若 action SUCCESS 复用 |
| `DECISION_CREATE` | laneKey | 同事务：action + `QuantDecisionService.create` | `DECISION` / `decisionId` | 业务拒绝 → `SKIPPED`（`DECISION_CREATE_REJECTED` / `EXPERIMENT_*` / `EXPERIMENT_STOPPED`）；系统异常 → 回滚+FAILED | SUCCESS 复用；SKIPPED 跳过；FAILED 重做 |
| `ORDER_CREATE` | `<decisionId>\|<code>` | 预约 RUNNING → HTTP trade → SUCCESS；先 stop 闸 + probe | `ORDER` / `orderId` | 业务拒绝 → `SKIPPED ORDER_CREATE_REJECTED`；超时/5xx → `FAILED ORDER_CREATE_UPSTREAM_ERROR`；闸门 → `SKIPPED FORMAL_WINDOW_CLOSED/FORMAL_GATE_FAILED`；stop → `SKIPPED EXPERIMENT_STOPPED`（不探测/不收养）；既有单不合规 → `FAILED ORDER_EXISTING_NON_COMPLIANT`（§4.8） | SUCCESS/SKIPPED 跳过；FAILED 重做；RUNNING 先 probe |
| `AUTO_CONFIRM` | decisionId | 同事务：`confirm` + action + audit | `DECISION` / `decisionId` | gate 不满足 → `SKIPPED`（`AUTO_CONFIRM_*` / `FORMAL_WINDOW_CLOSED` / `FORMAL_GATE_FAILED`）；`AUTO_CONFIRM_ALREADY_CONFIRMED` | SUCCESS/SKIPPED 跳过；FAILED 重试 |
| `EVALUATION` | experimentId | 调 3-09 `generate`（其事务）→ 记 action（独立 tx） | `EVALUATION_REPORT` / `reportId` | `CONCURRENT_EVALUATE_RETRY` → FAILED（可重试）；其它 → FAILED；`EXPLORATORY` 仍 SUCCESS | SUCCESS/SKIPPED 复用；FAILED 重试（新 requestId；同数据 reportHash reused） |

- `FAILED` 重做前，先把 action 改为 RUNNING/清 error（同事务或单独 update）；若重做成功写 SUCCESS；若又失败保留错误。`attempt_id` 更新为当前 attempt；不修改已 `SUCCESS` 的 target/status（只可读）。
- `SKIPPED`（业务）在重试中不复活——这是幂等与「不反复尝试被拒业务」的语义；若操作者要重试某个被风控拒的订单，走 A2/FE-5 人工创建（不重置 action）。
- `actionSummary` = `{success, skipped, failed, reused}`；由 stage 在结束时聚合（可 SQL COUNT 或内存）。

### 6.5 订单幂等/收养细节（ORDER_CREATE）

1. **先探后建**：即使 action 不存在也先 `SELECT ... trade_order WHERE decision_id=? AND code=? AND side='BUY' ORDER BY order_id LIMIT 1`（若存在任何状态，按 found 收养；错配先校验 `decision_id` 对应的 decision.accountId/status）。
2. **预约**：`INSERT ... (status='RUNNING', attempt_id=now) ON DUPLICATE KEY UPDATE ...`（仅当原状态为 NULL/FAILED/RUNNING 时更新；SUCCESS/SKIPPED 不覆盖）。唯一键防止并发两个线程（虽然锁已保证）。对同日同 def 只有一把锁；不同 def 若有同一 decision? 不可能（decision 属于本 run 的 action）→ 但交叉 reconcile 查询按 `decision_id+code` 仍安全。
3. **trade 调用**：仅发 `POST /trade/orders`；无论响应丢失还是超时都先按步骤 1 probe 再决定是否重发：步骤 1 在每次重试**开始**做一次；如果本次 HTTP 调用异常（可能已建）→ 在本次立即再 probe 一次（确定是否已建）→ 有则 SUCCESS，无则 FAILED（留待下次重试）。
4. **状态**：`SUCCESS` target=orderId；`adopted=1` 仅当发现既有订单时写入；同 run 重试遇到 SUCCESS 不改 adopted。`FAILED` 记录 `ORDER_CREATE_UPSTREAM_ERROR`；下一次 stage 重试可重做。
5. **避免超额**：A2 对 `decision_id` 的 `FOR UPDATE` 与占用数量限制是最终防线；A3 不绕过；若 A2 拒绝（数量超、账户不符）→ business SKIPPED。
6. **status 变化**：A3 不修改订单状态；`execute` 才撮合，`cancel/amend` 仍人工。

### 6.6 待确认/续跑/过期 SQL 片段

```sql
-- v1.2 判定顺序：先按「可续跑的新确认」查询判 actionable（且 now<=deadline）→ 再判 pending DRAFT → 最后才 SUCCESS/no-op
-- pending DRAFT（由本 run DECISION_CREATE SUCCESS 产生）
SELECT COUNT(*) FROM quant_daily_action a
JOIN quant_decision d ON d.decision_id = a.target_id
WHERE a.daily_run_id = ? AND a.stage = 'DECISION_CREATE'
  AND a.action_type = 'DECISION_CREATE' AND a.status = 'SUCCESS'
  AND a.target_type = 'DECISION' AND d.status = 'DRAFT';

-- 可续跑的新确认（已 CONFIRMED 且本 run 尚无任意 ORDER_CREATE action 涉及该 decision）
SELECT d.decision_id FROM quant_daily_action a
JOIN quant_decision d ON d.decision_id = a.target_id
WHERE a.daily_run_id = ? AND a.stage = 'DECISION_CREATE' AND a.action_type='DECISION_CREATE'
  AND a.status='SUCCESS' AND a.target_type='DECISION' AND d.status='CONFIRMED'
  AND NOT EXISTS (SELECT 1 FROM quant_daily_action o
                  WHERE o.daily_run_id = a.daily_run_id AND o.stage='ORDER_CREATE'
                    AND o.action_type='ORDER_CREATE'
                    AND o.subject_key LIKE CONCAT(d.decision_id, '|%'));
-- now <= daily_run.formal_deadline_at 时才触发续跑；否则等待/过期

-- 过期（tick 或 advance）
UPDATE quant_daily_run SET status='EXPIRED', waiting_reason='CONFIRMATION_DEADLINE_PASSED',
       finished_at=NOW(3), updated_at=NOW(3)
WHERE status='WAITING_CONFIRMATION' AND formal_deadline_at < NOW(3);
```

### 6.7 3-09 调用一致性（实现注意）

- 调用方必须传 `asOfDate = daily_run.trade_date`，不能传 now 的日期；`operator` 传 `system:a3-daily`（A3 自动）且非空；写接口自身权限已由 A3 Controller 判过 `QUANT_MANAGE`。不要为 3-09 再 new HTTP 权限路径除非走 gateway（同进程直接 service 简单）。
- 读取响应键用防御式：`data.reportId/reportHash/conclusionLevel/sampleStatus/verdict/verdictReason`；`stopping` 为 `Map`，`fired` Boolean；`counts` 为 `Map`；`reused` Boolean 可能仅在 POST 响应。缺键记 null，不抛异常（除非关键 `reportId` 缺失 → FAILED `EVALUATION_BAD_RESPONSE`）。
- `stopping.fired=true` 后写 stop（§6.3）；不要立刻把当前已创建的 DRAFT 撤回/取消——语义是「不再新增样本/确认」，既有事实保留，3-09 的报告已把它们计入。后续 `ORDER_CREATE` 对绑定实验的决策（含既有订单路径）阻止自动建单/收养（§4.8）；`DECISION_CREATE`/`AUTO_CONFIRM` 同样跳过。
- 3-09 的 `reportId` 格式 `EV-<yyyyMMdd(asOf)>-<8hex>`，A3 不自己拼，直接用返回值；最多 48 字。
- 重试：每个 attempt 用新 `requestId`；若同一 attempt 内重复调用 same experiment（不应发生）→ 复用 action 前先查。
- 不改 `quant_evaluation_report` / `sample`；不插入任何 3-09 表。

### 6.8 B3/B0 前置校验代码要点

- B0 pipeline `P3_B0_DAILY_CLOSE` stage `STREAM_DAILY_CLOSE`；B3 `P3_B3_DAILY_LITE` stages `AUDIT_FULL`、`MARKET_QUALITY_SNAPSHOT`、`RECONCILE_STREAM_BATCH`。
- 读法：按 `(pipeline_definition_id, trade_date, stage)` UNIQUE 查 `quant_pipeline_run` 拿 `current_attempt_id` → `quant_pipeline_run_attempt.status/error_code`。若 `current_attempt_id` 为 NULL 或行缺失 → 不是 SUCCESS。
- 接受：B0 `SUCCESS`；B3 `AUDIT_FULL` / `RECONCILE_STREAM_BATCH` `SUCCESS`；`MARKET_QUALITY_SNAPSHOT` `SUCCESS` 或 `SKIPPED` 且 `error_code='WATCH_SCOPE_EMPTY'`。其余（含 `RUNNING`、`FAILED`、`CANCELLED`、其他 `SKIPPED`）→ `PREREQ_B3_NOT_READY`。
- B3 的 `RECONCILE_STREAM_BATCH` 返回 SUCCESS 但 `overallStatus=NEEDS_REVIEW` 时仍算前置成功（B3 设计如此）；A3 在 metrics/verify 中记录其 `overallStatus/unexplainedCount` 供人工看，不把其当 stage 失败（`CHAIN_VERIFY` 可选记 warning）。**不要**因 B3 不要求 A3 的 `CHAIN_VERIFY` 而反推。
- `AUDIT_FULL` 是当前态不是 T 日历史；A3 只在 GUARD 前置/记录中引用，不写入 manifest 的 `formalEligible` 计算（避免把当前态当历史事实）。B3 summary 在 manifest `b3Summary` 里仅信息性。

### 6.9 跨日确认与评估报告时序（v1.1，保留 T+1 09:30 前确认）

**决定（二选一，采 A）：** 保留 3-01/A3 的「确认/建单 ≤ `executionOpen(decision_date)=nextTradingDay(decision_date) 09:30`」（3-09 v1.1 F-04/F-07），**不**强制 `confirmed_at ≤ decision_date 23:59:59.999`。理由：不破坏 3-01 既有执行口径与 3-09 的 F-04/F-07 边界；业务影响仅是「T 日 `asOf=T` 的 3-09 报告不纳入在 T+1 09:30 前确认/建单的样本——它们在下一交易日 `asOf=T+1` 报告中才入样」。**不改 3-09 文档**；若 3-09 后续变更 due/asOf，以新版本为准并在本节记录。

**报告语义（3-09 v1.1；D=T，E=nextTradingDay(T)=execution_date）：**

- T 日 daily run `EVALUATION` 以 `asOfDate=T` 调用 3-09：D 的 `due = (E ≤ T) = false` → 3-09 记 **pendingDueCount**，**不入 sampleCount/分母**；若某决策 due 但 `confirmed_at > asOfEnd`（T 23:59:59.999）→ **notConfirmedCount**（同样不入分母）。T 报告**不会**因为 T+1 08:00 的确认而包含它；WAITING 续跑**不新建 EVALUATION attempt**（初始 asOf=T 的 action/report 保留，仍 pendingDue/不入样）。
- E 日 daily run 的 `EVALUATION` **固定以 `asOfDate=E` 调用 3-09**（每天的所有 eligible REGISTERED 实验）：D 此时 due（E≤E）且 `confirmed_at ≤ asOfEnd(E 23:59:59.999)` → 进 `sampleCount`；F-01–F-08 全过 → `formalSampleCount`；F-04/F-07 仍比较 `executionOpen(T)=E 09:30`；`frozen_at` ≤ asOfEnd（确认在 E 08:00 时 = E 08:00）。**这是它进入正式分母的路径**（或更晚 trading day 的 asOf 报告）。
- **A3 保证下一交易日会重算（不是只说 T 报告完成就结束）：** 每个 NORMAL daily run 的 EVALUATION 枚举全部 `status='REGISTERED' AND DATE(registered_at) <= tradeDate AND window_start_date <= tradeDate` 的实验，`asOfDate=tradeDate`；**不因前日报告存在或 action reused 而跳过**；不同 `asOfDate` 生成独立报告（同数据同 hash→reused；旧报告不变）。E 日 run 必含 EVALUATION→ANCHOR→CHAIN_VERIFY；若 E 日 run 失败/未跑，下一成功 trading day 的 EVALUATION（asOf=该日）仍会纳入 D，或 `retry` E 日 run；不会因「T 报告已生成」而永久漏掉。
- **T 日 WAITING 续跑：** T+1 00:00–09:30 人工 confirm 后，`POST /daily-runs`(T) 或 `tick` 发现 new confirmation → **只对 `ORDER_CREATE` 新 attempt**（完整 gate：`asOfDate=E`、`asOfEnd=E 23:59:59.999`、`now ≤ deadline`；create_time 在 E 09:30 前）；初始 run 已 SUCCESS 的 `EVALUATION`/`ANCHOR`/`CHAIN_VERIFY` **不新建 attempt**（复用原 attempt/action；EVALUATION 不重调 3-09，T 日 asOf=T 报告仍 pendingDue/不入样）→ `finalizeDailyStatus`（pending==0 → SUCCESS）。正式样本的计入体现在 **E 日 EVALUATION 的 asOf=E 报告**里；如需刷新 T run 的全链 manifest，调用 `POST .../verify`（只读、追加 replay，不建 stage attempt）。
- **tick 配套（v1.1 修正，§3.4/§3.6）：** 仅在 `readinessPrecheck` 通过时创建 today run（早盘 00:00–09:30 的 tick 不创建未就绪 run → 不会造出 FAILED 挡住收盘后日跑）；并扫描所有未终态 run（含前一日 `WAITING_CONFIRMATION`），T+1 08:00 确认后自动对 `ORDER_CREATE` 新建 attempt 续跑 T 日 run（已 SUCCESS 的 `EVALUATION`/`ANCHOR`/`CHAIN_VERIFY` 不新建 attempt）。
- **F-04/F-07 与 asOfEnd 的分工：** `confirmed_at ≤ executionOpen(decision_date)=E 09:30` 与 `confirmed_at ≤ asOfEnd`（针对 asOfDate 报告）是两件事：asOf=T 时，T+1 08:00 的 confirmed_at > asOfEnd(T) 且 due=false（pendingDue）故不入样；asOf=E 时 confirmed_at ≤ asOfEnd(E) 且 ≤ executionOpen(T) → 可入样。`A3FormalGate` 的 asOfDate 取 E（§6.1）——即「最早能纳入它的报告」的视角。
- **测试（§10.1 `A3CrossDayConfirmEvaluationTest`；§10.3 AC-15/AC-21）：**
  1. Clock=T 17:50（T 交易日）→ T 日 run：DECISION_CREATE→DRAFT（OFF 模式）；EVALUATION asOf=T：3-09 report `counts.pendingDueCount=1`、`sampleCount` 不含 D；记录 reportId/hash。
  2. Clock=E 08:00：人工 A2 confirm → A3 `start/tick` T 日 run → ORDER_CREATE 新 attempt → order `signal_date=T, trade_date=E, create_time=E 08:05`；EVALUATION 再调 asOf=T（report 仍不含 D，reused/旧报告不变）。
  3. Clock=E 17:50：E 日 NORMAL run → EVALUATION（asOf=E）→ 报告 `counts.sampleCount≥1`、`formalSampleCount≥1`（F 全过）；E 日 reportId ≠ T 日 reportId；action detail 记录新 reportId；lineage report→decision。
  4. 负例：E 09:31 确认 → `CONFIRMED_AFTER_EXECUTION_OPEN`（F-04）→ nonFormalCount（不进 formalSample）；E 08:00 确认但 E 09:31 建单 → `ORDER_CREATED_AFTER_EXECUTION_OPEN`（F-07）；T+1 早盘 tick 不创建 E 日 run（`NOT_READY`）但可续跑 T 日 WAITING。

---

## 七、失败恢复、停止条件与全链回放 manifest（实现级）

### 7.1 错误分类与重试策略（实现/测试对照）

| error_code 示例 | 归属 | action/stage 结果 | 可 / 自动重试？ | 恢复 |
|---|---|---|---|---|
| `TRADE_DATE_IN_FUTURE`、`CALENDAR_NOT_COVERED`、`NEXT_TRADING_DAY_MISSING`、`MARKET_BAR_NOT_READY`、`PREREQ_B0_NOT_READY`、`PREREQ_B3_NOT_READY`、`LANE_PRECONDITION_FAILED` | GUARD stage FAILED | stage FAILED | 人工 `retry`（修数据后） | 修日历/行情/前置/定义再 retry |
| `NON_TRADING_DAY`、`NO_ACTIVE_LANES` | GUARD 业务 SKIP | stage SKIPPED，daily SKIPPED | 否 | 不补偿；不制造下游 |
| `TRADE_EXECUTE_FAILED`、`REVIEW_FAILED`、`METRIC_*`、`RULE_*`、`DECISION_CREATE_FAILED`、`AUTO_CONFIRM_FAILED`、`ORDER_CREATE_UPSTREAM_ERROR`、`EVALUATION_UPSTREAM_ERROR`、`ANCHOR_BACKLOG_UNRESOLVED`、`CHAIN_RECONCILE_FAILED`、`CHAIN_VERIFY_INVALID`、`CHAIN_VERIFY_UPSTREAM_ERROR`、`UPSTREAM_*`、`INTERNAL_ERROR` | stage FAILED | stage FAILED | 人工 `retry`（故障修后）；业务类需调查 | 读 attempt.error/errorMsg，修上游后 retry；成功 action 复用 |
| `CONCURRENT_EVALUATE_RETRY` | EVALUATION action FAILED（stage 最终 FAILED） | FAILED | 人工 `retry`（或再次 tick? tick 不重试 FAILED；需 retry） | 稍后 retry（3-09 可重试） |
| `ORPHANED_ATTEMPT` | attempt FAILED（daily 可能 RUNNING→续跑） | 重启续跑 | 是（start/tick 自动） | 下个 start/tick 继续；或 retry |
| `EXPERIMENT_NOT_FOUND/NOT_REGISTERED/NOT_YET_REGISTERED/WINDOW_CLOSED/STOPPED` | DECISION_CREATE action SKIPPED | stage 仍 SUCCESS | 否 | 不创建该 lane 样本；修定义/换实验需新 run |
| `AUTO_CONFIRM_*`、`FORMAL_WINDOW_CLOSED`、`FORMAL_GATE_FAILED` | AUTO_CONFIRM action SKIPPED | stage 仍 SUCCESS | 否（重试亦跳过） | 人工确认（若未过 deadline）/保持 DRAFT；过期 → EXPIRED |
| `ORDER_CREATE_REJECTED`、`DECISION_CREATE_REJECTED` | action SKIPPED | stage 仍 SUCCESS | 否（A3 自动） | 人工在 A2/FE-5 处理；查 reject 原因 |
| `METRIC_UNIVERSE_EMPTY` | stage FAILED | FAILED | 人工 retry（修成员后） | 查 quant_industry_member / rule.industry_code |

- **基础设施/未知** → `FAILED` 并显示；**可预期业务** → `SKIPPED`/计数，不 fail stage。实现中区分靠：领域校验（返回结果结构/已知 `BizException` 文案） vs 传输异常/`resultCode=1` 的通用错误。不要用"被拒就重试"；不要吞掉异常。
- **重试不重置已成功结果**：`SUCCESS/SKIPPED` 的 action 在重试中直接复用；`FAILED` 才重做。重试的 API 是 `POST .../retry`（只允许 `FAILED`）；`tick` 不自动 retry（只对崩溃 RUNNING 孤儿自动续跑）。
- `attempt.metrics_json` 的 `warnings/knownLimitations` 在每次 attempt 写入；旧 attempt 不变。

### 7.2 崩溃窗口与恢复（逐条核对）

| 崩溃点 | 磁盘状态 | 下次拿锁后的结果 |
|---|---|---|
| 事务 A（建 attempt）提交前 | 无新 attempt；daily 仍 PENDING/RUNNING | 以新 attempt 重来 |
| quant action + effect 同一事务提交前 | 两者皆无（事务回滚） | 重试时重新执行，无重复 |
| quant action+effect 已提交，attempt 终态未写 | daily RUNNING；attempt RUNNING；action SUCCESS；领域对象存在 | 孤儿 attempt→FAILED(ORPHANED)；新 attempt 找 firstNeedingAttempt 重跑该 stage；该 action SUCCESS 复用（无新领域对象） |
| ORDER_CREATE：action RUNNING 已写 → HTTP 已成功 → 还没回写 SUCCESS | action RUNNING；trade_order 存在 | 新 attempt 重跑 ORDER_CREATE：探测到既有订单 → action SUCCESS(adopted=1)；不重复建单 |
| ORDER_CREATE：action RUNNING → HTTP 未发出 | action RUNNING；无 order | 重跑时探测无订单 → 重新预约并建单 |
| ORDER_CREATE：HTTP 超时但 trade 已建 | 同「已建」 | 本次 probe 找到 → SUCCESS；否则 FAILED（下轮再 probe） |
| EXECUTE_ORDERS：HTTP 完成但 attempt 终态未写 | attempt RUNNING；成交/凭证已生成 | 新 attempt 重调 execute；trade 同日幂等 → 不重复成交/凭证；再写 attempt SUCCESS |
| REVIEW：写完 review 行但 attempt 终态未写 | attempt RUNNING；review 已存在 | 新 attempt：候选查询排除已有 review → 不重复；旧 attempt 孤儿 FAILED |
| RULE_RUN / DECISION_CREATE / AUTO_CONFIRM 同事务 | 无半成品 | 重跑同事务；无重复 |
| EVALUATION：3-09 报告已生成、action 未写 | 报告存在；action 无 | 新 attempt 新 requestId → 3-09 reportHash 同数据返回 reused（同一 reportId）→ 写 action SUCCESS |
| EVALUATION：stop 行已写、action 未写 | stop 行存在；action 无 | 重试 generate 返回 reused；写 action；INSERT IGNORE stop 不变 |
| ANCHOR：anchor/reconcile 已执行但 attempt 未终态 | 新块/对账行存在 | 新 attempt 再 verify → unanchored=0 → noop，reconcile 再记一条；不重复存证 |
| CHAIN_VERIFY：replay 已 INSERT、attempt 终态未写 | replay 存在 | 新 attempt 再计算同 manifest hash → 复用 replay（reused），不新增 |
| 任意 stage：attempt 终态事务已提交、后续 stage 未跑 | daily RUNNING（若还有 stage） | firstNeedingAttempt 从未跑的 stage 起继续（成功阶段不重做） |
| 锁连接断/进程被 kill | MySQL 自动释放锁；attempt 可能 RUNNING | 下一次 start/tick/retry 拿锁 + 孤儿收口 |

### 7.3 停止条件与人工恢复（运行手册级）

- **自动停止**：任一 stage FAILED → 不再执行任何下游 stage（后续 attempt 不创建）；daily_run=FAILED；`CHAIN_VERIFY` 若已跑其它阶段失败则未跑。异常/矛盾立即停，不静默继续。
- **不自动**：对 FAILED 不自动 retry（除崩溃 RUNNING 的孤儿续跑）；对 WAITING 到期只置 EXPIRED；对已 SUCCESS/SKIPPED/CANCELLED/EXPIRED 不再推进；对 stopped 实验不新增样本/确认；对 deadline 后的自动确认/建单不做。
- **人工动作**：`retry`（FAILED）、`cancel`（停止自动化；不撤单不删事实）、`verify`（生成/复用 manifest 只读）、`PUT pipeline status=PAUSED`（阻止新 run；进行中仍走完；要立即停用 cancel）、将 `A3_AUTO_CONFIRM_MODE` 改回 `OFF` 重启 quant。
- **必须人工查根因**（不得当「刷屏」）：`quant_daily_run` FAILED、`CHAIN_VERIFY_INVALID`、`/trade/reconcile` 三项非 0、`/chain/verify` invalid、`ERROR/Exception` 日志；修复后先 `verify`/`retry` 再宣称完成。不得手改 a3 表/篡改 attempt 来掩盖失败（唯一允许的终态修正是本设计里的孤儿收口）。
- **停用**：停 cron/CLI 调用即可停自动触发；已有 run 不自动变终态（由操作者 cancel）；A3 表保留，清理需人工备份后 DROP（非自动）。停自动确认：改 `A3_AUTO_CONFIRM_MODE=OFF` 重启 quant（旧 run 的 auto_confirm_policy 快照仍按旧 mode — 若旧 run 尚未到 AUTO_CONFIRM，会按快照执行旧 mode，这是设计快照的语义；因此紧急停要在重启同时 cancel 等待/未到的 run，或保留 config 在启动前改并接受快照语义）。**注意**：如果担心旧快照 mode 仍生效，建议 emergency 方案是 `cancel` 所有未完成 run 后再切 mode；文档写明。
- **过期**：`tick` 或 `advance` 将 WAITING 超 deadline 的置 EXPIRED；不自动建单。

### 7.4 `DailyReplayService` / manifest 实现细节

**构建输入（只读）**：daily_run、本 run 的 ledger latest attempts（不含 CHAIN_VERIFY 自身）、actions（DECISION_CREATE/AUTO_CONFIRM/ORDER_CREATE/EVALUATION）、相关 decisions/orders/fills/voucher_link/journal_entry/chain_record、lane accounts、B3 summary、3-09 reports（从 actions 的 reportId 查 `quant_evaluation_report`）。

**manifest_json 形状（v1；字段缺省用 null/[]，不要省略键）**：

```json
{
  "schemaVersion": "a3-chain-replay-v1",
  "scope": {"dailyRunId":"QDR-...","tradeDate":"2026-12-28","executionDate":"2026-12-29","runMode":"NORMAL"},
  "dailyRunStatus": "WAITING_CONFIRMATION",
  "stages": [
    {"stage":"GUARD","status":"SUCCESS","attempt":1,"attemptId":"QPA-...-0001"},
    {"stage":"EXECUTE_ORDERS","status":"SUCCESS","attempt":1,"attemptId":"QPA-...-0001"}
  ],
  "reports": [
    {"experimentId":"EXP-...","reportId":"EV-...","reportHash":"...","conclusionLevel":"EXPLORATORY",
     "sampleStatus":"WINDOW_OPEN","verdict":null,"stoppingFired":false}
  ],
  "decisions": [
    {"decisionId":"QD-...","status":"CONFIRMED","source":"RULE","experimentId":null,
     "backfill":false,"formalEligible":true,"formalReasons":[],
     "orderIds":["ORD-..."],"fillIds":["FILL-..."],"entryIds":["..."],
     "orderCount":1,"fillCount":1,"voucherCount":1}
  ],
  "counts": {"decisions":1,"orders":1,"fills":1,"vouchers":1,"formalEligible":1,"nonFormal":0,"reports":1},
  "checks": [
    {"code":"STAGES_COMPLETE","ok":true},
    {"code":"DECISION_LINKS","ok":true},
    {"code":"ORDER_FILL_VOUCHER","ok":true},
    {"code":"A3_FORMAL_GATE","ok":true},
    {"code":"TRADE_RECONCILE","ok":true},
    {"code":"CHAIN_VERIFY","ok":true},
    {"code":"EVALUATION_LINKS","ok":true},
    {"code":"STOP_CONSISTENCY","ok":true},
    {"code":"STAGE_RUNS_UNIQUE","ok":true}
  ],
  "b3Summary": {"reconcileOverall":"CONSISTENT","unexplainedCount":0},
  "issues": [],
  "warnings": [],
  "knownLimitations": ["LEGACY_RULE_MEMBERS_NOT_PIT","LEGACY_RULE_DEFINITION_NOT_HISTORIZED"]
}
```

- **不进入 manifest**（避免易变/自指）：`generatedAt/createdBy/verifiedBy`、CHAIN_VERIFY 自身 attempt、`reused`、本 replayId（由 hash 后生成）。`stages` 只列 up-to-ANCHOR（NORMAL）/EVALUATION（BACKFILL）且取 latest attempt 的 status/attempt/attemptId；此段不因重试 CHAIN_VERIFY 而变化（除非后续又重跑前面 stage 成功）。
- **checks 实现**：
  - `STAGES_COMPLETE`：`stageList(runMode)` 去掉 `CHAIN_VERIFY` 的每个 stage 都有 latest attempt，且状态为 SUCCESS（BACKFILL 同理；NORMAL 的 GUARD 也需 SUCCESS）。缺失/非 SUCCESS → ok=false + issue `STAGE_INCOMPLETE:<stage>`。
  - `STAGE_RUNS_UNIQUE`：查询 `quant_pipeline_run WHERE pipeline_definition_id=? AND trade_date=?` 的 stage 计数与预期（stageList 排除 CHAIN_VERIFY）一致、无多余/重复（唯一键保证）；issue `STAGE_RUN_MISMATCH`。
  - `DECISION_LINKS`：对 `DECISION_CREATE` 成功 action 的 target_id：`quant_decision` 存在；对每个 `ORDER_CREATE` 成功 action 的 target_id → `trade_order.decision_id` 一致；`quant_decision_item` 对每个 order 的 code 存在（若订单是 A3 创建的）；无 `decision_id` 指向不存在决策（在本次范围）；任何不符 → issue `DECISION_LINK_MISMATCH`。
  - `ORDER_FILL_VOUCHER`：对每个本日跑决策的 orders：fills（`trade_fill WHERE order_id`）→ 每条 fill 有 `trade_voucher_link` row 且对应 `journal_entry` 存在；若 fill 无 link → `FILL_WITHOUT_VOUCHER`；link 无 entry → `VOUCHER_ENTRY_MISSING`；**无 fill 的 order 是合法**（未成/EXPIRED），不算 issue。可选校验 fill qty/金额非负/不超过 order qty（不重算费用）。
  - `A3_FORMAL_GATE`：对本日跑 A3 创建的所有 orders（仅 `ORDER_CREATE` SUCCESS 且 `adopted=0` 的目标；`adopted=1` 不判）：其决策按 §6.1 `evaluate` 计算；若任一由 A3 建的订单对应的决策现在 formalEligible=false → issue `A3_ORDER_ON_NON_FORMAL_DECISION`；若 action detail 中 `formalGate` 非 true → issue。并统计 formalEligible/nonFormal 计数（含无订单的决策）。**不**因 no-trade/DRAFT/EXPLORATORY 判 invalid。
  - `TRADE_RECONCILE`：对快照里 enabled lanes 的去重 accountId 调 `GET /trade/reconcile?accountId=`；`diffCash/diffCost/diffPnl` 用 `new BigDecimal(str).compareTo(ZERO)!=0` → issue `TRADE_RECONCILE_DIFF`，detail `{accountId,diffCash,diffCost,diffPnl}`；API 错误 → 本 check false + issue `TRADE_RECONCILE_UNAVAILABLE`（stage FAILED via CHAIN_VERIFY invalid? 或 upstream error → FAILED）。建议 API 不可用 → `CHAIN_VERIFY_UPSTREAM_ERROR`（不是 invalid）。
  - `CHAIN_VERIFY`：调 `GET /chain/verify`：`valid==true && chainValid==true` 且 `mismatchedVouchers==0/mismatchedAudit==0/mismatchedPeriods==0`；对本日跑 decisions 的 distinct entryIds 逐个调 `GET /chain/records/VOUCHER/{entryId}`：`proofValid==true && currentMatches==true`；凭证无存证记录 → `VOUCHER_NOT_ANCHORED`；proof 请求 1000 → issue。若 entryIds 为空 → 空真（无凭证日不虚报失败）。
  - `EVALUATION_LINKS`：对 `EVALUATION` SUCCESS actions：`quant_evaluation_report` 存在 `report_id=target_id` 且 `report_hash=detail.reportHash`，且 `conclusion_level/sample_status` 与 detail 一致（不一致 → `EVALUATION_REPORT_MISMATCH`）；缺报告 → issue。
  - `STOP_CONSISTENCY`：对 actions detail 中 stoppingFired=true 的 experiment：`quant_daily_experiment_stop` 有行且 reportId 匹配；缺 → `STOP_ROW_MISSING`。反向：stop 行的 reportId 对应 fired?（可选）。
  - `ISSUES`: 结构化 `{code, stage?, decisionId?, orderId?, fillId?, entryId?, accountId?, message}`；`issueCountByCode` 由代码统计。issues 上限 200 条（`issueCount` 仍真实）；超过时 issue 列表截断但在 manifest `truncatedIssues=true` 标注。
- **hash/存储**：`manifest_hash=sha256Hex(R2CanonicalJson.canonical(manifestJson))`；以 `(daily_run_id, manifest_hash)` 找 `quant_chain_replay`：存在 → `reused=true`；否则生成 `replay_id=QCR-<yyyyMMdd(T)>-<8hex>` 并插入（valid=issues empty；issue_count；issues_json=issues）。并发由唯一键兜底（DuplicateKey → 重读）。`created_by` = 本 stage 的 operator（system:a3-daily 或 verify 的人工）。
- `POST verify`：用同一 build 逻辑，不创建 attempt，不改 daily_run 状态；`reused` 规则同；写 audit `A3_DAILY_RUN_VERIFIED`（detail 含 replayId, valid, issueCount, reused）。若 build 时上游失败 → API 1000（不写半成品 replay；可将失败记 log）。
- `GET daily-runs/{id}/replays`：查 `quant_chain_replay WHERE daily_run_id=? ORDER BY created_at DESC, replay_id DESC` → 分页（total 真）。`GET replays/{replayId}` 返回 manifestJson 结构+issues。

### 7.5 `DailyLineageService`（只读图）

- **节点**：`{key:"TYPE:id", type, id, label, status?, meta}`；type 枚举：`DAILY_RUN, STAGE_ATTEMPT, EVALUATION_REPORT, EXPERIMENT, DECISION, ORDER, FILL, ENTRY, CHAIN_BLOCK`（`key` 唯一；同 id 去重）。为简洁：`DAILY_RUN → STAGE_ATTEMPT`、`STAGE_ATTEMPT → DECISION/EVALUATION_REPORT`（按 action/stage）、`EVALUATION_REPORT → EXPERIMENT`、`EXPERIMENT → DECISION`（本 run 的 decisions 且 experiment_id 匹配；或报告样本中本 run 的）、`DECISION → ORDER`、`ORDER → FILL`、`FILL → ENTRY`、`ENTRY → CHAIN_BLOCK`（从 chain_record 的 block_height）、`EVALUATION_REPORT → DECISION`（若该报告 sample 包含该决策；只对本 run decisions 避免整表巨图）。边 `{from, to, relation}`：`HAS_ATTEMPT / PRODUCED / EVALUATES / HAS_DECISION / HAS_ORDER / HAS_FILL / BOOKED_TO / ANCHORED_IN / EVALUATED_IN`，按 from/to/relation 去重排序。
- **装配 SQL 概要**：
  - 本 run decisions：`quant_daily_action`（DECISION_CREATE SUCCESS）→ `quant_decision`；
  - orders：`trade_order WHERE decision_id IN (...)`；
  - fills：`trade_fill WHERE order_id IN (...)`；
  - links/entries：`trade_voucher_link l LEFT JOIN journal_entry e ON e.entry_id=l.entry_id WHERE l.fill_id IN (...)`；
  - chain blocks：`chain_record WHERE record_type='VOUCHER' AND biz_key IN (entryIds)` → block_height；
  - reports：EVALUATION actions + `quant_evaluation_report`；experiments 从 report/decisions。
- **上限**：默认 2000 节点/边；超 → `truncated=true` + 真实 `nodeCount/edgeCount` 仍可给（COUNT 或估算）；不伪造分页。图排序：按类型+id 字典序，边按三元组。只读，不写 `data_lineage`（避免混同数据血缘）。
- 失败：缺失的 order/fill/entry 不会让 API 500；会返回对应节点缺省并在 `warnings` 或直接用 replay issues（lineage 接口从最近 replay 的 issues 也可显示，若没有 replay 则 `warnings` 说明）。lineage 只读；不会修改任何表。

### 7.6 `DailyAttentionService`（卡片）与 overview 装配（字段）

- 卡片数据结构：`{type, severity, title, summary, refs:{dailyRunId?, decisionId?, experimentId?, reportId?, replayId?}, actions:[{kind, label?}]}`；排序 severity（HIGH→LOW）+ type。
- 规则（按 tradeDate 最新 NORMAL run；`GET attention?tradeDate=`）：
  1. `latest NORMAL run.status=FAILED` → `DAILY_RUN_FAILED`（HIGH；summary=currentStage+errorCode；refs dailyRunId；actions `OPEN_DAILY_RUN`, `RETRY`（FE 按权限显示））。
  2. `status=WAITING_CONFIRMATION` 且 `pending>0` → `DAILY_RUN_WAITING_CONFIRMATION`（MEDIUM；summary=待确认 N；actions `OPEN_DECISIONS`）。
  3. `status=EXPIRED` → `DAILY_RUN_EXPIRED`（LOW；summary=deadline）。
  4. `latestReplay && valid=false` → `CHAIN_VERIFY_INVALID`（HIGH；summary=issueCount；actions `OPEN_REPLAY`）。
  5. 最近 EU 有 `quant_daily_experiment_stop`（stopped_at 在 tradeDate 当日或最近？）→ `EXPERIMENT_STOPPED`（HIGH；summary=experimentId + triggered；actions `OPEN_REPORT`）。本设计可列出最近 7 天 stop 相关（具体由实现定，文档列最少）。
  - 无卡片 → `cards: []`。
- Overview：对 `tradeDate`（缺省 = 最近 daily_run 的 trade_date；若无 run 用 today）列出全部 ACTIVE 定义及最新 run summary；可选 `counts`=卡片数；无 run → `latestRun:null`，无 cards 对应项（不算错误）。`asOf` 用 Clock。
- 只读、无副作用（不写 EXPIRED；读时返回 `confirmationWindowClosed`）。

---

## 八、FE-6 / FE-7 契约（Kimi 实现；本轮不改 frontend）

### 8.1 TS 类型（建议；最终以 API-DOCUMENT/typegen 为准）

```ts
export type A3RunStatus =
  | 'PENDING' | 'RUNNING' | 'WAITING_CONFIRMATION' | 'SUCCESS'
  | 'FAILED' | 'CANCELLED' | 'SKIPPED' | 'EXPIRED';
export type A3RunMode = 'NORMAL' | 'BACKFILL';
export type A3StageCode =
  | 'GUARD' | 'EXECUTE_ORDERS' | 'REVIEW' | 'METRIC' | 'RULE_RUN'
  | 'DECISION_CREATE' | 'AUTO_CONFIRM' | 'ORDER_CREATE'
  | 'EVALUATION' | 'ANCHOR' | 'CHAIN_VERIFY';

export interface A3StageView {
  stage: A3StageCode;
  status: 'PENDING' | 'RUNNING' | 'SUCCESS' | 'FAILED' | 'SKIPPED' | 'CANCELLED';
  runId: string; attempt: number; attemptId: string;
  startedAt: string | null; finishedAt: string | null; durationMs?: number | null;
  errorCode: string | null; errorMsg: string | null;
  metrics?: Record<string, unknown>;
}
export interface A3ReplayRef {
  replayId: string; manifestHash: string; valid: boolean; issueCount: number;
}
export interface A3LatestRunLite {
  dailyRunId: string; pipelineDefinitionId: string; tradeDate: string;
  runMode: A3RunMode; status: A3RunStatus; currentStage: string | null;
  waitingReason: string | null; executionDate: string | null;
  formalDeadlineAt: string | null; pendingConfirmationCount: number;
  confirmationWindowClosed: boolean; triggeredBy: string; triggerSource: string;
  startedAt: string | null; finishedAt: string | null;
  latestReplay: A3ReplayRef | null;
}
export interface A3DailyRunSummary extends A3LatestRunLite {}
export interface A3DailyRunDetail {
  dailyRun: A3LatestRunLite & {
    pipelineDefVersion: number; ledgerPipelineDefinitionId: string; runSeq: number;
    dataCutoff: string | null; definitionHash: string; backfillReason: string | null;
    requestId: string | null; createdAt: string; updatedAt: string;
    canRetry: boolean; canCancel: boolean;
  };
  definitionSnapshot: A3DailyDefinition;
  autoConfirmPolicy: { mode: 'OFF' | 'EXPERIMENT_ONLY'; capturedAt: string; source: string } | null;
  stages: A3StageView[];
  pendingDecisions: { decisionId: string; ruleId: string | null; accountId: string;
                      decisionDate: string; status: string; experimentId: string | null }[];
  reports: { experimentId: string; reportId: string; reportHash: string;
             conclusionLevel: string; sampleStatus: string; verdict: string | null;
             stoppingFired: boolean; reused?: boolean }[];
  latestReplay: A3ReplayRef | null;
  counts: { decisions: number; pendingConfirmation: number; orders: number;
            reviews: number; evaluations: number };
  links: { lineage: string; replays: string };
}
export interface A3LaneDef {
  laneKey: string; ruleId: string; accountId: string; portfolioId: string;
  totalBudget: string; maxItems: number; exitPolicy: Record<string, unknown> | null;
  experimentId: string | null; note: string | null; enabled: boolean;
}
export interface A3DailyDefinition {
  schemaVersion: 'a3-daily-def-v1'; lanes: A3LaneDef[];
  dataReadiness: { minBarRows: number; requireB0DailyClose: boolean; requireB3Daily: boolean };
}
export interface A3Overview {
  tradeDate: string; asOf: string;
  pipelines: { pipelineDefinitionId: string; pipelineName: string; definitionVersion: number;
               status: string; latestRun: A3LatestRunLite | null }[];
}
export interface A3AttentionCard {
  type: 'DAILY_RUN_FAILED' | 'DAILY_RUN_WAITING_CONFIRMATION' | 'DAILY_RUN_EXPIRED'
      | 'CHAIN_VERIFY_INVALID' | 'EXPERIMENT_STOPPED';
  severity: 'HIGH' | 'MEDIUM' | 'LOW';
  title: string; summary: string;
  refs: { dailyRunId?: string; decisionId?: string; experimentId?: string;
          reportId?: string; replayId?: string };
  actions?: { kind: 'OPEN_DAILY_RUN' | 'OPEN_DECISIONS' | 'OPEN_REPORT' | 'OPEN_REPLAY' | 'RETRY'; label?: string }[];
}
export interface A3LineageNode {
  key: string; type: 'DAILY_RUN' | 'STAGE_ATTEMPT' | 'EVALUATION_REPORT' | 'EXPERIMENT'
              | 'DECISION' | 'ORDER' | 'FILL' | 'ENTRY' | 'CHAIN_BLOCK';
  id: string; label?: string; status?: string | null; meta?: Record<string, unknown>;
}
export interface A3LineageResponse {
  nodes: A3LineageNode[];
  edges: { from: string; to: string; relation: string }[];
  truncated: boolean; nodeCount?: number; edgeCount?: number;
}
export interface A3ExperimentStatus {
  experimentId: string; stopped: boolean; stopsAt?: string | null;
  stopReportId?: string | null; stopTriggered?: string[];
  latestReport: { reportId: string; asOfDate: string; conclusionLevel: string;
                  sampleStatus: string; verdict: string | null; stoppingFired: boolean } | null;
  latestRunRefs: { dailyRunId: string; tradeDate: string; outcome: string }[];
}
```

### 8.2 FE-6（实时风险与运营中心 / 今日决策台）页面最小契约

- **入口**：沿用既有 `/trade/operations` 的「日跑」区域或 FE-6 运营视图的子页签；**不新建平行运营大页面**。今日决策台按统一卡片协议消费 `GET /quant/automation/attention`。
- **状态条**：`status` 标签——`SUCCESS`「成功」、`WAITING_CONFIRMATION`「待人工确认」、`FAILED`「失败」、`EXPIRED`「已过期（未在截止前确认/建单）」、`SKIPPED`「跳过（非交易日/无活动 lane）」、`CANCELLED`「已取消」、`RUNNING`「运行中」、`PENDING`「待开始」；同时显示 `tradeDate`、`currentStage`、`formalDeadlineAt`、`triggeredBy`、`confirmationWindowClosed`。
- **阶段时间线**（按 `stages[]` 原顺序显示）：stage 中文名、status、attempt 次数、attemptId、startedAt/finishedAt、errorCode/errorMsg 摘要；点击展开 `metrics` 关键计数（GUARD→barCount/b3；EXECUTE→filled/rejected/skipped/expired；REVIEW→reviewed/notReady；METRIC/RULE→行业/命中；DECISION→决策 ids/跳过原因；AUTO_CONFIRM→autoConfirmed/pending；ORDER→created/adopted/rejected；EVALUATION→reportId/结论等级/sampleStatus/stopping；ANCHOR→valid；CHAIN_VERIFY→valid/issueCount）。attempt 历史链接到 `/quant/bigdata/pipeline-runs/{runId}`（复用现有 B0 视图）。
- **待确认**：`pendingDecisions` 列表（decisionId/ruleId/accountId/decisionDate）→ 跳 FE-5 决策详情/确认（不在此页直接 confirm）；`WAITING_CONFIRMATION` 时显示「人工确认后系统会继续建单（截止 formalDeadlineAt）」；`EXPIRED` 时**不**显示「可自动建单」。
- **失败/重试**：`FAILED` 显示 `currentStage + errorCode + errorMsg`；仅 `canRetry && 有 QUANT_MANAGE` 才显示「重试」（独立确认弹窗；调用 `POST .../retry`）；`CANCELLED`/`SUCCESS` 无重试；按钮非默认自动执行。`GET detail` 的 `canCancel` 对应「取消自动化」（必填原因）。本阶段前端是否实现按钮不在 A3 scope，但契约允许 FE 后续实现并须带权限/确认。
- **全链回放**：`latestReplay` 显示 ✓/✗、issueCount、manifestHash 短串、replayId；「查看 lineage」跳 `GET .../lineage`（现算）或渲染节点/边表；issue list 只展示 code + 引用 id + 短说明（最多 N 条）。verify 按钮（如需）须 QUANT_MANAGE + 显式确认。
- **今日决策台卡片**（`attention`）：`DAILY_RUN_FAILED` → 显示「今日日跑失败：{currentStage} / {errorCode}」；`DAILY_RUN_WAITING_CONFIRMATION` → 「有 N 个决策待你确认」（跳 FE-5）；`DAILY_RUN_EXPIRED` → 「已过确认截止，未自动确认/建单」；`CHAIN_VERIFY_INVALID` → 「全链校验失败（N 项）」；`EXPERIMENT_STOPPED` → 「实验已停止新增样本」（跳 3-09 报告）。点击卡片进入对应 detail/报告；不直接调用写操作（除按权限/确认后的 retry）。
- **显示纪律**：`EXPLORATORY` 不显示为正式/通过；BACKFILL 加「回溯/非正式」徽标；`EXPERIMENT_ONLY` mode 可显示；仅展示后端返回字段，不在前端计算/补 0；错误使用 `errorInfo` 前缀；loading/空态/错误态都要有（沿用前端约定）；不直连数据库/下游端口，只经 `src/api/http.ts`。

### 8.3 FE-7（研究与实验工作台）契约

- 实验详情/评估页：读 `GET /quant/automation/experiments/{experimentId}/status`、既有 `GET /quant/research/evaluations?experimentId=` 与 `GET /quant/research/evaluations/{reportId}`；显示 `stopped`、`stopReportId`、`stopTriggered`、`latestReport` 的 `conclusionLevel/sampleStatus/verdict/stoppingFired`；有报告链接到 3-09 报告页；`latestReport=null` → 「尚未生成评估」。
- 若显示「日跑记录」：用 `GET /quant/automation/daily-runs?experimentId=…` 的 summary 列表；点击进 `/trade/operations` 日跑详情（不复制一套写操作）。
- `EXPLORATORY` 为主视觉并有明确「仅探索性描述，不是策略有效」；`CRITERIA_MET` 文案沿用 3-09（达到预登记成功标准，仅限该实验窗口与样本）；不出现「验证通过/策略有效/推荐买入」；BACKFILL/nonFormal 数字来自报告 counts，不在前端自算。
- 本轮 FE 不改；以上 TS 类型与字段为后续实现依据（typegen 由 Lead 在 API-DOCUMENT 收口后生成）。

### 8.4 契约测试（实现后）

- 对 `GET daily-runs/{id}` 和 `overview` 返回的键与 §8.1 TS 字段逐项对拍（类似 R2DetailContractTest）。
- `attention` 卡片 enum/severity 映射、`pendingDecisions` 空数组、`latestReplay=null` 不被当错误、`confirmationWindowClosed` 布尔。
- 前端若未实现（本阶段）：契约测试在后端即可；不手改 `src/api/types/*`（后续 `npm run typegen`）。

---


## 九、CLI、配置、健康检查与运维（实现级）

### 9.1 `scripts/daily-run-ops.sh` + `scripts/daily_run_ops.py`

- `daily-run-ops.sh` 为薄 bash（`exec python3 scripts/daily_run_ops.py "$@"`），沿用 `b3-ops.sh`。Python 只用标准库（urllib/argparse 或与现有 parse_opts 风格一致），无新依赖、无 venv（宿主 python3）。
- 认证：调用 `scripts/docker-healthcheck.py` 的登录方式：`POST {GATEWAY}/login`（form `username=admin&password=admin123`，可用 `HAKIRA_ADMIN_USER/HAKIRA_ADMIN_PASSWORD` 覆盖）→ token → 调 `/quant/automation/**` 带 `Authorization: Bearer <token>`；写请求另带 `X-User-Name: <operator>`（默认 `--operator` 或 env `A3_OPERATOR` 或 `$USER`；空 → 报错退出 2）。不打印密码/token（只打印脱敏摘要）。GATEWAY 默认 `http://localhost:9000`（env `HAKIRA_GATEWAY_URL` 可覆盖）。
- 通用退出码：`0` 成功（`status∈{SUCCESS,WAITING_CONFIRMATION,SKIPPED,EXPIRED?}` 视命令说明；verify：valid=true；`tick` 无 FAILED 结果）、`1` 业务失败（daily FAILED、verify valid=false、无意义的状态调用、API 返回 resultCode=1 的非锁错误）、`2` 参数/配置错误、`3` `DAILY_RUN_LOCK_BUSY`。子脚本 `prereq` 的退出码原样返回（同样 0/1/2/3）。
- 子命令：

| 命令 | 参数/行为 | 退出码 |
|---|---|---|
| `prereq --trade-date T [--collect] [--as-of ISO] [--operator NAME]` | 若 `--collect`：先 `bash scripts/market-collect-daily.sh`；再 `bash scripts/bigdata-ops.sh daily-close --trade-date T`；再 `bash scripts/b3-ops.sh daily --trade-date T [--as-of ISO]`（如 CLI 传入）。逐条继承 stdout/stderr；失败即停；**不**调用 A3。 | 子命令 rc（0/1/2/3） |
| `run --trade-date T --pipeline P [--mode NORMAL|BACKFILL] [--reason ...] [--request-id ...] [--operator ...]` | `POST /quant/automation/daily-runs`；打印 `dailyRunId/status/currentStage/pendingConfirmation/关键 counts`；`FAILED`→1；else 0（WAITING/SKIPPED/SUCCESS 都 0）；锁忙→3；请求/参数错误→2 或 1（API 业务） | 0/1/2/3 |
| `tick [--pipeline P] [--operator ...]` | `POST /quant/automation/tick`；打印各 outcome；有 `FAILED` 或 API 错误 →1；锁忙结果作为结果项（不作为整命令失败？建议：结果为 LOCK_BUSY 时退出 3）；无失败 →0 | 0/1/2/3 |
| `retry --daily-run-id ID [--operator ...]` | `POST .../retry`；打印 detail；FAILED→1；成功→0；锁忙 3；非法状态→1/2 | 0/1/2/3 |
| `cancel --daily-run-id ID --reason TEXT [--operator ...]` | `POST .../cancel`；缺 reason →2；成功→0 | 0/1/2/3 |
| `verify --daily-run-id ID [--operator ...]` | `POST .../verify`；`valid` → 0，否则 1；打印 replayId/issueCount/manifestHash（即使 1） | 0/1/2 |
| `status [--trade-date T] [--pipeline P]` | `GET /quant/automation/overview`（和/或 daily-run detail 可选 `--run-id`）；只读打印：日期、各 pipeline 最新 run（status、currentStage、pending、latestReplay.valid）；无记录打印 `none` | 0/1 |

- 示例：`bash scripts/daily-run-ops.sh prereq --trade-date 2026-12-28 --collect` → `bash scripts/daily-run-ops.sh tick --operator system:a3-tick`；`bash scripts/daily-run-ops.sh status --trade-date 2026-12-28`。
- `tick` 重复调用的幂等：服务端判定；CLI 不传 requestId（自然键）。`run` 同 def+T 已有 run 且非终态时返回 detail（不新建）；CLI 只是显示。
- 参数校验在 Python 先做（日期格式/必填/枚举/长度），不符 → 2；不要用 print 大 JSON 覆盖关键信息（提供 `--json` 可选输出完整 JSON 便于管道）。
- `prereq` **不得**修改旧脚本的默认参数/默认 as-of 语义；仅调用。
- **待 Lead 决定**：`prereq` 是否实现为 A3 CLI 的一部分（需要）；`--collect` 是否默认（建议 false，由 cron 显式传）。不改 `paper-trade-daily.sh`。

### 9.2 API 认证与 operator 解析（实现）

- 通过 gateway 登录取得 token（JWT 包含 admin 的权限）；写请求要有 `X-User-Name`。`AutomationController` 的写方法签名与 A2 一致：`@RequestHeader("X-User-Name") String operator, @RequestHeader("X-User-Roles") String roles`；先 `QuantPermission.require(roles,"QUANT_MANAGE")` 再 `DecisionSupport.requireOperator(operator)`（或等价本地 helper）；读方法只 `QUANT_VIEW`。
- `trigger_source`：`POST /daily-runs` 默认 `MANUAL`；`tick` 创建的 run 标 `SCHEDULE`（即使由 CLI 触发；cli 统一 `triggered_by=--operator`）；`retry/cancel/verify` 不改 trigger_source。
- `tick` 的 `operator` 用于系统写审计（audit operator=`system:a3-daily` 或 `system:a3-tick`？建议：业务写操作者固定 `system:a3-daily`；run.triggered_by 保留 `operator` 值；audit run 级用 `operator`；`A3_AUTO_CONFIRMED` 用 `system:a3-auto-confirm`）。文档以此为准：自动步骤的 `audit_log.operator` 采用 `system:a3-daily`（auto-confirm 例外），`triggered_by` 字段记录调用者。
- 内部 HTTP（quant→trade/entry）：不经 gateway，不带用户 Bearer，header 固定 `X-User-Name: system:a3-daily`、`X-User-Roles: TRADE_ORDER`（trade 需要）；URL 来自配置（`http://trade:9040` / `http://entry:9020`），只在 compose 网络可达；不能接受外部输入 URL/头。对 entry 的 chain 接口不加角色头（其 Controller 无角色检查）；若未来加权限，按服务账号约定补（本阶段不加）。
- 不把 `X-User-Roles` 透传到内部调用；`X-User-Name` 只来自受信请求头（gateway/本地）。安全说明：沿用项目现有直连头约定（run_paper 同）；如 gateway 注入角色，前端不能自设（沿用既有网关）。

### 9.3 配置与环境变量

| 配置 | 默认 | 说明 |
|---|---|---|
| `a3.auto-confirm.mode` / env `A3_AUTO_CONFIRM_MODE` | `OFF` | `OFF` / `EXPERIMENT_ONLY`（大小写规范化，非法值启动失败或按 OFF 并 log；建议启动失败 fail-fast） |
| `a3.upstream.trade-base-url` / `HAKIRA_A3_TRADE_BASE_URL` | `http://trade:9040` | 内部直连 trade（不是 gateway）；测试可设 mock server |
| `a3.upstream.entry-base-url` / `HAKIRA_A3_ENTRY_BASE_URL` | `http://entry:9020` | 内部直连 entry |
| `a3.upstream.connect-timeout-ms` / `read-timeout-ms` | 3000 / 30000 | RestTemplate 超时；单次调用 timeout 可控，失败记 upstream |
| `a3.lock.wait-ms` | 0 | 固定 0（不等）；暴露给测试但不建议改 |
| `a3.tick.expire-enabled` | true | 是否 tick 做过期；测试可关 |
| `a3.http.enabled`（可选） | true | 若需离线单元测试可不启 controller（一般用 MockMvc） |
| 现有 `MarketClockConfig.marketClock()` | Asia/Shanghai | A3 注入 Clock，不新建；测试用 `@Primary` 固定 |

- `docker-compose.yml`：quant environment 增加 `HAKIRA_A3_TRADE_BASE_URL: http://trade:9040`、`HAKIRA_A3_ENTRY_BASE_URL: http://entry:9020`、`A3_AUTO_CONFIRM_MODE: "OFF"`（默认。实际由 Lead 确认是否写入 compose；不改服务个数/网络/卷）。不改其他服务配置。**生产/个人环境若要开启自动确认**：显式把 env 改为 `EXPERIMENT_ONLY` 并重启 quant；记录变更（运维手册）。
- `application.yml` 增加上述 `a3:*` 默认；不要在代码硬编码 URL。
- 重启 quant 后无需重新迁移（迁移只在首次由 Lead 授权执行）；回滚配置同改 env。

### 9.4 `scripts/docker-healthcheck.py` 的 A3 增量（只读、不 destructure 旧断言）

追加（在既有 B3/R2 检查之后；异常 catch 后按 warn 处理，不影响旧检查结果结构）：

1. **表存在性**：查 `information_schema.tables` 看 `quant_daily_run` 是否存在；不存在 → `warn` "PHASE3-10 A3 表尚未迁移/启用" 并跳过以下（不 FAIL、不报错）。
2. **取日期**：以 API `GET /quant/automation/overview`（无参数）或 DB 最近 daily_run 的 `trade_date` 作为 `T*`；若没有任何 daily_run → `warn` "尚无 A3 daily_run（调度未启用/未运行；不 FAIL）" 并跳过.
3. **最新 run 状态**：取 `T*` 最新（按 id/created）NORMAL run 的 detail：
   - `status=FAILED` → `fail`（打印 `currentStage + errorCode`）；
   - `status=RUNNING` → 查 MySQL `IS_USED_LOCK` 对应 key 是否存在：若无锁且 `started_at`/attempt 超过 30 分钟 → `fail`「A3 RUNNING 孤儿，tick/retry 可收口」；有锁 → `warn` 慢作业；短时间 → info；
   - `status=WAITING_CONFIRMATION` → `warn`（待人工确认；算正常），若 `now>formal_deadline_at` → `warn`（应 EXPIRED/待 tick）；
   - `status=EXPIRED` → `warn`；`CANCELLED/SKIPPED` → info；`SUCCESS` → good/info。
   - `latestReplay.valid=false` → `fail`（issueCount）。
   - No A3 run for latest trading day → `warn`（不是 FAIL）。
4. **不做**写操作（不 expire、不 unlock、不 retry）；不改旧 17 容器/Flink/B0-B3/R1/R2 检查、不新增日志扫描对象/容器。返回码沿用 healthcheck 的 `errors` 逻辑（`fail` 使 exit !=0）。**注意**：如果 dev 当前不存在 A3 run，healthcheck 仍退出 0（仅 WARN），避免新阶段上线前旧门禁误伤；实现后可在启动 A3 后复跑。
5. 可选：校验 `quant_daily_run` 行数/最近 24h FAILED 数只读打印（不作为 fail，除非最新）。

### 9.5 cron 建议（不自动安装）、部署顺序、回退

- 部署顺序（实现完成后）：① 备份 DB + Lead 授权下执行 phase46（3-09）再 `phase47` 两次；② 重建 quant（`mvn ...` 版构建由后续 builder 做；`docker compose up -d --build quant`），确认 healthcheck；③ 建定义（API/curl/CLI，不 seed）；④ 在宿主 crontab（人工）加上述 tick，先手动 `prereq`+`tick` 验证。
- cron 示例（未自动安装；按需在改动后由运维加）：
  ```cron
  40 17 * * 1-5 cd /Users/hakira/app/hakira-cloud-project && bash scripts/daily-run-ops.sh prereq --trade-date "$(date +\%F)" >> logs/a3-daily.log 2>&1 && bash scripts/daily-run-ops.sh tick --operator system:a3-tick >> logs/a3-daily.log 2>&1
  */15 18-23,0-9 * * 1-5 cd /Users/hakira/app/hakira-cloud-project && bash scripts/daily-run-ops.sh tick --operator system:a3-tick >> logs/a3-daily.log 2>&1
  ```
  （周末 tick 也会跑；服务端只过期旧 WAITING、不新建 run。不要给 `--collect` 频繁调用；采集/分析期间不要与旧 paper 脚本同账户并发。）
- 部署/回退：`docker compose up -d --build quant` 后 A3 生效；停 cron/CLI 调用、定义 `PAUSED`/`cancel` 可停；不改旧 B0/B3/R1/R2 作业；自动确认应急关 `A3_AUTO_CONFIRM_MODE=OFF` 并重启。
- `prereq` 不会自动等待数据；如数据未就绪，`tick` 的 GUARD 会 FAILED `MARKET_BAR_NOT_READY`（之后由运维 `retry`），不会静默当 SKIP。这是 `tick` 不自动重试的政策结果，运维用 cron+`retry` 处理或重跑 `prereq` 后 `retry`。

---


## 十、测试设计与验收命令

### 10.1 单元测试清单（新增，优先级从高到低）

| 测试类（建议） | 覆盖 |
|---|---|
| `A3IdsAndTimeTest` | `daily_run_id/run_id/attempt_id` 格式与长度（≤48/64）；`executionOpen`=nextTradingDay 09:30；时区/Clock 固定；日历无下一日→null；跨日边界 |
| `A3FormalGateTest` | F-01…F-08 正/反例与 3-09 v1.1 稳定 reason 对齐；null 输入不 NPE：`data_cutoff=null`→`DATA_CUTOFF_MISSING`、`confirmed_at=null`→`CONFIRMED_AT_MISSING`、`snapshot=null`→`SNAPSHOT_MISSING`、`frozen_at=null`→`SNAPSHOT_NOT_FROZEN`、`frozen_at>asOfEnd`→`SNAPSHOT_FROZEN_AFTER_ASOF`；`signal_date=null`→`ORDER_SIGNAL_DATE_MISSING` 且跳过该单 F-06/07/08（不 NPE）；`confirmed_at`/`create_time` 恰 `09:30:00` 通过、`09:30:01` 失败、`create_time=null` 防御性失败；`asOfEnd=23:59:59.999` 含相等（T 23:59:59.999 在 asOf=T 内、T+1 00:00:00 超 asOf=T → SNAPSHOT_FROZEN_AFTER_ASOF；跨午夜）；BUY signalDate 关系；missing calendar→`CALENDAR_NOT_COVERED`；多因去重保留；asOfDate=execution_date；跨午夜 |
| `A3PipelineDefinitionTest` | JSON 严格键/类型；`a3-daily-def-v1`；lane 1..20/唯一/enabled 至少 1；rule/account/portfolio 校验（mock repo）；totalBudget/maxItems/experimentId≤40；unknown key 拒绝；canonical hash 稳定；PUT version+1 不改旧快照 |
| `A3GuardTest` | 未来日/覆盖/非交易日/下一交易日缺；barCount<min；B0/B3 各状态（含 WATCH_SCOPE_EMPTY 可接受、NEEDS_REVIEW 仍过、其它 SKIP/FAIL 拒）；require flags=false 跳过；NO_ACTIVE_LANES；lane 规则缺失；execution_date/formal_deadline 冻结 |
| `A3LockAndOrphanSqlTest` | `GET_LOCK`/`IS_USED_LOCK`/`RELEASE_LOCK` SQL 与锁名长度；lock busy 不建 attempt；孤儿 UPDATE 只改 RUNNING→FAILED+ORPHANED_ATTEMPT、不动非 A3 ledger；attempt 号递增；旧 attempt metrics 不变 |
| `A3RunStateMachineTest` | PENDING→RUNNING→SUCCESS/FAILED/SKIPPED；WAITING→SUCCESS/EXPIRED；**v1.2** WAITING 续跑：**pending=0 但 `hasActionableNewConfirmation` 为真 → 必须先 ORDER_CREATE 新 attempt（不得直接 SUCCESS）**，成功后再 finalize；无 actionable 且 pending=0 → SUCCESS；有 DRAFT 无 actionable → no-op；**续跑只新建 ORDER_CREATE attempt；已 SUCCESS 的 EVALUATION/ANCHOR/CHAIN_VERIFY 不新建 attempt（复用原 attempt/action，不重调 3-09）**；retry 仅 FAILED；cancel 限制；unknown state 拒绝；tick 不重试 FAILED；`hasActionableNewConfirmation` SQL/逻辑；幂等 requestId；tick readinessPrecheck 不通过不建 run；tick 扫描跨日 WAITING 续跑（v1.1） |
| `A3ActionIdempotencyTest` | 5 类 action 的 unique key/subject_key；SUCCESS/SKIPPED 复用；FAILED 重做；attempt_id 更新；quant 同事务回滚（无 action）；事务 bean 边界（非自调用）；`actionSummary` |
| `A3AutoConfirmGateTest` | mode OFF 全不确认；EXPERIMENT_ONLY 下 A1–A9 各条件全真才过；实验 flag=false/未登记/窗口外/规则不对齐/版本不匹配/stopped/windowClosed/deadline 过/已确认竞态；A3_AUTO_CONFIRMED audit + confirmed_by；事务回滚保留可重试；无批量确认 API |
| `A3ExperimentStopGateTest` | stop 表命中、report stopping_json.fired=true 命中（历史手工报告）、两者都无；stop INSERT IGNORE；DECISION_CREATE/AUTO_CONFIRM/ORDER_CREATE 跳过；ORDER_CREATE 对停止实验不探测不收养既有订单、不调 trade（negative test）；其它实验不受影响；停止后不撤销既有事实/不撤单 |
| `A3RuleRunAndDecisionTxTest` | action+ruleRun/decision 同事务提交/回滚；重试复用 runId/decisionId 不新增 `QRUN`/决策；`run.run.runId` 解析；experiment 预检 codes；`NON_BACKFILL_DATE_CHANGED`；业务拒绝→SKIPPED 非 FAILED |
| `A3OrderCreateIdempotencyTest` | 已有合规订单探测收养（adopted=1，不建新单）；probe 校验 signal_date/execution_policy/order_type/tif/account，不合规→action FAILED `ORDER_EXISTING_NON_COMPLIANT`、不收养不新建、不调 trade create；action RUNNING 崩溃探测收养；无订单重发；业务拒→SKIPPED；超时→FAILED；formal gate SKIPPED；plannedQty null/0；提交体字段/头（MockRestServiceServer）；同 decision+code 只一 action；A2 占用约束不被绕过；stop 闸先于 probe（含既有订单）→SKIPPED `EXPERIMENT_STOPPED`、不探测不建单 |
| `A3EvaluationStageTest` | 选择 SQL（REGISTERED、registered≤T、windowStart≤T）；requestId 生成含 attemptId/长度；generate 返回 EXPLORATORY 仍 SUCCESS；记录 reportId/hash/verdict/stopping；reused；CONCURRENT_EVALUATE_RETRY→FAILED 可重试；stop 行写入；新 attempt 新 requestId；asOfDate=tradeDate；不因前日报告存在/action reused 跳过；不同 asOf 生成独立报告 |
| `A3WaitingResumeTest` | **v1.2 blocking 回归**：默认 OFF 初始 run → DRAFT → WAITING（EVALUATION/ANCHOR/CHAIN_VERIFY 已 SUCCESS）；人工 **全部 confirm** 后 `pending==0` 但 `hasActionableNewConfirmation==true` → `POST /daily-runs`/tick **不得直接 SUCCESS**，必须只对 `ORDER_CREATE` 建 attempt 2 并创建订单；再 finalize 为 SUCCESS；断言：EVALUATION/ANCHOR/CHAIN_VERIFY 无新 attempt（attempt 仍 1）、EVALUATION action 无新增/3-09 未重调、无重复 stage attempt；对照：无 actionable 且 pending=0 → SUCCESS；有 DRAFT 无 actionable → no-op。 |
| `A3CrossDayConfirmEvaluationTest` | v1.2 跨日：T 17:50 run→DRAFT；asOf=T 报告 pendingDueCount=1、sampleCount 不含 D；T+1 08:00 人工 confirm→T run 续跑：**只新建 ORDER_CREATE attempt**（create_time 08:05≤09:30）、已 SUCCESS 的 EVALUATION/ANCHOR/CHAIN_VERIFY 不新建 attempt；EVALUATION(asOf=T) 报告维持不含/reused；T+1 17:50 E 日 run→EVALUATION(asOf=E)→sampleCount≥1、formalSampleCount≥1（F 全过）；T/E reportId 不同；E 09:31 确认→F-04 CONFIRMED_AFTER_EXECUTION_OPEN（nonFormal）；E 09:31 建单→F-07；早盘 tick NOT_READY 不建 E run 但续跑 T WAITING |
| `A3ReplayManifestTest` | manifest 同状态 hash 稳定；excluded 易变字段；checks 每项正/反 issue 代码；valid 计算；replay unique 复用；verify 不改状态；`issues 截断`/issueCountByCode；空数据合法；`STAGES_COMPLETE` 缺 stage |
| `A3ReplayServiceUpstreamTest` | `/trade/reconcile` 三 diff 非 0 / API 失败；`/chain/verify` valid=false / mismatched；proofValid/currentMatches=false；VOUCHER_NOT_ANCHORED；entryIds 空真；HTTP 错误映射 |
| `A3LineageServiceTest` | 节点/边类型与 key 唯一；排序/去重；截断标志；不写 data_lineage；缺数据不 500；样本只含本 run decisions 的 EVALUATED_IN |
| `A3AttentionAndExperimentStatusTest` | 5 类卡片触发条件/severity/排序/空数组；overview 无 run 空态；experiment status stopped/latestReport/latestRunRefs；只读无副作用 |
| `A3AutomationControllerTest` | 权限 QUANT_VIEW/QUANT_MANAGE；缺 X-User-Name→MISSING_OPERATOR；路径参数/请求体校验；Result 结构；写方法返回 detail（含 FAILED 时 resultCode=0）；requestId 冲突；分页参数/真实 total |
| `A3HealthcheckTest` / `DailyRunOpsCliTest` | healthcheck 读 SQL/API 的 FAIL/WARN 判定（无表/无 run/FAILED/孤儿/WAITING/EXPIRED/replay invalid）；CLI 退出码 0/1/2/3；prereq 顺序 & 失败即停；run/tick/retry/cancel/verify 参数和输出；不打印 token |
| 迁移/SQL 静态测试（参考 R2/B3 写法） | phase47 SQL 两遍（临时 schema）；表/索引/唯一键；旧表基线不变；lock/IS_USED_LOCK/pending/confirmed 查询字符串断言 |
| 回归 | 既有 quant/flink/spark/trade 测试全绿；不改旧 B0–B3/R1/R2 API 断言；`ci-local.sh`（builder 会加 quant 模块测试） |

### 10.2 集成/验收夹具与命令（实现后；不在本轮执行写操作）

- **原则**：验收使用隔离测试 schema/专用测试账户/组合与夹具（不污染生产业务/旧数据）；真实 dev 写入需用户单独授权（AGENTS.md：自动化测试不执行凭证保存/提交/审核/冲销/作废等写操作）。可 Mock trade/entry HTTP 做 stage 单元；跨服务集成用专用 dev 数据且先备份。
- **只读 smoke 命令骨架**（gateway 9000，admin；口令按 dev 默认，不写死到日志）：
  ```bash
  TOKEN=$(curl -sS -X POST http://localhost:9000/login -d 'username=admin&password=admin123' | python3 -c 'import sys,json;print(json.load(sys.stdin)["data"]["token"])')
  curl -sS http://localhost:9000/quant/automation/overview -H "Authorization: Bearer $TOKEN"
  curl -sS "http://localhost:9000/quant/automation/daily-runs?tradeDate=2026-12-28&limit=20" -H "Authorization: Bearer $TOKEN"
  curl -sS "http://localhost:9000/quant/bigdata/pipeline-runs?pipelineDefinitionId=P3_A3_DAILY_DEFAULT&tradeDate=2026-12-28" -H "Authorization: Bearer $TOKEN"
  ```
- **只读 DB 断言**：`SELECT status,current_stage,attempt... FROM quant_pipeline_run WHERE pipeline_definition_id LIKE 'P3_A3_%' AND trade_date=...`；`quant_daily_action` 唯一键分组重复计数=0；旧表行数（`quant_decision`, `trade_order`, `trade_fill`, `journal_entry`）前后对比。
- **隔离写夹具**：临时 schema（phase40–phase47）或回滚事务；账户/组合/规则/实验用测试 id；不调用真实审核/凭证/链写；trade/entry 调用用内存 Mock（MockRestServiceServer）或用户授权环境。
- **回放 issue 注入**：在隔离 schema 中删/改一条 link/entry 数据后调用 verify → 断言 valid=false + 对应 issue code（然后丢弃临时 schema）。不要改 dev 真数据。

### 10.3 AC-01～AC-24 验证方式（对应总体 §12）

| ID | 验证（实现后执行） |
|---|---|
| AC-01 | POST 定义（`A3PipelineDefinitionTest` + curl）→ 200 detail；hash 再算相等；PUT 后 `version_no` +1；旧 run 的 `definition_snapshot_json` 不变；非法 lane（缺 rule/portfolio/未知键）1000。 |
| AC-02 | 夹具日 T（行情/B0/B3 账本就绪）→ `POST /daily-runs`（mode OFF）；查 `quant_pipeline_run` 11 stage 顺序、每 latest attempt=1、status（除 WAITING 外 SUCCESS）；detail `executionDate/formalDeadlineAt/dataCutoff` 非空；`quant_daily_run.status=WAITING_CONFIRMATION`（有 DRAFT）或 SUCCESS（无）。 |
| AC-03 | mode=OFF + 实验 autoConfirmAllowed=true → `quant_decision.status=DRAFT`；`AUTO_CONFIRM` metrics mode=OFF/autoConfirmed=0；无 `A3_AUTO_CONFIRMED` audit；pending>0。 |
| AC-04 | mode=EXPERIMENT_ONLY 的测试 profile/夹具：实验 flag=true+sourceRuleId 对齐+窗口/登记/未 stopped+gate pass → status=CONFIRMED、confirmed_by=system:a3-auto-confirm、confirmed_at≤deadline、audit；逐项改 false/缺字段/窗口/stop/规则、断言留 DRAFT 且 action SKIPPED 原因。 |
| AC-05 | `A3FormalGateTest` 覆盖 F-01–F-08 每条正反例、3-09 v1.1 稳定 reason、null（data_cutoff/confirmed_at/snapshot/frozen_at/signal_date）不 NPE、`frozen_at>asOfEnd`→`SNAPSHOT_FROZEN_AFTER_ASOF`、`signal_date=null`→`ORDER_SIGNAL_DATE_MISSING` 且跳过后续；`09:30:00` 通过/`09:30:01` 失败；asOfDate=execution_date、asOfEnd=23:59:59.999；固定 Clock 到 deadline+1s 调 ORDER_CREATE/AUTO_CONFIRM → SKIPPED `FORMAL_WINDOW_CLOSED`；formal gate 写 action detail；§10.6 契约矩阵逐条对拍 3-09 v1.1（3-09 文档未改）。 |
| AC-06 | OFF 下 DRAFT →（专用 dev 授权）人工 confirm → 再 POST `daily-runs`（同 requestId/自然键）→ **只对 `ORDER_CREATE` 新建 attempt（attempt 2；pending=0 但 actionable → 仍须续跑）**；EVALUATION/ANCHOR/CHAIN_VERIFY 保持初始 SUCCESS 的 attempt（不新建 attempt、不重调 3-09）→ finalize（pending=0 → SUCCESS）；订单 6 字段断言（decision_id/signal_date/trade_date/execution_policy/order_type/tif/portfolio_id）；EVALUATION 以 asOf=T 的报告仍 pendingDue（不入样），T+1 E 日 EVALUATION(asOf=E) 才纳入（AC-15/跨日 test）；最终 SUCCESS。 |
| AC-07 | 同 def/T 再 POST（无新确认）：response 同 dailyRunId；`COUNT(*) quant_pipeline_run`/attempt/rule_run/decision/order 均不变；同 requestId 重放相同；requestId 同但 body 改 → `REQUEST_ID_CONFLICT`。 |
| AC-08 | 用 Mock HTTP 让 `ORDER_CREATE`（或 `EVALUATION`）首次 5xx → detail FAILED、currentStage 对应、metrics error；修 Mock 后 `retry` → 仅失败 stage 及后续新建 attempt（试次 +1），之前 SUCCESS stage attempt 不变；已有 ruleRun/decision/order 数量不增。 |
| AC-09 | 在隔离 schema 手插一条 RUNNING attempt（或停进程模拟），不持锁 → 调 `start/tick` → 旧 attempt `FAILED ORPHANED_ATTEMPT`+finishedAt；随后存在新 attempt（号+1）；旧 metrics 不变；无重复领域行；`IS_USED_LOCK` 由本连接持有时才写。 |
| AC-10 | 用两个并发线程/进程 POST（或 Mock A3Lock 占锁）→ 一个成功、一个 `DAILY_RUN_LOCK_BUSY`；失败方无新 attempt/无行改动；不同 T/def 的锁不阻塞；释放后重试成功。 |
| AC-11 | 夹具：T 非开市/覆盖内缺行 → `SKIPPED NON_TRADING_DAY`、无下游 stage；T>today → `TRADE_DATE_IN_FUTURE`；T>calendar max → `CALENDAR_NOT_COVERED`；无 next → `NEXT_TRADING_DAY_MISSING`；无 enabled lane → `NO_ACTIVE_LANES`。 |
| AC-12 | mock/夹具：barCount<min → `MARKET_BAR_NOT_READY`；移除 B0/B3 账本或置 FAILED → `PREREQ_B0/B3_NOT_READY`；B3 市场 stage SKIPPED WATCH_SCOPE_EMPTY 仍通过；修后 retry 成功；无下游 stage 被创建。 |
| AC-13 | 有到期 NEXT_OPEN 订单 + 行情夹具 → `EXECUTE_ORDERS` 成功；metrics 4 counts；`trade_fill`/entry 数量；同 T 再调 execute（或重试 stage）不新增 fill/凭证；模拟 trade 5xx → FAILED 可重试。 |
| AC-14 | READY 的 CONFIRMED 决策 → `REVIEW` 写一条 review（`review_date=T`）；NOT_READY 决策只计 notReady 不失败；第二次调用无新 review（already）；用 Mock 让 trade 对某 code 返回 resultCode=1 → `ORDER_CREATE` action SKIPPED ORDER_CREATE_REJECTED、stage SUCCESS、不重试该 action；EVALUATION 仍跑。 |
| AC-15 | 用隔离实验夹具（REGISTERED、registered≤T、windowStart≤T）调 EVALUATION → 每实验 generate，action detail reportId/hash/结论；EXPLORATORY/WINDOW_OPEN 仍 SUCCESS；重试同数据 reportId 不变/reused；改数据（如新增 review）→ 新 reportId；不写 FORMAL；**跨日**：T+1 00:00–09:30 确认的决策在 asOf=T 报告为 pendingDue（不入分母），E 日 EVALUATION asOf=E 重算后才 sampleCount/formalSampleCount 纳入（新 reportId）；E 日 EVALUATION 不因 T 报告存在而跳过；E 日失败时下一成功 trading day 的 asOf 仍纳入 |
| AC-16 | 夹具报告 `stopping_json.fired=true`（或经 generate 触发）→ `quant_daily_experiment_stop` 一行；随后 run 的 DECISION_CREATE 该实验 lane → SKIPPED EXPERIMENT_STOPPED；AUTO_CONFIRM 不再确认；**ORDER_CREATE 对绑定实验的 CONFIRMED 决策（含既有订单）→ SKIPPED EXPERIMENT_STOPPED，不探测/不收养/不建单（assert trade 未被调用、无新 order）**；既有订单/事实不变；再次停止行不覆盖。 |
| AC-17 | `CHAIN_VERIFY` 后 `quant_chain_replay` 一行 valid=true；再 `verify` 同 hash → reused=true，无新行；`GET lineage` 有 REPORT/EXPERIMENT/DECISION/ORDER/FILL/ENTRY/CHAIN 节点边；隔离删一条 voucher link → verify valid=false 且 `FILL_WITHOUT_VOUCHER`。 |
| AC-18 | 夹具账户 trade reconcile diff=0 → check ok；改夹具使 diff≠0（隔离）→ valid=false + TRADE_RECONCILE_DIFF；`/chain/verify` 返回 invalid 或 proof 不匹配 → CHAIN_VERIFY issue/stage FAILED；断言 error_code。 |
| AC-19 | 调 `runMode=BACKFILL + reason`（隔离夹具）→ 只有 6 stage；决策 backfill=1/captureStage=BACKFILL；无新订单/成交/确认/锚定；再跑一次 runSeq+1 且 ledger id 不同（P3_A3_BACKFILL:<id>）；3-09 重算样本该决策 inFormal=false、nonFormalCount+1；EXPLORATORY 允许。 |
| AC-20 | 无 token/无 QUANT_VIEW API → 拒绝；无 QUANT_MANAGE 写 → 拒绝；缺 X-User-Name → MISSING_OPERATOR；写后 audit 有 A3_* 且 triggered_by 正确；系统写入的 created_by/confirmed_by 为 system:a3-*；静态/代码审阅无 trade/entry 表直接 INSERT/UPDATE（只 SELECT）。 |
| AC-21 | 用固定 Clock：非开市日 tick → 不建 run；开市无 run 且 readinessPrecheck 通过 → 创建并 advance；无 run 但数据未就绪（早盘）→ `NOOP NOT_READY`、不建 run/attempt（不得造 FAILED）；WAITING 加人工 confirm + tick → **先判 actionable，只对 ORDER_CREATE 新 attempt 续跑**（含跨日 T 的 WAITING，T+1 08:00 确认后可续跑）；已 SUCCESS 的后续 stage 无新 attempt；无新确认 → no attempt 增加；deadline 后 tick → EXPIRED+audit；FAILED 不被 tick retry；RUNNING 孤儿 → 续跑；results[] 正确（含 NOT_READY reason） |
| AC-22 | 预置合规的 `decision_id+code+side BUY` 订单（signal_date=T,NEXT_OPEN,MARKET,DAY,account 匹配）→ A3 ORDER_CREATE 不建新单、action SUCCESS adopted=1 target 既有 orderId；**不合规旧单**（signal_date 错/legacy/NEXT_OPEN 错/order_type 错/tif 错/account 错）→ 不收养不新建、action FAILED `ORDER_EXISTING_NON_COMPLIANT`（每字段负例）；模拟 action RUNNING + 已建 order（隔离）→ 重试探测收养；plannedQty=0/null 无 action/order；CANCELLED/CLOSED 决策不建单；删除既有单后正常建单（mock）。 |
| AC-23 | Python `unittest` / bash：CLI `--help`、缺参 →2；mock HTTP 响应 → 0/1/3 映射；`prereq` 子脚本失败即停（mock）；`verify` valid=false → 1；healthcheck 用夹具数据库/API 断言 WARN/FAIL 条件（无表→WARN、无记录→WARN、FAILED→FAIL、WAITING/EXPIRED→WARN/INFO、孤儿 RUNNING 无锁→FAIL、invalid replay→FAIL）；17 容器/旧检查不动。 |
| AC-24 | `mvn -pl hakira-ledger-quant test`（新+旧）全绿；其他模块不回归；`bash scripts/doc-lint.sh` 0 error（新文档的 INDEX 由 Lead 登记，warnings 可接受）；`git diff` 仅允许的 quant/scripts/sql/docs 文件（INDEX/API-DOCUMENT 由 Lead）；`docker compose ps` 仍 17 容器；无新 Kafka/Flink/Spark 作业。 |

### 10.4 门禁命令（实现后；参考）

```bash
# 1) 迁移（临时 schema，两遍；不写 dev）
# 2) quant 单测（含新 automation 测试）
mvn -q -pl hakira-ledger-quant -am test
# 3) 全量本地门禁（builder 会把 quant 新测试纳入；此处为既有入口）
bash scripts/ci-local.sh --no-smoke
# 4) 文档门禁
bash scripts/doc-lint.sh
# 5) 健康检查（只读）
python3 scripts/docker-healthcheck.py
```

- 依赖：实现后 Lead 需把 A3 的 `/quant/automation/**` 写入 `docs/design/API-DOCUMENT.md`，再 `npm run typegen`（前端生成）；本阶段不做。
- 本轮（设计）不运行以上写/迁移/重建；不把任何验证说成已通过。

### 10.5 本轮未验（必须如实保留）

- 全部实现、迁移、API、单测、E2E、healthcheck 的 A3 实际通过数据均未验（本轮只写两份设计）。
- 依赖 dev 的 B3/R2/3-09 数据与执行环境是否存在未核（设计基线只读）；没有任何正式样本/有效策略结论。
- 性能/容量：日跑在 lane/实验/订单数量增长下的耗时、DB 索引效果未测。
- FE 页面/typegen/E2E 未实现（Kimi 后续）。
- 3-09 的 `stopping.fired` 具体 JSON 字段路径以 3-09 实现为准（当前按 3-09 v1.1 设计 `stopping.fired`）；若实现字段不同，A3 适配层按 3-09 详设更新（只读字段解析改动）。
- A2 的 `review` 结构化返回字段名（outcome/state）以实际实现为准；适配器以 precheck+exists 过滤为主。
- 与 dev 现有 MySQL 中已有 `quant_pipeline_run` 数据/索引名冲突未核（实现前用 `information_schema` 检查）。
- 迁移编号已定（Lead）：3-09=phase46，本阶段=phase47；实现前按该编号登记。

### 10.6 与 PHASE3-09 v1.1 契约矩阵（v1.1 复核；3-09 文档未改）

复核依据：3-09 v1.1 总体 §4.3（F-01–F-08）与详设 §3.4（F-01–F-08 实现）、§3.1（`asOfEnd`/`due`）；本设计 §6.1 实现逐条一致，原因码不再使用 v1.0 的 `F01_*` 旧码。3-09 文档本轮**未修改**；如有分歧只在本节记录并回写 3-10，待 Lead 确认后才改 3-09。

| 3-09 v1.1 条件 | 3-09 v1.1 稳定 formalReason | A3FormalGate（§6.1）/ 测试 |
|---|---|---|
| F-01 `backfill=0` | `BACKFILL` | 同；`A3FormalGateTest` |
| F-02 `data_cutoff` 非空且 ≤ decision_date 23:59:59 | `DATA_CUTOFF_MISSING` / `DATA_CUTOFF_AFTER_DECISION_DAY` | 先判 null，不 NPE；同码 |
| F-03 snapshot 存在、capture_stage=CREATE、frozen_at 非空且 ≤ asOfEnd | `SNAPSHOT_MISSING` / `SNAPSHOT_NOT_CREATE` / `SNAPSHOT_NOT_FROZEN` / `SNAPSHOT_FROZEN_AFTER_ASOF` | 同；`asOfEnd=asOfDate 23:59:59.999`；含 >asOfEnd 负例 |
| F-04 confirmed_at 非空且 ≤ executionOpen(decision_date) | `CONFIRMED_AT_MISSING` / `CONFIRMED_AFTER_EXECUTION_OPEN` | 同；09:30:00 通过、09:30:01 失败 |
| F-05 每张 as-of 订单 NEXT_OPEN / MARKET / DAY | `ORDER_POLICY_NOT_NEXT_OPEN` / `ORDER_TYPE_NOT_MARKET` / `ORDER_TIF_NOT_DAY` | 同；多因保留 |
| F-06 as-of 订单 signal_date 非空且 trade_date=nextTradingDay(signal_date) | `ORDER_SIGNAL_DATE_MISSING` / `ORDER_TRADE_DATE_MISMATCH` | null→missing 后 `continue`（跳过该单 F-07/F-08，不 NPE）；日历缺→`CALENDAR_NOT_COVERED`（A3 稳定失败码） |
| F-07 每张 as-of 订单 create_time ≤ executionOpen(signal_date) | `ORDER_CREATED_AFTER_EXECUTION_OPEN` | 同；null create_time 防御性失败 |
| F-08 BUY 订单 signal_date=decision_date | `BUY_SIGNAL_DATE_MISMATCH` | 同（仅 signal_date 非空时比较） |

- 复核结论：条件/ reason **逐条一致**；`asOfEnd` 定义与 3-09 v1.1 相同（Asia/Shanghai）；A3 的 `asOfDate=execution_date(T)` 是「最早能纳入的报告」视角（§6.1/§6.9），不改变 3-09 对 asOf=T 报告的 `pendingDue` 计入。
- 唯一超出 3-09 formalReason 列表的 A3 码：`CALENDAR_NOT_COVERED`（3-09 当作 asOf 请求级 1000；A3 在 gate 里安全失败并记录）；不改 3-09 的枚举。
- 3-09 的 as-of 订单状态/`create_time≤asOfEnd` 规则 (v1.1) 由 3-09 自己实现；A3 只提供 orders 名单与 gate 所需字段（不从当前 status 反推 3-09 指标）。A3 的校验检查（§7.4）对 A3 自己创建的订单按 action 与表单字段比对，不对 3-09 的 as-of 统计做复刻。
- 复核覆盖：v1.1 新增 §6.9 跨日契约、§6.1 null/asOfEnd、§4.8 stop 闸与 probe 合规、§3.4 tick 修正、§10.1/§10.3 测试与 AC；原 3-09 v1.1 的 5 项 blocking（as-of 订单状态、comparison counts、observations、基准 close、F-03 frozen_at≤asOfEnd）中，与 A3 直接相关的 F-03 已对齐，其余 4 项属 3-09 自身范围（A3 不重算指标）。

---


## 十一、实施顺序、风险与待确认

### 11.1 W14–W16 步骤（每步可单独验证；评审通过后开工）

| 步 | 内容 | 验证 |
|---|---|---|
| W14-1 | SQL 草案 + mapper + 迁移临时 schema 两遍 | 表/索引；旧表基线不变 |
| W14-2 | `A3Ids/A3Time/A3FormalGate` 纯函数 + 单测 | F-01–F-08、09:30 边界 |
| W14-3 | 定义 service/controller + 校验 + hash | `A3PipelineDefinitionTest` / curl |
| W14-4 | `A3Lock`、attempt 引擎、daily_run 状态机、ensure&advance、tick 基础 | `A3LockAndOrphanSqlTest`、`A3RunStateMachineTest` |
| W14-5 | `GUARD/EXECUTE_ORDERS/REVIEW/METRIC/RULE_RUN` 执行器 + action 事务 | 夹具跑 `GUARD→RULE_RUN`；action 回滚测试 |
| W15-1 | `DECISION_CREATE` + `AutoConfirmGate` + `ExperimentStopGate` + `AUTO_CONFIRM` | OFF/ON 两路；stop/window/日期/规则；audit |
| W15-2 | `ORDER_CREATE`（探测/预约/收养/闸门）+ `EVALUATION`（3-09 调用/stop/requestId） | `A3OrderCreateIdempotencyTest`、`A3EvaluationStageTest`、崩溃窗口 |
| W15-3 | `ANCHOR` + `CHAIN_VERIFY`/`DailyReplayService` + lineage + replay API | `A3ReplayManifestTest`、`A3LineageServiceTest` |
| W15-4 | `daily-run-ops.sh` + `daily_run_ops.py`（prereq/run/tick/retry/cancel/verify/status）+ healthcheck | CLI/健康测试、只读 smoke；cron 建议文档 |
| W16-1 | 全 AC 夹具（隔离 schema/Mock）；并发/崩溃/过期/回放 issue 注入 | AC-01～AC-24 证据 |
| W16-2 | FE 契约与实现对接（只读）；API-DOCUMENT/typegen（Lead）；回归修复 | 契约测试、doc-lint、ci-local、healthcheck |
| W16-3 | 文档收口（设计→实现偏差记录；测试报告由 Lead/测试负责） | 评审 + 门禁 |

### 11.2 风险 / 缓解（与总体 §13.2 一致，+ 实现风险）

| 风险 | 缓解 |
|---|---|
| Spring 自调用 @Transactional 失效 → action 与领域写不同事务 | 独立 `DailyActionTxService` Bean；单测用事务回滚断言；code review 检查 |
| 迁移索引名/表名与现有库冲突 | 实施前查 `information_schema`；按 `idx_qdpd_/…` 前缀；两遍临时 schema 测试 |
| SQL 长事务/锁持有过久（HTTP in lock） | 锁只在请求内；HTTP 有超时；不把远程调用放 DB 事务；长评估/多实验可能慢 → W16 实测；必要时限制单日实验数（后续） |
| `quant_evaluation_report` 字段/语义与 3-09 实现偏差 | 同进程调用 `generate` + 防御式读取；契约测试；3-09 是权威 |
| Batch/3-09 环境无真实实验/数据 → 验收难 | 夹具/隔离测试；不造假；未验如实 |
| 两个定义/同账户/旧 paper 脚本并发 | 说明运维约束；decision/order 的 decision_id 唯一归属；不同 def/T 不共享 action；旧脚本无 decision |
| Retry 把业务已拒动作不断重发 | SKIPPED 不重试；仅 FAILED 重试；测试覆盖 |
| WAITING run 长时间保留（无人确认） | 过期 EXPIRED + attention；不自动下单；健康检查 WARN |
| 自动确认配置误开 | 默认 OFF；实验 flag 冻结；audit/action 可审计；紧急 cancel/MODE=OFF（见 §7.3 快照说明） |
| 自动动作操作者字符串被滥用/伪造 | 写接口权限由 JWT 角色 + X-User-Name 校验；system:* 不授予权限；审计 operator 与 triggered_by 分离 |
| id 长度：`attempt_id` 可能超 48（stage 长 + 8hex） | 设计固定 stage 名 ≤14；单测长度断言；超长即 fail 测试 |
| `daily_run_id`/`replay_id` 唯一性冲突（同秒） | `IdGeneratorUtil` 全局唯一；唯一键重试；生成用随机 8hex 而非时间排序 |
| `quant_daily_pipeline_def` lane 的 portfolio 只读校验依赖 trade 表可能被删 | 每次 GUARD 重新校验；GUARD FAILED `LANE_PRECONDITION_FAILED` |
| 现有 dev `market_calendar` 到 2026-12-31 之后 tick 不启动 | 日历同步由既有采集负责；tick 会 NOOP/提示；healthcheck WARN；非 A3 伪造 |
| 架构/命名被评审挑战（如 stage 命名/表名） | 以文档为准；Lead 定名即可调整（实现前） |

### 11.3 待确认（不阻塞；默认按本文档）

1. 迁移编号已定（Lead）：3-09=`phase46_evaluation_report.sql`，本阶段=`phase47_automated_daily_run.sql`。
2. schema/表名/字段/索引名按 §2 是否可接受（若要求 rename，不影响设计逻辑）。
3. 默认日跑定义 ID/是否要迁移 seed（本设计不 seed；由 API 建）。
4. `REVIEW` 范围 = lane 账户（保守）是否足够；是否扩到全账户。
5. 全局自动确认 gate 保留 `A3_AUTO_CONFIRM_MODE`（OFF 默认）是否接受；是否要求未配置也能 EXPERIMENT_ONLY（不建议）。
6. tick 是否要自动重试某类错误（本设计：不自动；仅孤儿续跑）——若要求完全无人值守，可加白名单/次数上限，需另评审。
7. `quant_experiment.autoConfirmAllowed` 无独立列：从 `spec_json` 读取是否可接受（本设计：可）；是否需要迁移加列（不）。
8. `/trade/reconcile` 三项全 0 作为 CHAIN_VERIFY 的硬 gate（会受既有账户历史差异影响）是否接受；是否要改为 warning（验收计划明示「reconcile 三项差 0」，本设计按硬 gate）。
9. A2 `today` 约束与 T+1 09:30 的交集（§6.3）——是否接受「决策必须 T 当天建、确认/建单可到 T+1 09:30」的边界；是否另立放宽 A2 的设计。
10. `P3_A3_` 前缀/`P3_A3_BACKFILL:` 及 A3 ledger id 格式是否与 Lead 命名约定一致。
11. 健康检查的 WARN/FAIL 阈值（30 分钟孤儿、是否无 run 仅 WARN）——实现前确认。

### 11.4 变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版详细设计：范围/文件清单/不变量/锚点；5 表 DDL 与迁移；定义校验/ensure&advance/锁/attempt/状态机/tick/retry/cancel/verify；11 stage + BACKFILL 6 stage 实现；API 17 端点与 JSON；自动确认/F-01–F-08/stop/幂等/订单收养；失败恢复与全链回放 manifest；lineage；FE-6/FE-7 TS 契约；CLI/健康检查/配置；单测与 AC-01～24 验证；W14–W16 拆分与待确认 |
| v1.1 | 2026-12-27 | 按 Lead 独立 review（4 blocking + 非阻断）修订：phase47 全部改号；§6.1 FormalGate 对齐 3-09 v1.1 并修 NPE/null（`DATA_CUTOFF_MISSING`/`SNAPSHOT_*`/`CONFIRMED_AT_MISSING`/`ORDER_SIGNAL_DATE_MISSING` 等）；§6.9 跨日确认与 asOf 报告契约 + 新 `A3CrossDayConfirmEvaluationTest`；tick 早盘 readinessPrecheck 不建 run、扫描跨日 WAITING；§4.8 stopping 闸 + 继承/收养路径、probe 合规字段、`ORDER_EXISTING_NON_COMPLIANT`；§10.6 3-09 v1.1 契约矩阵；测试/AC 同步 |
| v1.2 | 2026-12-27 | 按 Lead focused review：修 §3.2 WAITING 分支顺序（先 `hasActionableNewConfirmation` 再 `pending==0`；默认 OFF 全确认后必须 ORDER_CREATE 续跑）；§3.4 tick 同改；续跑只新建 ORDER_CREATE attempt，已 SUCCESS 的 EVALUATION/ANCHOR/CHAIN_VERIFY 不新建 attempt/action、不重调 3-09；新增 `A3WaitingResumeTest` 与 pending=0+actionable 用例；AC-06/AC-21/测试同步 |
