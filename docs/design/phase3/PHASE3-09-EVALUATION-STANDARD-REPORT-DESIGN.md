# PHASE3-09 评估标准与评估报告（R3）— 设计文档

> **文档 ID：** DOC-PHASE3-09-DESIGN  
> **版本：** v1.1 · 2026-12-27  
> **阶段：** PHASE3-09 · 评估标准与评估报告（R3）  
> **状态：** 📝 设计中（v1.1 按 Lead 独立 review 修订；未实现）  
> **维护人：** hakira  
> **模块：** hakira-ledger-quant（评估报告 / 样本口径 / 人工 vs 规则公平对照 API）· `file/phase46_evaluation_report.sql`（拟）· FE-7（Kimi）  
> **上游：** [第三期阶段步骤与排期 — 设计](THIRD-PHASE-STAGE-PLAN-DESIGN.md) · [第三期 量化研究分析与大数据平台 — 总体设计](QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md) · [PHASE3-06 决策闭环 2.0 — 设计](PHASE3-06-DECISION-CLOSURE-2.0-DESIGN.md) · [PHASE3-08 因子验证、策略回测与实验预登记 — 设计](PHASE3-08-FACTOR-VALIDATION-BACKTEST-EXPERIMENT-DESIGN.md)  
> **关联：** [PHASE3-09 详细设计](../../detailed-design/phase3/PHASE3-09-EVALUATION-STANDARD-REPORT-DETAILED-DESIGN.md) · [PHASE3-06 详细设计](../../detailed-design/phase3/PHASE3-06-DECISION-CLOSURE-2.0-DETAILED-DESIGN.md) · [PHASE3-08 详细设计](../../detailed-design/phase3/PHASE3-08-FACTOR-VALIDATION-BACKTEST-EXPERIMENT-DETAILED-DESIGN.md) · [FE-7 研究与实验工作台 — 设计](../../frontend/design/FE-7-RESEARCH-EXPERIMENT-WORKBENCH-DESIGN.md) · [FE-7 详细设计](../../frontend/detailed-design/FE-7-RESEARCH-EXPERIMENT-WORKBENCH-DETAILED-DESIGN.md) · [ARCHITECTURE](../ARCHITECTURE.md) · [ROADMAP](../../requirements/ROADMAP.md) · [INDEX](../../INDEX.md)  
>
> **本轮约束：** 只新增本设计与对应详细设计两份文档；不改 INDEX / ARCHITECTURE / ROADMAP / API-DOCUMENT / 代码 / 旧数据，不 commit。DDL、类名、接口路径、SQL 文件名、枚举名均为实现建议，实际以实现评审与 Lead 最终分配为准；实现须待评审通过和 Lead 开工确认。
>
> **设计基线（2026-12-27 只读核查 dev + 仓库）：** phase43/45 已落 dev；`quant_experiment` 1（EXP-20261227-ac066181，窗口 2026-12-21～12-25、registeredAt 2026-12-27 21:55:47.894、EXCESS_RETURN / >=0、minSamples=30、default exclusionRules、stopIfDrawdownExceeds=0.2）、`quant_backtest_run` 1、`quant_research_report` 2、`quant_decision` 2（均为旧行：experiment_id NULL、confirmed_at NULL、snapshot 0 行、memo 0 行）、`quant_decision_review` 1、`quant_decision_review_audit` 0、`trade_order.decision_id` 非空 0 行；`quant_evaluation_report` 尚不存在。`market_index_bar` 8 指数（000300 等）、`market_calendar` 覆盖至 2026-12-31（2026-12-28 为交易日）。以上为设计依据，不是验收阈值。
>
> **关键事实：** 当前 dev 没有任何关联到实验的决策 → 现在只能产出 `EXPLORATORY`（sampleCount=0）；不得把 W14 收口理解为必须有正式报告。阶段计划明确：W20 前样本不足属于正常，不足以判「策略有效」不视为失败。
>
> **v1.1 修订（2026-12-27，按 Lead 独立 review 5 blocking + 非阻断）：** ① as-of 订单状态规则：不直接用当前 trade_order.status，按 updated_at、as-of fills、trade_ops_log（ORDER_CANCELLED/ORDER_EXECUTED）派生；as-of 订单集合加 create_time≤asOfEnd；② comparison.groups 增加按 source 的完整 counts（含 excluded/nonFormal/open/noTrade/cancelled），sampleCount=counts.sampleCount，RULE+MANUAL=报告 counts；③ observations 覆盖全部 15 个指标 key，明确 winRate/profitFactor 的 n=reviewedCount、无亏损 PF=null 仍 n=reviewedCount、READY+INCONCLUSIVE；④ 基准 valid close 同时检查 c0≤0 与 c1≤0；⑤ F-03 增加 frozen_at≤asOfEnd（SNAPSHOT_FROZEN_AFTER_ASOF）。另：AC-20 asOf 可执行时间/Clock 说明、checks 可验证依据、3-06 confirm 跨日测试、review.benchmark_return 对齐说明。

---

## 0. 摘要与关键决定

**PHASE3-09 只做一件事：用预登记实验中**冻结**的 `primaryMetric` / `successCriteria` / `minSamples` / `window` / `exclusionRules` / `stoppingRules`，对**已到评价时点的决策周期**做诚实、可追溯的汇总，产出一份不可变的评估报告；样本不足时只能 EXPLORATORY，绝不宣称「策略有效」。**

```text
PHASE3-08 quant_experiment（REGISTERED，冻结）
        │  decision.experiment_id（3-06 已关联；decision_date ≥ DATE(registered_at)）
        ▼
PHASE3-06 决策周期（quant_decision → trade_order.decision_id → trade_fill → review / review_audit）
        │  仅取 ≤ asOfDate 的事实；到评价时点（due）的决策周期进入样本分母
        ▼
PHASE3-09 EvaluationReportService（quant Java 同步计算，无 Spark/新容器）
        ├─ 样本记账：frame → due → sampleCount → excluded → nonFormal → formalSampleCount → reviewedCount
        ├─ 指标：EVAL_STD_V1（netReturn / benchmarkReturn / excessReturn / winRate / profitFactor / maxDrawdown / avgMae / avgMfe / fees / turnover …）
        ├─ 门槛与结论：WINDOW_OPEN / INSUFFICIENT_* → EXPLORATORY；READY → FORMAL verdict
        ├─ 停止规则（3-08 冻结，3-09 解释）
        └─ 人工 vs 规则公平对照（描述性，不给 verdict）
        ▼
quant_evaluation_report（不可变，reportHash）+ quant_evaluation_sample（逐决策快照行）
        ▼
FE-7 评估报告页 / 导出 JSON·Markdown / 3-10 日跑按同一 POST 生成
```

| # | 决定 | 说明 |
|---|---|---|
| D1 | **阶段边界 = 评估标准 + 评估报告（R3）** | 只汇总既有不可变的 experiment / decision / review / review_audit 事实；不新建决策、不重算 review、不改预登记、不自动确认/下单/平仓/改账。不做自动日跑（3-10）。 |
| D2 | **样本单位 = 决策周期（`DECISION_CYCLE`，3-08 已冻结）；样本分母 = 预登记且到评价时点的决策周期** | 一个分母单位 = 一个 `quant_decision`（经 `decision_id` 汇总其订单/成交/复盘），不是订单/成交/review 数；`reviewed_count` 只是分母的子集。不把 `reviewed_count` 当分母、不用成功样本替代全样本。 |
| D3 | **评价时点（due）= `nextTradingDay(decision_date) ≤ asOfDate`** | `asOfDate` 是评估截止交易日（必须为交易日、≤ today）；frame = `experiment_id=e` ∧ `decision_date ∈ [windowStartDate, effectiveWindowEnd]` ∧ `decision_date ≥ DATE(registered_at)` ∧ `decision_date ≤ asOfDate`。订单状态不取当前 `trade_order.status`，由 as-of 成交 + `trade_ops_log` 事件 + `updated_at` 派生（详设 §3.3）；as-of 订单集合要求 `create_time ≤ asOfEnd`。未到期 `pendingDue`、未确认 `notConfirmed` 单独计数，不入分母。 |
| D4 | **预登记排除规则（3-08 冻结）由 3-09 解释并执行** | `excludeBackfill`（默认 true）→ 排除 backfill；`excludeCancelled`（默认 true）→ 排除已取消决策；`excludeManualOverride`（默认 false）→ 排除**最新复盘审核** `processVerdict=DEVIATION` 的决策。被排除的仍在分母里并保留数量与原因，绝不删除/改写原样本。 |
| D5 | **正式前瞻样本资格（3-09 复核，不信任任何缓存位）** | 3-06 `formalEligible` 三条件（`!backfill`、`data_cutoff ≤ decision_date 23:59:59`、`snapshot.captureStage=CREATE` 且 `frozen_at` 非空并 `≤ asOfEnd`）+ 所有关联订单 `NEXT_OPEN` + `MARKET` + `tif=DAY` + `signal_date` 非空 + `trade_date=nextTradingDay(signal_date)`；`confirmed_at` 与每张订单 `create_time` 必须 ≤ 其执行日 09:30（Asia/Shanghai）。不满足 → `nonFormalCount` + 原因；`formalSampleCount = sampleCount − excludedCount − nonFormalCount` 才是门槛比较对象。 |
| D6 | **正式支持的指标集合冻结为 `EVAL_STD_V1`** | 必需 10 项：`netReturn`、`benchmarkReturn`、`excessReturn`、`winRate`、`profitFactor`、`maxDrawdown`、`avgMae`、`avgMfe`、`fees`、`turnover`；附带固定项：`feeRatio`、`totalNetPnl`、`avgNetPnl`、`stdNetReturn`、`stdExcessReturn`、`observations`（覆盖全部 15 个指标 key；winRate/profitFactor 的 n=reviewedCount，PF=null 时 n 仍为 reviewedCount）。口径写死在 §4.4；按决策周期等权；比率 6 位 HALF_UP、金额 2 位；缺数据写 null，绝不补 0。 |
| D7 | **基准/超额按预登记基准重算（不沿用 review 的硬编码 000300）** | 用 `quant_experiment.benchmark_json`（缺失时默认 `IDX-000300` + `INDEX_CLOSE_V1`，带 warning）；逐 review 周期 `benchmarkReturn_i = close(index, review_date_i)/close(index, decision_date_i) − 1`；`excessReturn_i = net_return_i − benchmarkReturn_i`。3-06 已存 `review.benchmark_return` 仅作 `reviewBenchmarkReturn` 展示与差异 warning，不参与本阶段聚合。 |
| D8 | **门槛 = 窗口关闭 + `formalSampleCount ≥ minSamples` + 主指标观察数 ≥ minSamples** | 窗口关闭 = `asOfDate ≥ effectiveWindowEnd`。主指标观察数按指标（`netReturn`/`excessReturn`/`maxDrawdown` 的合法 n，或 `winRate`/`profitFactor` 的 reviewed n）。不足 → `EXPLORATORY` 且 `verdict=null`：只描述，不作结论。窗口未关闭或样本不足时任何情况下都不出 FORMAL。 |
| D9 | **EXPLORATORY / FORMAL 状态机三列：`sampleStatus` + `conclusionLevel` + `verdict`** | `sampleStatus ∈ {WINDOW_OPEN, INSUFFICIENT_SAMPLE, INSUFFICIENT_PRIMARY_METRIC, STOPPED_BEFORE_THRESHOLD, READY}`；`conclusionLevel ∈ {EXPLORATORY, FORMAL}`（只有 READY 才 FORMAL）；FORMAL 的 `verdict ∈ {CRITERIA_MET, CRITERIA_NOT_MET, STOPPED_BY_RULE, INCONCLUSIVE}`。无结论/负结论合法；**绝不出现「策略有效 / 验证通过」**。 |
| D10 | **停止规则（3-08 只冻结，3-09 解释）** | `stopAfterDate` → `effectiveWindowEnd = min(windowEndDate, stopAfterDate)`（只截断评估窗口）；`stopIfDrawdownExceeds` 在 reviewed 正式样本的复合净值序列上判断 `maxDrawdown > 阈值`；`stopIfLossStreak` 在 `(review_date, decision_id)` 序列尾部连续 `net_return<0` 达 N 次；触发 → 有门槛时 `verdict=STOPPED_BY_RULE`（不得 CRITERIA_MET），无门槛时 `STOPPED_BEFORE_THRESHOLD`。 |
| D11 | **人工 vs 规则公平对照 = 同一预登记实验内的描述性分区 + 配对差异** | 不新增独立预登记对象、不给对照 verdict；只使用实验冻结的窗口/排除规则/正式资格。对照分组 = `source`（RULE / MANUAL）；配对角键 = `(decision_date, account_id, total_budget)` 且两侧各恰 1 条已复盘正式样本；双方决策项都须 ⊆ 实验 `universeSnapshotId` 的成员（同股票池/行业口径）。输出组统计（每组含与报告同结构的完整 `counts`，含 excluded/nonFormal/未交易/未闭环）、checks、配对差异（均值/中位/胜平负），**不做显著性检验、不做有效性判定**。 |
| D12 | **`quant_evaluation_report`（不可变快照）+ `quant_evaluation_sample`（逐决策样本行）** | 报告带 `reportHash`（SHA-256 canonical payload，不含 reportId/generatedAt/generatedBy/markdown）、`sampleDigest`；同一 `(experiment_id, report_hash)` 幂等复用；无更新/删除接口；旧报告永不改。新数据/新 review → 新 reportHash → 新报告（旧报告保留）。 |
| D13 | **同步计算归 quant（Java）+ HTTP；无 Spark/Flink/新容器/新主题** | 新增 `EvaluationReportService` 等纯 Java 聚合（同一 MySQL，只读 3-06/3-08 表，只写 2 张新表 + `audit_log`）；`POST /quant/research/evaluations` 同步返回。无调度器；3-10（A3）后续以同一 POST/服务按交易日触发；3-09 不建调度、不做重试编排。 |
| D14 | **权限/审计沿用；写白名单极小** | 读 `QUANT_VIEW`；写 `QUANT_MANAGE` + 非空 `X-User-Name` + 同事务 `audit_log`（`QUANT_EVALUATION_REPORT_CREATE`）；不新增权限码/RBAC。仅写 `quant_evaluation_report`、`quant_evaluation_sample`、`audit_log`；不改 `quant_decision*` / `quant_experiment` / `quant_research_report` / trade / entry / market / B0–B3。 |
| D15 | **导出 v1 = JSON + Markdown** | `GET /quant/research/evaluations/{reportId}/export`（`format=json` 或 `format=markdown`）返回原文件（`Content-Disposition`）；markdown 由 payload 确定性渲染。不做 PDF/Excel/CSV（导出格式待用户确认后另立）。 |
| D16 | **FE-7 评估报告页契约** | 展示结论等级 / sampleStatus / verdict / blockingReasons / counts / metrics / comparison / stopping / warnings / limitations / refs；EXPLORATORY 必须为主视觉，不得出现「通过/有效」；按 `decisionId` 跳 FE-5 Decision 360（不复制页面）；只读 E2E 不 POST。 |
| D17 | **as-of 用业务日期（不是录入时间）** | decisions / reviews / fills / 订单 signal_date 以业务日期 ≤ `asOfDate` 截止；review_audit 以 `created_at ≤ asOfEnd` 截止。报表生成后录入但 `review_date ≤ asOfDate` 的 review 会被包含（产生新 reportHash 的新报告；旧报告不变）——列为 limitation。 |
| D18 | **W13–W14 拆分 + 诚实性** | W13：迁移 + 样本/指标/门槛/报告/API + hash/幂等；W14：比较/停止/导出/权限回归/FE-7 契约与只读 E2E/AC 收口。W20 前样本不足是正常；不因排期降低 minSamples 或把 EXPLORATORY 叫验证通过。 |

---

## 一、目标、可验证结果与非目标

### 1.1 目标（对应阶段计划 PHASE3-09 步骤 ①～⑥）

