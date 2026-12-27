# PHASE3-10 自动化日跑与全链复现（A3）— 设计文档

> **文档 ID：** DOC-PHASE3-10-DESIGN
> **版本：** v1.2 · 2026-12-27
> **阶段：** PHASE3-10 · 自动化日跑与全链复现（A3）
> **状态：** 📝 设计中（v1.2 按 Lead focused review 修订；未实现）
> **维护人：** hakira
> **模块：** hakira-ledger-quant（新增 automation 编排 / 闸门 / 只读 API）· `file/phase47_automated_daily_run.sql`（拟）· `scripts/daily-run-ops.sh`（拟）· `scripts/docker-healthcheck.py`（增量）· FE-6/FE-7 契约（Kimi，暂缓）
> **上游：** [第三期阶段步骤与排期 — 设计](THIRD-PHASE-STAGE-PLAN-DESIGN.md) · [第三期 量化研究分析与大数据平台 — 总体设计](QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md) · [三期 B 大数据与实时智能 — 设计](BIG-DATA-REALTIME-INTELLIGENCE-DESIGN.md)
> **关联：** [PHASE3-01 模拟执行口径](PHASE3-01-SIM-EXECUTION-CONVENTION-DESIGN.md) · [PHASE3-05 B3-lite](PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-DESIGN.md) · [PHASE3-06 A2 决策闭环](PHASE3-06-DECISION-CLOSURE-2.0-DESIGN.md) · [PHASE3-08 R2](PHASE3-08-FACTOR-VALIDATION-BACKTEST-EXPERIMENT-DESIGN.md) · [PHASE3-09 R3 评估](PHASE3-09-EVALUATION-STANDARD-REPORT-DESIGN.md) · [FE-6 实时风险与运营中心](../../frontend/design/FE-6-REALTIME-RISK-OPERATIONS-DESIGN.md) · [FE-7 研究与实验工作台](../../frontend/design/FE-7-RESEARCH-EXPERIMENT-WORKBENCH-DESIGN.md) · [ARCHITECTURE](../ARCHITECTURE.md) · [ROADMAP](../../requirements/ROADMAP.md)
> **配套：** [PHASE3-10 详细设计](../../detailed-design/phase3/PHASE3-10-AUTOMATED-DAILY-RUN-FULL-CHAIN-REPLAY-DETAILED-DESIGN.md)

> **本轮约束：** 只新增本设计与对应详细设计两份文档；不改 INDEX / ARCHITECTURE / ROADMAP / API-DOCUMENT / 代码 / 前端 / 旧数据，不 commit。DDL、类名、接口路径、SQL 文件名、ops 子命令均为实现建议，实际以实现评审与 Lead 分配为准；实现须待评审通过和 Lead 开工确认。
> **设计基线（2026-12-27 只读核查）：** PHASE3-09 v1.1 已落盘（§8.1 A3 调用契约、F-01–F-08 的 asOfEnd/冻结校验等）；B0–B3/R1/R2 的账本、锁、ops 与 API 已存在或已按设计实现；`quant_pipeline_run` / `quant_pipeline_run_attempt` 已在 `file/phase40_data_stream_platform.sql`；`quant_decision` / `quant_experiment` 已有 A2/R2 字段；`trade_order` 已有 `decision_id` / `signal_date` / `execution_policy`。**DEV 未应用 `phase47`，本轮不写 dev 数据、不实现。** Lead 已定迁移编号：3-09 = `file/phase46_evaluation_report.sql`，本阶段 = `file/phase47_automated_daily_run.sql`（不再有编号冲突）。
> **与 3-09 的互指：** 3-09 v1.1 总体 §8.1 / 详设 §9.2 给出 A3 调用契约（`POST /quant/research/evaluations`、`EvaluationReportService.generate`、F-01–F-08 独立重算、`stopping.fired`）；本文件 §7.3 与详设 §6.7 引用并落实该契约；F-01–F-08 条件与 reason 以 3-09 v1.1 为准（v1.1 已对齐 frozen_at≤asOfEnd、data_cutoff/signal_date 空值等）。
> **v1.2 修订（2026-12-27，按 Lead focused review）：** 修 WAITING 分支顺序 bug：必须先判 `hasActionableNewConfirmation`（未过 deadline）再判 `pending==0`；默认 OFF 初始 run → 全 DRAFT → WAITING，人工全部 confirm 后 pending=0 但仍有新确认 → 必须只对 `ORDER_CREATE` 新建 attempt 续跑，不得直接 SUCCESS 跳过建单/评估。初始已 SUCCESS 的 EVALUATION/ANCHOR/CHAIN_VERIFY 保持原 attempt/action（不新建 attempt、不重调 3-09）；tick 同改。新增 pending=0+actionable 用例。
> **v1.1 修订（2026-12-27，按 Lead 独立 review 4 blocking + 非阻断）：** ① 迁移编号改为 `phase47_automated_daily_run.sql`（3-09=phase46）；② `A3FormalGate` 对齐 3-09 v1.1：F-03 `frozen_at≤asOfEnd`（含 `SNAPSHOT_FROZEN_AFTER_ASOF`）、F-02/F-04/F-06/F-08 空值稳定 reason 且 signal_date 空跳过后续；③ 保留 T+1 00:00–09:30 确认，并明确 asOf=T 报告里该决策 pendingDue（不入分母）、T+1 日跑 EVALUATION 以 asOf=T+1 重算才纳入（新增跨日 test）；④ `ORDER_CREATE` 对绑定实验的决策加 `stopping` 检查（含既有 order 路径）；非阻断：probe 校验既有 order 的 signal_date/execution_policy/order_type/account、tick 修复（早盘不创建未就绪 run；跨日 WAITING 续跑）、3-09 v1.1 契约矩阵复核。

---

## 0. 摘要与关键决定

**PHASE3-10（A3）把已存在的采集/B3 日终、PHASE3-01 执行口径、PHASE3-06 决策闭环、PHASE3-08 实验预登记、PHASE3-09 评估报告串成一个按交易日可重复、可失败重试、可追溯回放、且默认仍由人确认的日跑（半自动）。** A3 不定义新的研究口径或交易规则：它只编排既有能力，新增运行控制面、幂等动作账本、自动确认闸门、全链回放校验与只读运营契约。

```text
T 盘后（数据截至 T；T 为交易日）— 一条日跑 = 一个 NORMAL daily_run（T）
  GUARD → EXECUTE_ORDERS(T) → REVIEW → METRIC → RULE_RUN → DECISION_CREATE
        → AUTO_CONFIRM（默认 OFF）→ ORDER_CREATE（NEXT_OPEN，signalDate=T）
        → EVALUATION（3-09）→ ANCHOR（entry）→ CHAIN_VERIFY（只读回放/校验）
```

| # | 决定 | 说明 |
|---|---|---|
| D1 | **范围 = 编排/账本/闸门/回放，不改研究口径** | 不新增策略/因子/退出规则，不改 EVAL_STD、不改 A2 状态机、不改交易撮合/凭证/链；不自动平仓、不自动改账、不接实盘。只写 A3 新表 + 复用 `quant_pipeline_run*` + `audit_log`；跨域写只经既有 API（trade/entry），不直接写对方表。 |
| D2 | **编排归属与形态** | quant 服务新增 `automation` 包：控制面（日跑定义、日跑、阶段账本、锁、action、闸门、回放、读 API）全部在本服务与 MySQL 内；宿主侧只留薄 CLI `scripts/daily-run-ops.sh` 与 cron。不新增容器 / 常驻 worker / Kafka 主题 / Spark 作业；宿主 cron 只触发 `POST /quant/automation/tick`。 |
| D3 | **复用 `quant_pipeline_run` / `quant_pipeline_run_attempt`** | 唯一键沿用既有 `(pipeline_definition_id, trade_date, stage)`；attempt 独立。NORMAL 账本 `pipeline_definition_id = 定义 ID`（必须以 `P3_A3_` 开头，避免与 B0/B3/R1/R2 撞）；BACKFILL 账本 `pipeline_definition_id = P3_A3_BACKFILL:<dailyRunId>`。`run_id = QPR-<dailyRun 的 yyyyMMdd-8hex>-<stage>`，`attempt_id = QPA-<同段>-<stage>-<4 位尝试号>`。不复用/不改 B0/B3/R1/R2 的 stage 行。 |
| D4 | **新增 5 张控制表** | `quant_daily_pipeline_def`（版本化定义）→ `quant_daily_run`（日跑头/等待/过期）→ `quant_daily_action`（幂等动作/产物）→ `quant_daily_experiment_stop`（stopping 闸）→ `quant_chain_replay`（全链回放 manifest）。`file/phase47_automated_daily_run.sql`（Lead 已定；3-09 为 `file/phase46_evaluation_report.sql`）。 |
| D5 | **固定阶段序（11 个 stage）** | `GUARD → EXECUTE_ORDERS → REVIEW → METRIC → RULE_RUN → DECISION_CREATE → AUTO_CONFIRM → ORDER_CREATE → EVALUATION → ANCHOR → CHAIN_VERIFY`。阶段顺序固定、失败即停（不再自动继续下游）；BACKFILL 只走 `GUARD → METRIC → RULE_RUN → DECISION_CREATE → EVALUATION → CHAIN_VERIFY`，绝不执行、不确认、不建单、不锚定。 |
| D6 | **前瞻边界统一（T / T+1 09:30）** | 信号日 `trade_date=T`；`execution_date = nextTradingDay(T)`；`formal_deadline_at = execution_date 09:30:00 Asia/Shanghai`；`data_cutoff` = GUARD 通过时刻。A3 自动确认/自动建单只允许不晚于截止时刻（09:30:00，含）；A3 闸门与 PHASE3-09 F-01–F-08 同口径（`confirmed_at` / `order.create_time` 不晚于执行日 09:30）。受 A2 既有规则约束，NORMAL 决策创建必须发生在 T 当天（过午夜需走 BACKFILL，非正式）。 |
| D7 | **自动确认默认关闭，仅预登记实验可开** | 运行时全局 `a3.auto-confirm.mode=OFF`（默认）时不自动确认任何决策；设为 `EXPERIMENT_ONLY` 后，还需决策绑定一个 `REGISTERED` 实验、实验 `spec_json.autoConfirmAllowed=true`（默认 false、登记后冻结）、在有效窗口内、规则/版本与实验策略的 `sourceRuleId` 对齐、未被 `stopping.fired` 停止、前半段门禁通过。**没有**给任意 DRAFT 一键确认的写 API；自动确认人固定 `system:a3-auto-confirm` 并写 `A3_AUTO_CONFIRMED` audit。 |
| D8 | **三层幂等：阶段账本 → action 账本 → 领域幂等** | `quant_daily_action` 以 `(daily_run_id, stage, action_type, subject_key)` 唯一；quant 自己的动作（rule run / decision create / auto confirm）与领域写入**同一 DB 事务**；跨服务订单创建先预约 action，重试时按 `decision_id+code+side` 探测并收养既有订单；EVALUATION 靠 3-09 reportHash/requestId 幂等；execute/review/metric 本来就幂等。重试只新建 attempt，旧 attempt 不改；成功 action 不重做。 |
| D9 | **ORDER_CREATE 仅为本日跑创建的新确认 RULE 决策建买单** | 对每个通过闸门的 `CONFIRMED` 决策：按 `quant_decision_item.plannedQty>0` 逐项建 `BUY / MARKET / NEXT_OPEN / tif=DAY / signalDate=T / portfolioId`（`decisionId` 必带）；`strategy='A3:<dailyRunId>'` 仅作显示标记，不作关联。已有同 `decision_id+code` 的 BUY 委托则收养不重复；错误（业务风控拒绝）记订单级 `SKIPPED`，基础设施错误才令阶段 FAILED。**不自动生成 SELL/退出单、不自动平仓**（退出仍按 A2/FE-5 人工，REVIEW 对 READY 决策复盘）。 |
| D10 | **REVIEW 范围与语义** | 候选 = 启用的 lane 账户下、`status=CONFIRMED`、无 `quant_decision_review` 且 `decision_date≤T` 的决策（RULE 与 MANUAL 均纳入）；先读 `review-precheck`，仅 `canReview=true` 时调用 `POST /quant/decisions/{id}/review`（`reviewDate=T`）。不可复盘者只计入 `notReady`，不是失败；重复 review 因领域语义 `ALREADY_REVIEWED` 安全。 |
| D11 | **EVALUATION 按 3-09 契约调全部符合时点的 REGISTERED 实验** | 对 `DATE(registered_at)≤T` 且 `window_start_date≤T` 的全部 `REGISTERED` 实验调用 `EvaluationReportService.generate(experimentId, T, operator, requestId)`（同进程或同 API）；`asOfDate=T`；`requestId` 按（dailyRunId, stage attempt, experimentId）生成。`EXPLORATORY` / `WINDOW_OPEN` 是正常 200，不算失败；A3 只记录 `reportId/reportHash/conclusionLevel/sampleStatus/verdict/verdictReason/stopping.fired/counts`，**不传** run/attempt/gate 给 3-09，不把 EXPLORATORY 当正式结论。收到 `stopping.fired=true` → 写 `quant_daily_experiment_stop` 并在后续 DECISION_CREATE/AUTO_CONFIRM/ORDER_CREATE 停止为该实验新增样本/确认/自动建单（含既有订单路径不收养）。 |
| D12 | **与 B0/B3 批衔接：先宿主包装、后 GUARD 读账本** | 宿主 CLI `prereq` 先按序调用既有 `scripts/market-collect-daily.sh`（可选）→ `scripts/bigdata-ops.sh daily-close --trade-date T` → `scripts/b3-ops.sh daily --trade-date T`；A3 GUARD 只读这些既有账本：B0 `STREAM_DAILY_CLOSE` 最新 SUCCESS；B3 `AUDIT_FULL` / `RECONCILE_STREAM_BATCH` SUCCESS，`MARKET_QUALITY_SNAPSHOT` SUCCESS 或 `SKIPPED WATCH_SCOPE_EMPTY`。A3 不写 B3 结果、不改旧账本；B3 `AUDIT_FULL` 是当前态观测而非历史时点，A3 不把它当历史 as-of 证据。 |
| D13 | **ANCHOR / CHAIN_VERIFY / 全链回放** | ANCHOR 调 entry（`POST /chain/anchor` includeAudit=true，必要时分轮）、`POST /chain/reconcile`、`GET /chain/verify`；CHAIN_VERIFY 重建“报告→实验→决策→委托→成交→凭证→账→链证明”的只读证据清单与检查（阶段完整、链接存在、闸门口径、trade 三项对账差 0、链 valid、当日凭证 proofValid/currentMatches），写不可变 `quant_chain_replay`（`manifest_hash` 幂等）；**只读回放，不重新撮合、不改业务事实**。valid=false 时阶段 FAILED 并进入 attention。 |
| D14 | **BACKFILL = 显式、非正式、受限** | 只能通过 `runMode=BACKFILL` + `backfillReason`（1..500）显式发起；RUN 走 `GUARD→METRIC→RULE_RUN→DECISION_CREATE→EVALUATION→CHAIN_VERIFY`，决策带 `backfill=true/backfillReason`（A2 落 `captureStage=BACKFILL`），不自动确认、不建单、不执行、不锚定；一律不进 3-09 正式样本（F-01 等由 3-09 独立重算）。同 def/T 可有多轮 backfill（`run_seq` 递增，各自 ledger id 隔离）。 |
| D15 | **状态机：等待人工确认是一等状态** | daily_run：`PENDING → RUNNING → (WAITING_CONFIRMATION) → SUCCESS`；另有 `FAILED / CANCELLED / SKIPPED / EXPIRED`。存在本日跑产生但未确认的 DRAFT 时，阶段全跑完后用 `WAITING_CONFIRMATION`；人工 A2 confirm 后再调用 `POST /daily-runs`（ensure&advance）：**先判 `hasActionableNewConfirmation`**，有则**只对 `ORDER_CREATE` 新建 attempt 续跑**；已 SUCCESS 的 `EVALUATION/ANCHOR/CHAIN_VERIFY` 不新建 attempt（复用原 attempt/action）；无 actionable 且 pending=0 才 SUCCESS。到期未确认 → `EXPIRED`（tick/start 时持久化；读时给 `confirmationWindowClosed`）。`tick` 不自动重试显式 FAILED；崩溃遗留 RUNNING 在下一次拿锁时收口 `ORPHANED_ATTEMPT` 自动续跑。 |
| D16 | **失败、重试、取消、锁** | 阶段 FAILED 即 daily_run FAILED 并停；`POST .../retry` 仅用于 FAILED，从失败阶段起新建 attempt（成功阶段不重做，成功/跳过 action 收养）。同 def+T 整段用 MySQL 命名锁 `GET_LOCK`（独立连接、全程持有、finally RELEASE），并发返回 `DAILY_RUN_LOCK_BUSY`（CLI 退出 3），不建 attempt。`cancel` 只改控制状态，不删决策/委托/凭证；已 CANCELLED 的同 def/T NORMAL 不再重开（可用新定义或 BACKFILL）。 |
| D17 | **权限 / 审计 / 操作者** | 读 `QUANT_VIEW`；写 `QUANT_MANAGE` + 非空 `X-User-Name`（无新权限码）。自动步骤固定系统操作者 `system:a3-daily`（自动确认 `system:a3-auto-confirm`）；`quant_daily_run.triggered_by` 记录真人/调度。每次人工触发/重试/取消/验证写 `audit_log`（`A3_DAILY_RUN_STARTED/RETRIED/CANCELLED/COMPLETED/FAILED/EXPIRED/AUTO_CONFIRMED/VERIFIED` 等）；A3 不写 B1 `realtime_alert`、不发 Kafka。 |
| D18 | **失败告警 / FE / 调度** | 「告警」v1 = `audit_log` + `GET /quant/automation/attention` 卡片（FE-6 今日决策台/运营）+ `docker-healthcheck.py` FAIL/WARN；不新建通知渠道。FE-6 展示日跑阶段、失败原因、attempt、等待确认、重试人/产物链接；FE-7 展示实验 stopping 与评估报告链接；本阶段不改 `frontend/`，只给契约。调度 = 宿主 cron（`daily-run-ops.sh tick`），服务内无定时器；语义只由 `trade_date` 与 `data_cutoff` 判定，不用「现在几点」猜数据是否就绪。 |
| D19 | **已知限制（不隐藏）** | v1 日跑信号仍走 PHASE2-18 `quant_rule` / `quant_metric_value`（`members()` 取最新行业快照，非严格 PIT；脚本/指标定义历史未版本化），这是沿用既有口径而非 A3 新语义，进入日跑 metric 的 `knownLimitations` 与评估报告的既有 limitations；`market_daily_bar` 就绪只按行数阈值（非全市场完整性质检）；`quant_experiment.autoConfirmAllowed` 只在 `spec_json` 中；`quant_decision.experiment_id` 仍 40 字；`quant_experiment.experiment_id` 48 字（A3 校验 ≤40）。W20 前样本不足属正常，不降低 3-09 门槛。 |
| D20 | **W14–W16 拆分** | W14：迁移 + 定义/日跑/action/lock/attempt/read API + GUARD/EXECUTE/REVIEW/METRIC/RULE_RUN + 单测；W15：DECISION_CREATE/AUTO_CONFIRM/ORDER_CREATE + 3-09 EVALUATION + stop + ANCHOR/CHAIN_VERIFY + CLI + healthcheck；W16：回放异常注入、AC 证据、FE 契约/接口联调（只读）、回归与评审修复。 |

