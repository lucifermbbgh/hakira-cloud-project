# PHASE3-06 决策闭环 2.0：手工决策与强绑定（A2）— 设计文档

> **文档 ID：** DOC-PHASE3-06-DESIGN
> **版本：** v1.2 · 2026-12-27
> **阶段：** PHASE3-06 · 决策闭环 2.0：手工决策与强绑定（三期 A2）
> **状态：** ✅ 设计评审通过（v1.2；待实现/验收）
> **维护人：** hakira
> **模块：** hakira-ledger-quant（决策 / 决策说明书 / 复盘审核 / Decision 360）· hakira-ledger-trade（委托显式绑定）· `file/phase43_decision_closure.sql` · 前端 FE-5 契约（Kimi 实现）· FE-6 今日决策台卡片契约
> **上游：** [三期阶段步骤与排期 — 设计](THIRD-PHASE-STAGE-PLAN-DESIGN.md) · [第三期量化研究分析与大数据平台 — 总体设计](QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md) · [PHASE3-01 模拟执行口径统一 — 设计](PHASE3-01-SIM-EXECUTION-CONVENTION-DESIGN.md) · [PHASE3-03 实时账簿风控与交易复核 — 设计](PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-DESIGN.md) · [PHASE3-04 持仓/关注行情与公告事件中心 — 设计](PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-DESIGN.md) · [PHASE2-19 量化决策记录与 T+1 复盘 — 设计](../phase2/PHASE2-19-QUANT-DECISION-REVIEW-DESIGN.md)
> **关联：** [PHASE3-06 详细设计](../../detailed-design/phase3/PHASE3-06-DECISION-CLOSURE-2.0-DETAILED-DESIGN.md) · [FE-5 决策与执行闭环前端 — 总体设计](../../frontend/design/FE-5-QUANT-EXECUTION-LOOP-DESIGN.md) · [FE-6 实时风险与运营中心 — 总体设计](../../frontend/design/FE-6-REALTIME-RISK-OPERATIONS-DESIGN.md) · [API-DOCUMENT](../API-DOCUMENT.md) · [ARCHITECTURE](../ARCHITECTURE.md) · [ROADMAP](../../requirements/ROADMAP.md) · [INDEX](../../INDEX.md)
>
> **本轮约束：** 只新增本设计与详细设计两份文档；不改代码、不改 INDEX / ARCHITECTURE / ROADMAP / API-DOCUMENT、不改旧数据、不 commit。DDL、类名、路径均为实现建议，实际命名以实现评审为准；实现须待评审通过和 Lead 开工确认。
> **评审修订（v1.1，2026-12-27）：** Lead 独立评审 v1.0 REQUEST_CHANGES 已处理：① 数量上限对部分成交的 CANCELLED/REJECTED/EXPIRED 按 filled_qty 占用（未成交部分释放，create/amend 共用，AC-19）；② PUT memo 与 confirm/cancel 统一锁 decision 行、confirm 锁后重读最新 memo；③ review-audit 幂等用排除 auditNo 的 request_hash，先查 requestId 再分配 auditNo；④ 时间真实性：非回溯 MANUAL 仅 Today，历史日期须显式 backfill（captureStage=BACKFILL，formalEligible=false，sourceRefs capturedAt 校验；AC-20）；另统一 provenance、CLOSED 无 review→STATE_INCONSISTENT、metrics 历史定义 unknown、AC-16/17 与并发等未验。
> **复核修订（v1.2，2026-12-27）：** Lead focused 复核指出 v1.1 的 RULE 历史 run 仍 formalEligible=true；已修：非回溯 RULE 仅允许 `run.tradeDate == today`（Asia/Shanghai），历史 run 必须显式 `backfill=true` + `backfillReason` → `snapshot.captureStage=BACKFILL`、`formalEligible=false`（复用 backfill 字段，不设 RULE replay 例外）；3-09 只接受 `formalEligible=true`；AC-20 增 RULE 历史 run 用例。
> **用户反馈（2026-12-26）：** 复盘不能只有结果指标，必须能回答当初的问题/假设、数据截止、股票池、规则及版本、命中因子/规则、原始值/百分位/贡献、约束与数量计算、未选与替代、失效条件；复盘时给出对分析过程的审核评价与下一次启发。依据须在**决策时冻结**，复盘只能追加不能改写；没有当时证据就写未知，不事后编造。人工决策须在确认前填最小“决策说明书”。
> **设计前只读核查（2026-12-27，dev 库与仓库）：** `quant_decision` 2 行（1 CLOSED + 1 CONFIRMED，二者 `source` 概念均为 RULE）；`quant_decision_review` 1 行；`quant_decision_item` 20 行。`QD-20261223224905901357` 为 CONFIRMED 但 `strategy='QD-…'` 的委托 0 条；`QD-20261223225038781576` 有 13 条 `strategy='QD-…'` 委托和 1 条旧 review。`trade_order` 220 行中 53 行有 `strategy`（其中 13 行为 `QD-…`）、`execution_policy` 全为 NULL、无 `decision_id` 列。`quant_rule` 的 update 会覆盖 items（`QuantRuleService.java:71-76`），旧规则版本定义无法从库中恢复；`quant_decision_review` 现为 `UNIQUE(decision_id)` 且 review() 先 delete 再 insert（`QuantDecisionService.java:308`）。

---

## 0. 摘要与关键决定

**A2 把“决策 → 委托 → 成交 → 复盘 → 复盘审核”从“按 `strategy` 字符串猜”升级为“显式 ID 链 + 当时冻结的依据 + 只追加的评价”。**

```text
规则运行 ──► RULE 决策 ─┐
                      ├─► DRAFT ──(确认，冻结 memo + snapshot)──► CONFIRMED ──► 委托(decisionId) ──► 成交/凭证
手工填写 ──► MANUAL 决策 ┘                                                 │                                    │
                                                                           ├─► 复盘 precheck（无关联/未执行/未闭环 → 异常 + 下一步）
                                                                           ├─► 逐笔复盘（只按 link；一次写入不可改）
                                                                           ├─► 复盘审核（追加：流程/判断/归因/样本限制/下一次启发）
                                                                           └─► Decision 360（说明书 + 输入快照 + 执行证据 + 复盘审核 + 时间线）
```

| # | 决定 | 说明 |
|---|---|---|
| D1 | **`quant_decision.source` 分 RULE / MANUAL；RULE 的 rule_id/rule_version/run_id 可空；新增 `experiment_id`** | 手工决策不依赖 rule run。`experiment_id` 是可选预留引用值（≤40 字符），A2 只存不解析；与 `quant_experiment` 的存在性/预登记校验留 PHASE3-08。旧行迁移后 `source='RULE'`（列默认值），不改旧行其他字段。 |
| D2 | **新增 `POST /quant/decisions/manual`；`PUT …/memo`；手工确认前校验最小 memo** | 手工决策走同一状态机与同一后续链路；DRAFT 可取消（含 CONFIRMED 且无任何关联委托/无复盘的显式取消，需填原因并留痕）。手工最小 memo = question + thesis + evidence≥1 + invalidation≥1；其余可空且显示“未记录（未知）”。 |
| D3 | **显式绑定载体 = `trade_order.decision_id`（可空、创建时写入、之后不可改）** | 单一列天然满足“同一委托只属一个决策”；**不建**第二张 link 表，**不再**以 `trade_order.strategy` 作为关联依据；**不回填**旧行，**不提供**事后改绑。`strategy` 字段及既有展示保留（兼容），但不被 review/360 读取为关系。 |
| D4 | **带 `decisionId` 的委托只能按正式口径创建并校验账户/方向/数量/信号日** | 决策须 CONFIRMED；账户一致；BUY 仅限 items 内代码、`signalDate == decision_date`；SELL 仅限 items 内代码、`signalDate ≥ decision_date` 且数量不超过已关联 BUY 成交数量；都须 `executionPolicy=NEXT_OPEN` + 全部 `tif=DAY` + 现有 portfolio 校验继续执行。下单事务对决策行加 `FOR UPDATE`，防止并发超计划。 |
| D5 | **决策说明书与输入快照在决策时生成、确认时冻结；之后不可改** | `quant_decision_snapshot`（规则版本/股票池/因子原始值/百分位/贡献/候选与未选原因/约束与数量计算/数据截止/来源引用）在创建时按当时可得数据生成并 hash；确认时置 `frozen_at`。`quant_decision_memo` 以版本行追加，确认时最新 DRAFT→FROZEN。没有当时证据就写 `null` + missing，不补写、不重算回填。 |
| D6 | **复盘 precheck 是结构化只读视图；`POST review` 不因“没关联委托”报 1000** | `GET /quant/decisions/{id}/review-precheck` 与详情内嵌 `reviewPrecheck` 给 state/blockers/nextStep/action；无关联/未执行/未闭环显示为“执行与闭环异常”，不是“可复盘”。`POST …/review` 返回 `{applied:false, outcome:'NOT_READY'|'ALREADY_REVIEWED', precheck}`（`resultCode=0`），只有 READY 才写；参数格式错误仍是 1000。 |
| D7 | **逐笔复盘沿用 `quant_decision_review`（一决策一条），但改为只写一次、不可覆盖；复盘审核独立 append-only** | 删除旧 `deleteReview + insertReview` 重算路径；已有 review 时 POST 返回 `ALREADY_REVIEWED` 及原记录，不覆盖。`quant_decision_review_audit` 追加 `audit_no`：流程合规、判断对错、错误归因、样本限制、下一次启发；所有轮次保留、无更新/删除 API。 |
| D8 | **Decision 360 = 一个只读聚合接口，按显式 ID 拼装全链；来源不明/缺失明确标 unknown/legacy** | `GET /quant/decisions/{id}/360` 分三块：决策说明书（memo + 输入快照全文/派生）、执行证据（委托→成交→凭证/分录→ops/审计→计划 vs 实际）、复盘与复盘审核 + 时间线。旧决策 `legacy=true`：仅显示历史记录及只读 `strategy` 匹配提示，**不**纳入执行证据，也不补快照/理由。 |
| D9 | **权限沿用现有码，不新增权限；写操作必须 `QUANT_MANAGE` + 非空 `X-User-Name`；委托创建沿用 `TRADE_ORDER`** | 读接口保持现状（JWT）。新增/修改的 quant 写接口把网关注入的操作人写入 `audit_log`；不引入四眼/第二人强制（“复盘审核”是评价而非审批；如需独立复核另立阶段）。 |
| D10 | **不加容器、不加 Kafka 主题/Flink 作业、不改既有委托执行/记账/风控语义** | A2 只扩 quant + trade 的 MySQL 表和 synchronous API；不自动确认、不自动建单/下单、不自动平仓、不自动改账；A3 自动化日跑留给 PHASE3-10。 |
| D11 | **B2 公告/告警只能“带来源引用创建手工决策草稿”，不自动生成决策** | 手工创建接受 `sourceRefs[{type:'ANNOUNCEMENT'|'ALERT',id}]`，同事务校验存在并把小摘要冻结进快照（label/首次采集 capturedAt/url 等）；`capturedAt` 取公告 `first_fetched_at` / 告警 `first_seen_at`（不是 now），且必须 ≤ `min(dataCutoff, decisionDate 23:59:59)`，晚于截止的不得当“当时依据”。不复制全量证据，不建立“告警→决策”的自动规则。FE-6 的按钮由禁用改为打开 FE-5 手工表单并预填。 |
| D12 | **FE-6 今日决策台最小读模型：`GET /quant/decisions/attention`** | 只读返回待确认/待执行/执行与闭环异常/待复盘四类卡片，复用 FE-6 统一卡片字段（id/type/severity/title/status/occurredAt/dataAsOf/subjectRef/actions），`subjectRef.type='QUANT_DECISION'`；卡片不直接下单。 |
| D13 | **时间真实性（v1.1/v1.2）：非回溯 MANUAL 只能 `decisionDate == today`、非回溯 RULE 只能 `run.tradeDate == today`；历史数据必须显式 `backfill=true` + 原因，标 `backfill` 且不进入正式样本** | 参考价 = `market_daily_bar.close@decisionDate`；`dataCutoff` 默认 T 15:00，必须 ≥T15:00 且 ≤ now。正式资格 `formalEligible = !backfill && dataCutoff <= decisionDate 23:59:59 && snapshot.captureStage=='CREATE'`（A2 只提供条件；3-09 只接受 `formalEligible=true` 且仍需 NEXT_OPEN+MARKET、样本门槛）。回溯决策的 `captureStage='BACKFILL'`、`formalEligible=false`，列表/360 显著标“回溯”；`sourceRefs` 必须 `capturedAt <= min(dataCutoff, decisionDate 23:59:59)`（公告 first_fetched_at / 告警 first_seen_at，不是 now）。无正式记录（如招商银行临时对照）写 unknown，不得造 sourceRef/evidenceId。RULE：`decision_date=run.tradeDate`、`dataCutoff=T 15:00`；**非回溯要求 `run.tradeDate == today`（Asia/Shanghai），历史 run 必须显式 backfill=true + reason → backfill=1、captureStage=BACKFILL、formalEligible=false**；A2 不设 RULE replay 例外。 |
| D14 | **旧数据只读兼容** | `source` 默认 RULE；`rule_id/run_id` 保持原值；已存在的 review 保留（标记 legacy）。旧决策无 snapshot/memo 时 360 显式 `legacy=true`、missing；不因旧 `strategy` 命中把委托算作 link，也不把旧 review 当新证据。“无关联委托”不再触发 1000。 |