| 目标（阶段计划步骤） | 可验证结果 |
|---|---|
| ① 冻结评估指标口径（net return / benchmark / excess / MAE/MFE / drawdown / turnover / win rate / profit factor） | `EVAL_STD_V1` 的指标集合、公式、观察数、舍入与空值边界在 §4.4 写死；报告 `metrics.definitionsVersion=EVAL_STD_V1`；同一批 review 与手算一致（AC-08/09）。不用的指标明确列入非目标。 |
| ② 样本分母 = 预登记且到评价时点的决策周期，`reviewed_count` 子集 | `counts_json` 从 `linkedCount → frameCount → pendingDue/notConfirmed → sampleCount → excluded → nonFormal → formalSampleCount → reviewedCount` 可逐层对平；`reviewedCount ≠ 分母`；未到期/未确认/被排除/非正式/未闭环均有数量与原因；`reviewed_count` 只是 reviewed 子集。 |
| ③ minSamples 门槛 + EXPLORATORY | `sampleStatus`/`conclusionLevel`/`verdict` 状态机（§4.6）：窗口未关、样本不足、主指标观察不足 → `EXPLORATORY` 且 `verdict=null`；`READY` 才按预登记 `successCriteria` 给 `CRITERIA_MET` / `CRITERIA_NOT_MET` / `INCONCLUSIVE` / `STOPPED_BY_RULE`；无结论/负结论合法。 |
| ④ `quant_evaluation_report` 表 / API / 导出 | 新表 2 张（§六）；`POST/GET /quant/research/evaluations`、`/samples`、`/export`（§七）；`reportHash` 幂等、不可变、可追溯（到 decision / order / fill / review / voucher 经 360）；JSON + Markdown 导出。 |
| ⑤ 人工 vs 规则公平对照 | `comparison` 块：RULE/MANUAL 分组计数与指标、公平性 checks、同日期/同账户/同预算配对差异；描述性、无 verdict；同一预登记实验内派生（§4.8）。 |
| ⑥ FE-7 | FE-7 评估报告页字段/行为契约 + TS 视图模型 + 只读 E2E 边界（§十、详设 §8）；不新建第二条前端入口。 |

### 1.2 非目标（PHASE3-09 明确不做）

- 不新建/修改决策、不复盘、不重算 review 数值（只读 `quant_decision_review` 的冻结字段）；不改决策状态机、不自动确认、不自动下单/成交/改账/平仓。
- 不修改 `quant_experiment` / 预登记字段 / 3-08 回测与验证结果；不重新运行回测；不修改 `quant_experiment`、`quant_research_report`。
- 不做自动日跑/调度/重试（3-10）；不写 `quant_pipeline_run` 的调度状态；不新增 Kafka 主题 / Flink 作业 / Spark 作业 / 容器。
- 不做实盘、不做收益承诺、不做显著性检验/置信区间声称、不做参数搜索/事后挑样本、不把历史回测当正式前瞻结论。
- 不新增指标口径的自由扩展（如夏普、Sortino、IR、年化）：列为后续版本（`EVAL_STD_V2` 另立），本阶段只做 §4.4 的冻结集合。
- 不做 PDF/Excel/CSV 导出、不做图表图片导出（导出 = JSON + Markdown）；不做新权限码 / RBAC / 多租户。
- 不做人工 vs 规则的独立预登记假设对象、不做「人工优于规则」的正式 verdict；不做 LLM 解读/建议。
- 不改 3-07 数据集/universe/industry/benchmark 与 3-06/3-08 API 语义；旧 `/quant/**` 与旧 `/quant/research/**` 响应不变（仅新增 `/quant/research/evaluations/**`）。
- 不把 W14 收口当作「必须有正式报告」：W20 前样本不足属正常；不因排期降低 minSamples 或把 EXPLORATORY 改叫验证通过。

### 1.3 与相邻阶段 / 既有资产的边界

| 相邻 | PHASE3-09 做 | 留给对方 / 不做 |
|---|---|---|
| PHASE3-06 决策闭环 | 只读 `quant_decision`、`quant_decision_snapshot`、`quant_decision_review`、`quant_decision_review_audit`、`quant_decision_item`；按 `decision_id` 汇总其订单/成交/复盘；`experiment_id` 为唯一实验关联 | 不改决策/复盘/审核；不读 `trade_order.strategy` 作为关系；不修旧行；`formalEligible` 由 3-09 重新复核并加严（见 D5） |
| PHASE3-08 实验预登记 | 只读 `quant_experiment`（REGISTERED、冻结字段）、`quant_benchmark`；沿用 `decision_date ≥ DATE(registered_at)` 的样本资格；`backtestRunId` 作为 ref | 不改实验定义/无修改接口；不对 `quant_experiment` 增加字段；不把回测指标当正式评估；`quant_research_report` 仍是 DESCRIPTIVE_ONLY，不复用 |
| PHASE3-10 自动日跑 | 提供幂等的 `POST /quant/research/evaluations`（可指定 asOfDate）与确定性口径；`stopping.fired` 可被 3-10 消费 | 不建调度/定时器/重试；3-10 负责按交易日触发、失败重试、运行账本和全链编排 |
| PHASE3-01 执行口径 | 正式样本要求 `NEXT_OPEN` + `MARKET` + `DAY`，时间边界以执行日 09:30 为准；费用/成交口径沿用 trade 链 | 不改执行/费用/撮合/凭证/链；不新增订单类型 |
| PHASE3-07 研究数据 | 只读 `quant_universe_snapshot_item`（公平对照的股票池成员检查）、`market_index_bar`（基准序列） | 不改 dataset/universe/industry/benchmark；不重算因子值 |
| 三期 B（B0–B3） | 不触碰 B0–B3 表/作业/接口；不消费实时事件 | 不做实时告警/行情/公告；不写 Kafka |
| FE-7（Kimi） | 给出评估报告页的 API/字段/TS 契约与只读 E2E 要求（§十） | 本轮不改前端；typegen/页面/E2E 归 Kimi 后续；不在前端重算指标；不写第二条入口 |

---

## 二、现状盘点（2026-12-27 只读核查）与缺口

### 2.1 既有资产与硬事实

| 资产 | 现状（设计依据，不是验收阈值） | 对本阶段的意义 |
|---|---|---|
| `quant_experiment`（3-08，已实现） | 1 行：`EXP-20261227-ac066181`，`REGISTERED`，窗口 2026-12-21～12-25，registeredAt 2026-12-27 21:55:47.894，`primaryMetric=EXCESS_RETURN`，`successCriteria >= 0`，`minSamples=30`，`sampleUnit=DECISION_CYCLE`，`datasetVersionId=DSV-20261225-0001`，`backtestRunId=BT-20261218-afed2d63`，`benchmark=IDX-000300/INDEX_CLOSE_V1`，`exclusionRules` 三键默认值，`stopIfDrawdownExceeds=0.2`，`warningsJson` 含 SHORT_BACKTEST_WINDOW（K<60）。 | 评估的输入契约；因 `windowEndDate(12-25) < DATE(registered_at)(12-27)`，任何 `decision_date ≥ DATE(registered_at)` 的决策都不可能落在窗口内 → 该实验只会是 `EXPLORATORY`（sampleCount=0，带 `WINDOW_ENDED_BEFORE_REGISTRATION` warning）。这是「样本不足是正常」的真实例子。 |
| `quant_decision` / `quant_decision_snapshot` / `memo` | `quant_decision` 2 行均为 3-06 之前旧行：`source=RULE`、`status=CONFIRMED/CLOSED`、`experiment_id=NULL`、`confirmed_at=NULL`、`backfill=0`；`quant_decision_snapshot` 0 行、`memo` 0 行；`quant_decision_review` 1 行（`net_return=0.001398`、`benchmark_return=-0.008557`、`excess_return=0.009955`、`mae=-0.027709`、`mfe=0.023850`、`win=1`）。 | 旧决策没有 snapshot、experiment_id NULL → 不入任何实验样本；3-09 不修旧行。评分要点：无法追溯 snapshot 的旧数据不算正式样本。 |
| `quant_decision_review_audit` / 关联订单 | audit 0 行；`trade_order.decision_id` 非空 0 行（全部旧单无 decision_id）；`quant_decision_review` 有 `reviewed_by`、`input_digest` 列。 | 当前无正式前瞻样本；`excludeManualOverride` 的判定数据源（review_audit.process_verdict）尚无数据。 |
| `quant_backtest_run` / `quant_research_report` | backtest 1 行；research report 2 行。 | 3-08 产物只作为 `refs` 与上下文，不参与 3-09 verdict；`quant_research_report` 保持 `DESCRIPTIVE_ONLY` / `verdict=null`。 |
| 3-06 实现事实 | `DecisionReviewService` 计算 `net_return = net_pnl/(buyAmount+buyFees)`（6 位 HALF_UP）、`benchmark_return` 用 `market_index_bar.index_code='000300'` 写死（`selectBenchmarkClose`）、`excess_return = net_return − benchmark_return`、`mae/mfe` 按买入金额加权、`win = netPnl>0`；`quant_decision_review` 有 `UNIQUE(decision_id)`，只写一次。 | 评估只读这些字段；**benchmark 基准不一致风险** → 3-09 按预登记基准重算逐周期基准（D7），`review.benchmark_return` 只作展示/差异 warning。 |
| 3-06 `formalEligible`（实现） | `DecisionPrecheckService`：`!backfill && dataCutoff ≤ decisionDate 23:59:59 && snapshot != null && captureStage=CREATE`；没有校验 `confirmed_at` / 订单 `create_time` 与执行日 09:30 的边界，也没有校验 linked order 的 `NEXT_OPEN/MARKET/DAY`。 | 3-09 的正式样本资格 = 上述 3 条件 + 3-09 补充边界（D5）；不修改 3-06 代码/字段。 |
| `market_calendar` / `market_index_bar` | 日历覆盖至 2026-12-31（12-28 为交易日；日历 `next_trade_date` 可查）；`market_index_bar` 8 个指数（000001/000016/000300/000688/000852/000905/399001/399006），`quant_benchmark` 8 个 ACTIVE INDEX 基准（`IDX-000300` 等，`INDEX_CLOSE_V1`） + `EQW-SW2021`（行业等权，v1 不用）。 | `nextTradingDay` 与基准重算的只读输入；asOf 必须落在日历内且为交易日。 |
| `docs/conventions` / migration | phase43（决策闭环）、phase45（R2）已登记 `scripts/db-init.sh`；`phase46` 未被占用。 | 3-09 建议 `file/phase46_evaluation_report.sql`（最终由 Lead 分配并登记）。 |

### 2.2 要闭合的缺口

| 缺口 | 3-09 的闭合方式 |
|---|---|
| 没有统一评估口径；指标、分母、样本状态各说各话 | §4 冻结 `EVAL_STD_V1`：指标公式/边界/舍入/观察数、样本分母、正式资格、门槛与 EXPLORATORY 状态机。 |
| 3-08 只冻结 `minSamples`/`successCriteria`，没有评估报告 | 新 `quant_evaluation_report` + `quant_evaluation_sample`；`POST /quant/research/evaluations` 同步生成不可变报告；`reportHash` 幂等。 |
| `reviewed_count` 容易被当作唯一分母；未交易/未闭环/排除被忽略 | counts 漏斗 + 逐决策样本行：frame → due → sampleCount → excluded → nonFormal → formalSampleCount → reviewed；所有状态保留数量与原因。 |
| 没有 EXPLORATORY / 正式结论的机器状态 | `sampleStatus` + `conclusionLevel` + `verdict`；窗口未闭/样本不足/观察不足 → EXPLORATORY（verdict=null）；门槛达成才 FORMAL；无结论/负结论合法。 |
| 3-06 review 的 benchmark 硬编码 000300 与实验基准不一致的隐患 | 评估按 `quant_experiment.benchmark` 重算逐周期 benchmark/excess；`reviewBenchmarkReturn` 保留对照；缺基准数据的观测记 null，不补 0。 |
| 人工 vs 规则缺少公平比较 | 预登记实验内的 `comparison` 块（分组 / checks / 同日期-账户-预算配对差异 / 同 universe 成员过滤）；只描述、不发 verdict、不做显著性声称。 |
| 3-08 冻结的 `stoppingRules` 没有解释 | §4.7 冻结解释：`stopAfterDate` 截断窗口；回撤/连亏触发停止规则 → `STOPPED_BY_RULE` / `STOPPED_BEFORE_THRESHOLD`。 |
| 报告不能导出/不能追溯 | JSON + Markdown 导出；`refs` 到 experiment/dataset/universe/strategy/backtest；`samples` 到 decisionId → FE-5 Decision 360（订单/成交/凭证）。 |
| 缺 FE-7 评估页契约 | §十 与详设 §8：TS 视图模型、页面字段/行为、EXPLORATORY 展示纪律、只读 E2E 边界。 |

### 2.3 本阶段不承诺

- 不承诺在 3-09/W14 验收时存在达到门槛的正式报告；当前 dev 预期只能产出 `EXPLORATORY`（0 个关联决策）。
- 不承诺任何统计显著性/收益预测；20–30 个决策周期是预登记门槛下限，不等于统计显著。
- 不承诺「人工优于规则」「策略有效」「可外推」；`CRITERIA_MET` 只表示「在该实验窗口与样本内达到预登记成功标准」。
- 不承诺处理历史遗留（snapshot 缺失、experiment_id NULL、confirmed_at NULL）的决策为正式样本；它们只出现在计数/原因里。
- 不承诺固定 3-06 review 的硬编码 benchmark；只在评估层按预登记基准重算并公开差异。
- 不承诺跨实验/跨版本合并评估；每个 `experimentId` 独立（new-version 不继承旧版本样本）。
- 不做显著性检验、置信区间、多重比较校正、增量统计功效计算；报告只给出样本量、效应大小与离散度（`stdNetReturn` 等）并声明局限。

---

## 三、总体架构、数据流与时间语义

### 3.1 组件、写入边界与数据归属

```text
       只读（同一 MySQL）；任何时刻不写 3-06/3-08/交易/账务表
  quant_experiment / quant_decision(_snapshot/_item/_review/_review_audit)
  trade_order / trade_fill / trade_voucher_link / journal_entry (经 360 追溯，不参与聚合)
  quant_universe_snapshot_item / quant_benchmark / market_index_bar / market_calendar
                                │
                                ▼
  ┌─────────────── hakira-ledger-quant（9045；/quant/research/evaluations/**）───────────────┐
  │ EvaluationController（GET/POST + export）                                                 │
  │ EvaluationReportService：取实验 → 样本构建 → 指标 → 状态机 → 哈希 → 落库（事务）          │
  │   ├ EvaluationSampleBuilder（frame / due / disposition / exclusion / formalEligible）       │
  │   ├ EvaluationMetricsCalculator（EVAL_STD_V1，BigDecimal）                                 │
  │   ├ EvaluationVerdictResolver（sampleStatus / conclusionLevel / verdict / stopping）        │
  │   ├ EvaluationComparisonCalculator（MANUAL vs RULE，描述性配对）                            │
  │   └ EvaluationReportHasher（canonical payload / sampleDigest / markdown）                    │
  │ 写：quant_evaluation_report / quant_evaluation_sample / audit_log（同事务）                │
  └──────────────────────────────────────────────────────────────────────────────────────────┘
                                │
             FE-7 评估报告页（Kimi）· JSON/Markdown 导出 · 3-10 日跑（后续按同一 POST 调用）
```

| 组件 | PHASE3-09 职责 | 不负责 |
|---|---|---|
| `hakira-ledger-quant` 新增 `.../quant/evaluation/**`（controller/service/support/mapper/dto 建议包名） | 同步计算并持久化不可变评估报告；只读 3-06/3-08 表、行情日历/指数；读 API/导出；写审核日志 | 不做调度/重试；不写 trade/entry/market；不改 3-06/3-08 既有服务/接口语义 |
| `file/phase46_evaluation_report.sql`（拟，最终由 Lead 分配编号） | 新表 2 张（`quant_evaluation_report`、`quant_evaluation_sample`）、只 `CREATE TABLE IF NOT EXISTS`、无 ALTER / 无 seed / 无 DROP | 不改旧表/旧数据；不建触发器/外键；迁移登记由 Lead 做 |
| `scripts/research-ops.sh` / `scripts/bigdata_ops.py` / Spark / Flink | **不改**（评估是不依赖 Spark 的轻量聚合） | 不新增 ops 子命令、不新增作业 |
| `scripts/docker-healthcheck.py` | 可不改（v1 无异步作业可监控）；若实现新增只读校验，仅允许「新表缺失 → WARN、无数据 → WARN」，不改旧检查与 17 容器 | 不写库、不重试 |
| `frontend/`（Kimi，后续） | 评估报告页 / 导出按钮 / 跳转 Decision 360 / 只读 E2E | 不在前端重算指标；不造数据；本期不改前端 |
| `docs/design/API-DOCUMENT.md`、OpenAPI、`frontend/src/api/types/*`、INDEX/ARCHITECTURE/ROADMAP、测试报告 | Lead/Kimi 在实现后更新/收口（本轮不改） | typegen 不手改生成物 |