---

## 一、目标、可验证结果与非目标

### 1.1 目标（对应阶段计划 PHASE3-10 步骤 ①～⑧）

| 阶段计划步骤 | 可验证结果 |
|---|---|
| ① 日跑流水线（T 盘后 execute(T) → review → metric → rule run → decision → create NEXT_OPEN orders → evaluation/anchor） | 一个 `NORMAL` daily_run 按 D5 的 11 个 stage 顺序走完；`GUARD` 记录 `execution_date`、`formal_deadline_at`、`data_cutoff`；每步有 attempt 状态、计数与产物；任一阶段 FAILED 后下游不执行且原因可见。 |
| ② `quant_pipeline_run` 唯一/attempt 独立 | 沿用唯一 `(pipeline_definition_id, trade_date, stage)`；A3 每个 stage 一行逻辑 run + 多 attempt；同 `def+T` 重复触发不新建逻辑 run，只增 attempt（或幂等返回）；旧 attempt 结果不被覆盖。 |
| ③ 幂等/重试/失败告警 | 同 `daily_run` 重复执行不重复 rule run / 决策 / 委托 / 成交 / 凭证；失败阶段 `retry` 只新建该阶段及之后的 attempt；成功 action 收养；命名锁并发拒绝；`attention` + healthcheck + audit 可见。 |
| ④ 自动确认默认关闭（仅预登记实验可开关、可审计） | 默认 `OFF`：所有 RULE 决策留 `DRAFT`；`EXPERIMENT_ONLY` + `autoConfirmAllowed=true` + 规则对齐 + 窗口 + 未 stopped + 闸门通过才由 `system:a3-auto-confirm` 确认；每次自动确认有 `confirmed_by/at`、`audit_log` 与 action detail。 |
| ⑤ 前瞻边界（订单/确认需执行日前） | 自动确认/建单只允许 `now ≤ formal_deadline_at`；闸门实现 F-01–F-08 同口径的 `A3FormalGate`；超时返回 `FORMAL_WINDOW_CLOSED`（不确认/不建单）；BACKFILL 决策不进入正式评估。 |
| ⑥ 全链回放与 lineage | `GET .../lineage` 返回 报告→实验→决策→委托→成交→凭证→账→链 的节点/边；`CHAIN_VERIFY`/`verify` 生成 `quant_chain_replay` manifest；同状态重复验证同 `manifestHash` 复用；valid=false 给 issue code。 |
| ⑦ 与 B3 批衔接 | `prereq` CLI 依序运行 B0/B3；`GUARD` 校验其账本状态并记录 attempt 引用；B3 不成功则 A3 不进入交易/决策；B3 现态审计口径不被冒充历史。 |
| ⑧ FE 运营视图（FE-6/7） | 只读 `overview` / `daily-runs` / `attention` / `experiments/{id}/status` 字段与 FE-6 卡片、FE-7 实验停止/评估链接契约；无前端实现（本轮 FE 暂缓）。 |

### 1.2 非目标（PHASE3-10 明确不做）

- 不做新的因子/指标/策略/退出/择时语义；不修改 `EVAL_STD_V1`、不改 3-09 `minSamples`/门槛/F-01–F-08；不把 `EXPLORATORY` 当正式结论；不做回测/评估算法。
- 不自动平仓、不自动生成 SELL/退出单、不做实盘自动交易；所有成交仍是既有模拟交易链；**不自动改账/凭证/风控**。
- 不修改 A1 执行口径/A2 决策状态机/手工决策/`360`/memo 语义；不修改 trade/entry 的既有接口、表、撮合、记账与链。
- 不改 B0/B1/B2/B3/R1/R2 的既有作业/表/API/账本语义；不新建 Kafka 主题、Flink/Spark 作业、容器；不改 `scripts/bigdata-ops.sh` / `b3-ops.sh` / `research-ops.sh` 既有子命令。
- 不做新的通知渠道（短信/邮件/IM）；「失败告警」以 `attention` + healthcheck + audit 承载。
- 本轮不实现 `frontend/` 页面；只给 FE-6/FE-7 契约。
- 不做历史重演式重撮合：`CHAIN_VERIFY`/`verify` 只读重建证据与校验，不产生新的成交/凭证；BACKFILL 不做交易写。
- 不承诺 3-09 W20 前有 FORMAL 报告/有效样本；不降门槛。

### 1.3 与相邻阶段 / 既有资产的边界

| 相邻 | PHASE3-10 做 | 留给对方 / 不做 |
|---|---|---|
| PHASE3-01 A1 / trade | 经 trade API 调 `orders/execute`、`orders`（带 `decisionId`）、复用 `NEXT_OPEN` / `DAY` / portfolio 风控；只读 trade 对账 | 不改 `TradeOrderService`、撮合、T+1、费用、风控；不建新订单类型；不自动 SELL |
| PHASE3-05 B3 | 调用/读取 `P3_B3_DAILY_LITE` 三阶段账本；`prereq` 跑既有 `b3-ops daily` | 不写 `daily_audit_finding` / 快照 / 对账表；不改 B3 jobs；不把 B3 当前态审计当 T 日时点证据 |
| PHASE3-06 A2 | 调 `QuantDecisionService.create/confirm` 与 `precheck/review`；读取 `quant_decision*` 派生链 | 不改状态机/字段/memo/360；不绕过 A2 校验；不改旧决策/旧行；不自动生成 MANUAL 决策 |
| PHASE3-08 R2 | 读取 `quant_experiment`（`spec_json.autoConfirmAllowed` / `stoppingRules`）、`quant_strategy_version.sourceRuleId` | 不改实验/策略/回测表；不改变预登记不可变；不执行新策略 |
| PHASE3-09 R3 | 按 §8.1 调 `POST /quant/research/evaluations` / `EvaluationReportService.generate`，记录 `reportId/reportHash/…`；读 `stopping.fired` 写入 stop 闸 | 不传 run/attempt/gate；不改 EVAL_STD、不跳预登记、不把 EXPLORATORY 当正式；3-09 不写 A3 账本 |
| B0/B1/B2、FE-6/FE-7 | 只读 B0 `quant_pipeline_run`、B2 日历、B1 无写；给读 API/契约 | 不写 B1 告警/Kafka；本轮不改 `frontend/`；不新建推送渠道 |
| 旧 `scripts/paper-trade-daily.sh` / `trade-sim/run_paper.py daily` | 说明两者并存边界：旧脚本的委托无 `decision_id`，不进入 A3 链；**不得在同一账户/组合上与 A3 同时启用** | 不修改旧脚本、不迁移旧 paper 账户；旧日跑可保留或停用（由运维决定） |

---

## 二、现状盘点（2026-12-27 只读）与缺口

### 2.1 既有资产与硬事实

| 资产 | 现状 | 对 A3 的意义 |
|---|---|---|
| `quant_pipeline_run` / `_attempt` | `file/phase40`：`run_id varchar(48)` PK、`pipeline_definition_id varchar(64)`、`trade_date`、`stage varchar(40)`、`run_key varchar(220)` UNIQUE、`status` PENDING/RUNNING/SUCCESS/FAILED/CANCELLED/SKIPPED、`attempt int`、`current_attempt_id`、`run_mode` NORMAL/BACKFILL、`data_cutoff`、`triggered_by`；attempt `UNIQUE(run_id, attempt)`、`input_snapshot_ids`、`output_snapshot_id`、`metrics_json`、`error_code/msg`。 | A3 直接复用；不改表结构。A3 需遵守 `stage` 40 字、`run_id` 48 字；不复用 B0/B3/R1/R2 的 pipeline_definition_id。 |
| 已有 `pipelineDefinitionId` | B0 `P3_B0_DAILY_CLOSE`/`STREAM_DAILY_CLOSE`；B3 `P3_B3_DAILY_LITE` 三 stage；R1 `DATASET_BUILD`；R2 `P3_R2_FP|VAL|CORR|BT:<objectId>`、逐对象独立 ID；B3/R2 用 MySQL 命名锁 `GET_LOCK` + 独立连接 + 孤儿 `ORPHANED_ATTEMPT`。 | A3 账本用 `P3_A3_…` 前缀；沿用退出码 0/1/2/3 与锁/孤儿惯例。 |
| A1 `trade_order` | `execution_policy / signal_date / decision_id / portfolio_id / tif / create_time`；`POST /trade/orders` 校验 decision link（CONFIRMED、账户、数量、signalDate、组合），`POST /trade/orders/execute?tradeDate=T` 对 NEXT_OPEN 当日撮合、同日额度幂等、日终剩余 EXPIRED；成交 `trade_time=09:30`。 | A3 只调这些 API；订单创建非 requestId 幂等 → 必须靠 action + `decision_id+code` 探测收养。 |
| A2 `quant_decision` | `source`、`experiment_id varchar(40)`、`backfill`、`confirmed_by/at`、`cancelled_by/at`、`data_cutoff`、`status` DRAFT/CONFIRMED/CLOSED/CANCELLED；`QuantDecisionService.create` 要求非回溯 `decision_date==today`（`LocalDate.now(clock)`）；`confirm` 要求 `QUANT_MANAGE+X-User-Name`（`DecisionSupport.requireOperator`）。 | 决策创建同样非 requestId 幂等 → action 同事务；A3 的 `now ≤ formal_deadline` 与 A2 的 `today` 约束交集见 §6；自动确认要显式调用受审计的确认路径。 |
| 3-08 `quant_experiment` / `quant_strategy_version` | 实验：`status=REGISTERED`、`registered_at`、`window_start_date/window_end_date`、`spec_json`（含 `autoConfirmAllowed` 默认 false、`stoppingRules` 的 `stopAfterDate` 等）、`strategy_version_id`；策略：`source_rule_id` / `source_rule_version` 可空。**`autoConfirmAllowed` 无独立列**。 | A3 读 `spec_json` 判开关；规则对齐用 `source_rule_id/version`；无该字段的策略无法自动确认。`stopAfterDate` 参与 `effectiveWindowEnd`。 |
| 3-09 v1.1 契约（已落盘） | `POST /quant/research/evaluations` body `{experimentId, asOfDate, requestId?}`；`EvaluationReportService.generate(experimentId, asOfDate, operator, requestId)`；`quant_evaluation_report`（UK `(experiment_id, report_hash)`、request_id）与 `quant_evaluation_sample`；`asOfEnd=asOfDate 23:59:59.999`、due=`nextTradingDay(decision_date) ≤ asOfDate`、pendingDue/notConfirmed 不入分母、as-of 订单集合含 `create_time≤asOfEnd`；F-01–F-08 独立重算（含 `frozen_at≤asOfEnd`、`confirmed_at≤executionOpen` 与 `order.create_time≤executionOpen`、空值 reason）；`stopping.fired`；`EXPLORATORY` / `WINDOW_OPEN` 200 正常。 | A3 调同一服务；只记录 reportId/reportHash/conclusionLevel/sampleStatus/verdict/verdictReason/stopping.fired/counts；不传 gate；不建第三套评估口径；F gate 与 3-09 v1.1 对齐。 |
| 行情/日历/指标/规则 | `market_calendar(trade_date, prev_trade_date, next_trade_date, is_open)`（只存开市日；无开市时刻列）；`market_daily_bar` 已存在（T 日行数可查）；`QuantMetricService.compute(T, industryCode)` 幂等 upsert `quant_metric_value` 且 `QuantRuleService.run(ruleId, T)` 内部再次调用 compute 并新建 `quant_rule_run`+`quant_rule_result`。`QuantRuleService.run` **非幂等**（每次新 `QRUN-…`），且不是 `@Transactional`。 | 09:30 需作为固定常量（Asia/Shanghai）；METRIC 预计算，RULE_RUN 内再次 compute 幂等；RULE_RUN 必须包在 A3 事务里与 action 一起提交。legacy metric 成员取 `members()` 当前快照（非 PIT，D19）。 |
| 交易对账 / 链 | `GET /trade/reconcile?accountId=` 返回 `diffCash/diffCost/diffPnl`；`GET /chain/verify` 返回 `valid/chainValid/matched…/unanchoredVouchers`；`POST /chain/anchor` 无可锚定记录抛 1000；`GET /chain/records/VOUCHER/{entryId}` 返回 `proofValid/currentMatches`；`trade_voucher_link(fill_id→entry_id)`。 | CHAIN_VERIFY 的「三项差 0」「chain verify valid」判据取值；ANCHOR 先看 verify 的 `unanchored*` 再决定是否 anchor（避免无记录 1000）。 |
| 运行入口/脚本/监控 | `scripts/b3-ops.sh`/`b3_ops.py`、`bigdata-ops.sh`、`research-ops.sh` 均为宿主 Python（docker 调 Spark）；现有 `paper-trade-daily.sh` 用 `trade-sim/run_paper.py` 旧策略（无 decision）；`scripts/docker-healthcheck.py` 已含 B0/B1/B2/B3/R1/R2 只读检查（17 容器等）。 | A3 新 `daily-run-ops.sh` 采用同一宿主 CLI 风格；cron 只触发；healthcheck 增量；不破坏旧检查。 |
| 迁移/文档 | `file/phase40–45` 已存在（phase43 有两份文件）；`docs/design/API-DOCUMENT.md` 只到 3-08（3-09 最终以 Lead 收口为准）；3-09 用 `file/phase46_evaluation_report.sql`（Lead 定）；A3 用 `file/phase47_automated_daily_run.sql`（Lead 定，无冲突）；A3 不改 INDEX/API 文档（Lead 收口）。 |

### 2.2 要闭合的缺口