**第一版用户最少要看到：** 决策来源（RULE/MANUAL）与状态；一份可读的“决策说明书”（问题、理由、数据截止、股票池、规则/因子、约束/数量、未选/替代、失效条件，逐项可区分“当时记录 / 规则计算 / 未记录”）；关联委托及执行结果；明确的“执行与闭环异常 + 下一步”；可追加的复盘审核（流程/判断/归因/局限/下一次启发）；以及可从任一 ID 回查的 Decision 360。

---

## 一、目标、可验证结果与非目标

### 1.1 目标（可验证）

| 目标 | 可验证结果 |
|---|---|
| RULE 与 MANUAL 两类决策都能走完整链 | `POST /quant/decisions`（RULE）与 `POST /quant/decisions/manual` 均可创建→确认→带 decisionId 的委托→成交→复盘→复盘审核→360；两者用同一状态机、同一 review 口径。 |
| 关系不再靠字符串 | 复盘、precheck、360 均只认 `trade_order.decision_id`；`strategy=decisionId` 但 `decision_id IS NULL` 的委托不计入、不猜。旧数据只读。 |
| 依据冻结且不能事后补写 | 确认时 memo + snapshot 冻结；确认后 PUT memo / 改 items / 改 source 等全部 1000；旧行没有 snapshot 时 360 显示 `legacy/missing`，不伪造。 |
| 手工决策有最小决策说明书 | 最小 memo 不满足时 `POST confirm` 1000 并指出缺项；DRAFT 可存不完整草稿并 PUT 补齐；无输入时 GET 显示“未记录（未知）”。 |
| 复盘 precheck 可操作 | 各类未就绪状态有稳定 `code`、`message`、`nextStep`、`action`；`QD-20261223224905901357`（CONFIRMED 无委托）返回 200 + NOT_READY，而非 1000；FE 不显示可复盘。 |
| 全链证据可回查 | 360 给出 decision/memo/snapshot/委托/成交/凭证链接/ops/audit/复盘/复盘审核/时间线；每条证据有来源 ID；缺失/未知不写 0、不编造。 |
| 复盘意见只能追加 | review 只写一次；review-audit 以 `audit_no` 追加、无改/删 API；历史轮次全部保留。 |
| 今日决策台可接入 | attention 读模型给出旧 CONFIRMED 无委托的“执行与闭环异常”卡片、待确认/待执行/待复盘卡片及下一步；无自动动作。 |

### 1.2 非目标（A2 不做）

- 不自动确认决策（DRAFT→CONFIRMED 仍人工）、不自动创建委托、不下单、不自动平仓/改账；这些属 PHASE3-10 自动日跑与既有 trade 流程。
- 不实现 `quant_experiment` 表、预登记、评估报告或实验样本门槛（PHASE3-08/09）；`experiment_id` 只预留可空列与入参，A2 不校验其存在性、不据此出评估结论。
- 不做多轮数值复盘（同一决策仅一个 review）；不做复盘审核的多人审批/四眼（单次评价即可，按 operator 留痕）。
- 不改 PHASE3-01 的执行口径、风控、费用、T+1、撮合、凭证/链；`NEXT_OPEN`、`DAY`、portfolio 仍由 trade 最终裁决。
- 不改 PHASE3-03/04 的告警/公告状态机、证据 API；只复用其数据做只读引用。不做公告情绪分数/预测/目标价。
- 不实现前端页面/类型生成（FE-5 Kimi；FE-6 Kimi）；不新增容器、Kafka 主题、Flink 作业、调度器。
- 不把 `strategy` 字符串改造成外键；不清洗/回填旧 `strategy`、旧 review；不改旧 `audit_finding`/`risk_alert`/trade 历史。
- 不提供“事后改绑/关联历史委托”（含已成交委托）；不提供编辑已确认决策、编辑已冻结 memo、覆盖已有 review 的入口。

### 1.3 与相邻阶段的边界

| 阶段 | 本阶段如何衔接 |
|---|---|
| PHASE3-01（已实现） | 新关联委托必须是 `NEXT_OPEN` + `DAY`；BUY 的 `signalDate=decisionDate`；执行日由 trade 按日历算。A2 不改其既有校验，只加 link 校验与 `decision_id` 字段。 |
| PHASE3-03 / PHASE3-04（已实现） | 手工决策可引用 `realtime_alert`（含 B1/B2 告警）与 `announcement_event` 的 id；只读校验并冻结小摘要。不把决策塞进实时告警表；不复用其 alert 状态机。`sourceRefs` 合法类型只有 ANNOUNCEMENT / ALERT（v1）。 |
| PHASE3-05（日终） | 本阶段不依赖其产物；A2 不改日终任务与行情质量。未来日终可用于补证，但届时另定。 |
| PHASE3-08（实验预登记） | `experiment_id` 仅预留；3-08 再做存在性/预登记校验并把决策纳入实验样本；A2 不发明 `quant_experiment` 表。 |
| PHASE3-09（评估） | A2 提供可追溯、守纪律的前瞻样本（显式 link + 冻结依据 + 复盘审核）；评价口径、minSamples、EXPLORATORY 由 3-09 定义。 |
| PHASE3-10（自动化日跑） | A2 只提供人工/API 能力；自动创建/确认/绑定/复盘/重试由 3-10 编排并继续遵守本设计的不可变与权限。 |
| FE-5 / FE-6 | FE-5 做手工决策、绑定入口、precheck 展示、Decision 360、复盘审核；FE-6 今日决策台消费 attention 读模型，不新建页面级 JSON。前端实现与测试不属本阶段设计交付。 |

---

## 二、现状盘点（2026-12-27 仓库与 dev 只读核查）与缺口

### 2.1 既有资产与硬事实

1. **决策域**：`quant_decision`（`decision_id`、`account_id`、`decision_date`、`data_cutoff`、`rule_id`、`rule_version`、`run_id`、`total_budget`、`max_items`、`exit_policy_json`、`status`、`note`、`created_by`、时间戳）。`rule_id` / `rule_version` / `run_id` 都是 NOT NULL；没有 `source` / `experiment_id` / 确认取消留痕列。
2. **决策项**：`quant_decision_item(decision_id, code, name, rank_no, score, triggered, target_weight, planned_qty, reference_price, estimated_amount)`。当前 create 由 run 的 `triggered=1` 结果按 `rank_no` 取最多 `maxItems`（默认 10）；`targetWeight = min(round(0.95/N,4), 0.10)`；`plannedQty = floor(totalBudget×targetWeight / (referencePrice×100))×100`；参考价 = T 收盘；`dataCutoff = decisionDate 15:00`。**这些推导现在没有冻结的输入快照**。
3. **复盘**：`quant_decision_review(decision_id UNIQUE)` 存费后 netPnl/netReturn、基准/超额、MAE/MFE、openGapPct、win、exitReason、followUp、detail_json。`QuantDecisionService.review` 先 `deleteReview` 再 `insertReview`；找不到 `trade_order.strategy = decisionId` 的委托或成交即抛 1000（`QuantDecisionService.java:221-224`）；只校验全市场合计 BUY=SELL（`…:239-243`）。`QuantDecisionMapper.selectDecisionOrders/selectDecisionFills` 使用 `o.strategy = #{decisionId}`。
4. **决策统计**：`GET /quant/decisions/stats` 聚合 `quant_decision_review`（现有唯一保证不会重复）；`GET /quant/decisions/{id}` 返回 `{decision, items, review}`；`preview` 只读不落库。
5. **规则/指标**：`quant_rule` 与 `quant_rule_item` 的 update 会先 `updateRule(version+1)` 再 `deleteItems + insertItems`（`QuantRuleService.java:71-76`）；旧版本的定义/权重不保留。`quant_rule_result.detail_json` 保留了 run 当时的 SCORE `items[{metricCode,value,weight,percentile,direction}]` 或 TRIGGER `items[{metricCode,value,operator,threshold*,pass}]`，`score`/`rank_no`/`triggered` 也保留；`quant_metric` 有 `direction/formula/window_days/version`，但无历史版本表。
6. **交易**：`trade_order` 已有 `execution_policy` / `signal_date`（PHASE3-01）但**没有 `decision_id`**；`strategy` 只是无约束文本（dev 220 行里 53 行有值：20 AI-…、20 HUMAN-…、13 QD-…）。没有 `NEXT_OPEN` 历史单。委托创建 `source = strategy==null ? MANUAL : STRATEGY`，并写 `ORDER_CREATED` ops。
7. **旧数据个案**：dev 有 `QD-20261223224905901357`（SIM-001，CONFIRMED，无任何 strategy=QD 委托 → 当前点复盘即 1000）；`QD-20261223225038781576`（SIM-QTEST-01，CLOSED，1 条旧 review，13 条 strategy=QD 委托）。这两类必须继续可读。
8. **可复用的证据源**：`trade_voucher_link(fill_id→entry_id/voucher_no)`、`journal_entry/journal_entry_line`、`trade_ops_log`、`audit_log`、B1 的 `realtime_alert` / `evidence` API、B2 的 `announcement_event` 详情 API；B1/B2 证据链以显式 id 装配，缺失写 unknown，这些做法沿用。

### 2.2 要闭合的缺口

| 缺口 | A2 的闭合方式 |
|---|---|
| 只有由 run 生成的决策；rule 字段 NOT NULL | D1 + `POST /quant/decisions/manual`；rule 三列可空、`source`/`experiment_id`、确认取消留痕列。 |
| 决策没有“为什么”的可读证据；规则版本会被覆盖 | D5：创建时快照（规则定义、指标元数据、run 明细、候选/未选原因、约束/数量计算、数据截止）+ 可编辑 memo（DRAFT、确认冻结）。规则版本已不可得时写 missing，不重算。 |
| 关系靠 `strategy` 文本；无数量/账户/方向约束 | D3/D4：`trade_order.decision_id` + 创建/改单校验 + 唯一归属。 |
| 无关联/未执行只抛 1000；前端仍显示可复盘 | D6：precheck（状态、blockers、nextStep、action、canReview/canCancel）；review 返回结构化 outcome；FE 以 precheck 驱动。 |
| 复盘可被重算覆盖（delete+insert）；无复盘评价 | D7：review 一次写入；review-audit append-only（流程合规/判断/归因/样本限制/启发）。 |
| 没有全链证据入口 | D8：Decision 360 聚合 decision doc + execution + review/review audits + timeline。 |
| 旧数据被 `strategy` 误当 link | D14：只读兼容、legacy 标记、只读 strategy 提示、无回填。 |
| 今日决策台缺“待确认/闭环异常”数据 | D12：attention 只读读模型。 |

### 2.3 本阶段不承诺