**写入白名单（硬约束）：** 仅 `quant_evaluation_report`、`quant_evaluation_sample`、`audit_log`。

- 永远只读：`quant_experiment`、`quant_decision*`、`trade_*`、`journal_entry*`、`quant_universe_snapshot_item`、`quant_benchmark`、`market_*`、`quant_metric*`、3-08 的 `quant_factor_*`/`quant_strategy_*`/`quant_backtest_*`/`quant_research_report`、B0–B3 表。
- 禁止：写任何交易/账务/审计/告警/快照/实验/决策/复盘；写 Kafka；调用业务写 HTTP API；自动确认/下单/改账。
- 读 API（GET/导出）不写任何表；`POST /evaluations` 只新增评估报告/样本/audit_log，不触发其它写。

### 3.2 时间语义（强制区分）与防未来硬规则

| 名称 | 定义 | 用于 | 不能用于 |
|---|---|---|---|
| `asOfDate` | 评估截止交易日（请求显式给出；`market_calendar.is_open=1`；≤ today Asia/Shanghai；≥ DATE(registered_at)；≥ windowStartDate；在日历覆盖内） | 报告的全部时点截止：所有事实必须业务日期 ≤ asOfDate | 不是报告生成时刻，不是数据版本日 |
| `asOfEnd` | `asOfDate 23:59:59.999`（Asia/Shanghai） | `confirmed_at`、`cancelled_at`、`review_audit.created_at`、`trade_order.create_time`、`snapshot.frozen_at`、`trade_ops_log.occurred_at` 的 as-of 截止 | 不用于行情/因子过滤 |
| `decision_date` T | 决策日 = 信号日（3-06） | frame 的日期范围；`nextTradingDay(T)` → 执行日；基准窗口起点 | 不是执行日；不等于 created_at（但非回溯必须同日） |
| `executionOpen(T)` | `nextTradingDay(T)` 当日 09:30（Asia/Shanghai） | 正式样本的「确认/建单必须在开盘前」时间边界 | 不是 asOf；不能用工作日猜测 |
| `nextTradingDay(S)` | `market_calendar` 中 `trade_date > S AND is_open=1` 的最小交易日 | 评价时点（due）；订单 `trade_date` 校验 | 不用周末/工作日猜测；无下一交易日 → `CALENDAR_NOT_COVERED` |
| `registeredAt` / `DATE(registered_at)` | 3-08 预登记时间 / 日期 | 样本 frame 要求 `decision_date ≥ DATE(registered_at)`；asOf 下界 | 不用于行情/因子 as-of |
| `effectiveWindowEnd` | `min(window_end_date, stopAfterDate)`（stopAfterDate 为空则 = window_end_date） | frame 上界；`windowClosed = asOfDate ≥ effectiveWindowEnd`；不做快照改写 | 不是 asOfDate；不是注册日 |
| `review_date` | 复盘日（只读 review 字段） | 仅 `review_date ≤ asOfDate` 的 review 计为 REVIEWED；`maxDrawdown`/停止规则的顺序按 `(review_date, decision_id)` | 不是创建时间；不用 created_at 替代业务日 |
| `data_cutoff` | 决策数据截止（3-06） | 正式资格：`≤ decision_date 23:59:59`；不晚于决策日末 | 不是 asOf |
| `create_time`（trade_order）/ `confirmed_at` | 委托创建时刻 / 决策确认时刻 | 正式资格：≤ 对应执行日 09:30；as-of 订单集合要求 `create_time ≤ asOfEnd` | 不参与指标分组/排序 |
| `updated_at`（trade_order） | 最后更新时间 | as-of 订单状态：`≤ asOfEnd` → 当前 status 可信（须与 filledAsOf 一致）；`> asOfEnd` → 用 as-of fills + ops 事件派生（§4.2） | 不是业务日期；不用于 frame |
| `trade_ops_log.occurred_at` | 订单事件发生时间（ORDER_CANCELLED、ORDER_EXECUTED 等） | as-of 订单状态派生（≤ asOfEnd） | 不是行情/因子 as-of |
| `generatedAt` | 报告生成时刻（毫秒） | 审计、列表排序；**不进入 reportHash** | 不用于过滤事实；不是 asOf |

**防未来硬规则（3-09 必须逐条满足）：**

1. **业务日期截止**：只使用 `decision_date ≤ asOfDate`、`review_date ≤ asOfDate`、`trade_fill.trade_date < asOfDate` 或（`= asOfDate 且 trade_time ≤ asOfEnd`）、订单 `signal_date ≤ asOfDate` 且 `create_time ≤ asOfEnd` 的事实；`confirmed_at`/`cancelled_at`/review audit `created_at`/`snapshot.frozen_at`/`trade_ops_log.occurred_at` 以 `asOfEnd` 截止。任何 > asOf 的记录不参与分类、计数、指标、比较、停止规则。
2. **以 as-of 时点派生状态**：是否已确认/是否取消/是否已复盘由时间戳与 review_date 派生，不直接相信当前 `status`（例如 `cancelled_at > asOfEnd` 的决策在 asOf 时不算 CANCELLED；review_date > asOf 的决策在 asOf 时算未复盘）。**as-of 订单状态**按 §4.2 规则由 `updated_at`、as-of fills 与 `trade_ops_log`（ORDER_CANCELLED / ORDER_EXECUTED）派生；不得直接用当前 `trade_order.status`/`filled_qty`。
3. **预登记在先**：frame 必须满足 3-08 冻结的 `decision_date ≥ DATE(registered_at)`；登记日前的决策不能进入任何实验样本。
4. **开盘前确认/建单**：正式样本要求 `confirmed_at ≤ executionOpen(decision_date)`、每张关联订单 `create_time ≤ executionOpen(signal_date)` 且 `trade_date = nextTradingDay(signal_date)`；开盘后确认/建单/补录 → 非正式样本（不进入正式分母）。
5. **基准/指标只用 ≤ asOf 的行情**：基准 `close(decision_date)`、`close(review_date)` 都 ≤ asOfDate 的 `market_index_bar`；缺失写 null、不补 0、不用之后的价格回填。
6. **不可变报告**：报告是快照；后续新数据/新 review 不改变旧报告；要反映新数据只能生成新报告（新 reportHash）。`generatedAt` 不参与 hash。
7. **不事后挑样本**：样本分母由 frame/due 规则决定，不能删改；排除只用预登记 `exclusionRules`；`excluded`/`nonFormal` 仍保留在分母与样本行中。
8. **重复跑确定性**：同 asOfDate + 同数据 + 同 `EVAL_STD_V1` → 同 `sampleDigest` / 同 `reportHash`；同 payload → reused（不新增样本行）。
9. **不把 as-of 之外的未来当已知**：不读取 asOfDate 之后创建的 review audit（`created_at > asOfEnd`）；`latest audit` 只在 ≤ asOfEnd 的审核中按 `audit_no` 取最大。

### 3.3 对象关系与主链

```text
quant_experiment (REGISTERED, definition_hash, window, minSamples, primaryMetric, successCriteria, exclusionRules, stoppingRules, benchmark)
    │ experiment_id（3-06 quant_decision.experiment_id；3-08 已校验创建时合法）
    ▼
quant_decision（source RULE/MANUAL, decision_date, data_cutoff, confirmed_at, cancelled_at, backfill, status）
    ├─ quant_decision_snapshot（capture_stage, frozen_at, snapshot_hash）
    ├─ quant_decision_item（code, planned_qty, target_weight…）
    ├─ trade_order.决策关联（decision_id, execution_policy, order_type, tif, signal_date, trade_date, create_time）
    │       └─ trade_fill → trade_voucher_link → journal_entry（只经 Decision 360 追溯，不参与聚合）
    ├─ quant_decision_review（UNIQUE decision_id；net_return / net_pnl / mae / mfe / fees / buy_amount / sell_amount…）
    └─ quant_decision_review_audit（audit_no 递增；process_verdict=DEVIATION → excludeManualOverride 判定）
quant_experiment.benchmark_json → quant_benchmark(benchmark_code, method_version, index_code) → market_index_bar(index_code)
quant_experiment.universe_snapshot_id → quant_universe_snapshot_item.code（公平对照的股票池成员检查）
    ▼
quant_evaluation_report（1 行/报告；不可变；reportHash）  ←→  quant_evaluation_sample（N 行/报告，逐决策快照）
```

- 引用全部是显式 ID：`experimentId`、`decisionId`、`reviewId`、`datasetId`、`universeSnapshotId`、`strategyVersionId`、`backtestRunId`、`reportId`；不使用 `trade_order.strategy` 字符串。
- 不可变：报告与样本行无 UPDATE/DELETE；同输入复用；新数据 → 新报告（新 reportId + 新 reportHash）；旧报告永久可查。
- 每个 `experimentId` 独立：new-version 产生新 `experimentId`，不继承旧版本的样本与报告；比较/报告不复用其它实验。

---

## 四、评估口径（冻结：`EVAL_STD_V1`）

> 本节是 3-09 的**口径法典**：实现与测试不得另创公式；后续修订必须新版本号（`EVAL_STD_V2`）并写清迁移。

### 4.1 样本单位、样本框架与分母

- **样本单位**：`DECISION_CYCLE`（决策周期）= 一个 `quant_decision` 及其经 `trade_order.decision_id` 关联的订单/成交、至多一条 `quant_decision_review`、至多若干 `quant_decision_review_audit`。一个决策只计 1 次；不按订单、成交或 review 计。
- **样本分母（`sampleCount`）**：预登记（`quant_experiment`）且到评价时点（due）的决策周期数。不是订单数、不是成交数、不是 `reviewed_count`。

**样本漏斗（逐层可对平）：**

```text
linkedCount         = quant_decision WHERE experiment_id = e 的全部决策（仅背景诊断）
  frameCount        = linked ∩ decision_date ∈ [windowStartDate, effectiveWindowEnd]
                          ∩ decision_date ≥ DATE(registered_at) ∩ decision_date ≤ asOfDate
     ├─ pendingDueCount   = nextTradingDay(decision_date) > asOfDate            （未到评价时点，不入分母）
     ├─ notConfirmedCount = frame 且 due 且（confirmed_at 为空 或 > asOfEnd）     （未确认，不入分母）
     └─ sampleCount（分母） = frame ∩ due ∩ 已确认（confirmed_at ≤ asOfEnd）
           ├─ excludedCount（按预登记 exclusionRules）  → 保留原因；仍在分母
           └─ afterExclusionCount = sampleCount − excludedCount
                 ├─ nonFormalCount（formalEligible=false） → 保留原因
                 └─ formalSampleCount = afterExclusionCount − nonFormalCount   ← minSamples 比较对象
                       ├─ reviewedCount   （REVIEWED；review_date ≤ asOfDate；reviewed_count 子集）
                       ├─ openCount       （未闭环 / 待复盘）
                       ├─ noTradeCount    （无成交：无委托 / 全终态零成交）
                       └─ cancelledCount  （excludeCancelled=false 时留在正式样本里的取消决策）
```

**对平公式（必须成立；测试逐条断言）：**

1. `frameCount = pendingDueCount + notConfirmedCount + sampleCount`
2. `sampleCount = excludedCount + afterExclusionCount`
3. `afterExclusionCount = nonFormalCount + formalSampleCount`
4. `formalSampleCount = reviewedCount + openCount + noTradeCount + cancelledCount`
5. `counts.outOfFrameCount = linkedCount − frameCount`（窗口外 / 登记日前 / asOf 之后；仅诊断）
6. `sampleCount` 与 `reviewedCount` 的关系是**子集**：`reviewedCount ≤ formalSampleCount ≤ sampleCount`；任何地方都不把 `reviewedCount` 当分母。

**`asOfDate` 请求校验（实现级见详设 §6.4）：** 合法日期 `yyyy-MM-dd`；`market_calendar.is_open=1`；`asOfDate ≤ today(Asia/Shanghai)`；`asOfDate ≥ DATE(registered_at)`；`asOfDate ≥ windowStartDate`；日历覆盖内（需要 `nextTradingDay` 可计算）；未知/非 REGISTERED 的 experiment → 1000。

### 4.2 处置分类（`disposition`）与判定（as-of）

> 只对 `sampleCount`（due 且已确认）的决策周期定 `disposition`；`pendingDue`/`notConfirmed` 不入样本行（仅计数）。

| disposition | 判定（全部用 ≤ asOf 的 as-of 事实，按优先级） | `dispositionReason`（v1 固定码） |
|---|---|---|
| `REVIEWED` | `quant_decision_review` 存在且 `review_date ≤ asOfDate`（review 唯一） | `REVIEW_EXISTS` |
| `CANCELLED` | 无 REVIEWED；`cancelled_at ≤ asOfEnd`（3-06 只允许 DRAFT 或 0 关联委托+0 review 的 CONFIRMED 取消） | `DECISION_CANCELLED` |
| `NO_TRADE` | 无 REVIEWED；无 cancelled；as-of 订单集合中无成交（as-of `trade_fill.trade_date ≤ asOfDate` 为空），且无仍在途订单（**as-of 派生状态** ∈ {NEW, PARTIALLY_FILLED} 的订单为空，见下） | `NO_LINKED_ORDERS`（无任何关联委托）；`ORDERS_TERMINAL_NO_FILL`（有订单、全终态、无成交） |
| `OPEN` | 其余：有成交但未复盘（未平仓/未闭合/待复盘），或有在途订单，或数据不一致 | `ORDERS_ACTIVE` / `POSITION_OPEN` / `REVIEW_PENDING` / `INCONSISTENT_STATE` |

- **as-of 订单集合** = `trade_order.decision_id = decision_id` 且 `create_time ≤ asOfEnd` 且业务日期满足 `COALESCE(signal_date, trade_date) ≤ asOfDate`；**as-of 成交集合** = 其 order 属于该决策且（`trade_date < asOfDate` 或 `trade_date = asOfDate 且 trade_time ≤ asOfEnd`）。
- 决策在 asOf 时已 `CLOSED` 但 `review_date > asOfDate` → 视为 as-of 未复盘 → `OPEN`（`REVIEW_PENDING`）；`cancelled_at > asOfEnd` → 不按 CANCELLED；`confirmed_at > asOfEnd` → `notConfirmed`（不入分母）。
- `NO_TRADE` 的订单终态（CANCELLED/REJECTED/EXPIRED）都计入；订单级结果另在 `counts.orderOutcomes` 汇总（`total` / `filled` / `partiallyFilled` / `expired` / `rejected` / `cancelled` / `new` / `active` / `other`；按 as-of 派生状态），数量与原因保留、绝不隐藏。
- 不被 `excluded` 的 `CANCELLED`（`excludeCancelled=false`）可留在正式样本里，作为 `cancelledCount`（未交易的一种），但它没有 review、不进指标观察。

**as-of 订单状态规则（不直接使用当前 `trade_order.status`；完整算法见详设 §3.3）：**
- as-of 订单集合见上（含 `create_time ≤ asOfEnd` 与 business date 条件）；`filledAsOf` = 该订单 as-of 成交的 `qty` 之和（不是当前 `filled_qty`）。
- 若 `o.updated_at ≤ asOfEnd` → 当前 `o.status` 即 as-of 状态（且须与 `filledAsOf` 一致；不一致 → `INCONSISTENT_STATE` + warning `ORDER_ASOF_FILL_MISMATCH`）。
- 否则（asOf 后改过）：`filledAsOf = qty` → FILLED；存在 ≤asOfEnd 的 `ORDER_CANCELLED` 事件 → CANCELLED；当前 REJECTED/EXPIRED 且该 `trade_date` 有 ≤asOfEnd 的 `ORDER_EXECUTED` 事件 → REJECTED/EXPIRED；`filledAsOf > 0` → PARTIALLY_FILLED；否则 NEW。
- `orderOutcomes` 与 disposition 的 OPEN/NO_TRADE 都用 `asOfOrderStatus`。`trade_ops_log` 无逐单过期/拒绝事件，过期/拒绝只能借 `trade_date` 的 `ORDER_EXECUTED` 事件（≤asOfEnd）推断 → limitation `ORDER_ASOF_STATUS_APPROXIMATE`。