| 缺口 | PHASE3-10 闭合方式 |
|---|---|
| 没有按交易日的统一编排；B0/B3/R1/R2/quant 各自单点触发 | 固定 stage 序的 `DailyRunService`，一个 daily_run 记录全链阶段 → attempt → action；`tick` 仅触发。 |
| 没有“今天该跑什么、跑到哪、卡在哪、谁重试”的控制面 | 新 `quant_daily_pipeline_def/`run/action + 只读 `overview` / `daily-runs` / `attention`。 |
| 没有跨服务写入的动作幂等；重复触发可能重复 rule run/决策/委托 | `quant_daily_action` 唯一键 + quant 同事务、订单探测收养 + 领域幂等；重试只新建 attempt。 |
| 自动确认尚无闸门与运行策略 | 全局 `OFF` + 实验开关 + 规则对齐 + 窗口/停止/闸门；系统操作者 + audit；无万能确认 API。 |
| 前瞻边界依赖 3-09 重算，A3 侧没有执行前阻止 | `A3FormalGate` 同口径；在 `AUTO_CONFIRM`/`ORDER_CREATE` 前拦截，超时 `FORMAL_WINDOW_CLOSED`。 |
| 没有全链回放/lineage 与“chain verify valid + reconcile 三项差 0”的日维度断言 | `CHAIN_VERIFY` 生成 `quant_chain_replay` manifest（多检查 + issue 列表）与 `GET .../lineage`。 |
| B3 与日跑没有显式接口 | `GUARD` 读 B0/B3 账本 + `prereq` 包装调用既有 ops；不成功不进入下游。 |
| 失败不可见/无告警 | `attention` 卡片、healthcheck FAIL/WARN、audit、CLI 非 0 退出码。 |
| 同账户旧 `paper-trade-daily.sh` 可能与新日跑重复操作 | 设计边界：旧脚本无 `decision_id`，不进 A3 链；运维不得同账户同时启用；在详设 §11.2 风险与回退写明。 |

### 2.3 本阶段不承诺

- 不承诺当前 dev 有任何 `NORMAL` 日跑/正式样本；W20 前可能只有 `EXPLORATORY`（3-09 已明示）。
- 不承诺「自动退回测/历史重演会重新撮合」；A3 全链回放只读。
- 不承诺市场全量数据完整/时点；v1 只按行情行数与 B0/B3 账本就绪，明确已知限制（D19）。
- 不承诺自动退出/平仓或收益；不承诺任何策略有效。
- 不承诺无人值守零人工：默认需要人确认决策；`tick` 仅触发，不自动重试显式 FAILED、不自动确认超出实验开关的决策。

---

## 三、总体架构、边界与核心流程

### 3.1 组件与写入边界

```text
  宿主 cron / 运维                   前端（FE-6/7，本轮只契约）
        │ scripts/daily-run-ops.sh            │ GET /quant/automation/**
        │  (login→gateway 9000)               │ (QUANT_VIEW)
        ▼                                      ▼
   gateway 9000 ───────────────────────► hakira-ledger-quant 9045
        │  /quant/automation/**               │  automation 包（A3）
        │ (QUANT_MANAGE 写)                   │  ├ DailyPipelineDefService / DailyRunService
        ▼                                      │  ├ StageExecutionEngine + Stage 各执行器
   ┌─────────────────────── 同一 MySQL ───────┤  ├ DailyActionLedger / ExperimentStopGate
   │ quant_daily_pipeline_def / quant_daily_run│  ├ A3FormalGate (F-01–F-08 同口径)
   │ quant_daily_action / quant_daily_experiment_stop / quant_chain_replay
   │ quant_pipeline_run(_attempt)（复用；A3 前缀）· audit_log（同事务）
   │ 只读：quant_decision* / quant_experiment / quant_strategy_version / quant_rule*
   │       trade_order / trade_fill / trade_voucher_link / journal_entry / market_*
   └──────────────────────────────────────────┘
        │ RestTemplate（内部直连，固定路径，带系统操作者头）
        ├─► trade 9040：POST /trade/orders/execute?tradeDate=T；POST /trade/orders（decisionId）；GET /trade/reconcile?accountId=
        └─► entry 9020：POST /chain/anchor；POST /chain/reconcile；GET /chain/verify；GET /chain/records/VOUCHER/{entryId}
   quant 同进程：QuantDecisionService.create/confirm/precheck/review；QuantMetricService.compute；QuantRuleService.run；
                 EvaluationReportService.generate（3-09）；QuantDecision 只读 mapper
```

| 数据/动作 | 写者 | A3 写入口 | 约束 |
|---|---|---|---|
| `quant_daily_pipeline_def / run / action / experiment_stop / chain_replay` | quant（A3） | A3 service | 新表；无 FK/触发器；迁移幂等 |
| `quant_pipeline_run / _attempt` | A3 仅写 A3 ledger id 的 stage/attempt；其他阶段只读 | A3 service（与 action 事务配合） | 不改既有行/不改其他 prefix；旧 attempt 终态后不改 |
| `audit_log` | A3 同事务追加 | A3 service | `detail` ≤500 字（截断）；只追加 |
| 决策 / 决策物品 / confirm / review | quant A2 service | 同进程调 `QuantDecisionService`（create/confirm）/ `precheck/review` | 不直接 SQL 写 A2 表；不绕过 A2 校验 |
| `quant_rule_run / quant_rule_result / quant_metric_value` | quant 现有 service | 同进程调 `QuantRuleService.run` / `QuantMetricService.compute` | 事务由 A3 包裹（RULE_RUN action 与 run 同提交） |
| `quant_evaluation_report / sample` | 3-09 service | `EvaluationReportService.generate` | A3 只读 reportId/hash/...；3-09 自治 |
| trade 委托/成交/执行/对账 | trade | HTTP API（`X-User-Roles: TRADE_ORDER` + `X-User-Name: system:a3-daily`） | **不写 trade 表**；只在 trade 校验/幂等范围内 |
| entry 凭证/链 | entry | HTTP API（`chain/*`） | **不写 entry 表**；不新造凭证 |
| 外部数据采集、B0/B3/R1 Spark 作业 | 既有脚本/Spark | 宿主 `prereq` 调既有脚本 | A3 不调用/不改写；只读账本作为 GUARD 前置 |
| Kafka / Flink / 新容器 | — | 无 | 不新增 |

### 3.2 日跑定义（`quant_daily_pipeline_def`）与 lane

- 一个 **pipelineDefinitionId**（`^P3_A3_[A-Z0-9_]{2,57}$`，≤64）对应一份版本化 `definition_json`（`schemaVersion=a3-daily-def-v1`）与 `definition_hash = SHA-256(canonical JSON)`；`PUT` 更新会 `version_no+1` 并重算 hash；已开始的 daily_run 使用创建时冻结的 `definition_snapshot_json`（后续改定义不影响旧 run）。
- `definition_json` 固定结构（严格键、未知键拒绝）：

```json
{
  "schemaVersion": "a3-daily-def-v1",
  "lanes": [
    {"laneKey": "score_med", "ruleId": "QR-MED-SCORE-V1", "accountId": "SIM-001",
     "portfolioId": "PF-PAPER", "totalBudget": "100000.00", "maxItems": 10,
     "exitPolicy": null, "experimentId": null, "note": null, "enabled": true}
  ],
  "dataReadiness": {"minBarRows": 1, "requireB0DailyClose": true, "requireB3Daily": true}
}
```

  - `lanes` 1..20 条，`laneKey` 同定义内唯一（`[A-Za-z0-9_.-]{1,32}`）、至少 1 条 `enabled=true`（保存时）；`ruleId` 必须存在；`accountId` 存在；`portfolioId` 存在且属于 `accountId`；`totalBudget` 为 >0、2 位小数字符串；`maxItems` 1..100（缺省 10）；`exitPolicy` 可空（null 由 A2 默认）；`experimentId` 可空、≤40。
  - **lane 是幂等/归属单位**：RULE_RUN/DECISION_CREATE 的 action `subject_key=laneKey`；lane 也是每天确定「用哪条规则、哪个账户/组合、多少预算、最多几只」的唯一来源（CLI 不逐项传预算）。
  - 定义只能在创建时/更新时写（`QUANT_MANAGE`）；`status` `ACTIVE`/`PAUSED` 由 `PUT` 设置；已有 run 继续按快照走到终态（不因随时暂停而中断，若要立刻停用 `cancel`）。
  - 默认生成/建议 id：`P3_A3_DAILY_DEFAULT`；不自动 seed（迁移只建表，不写种子）。

### 3.3 时间语义与日跑身份

| 名称 | 定义 | 存储/来源 |
|---|---|---|
| 信号日 `trade_date = T` | 日跑归属交易日；数据只用 ≤T；T 必须 `market_calendar.is_open=1` 的交易日（覆盖感知规则见 §GUARD） | `quant_daily_run.trade_date`；`quant_pipeline_run.trade_date` |
| 执行日 `execution_date` | `nextTradingDay(T)`（`market_calendar` 中 >T 的第一个开市日）；无则 GUARD FAILED `NEXT_TRADING_DAY_MISSING` | `quant_daily_run.execution_date`；`formal_deadline_at` |
| 正式截止 `formal_deadline_at` | `execution_date 09:30:00` Asia/Shanghai（A 股开盘口径同 PHASE3-01 `trade_time=09:30`）；固定常量，日历无时刻列不臆造更多时刻 | `quant_daily_run.formal_deadline_at` |
| `data_cutoff` | GUARD 通过时读取/确认数据的时刻（`Clock.now(Asia/Shanghai)`）；用于运行账本可追溯，不参与「现在几点猜数据就绪」 | `quant_daily_run.data_cutoff`；`attempt.data_cutoff`（该 attempt 开始时刻） |
| `run_mode` | `NORMAL` = 当天盘后正式日跑；`BACKFILL` = 显式补录（非正式） | `quant_daily_run.run_mode`；`quant_pipeline_run.run_mode` |
| `now` 的用途 | 只用于：① 判定 `now ≤ formal_deadline_at`（业务闸门）；② `today` 与 A2 `非回溯创建`的一致性；③ 记录时间戳。**不**用时钟判定数据是否「应该」就绪（除 `today` 是否交易日用于 tick 起始） | `Clock`（复用 `MarketClockConfig.marketClock()`，测试可固定） |
| `today` 与 A2 日期 | A2 的 `RULE create` 非回溯必须 `run.tradeDate==today`；因此 `DECISION_CREATE` 在 NORMAL 且 `T!=today` 时失败 `NON_BACKFILL_DATE_CHANGED`（需重跑 BACKFILL，非正式）。见 §6.3 | — |

**ID 规则（≤48/64 校验）：** `daily_run_id = QDR-<yyyyMMdd>-<8 hex>`；`run_id = QPR-<yyyyMMdd>-<8 hex>-<stage>`；`attempt_id = QPA-<yyyyMMdd>-<8 hex>-<stage>-<4 位 attempt>`（例 `QPA-20261228-a1b2c3d4-ORDER_CREATE-0001`，32~42 字）；`replay_id = QCR-<yyyyMMdd>-<8 hex>`。`run_key = <ledger_pipeline_definition_id>|<trade_date>|<stage>`（沿用既有唯一键）。`pipeline_definition_id` 前缀 `P3_A3_` 归一化防撞（保留 `P3_B0_/P3_B3_/P3_R1_/P3_R2_/P3_A3_BACKFILL:` 只由系统生成）。

### 3.4 日跑状态机（`quant_daily_run.status`）

```text
                 start/advance                         all stages terminal
 PENDING ─────────────────► RUNNING ────────────────► SUCCESS（无待确认 DRAFT）
                               │  ▲                         ▲
                    guard skip │  │ retry (FAILED only)     │ confirm/resume（仅 ORDER_CREATE 新 attempt）→ pending=0
                               ▼  │                         │
                            SKIPPED  FAILED ────────────────┘
                                              │
                   all stages done & DRAFT>0 & now≤deadline → WAITING_CONFIRMATION ── deadline passed → EXPIRED
                   any state (not RUNNING/SUCCESS/SKIPPED/CANCELLED) ── cancel → CANCELLED
```

- `PENDING`：daily_run 已建，尚未开始；`RUNNING`：有 stage attempt 在跑/刚崩溃未收口（拿锁时收口）；`WAITING_CONFIRMATION`：本轮阶段已全部执行完，仍有本日跑产生且未确认的 `DRAFT` 决策（`waiting_reason=PENDING_HUMAN_CONFIRMATION`）；`SUCCESS`：全部阶段终态且无待确认 `DRAFT`；`FAILED`：某 stage latest attempt FAILED（`current_stage` 指向失败阶段）；`SKIPPED`：GUARD 判定 `NON_TRADING_DAY` 或 `NO_ACTIVE_LANES`；`EXPIRED`：等待超过 `formal_deadline_at`，不再自动确认/建单（已存在的事实不删）；`CANCELLED`：操作者取消（只停自动化）。
- `current_stage` = 最近一次尝试的 stage（失败时即失败阶段）；`started_at` 首 attempt；`finished_at` 只对终态（SUCCESS/FAILED/SKIPPED/CANCELLED/EXPIRED）写入；WAITING_CONFIRMATION 留空。
- **阶段状态**沿用 `quant_pipeline_run`：PENDING/RUNNING/SUCCESS/FAILED/CANCELLED/SKIPPED。A3 中除 `GUARD` 的终态 SKIP 外，其它 stage 的「无工作」是 SUCCESS + 计数 0（或 action SKIPPED），不把软跳过当 FAILED。`FAILED` 阶段之后不运行下游。
- `EXPIRED` 的持久化：在 `tick` 处理全部 `WAITING_CONFIRMATION` 超期 run，以及 `start/advance` 对当前 run 的检查；读接口在未持久化时返回计算字段 `confirmationWindowClosed`。`tick`/`start` 看到 `WAITING` 且 `now > deadline`（晚于 09:30:00）→ 置 `EXPIRED` 并 audit。

### 3.5 日跑流程（NORMAL）逐阶段摘要

| # | stage | 做什么 | 产物/关键计数 | 幂等/重试要点 |
|---|---|---|---|---|
| 1 | `GUARD` | 日历/覆盖/下一交易日/未来日；行情就绪；B0/B3 账本前置；lane 规则/账户/组合校验；设置 `execution_date/data_cutoff/formal_deadline_at` | `tradeDate/executionDate/formalDeadlineAt/barCount/b0StageRefs/b3StageRefs`；`SKIPPED NON_TRADING_DAY / NO_ACTIVE_LANES` | 重跑同 stage 只刷新判定；非交易日终态 SKIP |
| 2 | `EXECUTE_ORDERS` | 调 `POST /trade/orders/execute?tradeDate=T`（全账户，trade 默认参与率 0.10） | `filledCount/rejectedCount/skippedCount/expiredCount/resultDigest` | trade 同日执行幂等（同日成交额度/已终态单不重复）；失败重试安全 |
| 3 | `REVIEW` | lane 账户下 CONFIRMED 且未 review、`decision_date≤T`；precheck READY → `review(reviewDate=T)` | `candidates/ready/reviewed/alreadyReviewed/notReady` | `ALREADY_REVIEWED` 安全；NOT_READY 非失败；重试跳过已 review |
| 4 | `METRIC` | 对 lanes 规则去重的 `industry_code` 调 `QuantMetricService.compute(T, industry)` | `industries[{industryCode,universeSize,codesWithMetrics,valueRows}]` | upsert 幂等；空股票池 → FAILED `METRIC_UNIVERSE_EMPTY` |
| 5 | `RULE_RUN` | 每 lane：`QuantRuleService.run(ruleId,T)`，拿到 `QRUN` | `lanes[{laneKey,runId,ruleId,ruleVersion,universeSize,hitCount}]` | **action `RULE_RUN` subject=laneKey**；与 run 同事务；重试收养不新建 |
| 6 | `DECISION_CREATE` | 每 lane：`QuantDecisionService.create(runId, accountId, budget…)` → DRAFT；实验 lane 先查窗口/停止 | `decisions[{laneKey,decisionId,status}]`；`warning/skipped` | **action `DECISION_CREATE` subject=laneKey**；与决策同事务；重试收养 |
| 7 | `AUTO_CONFIRM` | 默认仅统计；`EXPERIMENT_ONLY` 时按 §5 闸门对 DRAFT 逐条调用 A2 `confirm` | `mode/autoConfirmedCount/pendingCount/ineligibleByReason` | 与 confirm 同事务/重试不会重复 confirm（非 DRAFT 跳过）；审计 |
| 8 | `ORDER_CREATE` | 先对绑定实验的 CONFIRMED 决策查 `stopping` 闸（停止→SKIPPED、不探测/不收养）；通过后再过闸门 → 每项 `plannedQty>0` 建 BUY NEXT_OPEN 单（`decisionId`）；探测既有单须校验字段 | `orders[{decisionId,code,orderId,status}]`；`pending/skipped` | **action `ORDER_CREATE` subject=`decisionId|code`**；先探测既有单；创建前预约，崩溃后收养；不重复 |
| 9 | `EVALUATION` | 全部符合时点的 REGISTERED 实验调 3-09 `generate` | `reports[{experimentId,reportId,reportHash,conclusionLevel,sampleStatus,verdict,stoppingFired}]`；`stoppedExperiments` | 3-09 reportHash/requestId 幂等；`EXPLORATORY` 正常；记录 reused |
| 10 | `ANCHOR` | `/chain/verify` 看未存证 →（若有）`/chain/anchor {includeAudit:true}` 分轮 → `/chain/reconcile` | `anchoredVouchers/anchoredAudits/blockHeights/verifyValid` | 无待锚定→no-op SUCCESS；重复调用不新造凭证 |
| 11 | `CHAIN_VERIFY` | 构建只读 manifest 并执行校验；写 `quant_chain_replay`；valid=false → FAILED | `replayId/manifestHash/valid/issueCount/counts` | 同状态同 `manifestHash` 复用；不写业务事实 |