- 不把历史决策重算成“当时就有 memo/snapshot”；旧 CONFIRMED/CLOSED 无快照数据永远标 legacy；旧 DRAFT 若在确认时补建快照，`captureStage='LEGACY_CONFIRM'`（不补写当时判断）。
- 不保证 RULE 的 `question/thesis/invalidation` 完整——自动可得的是规则描述/规则运行事实；其余缺失显示未知，需在 DRAFT 时由人补。
- 不因确认决策就自动产生委托；不因来源引用就自动产生决策；不因复盘就自动评估策略有效。

---

## 三、总体架构与核心流程

### 3.1 组件、写入边界与数据归属

```text
                 ┌──────────────── hakira-ledger-quant（9045，/quant/**）───────────────┐
POST /quant/     │ QuantDecisionService（create/manual/confirm/cancel）                 │
decisions*  ────►│ DecisionSnapshotService（冻结输入/候选/计算/hash）                    │
                 │ DecisionMemoService（版本追加、冻结） · PrecheckService                 │
                 │ ReviewService（只按 link 汇总成交，一次写入） · ReviewAuditService       │
                 │ Decision360Service（只读聚合） · DecisionAttentionService（只读）        │
                 └───────────┬──────────────────────────────────────▲──────────────────────┘
                      只读读 │ quant_decision/...                  │ 只读 JOIN（同库）
                             ▼                                      │ trade_order / trade_fill / 凭证
                 ┌──────────────── hakira-ledger-trade（9040，/trade/**）─────────────────┐
                 │ TradeOrderService.create：带 decisionId → 读 quant 决策/项（只读）+ 校验   │
                 │ 同一事务：写 trade_order.decision_id、ops、audit_log；不改 quant 表          │
                 └────────────────────────────────────────────────────────────────────────────┘
```

| 数据 | 归属（写者） | 读取方 | 写入约束 |
|---|---|---|---|
| `quant_decision` 及 `source/experiment_id/确认取消字段`、`quant_decision_item` | quant | quant、trade（只读校验） | 只在 DRAFT 可取消/确认；确认后除状态（→CLOSED）与留痕外不改 |
| `quant_decision_snapshot` | quant | quant | 插入一次；仅确认时写 `frozen_at`；不更新内容 |
| `quant_decision_memo` | quant | quant | 只能插入新 `memo_version`；确认时把最新 DRAFT→FROZEN；冻结后不能新增 |
| `quant_decision_review` | quant | quant | 每个决策最多一条；写入后不 update/delete；无重算 |
| `quant_decision_review_audit` | quant | quant | 只插入；`audit_no` 递增 |
| `trade_order.decision_id` | trade | quant（只读） | 仅创建委托时写入（可为 NULL），之后不可改；无回填 |
| 账务/成交/凭证/链 | trade / entry | quant 只读 | A2 不写；不改既有记账逻辑 |
| `audit_log`（quant 事件） | quant | quant / 审计 | 同事务插入；不回改 |
| `trade_ops_log` / `audit_log`（委托关联） | trade | quant / 审计 | 随委托创建写，含 decisionId |

**硬边界：** 跨域只读或经 API；trade 只读 quant 的决策/项来校验 link，不写 quant 的表；quant 只读 trade 的订单/成交/凭证，从不写 trade 表。A2 不新增服务间 HTTP 调用，不做分布式事务——两域在同一 MySQL 事务内分别写自己的表，使用决策行 `FOR UPDATE` 串行化 link 数量校验。

### 3.2 端到端旅程

**RULE：** `POST /quant/decisions`（runId + 账户 + 预算，可选 experimentId、backfill/backfillReason；非回溯 run.tradeDate 必须 today，历史 run 需 backfill=true）→ 校验 run/账户/参考价 → 生成 items、snapshot（含规则定义与因子 trace）→ DRAFT；需要时 `PUT memo` 补假设/失效条件 → `POST confirm`（冻结 snapshot/memo，CONFIRMED）→ 在 `/trade/orders` 创建 NEXT_OPEN 委托（填 `decisionId`、signalDate=决策日）→ trade 校验并写 `decision_id` → 执行日 `/trade/orders/execute` → 成交 → 卖单用同一 decisionId 关联（数量受已买成交约束）→ 全平后 `review-precheck` 变 READY → `POST review` → CLOSED → `POST review-audits`（可多次追加）→ `GET 360`。

**MANUAL：** 研究/告警/公告上下文 → `POST /quant/decisions/manual`（账户、交易日、dataCutoff、预算、items、可选 memo/sourceRefs）→ 生成 MANUAL DRAFT + snapshot（无规则/无因子，明确 not applicable）→ 若 memo 不完整则 `PUT memo` → `POST confirm`（最小 memo 校验，冻结）→ 之后与 RULE 相同（同一 precheck / review / 360 / attention）。

**取消：** DRAFT 可 `POST cancel`（可选 reason）。CONFIRMED 仅在“无任何 `decision_id` 关联委托且无 review”时可带 reason 取消；一旦有过委托（哪怕已撤销），不可取消该决策（可新建决策）。CANCELLED 不可确认、不可复盘，但保留 360 可读。

### 3.3 决策状态机

```text
DRAFT ── confirm（手工需最小 memo；冻结）──► CONFIRMED ── review（precheck READY，写一次）──► CLOSED
  │                                               │
  └── cancel ──► CANCELLED ◄── cancel（仅 0 关联委托且 0 review，需 reason）──┘
```

- `source` 在创建时确定，之后不变（没有修改 API）。`decision_date`、`account_id`、`total_budget`、`items`、`exit_policy`、`data_cutoff`、`experiment_id` 自确认后冻结；`status` 只按上图变化；`closed` 后仅可追加 review-audit。
- 每次状态变更写 `audit_log`（`DECISION_CONFIRMED` / `DECISION_CANCELLED` / `DECISION_REVIEWED` 等）并填 `confirmed_by/at`、`cancelled_by/at/cancel_reason`。旧行的这些列为 NULL = 未知，不拿 createdAt 代替。
- 原 `GET /quant/decisions` / `detail` / `preview` / `stats` 的响应字段与语义：除新增字段、review 语义与 stats 查询口径（仍唯一 review）外不变。`ruleId/ruleVersion/runId` 对 MANUAL 为 null；前端按可空处理。

### 3.4 与 `strategy` 的关系（明确废弃为关联依据）

- `trade_order.strategy` 继续接受/展示（旧页面/旧数据/旧脚本兼容；其值可仍是决策 id），**但不再被任何新代码用于关联判断**。
- 创建带 `decisionId` 的委托时不要求 `strategy`；若同时填 `strategy`，它只是自由文本，`decision_id` 才是唯一关系。
- 旧数据里有 `strategy=QD-…` 但没有 `decision_id` → 不算 link（360/预检/review 均不计入）；不迁移、不回填。360 在 `legacyCompat.strategyMatchedOrderIds` 中仅作只读提示，并在 UI 标明“不是决策关联”。

---

## 四、手工决策与决策身份

### 4.1 决策字段语义

| 字段 | RULE | MANUAL | 说明 |
|---|---|---|---|
| `source` | `RULE` | `MANUAL` | 创建后不可改；服务端按入口决定，不接受请求自填 |
| `rule_id / rule_version / run_id` | 原值 | NULL | MANUAL 无规则；旧行迁移后不变 |
| `experiment_id` | 可选 | 可选 | 可空 varchar(40)；A2 只持久化/回显，不校验存在性（3-08 另定） |
| `decision_date` | run.tradeDate（非回溯须 today） | 请求必填，须交易日；非回溯只能 today | 同时是“信号日 T”；BUY 的 signalDate 必须等于它 |
| `backfill` / `backfill_reason` | 0 / NULL | 请求可选 bool + reason（RULE 与 MANUAL 均接受）；MANUAL 历史日期、RULE 历史 run 必须 true 且 reason 1..500 | 回溯补录不是“当时依据”；formalEligible=false；snapshot.captureStage=BACKFILL |
| `formalEligible`（计算，非列） | 见 §4.4 | 同 | !backfill && dataCutoff ≤ decisionDate 23:59:59 && snapshot.captureStage=CREATE；3-09 只接受 formalEligible=true（另需 NEXT_OPEN+MARKET 等） |
| `data_cutoff` | T 15:00（现有） | 请求必填或默认 T 15:00 | 必须 ≥ T 15:00 且 ≤ 当前时间（Asia/Shanghai）；正式资格另需 cutoff ≤ decisionDate 23:59:59；见 §4.4 |
| `total_budget` | 现有 >0 | 必填 >0 | 单位元，2 位小数 |
| `max_items` | 现有 | NULL | MANUAL 不使用“从 run 截取 TopN”的语义 |
| `items` | 自动取 triggered 至多 maxItems | 1..100 个唯一 code | 均含 code/name/plannedQty/referencePrice/estimatedAmount/targetWeight |
| `exit_policy_json` | 现有默认/请求 | 同左（可省略用同一默认） | 原样冻结进快照 constraints |
| `status` | 同 §3.3 | 同 §3.3 | |
| `confirmed_by/at`、`cancelled_by/at/cancel_reason` | 新列 | 新列 | 旧行 NULL |

### 4.2 手工决策新建（概要）

`POST /quant/decisions/manual`（`QUANT_MANAGE` + `X-User-Name`；请求/响应完整契约见详设 §4）。要点：

1. 校验账户存在；`decisionDate` 必须是 `market_calendar.is_open=1` 的交易日；**非回溯（backfill=false）时 `decisionDate` 必须等于 today（Asia/Shanghai `Clock`）；历史日期必须 `backfill=true` 且有 1..500 字 `backfillReason`，否则 1000**；`dataCutoff` 规则见 §4.4；`totalBudget>0`；`items` 1..100 且 code 不重复。
2. 每个 item 必须给出 `plannedQty` 或 `targetWeight` 之一：`plannedQty` 必须是 lot（取 `market_instrument.lot_size`，当前 100 股）整数倍且 >0；`targetWeight` ∈ (0,1]。`referencePrice` 固定取 `market_daily_bar.close@decisionDate`，无收盘价则 1000（停牌/数据缺失不给假价）。
   - targetWeight：`plannedQty = floor(totalBudget × targetWeight ÷ (referencePrice × lotSize)) × lotSize`；若 0 → 1000（预算不足以买 1 手）。
   - plannedQty：`targetWeight = round(plannedQty×referencePrice/totalBudget, 4)`（仅派生展示，不反过来改数量）。
3. `Σ estimatedAmount ≤ totalBudget`；不设 RULE 的 10% 单票上限；约束/计算写入快照（含输入的 targetWeight/plannedQty 与推导公式），确认后不再改。
4. 支持可选 `memo`（结构同 §五）与可选 `sourceRefs`（类型仅 `ANNOUNCEMENT` / `ALERT`，同事务校验存在、去重、冻结小摘要；`capturedAt` 取公告 `first_fetched_at` / 告警 `first_seen_at`，不是 now；必须 `capturedAt ≤ min(dataCutoff, decisionDate 23:59:59)`，否则 1000「事后资料不得进 sourceRefs」）。任一项校验失败整笔回滚，不写 decision/snapshot。
5. 成功返回与现有 create 相同的 detail 包装（`decision` 带 `source='MANUAL'` + `ruleId:null`、`backfill` 等）；`decisionId = QD-<IdGeneratorUtil>`；写 `DECISION_CREATED` audit。
6. `backfill=true` → snapshot.captureStage=`BACKFILL`、`formalEligible=false`；不得用回填把事后材料变成当时依据/正式样本。

**RULE 时间真实性（v1.2）：** `POST /quant/decisions` 同样接受可选 `backfill`（默认 false）+ `backfillReason`；**非回溯要求 `run.tradeDate == today`（Asia/Shanghai），否则 1000**；历史 run 必须 `backfill=true` + reason 1..500 → decision.backfill=1、snapshot.captureStage=`BACKFILL`、`formalEligible=false`；不得用历史 run 生成正式样本（A2 不设 RULE replay 例外，3-09 只接受 formalEligible=true）。

### 4.3 确认与取消