### 4.3 预登记排除规则（`exclusionRules`，3-08 冻结）与正式前瞻样本资格

**排除规则（先于正式资格判定；规则来自 `quant_experiment.spec_json.exclusionRules`，缺省见 3-08）：**

| 规则（缺省） | 触发条件（as-of） | `exclusionReason` |
|---|---|---|
| `excludeBackfill`（true） | `decision.backfill=1` | `BACKFILL` |
| `excludeCancelled`（true） | disposition=`CANCELLED` | `CANCELLED` |
| `excludeManualOverride`（false） | 取 ≤ asOfEnd 的 review audit 中 `audit_no` 最大的一条（当前评价），其 `process_verdict='DEVIATION'` | `MANUAL_OVERRIDE` |

- 被排除的决策**仍在 `sampleCount` 分母里**：`excludedCount` + `excludedByReason` 展示；`excluded` 样本行的 `exclusionReasons` 保留；**原样本不得删除**。
- `excludeManualOverride` 的 v1 定义仅识别「复盘审核记录的流程偏离（最新一条 `DEVIATION`）」；未录入 review audit 的人工临盘修改无法识别 → 写入 limitation `MANUAL_OVERRIDE_ONLY_BY_REVIEW_AUDIT`。
- 即使 `excludeBackfill=false`，backfill 决策也因 `formalEligible=false`（3-06）计入 `nonFormalCount`，不能进入正式结论；该规则只影响它是记在 excluded 还是 nonFormal 的统计分类。

**正式前瞻样本资格（3-09 复核；不读任何缓存位；在排除之后的样本上计算）：**

| # | 条件 | 不满足的 `formalReason` |
|---|---|---|
| F-01 | `decision.backfill = 0` | `BACKFILL` |
| F-02 | `decision.data_cutoff` 非空且 `≤ decision_date 23:59:59` | `DATA_CUTOFF_AFTER_DECISION_DAY` / `DATA_CUTOFF_MISSING` |
| F-03 | `quant_decision_snapshot` 存在，`capture_stage = CREATE`，`frozen_at` 非空且 `≤ asOfEnd`（as-of 已冻结） | `SNAPSHOT_MISSING` / `SNAPSHOT_NOT_CREATE` / `SNAPSHOT_NOT_FROZEN` / `SNAPSHOT_FROZEN_AFTER_ASOF` |
| F-04 | `confirmed_at` 非空且 `confirmed_at ≤ executionOpen(decision_date)` | `CONFIRMED_AT_MISSING` / `CONFIRMED_AFTER_EXECUTION_OPEN` |
| F-05 | 每张 as-of 关联订单 `execution_policy=NEXT_OPEN`、`order_type=MARKET`、`tif=DAY` | `ORDER_POLICY_NOT_NEXT_OPEN` / `ORDER_TYPE_NOT_MARKET` / `ORDER_TIF_NOT_DAY` |
| F-06 | 每张 as-of 关联订单 `signal_date` 非空，且 `trade_date = nextTradingDay(signal_date)` | `ORDER_SIGNAL_DATE_MISSING` / `ORDER_TRADE_DATE_MISMATCH` |
| F-07 | 每张 as-of 关联订单 `create_time ≤ executionOpen(signal_date)`（即 `nextTradingDay(signal_date)` 09:30） | `ORDER_CREATED_AFTER_EXECUTION_OPEN` |
| F-08 | 对 `side=BUY` 的关联订单：`signal_date = decision_date`（3-06 已约束；3-09 复核） | `BUY_SIGNAL_DATE_MISMATCH` |

- `formalEligible=true` = F-01..F-08 全过；`inFormalSample = !excluded && formalEligible`。`formalSampleCount` 的门槛比较对象见 §4.6。
- 一张订单多个失败原因全部保留（`formalReasons` 去重数组）。任一失败 → 该决策 `nonFormalCount` +1（`nonFormalByReason` 按首因计数，`formalReasons` 全量保留）。
- 无关联订单且已确认到期的决策：F-05..F-08 空真，F-01..F-04 通过则为 `formalEligible=true`，disposition=`NO_TRADE`（未交易也计入正式样本，**不得**只保留成交样本）。
- 以上 F-03 的 `frozen_at`（≤asOfEnd）要求、F-04、F-07 是 3-06 实现 `formalEligible` 之外的 3-09 加严（快照冻结与开盘前确认/建单的前瞻边界）；3-09 不修改 3-06 的派生字段/响应。
- 3-06 的 confirm 在同一事务写 `confirmed_at` 与 `snapshot.frozen_at`（正常同刻）；3-09 **不假设二者相等**，分别对 `asOfEnd` / `executionOpen(decision_date)` 独立校验。正式样本必须满足 `frozen_at ≤ asOfEnd ∧ confirmed_at ≤ executionOpen`（断言）；`frozen_at` 缺失/晚于 asOfEnd 的负例与 confirm 跨日测试见详设 §10。
- F-05..F-08 的「每张 as-of 关联订单」均指 §4.2 的 as-of 订单集合（含 `create_time ≤ asOfEnd`）。

### 4.4 正式支持指标集合与公式（`EVAL_STD_V1`，冻结）

> **记号**：`R` = 正式样本中 disposition=`REVIEWED` 的决策周期（= `reviewedCount`）；对 `i ∈ R`：`nr_i` = `review.net_return`，`np_i` = `review.net_pnl`，`mae_i`、`mfe_i`、`fee_i` = `review.mae/mfe/fees`，`buy_i`/`sell_i` = `review.buy_amount/sell_amount`，`budget_i` = `decision.total_budget`，`win_i = 1[np_i > 0]`；`b_i` = 本报告基准下 `[decision_date_i, review_date_i]` 的基准收益（§4.5）；`e_i = nr_i − b_i`。均值一律为**按决策周期等权**的算术平均（不是按金额加权、不是复利）。

| # | 指标 key | 中文 | 公式 | 观察数 n / 空值边界 |
|---|---|---|---|---|
| 1 | `netReturn` | 平均净收益率（费后，按周期等权） | `mean(nr_i)` | n = count(nr_i ≠ null)；n=0 → null |
| 2 | `benchmarkReturn` | 平均基准收益率（预登记基准，同周期窗口） | `mean(b_i)` | n = count(b_i ≠ null)；n=0 → null |
| 3 | `excessReturn` | 平均超额收益率 | `mean(e_i)`（仅 nr、b 均非空） | n = count(e_i ≠ null)；n=0 → null |
| 4 | `winRate` | 胜率 | `Σ win_i / reviewedCount` | n = reviewedCount；为 0 → null |
| 5 | `profitFactor` | Profit Factor | `Σ max(np_i, 0) / abs(Σ min(np_i, 0))` | 分母 = 0（无亏损/全 0）→ **null**（不写 Infinity）；`observations.profitFactor = reviewedCount`（值 null 时 n 仍为 reviewedCount）；reviewedCount=0 → null |
| 6 | `maxDrawdown` | 最大回撤（正幅 0..1） | 复合净值序列：`E_0=1`；`E_i=E_{i−1}×(1+nr_i)`；`Peak_i=max(E_0..E_i)`；`dd_i=1−E_i/Peak_i`；`maxDrawdown=max(dd_i)` | 顺序 `(review_date ASC, decision_id ASC)`；nr_i=null 跳过该周期；无合法周期 → null |
| 7 | `avgMae` | 平均 MAE | `mean(mae_i)` | n = count(mae_i ≠ null)；n=0 → null |
| 8 | `avgMfe` | 平均 MFE | `mean(mfe_i)` | n = count(mfe_i ≠ null)；n=0 → null |
| 9 | `fees` | 费用合计（买入+卖出全部费用） | `Σ fee_i` | reviewedCount=0 → null；2 位金额 |
| 10 | `turnover` | 预算口径单边换手 | `Σ(buy_i + sell_i) / (2 × Σ budget_i)` | reviewedCount=0 或 Σbudget=0 → null；6 位比值 |
| 11 | `feeRatio` | 费用/买入金额 | `fees / Σ buy_i` | Σbuy=0 → null |
| 12 | `totalNetPnl` | 费后净盈亏合计 | `Σ np_i` | reviewedCount=0 → null；2 位金额 |
| 13 | `avgNetPnl` | 平均费后净盈亏 | `totalNetPnl / reviewedCount` | reviewedCount=0 → null；2 位金额 |
| 14 | `stdNetReturn` | 净收益样本标准差（描述性） | `sqrt(Σ(nr_i−mean(nr))²/(n−1))` | n<2 → null；6 位 |
| 15 | `stdExcessReturn` | 超额样本标准差（描述性） | `sqrt(Σ(e_i−mean(e))²/(n−1))` | n<2 → null；6 位 |

**固定附带字段**：`metrics.definitionsVersion = "EVAL_STD_V1"`；`metrics.scope = "REVIEWED_CYCLES"`（所有指标只在 `R` 上计算）；`metrics.observations` 覆盖**全部 15 个指标 key**：`netReturn, benchmarkReturn, excessReturn, winRate, profitFactor, maxDrawdown, avgMae, avgMfe, fees, turnover, feeRatio, totalNetPnl, avgNetPnl, stdNetReturn, stdExcessReturn`。规则：`winRate`/`profitFactor` 的 n = `reviewedCount`；`fees`/`turnover`/`feeRatio`/`totalNetPnl`/`avgNetPnl` 的 n = `reviewedCount`（聚合输入周期数，即使值为 null 也报 n）；`netReturn`/`benchmarkReturn`/`excessReturn`/`avgMae`/`avgMfe`/`stdNetReturn`/`stdExcessReturn` 的 n = 非空观察数；`maxDrawdown` 的 n = 参与序列的非空 `net_return` 周期数。**`profitFactor` 值为 null（无亏损或全 0）时 `observations.profitFactor` 仍为 `reviewedCount`，不是 0**；`winRate=0` 是正常数值。**不提供**「全部样本含未复盘」的替代指标，也不把未复盘当 0 收益。

**主指标映射（`primaryMetric` 来自 3-08 冻结；5 个枚举）：**

| `primaryMetric` | `primaryMetricValue` | `primaryMetricN` |
|---|---|---|
| `NET_RETURN` | `metrics.netReturn` | `observations.netReturn` |
| `EXCESS_RETURN` | `metrics.excessReturn` | `observations.excessReturn` |
| `MAX_DRAWDOWN` | `metrics.maxDrawdown` | `observations.maxDrawdown` |
| `WIN_RATE` | `metrics.winRate` | `observations.winRate` |
| `PROFIT_FACTOR` | `metrics.profitFactor` | `observations.profitFactor` |

**舍入与数值规则（实现/测试必须按此）：**

- 金额（`fees`、`totalNetPnl`、`avgNetPnl`）2 位小数；比率/收益/回撤/标准差 6 位小数；统一 HALF_UP。中间计算用 `BigDecimal` + `MathContext.DECIMAL128`，只在落值处 `setScale`；不得用 double 累加。
- 均值：`sum / n`（DECIMAL128）后 `setScale(6, HALF_UP)`；`avgNetPnl = totalNetPnl / reviewedCount` 后 `setScale(2, HALF_UP)`。
- `maxDrawdown`：每一步 `E_i` 先算再 `setScale(6, HALF_UP)`，`Peak_i` 用该 `E_i`；`dd_i` 再 `setScale(6, HALF_UP)`；`max(dd_i)` 取最大。
- `stdNetReturn/stdExcessReturn`：用已落盘（6 位）的 `nr_i`/`e_i` 计算；`sqrt` 后 `setScale(6, HALF_UP)`。
- 任何缺失/无定义都返回 `null`（不写 0、不写占位 0.0）；`observations` 说明该指标基于多少条。`fees`/`totalNetPnl` 等在 `reviewedCount=0` 时为 null（不是 0）。
- 比较门槛时使用已发布的 6 位 `primaryMetricValue`（避免「手算精度」争议）；`successCriteria.threshold` 用 3-08 冻结的十进制字符串，`BigDecimal.compareTo`。
- 不在 v1 正式支持：Sharpe、Sortino、Calmar、年化收益、IR、t 值/p 值、置信区间、基准等权、自由流通市值加权、分红/复权调整（列入 subsequent/未验；见 §12）。

### 4.5 基准与超额（按预登记基准；HEADS UP：与 3-06 硬编码的差异）

- **基准来源**：`quant_experiment.benchmark_json`（3-08 冻结，形如 `{benchmarkCode:"IDX-000300", methodVersion:"INDEX_CLOSE_V1"}`）。为 null → 缺省 `IDX-000300` + `INDEX_CLOSE_V1`，并加 warning `BENCHMARK_DEFAULTED_000300`。
- **解析**：`quant_benchmark` 按 `benchmark_code` 取 ACTIVE 行；要求 `benchmark_type=INDEX` 且 `method_version=INDEX_CLOSE_V1`；取 `index_code` → `market_index_bar.index_code`。解析失败/方法不支持 → `benchmarkResolved=false`，warning `BENCHMARK_UNRESOLVED`，所有 `b_i=null`。
- **逐周期基准**：先 `ratio = close(index, review_date_i) / close(index, decision_date_i)` 以 **8 位 HALF_UP** 求得，再 `b_i = (ratio − 1)` 取 **6 位 HALF_UP**（与 3-06 `DecisionReviewService` 的公式逐位一致，便于对拍）；任一侧缺 close 或 close ≤ 0 → `b_i = null`（该观测不参与 `benchmarkReturn`/`excessReturn`，计 `benchmarkMissing`，warning `BENCHMARK_DATA_MISSING`）。
- **超额**：`e_i = nr_i − b_i`（两者 6 位；差用 BigDecimal 精确后 6 位）；任一 null → null。
- **与 3-06 review 的关系**：`quant_decision_review.benchmark_return` 是 `DecisionReviewService` 用 `market_index_bar.index_code='000300'`（硬编码，`selectBenchmarkClose`）+ `[decision_date, review_date]` 收盘算出的值。3-09 **不修改 review 行**；报告聚合使用本节的 `b_i`；样本行/详情另给 `reviewBenchmarkReturn`（原值）与差异 warning `REVIEW_BENCHMARK_BASIS_DIFFERS`（两者差 > 1e-6 时计数）。当实验基准就是 `IDX-000300` 时两者应相等（AC-09 对拍）。
- **不对回测基准做跨期比较**：3-08 `BacktestRun.metrics.benchmarkTotalReturn` 是回测窗口的复利基准，不是前瞻逐周期配对；不把它当评估基准，也不把它计入评估 verdict。

### 4.6 门槛、EXPLORATORY 与正式结论状态机

**门槛条件（全部满足才是 `READY` / `FORMAL`）：**

- G1 `windowClosed`：`asOfDate ≥ effectiveWindowEnd`（窗口已关；`effectiveWindowEnd = min(window_end_date, stopAfterDate)`）；
- G2 `formalSampleCount ≥ minSamples`（**分母口径**：预登记且到评价时点的决策周期 → 排除规则 → 正式资格之后；不是 `reviewedCount`）；
- G3 `primaryMetricN ≥ minSamples`（预登记主指标在当前 reviewed 正式样本上的合法观察数 ≥ minSamples；0 个观察不能靠分母凑数）；
- G4 结论判定：未触发停止规则时按冻结 `successCriteria` 比较 `primaryMetricValue`；触发停止规则 → `STOPPED_BY_RULE`；主指标值 null → `INCONCLUSIVE`。

**判定顺序（确定性；每个报告一次性计算，不是可回写的持久状态）：**