> 详细算法、SQL 与字段见 [详细设计](../../detailed-design/phase3/PHASE3-10-AUTOMATED-DAILY-RUN-FULL-CHAIN-REPLAY-DETAILED-DESIGN.md) §3–§7；BACKFILL 只走 stage 1→4→5→6→9→11（无 2/3/7/8/10）。

### 3.6 调度与半自动边界（`tick`，默认无内置定时器）

- 宿主 cron 是唯一时间触发器：建议（实现后由 Lead/运维启用，不由 A3 自动写 crontab）：
  - 17:45 交易日：`scripts/daily-run-ops.sh prereq --trade-date "$(date +%F)"`（可选 `--collect` 先跑采集；再 B0 `daily-close` 与 B3 `daily`）→ `scripts/daily-run-ops.sh tick`；
  - 盘后到 `execution_date 09:30` 前可每 15 分钟 `tick`，用于「人工确认后自动续跑」与收口孤儿/过期；不建议高频。
- `tick` 语义（服务内 `POST /quant/automation/tick`，`QUANT_MANAGE`，v1.1 修正）：
  1) 过期：把全部 `WAITING_CONFIRMATION` 且 `now > formal_deadline_at` 的 run → `EXPIRED`；
  2) 对每个 `ACTIVE` 定义，处理**该定义全部未终态 run（含前一交易日）**：`PENDING/RUNNING` → 拿锁+孤儿收口+续跑；`WAITING_CONFIRMATION` 未过期 → **先判 actionable**：若有**新确认**（由本 run 产生、CONFIRMED、尚无 `ORDER_CREATE` action、闸门通过）→ **只对 `ORDER_CREATE` 新建 attempt 续跑**（已 SUCCESS 的 EVALUATION/ANCHOR/CHAIN_VERIFY 不新建 attempt）；否则若 pending=0 → SUCCESS；否则 no-op；`FAILED` 不自动 retry；`SUCCESS/SKIPPED/CANCELLED/EXPIRED` no-op；
  3) 仅为 **今天**（`Clock` today 为开市日且无今日 NORMAL run）创建新 run：**先只读 `readinessPrecheck`**（与 GUARD 同条件：开市+下一交易日、`market_daily_bar` 行数≥minBarRows、require B0/B3 前置可接受、enabled lanes 非空）；通过才 ensure&advance 创建；不通过 → `NOOP NOT_READY`，**不创建 run/attempt**。若 today 非开市/不在日历覆盖 → `NOOP`。已有今日 run → 由 2) 处理；
  4) 结果汇总 `results[]`（outcome 与 run 摘要；含 `ADVANCED/NOOP/EXPIRED/SKIPPED/FAILED/LOCK_BUSY` 等，NOOP 带 reason）。
- **v1.1 为什么改**：v1.0 的 tick 在 00:00–09:30 会为「今天」创建 run → GUARD 因行情未就绪 FAILED，随后收盘时同一自然键已有 FAILED 而不能新建；且 v1.0 只扫描 today 的 run，无法在 T+1 08:00 人工确认后续跑前一日 T 的 WAITING。v1.1 用 readinessPrecheck 阻止早盘建 run，并扫描所有未终态 run（含跨日 WAITING）。这是保留「T+1 09:30 前确认」方案的必要配套（见 §6.5）。
- `tick` **不**自动调用 `bigdata-ops`/`b3-ops`/采集（这些由 `prereq` 包装或已有 cron 负责）；`prereq` 失败不改变 A3 账本；A3 的 `GUARD` 会因前置账本不满足而 FAILED `PREREQ_B0/B3_NOT_READY`。
- **半自动承诺**：默认所有决策仍要人工 `confirm`（A2/FE-5）；A3 自动的是编排、幂等、重试、回放与（仅预登记实验允许时的）确认；不冒充「无人值守实盘自动交易」，不自动平仓。

---

## 四、幂等、重试与失败语义

### 4.1 三层幂等

1. **阶段账本**（`quant_pipeline_run`）：`(ledger_pipeline_definition_id, trade_date, stage)` 唯一；重复触发只增加 attempt，不新建逻辑 run；最新 attempt 是现状，历史 attempt 留档。
2. **动作账本**（`quant_daily_action`）：`(daily_run_id, stage, action_type, subject_key)` 唯一；`SUCCESS/SKIPPED` 在重试时直接复用（`adopted` 标记）；`FAILED` 重试；`RUNNING`（仅跨服务订单有）用探测收养。**不同 daily_run/不同 stage 互不干扰。**
3. **领域幂等**：`execute`（同日额度/终态不变）、`review`（`ALREADY_REVIEWED`）、`metric.compute`（upsert）、`evaluate`（`reportHash`/`requestId`）、`anchor`（不重复存证）、`decision confirm`（非 DRAFT 拒绝）、`order create`（A3 不依赖其幂等，先探测）。

```text
一次 attempt 内：
  QUANT_SIDE 动作：BEGIN → 锁 action 唯一键/查无 → 领域 effect（同库同事务）→ action SUCCESS + target_id → COMMIT
                  （失败/崩溃自动回滚 action，无“有结果无账”窗口；重试重建）
  ORDER 动作：   read action → 无/FAILED → INSERT RUNNING → HTTP create → UPDATE SUCCESS(target orderId)
                 崩溃遗留 RUNNING → 探测 trade_order(decision_id, code, side='BUY', signal_date=T)
                                    → 有则 SUCCESS(adopted=1)；无则重新 create
  EVALUATION：    直接调 3-09 generate（reportHash/requestId 幂等）→ 以 reportId 记 action SUCCESS
```

### 4.2 重试 / 续跑 / 取消 / 孤儿

| 操作 | 允许状态 | 动作 | 不做什么 |
|---|---|---|---|
| `POST /quant/automation/daily-runs`（ensure & advance） | 新建；已有 `PENDING/RUNNING` 崩溃恢复；`WAITING_CONFIRMATION`；其它状态只返回现状 | 无则建；有 `RUNNING` 无锁则收口孤儿并新 attempt 续跑；`WAITING` **先判新确认（actionable）** → 仅 `ORDER_CREATE` 新 attempt 续跑（已 SUCCESS 的后续 stage 不重做）；否则 pending=0 → SUCCESS；否则 no-op | 不自动重试 `FAILED`；不复活 `CANCELLED/EXPIRED/SKIPPED`；不重复成功阶段 |
| `POST .../retry` | 仅 `FAILED`（崩溃 `RUNNING` 收口后可续） | 拿锁 → 收口孤儿（若有）→ 取 `current_stage` 为新 attempt → 成功后按阶段序继续后续新 attempt | 不重做 `SUCCESS` 阶段；不改旧 attempt/旧结果；不重做已 `SUCCESS/SKIPPED` action |
| `POST .../cancel` | `PENDING/WAITING_CONFIRMATION/EXPIRED/FAILED`（`RUNNING` 需等锁释放/收口） | 置 `CANCELLED` + audit；已产生的决策/委托/凭证保留、后续不自动继续 | 不删数据、不取消已存在委托/决策（要取消走 A2/trade 各自 API） |
| `POST .../verify` | 任意非 `RUNNING`（或拿锁后） | 只读重建 manifest ∈ `quant_chain_replay`（幂等） | 不推进阶段、不改业务事实 |
| `tick` | 见 §3.6 | 同 start；过期 `WAITING` → `EXPIRED` | 不自动 `retry` `FAILED` |
| 崩溃遗留 `RUNNING` | 拿锁后 | 旧 attempt → `FAILED ORPHANED_ATTEMPT`（只改 status/finished/error），按 `start/tick`/`retry` 继续；成功 action 收养 | 不把其它 def/T 的行当孤儿；不删旧 attempt |

- **attempt 不可变**：终态（SUCCESS/FAILED/SKIPPED/CANCELLED）后不改 `metrics_json/output_snapshot_id/data_cutoff`；唯一例外是孤儿 RUNNING→FAILED。重跑永远是 `attempt+1`。
- **锁**：整次 `start/retry/verify/tick` 对该 `(pipelineDefinitionId, tradeDate)` 持 `GET_LOCK('hakira:a3:<sha16(def+T)>', 0)` 独立 JDBC 连接；拿不到 → `DAILY_RUN_LOCK_BUSY`（不建 attempt、不改行）；连接断开/进程死自动释放。持锁后才做孤儿收口与 attempt 创建。BACKFILL 也共用该 def+T 锁（同一日不允许 normal 与 backfill 并发写同 chain）。
- **失败分类**：基础设施/未知错误 = stage `FAILED`（可 `retry`，重试沿用收养）；可预期的业务结果 = action `SKIPPED` 或子计数（不算阶段失败）：例如实验窗口已关/已 stopped、实验已注册日期晚于 T、订单创建被风控拒绝、review precheck NOT_READY、评估 EXPLORATORY/WINDOW_OPEN。其它业务拒绝（如 3-09 非预期 1000、rule 不存在）→ `FAILED` 并显示原因，不自动重试。

### 4.3 失败矩阵（摘要；详细见详设 §7）

| 场景 | 账本落点 | 退出/可见 | 恢复 |
|---|---|---|---|
| 日期格式/参数/无权限 | 不建 attempt | API 1000 / CLI 2 | 修正参数或权限后重试 |
| T 未来 / 日历未覆盖 / 下一交易日缺失 | `GUARD FAILED`（对应 code） | daily FAILED；attention | 修日历/换 T；不冒充 SKIPPED |
| T 非交易日 / 无 enabled lane | `GUARD SKIPPED`（`NON_TRADING_DAY` / `NO_ACTIVE_LANES`） | daily SKIPPED，CLI 0 | 无补偿；不产任何下游 |
| 行情行数不足 / B0 或 B3 前置未成功 | `GUARD FAILED`（`MARKET_BAR_NOT_READY` / `PREREQ_*_NOT_READY`） | daily FAILED；不执行 | 跑采集/B3，`retry` |
| 并发触发 | API `DAILY_RUN_LOCK_BUSY`；不建 attempt | CLI 3 | 等锁/释放后再来 |
| 崩溃遗留 RUNNING | 下次拿锁：旧 attempt FAILED `ORPHANED_ATTEMPT` → 新 attempt | daily 曾 RUNNING→续跑或 FAILED | `start`/`tick` 自动；或显式 `retry` |
| trade/entry/quant 5xx/超时 | 阶段 FAILED（`UPSTREAM_*` / `TRADE_EXECUTE_FAILED` / `ANCHOR_FAILED` …） | daily FAILED；重试 | 修上游后 `retry`（成功 action 不重做） |
| 订单创建业务拒绝（风控/资金等） | action `SKIPPED ORDER_CREATE_REJECTED` | 仍可 SUCCESS + 计数；FE 可见 | 不自动重试；人工在 A2/FE-5 处理（不改预算自动重下） |
| 自动确认不满足闸门 | action `SKIPPED` 原因（`AUTO_CONFIRM_NOT_ALLOWED` / `FORMAL_WINDOW_CLOSED` 等） | 留 DRAFT；等待/过期 | 人工确认或保持 DRAFT |
| 确认后但 deadline 已过 | `AUTO_CONFIRM/ORDER_CREATE SKIPPED FORMAL_WINDOW_CLOSED` | 不建正式单；daily `EXPIRED` | 不补单；新决策或人工；3-09 判非正式 |
| 评估 EXPLORATORY / WINDOW_OPEN | action SUCCESS + 记录结论 | 不算失败；FE 显示探索性 | — |
| 评估 `stopping.fired=true` | action SUCCESS + `quant_daily_experiment_stop` | 后续 lane 不再新增/确认/自动建单（ORDER_CREATE SKIPPED，含既有订单） | 人工处理，不自动平仓 |
| chain verify invalid / 三项对账差非 0 | `CHAIN_VERIFY FAILED CHAIN_VERIFY_INVALID`（manifest issues） | daily FAILED；attention | 查证据/账/链根因，不自动改账 |
| 等待人工确认 | daily `WAITING_CONFIRMATION` | 不算失败；FE 卡片 | 人工 A2 confirm → `start`/`tick` 续跑；到期 `EXPIRED` |

---

## 五、自动确认闸门（默认关闭）

**运行时策略**：`a3.auto-confirm.mode`（quant 配置/环境 `A3_AUTO_CONFIRM_MODE`）∈ `OFF`（默认）/ `EXPERIMENT_ONLY`。创建 daily_run 时冻结进 `auto_confirm_policy_json`（`{mode, capturedAt, source}`），全程按快照；无全局「全部允许」开关。**无任何 API 能把任意 DRAFT 一次确认**（自动确认只能由 `AUTO_CONFIRM` stage 的内部服务执行）。

只有同时满足以下全部条件，A3 才通过 A2 的 `confirm` 把 DRAFT→CONFIRMED（调用时仍按 A2：行锁、冻结 snapshot/memo、写 `confirmed_by/at` 与 `DECISION_CONFIRMED`）：

| # | 条件（全部 AND） | 不满足时的结果 |
|---|---|---|
| A1 | 运行时 mode=`EXPERIMENT_ONLY`，且 daily_run `run_mode=NORMAL` | mode=OFF：不做任何确认，留 DRAFT（默认行为） |
| A2 | 决策 `source=RULE`、`status=DRAFT`、`backfill=0`、`decision_date=T`，且由本日跑 `DECISION_CREATE` 产生 | 非本日跑/手动决策不自动确认 |
| A3 | lane `experimentId` 非空且等于 `decision.experiment_id`；实验存在、`status=REGISTERED`、`DATE(registered_at) ≤ T` | SKIPPED 原因（`AUTO_CONFIRM_NO_EXPERIMENT` 等） |
| A4 | 实验 `spec_json.autoConfirmAllowed=true`（3-08 冻结，默认 false，登记后不可改） | `AUTO_CONFIRM_NOT_ALLOWED` |
| A5 | `effectiveWindowEnd = min(window_end_date, stopAfterDate)`；`window_start_date ≤ T ≤ effectiveWindowEnd` | `AUTO_CONFIRM_OUT_OF_WINDOW` |
| A6 | 未停止：无 `quant_daily_experiment_stop` 行，且无该实验任一 `quant_evaluation_report` 的 `stopping_json.fired=true` | `AUTO_CONFIRM_EXPERIMENT_STOPPED` |
| A7 | 规则对齐：`quant_experiment.strategy_version_id → quant_strategy_version.source_rule_id = decision.rule_id` 且 `source_rule_version = decision.rule_version`（字段非空） | `AUTO_CONFIRM_STRATEGY_NOT_RULE_LINKED` 等 |
| A8 | A3 闸门（confirm 前）：`snapshot` 存在且 `capture_stage=CREATE`、`data_cutoff ≤ decision_date 23:59:59`、`now ≤ formal_deadline_at`（`formal_deadline_at = executionOpen(T)`） | `FORMAL_WINDOW_CLOSED` / `FORMAL_GATE_FAILED` |
| A9 | 同步复检：决策仍 DRAFT；`experiment_stop` 检查与 A2 `confirm` 在同一事务内再次通过 | 状态已变则跳过/保持；不盲目 confirm |