- **确认**（`POST /quant/decisions/{id}/confirm`，`QUANT_MANAGE` + 非空 `X-User-Name`）：仅 DRAFT；行锁；MANUAL 必须存在 memo 且满足最小要求（§5.2），否则 1000 并列出缺失字段；校验/生成 snapshot 存在（新决策在创建时已有；旧 DRAFT 在确认时按同一 builder 生成并标 `captureStage='LEGACY_CONFIRM'`）；写 `frozen_at`、memo 最新 DRAFT→FROZEN、`confirmed_by/at`、status→CONFIRMED、audit。没有“确认即下单”。
- **取消**（`POST /quant/decisions/{id}/cancel`，body 可选 `{reason}`）：DRAFT 直接 CANCELLED（reason 可选）；CONFIRMED 仅当 `COUNT(trade_order WHERE decision_id=?) = 0` 且无 review，必须 `reason` 1..500，否则 1000 并说明下一步（新建决策）；CANCELLED/CLOSED 再取消 1000。写 `DECISION_CANCELLED`。对历史 CONFIRMED 无委托的个案，允许显式取消（这是新动作、留痕，不是回填）。
- **确认后不可修改**：无 items/account 等编辑 API；`PUT memo` 只在 DRAFT 可用；确认后尝试一律 1000。取消/关闭的状态字段按上述留痕。

### 4.4 数据截止与防未来函数

- `decision_date` T 表示信号日。可用的价格证据只读到 **T 收盘**：`referencePrice = close(T)`；快照 `dataCutoff ≥ T 15:00` 且 ≤ now（`Clock`，Asia/Shanghai；沿用 B2 的 `MarketClockConfig` Clock bean 或等价实现）。
- `dataCutoff` 默认 T 15:00；若显式传入早于 T 15:00 → 1000（否则用 T 收盘价就是未来函数）；晚于 now → 1000。**时间真实性（v1.1）：非回溯 MANUAL `decisionDate == today`；若 decisionDate 是历史交易日/早于 today，必须 `backfill=true` + `backfillReason`（1..500），写 decision.backfill=1、snapshot.captureStage=`BACKFILL`、`formalEligible=false`；这类回溯不是“当时决策”，不得进入正式前瞻评估。**
- **正式样本资格** `formalEligible = !backfill && data_cutoff <= decisionDate 23:59:59 && snapshot.captureStage=='CREATE'`（A2 只给条件；3-09 仍需 NEXT_OPEN+MARKET、样本门槛；回填/数据截止晚于决策日一律 false）。`sourceRefs` 的 `capturedAt` 必须来自源记录首次采集/可见时间（公告 `first_fetched_at`、告警 `first_seen_at`）且 ≤ `min(dataCutoff, decisionDate 23:59:59)`；晚于截止的公告/告警不得作为当时依据（1000），只可在事后复盘叙述且不冒充当时依据。**无正式记录（如招商银行临时对照）写 unknown/未记录，不得新建 sourceRef/evidenceId 或靠 backfill 造“当时理由”。**
- RULE：`decision_date=run.tradeDate`、`dataCutoff=T 15:00`；**非回溯要求 run.tradeDate==today，历史 run 必须显式 backfill=true+reason（同上）**；A2 不追溯修改既有决策的数据截止。
- 快照里的 `metrics/factorTrace` 是 run 在 T 日已存在的 `quant_rule_result.detail_json` 的副本；不重新用今天的数据算“当时”的值。规则定义仅当 `quant_rule.version == run.ruleVersion` 时复制；否则 `definitionComplete=false` 并在 `unknowns` 注明“规则版本定义不可得”，不把新版本伪装成旧版本。

---

## 五、决策说明书（memo）与冻结输入快照

### 5.1 两层与冻结时点

1. **`quant_decision_snapshot`（系统事实与推导，创建即定稿）**：由服务端在创建决策的同一事务写；数据来源于 run/result/rule/metric/market_daily_bar 与请求参数。内容只读；确认时只补 `frozen_at`（证明冻结时点）。`captureStage`：`CREATE`（正常）/ `BACKFILL`（显式回溯）/ `LEGACY_CONFIRM`（旧 DRAFT 确认时补建）。
2. **`quant_decision_memo`（人写的判断，DRAFT 可改）**：问题/假设、理由、假设条件、证据、失效条件、替代方案、风险等。DRAFT 每次 PUT 插入新版本行（不覆盖）；确认时把最新版本 `state` 置 FROZEN、`frozen_at/by`、hash 固定；此后不能新版本。
3. **`decisionDoc`（只读组合视图，不属于新表）**：360 将 memo + snapshot + 派生（未选原因、贡献）拼成“决策说明书”，每段标 `provenance`；统一枚举（v1.1）：`AUTHORED`（当时人写 memo）/ `RULE_METADATA`（规则/指标元数据原文）/ `SNAPSHOT_FACT`（当时快照记录的事实/输入：dataCutoff、universe、constraints、exitPolicy 等）/ `DERIVED`（由快照/运行结果机械计算：factorTrace、calculation、notSelected、规则摘要 thesis）/ `NOT_APPLICABLE`（MANUAL 的 ruleVersion/metrics/factorTrace）/ `MISSING`（未记录时 `value:null`）。

**不事后编造的三条硬规则：**
- 任何字段没有当时数据就保持 `null`/缺失清单，显示“未记录（未知）”；不用当前值重算回填，不用 LLM 补写，不把 `note` 当理由。
- 对旧决策（无 snapshot/memo）360 直接 `legacy=true`；历史 `strategy` 命中与新 review 都不据此产生。
- “贡献”只定义为对规则得分的贡献（§5.4），不说成对盈亏的贡献；盈亏归因只在复盘审核里由人明确写出并给依据。

### 5.2 最小 memo（人工决策）与可空项

memo 结构（`schemaVersion='a2-memo-v1'`）：`question`、`thesis`、`assumptions[]`、`evidence[]`、`invalidation[]`、`alternatives[{code,reason}]`、`risks[]`、`note`。

| 字段 | 手工确认是否必填 | 缺失时 360 的显示 |
|---|---|---|
| `question`（问题/假设） | **必填**（1..500 字） | — |
| `thesis`（理由/逻辑） | **必填**（1..2000 字） | — |
| `evidence[]`（当时依据） | **至少 1 条**（每条 ≤1000 字） | — |
| `invalidation[]`（失效条件） | **至少 1 条**（每条 ≤500 字） | — |
| `assumptions[]`（隐含假设） | 可选 | 「未记录（未知）」，不补写 |
| `alternatives[]`（未选/替代） | 可选 | 「未记录（未知）」；RULE 的“未选”另由 snapshot candidates 给出 |
| `risks[]` | 可选 | 「未记录（未知）」 |
| `note` | 可选（≤1000 字） | — |

- RULE 决策不强制人写 memo；自动可得的 `question` 取 `quant_rule.description`（空则未知），`thesis` 由规则运行事实生成（如“规则 X v1 在 Y 股票池运行，命中 N/U，按 maxItems 取前 K”），标 `DERIVED`，不冒充人的假设。需要补判断可在 DRAFT 时 PUT memo。
- DRAFT 可以只保存部分 memo（例如刚建好只写了 question）；`PUT memo` 只校验类型/长度，不要求完整；`confirm` 只对 MANUAL 强制最小必填。
- **并发：** `PUT memo` 与 confirm/cancel 都在事务内先 `selectDecisionForUpdate` 重查决策（锁后算 `memo_version`）；confirm 在锁后重读最新 memo 再校验/冻结。PUT 先提交→confirm 冻结新版本；confirm/cancel 先提交→PUT 见非 DRAFT 返回 1000，不落行；`(decision_id,memo_version)` 唯一键冲突回滚并 1000 重试（详见详设 §3.5）。

### 5.3 快照内容（字段语义）

（完整 JSON 形状见详设 §3.4。）

| 快照块 | 必须能回答 | 来源 / 规则 |
|---|---|---|
| `dataCutoff` + `universe` | 数据截止到何时、股票池是什么 | `decision.data_cutoff`；RULE：run.industryCode + universeSize + 全部 result codes；MANUAL：items codes + 明示“人工选择，无规则股票池” |
| `rule` | 规则 id/名称/版本/类型/AND-OR/TopN/逐项条件或权重 | 仅当 `quant_rule.version == run.ruleVersion` 时复制 `quant_rule` + `quant_rule_item`；否则 `definitionComplete=false` + unknown 原因 |
| `metrics` | 每个因子的名称/方向/公式/窗口/版本 | 创建时当前读 `quant_metric` 行只作“创建时当前元数据”，**不是 run 当时定义**：写 `metricsDefinitionComplete=false` + unknown `METRIC_DEFINITION_VERSION_UNVERIFIED`（无历史版本表）；原始值/百分位/贡献仍来自 run detail，不重算；MANUAL 不适用 |
| `factorTrace[]` | 每只候选的原始值、百分位、权重、方向、贡献（或 TRIGGER 的 pass） | 复制 `quant_rule_result.detail_json` 原样；不重算、不补值 |
| `candidates[]` | 选中谁、每只未选原因 | run 全部 result；`selected` / `reasonCode`（`NOT_TRIGGERED` / `BEYOND_MAX_ITEMS` / `SELECTED`），并以 `orderable=false` 标出 plannedQty=0 的选中项；不写主观理由 |
| `constraints` | 预算、maxItems、权重公式、单票上限、手数、执行口径、退出策略 | RULE：95% 预算、`targetWeight=min(round(0.95/N,4),0.10)`、100 股/手；MANUAL：请求的预算/权重或数量、总花费 ≤ 预算；均记 `executionPolicy=NEXT_OPEN`、`tif=DAY`、`referencePrice=close(T)` |
| `calculation[]` | 数量怎么来 | 每只：输入（totalBudget/targetWeight/referencePrice/lotSize; 或显式 plannedQty）→ 公式 → 结果；RULE 还原现有 `targetAmount=round(budget×weight,2)` 后再 `floor(targetAmount/(ref×lot))×lot` |
| `sourceRefs[]` | 手工决策当初引用了哪条公告/告警（且当时可见） | 仅 MANUAL；同事务查 `announcement_event`/`realtime_alert`，小摘要含 id/title/source/url/occurredAt 与 `capturedAt`（=first_fetched_at/first_seen_at，非 now）；**`capturedAt ≤ min(dataCutoff, decisionDate 23:59:59)` 才可入，否则 1000** |
| `unknowns[]` | 哪些信息在决策时拿不到 | 例如规则版本不匹配、指标元数据缺失、旧数据无快照；不补造 |

### 5.4 原始值 / 百分位 / 贡献的精确定义

- **原始值**：`detail_json.items[].value`。`null` 原样保留（因子缺值），不写 0。
- **百分位**：`detail_json.items[].percentile`（现有引擎已按方向调整：HIGHER 用截面百分位；LOWER 用 1−p；NEUTRAL 用 1−|RSI−50|/50；存 4 位小数）。不在 A2 重新计算截面。
- **SCORE 贡献**（仅计算型，`metricCode/weight/percentile` 来自 run 明细）：
  - `contributionPoints = 100 × weight × percentile ÷ Σweight`（与 score 同单位 0–100 分；权重和为 0 时为 null）。
  - `contributionShare = weight × percentile ÷ Σ(weight_j × percentile_j)`（0..1；分母为 0 时为 null）。
  - 由于 detail 的 percentile 只存 4 位、score 用未舍入值且另做 2 位舍入，`ΣcontributionPoints` 与记录的 `score` 可能有 ≤0.01 的尾差；快照显式带 `roundingNote`，**不反过来改 score**。这就是“评分贡献”，不是对盈亏的贡献。
- **TRIGGER**：只有 `value/operator/threshold1/threshold2/pass`，`percentile=null`、`contributionPoints=null`、`contributionShare=null`，并标 `notApplicable:'TRIGGER_NO_SCORE'`；不得补算百分位/贡献。
- **MANUAL**：`rule=null`、`metrics=[]`、`factorTrace=[]`，`factorTraceNotApplicable:'MANUAL_DECISION'`；不从行情反推“因子”，不造规则版本。

### 5.5 旧决策