```text
if !windowClosed:                         sampleStatus=WINDOW_OPEN;               conclusionLevel=EXPLORATORY; verdict=null
else if stopFired && !(G2 && G3):         sampleStatus=STOPPED_BEFORE_THRESHOLD;  conclusionLevel=EXPLORATORY; verdict=null
else if !G2:                              sampleStatus=INSUFFICIENT_SAMPLE;        conclusionLevel=EXPLORATORY; verdict=null
else if !G3:                              sampleStatus=INSUFFICIENT_PRIMARY_METRIC; conclusionLevel=EXPLORATORY; verdict=null
else if stopFired:                        sampleStatus=READY; conclusionLevel=FORMAL; verdict=STOPPED_BY_RULE
else if primaryMetricValue == null:       sampleStatus=READY; conclusionLevel=FORMAL; verdict=INCONCLUSIVE
else if compare(primaryMetricValue, successCriteria.operator, successCriteria.threshold):
                                          sampleStatus=READY; conclusionLevel=FORMAL; verdict=CRITERIA_MET
else:                                     sampleStatus=READY; conclusionLevel=FORMAL; verdict=CRITERIA_NOT_MET
```

| sampleStatus | conclusionLevel | verdict | 含义（诚实文案） |
|---|---|---|---|
| `WINDOW_OPEN` | EXPLORATORY | null | 窗口未关（asOf < effectiveWindowEnd）：仅探索性描述，不能下正式结论 |
| `STOPPED_BEFORE_THRESHOLD` | EXPLORATORY | null | 预登记停止规则已触发，但样本/观察数未达 minSamples：无正式结论 |
| `INSUFFICIENT_SAMPLE` | EXPLORATORY | null | 窗口已关，但 `formalSampleCount < minSamples`：无正式结论 |
| `INSUFFICIENT_PRIMARY_METRIC` | EXPLORATORY | null | 分母够，但主指标观察数 < minSamples：无正式结论 |
| `READY` | FORMAL | `CRITERIA_MET` | 达到预登记成功标准（**仅限本实验窗口与样本**；不是「策略有效」） |
| `READY` | FORMAL | `CRITERIA_NOT_MET` | 未达到预登记成功标准（负结论合法，不改写/不隐藏） |
| `READY` | FORMAL | `STOPPED_BY_RULE` | 预登记停止规则触发（即使主指标看似达标，也不得给 CRITERIA_MET） |
| `READY` | FORMAL | `INCONCLUSIVE` | 达成门槛但主指标无定义（如 profitFactor 无亏损交易 → null）：无法判定 |

- `EXPLORATORY` 一律 `verdict=null`；`blockingReasons` 给出原因码（`WINDOW_NOT_CLOSED` / `INSUFFICIENT_SAMPLE` / `INSUFFICIENT_PRIMARY_METRIC` / `STOPPING_RULE_FIRED`），可多条并存。
- `conclusionLevel=FORMAL` 只允许 `sampleStatus=READY`；`verdict` 非空的唯一情形。`blockingReasons=[]`。
- `verdictReason` 记入判定表达式（如 `EXCESS_RETURN 0.012345 >= 0 → true`、`STOPPED_BY_RULE: stopIfDrawdownExceeds=0.2, maxDrawdown=0.231000`、`PRIMARY_METRIC_UNDEFINED: profitFactor=null (NO_LOSSES)`）。
- `CRITERIA_MET`/`CRITERIA_NOT_MET` 只由 `successCriteria` 决定；`primaryMetricValue` 或 `primaryMetricN` 的展示不构成额外判定；不下「显著/不显著」结论。正式判定作用于该实验全部正式样本（不按 source 分层）；详见 §4.8。
- **PF=null / winRate=0 的 n 与状态**：`observations.winRate = observations.profitFactor = reviewedCount`；若 `primaryMetric=PROFIT_FACTOR` 且无亏损（值 null）但 G1–G3 全过（G3 用 n=reviewedCount≥minSamples）→ `READY` + `FORMAL` + `verdict=INCONCLUSIVE`（**不是 EXPLORATORY**）；`winRate=0` 是合法值，按 `successCriteria` 正常比较。
- 报告间没有可回写的状态：同一实验可有多份 asOf 不同的报告；每份各自记录当时状态；不能用后来的报告覆盖旧报告。

### 4.7 停止规则（3-08 只冻结，3-09 解释）

| 3-08 冻结字段 | 3-09 解释（v1） |
|---|---|
| `stopAfterDate` | 预登记评估截止日（≥ windowStart）。`effectiveWindowEnd = min(window_end_date, stopAfterDate)`；本报告 frame 取 `decision_date ≤ effectiveWindowEnd`；`windowClosed = asOfDate ≥ effectiveWindowEnd`；warning `WINDOW_TRUNCATED_BY_STOP_AFTER_DATE` 若生效。超过 stopAfterDate 的决策不入 frame（仍可 `outOfFrameCount`）。 |
| `stopIfDrawdownExceeds` ∈ (0,1) | 用 §4.4 `maxDrawdown`（reviewed 正式样本、复合序列、同一顺序）判断：`maxDrawdown > threshold` 严格大于才触发；`stopIfDrawdownExceeds` 为空不判。 |
| `stopIfLossStreak` (1..100) | 同一顺序（`review_date ASC, decision_id ASC`）从尾部数连续 `nr_i < 0` 的周期数；`nr_i ≥ 0` 或 null 中断；`observedLossStreak ≥ threshold` 触发。 |

**`stopping_json`（始终输出）：** `{stopAfterDate, effectiveWindowEnd, windowClosed, stopIfDrawdownExceeds, stopIfLossStreak, fired, triggered:[...], maxDrawdown, observedLossStreak}`。

- `fired = triggered 非空`；触发项记 `STOP_IF_DRAWDOWN_EXCEEDS` / `STOP_IF_LOSS_STREAK`。
- 触发且 G2、G3 全满足 → `READY` + `verdict=STOPPED_BY_RULE`（**不得** `CRITERIA_MET`）；触发且门槛未满足 → `STOPPED_BEFORE_THRESHOLD`（EXPLORATORY）。
- **3-10 边界**：一旦任一报告 `stopping.fired=true`，3-10 不得继续为该实验新增样本/决策（由 3-10 实现）；3-09 只给事实，不自动确认/停单。`stopIfDrawdownExceeds`/`stopIfLossStreak` 触发的规则不改 frame（只有 `stopAfterDate` 截断窗口）。

### 4.8 人工 vs 规则公平对照（`MANUAL_VS_RULE_V1`，描述性）

**定位**：同一预登记实验内的**描述性**分区与配对差异；**无 verdict、无显著性检验、无「人工优于规则 / 规则优于人工」结论**。不是第二套预登记假说：对照只能使用该实验冻结的窗口、排除规则、正式资格、指标集合；要比较其它维度必须另登记实验。**预登记**体现为：分组来自 `quant_decision.source`，样本只能来自本实验已冻结的 frame，不得事后挑选比较区间/指标/组别；样本计数包含未交易/未闭环/被排除。

**来源构成与主指标判定**：3-06 允许 RULE 与 MANUAL 决策都通过 `experiment_id` 关联同一实验；`successCriteria` 的正式判定作用于该实验的**全部正式样本**（不按 `source` 过滤）。因此 `CRITERIA_MET` 是对「该实验实际样本组成」的判定，不单独代表规则策略或人工决策的优劣；报告必须披露来源构成（`comparison.groups` 计数）。若只评估 RULE 策略，应另登记只纳入 RULE 决策的实验。

**对照集合（comparison set）**：

- 来自 `formalSample ∩ REVIEWED`（与报告指标同一批，口径一致）；且
- 该决策的全部 `quant_decision_item.code` ⊆ 实验 `quant_experiment.universe_snapshot_id` 的 `quant_universe_snapshot_item.code`（**同股票池/同行业口径**；不在者只从对照中剔除并在 `comparison.excludedFromComparison` 计数/原因 `OUTSIDE_EXPERIMENT_UNIVERSE`，**仍留在正式样本与结论指标里**）。

**分组**：`source ∈ {RULE, MANUAL}`（3-06 固定枚举）。`groups[g]` = `{counts, sampleCount, reviewedCount, formalSampleCount, comparisonEligibleCount, deviationCount, metrics}`；其中 `counts` 与报告 `counts` **同结构**（完整漏斗：linkedCount/frameCount/pendingDueCount/notConfirmedCount/sampleCount/excludedCount/excludedByReason/afterExclusionCount/nonFormalCount/nonFormalByReason/formalSampleCount/reviewedCount/openCount/noTradeCount/cancelledCount/outOfFrameCount/dispositionReasonCounts/orderOutcomes），只统计 `source=g` 的决策。`sampleCount = counts.sampleCount`（**完整分母，含 excluded/nonFormal/未交易/未闭环**）、`reviewedCount = counts.reviewedCount`、`formalSampleCount = counts.formalSampleCount`、`comparisonEligibleCount` = 对照集合中该 source 的已复盘数、`deviationCount`（最新 review audit=DEVIATION 的 inFormalSample 数，仅披露）、`metrics`（仅在对照集合上按 §4.4 同公式重算，无则 null）。**对平断言：`groups.RULE.counts + groups.MANUAL.counts == 报告 counts`（逐字段）**。

**公平性 checks（每个给 `PASS/FAIL/UNKNOWN` + detail；任一 FAIL → `NOT_COMPARABLE`）：**

| check | 要求 | 可验证依据（`detail` 写计数/ID/规则版本） |
|---|---|---|
| `SAME_PRE_REGISTERED_EXPERIMENT` | 两侧都来自同一 `experimentId` + 同一 `definitionHash`、在冻结窗口内且 `decision_date ≥ DATE(registered_at)` | 全部样本 `decision.experiment_id = experimentId` + `experiment.definition_hash` 一致；frame 以 `decision_date ≥ DATE(registered_at)` 过滤（counts/样本行可核对） |
| `SAME_AS_OF_AND_WINDOW` | 两侧用同一 `asOfDate`、同一窗口/评估口径 | 单报告只有一个 `asOfDate`/`effectiveWindowEnd`；两侧 counts 来自同一 frame |
| `SAME_FORMAL_ELIGIBILITY_AND_EXCLUSIONS` | 两侧同一 `exclusionRules`/正式资格（同一套样本规则） | 同一 builder/同一 `exclusionRules` 应用于两侧；样本行 `excluded/exclusionReasons/formalEligible/formalReasons` 可复核 |
| `SAME_EXECUTION_POLICY` | 全部正式样本 `NEXT_OPEN + MARKET + DAY`，开盘前确认/建单 | 全部 formalSample 行 `formalEligible=true`（F-05..F-08 全过：as-of 订单 policy/signal/trade/create_time 已逐单检查） |
| `SAME_FEE_SCHEDULE` | 两侧都经同一 trade 撮合链/同一 `trade_instrument` 费率规则；实际费用由成交决定 | 两侧全部 fills 来自同一 trade 链，`trade_fill.commission/stamp_duty/transfer_fee` 为实际计费字段；披露 `groups[g].metrics.feeRatio`（同字段口径）；**无独立费率版本表** → limitation `FEE_SCHEDULE_NOT_VERSIONED` |
| `SAME_UNIVERSE_SCOPE` | 对照集合的决策项 ⊆ 同一 `universe_snapshot_id` 成员 | 对照集合按 `quant_universe_snapshot_item`（`experiment.universe_snapshot_id`）成员过滤；`excludedFromComparison` 计数/原因可核 |
| `PAIR_SAME_DATE_ACCOUNT_BUDGET` | 配对键 `(decision_date, account_id, total_budget)`；该键下 RULE=1 且 MANUAL=1 才成对 | 样本行 `decisionDate/accountId/totalBudget` → `pairKey`；`eligiblePairCount` 与 `pairing.pairs[]` 可重算 |

`checks[].detail` 必须写可验证依据（计数/ID/规则版本）；每个 check 的 `status` 可由上述数据复算（AC-13）。

**配对（`pairing`）：**

- 键：`decision_date | account_id | total_budget`（预算按 2 位规范串）；在对照集合内按 source 计数：恰 1+1 成对；两侧都有但 1:k(k≠1) → `ambiguousKeyCount`（不成对）；只有一侧 → `unpairedRuleCount` / `unpairedManualCount`。
- 每对：`netReturnDiff = manual.netReturn − rule.netReturn`；`excessReturnDiff = manual.excessReturn − rule.excessReturn`（任一 null → 该对对应 diff 为 null，不进该指标 n）。`manualWins/ruleWins/ties` 按 netReturnDiff 的 `>0 / <0 / =0` 计数。
- 汇总：`eligiblePairCount`、`meanNetReturnDiff`、`medianNetReturnDiff`、`meanExcessReturnDiff`、`medianExcessReturnDiff`（6 位，按有效对的非空 diff），`pairedNetReturnN`、`pairedExcessReturnN`；`pairs[]`（最多全量，明细在 payload；样本行有 `pairKey` 可查）。
- `comparison.status`（与详设 §4.7 第 9 步一致）：任一组 `comparisonEligibleCount=0` → `INSUFFICIENT`（`checks=[]`）；否则任一 check `FAIL` → `NOT_COMPARABLE`；否则有 check `UNKNOWN` 或 `eligiblePairCount=0` → `DESCRIPTIVE_ONLY`（可看分组统计，无配对差异）；否则 `COMPARABLE`。`comparable = (status == COMPARABLE)`。
- 文案纪律：只写「描述性配对差异，不构成人工/规则优劣结论，不做显著性检验」；不写 p 值、不写「显著」、不写「更好」作为结论。

### 4.9 不确定性披露与措辞纪律

- 报告固定 `disclaimer`（进入 canonical payload）：说明「本报告按预登记口径给出评估结论或探索性描述，不构成投资建议；`CRITERIA_MET` 仅限该实验窗口、样本与指标，不代表对未来收益的承诺，也不可外推」。
- `metrics.stdNetReturn` / `stdExcessReturn` 与各项 `observations` 给出效应大小与离散度；**不做**显著性检验、不报 p 值、不声称「显著/有效」。
- 固定 limitations（按适用）：`SMALL_SAMPLE_NO_STATISTICAL_INFERENCE`、`EVALUATION_MEAN_BY_CYCLE`、`MAX_DRAWDOWN_COMPOUNDED_CYCLE_SEQUENCE`、`TURNOVER_BUDGET_BASED`、`BENCHMARK_INDEX_CLOSE_V1`、`REVIEW_MAE_MFE_WINDOW_USER_SELECTED`、`AS_OF_BY_BUSINESS_DATE`、`OVERLAPPING_RETURNS_POSSIBLE`、`NO_STATISTICAL_SIGNIFICANCE_TEST`、`NOT_INVESTMENT_ADVICE`、`ORDER_ASOF_STATUS_APPROXIMATE`、`FEE_SCHEDULE_NOT_VERSIONED`；并原样带入实验登记的 `limitations_json`（如 `SURVIVORSHIP_BIAS_RISK`、`UNIVERSE_FROZEN_AT_ASOF`、`DAILY_BAR_NO_VISIBLE_AT`、`UNADJUSTED_PRICE` 等）。
- warnings 原样带入实验的 `warnings_json`（如行业非官方、MIN_SAMPLES_BELOW_RECOMMENDED），再加本报告的产生项（§4.5/§4.6/§4.7 与 `WINDOW_ENDED_BEFORE_REGISTRATION`、`NON_FORMAL_SAMPLES_PRESENT`、`EXCLUDED_SAMPLES_PRESENT`、`REVIEWS_AFTER_ASOF_EXCLUDED` 等）。
- **措辞禁用**（payload / markdown / verdictReason / FE 文案；测试扫描）：`策略有效`、`验证通过`、`推荐买入`、`稳赚`、`保证收益`、`跑赢大盘`（作为结论）；全文扫描（disclaimer 也不含禁用词）。`CRITERIA_MET` 的展示文案固定为「达到预登记成功标准（仅限本实验窗口与样本）」。

---

## 五、评估报告快照、reportHash 与导出

### 5.1 报告对象与生命周期