- 通过后：`confirmed_by` 固定 `system:a3-auto-confirm`（≤64），`confirmed_at` 用 `Clock`；`audit_log` 追加 `A3_AUTO_CONFIRMED`（`detail` 含 `dailyRunId, laneKey, decisionId, experimentId, experimentDefinitionHash, autoConfirmAllowed, ruleId/ruleVersion, runId, policyMode, formalDeadlineAt`），并保留 A2 的 `DECISION_CONFIRMED`。action `AUTO_CONFIRM` `status=SUCCESS` 记 `target_id=decisionId`、`detail.gates`。
- 不满足：留 `DRAFT`，action `SKIPPED` + 稳定 reason；阶段仍 `SUCCESS`（默认 OFF 时只统计 `pendingConfirmation`）。
- 自动确认后可继续 `ORDER_CREATE`（同一 run，若 `now ≤ deadline`）自动建单；否则到截止不再建单。
- **stopping**：一旦任一 3-09 报告 `stopping.fired=true`（不论来源），A3 的 `DECISION_CREATE` 对绑定该实验的 lane 直接 SKIPPED `EXPERIMENT_STOPPED`，`AUTO_CONFIRM` 同样不再确认，`ORDER_CREATE` 对绑定该实验的决策（含既有/可收养订单路径）一律 SKIPPED `EXPERIMENT_STOPPED`、不探测不收养不建单；已存在事实/委托/样本保留，不自动撤销/撤单。

---

## 六、前瞻边界与正式资格

### 6.1 与 3-09 v1.1 同口径的 `A3FormalGate`

`A3FormalGate` 是 A3 在 `AUTO_CONFIRM`/`ORDER_CREATE` 前与 `CHAIN_VERIFY` 使用的纯函数；条件与 reason 对齐 3-09 v1.1（总体 §4.3 / 详设 §3.4）。`asOfEnd = asOfDate 23:59:59.999`；A3 动作闸门取 `asOfDate = execution_date = nextTradingDay(T)`（最早能纳入该决策的报告日；同一天 `asOfDate=T` 的报告里它是 `pendingDue`，见 §6.5）。`AUTO_CONFIRM` 前只用 `preConfirm` 子集（不检查尚未写入的 `frozen_at`/`confirmed_at`）；`ORDER_CREATE` 与 `CHAIN_VERIFY` 用完整 gate。A3 不把 gate 传给 3-09，3-09 独立重算。

| 编号 | 条件 | 不满足的 formalReason（对齐 3-09 v1.1） |
|---|---|---|
| F-01 | `decision.backfill=0` | `BACKFILL` |
| F-02 | `data_cutoff` 非空且 `≤ decision_date 23:59:59` | `DATA_CUTOFF_MISSING` / `DATA_CUTOFF_AFTER_DECISION_DAY` |
| F-03 | `quant_decision_snapshot` 存在、`capture_stage=CREATE`、`frozen_at` 非空且 `≤ asOfEnd` | `SNAPSHOT_MISSING` / `SNAPSHOT_NOT_CREATE` / `SNAPSHOT_NOT_FROZEN` / `SNAPSHOT_FROZEN_AFTER_ASOF` |
| F-04 | `confirmed_at` 非空且 `≤ executionOpen(decision_date)` | `CONFIRMED_AT_MISSING` / `CONFIRMED_AFTER_EXECUTION_OPEN` |
| F-05 | 每张 as-of 关联订单：`execution_policy=NEXT_OPEN`、`order_type=MARKET`、`tif=DAY` | `ORDER_POLICY_NOT_NEXT_OPEN` / `ORDER_TYPE_NOT_MARKET` / `ORDER_TIF_NOT_DAY` |
| F-06 | 每张 as-of 关联订单 `signal_date` 非空且 `trade_date = nextTradingDay(signal_date)` | `ORDER_SIGNAL_DATE_MISSING` / `ORDER_TRADE_DATE_MISMATCH` |
| F-07 | 每张 as-of 关联订单 `create_time ≤ executionOpen(signal_date)` | `ORDER_CREATED_AFTER_EXECUTION_OPEN` |
| F-08 | 每个 BUY 关联订单 `signal_date = decision_date` | `BUY_SIGNAL_DATE_MISMATCH` |

- `executionOpen(d) = nextTradingDay(d).atTime(09:30)`（Asia/Shanghai）；`nextTradingDay` 由 `market_calendar` 求；缺失 → 记 `CALENDAR_NOT_COVERED`（稳定失败码，不 NPE）。
- **null 安全/顺序**（对齐 3-09 v1.1）：`data_cutoff`/`confirmed_at`/`frozen_at` null 各自对应上述 reason；`snapshot` 缺失/非 CREATE/未冻结/冻结晚于 asOfEnd 各有独立 reason；订单 `signal_date` null → `ORDER_SIGNAL_DATE_MISSING` 并**跳过该单 F-06 比较/F-07/F-08**（F-05 仍检查），不调用 null 的方法。
- 边界：`≤ 09:30:00` 通过、`09:30:01` 不通过；`frozen_at ≤ asOfEnd` 含相等；A3 自动确认/自动建单还须 `now ≤ daily_run.formal_deadline_at`。
- A3 在 AUTO_CONFIRM 时刻 F-05–F-08 通常空真（尚无订单）；ORDER_CREATE 记录 `ordersPrecheck` 结果（完整 F-01–F-08 + deadline）；CHAIN_VERIFY 的 manifest 用同一 evaluate（asOfDate=execution_date）记录 `formalEligible/formalReasons`。完整 gate 不通过 → SKIPPED `FORMAL_WINDOW_CLOSED`/`FORMAL_GATE_FAILED`（带 reasons）或 CHAIN_VERIFY issue。
- 契约矩阵与测试：详设 §10.6 对照 3-09 v1.1 逐条 reason；§10.1 `A3FormalGateTest` 覆盖 null/跨午夜/负例；**3-09 文档未改**。
- **A3 自己的限制**：自动确认/自动下单必须 `now ≤ daily_run.formal_deadline_at`；不等同于「3-09 一定把该样本计为正式」（3-09 仍独立重算 F-01–F-08）。到期后 A3 不自动确认/不自动建单（`FORMAL_WINDOW_CLOSED`）。

### 6.2 有效窗口与停止

- lane 绑定实验时，A3 只在 `window_start_date ≤ T ≤ effectiveWindowEnd` 内为它创建（自动）新决策；`effectiveWindowEnd = min(window_end_date, stopAfterDate`（`spec_json.stoppingRules`）），无 `stopAfterDate` 则 `window_end_date`。窗口外 → `DECISION_CREATE` SKIPPED `EXPERIMENT_WINDOW_CLOSED`（不产生样本，避免 outOfFrame 新样本）。
- 实验登记日之后才可：`DATE(registered_at) ≤ T`（3-08 `ExperimentGuard` 也会在 create 校验；A3 先判避免误报）。
- `stopping` 检查见 §5/§7.3：任一 `quant_evaluation_report.stopping_json.fired=true` 或 `quant_daily_experiment_stop` 行 → 永久停止该实验新增样本/自动确认/自动建单（含 ORDER_CREATE 既有订单路径）。

### 6.3 时间边界的已知交叉（A2 的 `today` 约束）

A2 现有 `QuantDecisionService.create` 对非回溯 RULE 决策要求 `run.tradeDate == LocalDate.now(clock)`。因此：
- **决策创建（DECISION_CREATE）** 必须在 `T` 当天完成（NORMAL）。若 `T≠today`（例如跨过午夜才首次跑/重试 `DECISION_CREATE`）→ A3 阶段 FAILED `NON_BACKFILL_DATE_CHANGED`；要补做只能用 `runMode=BACKFILL`（`backfill=true`，非正式）。
- **确认（confirm）与建单** 没有 same-day 要求，可以在 `T+1 00:00–09:30` 之间完成（`now ≤ formal_deadline_at`）。A3 在 `WAITING_CONFIRMATION` 期间允许在 `deadline` 前由人工确认后 `start/tick` 续跑 `ORDER_CREATE`；这符合 3-09 F-04/F-07（`≤09:30`）。
- 因此有效正式窗口：
  - 创建决策：`T` 当日（A2 约束）；
  - 确认 + 建单：`≤ nextTradingDay(T) 09:30:00`（A3 闸门；3-09 F-04/F-07）。
  该交叉写进日跑 detail 与 `knownLimitations`；若后续要放宽 A2 的 `today` 规则，须另开设计（A3 不改 A2）。
- 若某次 `GUARD` 已成功但后续阶段跨日失败：`retry` 可能因 `NON_BACKFILL_DATE_CHANGED` 再失败；此时用 BACKFILL 补录（非正式）或改日重跑。设计不自动切换模式。

- **跨日确认的报告口径（v1.1）：** 见 §6.5——保留 T+1 09:30 前确认；T 日 `asOf=T` 报告不纳入（pendingDue，不入分母），下一交易日 `asOf=T+1` 报告才纳入（不强制 `confirmed_at≤T 23:59:59.999`）。

### 6.4 BACKFILL（非正式）与 `EXPLORATORY` 不混入正式

- BACKFILL 的 `quant_daily_run.run_mode=BACKFILL`、`quant_pipeline_run.run_mode=BACKFILL`、`quant_daily_pipeline_def` 账本隔离（`P3_A3_BACKFILL:<dailyRunId>`）；`DECISION_CREATE` 用 `backfill=true + backfillReason` → `decision.backfill=1`、`snapshot.captureStage=BACKFILL`；A3 不执行 `AUTO_CONFIRM/ORDER_CREATE/EXECUTE`。
- 3-09 评估（`EVALUATION`）会独立把 `backfill=1` 判为 F-01 不通过、计入 `nonFormalCount`（仍会进入 `sampleCount` 并显式披露，不是删除）；A3 仅在 action detail 记录。3-09 报告的 `EXPLORATORY`/`WINDOW_OPEN` 是合法结果，**不能**改称正式或过滤掉不含 formal 的结果。
- `tick` 只会创建 `today` 的 NORMAL run，不自动为历史日创建 BACKFILL。

### 6.5 跨日确认与 asOf 报告（v1.1；保留 T+1 09:30 前确认）

**决定：** 保留 3-01/A3「确认 + 建单 ≤ executionOpen(decision_date) = nextTradingDay(decision_date) 09:30」（3-09 F-04/F-07），**不**强制 `confirmed_at ≤ T 23:59:59.999`。D=decision_date=T，E=nextTradingDay(T)=execution_date。

- **T 日 asOf=T 报告：** T 日 run 的 EVALUATION 以 `asOfDate=T` 调 3-09；该决策 `nextTradingDay(T)=E > T` → 3-09 记 `pendingDueCount`，**不入 sampleCount/分母**（若 due 但 `confirmed_at > asOfEnd` 则 `notConfirmedCount`，同样不入分母）。T 报告不会因 T+1 08:00 的确认而包含它；WAITING 续跑**不新建 EVALUATION attempt**（初始 asOf=T 的 action/report 保留，仍 pendingDue/不入样）。
- **E 日 asOf=E 报告才可能纳入：** E 日 run 的 EVALUATION 以 `asOfDate=E` 调 3-09；此时 due（`E ≤ asOfDate`）且 `confirmed_at ≤ asOfEnd`（E 23:59:59.999）→ 进 `sampleCount`；若 F-01–F-08 全过（F-04/F-07 仍以 `executionOpen(T)=E 09:30` 为准）→ 进 `formalSampleCount`；`frozen_at` 也须 ≤ asOfEnd。
- **A3 保证下一交易日重算：** 每个 NORMAL daily run 的 EVALUATION 都枚举全部符合时点（`REGISTERED`、`DATE(registered_at) ≤ tradeDate`、`window_start_date ≤ tradeDate`）的实验并以 `asOfDate=tradeDate` 调用 3-09；**不因前日报告存在/已 reused 而跳过**；不同 asOf 的报告独立新增（旧报告不变）。E 日 run 做 EVALUATION（然后 ANCHOR/CHAIN_VERIFY）；若 E 日 run 失败/未跑，下一成功 trading day 的 EVALUATION 以 `asOf=该日` 仍会包含该决策，或 `retry` E 日 run。
- **T 日 WAITING 的续跑：** T+1 00:00–09:30 人工 confirm 后由 `POST /daily-runs`(T) 或 `tick` 续跑：**只对 `ORDER_CREATE` 新建 attempt**（完整 gate：`asOfDate=E`、`asOfEnd=E 23:59:59.999`；`now ≤ deadline`）→ `finalizeDailyStatus`（无 DRAFT → SUCCESS）。已 SUCCESS 的 `EVALUATION`/`ANCHOR`/`CHAIN_VERIFY` **不新建 attempt**（复用原 attempt/action；EVALUATION 不重调 3-09，T 日 asOf=T 报告仍 pendingDue/不入样）。正式计入只能由 E 日（或更晚）EVALUATION 的 asOf=E 报告体现；§6.1 的 `A3FormalGate` 以 `execution_date` 作 asOfDate 即此义；如需刷新 T run 的全链 manifest，用 `POST .../verify`（只读、追加 replay、不建 stage attempt）。
- **配套 tick：** 只在 `readinessPrecheck` 通过时建今日 run（早盘不建 FAILED run）；扫描所有未终态 run（含前一日 WAITING），T+1 08:00 确认后自动续跑（§3.6）。
- 3-09 文档未改（仅按 3-09 v1.1 契约对齐）；若 3-09 后续版本改 due/asOf 定义，以新版本为准并更新本节。

---

## 七、与 B0/B3、评估、链存证的衔接

### 7.1 `prereq`（宿主包装，既有脚本）

`scripts/daily-run-ops.sh prereq --trade-date T [--collect] [--as-of ISO]`（仅宿主机）按顺序：
1. 可选 `bash scripts/market-collect-daily.sh`（默认不自动收集；参数 `--collect` 才跑；失败即停）；
2. `bash scripts/bigdata-ops.sh daily-close --trade-date T`（B0 `P3_B0_DAILY_CLOSE/STREAM_DAILY_CLOSE`）；
3. `bash scripts/b3-ops.sh daily --trade-date T`（B3 三阶段）。
- 沿用这些命令退出码（0/1/2/3）；非 0 即返回失败，不调用 A3。`--as-of` 仅透传 B3 `market-quality`；B0 用默认/显式（按既有 `bigdata-ops` 支持）。
- `prereq` 不改 B0/B3 的表、不写其账本；只运行既有作业。A3 `GUARD` 仍会再读账本验证（不信任包装成功）。
- 与旧 `paper-trade-daily.sh` 的同时运行需运维避免（§1.3）。

### 7.2 `GUARD` 前置读法（只读）

- B0：`quant_pipeline_run` `pipeline_definition_id='P3_B0_DAILY_CLOSE' AND trade_date=T AND stage='STREAM_DAILY_CLOSE'`，取 `current_attempt_id` → attempt 状态必须 `SUCCESS`；否 `PREREQ_B0_NOT_READY`。
- B3：`P3_B3_DAILY_LITE` 三 stage 同上：`AUDIT_FULL`、`RECONCILE_STREAM_BATCH` 最新 attempt = `SUCCESS`；`MARKET_QUALITY_SNAPSHOT` = `SUCCESS` 或 (`SKIPPED` 且 `error_code='WATCH_SCOPE_EMPTY'`)（当前 dev 无关注域时 B3 会跳过该 stage，不算前置失败）；其他（RUNNING/FAILED/缺失/其他 SKIP）→ `PREREQ_B3_NOT_READY` 并记录哪个 stage。
- 参数 `dataReadiness.requireB0DailyClose` / `requireB3Daily`（默认 true）；BACKFILL 不读 B0/B3（只查行情行数）。
- B3 `AUDIT_FULL` 是「执行时当前态全量复核」，不是 T 日时点历史；A3 只把它当运营前置/证据引用，不在 `CHAIN_VERIFY` 中冒充历史 as-of。
- 额外：`market_daily_bar` 中 `trade_date=T` 的行数 ≥ `dataReadiness.minBarRows`（默认 1），否则 `MARKET_BAR_NOT_READY`；`market_calendar` 的覆盖感知同 B3（T 在已覆盖范围内但无开市行 / is_open=0 → `NON_TRADING_DAY`；T 大于日历最大日期 → `CALENDAR_NOT_COVERED`；T > today → `TRADE_DATE_IN_FUTURE`；无下一交易日 → `NEXT_TRADING_DAY_MISSING`）。
- 这里**不承诺**全市场行情完整性（D19）；如需更严格质量门槛，后续以 B3/R1 quality gate 另立。

### 7.3 3-09 EVALUATION 调用（与 3-09 §8.1 / 详设 §9.2 对齐）