`quant_decision_snapshot` 无行（旧数据）→ `legacy=true`；没有 memo 不等于 legacy（RULE 可不写 memo）。360 的 `decisionDoc.snapshot=null`、`memo=null`、缺失清单列明；不按今天的 rule/metric 重算当成当时依据。旧 review 保留展示并标 `legacy=true`（由旧 `strategy` 约定生成）；新 review 流程不能用旧 review 绕过（详见 §七）。旧 `strategy` 匹配的委托只在 `legacyCompat.strategyMatchedOrderIds` 里只读列示。**招商银行临时对照没有正式决策记录：只能写 unknown/未记录；不得补造 sourceRef/evidenceId/证据时间，也不得用新建 backfill 决策冒充当时依据。**

---

## 六、显式绑定：decision → order

### 6.1 载体与归属

- `trade_order.decision_id varchar(40) NULL`（新列，索引 `(decision_id, account_id)`）；只有带 `decisionId` 的 `POST /trade/orders` 会写入；`PATCH /trade/orders/{id}` 不接受它（传则 1000），无改绑 API，无其它入口可写该列。
- 同一委托只有一个 `decision_id`，所以“一个委托只属于一个决策”由列语义保证；无需额外唯一表。`decision_id` 不设数据库外键（项目既有风格、跨模块可空），由创建时校验保证存在性。
- 旧委托 `decision_id=NULL`，不回填；即使 `strategy` 等于某决策 id 也不算。**不支持事后给已有/已成交委托补绑**（防止结果出来后挑关系）；错绑/漏绑只能撤销后按新决策重下，已成交的按“执行与闭环异常”处理。

### 6.2 创建委托时的校验（trade 事务内）

| 校验 | 失败（1000，不落单） |
|---|---|
| decisionId 非空 → 决策存在（读 `quant_decision`，`FOR UPDATE` 锁该行） | `量化决策不存在: …` |
| 决策 `status == CONFIRMED` | `决策不是 CONFIRMED（当前 …），不能关联委托` |
| `decision.account_id == 委托 accountId` | `账户与决策不一致` |
| 必须是 `executionPolicy=NEXT_OPEN`（DAY 与 portfolio 沿用 PHASE3-01 校验） | `关联决策的委托必须使用 executionPolicy=NEXT_OPEN` |
| `trade_order.tif = DAY`；`signalDate` 必填（既有 NEXT_OPEN 规则） | 沿用 PHASE3-01 文案 |
| BUY：`signalDate == decision.decision_date` | `BUY 委托的 signalDate 必须等于决策日 …` |
| SELL：`signalDate >= decision.decision_date` | `SELL 委托的 signalDate 不能早于决策日 …` |
| `code` 必须存在于该决策的 `quant_decision_item` | `标的不属于该决策: …` |
| BUY：该决策该 code 的**已占用数量** + 本次 qty ≤ plannedQty（占用口径见下） | `超出决策计划数量：已用 X，本次 Y，计划 Z` |
| SELL：该决策该 code 的 Σ(已关联 BUY 成交 qty) − Σ(已关联 SELL 已占用数量) ≥ 本次 qty（同一占用口径） | `SELL 数量超过该决策已买入成交数量：可卖 X，本次 Y` |
| `decisionId` 在 amend 中传入 | `decisionId 只能在创建委托时设置，不能改绑` |

说明（v1.1 修订，create/amend 共用）：**占用数量** = 对每条 linked order 按状态取 `CASE WHEN status IN ('NEW','PARTIALLY_FILLED','FILLED') THEN qty WHEN status IN ('CANCELLED','REJECTED','EXPIRED') THEN GREATEST(COALESCE(filled_qty,0),0) ELSE qty END`。部分成交后被撤销/拒绝/过期：**只有未成交部分释放**，已成交的 `filled_qty` 仍占额度（不会因撤单而低估）；active 订单仍按整笔 qty。`filled_qty > qty` 的数据视为不一致并阻断。BUY 数量按 items 计划封顶；SELL 只能卖该决策已实际买到的数量（不会做空），卖出侧同一占用口径。不改变现有 `portfolioRiskService.check` 的创建/改单/执行检查、资金/持仓/T+1/撮合，也照常要求 TRADE_ORDER。

### 6.3 改单、撤单、并发与迁移

- `amend` 改 qty 时对带 decision_id 的委托重新执行上述“数量 + 账户/方向”校验（排除自己旧值后加新值）；不通过不改单。改价不影响数量则无需重算 link。
- 并发创建两个都符合单次上限的委托可能合计超限：两事务都先对同一 `quant_decision` 行 `SELECT … FOR UPDATE`（放在读 items/算已用量之前），串行化；trade 事务提交后锁释放。SELL 的可用数量同理用该锁保护。
- `cancel`/`execute` 的既有状态机不变；已撤销/拒绝/过期的委托按**占用口径**只保留 `filled_qty`（未成交部分释放），不是整单从 SUM 排除；`execute` 结果里沿用既有字段。
- 委托列表/详情的查询投影新增 `decisionId`；`GET /trade/orders` 增加可选 `decisionId` 过滤（用于“该决策的委托”）。列表/详情其余不变。
- `ORDER_CREATED` 的 trade_ops_log detail 追加 `decisionId=…`；同时写一条 `audit_log`：`operation='DECISION_ORDER_BOUND'`、`entity_type='TRADE_ORDER'`、`entity_id=orderId`、detail 含 decisionId/accountId/code/side/qty/signalDate（≤500 字，超长截断）。trade_ops_log 仍按既有 `TradeOpsService.log` 写。

### 6.4 被否决的替代方案

| 方案 | 不采用原因 |
|---|---|
| 继续只用 `strategy=decisionId` | 无约束、可改、可多义；旧数据已经证明会“猜”；不满足显式绑定与唯一归属 |
| 另建 `quant_decision_order` link 表 | 写入在 quant、验证在 trade，得跨服务调用或双方事务；且要额外处理 pending/重复 link。单列 `trade_order.decision_id` 满足全部需求、可在同一事务校验 |
| 在 `trade_fill` 上再加 `decision_id` | 一个成交只属于其委托；重复存会漂移；经 order 唯一路径即可 |
| 提供事后绑定接口 | 允许结果出来后补 link，污染前瞻样本；A2 明确不做。 |

---

## 七、复盘 precheck、逐笔复盘与复盘审核

### 7.1 Precheck：把“不可复盘”说清楚

`GET /quant/decisions/{id}/review-precheck`（只读）与 `GET /quant/decisions/{id}` 内嵌 `reviewPrecheck` 返回同一结构（完整契约见详设 §4.8）。`state`：`NOT_READY` / `READY` / `REVIEWED` / `LEGACY_READ_ONLY`；`canReview` 仅 READY 为 true；`canCancel` 按 §4.3 条件。`blockers[]` 每项 `{code, message, nextStep, action}`（首个为主阻断）；`warnings[]` 不阻断。顶层 `formalEligible` 按 §4.4 计算（false 只说明不是正式样本资格，不阻断复盘）。**`CLOSED` 但无 review → `NOT_READY` + blocker `STATE_INCONSISTENT`（不是 `LEGACY_READ_ONLY`）；`LEGACY_READ_ONLY` 仅用于 `CLOSED` 且有 review 且无 snapshot 的旧数据。**

| 主阻断 code | 触发条件（按优先级） | nextStep 方向 / action |
|---|---|---|
| `NOT_CONFIRMED` | 状态 DRAFT | 先确认（手工需最小 memo）；action `CONFIRM_DECISION` |
| `MEMO_INCOMPLETE` | DRAFT 且 MANUAL 缺最小 memo | 打开“编辑决策说明书”；action `EDIT_MEMO` |
| `DECISION_CANCELLED` | 状态 CANCELLED | 已取消；新建决策；action `CREATE_DECISION` |
| `NO_LINKED_ORDERS` | CONFIRMED 且无 `decision_id` 委托 | 在委托表单填 decisionId、signalDate=决策日（若执行日已过则新建决策）；action `CREATE_LINKED_ORDER` 或 `CREATE_DECISION` |
| `ORDERS_PENDING_EXECUTION` | 任一 link 委托仍 NEW/PARTIALLY_FILLED（即使已有成交；无成交也适用） | 到执行日执行 `/trade/orders/execute`；action `OPEN_ORDERS` |
| `ORDERS_TERMINATED_NO_FILL` | 有 link 委托、无成交，全部已终态（撤销/拒绝/过期） | 该执行日没有成交，不能复盘；可新建决策；action `CREATE_DECISION` |
| `NO_BUY_FILL` | 有成交但 BUY 为 0（异常数据） | 检查关联委托/成交数据；action `VIEW_ORDERS` |
| `NOT_CLOSED` | 无 SELL，或任一股 BUY qty ≠ SELL qty | 按退出策略补挂 SELL（同 decisionId，数量不得超已买成交）；action `CREATE_LINKED_ORDER` |
| `LINK_INTEGRITY_ERROR` | 读到的关联委托/成交账户、方向等与决策不一致（理应被创建校验挡住） | 查证据/联系管理员，不自动修复；action `VIEW_EVIDENCE` |
| `STATE_INCONSISTENT` | 状态/复盘等内部数据不一致（如 CLOSED 却无 review） | 查证据/联系管理员，不自动修复；action `VIEW_EVIDENCE` |

- 状态判断不看“当前几点”，只看：决策状态、`trade_order.decision_id` 关联、`trade_fill` 实际成交、审计与查询结果。`ORDERS_PENDING_EXECUTION` 的日期展示用 `market_calendar` 的下一交易日；`today > 下一交易日` 时在 `NO_LINKED_ORDERS` 的 nextStep 提示“执行日已过”。（`today` 用 Asia/Shanghai `Clock`，可测。）
- 警告：`NON_FORMAL_SAMPLE`（任一 link 委托不是 NEXT_OPEN+MARKET；仍可复盘但标注“非正式评估样本”）、`HAS_CANCELLED_OR_REJECTED_ORDERS`、`PARTIAL_FILL_REMAINING_EXPIRED`、`NO_REVIEW_AUDIT`、`LEGACY_SNAPSHOT_MISSING`、`BACKFILL_NON_FORMAL`（backfill=true）、`NON_FORMAL_TEMPORAL`（dataCutoff 晚于决策日末）等。
- `counts` 含 linkedOrderCount、按状态计数、fillCount、buyQty/sellQty/openQty、buyAmount/sellAmount/fees、reviewCount、reviewAuditCount、plannedQty、boundBuyQty 等，供 FE 与运维查看。

**对旧个案的意义：** `QD-20261223224905901357` 不再在复盘按钮上得到 1000。precheck 返回 200、`state=NOT_READY`、`code=NO_LINKED_ORDERS`（其执行日已过 → nextStep 指向新建决策/或显式取消），`canReview=false`；FE 把它显示为“执行与闭环异常”，不显示“可复盘”。直接 `POST review` 也返回 `applied:false` 的 NOT_READY 结果而不是 1000。

### 7.2 逐笔复盘：只按 link、只写一次

- 取数：`trade_order WHERE decision_id = ? AND account_id = ?` → 其 `trade_fill`（经 order join），**不再**读 `strategy`。附带 `linkedOrderIds` / `linkedFillIds` 写进 `detail_json`；`orderCount/fillCount` 等字段保留，原逐股计算口径（buyAmount、fees、netPnl、netReturn、benchmark/excess、MAE/MFE、openGap、win、exitReason、followUp）不变。
- 复核同样的前置：状态不是 DRAFT/CANCELLED；precheck READY；全股数闭合；buy>0 且 sell>0。任一不满足 → 不抛异常，返回结构化 NOT_READY（见 D6）；输入格式错误（exitReason 非法、reviewDate 早于 decisionDate 等）仍 1000。
- **只写一次**：`quant_decision_review` 保留 `UNIQUE(decision_id)`；新代码不再 delete，不重算覆盖。已有 review 时 `POST review` 返回 `applied:false, outcome:'ALREADY_REVIEWED', review:<原记录>`；决策保持 CLOSED。如要补充判断，走 review-audit。
- 成功后写 review（`reviewed_by`、`created_at`、`detail_json` 加 linked ids/计算版本）、`decision.status='CLOSED'`、`audit_log DECISION_REVIEWED`。`reviewId=QRV-<id>` 保持。
- `GET detail` 的 `review` 与新写入的 review 字段向后兼容；`stats` 查询不变（仍一决策一条 review）。review 的 `exitReason` 等入参规则不变（默认 MANUAL）。