- 一次 `POST /quant/research/evaluations` 计算并落库**一份不可变报告**（`quant_evaluation_report` 1 行 + `quant_evaluation_sample` N 行）。无 DRAFT、无 RUNNING、无修改/删除接口；不提供回填/覆盖。
- `reportId = EV-<yyyyMMdd(asOfDate)>-<8hex>`（≤48）；列表按 `generatedAt DESC, reportId DESC`；`GET` 只读。
- 报告是**快照**：后续新 review、新决策、状态变化不改变旧报告；要反映新数据只能再次 POST（产生新 reportHash 的新报告）。同一实验可有多份（不同 asOfDate 或同 asOfDate 新数据）。
- 报告不写回 experiment/decision/review；只写 `quant_evaluation_report`、`quant_evaluation_sample`、`audit_log`。

### 5.2 payload 结构（必含键；完整 JSON 示例见详设 §5.1）

```json
{
  "schemaVersion": "r3-eval-v1",
  "ruleVersion": "EVAL_STD_V1",
  "experimentId": "EXP-20261227-ac066181",
  "experimentDefinitionHash": "<sha256>",
  "experiment": { "experimentId": "...", "experimentGroupId": "...", "versionNo": 1, "title": "...", "hypothesis": "...",
                  "falsificationCondition": "...", "primaryMetric": "EXCESS_RETURN", "successCriteria": {"operator": ">=", "threshold": "0"},
                  "minSamples": 30, "sampleUnit": "DECISION_CYCLE", "windowStartDate": "...", "windowEndDate": "...", "effectiveWindowEnd": "...",
                  "exclusionRules": {...}, "stoppingRules": {...}, "benchmark": {...}, "registeredAt": "...", "registeredBy": "...",
                  "definitionHash": "<sha256>" },
  "asOfDate": "2026-12-28",
  "windowClosed": true,
  "conclusionLevel": "EXPLORATORY",
  "sampleStatus": "INSUFFICIENT_SAMPLE",
  "verdict": null,
  "verdictReason": null,
  "blockingReasons": ["INSUFFICIENT_SAMPLE"],
  "primaryMetric": "EXCESS_RETURN",
  "successCriteria": {"operator": ">=", "threshold": "0"},
  "minSamples": 30,
  "primaryMetricValue": null,
  "primaryMetricN": 0,
  "counts": { "...": "见详设 §5.1；含 linkedCount/frameCount/pendingDueCount/notConfirmedCount/sampleCount/excludedCount/excludedByReason/nonFormalCount/nonFormalByReason/formalSampleCount/reviewedCount/openCount/noTradeCount/cancelledCount/outOfFrameCount/dispositionReasonCounts/orderOutcomes" },
  "metrics": { "definitionsVersion": "EVAL_STD_V1", "scope": "REVIEWED_CYCLES", "...": "见 §4.4" },
  "comparison": { "comparisonVersion": "MANUAL_VS_RULE_V1", "status": "INSUFFICIENT", "...": "见 §4.8" },
  "stopping": { "stopAfterDate": null, "effectiveWindowEnd": "2026-12-25", "windowClosed": true, "fired": false, "triggered": [] },
  "warnings": [ {"code": "WINDOW_ENDED_BEFORE_REGISTRATION"} ],
  "limitations": ["SMALL_SAMPLE_NO_STATISTICAL_INFERENCE", "..."],
  "refs": { "experimentId": "...", "datasetVersionId": "DSV-...", "universeSnapshotId": "US-...", "strategyVersionId": "SV-...", "backtestRunId": "BT-...", "benchmarkCode": "IDX-000300", "benchmarkMethodVersion": "INDEX_CLOSE_V1", "universeSnapshotItemCount": 123 },
  "sampleDigest": "<sha256>",
  "disclaimer": "本报告按预登记口径给出评估结论或探索性描述，不构成投资建议；CRITERIA_MET 仅限该实验的窗口、样本与指标，不代表对未来收益的承诺，也不可外推。"
}
```

- 报告详情还包括：`reportId`、`reportHash`、`generatedBy`、`generatedAt`、`markdown`（可选）、`reused`（仅 POST 响应）。`reportId/generatedAt/generatedBy/markdown/reused` **不进入** canonical payload 与 reportHash。
- 逐决策明细在 `quant_evaluation_sample` 与 `GET .../{reportId}/samples`（样本行字段见详设 §2.3 / §6.3），不塞进 payload；payload 的 `sampleDigest` 覆盖样本行内容。

### 5.3 `sampleDigest`、`reportHash` 与幂等

- **`sampleDigest`** = `SHA-256(R2CanonicalJson.canonical(samplesSortedByDecisionId))`；`samplesSortedByDecisionId` 是样本行规范化对象数组（字段：`decisionId, decisionDate, accountId, source, disposition, dispositionReason, excluded, exclusionReasons, formalEligible, formalReasons, inFormalSample, inMetric, reviewId, reviewDate, netReturn, netPnl, benchmarkReturn, excessReturn, reviewBenchmarkReturn, mae, mfe, win, fees, buyAmount, sellAmount, totalBudget, pairKey`）。
- **`reportHash`** = `SHA-256(R2CanonicalJson.canonical(payload))`（canonical 规则沿用 3-08 `R2CanonicalJson`：键升序、无空白、十进制规范化、数组保持给定顺序）。payload 中 `sampleDigest` 把样本行绑定进来。
- **幂等**：同 `(experiment_id, report_hash)` 已存在 → 不新建，返回既有报告并置 `reused=true`（不新增样本行、不写新 audit）。同 `requestId`：已存在且 `request_hash` 相同 → 返回原报告（即使之后数据已变，也不重算；`reused=true`）；`request_hash` 不同 → 1000 `REQUEST_ID_CONFLICT`。`request_hash = SHA-256(canonical({experimentId, asOfDate, ruleVersion}))`。
- **并发**：取自然键锁 `R2WriteGuard.withNaturalKeyLock("ev", experimentId + "|" + asOfDate, …)`（`hakira:r2:mk:ev:<sha16>`，锁跨越事务提交）；超时 1000 `CONCURRENT_EVALUATE_RETRY`；`uk_eval_exp_hash` 与 `uk_eval_request` 做最后防线；`DuplicateKeyException` → 重读 requestId / (experiment, report_hash) → 返回 reused。
- **无 UPDATE/DELETE**：不提供修订接口；报告行插入后不再改。`GET`/导出不写表。

### 5.4 导出（v1：JSON + Markdown）

- `GET /quant/research/evaluations/{reportId}/export?format=json|markdown`（`QUANT_VIEW`，只读）：`format=json` → `application/json; charset=UTF-8`，内容为 canonical payload（与 reportHash 对应）；`format=markdown` → `text/markdown; charset=UTF-8`，内容为 `markdown` 列；`Content-Disposition: attachment; filename="evaluation-<reportId>.json|md"`。
- Markdown 由 payload 确定性渲染（同一 payload 同文本；测试 AC-19）；不含 reportId/generatedAt（或只在页脚附非 hash 元信息，需模板固定）。导出为原始响应（不包 `Result<T>`），与既有报表 CSV 导出风格一致；非法 format → 1000 `INVALID_EXPORT_FORMAT`（在写响应头之前判定）。
- 不做 PDF / Excel / CSV 导出，不做图表图片导出。

---

## 六、数据模型与迁移（概要；完整 DDL 见详设 §2）

**新增 2 张表（独立新表；不改旧表/旧列/旧数据；无 FK/触发器；`ENGINE=InnoDB utf8mb4_unicode_ci`、`datetime(3)`、JSON 按项目惯例）：**

| # | 表 | 用途 / 关键约束 |
|---|---|---|
| 1 | `quant_evaluation_report` | 评估报告头/快照：`report_id` PK、`experiment_id`、`experiment_definition_hash`、`as_of_date`、`schema_version`、`rule_version`、`conclusion_level`、`sample_status`、`verdict`、`primary_metric`、`success_criteria_json`、`min_samples`、`primary_metric_value`、`primary_metric_n`、`sample_count`、`formal_sample_count`、`reviewed_count`、`blocking_reasons_json`、`counts_json`、`metrics_json`、`comparison_json`、`stopping_json`、`warnings_json`、`limitations_json`、`refs_json`、`sample_digest`、`payload_json`、`markdown`、`report_hash`、`request_id`、`request_hash`、`generated_by`、`generated_at`；UK `(experiment_id, report_hash)`、UK `(request_id)`、索引 `(experiment_id, as_of_date, generated_at)` / `(conclusion_level, generated_at)`。 |
| 2 | `quant_evaluation_sample` | 每报告逐决策样本快照：PK `(report_id, decision_id)`；`decision_date`、`account_id`、`source`、`disposition`、`disposition_reason`、`excluded`、`exclusion_reasons_json`、`formal_eligible`、`formal_reasons_json`、`in_formal_sample`、`in_metric`、`review_id`、`review_date`、`net_return`、`net_pnl`、`benchmark_return`、`excess_return`、`review_benchmark_return`、`mae`、`mfe`、`win`、`fees`、`buy_amount`、`sell_amount`、`total_budget`、`pair_key`、`detail_json`；索引 `(report_id, disposition, source)`、`(decision_id)`。 |

- **迁移文件**：`file/phase46_evaluation_report.sql`（**拟**，最终编号由 Lead 分配）；只 `CREATE TABLE IF NOT EXISTS`，无 ALTER / 无 seed / 无 DROP；登记 `scripts/db-init.sh` 与 `docs/conventions/目录约定.md`（Lead 负责）。
- **回退**：不自动 DROP；停用新 API 即停止新增报告；旧表/旧接口不受影响。若清理新表须用户确认 + 备份后人工处理。
- 不改旧表；不建外键；唯一约束只做幂等/并发兜底，业务校验在应用层。

---

## 七、API 概要（经 gateway 9000 → quant 9045；完整契约见详设 §6）

| 方法与路径 | 权限 | 用途 |
|---|---|---|
| `POST /quant/research/evaluations` | `QUANT_MANAGE` + 非空 `X-User-Name` | 同步计算并落库（或复用）一份评估报告；body `{experimentId, asOfDate, requestId?}` → 报告详情 + `reused`。同一 asOf 新数据 → 新报告。 |
| `GET /quant/research/evaluations` | `QUANT_VIEW` | 报告列表（`experimentId?`, `conclusionLevel?`, `sampleStatus?`, `verdict?`, `asOfFrom?`, `asOfTo?`, `limit?`, `offset?`；真实 `total`） |
| `GET /quant/research/evaluations/{reportId}` | `QUANT_VIEW` | 报告详情（payload 字段 + `reportHash`/`generatedBy`/`generatedAt` + `markdown`+ `reused?`） |
| `GET /quant/research/evaluations/{reportId}/samples` | `QUANT_VIEW` | 逐决策样本（`source?`, `disposition?`, `excluded?`, `formalEligible?`, `inFormalSample?`, `inMetric?`, `limit?`(默认 50 最大 200), `offset?`；真实分页，按 `decision_date, decision_id` 升序） |
| `GET /quant/research/evaluations/{reportId}/export`（`format=json` 或 `format=markdown`） | `QUANT_VIEW` | 下载 JSON / Markdown（原文件，`Content-Disposition`）；GET 只读 |

- **通用约定**：统一 `Result<T>`（GET/POST 的 JSON）；成功 `resultCode=0`；业务失败 `resultCode=1,errorCode=1000`，`errorInfo` 以稳定 reasonCode 开头（`REASON_CODE: 说明`）；日期 `yyyy-MM-dd`；空值 `null`（不写 0）；列表 `{items,total,limit,offset}` 且 `total` 是真 COUNT；未知 `reportId` → 1000 `EVALUATION_NOT_FOUND`；无 record 的列表 200 + `items=[]`。
- **错误/原因码（稳定，完整见详设 §6.4）**：`EXPERIMENT_NOT_FOUND`、`EXPERIMENT_NOT_REGISTERED`、`INVALID_AS_OF_DATE`、`AS_OF_NOT_TRADING_DAY`、`AS_OF_IN_FUTURE`、`AS_OF_BEFORE_REGISTRATION`、`AS_OF_BEFORE_WINDOW_START`、`CALENDAR_NOT_COVERED`、`EVALUATION_NOT_FOUND`、`INVALID_EVALUATION_REQUEST`、`REQUEST_ID_CONFLICT`、`CONCURRENT_EVALUATE_RETRY`、`INVALID_EXPORT_FORMAT`、`MISSING_OPERATOR`。权限文案沿用 `QuantPermission`。
- **不新增权限码/RBAC；不改 gateway/compose**；gateway 现有 `/quant/**` 路由覆盖新路径。

---

## 八、计算位置、作业与 PHASE3-10 边界

- **计算位置 = `hakira-ledger-quant` 的 Java 同步聚合**（`EvaluationReportService` + 纯函数 Calculator；`BigDecimal`；同一 MySQL，只读 3-06/3-08/行情；写 2 张新表 + `audit_log`，同一事务）。数据量级为实验内决策周期（通常 20–200 条）+ review，单次查询走既有/新增索引，不引入 Spark/Flink。
- **无新作业/容器/主题/ops 子命令**：不建调度器、不做重试编排、不写 `quant_pipeline_run`（3-10 自己的 pipeline stage 由 3-10 负责）；不需要 Spark profile；不改 `research-ops.sh`。
- **3-10（A3）衔接**：3-10 日跑可在 `evaluation` stage 调用同一 `POST /quant/research/evaluations`（`X-User-Roles: QUANT_MANAGE`，`X-User-Name` 为受审计的操作人/服务账号，`asOfDate = tradeDate`）；幂等由 reportHash/requestId 保证（同 asOf 重跑同数据 → reused；数据变化 → 新报告）；3-10 必须：(1) 不把 `EXPLORATORY` 当正式结论；(2) 读到 `stopping.fired=true` 时停止为该实验继续新增样本（3-09 只提供事实，不自动停单）；(3) 不改 EVAL_STD 口径、不跳过预登记。
- **3-09 明确不做**：定时触发、重试/告警、失败恢复、运行账本、日跑编排、全链回放（归 3-10）。
- **性能（未验）**：单次评估查询应为毫秒~秒级；若样本极大，仍能分页读 samples（list/detail 不返回全部样本行）。实现后记录实测。
- **healthcheck**：v1 不改；如实现增加只读项（新表缺失 → WARN / 无评估数据 → WARN）不得改变旧检查与 17 容器断言。

### 8.1 A3（PHASE3-10）调用契约（显式）

- **唯一生成入口**：`POST /quant/research/evaluations`（gateway 9000 → quant 9045）；headers `X-User-Roles: QUANT_MANAGE`、`X-User-Name: <A3 受审计操作人>`（非空）；body `{experimentId, asOfDate, requestId?}`，`asOfDate = tradeDate`（必须交易日）。
- **服务方法（同进程可复用）**：`EvaluationReportService.generate(String experimentId, LocalDate asOfDate, String operator, String requestId)` → 返回报告详情（同 GET detail）。HTTP 层只做权限/请求校验后调它。
- **响应**：`Result<Map>`，data = 报告详情（§5.2 字段 + `reportId, reportHash, generatedBy, generatedAt, markdown?, reused`）。A3 至少记录/使用：`reportId, reportHash, conclusionLevel, sampleStatus, verdict, verdictReason, stopping.fired, counts.sampleCount, counts.formalSampleCount, counts.reviewedCount`。
- **幂等**：同 `(experimentId, asOfDate)` + 同数据 + 同 `EVAL_STD_V1` → 同 `reportHash` → 返回原报告 `reused=true`（A3 重试安全，不新增报告/样本行）；数据变化 → 新 `reportHash` → 新报告；`requestId` 可选（≤64；建议 `a3-<tradeDate>-<sha16(runId:attempt)>`）；同 requestId 同 payload → 原报告，异 payload → `REQUEST_ID_CONFLICT`。**没有** `(experimentId, asOfDate)` 唯一约束（同 asOf 的新数据新报告是允许的）。
- **A3 不传 run/attempt/gate 清单**：3-09 不接受也不读取 `quant_daily_*`；正式资格由 3-09 按 F-01–F-08 **独立重算**（含 `confirmed_at` 与订单 `create_time` ≤ 执行日 09:30）。A3 的正式资格 gate 应与 F-01–F-08 同口径；A3 把返回的 `reportId/reportHash` 记入自己的日跑 ledger 即可。
- **触发建议**：每个交易日收盘数据补齐后，对每个 `REGISTERED` 实验（`tradeDate ≥ DATE(registered_at)` 且 `≥ windowStartDate`）调用一次。窗口未关时 `sampleStatus=WINDOW_OPEN`（EXPLORATORY，HTTP 200）也是正常结果，A3 应接受并记录；`EXPLORATORY` 不是错误。
- **停止规则**：A3 读到报告 `stopping.fired=true` 时，应停止为该实验继续新增样本/确认（3-09 只给事实，不自动停单/确认）。
- **失败处理**：`CONCURRENT_EVALUATE_RETRY` 可重试；其余 1000（如 `AS_OF_NOT_TRADING_DAY`、`AS_OF_IN_FUTURE`、`EXPERIMENT_NOT_FOUND`）为业务拒绝，不重试、记录原因；HTTP 5xx 的重试/告警归 A3 的日跑策略；3-09 不建调度/重试/账本。
- **边界**：A3 不改 `EVAL_STD_V1` 口径、不跳过预登记、不把 EXPLORATORY 当正式结论；3-09 不写 A3 的账本/pipeline stage。