- 入口：`POST /quant/research/evaluations`（gateway 9000 → quant 9045）body `{experimentId, asOfDate, requestId?}`；headers `X-User-Roles: QUANT_MANAGE`、`X-User-Name: system:a3-daily`（非空）；同进程可直接 `EvaluationReportService.generate(experimentId, asOfDate, operator, requestId)`（**A3 不改 3-09 的服务签名**）。
- 选择：全部 `quant_experiment` `status=REGISTERED` 且 `DATE(registered_at) ≤ T` 且 `window_start_date ≤ T` 的实验（含已 stopped、窗口已关、无决策的实验；3-09 允许并返回 `EXPLORATORY`）；`asOfDate = T`（交易日，由 GUARD 保证）。不按 lane 过滤（实验可跨多个 lane/人工样本）。
- `requestId` = `a3-<tradeDate>-<sha256(dailyRunId + '|' + attemptId + '|' + experimentId) 前 16 位 hex>`（≤64）；每次 attempt 不同，避免 3-09 `requestId` 锁死旧报告；同 asOf 同数据 → `reportHash` 相同 → `reused=true`（不新增报告）。
- 记录：`reportId、reportHash、conclusionLevel、sampleStatus、verdict、verdictReason、stopping.fired、counts.sampleCount/formalSampleCount/reviewedCount、reused` 进 action detail + attempt metrics；**不**把 `EXPLORATORY` 当失败、**不**把 `verdict` 改写为「通过/有效」。
- 停止：任一报告 `stopping.fired=true` → `INSERT IGNORE quant_daily_experiment_stop(experiment_id, stopped_at, report_id, report_hash, triggered_json)`，同时保证下一实际日跑 `DECISION_CREATE/AUTO_CONFIRM/ORDER_CREATE` 跳过该实验（ORDER_CREATE 不收养既有订单）。`DECISION_CREATE` 的停止检查同时直接查 `quant_evaluation_report` 中 `fired=true`（防历史手工报告未经过 A3）。
- 错误：`CONCURRENT_EVALUATE_RETRY`（可重试）→ action/stage FAILED 由 `retry` 重跑；其它 1000（`AS_OF_NOT_TRADING_DAY`、`AS_OF_FUTURE`、`AS_OF_BEFORE_REGISTRATION`、`AS_OF_BEFORE_WINDOW_START`、`EXPERIMENT_NOT_FOUND`、`EXPERIMENT_NOT_REGISTERED` 等）→ 先按选择条件过滤，仍出现则记 FAILED 原因（不静默）；`EXPLORATORY`/`WINDOW_OPEN` 正常 200。
- 不传 run/attempt/gate；3-09 不读 `quant_daily_*`；各算各的，3-09 是正式样本唯一裁定者。
- A3 的结果：可读 `GET /quant/research/evaluations?experimentId=…` 取报告；A3 只在 `quant_daily_action`/attempt metrics 与 `daily-runs/{id}` detail 引用 reportId/reportHash；FE-7 可跳 3-09 报告详情。

### 7.4 ANCHOR 与 CHAIN_VERIFY

- **ANCHOR**（NORMAL，在 EVALUATION 后）：先 `GET /chain/verify` 看 `unanchoredVouchers`/`unanchoredAuditLogs`；总量 >0 时调用 `POST /chain/anchor`（body `{includeAudit:true, limit:2000}`）至多 5 轮或直到 verify 显示无待锚定；然后 `POST /chain/reconcile` 记 `chainReconcile` 结果。无待锚定 → 记 `noop=true`（不调用 anchor 以免 1000）。`valid` 仍由 CHAIN_VERIFY 决定。记录 blockHeights（从 anchor 响应/`GET /chain/verify` 的 `blockCount`）、verified 摘要。
- **CHAIN_VERIFY**：对 `daily_run` 构建 manifest（schema 见详设 §7）并执行检查，写 `quant_chain_replay`；`valid=false` → 阶段 `FAILED CHAIN_VERIFY_INVALID`（错误信息含前几个 issue code）。`valid` 与 `complete` 分离：等待确认/EXPLORATORY 可以是 `valid=true`（记录 `pendingConfirmationCount`/结论等级），不因它们判 invalid。
- 检查项（详见 §8.2）：daily stages completeness（GUARD..ANCHOR；不含自身）、决策/委托/成交/凭证/链链接、A3 闸门口径（至少所有 A3 建单的决策在 action 时刻 `now ≤ deadline` 且 F-01–F-04 通过；统计 formal/non-formal）、`/trade/reconcile` 三个 diff=0（lane 账户）、`/chain/verify valid=true` 且当日凭证 `proofValid & currentMatches`、EVALUATION 报告存在（若动作有）、B3 reconcile 摘要记录（不阻断）；任何不一致 → `issues[]` 带 code + 引用 id。
- **全链回放只读**：`CHAIN_VERIFY`/`verify` 不重新撮合、不新建决策/订单/凭证、不改 `quant_pipeline_run` 以外的旧数据；仅写 `quant_chain_replay` + `audit_log` + 当前 stage attempt。
- **lineage**：`GET .../lineage` 实时按显式 id 拼节点/边：`EVALUATION_REPORT→EXPERIMENT→DECISION→ORDER→FILL→VOUCHER/journal_entry→CHAIN_BLOCK`，并让 `DAILY_RUN→STAGE→ATTEMPT→ACTION→(DECISION/REPORT)` 串起来；只读，不分页时截断标明。

---

## 八、全链回放、lineage 与校验

### 8.1 术语

- **全链回放（replay manifest，v1）**：给定 daily_run 或 trade_date，从原始表 **只读重建**该日的证据链，产出规范化 `manifest_json` + `manifest_hash` + `valid` + `issues[]`，存入不可变 `quant_chain_replay`。不是重新执行交易/规则，不是历史重新撮合；副作用只有写 replay 行和审计。
- **lineage**：从 manifest/原始 key 现算的节点+边视图（`GET .../lineage`），不另存关系表（不写 `data_lineage` 以免混淆数据血缘与执行证据链；执行链一律用显式 id）。
- **幂等**：同 `daily_run_id` + 同 `manifest_hash` → 复用既有 replay（`reused=true`）；新数据/新状态生成新 hash → 新 replay 行（旧行不改）。

### 8.2 manifest 检查（固定 code，valid = 全部 ok）

| check | 判定 |
|---|---|
| `STAGES_COMPLETE` | NORMAL 需 `GUARD..ANCHOR` 各 stage 有 latest attempt 且状态 `SUCCESS`（`GUARD` 为 `SKIPPED` 则视为不完整）；等待确认不算失败；缺 stage → issue。BACKFILL 只查其子序。 |
| `DECISION_LINKS` | 本日跑 action 指到的决策存在；决策的 items 存在；订单 `decision_id` 与 action/决策一致；无孤儿 order（`decision_id` 指向不存在决策）在本次范围。 |
| `ORDER_FILL_VOUCHER` | 每个 A3 建单的 order 的 fill 均存在对应 `trade_fill`；每条 fill 有 `trade_voucher_link` → `journal_entry` 存在；金额/方向/数量基本一致（数量不超、金额非负）；无链接或缺失 → issue（`ORDER_WITHOUT_FILL` 为合法订单结果，不算 issue：只查已存在成交的凭证）。 |
| `A3_FORMAL_GATE` | 对本日跑所有 A3 由 action 建的订单，验证决策在 `ORDER_CREATE` 的 action detail 记 `formalGate=true` 且 `now ≤ deadline`；对统计确认/建单是否曾有闸门失败被跳过不做“必须全正式”。统计 `formalEligibleCount/nonFormalCount`。 |
| `TRADE_RECONCILE` | 对 lane 去重账户调用 `GET /trade/reconcile?accountId=`，`diffCash/diffCost/diffPnl` 均为 0（金额文本规范比较）；非零 → issue（带账户与三值）。 |
| `CHAIN_VERIFY` | `GET /chain/verify` `valid=true`、`chainValid=true`、`mismatchedVouchers/Audit/Periods=0`；当日成交凭证每条 `GET /chain/records/VOUCHER/{entryId}` `proofValid=true` 且 `currentMatches=true`；任一失败 → issue。 |
| `EVALUATION_LINKS` | 本日跑 EVALUATION 成功的动作，每个 reportId 存在、`reportHash` 与 action 一致；3-09 返回的结论等级/status 与详情一致（可抽查/全量按 reportId 查询）；不要求 FORMAL。 |
| `STOP_CONSISTENCY` | 若 report `stopping.fired=true` 则对应 `quant_daily_experiment_stop` 行存在且有 reportId；不要求停止后的评估状态。 |
| `STAGE_RUNS_UNIQUE` | 本 daily_run 的 `(pipeline_definition_id, trade_date, stage)` 唯一（由 DB 约束），无同 def/T 意外混入；期望 stage 列表与实际 ledger 行一致。 |

- `issues[]` 结构化：`{code, stage?, decisionId?, orderId?, fillId?, entryId?, accountId?, message}`，最多 200 条，另记 `issueCountByCode`。
- `manifest_json` 含：`schemaVersion="a3-chain-replay-v1"`、`scope`（dailyRunId/tradeDate/executionDate/runMode）、`dailyRunStatus`、`stages[]`（stage/status/latestAttemptId/attempt）、`reports[]`、`decisions[]`（含 `decisionId/status/source/experimentId/backfill/formalGate/orderIds/fillIds/entryIds/replayProof summary`）、`counts`、`checks[]`、`b3Summary`（只读 reconcil overall 等）、`issues`；**不含** `generatedAt/verifiedBy` 等易变元数据（表中另列）。`manifest_hash = SHA-256(R2CanonicalJson.canonical(manifest_json))`。
- `valid` = 上述 check 全部 true（`issues` 为空）；backfill run 的 CHAIN_VERIFY 同样构造，但只查 applicable checks（如无订单/无链时跳过相关，不虚报成功）。

### 8.3 `quant_chain_replay` 与 API

- 字段（详设 §2.5）：`replay_id`、`daily_run_id`、`trade_date`、`manifest_json`、`manifest_hash`、`valid`、`issue_count`、`issues_json`、`created_by`、`created_at`；`UNIQUE(daily_run_id, manifest_hash)`。
- `GET /quant/automation/daily-runs/{dailyRunId}/replays`（列表：replayId/valid/issueCount/manifestHash/createdAt/createdBy）与 `GET /quant/automation/replays/{replayId}`（完整 manifest）——`QUANT_VIEW`。
- 每日 `CHAIN_VERIFY` 自动生成（结果进 attempt metrics 的 `replayId/manifestHash/valid`）；人工 `POST .../verify` 或 CLI `verify` 可另外触发，不改变阶段状态（不 require run not failed）。
- `manifest_json` 可含大量 ids；限制单日量在正常范围；API 返回截断以 `truncated` 标记（不伪造）。

---

## 九、数据模型与迁移（概要；完整 DDL 见详设 §2）

`file/phase47_automated_daily_run.sql`（Lead 已定；3-09 为 `phase46_evaluation_report.sql`）只建 5 张新表，`CREATE TABLE IF NOT EXISTS`、`USE hakira_ledger`、无 ALTER/无 seed/无 DROP/无触发器；登记 `scripts/db-init.sh` 与 `docs/conventions/目录约定.md`（Lead）。全 `InnoDB utf8mb4_unicode_ci`、`datetime(3)`、JSON 字段按既有风格；不加外键（项目惯例）。

| 表 | 用途 | 关键字段/约束 |
|---|---|---|
| `quant_daily_pipeline_def` | 版本化日跑定义（lanes） | PK `pipeline_definition_id`（`P3_A3_…`）；`pipeline_name`、`version_no`、`status` ACTIVE/PAUSED、`definition_json`、`definition_hash`、`created_by/at`、`updated_by/at` |
| `quant_daily_run` | 每日逻辑日跑头 + 等待/过期/快照 | PK `daily_run_id`；`pipeline_definition_id`、`pipeline_def_version`、`ledger_pipeline_definition_id`（UNIQUE）、`trade_date`、`execution_date`、`run_mode`、`run_seq`、`status`、`current_stage`、`waiting_reason`、`data_cutoff`、`formal_deadline_at`、`definition_hash`、`definition_snapshot_json`、`auto_confirm_policy_json`、`triggered_by`、`trigger_source`、`backfill_reason`、`request_id`（UNIQUE）/`request_hash`、`started_at`/`finished_at`/`created_at`/`updated_at`；UNIQUE `(pipeline_definition_id, trade_date, run_mode, run_seq)` |
| `quant_daily_action` | 幂等动作/产物账本 | PK `action_id BIGINT AI`；`daily_run_id`、`stage`、`action_type`、`subject_key`、`status` RUNNING/SUCCESS/FAILED/SKIPPED、`adopted`、`target_type/target_id`、`attempt_id`、`error_code/error_msg`、`detail_json`、`created_at/updated_at`；UNIQUE `(daily_run_id, stage, action_type, subject_key)` |
| `quant_daily_experiment_stop` | stopping.fired 的 A3 闸（derived） | PK `experiment_id`；`stopped_at`、`report_id`、`report_hash`、`triggered_json`、`created_at`；首次写入不改（INSERT IGNORE） |
| `quant_chain_replay` | 全链回放 manifest（不可变） | PK `replay_id`；`daily_run_id`、`trade_date`、`manifest_json`、`manifest_hash`、`valid`、`issue_count`、`issues_json`、`created_by`、`created_at`；UNIQUE `(daily_run_id, manifest_hash)`；索引 `(trade_date, created_at)` |

- **复用 `quant_pipeline_run` / `_attempt`（不改表结构）**：见 §3.3 的 ID；A3 的 stage 仅写自己 ledger id 下的行；`metrics_json` 存每阶段固定摘要（attempt 的 `data_cutoff` = 该 attempt 开始时刻；`input_snapshot_ids` 记录该阶段关键输入 id 的 JSON 数组，如 ruleRunId/decisionIds/reportIds 摘要，避免巨大）；`output_snapshot_id` 仅在有单一主产物时填（如 CHAIN_VERIFY 的 replayId），否则 null；不以它替代 action。
- 迁移幂等：两遍执行无错、表/索引存在；旧表/旧数据基线行数不变；回滚只停 API/任务（不自动 DROP；清理需备份+确认）。
- 未新增列到 `quant_pipeline_run` / `quant_decision` / `trade_order` / `quant_experiment`；A3 状态与动作只在新表（避免触碰已验收阶段）。

---

## 十、API、CLI、运维与健康检查（概要；完整契约见详设 §5–§6、§9）

### 10.1 API（前缀 `/quant/automation`，经 gateway 9000 → quant 9045；日期 yyyy-MM-dd，时间 ISO-8601 +08:00，返回 `Result<T>`）

| 方法与路径 | 权限 | 用途（要点） |
|---|---|---|
| `GET /quant/automation/overview` | QUANT_VIEW | 参数 `tradeDate?`（缺省最近有 run 的日）、`pipelineDefinitionId?`；按定义给最新 run 摘要 → stages 最新 attempt → attention；无数据 200 空态。 |
| `GET /quant/automation/pipelines` · `GET .../pipelines/{id}` | QUANT_VIEW | 定义列表/详情（含 `definitionJson/definitionHash/versionNo/status`）；无定义 200 []/1000 NOT_FOUND。 |
| `POST /quant/automation/pipelines` | QUANT_MANAGE + X-User-Name | 创建定义（可选 id，自动生成 `P3_A3_<8hex>`）；校验 lane；写 audit；返回 detail。 |
| `PUT /quant/automation/pipelines/{id}` | 同上 | 整体更新 `pipelineName/definition/status`；`version_no+1`、新 hash（不改旧 run 快照）；audit。 |
| `GET /quant/automation/daily-runs` | QUANT_VIEW | 过滤 `tradeDate/pipelineDefinitionId/status/runMode/experimentId`；`limit` 默认 20 最大 100、`offset`、真实 `total`。 |
| `GET /quant/automation/daily-runs/{dailyRunId}` | QUANT_VIEW | 头 + snapshot + policy + stages（latest attempt + runId）+ `pendingDecisions` + `reports` + `latestReplay` + `counts` + `canRetry/canCancel/confirmationWindowClosed`。 |
| `POST /quant/automation/daily-runs` | QUANT_MANAGE + X-User-Name | body `{pipelineDefinitionId, tradeDate, runMode?="NORMAL", backfillReason?, requestId?}`；**ensure&advance**（幂等/重试/恢复/续跑规则 §4.2）；返回 detail。 |
| `POST /quant/automation/daily-runs/{id}/retry` | 同上 | 仅 `FAILED`（或崩溃 `RUNNING` 收口后续跑）→ 从失败阶段新 attempt；返回 detail。 |
| `POST /quant/automation/daily-runs/{id}/cancel` | 同上 | body `{reason}` 1..500；置 `CANCELLED`；不删业务事实。 |
| `POST /quant/automation/daily-runs/{id}/verify` | 同上 | 只读重建并写 `quant_chain_replay`（幂等）；返回 replay 摘要 + valid。 |
| `GET /quant/automation/daily-runs/{id}/replays` · `GET .../replays/{replayId}` | QUANT_VIEW | replay 列表/manifest 详情。 |
| `GET /quant/automation/daily-runs/{id}/lineage` | QUANT_VIEW | `{nodes[], edges[], truncated}`，只读；节点/边基于显式 id。 |
| `GET /quant/automation/attention` | QUANT_VIEW | FE-6 卡片（见 §11.2）：日跑失败/等待确认/过期/全链无效/实验停止等。 |
| `GET /quant/automation/experiments/{experimentId}/status` | QUANT_VIEW | FE-7：`stopped/stopReportId/stopTriggered/latestReports[]/latestRunRefs[]`。 |
| `POST /quant/automation/tick` | QUANT_MANAGE + X-User-Name | 调度 tick（§3.6）；默认全 ACTIVE 定义（可 `pipelineDefinitionId`? 过滤）；返回结果数组。 |