### 7.3 复盘审核（append-only）

`POST /quant/decisions/{id}/review-audits`（`QUANT_MANAGE` + `X-User-Name`）在已有 review 后追加一条 `quant_decision_review_audit`，`audit_no` 从 1 递增；`review_id` 必须等于当前（唯一）review。核心字段（完整契约见详设 §4.11）：

| 字段 | 取值 | 必填 / 校验 |
|---|---|---|
| `processVerdict` | `COMPLIANT` / `DEVIATION` / `UNKNOWN` | 必填；DEVIATION 时 `processNote` 必填 |
| `processNote` | 文字 | 1..1000（DEVIATION 必填；其他可空） |
| `judgmentVerdict` | `RIGHT` / `WRONG` / `MIXED` / `INCONCLUSIVE` | 必填；“对错”看是否被结果支持，不等于盈亏；**不**从 netPnl 自动判 |
| `judgmentBasis` | 文字，引用决策时假设与事后事实 | 必填 1..2000 |
| `attribution[]` | `{code:THESIS|DATA|EXECUTION|RISK_CONTROL|TIMING|MARKET_NOISE|PROCESS|OTHER|NONE, note}` | WRONG/MIXED 至少一条非 NONE；RIGHT 可 `NONE` |
| `sampleLimitations[]` | 文字数组 | 必填 ≥1 条（每条 ≤500）；可写“单一决策、不可外推” |
| `nextLessons[]` | 文字数组 | 必填 ≥1 条（每条 ≤500） |
| `evidenceRefs[]` | 可选字符串（如 fillId、snapshot 字段、memo 段） | ≤20 条，每条 ≤200 |
| `requestId` | 可选幂等键 | `UNIQUE(decision_id, request_id)`；**先查 requestId 再分配 auditNo**；用不含 auditNo 的 `request_hash` 比对：同内容重试返回原 audit（原 auditNo，idempotent=true），异 payload → 1000；content_hash 含 auditNo 不用于比较 |

- `auditNo` 由服务端分配；`content_hash` 覆盖本条内容用于复核；“无 update/delete API”是硬约束。可多次 POST 追加（各自 audit_no），最新一条为当前评价，UI 必须显示全部历史。
- 记录 operator/createdAt；`audit_log` 写 `DECISION_REVIEW_AUDITED`（含 auditId、auditNo、judgmentVerdict、processVerdict）。
- 不强制复核人与决策人/复盘人不同（A2 无四眼）；不改变决策状态、不自动触发评估。

---

## 八、Decision 360 全链证据

### 8.1 分组与出处

`GET /quant/decisions/{decisionId}/360`（只读，JWT）为一个聚合只读模型；不是新的事实来源，也不写任何表。顶层：`generatedAt`、`decisionId`、`legacy`、`formalEligible`、`decision`、`items`、`decisionDoc`、`execution`、`precheck`、`review`（可空，唯一 review）、`reviewAudits`、`timeline`、`legacyCompat`。

| 分组 | 内容 | 出处 |
|---|---|---|
| `decision` / `items` | 决策头（source、account、decisionDate、dataCutoff、status、totalBudget、ruleId nullable、runId nullable、experimentId、确认/取消留痕）与 items | `quant_decision` + `quant_decision_item`（按 ID） |
| `decisionDoc` | memo（版本/内容/hash/state）+ snapshot（universe/rule/metrics/factorTrace/candidates/constraints/calculation/sourceRefs/unknowns）；派生 `notSelected`、`contribution`；顶层 `missing[]` 与 `provenance` | `quant_decision_memo` 最新+FROZEN、`quant_decision_snapshot`；没有 → `null` + missing + legacy |
| `execution` | `linked` 标志、`orders[]`（含 decisionId、signalDate、executionPolicy、state、拒绝原因、其 `fills[]`）、`fills[]`、`vouchers[]`（trade_voucher_link → journal_entry 头，含借贷合计/状态）、`reconciliation[]`（计划 vs 已关联 vs 已成交）、`summary`、`ops[]`、`auditLog[]` | `trade_order WHERE decision_id=?` → `trade_fill` join → `trade_voucher_link` → `journal_entry`；`trade_ops_log`、`audit_log` 按 orderId/fillId/decisionId 显式键；**不使用 strategy** |
| `precheck` | §7.1 的结构化 precheck（同一服务生成） | 计算值 |
| `review` / `reviewAudits` | 唯一 review（可空，带 legacy 标注）+ 追加的审核（按 auditNo 升序） | `quant_decision_review` / `quant_decision_review_audit` |
| `timeline` | 按时间排序的派生事件：created → memo 版本/冻结 → confirmed → 委托/成交/凭证 → review → reviewAudits → cancelled；每项 `{at,type,refId,title,actor?}` 不含未给出的精确时间（缺为 null） | 上述行的时间戳；不是新表 |
| `legacyCompat` | 仅旧决策有：`snapshotMissing`、`strategyMatchedOrderIds`（只读提示）、`notice`；**不计入** `execution.orders`/summary，也不作为复盘依据 | `trade_order.strategy` 仅用于旧数据只读展示 |

- `execution.reconciliation[]` 按 code 给 `plannedQty / linkedBuyQty / filledBuyQty / linkedSellQty / filledSellQty / openQty / buyAmount / sellAmount / fees`，让“计划 vs 实际差异”一眼可见；未知/不可得为 null，不写 0。
- `decisionDoc` 每段用 `provenance` 标来源，`sourceRefs` 给出引用；FE 必须把“当时人写（memo）”“当时系统计算（snapshot）”“事后人工审核（reviewAudit）”分开展示，且显示“评分贡献≠盈亏贡献”。
- **缺失清单 `missing[]`**（例如 snapshot、memo、factorTrace、benchmark、auditLog）：每项 `{field, reason}`；接口不因为缺失而 1000（除非 decision 不存在）。

### 8.2 旧决策 360

- `legacy=true`：`decisionDoc.snapshot=null`、`memo=null`、顶层 `missing[]` 列出 `snapshot`/`memo` 等；`execution.linked=false`、`orders=[]`（因为无 decision_id）；`legacyCompat.strategyMatchedOrderCount/Ids` 仅展示旧 `strategy` 命中的数量（例如 `QD-20261223225038781576` 的 13 条）；`review.legacy=true`（若有）。
- 旧 `CLOSED` 且有 review 且无 snapshot → `state=LEGACY_READ_ONLY`、`canReview=false`，不抛错；`CLOSED` 但无 review → `NOT_READY` + `STATE_INCONSISTENT`（不是 LEGACY_READ_ONLY，见 §7.1）；对旧 CONFIRMED 无委托给 `NOT_READY/NO_LINKED_ORDERS` + `canCancel`。
- 旧明细字段仍可通过既有 `GET /quant/decisions/{id}` 读取；A2 不删除旧字段、不改旧行（除非用户在 §4.3 显式取消）。

---

## 九、数据模型与迁移（概要；完整 DDL 见详设 §2）

| 表 | 类型 | 关键列/约束 |
|---|---|---|
| `quant_decision` | ALTER | +`source`(default 'RULE')、`experiment_id`、`confirmed_by/at`、`cancelled_by/at`、`cancel_reason`、`backfill`、`backfill_reason`；`rule_id/rule_version/run_id` 改可空；不改/回填旧值 |
| `quant_decision_snapshot` | 新 | `decision_id` PK；`schema_version`、`capture_stage`、`data_cutoff`、`universe_json`、`rule_json`、`metrics_json`、`metrics_definition_complete`、`factor_trace_json`、`candidates_json`、`constraints_json`、`calculation_json`、`source_refs_json`、`unknowns_json`、`snapshot_hash`、`created_by/at`、`frozen_at` |
| `quant_decision_memo` | 新 | `memo_id` PK；`decision_id`、`memo_version`、`state`(DRAFT/FROZEN)、`content_json`、`content_hash`、`created_by/at`、`frozen_by/at`；`UNIQUE(decision_id, memo_version)` |
| `quant_decision_review` | ALTER（最小） | +`reviewed_by`、`input_digest`（detail 证据 hash 可放 detail；列可空）；保留 `UNIQUE(decision_id)`；不存多轮、不改旧字段 |
| `quant_decision_review_audit` | 新 | `audit_id` PK；`decision_id`、`review_id`、`audit_no`、`process_verdict/process_note`、`judgment_verdict/judgment_basis`、`attribution_json`、`sample_limitations_json`、`next_lessons_json`、`evidence_refs_json`、`request_id`、`operator`、`created_at`、`content_hash`；`UNIQUE(decision_id,audit_no)`、`UNIQUE(decision_id,request_id)` |
| `trade_order` | ALTER | +`decision_id` varchar(40) NULL；索引 `(decision_id, account_id)`；不设 FK、不回填 |

- 迁移 `file/phase43_decision_closure.sql`：`USE hakira_ledger;`（db-init 会按 schema 替换）；information_schema 判列/判索引 + 幂等 DDL；新表 `CREATE TABLE IF NOT EXISTS`；**没有 UPDATE 回填**。登记 `scripts/db-init.sh`（phase42 后）与 `docs/conventions/目录约定.md`（Lead 负责）。
- 不使用触发器/存储过程做业务校验（服务层校验；数据库只做 PK/UNIQUE/NOT NULL/索引）。
- 回退：新增列/表可留；代码回退到旧版会重新走 deleteReview（会删新 review）与 strategy 关系，因此**回退只允许在未发生新写入的窗口**或只读降级；文档明确写此限制。迁移本身没有破坏性 DROP。

---

## 十、API 概要（经 gateway 9000；完整契约见详设 §4）

| 方法与路径 | 变更 | 权限 | 用途 |
|---|---|---|---|
| `POST /quant/decisions` | 改 | QUANT_MANAGE + X-User-Name | RULE 创建；新增 experimentId/backfill/backfillReason（非回溯 run.tradeDate 须 today）；同时生成 snapshot（memo 可选）；响应多 source 等字段 |
| `POST /quant/decisions/manual` | 新 | QUANT_MANAGE + X-User-Name | 手工决策创建（items、可选 memo、sourceRefs、experimentId） |
| `PUT /quant/decisions/{id}/memo` | 新 | QUANT_MANAGE + X-User-Name | DRAFT 决策说明书（仅 DRAFT；新版本追加） |
| `POST /quant/decisions/{id}/confirm` | 改语义 | QUANT_MANAGE + X-User-Name | 冻结 memo/snapshot；手工校验最小 memo；写确认留痕 |
| `POST /quant/decisions/{id}/cancel` | 改语义 | QUANT_MANAGE + X-User-Name | DRAFT 取消；CONFIRMED 无关联无复盘可带 reason 取消 |
| `POST /quant/decisions/{id}/review` | 改语义 | QUANT_MANAGE + X-User-Name | 仅按 link 取成交；只写一次；未就绪返回结构化 outcome（200/resultCode0） |
| `GET /quant/decisions/{id}/review-precheck` | 新 | 登录（JWT） | 复盘前置状态、blockers/nextStep/action |
| `POST /quant/decisions/{id}/review-audits` | 新 | QUANT_MANAGE + X-User-Name | 追加复盘审核（append-only） |
| `GET /quant/decisions/{id}/360` | 新 | 登录（JWT） | Decision 360 聚合只读 |
| `GET /quant/decisions/attention` | 新 | 登录（JWT） | FE-6 今日决策台待确认/待执行/异常/待复盘卡片 |
| `GET /quant/decisions` | 改 | 登录（JWT） | 增加可选 `source` 过滤；返回新字段（ruleId 可 null） |
| `GET /quant/decisions/{id}` | 改 | 登录（JWT） | 仍 `{decision, items, review}`，追加 `memo`、`reviewPrecheck`、`legacy` 等顶层字段 |
| `GET /quant/decisions/stats` | 不改语义 | 登录（JWT） | 统计口径不变（review 仍唯一） |
| `POST /trade/orders` | 改 | TRADE_ORDER | 新增可选 `decisionId`；校验并写 `trade_order.decision_id` |
| `GET /trade/orders`、`GET /trade/orders/{id}` | 改 | 登录（JWT） | 响应多 `decisionId`；列表增加可选 `decisionId` 过滤 |