---

## 九、权限、审计与不变量

### 9.1 权限矩阵

| 动作 | 权限 | 操作人 / 审计 |
|---|---|---|
| `GET /quant/research/evaluations*`（含 samples、export） | `QUANT_VIEW` | 只读；不写 audit_log、不写任何表 |
| `POST /quant/research/evaluations` | `QUANT_MANAGE` + 非空 `X-User-Name`（trim 后 1..64） | 新报告：同事务 `audit_log`：operation `QUANT_EVALUATION_REPORT_CREATE`、entity_type `EVALUATION_REPORT`、entity_id `reportId`、detail ≤500 字（experimentId/asOfDate/conclusionLevel/sampleCount/formalSampleCount/reportHash 前 12 位）；`reused=true` 不重复审计 |
| 读 `quant_experiment` / decision / review 等 | 沿既有只读（同一 DB） | 评估服务内部只读；不改变别人接口权限 |
| 无新权限码/RBAC | — | ADMIN 已有 QUANT_VIEW/QUANT_MANAGE（phase36） |

### 9.2 审计与操作者

- 操作人只取 `X-User-Name`（不从请求 body 取）；缺失 → `MISSING_OPERATOR`；写失败回滚（审计同事务，插入失败整笔失败）。
- `POST` 成功（新建）写一条 audit_log；`reused` 返回既有不新增；GET/export 不写。
- `generated_by` = 操作人；`generated_at` = 服务器 Clock（Asia/Shanghai）毫秒。

### 9.3 不变量（实现/测试逐条覆盖）

1. **样本对平**：`frameCount = pendingDueCount + notConfirmedCount + sampleCount`；`sampleCount = excludedCount + afterExclusionCount`；`afterExclusionCount = nonFormalCount + formalSampleCount`；`formalSampleCount = reviewedCount + openCount + noTradeCount + cancelledCount`；`reviewedCount ≤ formalSampleCount ≤ sampleCount`；不把 `reviewedCount` 当分母；`groups.RULE.counts + groups.MANUAL.counts = 报告 counts`（逐字段）。
2. **评价时点与 frame**：frame 必须同时满足 experiment_id、窗口（effectiveWindowEnd）、`decision_date ≥ DATE(registered_at)`、`decision_date ≤ asOfDate`；`pendingDue`/`notConfirmed` 不入分母。
3. **正式资格**：F-01–F-08（§4.3）逐条校验（含 `frozen_at ≤ asOfEnd`）；不信任任何缓存位；不满足者 `nonFormalCount` 且不进正式指标；无订单的 no-trade 可以是正式样本；被排除/非正式样本保留在分母与样本行。
4. **门槛与诚实**：`conclusionLevel=EXPLORATORY → verdict=null`；`FORMAL → sampleStatus=READY` 且 verdict 非空；G1–G3 未满足绝不出 FORMAL；停止规则触发不得给 `CRITERIA_MET`；负结论/无结论合法；任何 payload/markdown/verdictReason 不出现禁用词句（§4.9）。
5. **指标公式**：`EVAL_STD_V1` 唯一口径（§4.4）；按 reviewed 正式样本；按周期等权；6/2 位 HALF_UP；缺数据 null 不补 0；`observations` 覆盖全部 15 指标 key（profitFactor/winRate n=reviewedCount；无亏损 PF=null 仍 n=reviewedCount）；与手算一致（AC-08/09）；不引入未列指标。
6. **基准**：按 experiment 冻结的 benchmark（缺省 000300）；逐周期 `close(review_date)/close(decision_date)−1`；≤ asOf；缺失 null 不补 0；`review.benchmark_return` 只做展示与差异 warning；不改 review 行。
7. **不可变与幂等**：报告/样本行插入后不改不删；同 `(experimentId, asOfDate, data, EVAL_STD_V1)` 同 reportHash → reused；同 requestId 同请求返回原报告，不同 → REQUEST_ID_CONFLICT；新数据 → 新报告，旧报告不变。
8. **as-of 防未来**：所有事实按业务日期 ≤ asOfDate / as-of 时间戳截断；状态按 as-of 派生；不读 asOf 之后的 review/audit/订单/成交/行情；as-of 订单状态按 §4.2 规则派生（`updated_at`/as-of fills/`trade_ops_log`），`orderOutcomes` 同口径；as-of 订单集合含 `create_time ≤ asOfEnd`。
9. **人工 vs 规则**：仅描述性（无 verdict）；只能同一预登记实验；同日期/账户/预算配对；同一 universe 成员过滤；不做显著性/优劣结论；`comparison` 不参与 `verdict`。
10. **停止规则**：按 §4.7 解释；`stopAfterDate` 只截断窗口；drawdown/streak 只改 `stopping`/verdict，不改 frame；`STOPPED_BY_RULE`/`STOPPED_BEFORE_THRESHOLD` 语义正确。
11. **写边界/安全**：GET 不写；POST 要 `QUANT_MANAGE`+操作人+audit；只写 2 新表 + `audit_log`；不写其它表；不加容器/主题/权限码；迁移可重复执行；旧接口/旧数据不变。
12. **可追溯**：报告 `refs` + samples 可回到 experiment / dataset / universe / strategy / backtest；每条样本可跳 FE-5 Decision 360（decision → order → fill → voucher）；不得用 `strategy` 字符串拼接关系。

---

## 十、FE-7 契约（概要；完整 TS 见详设 §8）

```ts
type R3ConclusionLevel = "EXPLORATORY" | "FORMAL";
type R3SampleStatus = "WINDOW_OPEN" | "INSUFFICIENT_SAMPLE" | "INSUFFICIENT_PRIMARY_METRIC" | "STOPPED_BEFORE_THRESHOLD" | "READY";
type R3Verdict = "CRITERIA_MET" | "CRITERIA_NOT_MET" | "STOPPED_BY_RULE" | "INCONCLUSIVE";
type R3EvaluationReport = {
  reportId; experimentId; asOfDate; conclusionLevel: R3ConclusionLevel; sampleStatus: R3SampleStatus; verdict: R3Verdict | null;
  primaryMetric: "NET_RETURN" | "EXCESS_RETURN" | "MAX_DRAWDOWN" | "WIN_RATE" | "PROFIT_FACTOR";
  successCriteria: { operator: ">=" | ">" | "<=" | "<"; threshold: string }; minSamples: number;
  primaryMetricValue: number | null; primaryMetricN: number; sampleCount: number; formalSampleCount: number; reviewedCount: number;
  blockingReasons: string[]; counts: R3EvaluationCounts; metrics: R3EvaluationMetrics; comparison: R3EvaluationComparison;
  stopping: R3EvaluationStopping; warnings: R3Warning[]; limitations: string[]; refs: R3EvaluationRefs;
  sampleDigest: string; reportHash: string; generatedBy: string; generatedAt: string; markdown?: string; reused?: boolean;
};
type R3EvaluationSample = { decisionId; decisionDate; accountId; source: "RULE" | "MANUAL"; disposition: "REVIEWED" | "OPEN" | "NO_TRADE" | "CANCELLED";
  dispositionReason: string | null; excluded: boolean; exclusionReasons: string[]; formalEligible: boolean; formalReasons: string[];
  inFormalSample: boolean; inMetric: boolean; reviewId: string | null; reviewDate: string | null; netReturn: number | null; netPnl: number | null;
  benchmarkReturn: number | null; excessReturn: number | null; reviewBenchmarkReturn: number | null; mae: number | null; mfe: number | null;
  win: boolean | null; fees: number | null; buyAmount: number | null; sellAmount: number | null; totalBudget: number; pairKey: string | null };
```

| 工作区 | 必须展示 / 行为 | 数据来源 |
|---|---|---|
| 评估报告列表/详情 | 按实验查看评估历史（asOfDate、conclusionLevel、sampleStatus、verdict、primaryMetricValue、generatedAt）；「生成评估快照」选择 asOfDate（交易日）→ POST → 展示结果；EXPLORATORY 为主视觉（显著标识 + blockingReasons）；FORMAL 显示 verdict 与「仅限本实验窗口与样本」限定；DISCLAIMER 常显 | `/evaluations*` |
| 样本口径 | 漏斗 counts + 对平；excluded/nonFormal 原因；reviewedCount 子集；`pendingDue`/`notConfirmed` 不入分母；reviewed 样本明细（分页）与 `decisionId` → Decision 360 跳转 | `/evaluations/{id}/samples` |
| 指标 | netReturn/benchmarkReturn/excessReturn/winRate/profitFactor/maxDrawdown/avgMae/avgMfe/fees/turnover（+固定附带）；**每项显示 n，取 `observations[*]`（15 个 key 全覆盖，含 fees/turnover/feeRatio/totalNetPnl/avgNetPnl/stdNetReturn/stdExcessReturn）**；空值显示「—」不写 0；不把 CRITERIA_MET 叫「通过/有效」 | detail.metrics |
| 对照 | RULE/MANUAL 分组计数与指标；公平性 checks；配对差异（n、均值/中位、胜平负）；状态标签（COMPARABLE/DESCRIPTIVE_ONLY/INSUFFICIENT/NOT_COMPARABLE）；大量限制文案 | detail.comparison |
| 停止规则 / 限制 | stopping 字段、triggered；warnings/limitations 原样；实验警告原样 | detail |
| 导出 | JSON / Markdown 下载按钮（调用 GET export） | `/export` |

**FE-7 硬约束**：前端不重算任何指标/统计/配对；展示后端字段原值；真实分页（total/limit/offset）不得伪造；EXPLORATORY 必须显著、不能出现「验证通过/策略有效」；`CRITERIA_MET` 只写「达到预登记成功标准（仅限本实验窗口与样本）」；样本与结论不可编辑；只读 E2E 不 POST；链接 FE-5 Decision 360 与既有实验维度页面，不复制页面；typegen 先由 Lead 更新 API-DOCUMENT/OpenAPI 后运行（不手改生成物）；`observations` 必须含全部 15 个指标 key，每项 n 由后端 observations 提供（契约测试）。

---

## 十一、验收标准（AC-01～AC-20；逐项命令/断言见详设 §10）