- 写接口要求非空 `X-User-Name`（`MISSING_OPERATOR`），权限不足用既有 `QuantPermission` 文案；所有写业务错误 `resultCode=1,errorCode=1000`，`errorInfo` 以稳定 reason code 开头（如 `DAILY_RUN_LOCK_BUSY: …`）。
- 幂等请求：`requestId`（≤64）唯一 → 同 requestId 同 `request_hash` 返回既有 daily_run detail（不再推进）；异 hash → `REQUEST_ID_CONFLICT`。`daily-runs` 对同 `def+T+mode` 无 requestId 时返回既有 run（自然唯一）。
- 无独立 `resume` 端点：`POST /daily-runs` 的 ensure&advance 承担续跑；详情有 `canRetry/canCancel/confirmationWindowClosed` 供 FE。
- 复用既有只读：`GET /quant/bigdata/pipeline-runs?pipelineDefinitionId=…&tradeDate=…`、`/pipeline-runs/{runId}`、`/snapshots`、`/quality`、`/quant/bigdata/b3/overview`、`/quant/research/evaluations`。不改这些接口行为。

### 10.2 CLI（`scripts/daily-run-ops.sh` → `scripts/daily_run_ops.py`，宿主侧）

| 命令 | 作用 / 退出 |
|---|---|
| `prereq --trade-date T [--collect] [--as-of ISO] [--operator]` | 既有采集（可选）→ B0 `daily-close` → B3 `daily`；按子脚本退出码（0/1/2/3）；失败即停。 |
| `run --trade-date T --pipeline P [--mode NORMAL|BACKFILL --reason …] [--request-id …] [--operator …]` | `POST /daily-runs`；打印 status/stage/counts；`FAILED`→1，`DAILY_RUN_LOCK_BUSY`→3，参数错→2；WAITING_CONFIRMATION/SKIPPED/SUCCESS→0。 |
| `tick [--pipeline P] [--operator …]` | `POST /automation/tick`；展示 results；0（含 NOOP）/1（有 FAILED）/2/3。 |
| `retry --daily-run-id ID` | 同 run；仅 FAILED，其余显示原因并返回 1。 |
| `cancel --daily-run-id ID --reason …` | 同 run；缺 reason → 2。 |
| `verify --daily-run-id ID` | `POST /verify`；valid=false → 退出 1（仍打印 replayId）。 |
| `status [--trade-date T] [--pipeline P]` | `GET overview` 只读打印；退出 0/1（API 错）。 |

- CLI 通过 gateway `/login` 取 token（沿用 `docker-healthcheck.py` 做法，dev 默认 admin；可用环境变量覆盖）；写请求带 `X-User-Name: <--operator 或 $A3_OPERATOR 或 $USER`、`X-User-Roles` 由登录/JWT 决定；**不打印密码/token**。参数校验失败退出 2；输出人类可读 + 关键 ID。
- **推荐 cron（不自动安装）**：工作日 17:45 `prereq --collect? → tick`；盘后至次日 09:20 每 15–30 分钟 `tick`（只续跑等待确认/收口，不重做成功步骤）；周末/节假日 `tick` 只处理过期、不新建 run。`A3_AUTO_CONFIRM_MODE` 默认 `OFF`。
- **不新增** compose 服务/卷/定时器；不修改 `bigdata-ops/b3-ops/research-ops` 既有子命令。可能需要的唯一 compose 改动（实现阶段，Lead 批准）：quant 增加 `HAKIRA_A3_TRADE_BASE_URL=http://trade:9040`、`HAKIRA_A3_ENTRY_BASE_URL=http://entry:9020`、`A3_AUTO_CONFIRM_MODE=OFF`；不改 17 容器事实。

### 10.3 配置、部署、健康检查、回退

- 配置：`a3.auto-confirm.mode`（off 默认/experiment_only，大写规范化）；`a3.upstream.trade-base-url`、`entry-base-url`、connect/read timeout（建议 3s/30s）；`a3.lock.wait-ms=0`；`a3.tick.expire-enabled=true`。均 env 可覆盖；不支持运行时热切 auto-confirm（重启生效后新 run 快照记录；旧 run 按快照）。
- 部署：先跑迁移（Lead 授权）；再重建 quant（含新 automation 包）；`scripts/daily-run-ops.sh` 可执行；不改 17 容器个数（quant 仍在）。不改 Flink/Spark 镜像。
- **healthcheck 增量（`scripts/docker-healthcheck.py`，只读）**：① 迁移未建 A3 表 → WARN（不归因失败）；② 取最近有 A3 run 的交易日（或最新交易日），若该日最新 run `FAILED` → FAIL 并输出 `currentStage+errorCode`；③ 最新 `RUNNING` 超 30 分钟且对应 MySQL 锁不存在 → FAIL（提示 `tick/retry` 收口）；锁存在 → WARN 慢作业；④ `WAITING_CONFIRMATION` / `EXPIRED` → WARN（不算失败）；⑤ 最新 `CHAIN_VERIFY` 的 replay `valid=false` → FAIL；⑥ 最近交易日无 A3 run → WARN（默认未启用/不误报）；⑦ 不改变旧 B0–B3/R1/R2/17 容器断言，不新增容器/日志扫描对象；不写表、不解锁。
- **回退**：停用宿主 cron 的 A3 调用即停；`PUT` 把定义 `PAUSED`；已创建决策/委托/凭证不回滚、不删除；新表保留（清理需用户确认+备份后人工）；把 `A3_AUTO_CONFIRM_MODE=OFF` 立即停止新的自动确认；旧 paper-trade 脚本/旧 B3 分析不受影响。
- 失败告警（v1）：`audit_log`（`A3_DAILY_RUN_FAILED` 等）+ `attention` 卡片 + healthcheck FAIL + CLI 非 0；无短信/邮件/IM。后续可再评估接入 B1 告警中心。

---

## 十一、权限、审计与 FE-6 / FE-7 契约

### 11.1 权限与操作者

| 操作 | 权限 | 操作者 / 说明 |
|---|---|---|
| 读 overview/pipelines/daily-runs/replays/lineage/attention/experiment status | `QUANT_VIEW` | 只读；无权限沿用 `QuantPermission` 拒绝 |
| 定义创建/修改、start/retry/cancel/verify/tick | `QUANT_MANAGE` + 非空 `X-User-Name` | 记录 `triggered_by`；写 `audit_log`（与操作同事务或紧邻） |
| 自动步骤写 quant/trade/entry | 系统操作者：`system:a3-daily`；自动确认固定 `system:a3-auto-confirm` | trade 调用带 `X-User-Roles: TRADE_ORDER`（内部直连，不经外部用户请求头）；`triggered_by` 另记在 run/action/audit detail |
| 人工确认（A2）/人工建单/卖出 | A2/FE-5 既有权限 | A3 不替代；A3 仅在 auto-confirm 通过时调 `confirm` |

- 不新增权限码/RBAC；不改 gateway 路由（`/quant/**` 已覆盖）。`system:a3-*` 仅限服务内部生成，不接受外部请求以该名称调用（写接口仍以登录用户角色为准，不信任客户端自称 `system` 作为授权）。
- `quant_daily_run.triggered_by` 记录调用者（CLI `--operator` / 请求 `X-User-Name`）；自动 `tick` 推荐 `system:a3-tick` 或 a3-scheduler；外部人工触发的 operator 值用于审计而非授权。
- `audit_log` operations：`A3_PIPELINE_CREATED/UPDATED`、`A3_DAILY_RUN_STARTED`、`A3_DAILY_RUN_STAGE_SUCCEEDED/FAILED`（只对关键阶段/终态避免过吵）、`A3_DAILY_RUN_RETRIED`、`A3_DAILY_RUN_CANCELLED`、`A3_DAILY_RUN_COMPLETED`、`A3_DAILY_RUN_FAILED`、`A3_DAILY_RUN_EXPIRED`、`A3_AUTO_CONFIRMED`、`A3_CHAIN_VERIFIED`。`entity_type='DAILY_RUN'`，`entity_id=dailyRunId`，`detail` ≤500 字含关键计数与 `triggered_by`。不写 `audit_log` 之外的旧审计语义。
- 不变式：所有外部写有 `X-User-Name`（缺 → `MISSING_OPERATOR`）；自动步骤审计可追溯到 `dailyRunId`；审计 detail 不存密码/Token；旧 / 现有表/行不改（新表 + 账本例外）。

### 11.2 FE-6（实时风险与运营中心 / 今日决策台）只读契约

- 路由沿用既有 `/trade/operations` 或 `/realtime/*` 运营视图（Kimi 按 FE-6 现有信息架构实现；本轮不改 `frontend/`）。
- `GET /quant/automation/overview?tradeDate=T` 供运营页顶部「日跑状态条」——`status` 标签（SUCCESS / WAITING_CONFIRMATION / FAILED / EXPIRED / SKIPPED / CANCELLED）、`currentStage`、`triggeredBy`、`formalDeadlineAt`、`pendingConfirmationCount`；当 `status=FAILED` 显示 `errorCode` + `failedStage` +「重试」按钮（仅 `QUANT_MANAGE` 可见，调用 `retry` 需确认对话）；`WAITING_CONFIRMATION` 显示「待人工确认 N 个决策」并跳 FE-5 决策确认页；`EXPIRED` 不可再自动建单提示。
- 阶段时间线：`stages[]`（`stage, status, attempt, attemptId, startedAt, finishedAt, errorCode, errorSummary`）；可展开 `metrics` 计数（filled/reviewed/decisions/orders/reports…）；attempt 历史链接用既有 `/quant/bigdata/pipeline-runs/{runId}`。
- 全链回放：`latestReplay` →「全链验证通过/失败」+ `issueCount` + `valid` + `manifestHash` + `replayId`；链接 `lineage`；`invalid` 显示前几个 issue code/text（不显示全量日志）。
- `GET /quant/automation/attention?tradeDate=T` 卡片（FE-6 今日决策台 & 运营）：`{cards:[{type, severity, title, summary, refs:{dailyRunId,decisionId?,reportId?,replayId?}, actions?:[{kind:"OPEN_DAILY_RUN"|"OPEN_DECISIONS"|"OPEN_REPORT"|"RETRY"…}]}]}`。首版 type：`DAILY_RUN_FAILED`（HIGH，`currentStage+errorCode`）、`DAILY_RUN_WAITING_CONFIRMATION`（MEDIUM，`pendingCount`）、`DAILY_RUN_EXPIRED`（LOW/MEDIUM）、`CHAIN_VERIFY_INVALID`（HIGH，`issueCount`）、`EXPERIMENT_STOPPED`（HIGH，`experimentId+reportId`）。无卡片时返回空数组（FE 显示「今天无需行动」）。
- 约束：页面不得隐式执行整链写/确认/建单；重试/触发是独立权限的显式动作；`EXPLORATORY` 不得显示成「验证通过/策略有效」；BACKFILL 显示「回溯/非正式」徽标；`errorInfo` 展示稳定错误码前缀。
- 可做只读 E2E（不调用写）；前端 typegen 需等 API-DOCUMENT 由 Lead 收口后运行 `npm run typegen`（本阶段不手改生成物）。

### 11.3 FE-7（研究与实验工作台）只读契约

- 实验详情页消耗：`GET /quant/automation/experiments/{experimentId}/status` → `{experimentId, stopped, stopsAt?, stopReportId?, stopTriggered[], latestReport:{reportId, asOfDate, conclusionLevel, sampleStatus, verdict, stoppingFired}|null, latestRunRefs:[{dailyRunId, tradeDate, outcome}] }`；以及既有 `GET /quant/research/evaluations?experimentId=` 跳 3-09 报告。
- 显示约束：`EXPLORATORY` 为主视觉且写明「样本不足/窗口未关闭，仅探索性描述，不是策略有效」；`stopping.fired=true` 显示「实验已停止新增样本/自动确认」；`latestReport` 为 null 时显示「尚未生成评估」而非 0 结论；BACKFILL/非正式样本数量从 3-09 报告 `counts.nonFormalCount` 读，不在前端自算。
- 本轮 FE 不实现页面；以上为字段契约（详细 TS 接口见详设 §8）。

---

## 十二、验收标准（AC-01～AC-24；详细命令/断言见详设 §10）