- 错误约定沿用：业务错误 `Result.resultCode=1/errorCode=1000` 带明确 `errorInfo`；成功 `resultCode=0`。所有新增/修改的写接口仍校验 `X-User-Roles` 的 `QUANT_MANAGE`（或 trade 的 `TRADE_ORDER`）且要求非空 `X-User-Name`（缺失 = 1000）。网关负责注入这些头。
- **不新增权限码/RBAC 迁移**；`QUANT_VIEW`/`QUANT_MANAGE`/`TRADE_ORDER` 沿用。读接口与现状一致（JWT 即可）；如需更细授权留待后续。
- `API-DOCUMENT.md` / OpenAPI / 前端类型生成由 Lead/Kimi 在实现时按本设计更新；本轮不改。

---

## 十一、权限、审计与不变量

### 11.1 权限矩阵

| 动作 | 需要 | 说明 |
|---|---|---|
| 读 decisions/detail/precheck/360/attention/stats | 已登录（经网关 JWT） | 与现状一致；不新增权限 |
| 创建 RULE/MANUAL、PUT memo、confirm、cancel、review、review-audits | `QUANT_MANAGE` + 非空 `X-User-Name` | 若无 `QUANT_MANAGE` 返回 1000；缺操作人 1000；写失败无部分写入（事务） |
| 创建带 decisionId 的委托 | `TRADE_ORDER` | 仍走 trade 现有权限与 portfolio 风控；不需要 QUANT_MANAGE |
| 读委托/成交/凭证 | 现状权限 | 不改变 |

### 11.2 审计

- `audit_log`（quant 写）新增 operation：`DECISION_CREATED`、`DECISION_MEMO_SAVED`、`DECISION_CONFIRMED`、`DECISION_CANCELLED`、`DECISION_REVIEWED`、`DECISION_REVIEW_AUDITED`；entity_type=`QUANT_DECISION`，entity_id=decisionId；detail 为短 JSON（≤500，超长截断），含关键 id/状态/来源/哈希前 12 位等。
- trade：`ORDER_CREATED` 的 ops detail 追加 `decisionId`；带 decisionId 时写 `audit_log` `DECISION_ORDER_BOUND`（entity_type=`TRADE_ORDER`，entity_id=orderId）。既有 `ORDER_FILLED`/凭证/链不变。
- 操作人来自 `X-User-Name`；不从请求 body 取。审计失败使事务回滚（同事务插入）。

### 11.3 不变量（实现测试必须覆盖）

1. `decision.source ∈ {RULE,MANUAL}` 且创建后不变；RULE 必须有 `rule_id/rule_version/run_id`（迁移后旧行仍满足）；MANUAL 这三列为 NULL。
2. 确认前 DRAFT；确认需 snapshot 存在（新决策创建时已有；旧 DRAFT 补建）；MANUAL 须满足最小 memo；确认后 `confirmed_by/at` 非空、snapshot.frozen_at 非空、最新 memo= FROZEN（如有）。
3. 确认后任何 memo 写入/新版本被拒；已冻结 memo/内容 hash 不变；无 items/预算等编辑 API。
4. `trade_order.decision_id` 只能由 `POST /trade/orders` 写入；`amend`/`cancel`/`execute` 均不改变它；不存在 `decision_id` 指向不存在决策的委托（在应用层保证）。
5. 同一 decision+code 的 BUY 有效委托合计 qty ≤ plannedQty；SELL 有效委托合计 ≤ 已关联 BUY 成交 qty；一个委托只出现于一个决策的 `execution.orders`。
6. review 只来自 `decision_id` 对应委托的 fills；不读 `strategy`；一个决策最多一条 review；存在后不再被写/删。
7. review_audit 的 `(decision_id,audit_no)` 单调递增、`request_id` 幂等；无 update/delete API。
8. 旧行（迁移前）除 `source` 默认值外不改；旧 review 存在且 `strategy` 命中不进入新 link；旧决策 360/precheck 不抛 1000。
9. 读接口不产生写；所有“下一步”只是提示，不自动确认/建单/执行/复盘。
10. 新代码不再调用 `deleteReview`；`quant_decision_review` 的 `UNIQUE(decision_id)` 保留。
11. 时间真实性（v1.1/v1.2）：非回溯 MANUAL 只能 `decisionDate==today`、非回溯 RULE 只能 `run.tradeDate==today`；历史 MANUAL/RULE 必须 `backfill=true`+reason（`backfill=1`、`captureStage=BACKFILL`、`formalEligible=false`）；正式资格要求 `dataCutoff <= decisionDate 23:59:59` 且 `captureStage=CREATE`；`sourceRefs` 的 `capturedAt`（公告 first_fetched_at / 告警 first_seen_at）≤ `min(dataCutoff, decisionDate 23:59:59)`；无当时记录不得造证。

### 11.4 并发与幂等

- 创建委托对决策行 `FOR UPDATE`（含改单数量校验）；**`PUT memo` 与 confirm/cancel/review/audit 都先锁决策行**（confirm 在锁后重读最新 memo 再校验/冻结）；DDL 的 UNIQUE 作为最后防线；`memo_version` 只能在锁内分配。
- `review` 重复调用：返回 ALREADY_REVIEWED（不写）；`review-audits` 支持 `requestId` 幂等；提交请求由 FE 生成 UUID，网络重试安全。无 requestId 的重复 audit 会产生新 audit_no（append-only 语义）。
- 单次事务失败全部回滚，无半成品。

---

## 十二、FE-5 / FE-6 契约

### 12.1 FE-5（Kimi 实现；本阶段给契约）

1. **手工决策入口**（研究/决策页）：按钮“新建手工决策”（`QUANT_MANAGE` 才可用）→ 表单：accountId、decisionDate（交易日可从日历/服务端校验）、dataCutoff（默认 decisionDate 15:00，显示最小约束）、totalBudget、exitPolicy、items（code/名称、plannedQty 或 targetWeight 二选一；显示参考价/预计金额）、decision memo（最小必填 question/thesis/evidence/invalidation；可折叠的 assumptions/alternatives/risks）、可选 sourceRefs（从公告/告警上下文预填，只读显示；只接受 capturedAt≤min(cutoff,决策日末) 的来源）。DRAFT 可先保存；decisionDate 默认 today，非回溯不能选历史日期；历史日期需勾选“回溯补录”并填 backfillReason（标 backfill/formalEligible=false，不进入正式样本）；确认按钮根据服务端 precheck/最小校验启用，失败显示后端的缺项清单。
2. **决策说明书编辑**：DRAFT 才能保存；保存时显示会生成新 `memoVersion`；确认时提示“冻结后不可修改”。确认后字段全为只读，空字段显示“未记录（未知）”，不生成占位文字。
3. **决策列表/详情**：列表新增“来源”标签（RULE/MANUAL）；`ruleId` 等允许空显示 `--`；详情保留旧布局 + 新增「决策说明书 / 执行证据 / 复盘审核与启发」三区（360 的区块）；未 build 前可用既有 detail 的 `memo/reviewPrecheck` 显示；**从运行创建 RULE（现有入口）**：显示 run.tradeDate 与 today，非今日 run 必须勾选“回溯补录”并填 backfillReason，否则禁用提交/后端 1000；回显 backfill/formalEligible=false 并标“回溯·非正式”。
4. **复盘 precheck 驱动 UI**：以 `reviewPrecheck` 为准，不可复盘时禁用“复盘”并展示“执行与闭环异常”面板（blocker.message + nextStep + action 按钮）；对 `NO_LINKED_ORDERS` 提供“去创建关联委托”（带入 decisionId/account/决策日）；对 `ORDERS_PENDING_EXECUTION` 指向委托执行；对 `NOT_CLOSED` 指向创建带同一 decisionId 的卖出委托。绝不把所有 CONFIRMED 都显示“可复盘”。
5. **委托表单**：从决策进入时只读显示 `decisionId` 并预填 accountId / signalDate=decisionDate（BUY）；提交 body 带 `decisionId`；SELL 时 signalDate 由用户选且 ≥ 决策日（提示）；`executionPolicy=NEXT_OPEN`、`tif=DAY`、portfolio 沿用 A1 控件。原“strategy=decisionId”提示删除或改为“仅历史兼容字段，不构成关联”。列表/详情显示关联决策并可跳 360。
6. **复盘提交**：调用 `POST review` 后用新返回的 `outcome`：`REVIEWED` 显示成功并切到复盘区；`NOT_READY` 展示 precheck 面板（不弹“系统错误”）；`ALREADY_REVIEWED` 表示已有复盘，跳转查看并提示“如需补充请追加复盘审核”。（review 的唯一键天然幂等，不需要 requestId；复盘审核表单的 requestId 由 FE 生成。）
7. **复盘审核表单**（复盘存在后）：流程合规 radio + 说明（DEVIATION 必填）、判断对错 + 依据（必填）、错误归因多选（WRONG/MIXED 至少一项非 NONE）、样本限制（至少一条）、下一次启发（至少一条）、可选证据引用；提交即追加，下方显示全部历史 `reviewAudits`；无编辑/删除按钮。
8. **Decision 360**：三块固定顺序：①决策说明书（memo、snapshot、因子 trace；每段标来源；缺项显示未知；`legacy` 提示“该决策创建于说明书冻结上线前，未冻结；不能补写”）；②执行证据（订单/成交/凭证链接/操作记录/计划 vs 实际；旧策略命中仅在 legacyCompat 区、标“非关联依据”）；③复盘审核与启发（复用现有盈亏/MAE/MFE + 审核历史）。页面提供从 ids 跳转既有订单/凭证证据页。
9. **权限与错误**：沿用 `canManage`（QUANT_MANAGE）与 trade 权限；写按钮禁用并说明；所有 `resultCode=1` 展示 `errorInfo`；未知/空态/loading/错误重试按既有组件规范。
10. **前端类型/契约**：实现后 typegen；`ruleId/ruleVersion/runId` 改可空类型；新增 API 运行时适配 `expectRecord` 等按现有 `src/api/quant.ts` 模式；不手改生成类型。

### 12.2 FE-6 今日决策台

- 消费 `GET /quant/decisions/attention`（只读），不新增决策页面：卡片沿用 FE-6 统一模型 `id/type/severity/title/status/occurredAt/dataAsOf/subjectRef/actions`，`subjectRef={type:'QUANT_DECISION', id:decisionId}`；点击进入 FE-5 的决策详情/360。
- 卡片类型：`DECISION_PENDING_CONFIRM`（DRAFT）、`DECISION_PENDING_EXECUTION`（委托待执行）、`DECISION_CLOSURE_EXCEPTION`（无关联/未执行/未闭环/待复盘等）、`DECISION_READY_TO_REVIEW`（全平待复盘）。类型与 severity/title/status 字段参考详设 §4.12。
- “无关联委托”卡片必须显示“执行与闭环异常”+ nextStep，不能出现“去复盘”；“待确认/待执行”卡片只展示信息 + 进入决策详情，不在卡片直接下单。

### 12.3 展示规则（两页共用）

- 事实（快照/成交/凭证）、计算（contribution/derived）、人写（memo）、事后评价（reviewAudit）必须可见地区分；不把“评分贡献”说成“盈亏贡献”；不把“判断正确”等同于盈利。
- 未知不写 0、不写“--”代替“未知”：用明确的“未记录（未知）”；空数组也标明“未记录”。金额/日期用既有 `MoneyText`/`formatDateTime`；状态用 `StatusTag`。
- 回溯决策在列表/360 标“回溯·非正式样本”；`formalEligible=false` 必须可见，不能显示为正式样本；无当时记录（招商银行临时对照）显示未知，不生成 sourceRef/evidenceId，也不能靠 backfill 补造。

---

## 十三、验收标准（AC-01～AC-20；逐项命令见详设 §10）