| ID | 场景 | 期望（可测） |
|---|---|---|
| AC-01 | 迁移/幂等/基线 | `file/phase46_evaluation_report.sql` 连跑两次无错；2 新表+索引存在；旧表行数/checksum 不变（quant_decision 2、review 1、experiment 1、snapshot 0）；无旧表 ALTER；迁移无 seed。 |
| AC-02 | 样本漏斗与对平 | fixture：窗口 [D1,D10]、registered D3；D2 窗口内但早于登记、D4/D5 已确认到期、D10 未到期、D4 DRAFT、D12 超窗口 → `frameCount`/`pendingDueCount`/`notConfirmedCount`/`sampleCount` 正确；四条对平恒等式成立；`reviewedCount ≤ formalSampleCount ≤ sampleCount`。 |
| AC-03 | disposition + as-of | `review_date > asOf` → OPEN（REVIEW_PENDING）不是 REVIEWED；`cancelled_at > asOfEnd` → 不算 CANCELLED；as-of 订单/成交只取 ≤ asOf；无订单且到期 → NO_TRADE（NO_LINKED_ORDERS）；订单全终态无成交 → NO_TRADE；有成交未复盘/有在途 → OPEN；REVIEWED 仅在 review_date ≤ asOf。**as-of 订单状态**：`create_time > asOfEnd` 不计入订单集合；`updated_at ≤ asOfEnd` → 用当前 status；`updated_at > asOfEnd` → 用 as-of fills + `ORDER_CANCELLED`/`ORDER_EXECUTED`（occurred_at≤asOfEnd）派生（asOf 后成交 → NEW/PARTIALLY_FILLED；asOf 后 cancel/expire → 不按终态；当前 FILLED 但 as-of fills 不足 → 非 FILLED）；`orderOutcomes` 用 as-of 派生状态；`updated_at ≤ asOfEnd` 但 filledAsOf≠filled_qty → INCONSISTENT_STATE + warning。 |
| AC-04 | 排除规则 | `excludeBackfill/excludeCancelled/excludeManualOverride` 按冻结值生效；最新 audit（≤asOfEnd）`process_verdict=DEVIATION` 才触发 MANUAL_OVERRIDE；`excludedCount`/`excludedByReason`；被排除者仍在 `sampleCount` 与样本行；`sampleCount` 不因排除变小；排除原因可查。 |
| AC-05 | 正式资格 F-01–F-08 | 负例：backfill、dataCutoff 晚于决策日末、captureStage≠CREATE / snapshot 缺失 / frozen_at 为空（`SNAPSHOT_NOT_FROZEN`）/ frozen_at>asOfEnd（`SNAPSHOT_FROZEN_AFTER_ASOF`）、confirmed_at 晚于执行日 09:30、订单非 NEXT_OPEN/MARKET/DAY、signal_date 缺失、trade_date≠nextTradingDay、create_time 晚于执行日 09:30、BUY signal_date≠decision_date → 对应 `formalReasons` 与 `nonFormalCount`，不进正式指标；零订单 NO_TRADE 且 F-01–F-04 过 → formalEligible=true；**跨日 confirm/frozen 测试**：decision_date=D（交易日）、confirm 在 D+2 写 confirmed_at/frozen_at；asOf=D+1 → due 但 `notConfirmed`（不入分母）；asOf=D+2 → 入样但 F-04 `CONFIRMED_AFTER_EXECUTION_OPEN`；另设 confirmed_at≤asOfEnd 但 frozen_at>asOfEnd 的不一致夹具 → `SNAPSHOT_FROZEN_AFTER_ASOF`。 |
| AC-06 | 门槛与 EXPLORATORY 状态机 | 窗口未关 → WINDOW_OPEN + EXPLORATORY + verdict=null；formalSampleCount<minSamples → INSUFFICIENT_SAMPLE；primaryMetricN<minSamples → INSUFFICIENT_PRIMARY_METRIC；三者都过 → READY + FORMAL；blockingReasons 对应；EXPLORATORY 的 verdict 永远 null；无 FORMAL 泄漏。 |
| AC-07 | 正式 verdict 与边界 | 4 个 operator（>=,>,<=,<）在等于阈值处的结果正确；5 个 primaryMetric 映射正确；CRITERIA_MET/CRITERIA_NOT_MET 双向（负结论合法）；主指标 null → INCONCLUSIVE；**PROFIT_FACTOR 无亏损（value=null、observations.profitFactor=reviewedCount≥minSamples）→ READY+FORMAL+INCONCLUSIVE（不是 EXPLORATORY）**；WIN_RATE 全亏 → winRate=0 正常数值比较；比较用 6 位发布值；payload/markdown 不出现禁用词。 |
| AC-08 | 指标手算与边界 | 3 条 reviewed 正式样本手算：netReturn 均值、winRate、profitFactor（含无亏损 → null）、maxDrawdown（(review_date, decision_id) 顺序、复合、6 位）、avgMae/avgMfe、fees、feeRatio、turnover、totalNetPnl/avgNetPnl、std、observations 全部一致；**observations 15 个 key 完整**（winRate/profitFactor n=reviewedCount；fees/turnover/feeRatio/totalNetPnl/avgNetPnl n=reviewedCount；netReturn/benchmarkReturn/excessReturn/avgMae/avgMfe/stdNetReturn/stdExcessReturn 非空数；maxDrawdown 参与序列数；无亏损 PF=null 时 n 不变）；缺失为 null 不补 0；舍入 HALF_UP。 |
| AC-09 | 基准/超额 | 实验基准取 IDX-000905（非 000300）→ 评估按 000905 重算 `b_i`，不采用 review 硬编码 000300 的 `benchmark_return`（`reviewBenchmarkReturn` 留展示 + 差异 warning）；缺 index bar → b_i=null、observations 减少、不补 0；**valid close 同时检查 c0≤0 与 c1≤0（任一不满足 → b_i=null，不是只查 c0）**；benchmark 缺省 → 000300 + `BENCHMARK_DEFAULTED_000300`；无法解析 → `BENCHMARK_UNRESOLVED` 且 EXCESS_RETURN 观察数不足 → EXPLORATORY；**实验基准=000300 时 `b_i` 与 `review.benchmark_return` 逐位一致（diff=0）**。 |
| AC-10 | as-of / 防未来 | asOf 之后的 decision/review/fill 不入；**asOf 之后的 ops 事件/updated_at 变化不改变 as-of 状态（见 AC-03）；as-of 订单集合要求 `create_time ≤ asOfEnd`**；`asOfDate` 非交易日/未来/早于登记/早于窗口起点 → 1000 对应码；同 asOf 同数据 → 同 reportHash；新增数据/新 review → 新 reportHash 新报告，旧报告不可变；同数据重算 → reused。 |
| AC-11 | 幂等/并发 | 重复 POST → 同 reportId reused=true、无新行；requestId 同 payload → 原报告；requestId 异 payload → REQUEST_ID_CONFLICT；并发同 experimentId+asOfDate → 锁串行，仅 1 份同 hash 报告；新 review 后 → 新报告；UK 兜底重读。 |
| AC-12 | 停止规则 | `stopAfterDate` 截断 effectiveWindowEnd 并把之后决策排除 frame；maxDrawdown > 阈值 → fired，verdict=STOPPED_BY_RULE（即主指标达标也不能 CRITERIA_MET）；loss streak 达 N → fired；触发但样本不足 → STOPPED_BEFORE_THRESHOLD（EXPLORATORY）；未触发不影响 verdict；`stopping` 字段完整。 |
| AC-13 | 人工 vs 规则对照 | **`groups[g].counts` 与报告 counts 同结构，逐字段 `RULE+MANUAL = 报告 counts`（含 excluded/nonFormal/open/noTrade/cancelled）**；仅同 `(decision_date, account_id, total_budget)` 1:1 成对（0 或 ≥2 → 不成对，计数）；决策项不在 experiment universe → 只剔出对照并计数；配对差异均值/中位/胜平负与手算一致；status 枚举正确；checks detail 可验证依据；comparison 无 verdict、无显著性声称。 |
| AC-14 | 权限/审计/写边界 | 无 QUANT_VIEW GET → 1000；无 QUANT_MANAGE POST → 1000；缺 X-User-Name → MISSING_OPERATOR；新报告写 `QUANT_EVALUATION_REPORT_CREATE` audit（entityId/operator/明细）；GET/export 前后全库 checksum 不变；只新增 2 新表 + audit_log 行；旧表无变化。 |
| AC-15 | API 校验/分页/导出 | 未知 experiment / 非 REGISTERED → 1000；非法 asOf（格式/非交易日/未来/早于登记/早于窗口）→ 对应码且不落库；未知 reportId → EVALUATION_NOT_FOUND；list 过滤与真假分页（total 真 COUNT）；samples 过滤/分页（按 decision_date, decision_id）；export json/markdown 的 Content-Type/Disposition 与内容；非法 format → INVALID_EXPORT_FORMAT；未知 body key → INVALID_EVALUATION_REQUEST。 |
| AC-16 | FE-7 契约 | TS 字段与 API JSON 一致（契约测试）；**observations 15 个 key 完整且每项 n 与后端一致（含 fees/turnover/feeRatio/totalNetPnl/avgNetPnl/stdNetReturn/stdExcessReturn）**；EXPLORATORY 主视觉 / blockingReasons / counts 对平 / 指标空值显示 / comparison 标签 / stopping / warnings/limitations / export 按钮 / Decision 360 跳转；无「验证通过/策略有效」；真实分页；只读 E2E 无写请求、无 console/page error、无下游直连；typegen 生成而非手改。 |
| AC-17 | 回归门禁 | 3-06/3-08 既有接口与数据不变（quant 单测、旧 E2E）；`quant_research_report` 仍 `DESCRIPTIVE_ONLY`/`verdict=null`；无新容器/主题/Spark 作业（仍 17 容器）；`ci-local`/`doc-lint` 通过（INDEX 由 Lead 登记）；healthcheck 不回归。 |
| AC-18 | 3-10 边界 | 3-09 无调度/定时器/重试；同一 `POST` 可被 3-10 以 asOfDate=tradeDate 调用；同 asOf 同数据重跑 reused；3-10 可读 `stopping.fired`；不自动确认/建单/改账。 |
| AC-19 | Markdown/哈希/措辞 | 由 payload 重渲染 markdown 与落库一致（确定性模板）；`reportHash` 可由 canonical payload 重算；`sampleDigest` 可由样本行重算；禁用词扫描通过；disclaimer 存在；`reused` 时不重算。 |
| AC-20 | dev 只读 smoke | **2026-12-27（周日）真实 Clock 下 `asOfDate=2026-12-28` POST 应 `AS_OF_IN_FUTURE`（不得成功）；该 AC 自 2026-12-28 起可执行，或测试注入 Clock=2026-12-28（及以后交易日）**。执行后（需单独写授权）→ `EXPLORATORY` / `INSUFFICIENT_SAMPLE` / sampleCount=0 / formalSampleCount=0 / verdict=null / warning `WINDOW_ENDED_BEFORE_REGISTRATION`；list/detail/samples/export 可读；旧行数不变。未获写授权时仅校验 list 空态、权限拒绝与 AS_OF_IN_FUTURE 校验。 |

---

## 十二、风险、未验与待确认

### 12.1 风险与缓解

| 风险 | 影响 | 缓解 / 边界 |
|---|---|---|
| 真实前瞻样本不足（当前 dev 0 个关联决策；现有实验窗口早于登记日） | 无法用真实数据演示 FORMAL | 这是预期（W20 前正常）；用 fixture 覆盖 formal AC；DEV smoke 接受 EXPLORATORY；不降门槛、不拿回测冒充前瞻。 |
| 3-06 review 硬编码 000300 与实验基准不一致 | 若直接读取 `review.benchmark_return` 会错用基准 | 3-09 按实验基准重算（§4.5），`reviewBenchmarkReturn` 只做展示 + 差异 warning；测试 AC-09。 |
| 3-06 `formalEligible` 不含开盘前确认/建单边界与订单政策校验 | 若直接信任该位，会把盘中建单/legacy 单当正式 | 3-09 重新复核 F-01–F-08（不信任缓存位）；不修改 3-06 字段；写入 `formalReasons`；AC-05。 |
| 以「录入时间」还是「业务日期」做 as-of | 迟录入的 review（review_date ≤ asOf）会被计入新报告 | 明确业务日期口径（D17）+ limitation；旧报告不变；要更严格需未来引入 visible_at（另立）。 |
| as-of 订单状态无逐单过期/拒绝事件（trade_ops_log 仅 ORDER_CANCELLED/ORDER_EXECUTED 等） | 历史 asOf 的 as-of 状态是派生近似 | §4.2/详设 §3.3 规则（updated_at + as-of fills + ops 事件）；limitation `ORDER_ASOF_STATUS_APPROXIMATE`；AC-03 负例；当日 asOf 通常 updated_at ≤ asOfEnd 直接取当前值。 |
| `review_date` 由复盘人选，MAE/MFE 窗口事后可调 | 选择偏差不可完全排除 | 只读 3-06 已冻结 review；limitation `REVIEW_MAE_MFE_WINDOW_USER_SELECTED`；不重算 MAE/MFE。 |
| 20–30 个样本不是统计显著；重叠收益/自相关/多重试验/幸存者偏差 | 过度解读 | 报告只给样本量/效应/离散度；不做显著性；limitations + disclaimer；措辞纪律扫描。 |
| `excludeManualOverride` 只来自 review audit 的 DEVIATION | 未审核的临盘修改识别不了 | 明确 v1 定义 + limitation；不擅自扩大；需要更强证据另立。 |
| 指标定义为 v1 自定（turnover 口径、maxDrawdown 复合序列） | 与行业惯例不同 | 在 §4.4 写死公式与边界、披露口径；后续可 `EVAL_STD_V2`。 |
| 样本分母/门槛语义理解偏差（sampleCount vs formalSampleCount vs reviewedCount） | 误导结论 | §4.1/4.3/4.6 三层明确；门槛用 formalSampleCount + primaryMetricN；对平断言；待确认项。 |
| 报告可重复生成导致「同 asOf 多份」，结论可能变化 | 用户困惑 | 报告列表按 generatedAt 显示；旧报告不改；README/FE 明示「新数据新报告」；formal 只在 READY；不使用「最新即有效」话术。 |
| 并发/重复 POST | 双写/重复报告 | 自然键命名锁 + 唯一键 + 重读 reused；同 requestId 幂等；测试 AC-11。 |
| 迁移编号冲突 | 文档/迁移混乱 | `phase46_*` 为拟名，由 Lead 分配并登记 db-init/目录约定；本轮不改。 |
| 4 周缓冲 W17–W20 才可能有样本 | 3-09 验收只能证 EXPLORATORY | 阶段计划 G6 允许 EXPLORATORY；判断标准是系统能否正确表达样本不足与证据。 |

### 12.2 未验 / 后续取证

- 本轮仅为设计（v1.1）：**全部 20 条 AC 均未验证**，没有实现与测试报告；不得在评审中标 PASS。
- 真实 FORMAL 报告需 ≥ minSamples 的正式前瞻样本（当前 dev 为 0）；实现后须用合成 fixture 覆盖各状态与边界。
- 基准重算的 index bar 覆盖（各指数、跨年）未验；缺数据的行为（null + observations 降低）须测。
- 性能（大量样本时 counts/聚合/样本写入）未测；实现后记录实测。
- FE-7 页面/typegen/E2E 未实现；待 Kimi 按本设计契约实现并回填。
- 评测口径的统计合理性未经外部方法学评审；本阶段只为「可解释、可复现、诚实」的工程口径。
- 3-10 日跑对 `stopping.fired` 的执行、pipeline stage、失败重试须在 3-10 设计中落实。

### 12.3 待确认（默认按本设计，不阻塞评审）

1. **门槛比较对象**：`formalSampleCount ≥ minSamples` **且** `primaryMetricN ≥ minSamples`（两者都需达标）——默认接受；是否只要求前者？
2. **指标观察集**：所有指标只在 `formalSample ∩ REVIEWED` 上计算（探索性报告同口径，不混入非正式/排除样本）——默认接受。
3. **基准重算**：按实验冻结 benchmark 重算逐周期 benchmark/excess，不沿用 3-06 review 的硬编码 000300（`reviewBenchmarkReturn` 只展示）——默认接受。
4. **as-of 用业务日期**：迟录入但 `review_date ≤ asOf` 的 review 计入新报告；旧报告不变——默认接受；是否要更严格的录入时间口径？
5. **人工 vs 规则**：只做同一实验内的描述性对照 + 配对差异（同日期/账户/预算、同 universe），不另设预登记对象/verdict/显著性——默认接受；若需「对照结论」须先改 3-08 预登记字段（另立）。
6. **停止规则解释**：`stopAfterDate` 截断窗口；回撤/连亏触发 → `STOPPED_BY_RULE` / `STOPPED_BEFORE_THRESHOLD`，3-10 遵守 fired——默认接受。
7. **`excludeManualOverride` 定义**：最新 review audit（≤asOfEnd）`processVerdict=DEVIATION`——默认接受。
8. **表/迁移命名**：`quant_evaluation_report`、`quant_evaluation_sample`、`file/phase46_evaluation_report.sql`（拟）——由 Lead 确认。
9. **导出范围**：v1 只 JSON + Markdown，不做 PDF/Excel/CSV——默认接受。

---

## 十三、实施顺序与 W13–W14 拆分（设计已定，实现待评审/开工）

**前置/依赖**：3-06（决策/复盘/审核、experiment_id、snapshot、review）与 3-08（experiment/benchmark/universe snapshot、minSamples/successCriteria/exclusion/stopping）都已实现（phase43/45 已落 dev）；3-07 的 `quant_universe_snapshot_item` 与 `quant_benchmark` 已在 dev。若无 3-06/3-08 的数据，仅能跑空/夹具测试。FE-7 依赖本设计 API。

| 步 | 工作 | 依赖 | 产出 / AC |
|---|---|---|---|
| 1 | 设计评审冻结（本设计 + 详设）；迁移草案 2 表在临时 schema 连跑两次 | 设计通过 | AC-01 |
| 2 | `EvaluationSampleBuilder`（frame/due/disposition/exclusion/formalEligible/counts）+ SQL 查询 + 单测 | 1 | AC-02～05 |
| 3 | `EvaluationMetricsCalculator`（EVAL_STD_V1、BigDecimal）+ benchmark 重算 + `observations` | 2 | AC-08/09 |
| 4 | `EvaluationVerdictResolver`（sampleStatus/verdict/stopping）+ 状态机 | 2,3 | AC-06/07/12 |
| 5 | 报告 payload/hash/sampleDigest/markdown + 表写入 + 幂等/锁 + API（POST/GET/list/samples） | 2–4 | AC-10/11/14/15/19 |
| 6 | 人工 vs 规则 comparison + export（json/markdown） + 权限/审计收口 | 5 | AC-13/14 |
| 7 | FE-7 契约/类型/页面（Kimi）、只读 E2E、dev smoke、回归、测试报告/INDEX/API-DOCUMENT（Lead） | 1–6 | AC-16/17/18/20 |

- **W13（03-22～03-26）**：评审冻结；迁移 + 样本/计数 + 指标 + 状态机 + 报告/hash + POST/GET 核心 API；quant 单测（AC-01～12、14、19 的单元/集成部分）；中期自查。
- **W14（03-29～04-02）**：comparison + export + 权限/审计/并发收口；FE-7 页面/typegen/只读 E2E（Kimi）；dev smoke（AC-20，需写授权）；回归与门禁（AC-17/18）；全 AC 证据；测试报告（Lead）；收口。
- **若进度紧的缩小顺序**：先保样本对平/正式资格/指标/状态机/reportHash 幂等（核心诚实性）；可后置：comparison 的配对明细、Markdown 导出、FE 全量页面。**不缩**：minSamples/EXPLORATORY 门槛、正式资格 F-01–F-08、不补 0、不判「策略有效」、不可变/reportHash、不写旧表。
- **验收原则**：W14 收口不要求存在 FORMAL 报告；验收看系统是否能在样本不足时正确表达 EXPLORATORY、能在 fixtures 下正确产出 FORMAL 的判定与证据。

---

## 十四、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版：PHASE3-09 R3 总体设计——评估口径 EVAL_STD_V1、样本漏斗/分母/正式资格、minSamples/EXPLORATORY 状态机、停止规则解释、人工 vs 规则公平对照、`quant_evaluation_report`/`quant_evaluation_sample`、API/导出、reportHash 幂等、权限/审计、FE-7 契约、AC-01～20、W13–W14 拆分 |
| v1.1 | 2026-12-27 | 按 Lead 独立 review 修订（5 blocking + 非阻断）：as-of 订单状态规则（updated_at/as-of fills/trade_ops_log；create_time≤asOfEnd）；comparison.groups 加完整 counts 并与报告 counts 对平；observations 覆盖 15 指标 key、profitFactor/winRate n 与 PF=null 的 READY+INCONCLUSIVE、FE 每项 n；基准 valid close 同时判 c0/c1≤0；F-03 frozen_at≤asOfEnd；AC-20 asOf 未来/Clock 说明、checks 可验证依据、跨日 confirm 测试、review.benchmark_return 对齐、limitations 补充 |