| ID | 场景 | 期望（详细断言见详设 §10） |
|---|---|---|
| AC-01 | 日跑定义/版本快照 | `POST/PUT pipelines` 校验：`P3_A3_` 前缀；lane 必填/唯一/规则/账户/组合存在；`definition_hash` 稳定；更新后 `version_no+1`；既有 run 的 `definition_snapshot_json` 不变。 |
| AC-02 | NORMAL 主链（夹具） | T 交易日、行情/B0/B3 就绪；`POST /daily-runs` → 11 stages 顺序落账，全部 SUCCESS（默认 OFF 时 `WAITING_CONFIRMATION` 若有 DRAFT）；`execution_date/formal_deadline_at/data_cutoff` 写入；每 stage attempt=1；无重复 attempt。 |
| AC-03 | 自动确认默认关闭 | `A3_AUTO_CONFIRM_MODE=OFF` 时，即使实验 `autoConfirmAllowed=true` 也不自动确认；决策留 DRAFT；`AUTO_CONFIRM` 无系统确认；`pendingConfirmationCount>0`。 |
| AC-04 | 仅预登记实验可自动确认 | `mode=EXPERIMENT_ONLY` + `autoConfirmAllowed=true` + 规则对齐 + 窗口/未停止 + 闸门通过 → 决策 `CONFIRMED`、`confirmed_by=system:a3-auto-confirm`、`confirmed_at≤deadline`、`audit A3_AUTO_CONFIRMED`；缺实验/`autoConfirmAllowed=false`/规则不匹配/窗口外/`stopping.fired`/模式 OFF 的对照全部留 DRAFT 且 action 记原因。 |
| AC-05 | 前瞻边界（3-09 v1.1 对齐） | `A3FormalGate` 对 F-01–F-08 每条有单测（含 null：`data_cutoff`/`confirmed_at`/`frozen_at`/`signal_date`；`frozen_at>asOfEnd` → `SNAPSHOT_FROZEN_AFTER_ASOF`；`signal_date=null` → `ORDER_SIGNAL_DATE_MISSING` 且跳过后续不 NPE；`09:30:00` 通过 / `09:30:01` 不通过；asOfDate=execution_date、asOfEnd=23:59:59.999）；`now ≤ deadline` 才 auto-confirm/建单；晚于 deadline（+1s）→ `FORMAL_WINDOW_CLOSED`；详设 §10.6 契约矩阵逐条对拍 3-09 v1.1（3-09 文档未改）。 |
| AC-06 | 人工确认 → 续跑建单 | 默认 OFF 下 DRAFT → 人工 A2 confirm（≤deadline 前）→ `POST /daily-runs`（ensure&advance）→ **先判 actionable；只对 `ORDER_CREATE` 新建 attempt（attempt 2），EVALUATION/ANCHOR/CHAIN_VERIFY 保持初始 SUCCESS 的 attempt（不新建 attempt、不重调 3-09）**→ finalize；订单带 `decision_id`、`signal_date=T`、`trade_date=nextTradingDay(T)`、`NEXT_OPEN`、`MARKET`、`DAY`、`portfolioId`；`pending=0 但 actionable` 也必须续跑；EVALUATION(asOf=T) 报告仍 pendingDue 不入样；T+1 E 日 EVALUATION(asOf=E) 才纳入；状态最终 SUCCESS。 |
| AC-07 | 幂等重触发 | 同 `def+T` 再次 `POST /daily-runs`（无新增确认）→ 不新建逻辑 run / attempt / rule run / 决策 / 订单；返回同 dailyRunId；无 `QRUN` 增加；同 `requestId` 重放返回同 detail；异 payload 同 `requestId` → `REQUEST_ID_CONFLICT`。 |
| AC-08 | 失败重试只重试失败步骤 | 注入 `ORDER_CREATE` / `EVALUATION` 基础设施失败（上游 5xx）→ daily FAILED，`currentStage` 指向失败处，之前 SUCCESS stage 保留；修上游后 `retry` → 仅该 stage 与后序新建 attempt；已有 ruleRun/decision（及 order）复用不新增；最终 SUCCESS。 |
| AC-09 | 孤儿恢复 | 手工/测试留一个 `RUNNING` attempt（模拟崩溃，无锁）→ 下一次 `start/tick` 拿锁后旧 attempt `FAILED ORPHANED_ATTEMPT` + `finished_at`，再新 attempt 续跑；无重复结果；旧 attempt 的 metrics 不被覆写。 |
| AC-10 | 并发锁 | 两个并发 `start`/`retry`：一个拿锁执行、另一个 `DAILY_RUN_LOCK_BUSY`（CLI 3），后者不建 attempt 不改行；不同 `(def,T)` 不互相阻塞；锁连接持续持有，finally 释放。 |
| AC-11 | 日历/非交易日/未来日 | 覆盖内缺开市行 / is_open=0 → `SKIPPED NON_TRADING_DAY`（daily SKIPPED，无下游 attempt）；T>today → `FAILED TRADE_DATE_IN_FUTURE`；T 超日历覆盖 → `FAILED CALENDAR_NOT_COVERED`；无下一交易日 → `NEXT_TRADING_DAY_MISSING`；无 enabled lane → `NO_ACTIVE_LANES`。 |
| AC-12 | 数据就绪/B0/B3 前置 | T 行不足 → `GUARD FAILED MARKET_BAR_NOT_READY`；B0 或 B3 缺/非 SUCCESS → `PREREQ_B0_NOT_READY` / `PREREQ_B3_NOT_READY`（`WATCH_SCOPE_EMPTY` 的 B3 市场快照可接受）；不执行 EXECUTE/REVIEW/…；修/跑后 `retry` 成功。 |
| AC-13 | EXECUTE 幂等 | `EXECUTE_ORDERS` 调 `POST /trade/orders/execute?tradeDate=T` 成功并记录 4 计数；同 T 再 execute 不新增 `trade_fill`/凭证（既有同日幂等）；重试该阶段安全；trade 失败时 stage FAILED、可重试。 |
| AC-14 | REVIEW 与订单业务拒绝 | READY 的 CONFIRMED 决策被 review 一次（`review_date=T`）；NOT_READY 计数不失败；重复调用 `ALREADY_REVIEWED` 无重复；订单创建被风控拒绝 → action `SKIPPED ORDER_CREATE_REJECTED`（非 stage FAILED），不重试该 action；后续仍可 EVALUATION。 |
| AC-15 | EVALUATION 与 EXPLORATORY | 对符合时点的全部 REGISTERED 实验调 3-09 `generate`（`asOf=T`）；action 记 `reportId/reportHash/conclusionLevel/sampleStatus/verdict/...`；`EXPLORATORY`/`WINDOW_OPEN` 200 记 SUCCESS；重试同数据 `reused=true`/同 reportId；新数据 → 新 reportId（旧报告不变）；不把 EXPLORATORY 写成 FORMAL；**跨日**：T+1 00:00–09:30 确认的决策在 asOf=T 报告为 pendingDue、不入分母，E 日 EVALUATION asOf=E 重算才 sampleCount/formalSampleCount 纳入；不因 T 报告存在而跳过 E 日 EVALUATION。 |
| AC-16 | 停止规则执行 | 注入/构造 `stopping.fired=true` 的 3-09 报告 → `quant_daily_experiment_stop` 写入（PK 不重复）；后续 `DECISION_CREATE` 为该实验 lane → `SKIPPED EXPERIMENT_STOPPED`；`AUTO_CONFIRM` 不再确认；**`ORDER_CREATE` 对绑定实验的 CONFIRMED 决策（含既有订单）→ `SKIPPED EXPERIMENT_STOPPED`，不探测/不收养/不建单**；已存在订单/样本不变；不自动平仓。 |
| AC-17 | 全链回放/lineage/幂等 | `CHAIN_VERIFY`/`verify` 产 `quant_chain_replay`；manifest 可重现（同状态同 hash、`reused`），`valid=true`；`lineage` 有 `EVALUATION_REPORT→…→CHAIN` 节点边；注入（如删除/改动 voucher link 的隔离夹具）→ `valid=false` 且 `issues` 命中对应 code；`verify` 不改业务行。 |
| AC-18 | 三项对账与链校验 | lane 账户 `/trade/reconcile` 的 `diffCash/diffCost/diffPnl` 全为 0；非 0 时 replay `valid=false` 且 issue 含账户/三值；`/chain/verify` `valid=true`，当日凭证 `proofValid/currentMatches` 全真；任一失败 → `CHAIN_VERIFY FAILED`（errorCode 入账）。 |
| AC-19 | BACKFILL 不混入正式 | 历史 T 显式 `runMode=BACKFILL` + reason：仅 `GUARD/METRIC/RULE_RUN/DECISION_CREATE/EVALUATION/CHAIN_VERIFY` 有 attempt；决策 `backfill=1`/`captureStage=BACKFILL`；无新委托/成交/确认/锚定；3-09 重算将该决策计 `nonFormalCount`（F-01 不通过），报告 `EXPLORATORY` 合法；`run_seq` 递增/账本 id 隔离，可多次。 |
| AC-20 | 权限/审计/系统操作者 | 无 `QUANT_VIEW` → 1000；无 `QUANT_MANAGE` 写拒绝；缺 `X-User-Name` → `MISSING_OPERATOR`；`triggered_by`/audit 可溯；A3 自动写的 `created_by/confirmed_by` 为 `system:a3-*`；直接 SQL 写 trade/entry 表为 0（通过 SQL/静态断言/代码审阅）。 |
| AC-21 | `tick` 与过期 | 非开市日 `tick` 不新建 run；无 run 且 readinessPrecheck 通过 → 创建并 advance；未就绪（早盘）→ `NOOP NOT_READY`、不建 run/attempt；`WAITING`（含跨日）**先判 actionable，有新确认 → 只对 ORDER_CREATE 新 attempt 续跑**；已 SUCCESS 的后续 stage 无新 attempt；无新确认/仍 DRAFT → no-op（无 DRAFT 且无 actionable → SUCCESS）；已过 `deadline` → `EXPIRED` + audit；`FAILED` 不自动 retry；孤儿恢复；`results[]` 正确（含 NOT_READY reason）。 |
| AC-22 | 订单幂等/收养/崩溃窗 | 预置一份合规的同 `decision_id+code` BUY 单 → A3 不重复创建（`adopted=1`，引用既有 orderId）；**不合规旧单（signal_date/execution_policy/order_type/tif/account）→ 不收养不新建、action FAILED `ORDER_EXISTING_NON_COMPLIANT`**；订单创建成功但 action 仍 RUNNING（模拟响应丢失）→ 重试探测收养，不新增 order/fill；无 `plannedQty=0`/无效 item 建单；已 CLOSED/CANCELLED 决策不建单。 |
| AC-23 | 运维/健康检查/CLI | `daily-run-ops.sh` 子命令退出码 0/1/2/3 符合；`prereq` 按序失败即停；`status` 只读；`docker-healthcheck.py`：A3 FAILED/无锁 RUNNING/`CHAIN_VERIFY invalid`→FAIL，`WAITING/EXPIRED/无记录`→WARN，旧检查不回归、17 容器不变。 |
| AC-24 | 回归/文档/范围 | quant 新单测 + 既有套件全绿；`doc-lint.sh` 0 error（新增文件 INDEX 由 Lead 登记）；不新增容器/Kafka/Spark/Flink 作业；不改 `frontend/`、`quant_pipeline_run` 结构、旧 B0–B3/R1/R2 API；`api-document/typegen` 由 Lead 在实现后收口。 |

---

## 十三、实施拆分（W14–W16）、风险与未决

### 13.1 拆分

| 周 | 交付 | 退出条件 |
|---|---|---|
| W14 | 迁移 `phase47` 草案（5 表）+ DDL 幂等测试；`quant_daily_*` mapper/service/controller（定义、start、lock/attempt/孤儿、overview/detail）；`GUARD/EXECUTE_ORDERS/REVIEW/METRIC/RULE_RUN`；action 基础；单测（表/锁/状态机/幂等） | 两遍迁移 + 新建定义 + 用夹具跑通 `GUARD→RULE_RUN`；锁/孤儿/重试用例 |
| W15 | `DECISION_CREATE/AUTO_CONFIRM/ORDER_CREATE`（含闸门、收养）；3-09 `EVALUATION` 调用 + `experiment_stop`；`ANCHOR/CHAIN_VERIFY` + replay/lineage；CLI `daily-run-ops.sh`（prereq/run/tick/retry/cancel/verify/status）；healthcheck | 用隔离夹具跑完整 NORMAL 链（自动确认 OFF/ON 两路）、停止、过期、续跑、verify valid |
| W16 | 异常/并发/崩溃/边界 AC 矩阵、回放 issue 注入、FE 契约字段对齐、API-DOCUMENT/OpenAPI/typegen（Lead）、回归、评审修复、验收证据 | AC-01～AC-24 逐条有命令/结果；doc-lint 0 error；healthcheck 绿（或仅 WARN 无 FAIL）；未验如实登记 |

### 13.2 风险与缓解

| 风险 | 影响 | 缓解 / 说明 |
|---|---|---|
| 迁移编号/顺序 | 3-09=`phase46_evaluation_report.sql`，本阶段=`phase47_automated_daily_run.sql`（Lead 已定） | 先跑 phase46 再 phase47；先备份、两遍幂等验证；本阶段不改旧表；不预写 dev |
| A2 非回溯决策要求 `today`，跨午夜 NORMAL 可能失败 | 当日错过后无法正式补录 | 明确 §6.3 边界：必须在 T 当天建决策；否则 BACKFILL 非正式；不自动改模式；建议日跑在 T 晚上完成；后续放宽另立设计 |
| 自动确认被误开导致意外自动决策 | 违背「默认人工」 | 默认 `OFF` + 实验冻结 flag + 规则对齐 + 窗口/停止/闸门 + 系统操作者/audit + 无批量确认 API；配置变更重启生效并记 run 快照 |
| 旧 `paper-trade-daily.sh` 与 A3 同账户并行 | 重复建单/重复成交 | 文档禁止同账户/组合并行；A3 委托带 `decisionId`，旧脚本无；运维检查 cron；不修改旧脚本 |
| 业务拒绝与基础设施失败混淆 | 误判日跑失败/静默跳过 | 明确分类表（§4.2/§7）：业务 → action SKIPPED/计数；基础设施/未知 → stage FAILED；稳定 error code |
| 重复订单（跨服务无事务） | 重试多下同一决策单 | action 预约 + 探测 `decision_id+code+side` + A2 数量/占用约束；测试 AC-22 |
| legacy 规则/指标非严格时点（`members()` 取最新快照、定义不历史化、指标 upsert） | 正式样本的前瞻性被高估 | 在 manifest/attempt metrics 记 `knownLimitations:[LEGACY_RULE_MEMBERS_NOT_PIT, LEGACY_RULE_DEFINITION_NOT_HISTORIZED]`；不把它说成 PIT/策略有效；是否升级规则口径另立阶段 |
| `quant_rule_run`/`quant_decision` 内部失败留下的部分写入 | 与 action 不一致 | 用同事务包裹 quant 侧 action+effect；事务回滚则 action 不存在、可重试；Unexpected 异常 → stage FAILED |
| `quant_experiment.autoConfirmAllowed` 只存在 JSON、无索引 | 查询/性能慢 | 实验量小（典型个位数~百）；JSON 提取；必要时后续加列（本阶段不改旧表） |
| 评估每实验每天调、报告会增长 | 存储/耗时 | 3-09 reportHash 幂等 reused；仅 asOf 日期内新数据才新报告；不对每次 attempt 重复数据新增 |
| 复跑/验证时旧 `quant_metric_value` 被重算覆盖 | 不可真复现旧指标 | 既有 legacy 限制（D19）；记录 metrics digest；不在 A3 改口径；后续以 `quant_metric_version/dataset` 为 PIT 真源 |
| 全链验证依赖全库 reconcile/chain verify，其他历史问题导致 FAIL | 日跑被既有数据问题拖累 | 将 `TRADE_RECONCILE` 限定 lane 账户；`CHAIN_VERIFY` 仍在清单中；问题以 issues 呈现；修复前不宣称完成（按项目「ERROR 必须查根因」） |
| dev 无 B3/R2 数据或日历/行情未到位 | 日跑前置失败 | `GUARD` 稳定错误码/不伪造 SKIP；验收用隔离夹具/只读真实数据；不写入生产业务表 |
| 无新表/字段被 3-09 读取，双方口径漂移 | 正式资格不一致 | 双方文档互指；`A3FormalGate` 单元测试与 3-09 `F-01–F-08` 表逐条对齐；3-09 独立重算为准 |

### 13.3 未验 / 待确认（不阻塞评审，默认按本设计）

1. 迁移编号已定（Lead）：3-09=`phase46_evaluation_report.sql`，本阶段=`phase47_automated_daily_run.sql`；新表名/字段可否按 §9 落地。
2. 运行时全局自动确认开关是否保留（默认 `OFF`）——建议保留（`A3_AUTO_CONFIRM_MODE`）；若用户希望只有实验 flag，可去掉 env 但默认行为不变。
3. 是否把 `REVIEW` 范围从「lane 账户」扩大到「全部账户」——本设计取 lane 账户（保守）；扩展到全部可另加参数。
4. `tick` 是否允许自动重试指定可重试错误（本设计：不自动 retry；只孤儿自动续跑；显式 `retry`）。若希望全自动，可另加白名单与次数上限。
5. 旧 `paper-trade-daily.sh` 是否停用/迁移到 A3——不在本阶段；只写边界与运维约定。
6. 正式样本是否要求在 3-09 报告中额外披露 `LEGACY_RULE_MEMBERS_NOT_PIT`——属于 3-09 warnings/limitations 的后续；A3 先在 manifest/attempt metrics 记。
7. 是否要在 `AUTO_CONFIRM` 同时写 `confirmed_by` 以外的独立批准表——本设计用 action detail + audit + 实验冻结字段；无新表（除 experiment_stop）。
8. 3-09 `stopping.fired` 的「历史任一报告」执行是否也阻断 `MANUAL` 新决策——A3 只对自己创建的 RULE lane 决策阻断；MANUAL 仍归人（A3 不自动建 MANUAL）。
9. 性能：日跑单日 N 个 lane×实验/成交放大；未实测；W16 用 dev 规模测；超过阈值再谈异步/索引。
10. `dataReadiness.minBarRows` 默认 1 是否过于宽松；全市场质量门槛是否借用 3-07/B3 另定。
11. 现有 date 列精度 `datetime`（A2 `confirmed_at` / `trade_order.create_time` 秒级）与 `09:30` 边界比较：按 3-09 口径 `≤09:30:00` 等价；毫秒级截断风险写测试。

### 13.4 变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版：A3 总体设计；范围/边界/现状；架构；阶段序；状态机；幂等/重试/失败；自动确认闸门；前瞻边界 F-01–F-08；B3/3-09/chain 衔接；全链回放；5 表与拟迁移；API/CLI/健康检查；FE-6/7 契约；AC-01～AC-24；W14–W16 拆分与风险/未决 |
| v1.1 | 2026-12-27 | 按 Lead 独立 review（4 blocking + 非阻断）修订：迁移编号全部 `phase47_automated_daily_run.sql`（3-09=phase46）；`A3FormalGate` 对齐 3-09 v1.1（F-03 `frozen_at≤asOfEnd`/`SNAPSHOT_FROZEN_AFTER_ASOF`、F-02/F-04/F-06/F-08 空值稳定 reason、`signal_date` 空跳过后续、asOfDate=execution_date/asOfEnd）；保留 T+1 00:00–09:30 确认并明确 asOf=T 报告 `pendingDue`、T+1 日跑 EVALUATION(asOf=T+1) 才入样（新增跨日 test）；tick 修正（早盘 `readinessPrecheck` 不建 run、扫描跨日 WAITING）；`ORDER_CREATE` stopping 闸（含既有/收养路径）；probe 合规字段校验；3-09 v1.1 契约矩阵；AC/test 同步 |
| v1.2 | 2026-12-27 | 按 Lead focused review：修 WAITING 分支顺序（先 `hasActionableNewConfirmation` 再 `pending==0`；默认 OFF 全确认后不得直接 SUCCESS，须只对 ORDER_CREATE 新 attempt 续跑）；tick 同改；初始已 SUCCESS 的 EVALUATION/ANCHOR/CHAIN_VERIFY 不新建 attempt/action、不重调 3-09；补 `pending=0+actionable` 用例；AC-06/AC-21 同步 |