| # | 验收点 | 验证方式（摘要） |
|---|---|---|
| AC-01 | 迁移幂等、旧数据原样可读；220 条旧委托 decision_id 为 NULL，旧 1 条 review 仍在；旧 `strategy` 无回填；新列/新表存在 | 迁移跑两次；SELECT 行数/旧字段与 golden 对比；旧 detail/list 200 |
| AC-02 | RULE 既有链不回退：从 run 创建→确认（冻结）→带 decisionId 的委托→REVIEW→360；source=RULE、rule 字段保留、snapshot hash 存在 | API/单测；RULE 新数据夹具；stats 不变 |
| AC-03 | MANUAL 可建 DRAFT（source=MANUAL，rule_* 为 NULL，experimentId 持久化）；满足最小 memo 可确认；DRAFT 可取消；CONFIRMED 无委托可带 reason 取消，有委托后拒 | API/单测覆盖字段与状态 |
| AC-04 | 手工确认前最小 memo 校验：question/thesis/evidence≥1/invalidation≥1 缺失→1000 列缺项；只存 DRAFT 可通过；可选字段缺省显示“未记录（未知）”，不补写 | 单测 + 只读 360 缺失清单 |
| AC-05 | 快照冻结：RULE snapshot 含 rule/version/items、metrics、每只 factorTrace 原始值/百分位/贡献公式与舍入注记、candidates 未选原因、constraints/calculation、dataCutoff；规则版本不匹配→missing 不冒充；规则/指标后续改动不改快照 | Builder 单测 + 快照 hash + 修改后重读 |
| AC-06 | 说明书不可变：确认后 PUT memo、改 items、重复 confirm 等被拒；DRAFT 版本号递增；冻结的 hash/state 不变；新旧 hash 稳定性 | 单测/API |
| AC-07 | 绑定校验：无/错 decisionId、DRAFT、账户不符、code 不在 items、direction/qty 不合法、signalDate 不符、非 NEXT_OPEN、legacy → 1000 且不落单；合法 BUY/SELL 写入 decision_id；decisionId 不可在 amend 中改；旧委托不回填/无改绑 | 单测 + dev 合成写入（经授权） |
| AC-08 | 数量上限（占用口径）：BUY 累计不超 plannedQty；SELL 不超已买成交；改单重新校验；并发不超卖（锁）；`EXPIRED` 部分成交按 filled 占用；不重复下单 | 单测/Mockito + SQL 断言 + 并发用例 |
| AC-09 | 复盘只认 link：`strategy=decisionId` 但 decision_id=NULL 不计入；review 的 orders/fills 来自 join；结果与手算一致；无 link 不猜 | 单测 + dev 旧策略数据只读反证 |
| AC-10 | Precheck 全状态：DRAFT/NOT_CONFIRMED、NO_LINKED_ORDERS、ORDERS_PENDING_EXECUTION、ORDERS_TERMINATED_NO_FILL、NOT_CLOSED、READY、REVIEWED、LEGACY_READ_ONLY、CLOSED 无 review→STATE_INCONSISTENT；formalEligible 正确；blocker code/nextStep/action 正确；`QD-20261223224905901357` 返回 200 + NOT_READY，且 canReview=false（绝不 1000） | 单测 + dev 只读 smoke |
| AC-11 | Review 只写一次：READY 才写；再 POST 返回 ALREADY_REVIEWED 不覆盖原 review；CLOSED；NOT_READY 返回 applied=false/resultCode=0 无写入；参数错误仍 1000 | 单测 + dev 写入（授权） |
| AC-12 | 复盘审核 append-only：成功追加 audit_no=1,2；无 update/delete；流程合规/DEVIATION 必填说明、判断/依据、归因（WRONG/MIXED 非 NONE）、样本限制、启发等校验；requestId 幂等；读取全部历史 | 单测 + API |
| AC-13 | Decision 360：全部区块完整且只由显式 ID 拼装；标准字段给出；缺失/未知为 null+missing；旧决策 legacy=true 且无快照不伪造；旧 strategy 命中仅在 legacyCompat；贡献说明 | 单测 + dev 只读 360（新旧决策） |
| AC-14 | 来源引用：合法 ANNOUNCEMENT/ALERT 校验存在并冻结摘要；不存在 1000；可选；B2 公告/告警“创建人工决策草稿”仅带引用进入手工表单，不自动建决策 | 单测 + 只读 360 |
| AC-15 | 权限与审计：无 QUANT_MANAGE/缺 X-User-Name 写被拒；无 TRADE_ORDER 建单被拒；audit_log 有新 operation 记录；ops detail 带 decisionId；读不写；审计条数与操作一致 | 单测 + API（直连 9045 带/缺头） |
| AC-16 | FE-5 契约：手工表单、最小 memo 校验、precheck 驱动禁用/异常面板/下一步、360 三块与来源标签、未知展示、评分贡献≠盈亏贡献、无策略关联提示；实现后 typecheck/unit/build/E2E 只读回归 | Kimi 实现 + FE 测试；本设计给契约，未实现前不声称通过 |
| AC-17 | FE-6 attention：返回四类卡片（含旧 CONFIRMED 无委托进入 CLOSURE_EXCEPTION、subjectRef/nextStep/action 正确、无“可复盘”动作）；counts 真实；不新增页面壳 | 只读 API 单测/契约交付 |
| AC-18 | 回归/门禁：quant 新单测 + trade 新单测 + 既有单测通过；ci-local（含 trade 测试建议）、doc-lint（INDEX 由 Lead 登记）、docker healthcheck 全绿（若环境）；无新增容器/Kafka 主题/Flink 作业；未改历史凭证/链/旧表数据 | 命令结果记录；实现后测试报告另出 |
| AC-19 | 部分成交后撤销/拒绝/过期：占用只保留 filled_qty（未成交释放），再次下单/改单不超 plannedQty/BUY 成交上限；EXPIRED 部分成交同口径；create/amend 共用同一 CASE；filled_qty>qty 阻断 | 单测 + SQL 断言 + 授权写/并发用例 |
| AC-20 | 历史补录不得伪装当时依据：非回溯 MANUAL decisionDate≠today 或非回溯 RULE run.tradeDate≠today→1000；历史 MANUAL/RULE backfill=true+reason→backfill=1、captureStage=BACKFILL、formalEligible=false；dataCutoff>决策日末→formalEligible=false；sourceRefs capturedAt>min(cutoff,决策日末)→1000；无当时记录（招商银行临时对照）显示 unknown，不造 sourceRef/evidenceId，backfill 不进入正式样本；3-09 只接受 formalEligible=true | 单测 + 只读 360/写授权 smoke |

**设计期验证状态：全部 AC 均为未验（尚未实现）。** AC-16/17 待 Kimi FE 实现；AC-08 的并发/真库、AC-01 迁移、AC-05 快照、AC-19/20 等也只是验证计划；不得在评审中标记 PASS。

---

## 十四、风险、限制与未决

| 风险/限制 | 缓解 / 说明 |
|---|---|
| 旧规则版本定义已被覆盖，真实“当时规则版本”不可恢复 | 决策时 snapshot 抄录当时 rule/items；不匹配就 missing；旧决策标 legacy，不重算、不伪造。后续若要历史规则版本，需另立设计。 |
| 贡献基于已舍入 percentile，与 score 有分位尾差 | 快照注明舍入与来源，不反改 score；UI 显示“评分贡献”。 |
| 只支持创建时绑定，不能补绑 | 符合“不事后编理由”；漏绑/错绑当执行异常处理（取消重下/新建决策），不做回填。 |
| 只写一次 review 无法修正数值计算错误 | 计算由代码修复/新版本；旧 review 不改写；追加 review audit 说明问题。若未来需多轮，需另立设计并慎重兼容 stats。 |
| 依赖 `X-User-Name` 强制后，直连/旧脚本无头会失败 | 网关会注入；文档写明直连测试需显式 header；实现时对错误给出清晰 1000 文案。不改变读接口。 |
| 手工确认/CONFIRMED 取消会改变旧行 status | 只由显式用户写触发，有 reason/审计；迁移不动旧行。默认仍只读。 |
| 并发/锁跨域（trade 锁 quant 决策行） | 同一 MySQL 短事务，仅创建/改单/确认/取消路径；放在风险试算前/后明确次序，限时长；失败回滚。需在实现评审确认锁顺序（trade→quant，quant 不反向锁 trade 行）。 |
| 数据源/行情异常（无 close） | 创建即 1000 并指出 code/日期，不编造价；复盘 benchmark 缺失保持 null（旧口径）。 |
| 评估样本仍不足以说明策略有效 | A2 不做统计结论（3-09）；不做自动确认。 |
| 历史日期补录被当成“当时证据” | v1.1/v1.2 写死：非回溯 MANUAL 只能 today、非回溯 RULE 只能 run.tradeDate==today；历史数据必须 backfill=true+原因→captureStage=BACKFILL/formalEligible=false；sourceRefs capturedAt≤min(cutoff,决策日末)；无记录不造证（招商银行示例）；3-09 正式评估只接受 formalEligible=true（无 RULE replay 例外）。 |

**待 Lead/用户确认（不阻塞评审；未回复按本设计默认）：**
1. `experiment_id` 在 A2 只存不校验（3-08 再补）是否接受？
2. 是否同意 A2 不新增权限、不做复核第二人/四眼（复盘审核允许同一人）？
3. 是否同意 CONFIRMED 且从未有任何关联委托、无 review 时允许带 reason 取消（含旧 `QD-20261223224905901357`）？
4. 是否同意“只支持创建委托时带 decisionId，不提供事后绑定/改绑”？（本设计的硬决定，来防事后挑样本）
5. 是否同意最小 memo 为 question+thesis+evidence≥1+invalidation≥1，alternatives/assumptions 可空但显示未知？
6. FE-6 是否用 `GET /quant/decisions/attention` 接入今日决策台（FE 壳与最终字段由 Kimi 按统一卡片协议实现）？

---

## 十五、实施顺序（概要；细节见详设 §11）

1. `phase43_decision_closure.sql`（幂等）+ mapper 增列/新表；旧数据只读回归；
2. 快照 builder、memo 版本、manual create、confirm/cancel 冻结；单测；
3. trade `decision_id` + 校验/锁/amend；trade 单测；
4. precheck、review 改 link + 只写一次 + ALREADY_REVIEWED、review audit；单测；
5. 360、attention；旧数据 legacy 验证；
6. API-DOCUMENT/OpenAPI/typegen/FE-5 契约收口（Lead/Kimi）；测试报告（Lead）；门禁。

## 变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版：PHASE3-06 A2 总体设计（手工决策、source/experiment、决策说明书与冻结快照、显式委托绑定、precheck、逐笔复盘只写一次 + 复盘审核 append-only、Decision 360、旧数据兼容、FE-5/FE-6 契约、AC-01~18） |
| v1.1 | 2026-12-27 | 按 Lead 独立评审 v1.0 REQUEST_CHANGES 修订：① 占用数量（部分成交的 CANCELLED/REJECTED/EXPIRED 只计 filled_qty，未成交释放；create/amend 共用；新增 AC-19）；② PUT memo 与 confirm/cancel 同用 decision 行 FOR UPDATE，confirm 锁后重读最新 memo；③ review-audit 幂等改用不含 auditNo 的 request_hash，先查 requestId 再分配 auditNo（并发唯一键重读）；④ 时间真实性：MANUAL 非回溯仅允许今天、历史日期须显式 backfill+原因→captureStage=BACKFILL、formalEligible 与 sourceRefs capturedAt 校验、招商银行无记录不造证（新增 AC-20）；另统一 provenance 枚举、CLOSED 无 review→STATE_INCONSISTENT、metrics definitionComplete/unknown 声明、AC-16/17 FE 与 AC-08 并发标未验。 |
| v1.2 | 2026-12-27 | Lead focused 复核：非回溯 RULE 仅允许 `run.tradeDate==today`；历史 run 必须显式 `backfill=true`+reason → `decision.backfill=1`、`snapshot.captureStage=BACKFILL`、`formalEligible=false`（复用 backfill 字段，不设 RULE replay 例外）；3-09 只接受 `formalEligible=true`；AC-20 增 RULE 历史 run 用例。 |
