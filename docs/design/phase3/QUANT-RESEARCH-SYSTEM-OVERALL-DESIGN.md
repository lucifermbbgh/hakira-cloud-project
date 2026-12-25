# 三期 A 量化研究分析系统 — 总体设计

> **文档 ID：** DOC-PHASE3-QUANT-OVERALL
> **版本：** v1.0 · 2026-12-25
> **状态：** 📝 设计中（DeepSeek + Kimi 联合设计；待用户确认阶段编号/优先级）
> **适用：** 三期 A（PHASE3-01 起）
> **联合设计：** DeepSeek（领域对象 / 流程 / 统一口径 / 后端边界）· Kimi（用户旅程 / 信息架构 / FE-5–7 建议）· 交叉评审
> **上游：** [三期启动交接](../../requirements/THIRD-PHASE-HANDOFF-2026-12-25.md) · [PHASE2-20 验收设计](../phase2/PHASE2-20-PHASE2-ACCEPTANCE-DESIGN.md) · [ROADMAP](../../requirements/ROADMAP.md)
> **关联：** [PHASE3-01 设计](PHASE3-01-SIM-EXECUTION-CONVENTION-DESIGN.md) · [PHASE3-01 详细设计](../../detailed-design/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-DETAILED-DESIGN.md) · [FE-5 前端总体设计](../../frontend/design/FE-5-QUANT-EXECUTION-LOOP-DESIGN.md) · [ARCHITECTURE](../ARCHITECTURE.md)

---

## 0. 摘要

**三期 A 不是「再加几个执行接口」，而是建成一个可复现、可验证、可审计的量化研究分析闭环。**

```text
数据快照 → 因子/策略 → 回测验证 → 预登记实验 → 决策执行 → 复盘评估 → 运营追溯
     ↑                                                                          │
     └──────────────────────── 下一轮假设（不回改历史）───────────────────────────┘
```

一句话判据：**给定一个信号日与数据快照，系统能回答「选什么、为什么选、按规则会怎样、实际怎么执行、结果是否支持结论、能否重放」，并在相同数据、代码、参数、初始状态及执行顺序下确定性重放、得到同一答案。**

PHASE3-01（模拟执行口径统一）只是闭环的最后一段接口约定。本文补齐三期 A 的整体目标、用户旅程、分层架构、领域对象、统一口径、阶段切分与系统级验收；**不替代**各阶段的总体设计/详细设计/测试报告。

本文由 DeepSeek 与 Kimi 于 2026-12-25 共同设计：Kimi 提供用户旅程、前端信息架构与 FE 阶段建议，DeepSeek 提供领域对象、流程、统一口径与后端边界。

## 1. 目标、成功判据与边界

### 1.1 三期 A 要回答的五个问题

| 问题 | 必须有证据的系统环节 |
|---|---|
| 选什么？ | 行业/全市场 **时点样本**（as-of）、标的池、基准；数据快照版本 |
| 为什么选？ | 可解释的因子/指标值 + 规则（TRIGGER/SCORE）+ 参数版本 |
| 按规则会怎样？ | 与模拟执行同口径的**策略回测**（T 收盘→T+1 开盘、T+1、整手、费用、成交量参与率）与绩效 |
| 实际怎么执行？ | 决策卡 → 显式 decision→order→fill 绑定 → NEXT_OPEN 执行 → 风控/权限/ops → 凭证/对账/链 |
| 结果是否支持结论？ | 预登记实验 + 固定样本口径 + 逐笔 review + **评估报告**（净收益、基准、超额、MAE/MFE、回撤、样本量门槛） |

### 1.2 系统级成功判据

1. **一条可复跑的研究闭环**：从快照→因子/指标→规则/策略→回测→预登记→决策→执行→复盘→评估，全链路有可核对证据（id / 日期 / 版本 / 行数或校验和）；在相同数据、代码、参数、初始状态及执行顺序下重算，结果一致。
2. **无未来函数**：信号只使用 ≤T 的已发布数据；**正式研究评估成交**采用 `executionPolicy=NEXT_OPEN` + `orderType=MARKET`（T 收盘→T+1 开盘）；legacy 按 A1 保留兼容、LIMIT 单独分组；回测、模拟盘、正式评估同一口径。
3. **样本与结论有纪律**：预登记实验（先定假设 / 窗口 / 主指标 / 成功门槛 / 最小样本）；样本未达到预登记 `minSamples` 时明确标 EXPLORATORY（阈值在实验前冻结，建议 20–30），不得用 1 天 1 次下结论。
4. **决策—执行强绑定**：decision→order→fill→review 有显式关系，不再依赖 `trade_order.strategy` 字符串；手动与规则决策都有记录。
5. **自动化可运营**：日跑（采集→指标→规则→决策→执行→复盘→评估→锚定）有幂等、重试、状态账本；失败可见、不静默跳过。
6. **数据底座可扩容**：多行业/多根行业树与官方行业时点样本；不再只有申万 2021 医药的 79 只人工种子。
7. **风险可处置**：限额/告警—知悉—处置动作/结果/备注/去重周期；ACK 不等于风险解除，不自动平仓。
8. **前瞻样本边界**：正式前瞻样本要求决策内容、确认、订单创建在执行日开盘（09:30）前完成；盘后 execute 只是按事先已存在的订单补记开盘撮合。开盘后确认/建单或事后补录 → 标 `BACKFILL` / `EXPLORATORY`，不纳入正式前瞻评估。

### 1.3 角色

- **研究员**：选数据/样本、看因子、建规则/策略、跑回测、预登记实验。
- **决策人**：确认 RULE / MANUAL 决策，填写理由与退出策略。
- **交易/运营**：委托执行、按日撮合、日跑监控、重试。
- **风控**：查看告警、记录处置。
- **审计/只读**：从报告指标追溯到数据、决策、成交、凭证、审计与链证明。

### 1.4 不做（三期 A 边界）

- 不做实盘 / 券商下单，不承诺收益；研究结果不是投资建议。
- 不做三期 B（Spark/Flink、分钟/逐笔实时、全市场日批压力专项），等真实压力/实时需求触发再立项。
- 不新增 CLOSE / 集合竞价订单；不重写已验收的 PHASE2 范围、历史凭证与历史数据。
- 不做多租户 / 生产硬化 / 通用参数中心 / ML 平台；不以事后挑样本或参数搜索代替预登记。
- 不把「凭证/对账/链证明完整」误当「策略有效」：账务完整性 ≠ 研究有效性。

## 2. 现状基线（PHASE2-20 验收，2026-12-24）与差距

### 2.1 已有资产

- **行情数据**：`market_instrument` 6972 只、日线 2018 至今约 1090 万行、日历 8797 天、复权因子、指数 8 只、部分分钟线（310 只）；单位/复权/停牌状态已有。
- **量化研究域**（`hakira-ledger-quant`，9045）：行业 7 节点（仅 SW21 医药 L1+6 L2）/ 成员 79（`as_of_date=2026-12-23`，`source=manual_seed_sw2021_v0`）/ 指标 9 / 指标值 1422（仅 12-18、12-22 两个日期）/ 规则 3 / 规则运行 4 / 规则结果 316；TRIGGER/SCORE、指标 version 字段已有。
- **决策与复盘**：`quant_decision` 2 / items 20 / review 1；DRAFT→CONFIRMED→CLOSED/CANCELLED；preview、review、stats 已存在；只支持由 rule run 生成；关联仍是 `trade_order.strategy=decision_id` 约定。
- **回测与模拟**：PHASE2-08 Python 回测 3 策略 × 120/500 交易日，`strategy_run` 发布 6 个回测 + 1 个 PAPER 结果；PHASE2-09 纸面 120 日回填；直接 `POST /trade/fills`。
- **交易与账务**：委托 220 / 成交 193 / 4 个账户；`POST /trade/orders` + execute（MARKET 按执行日开盘价、LIMIT 按触价规则）、另有 `POST /trade/fills` 直写（A1 退役）；`filled_amount/avg_fill_price`、TRADE_ORDER 权限、ops、T+1、多账户、组合风控、凭证→审计→链已存在。
- **前端**：量化研究（行业/指标/规则/看板/决策复盘）已接入；FE-5 三期 A 前端总体/详细设计已落盘（A1 批次，Kimi）。

### 2.2 差距（总体设计要闭合的缺口）

| 能力 | 已有 | 缺口 | 归属（建议，编号待确认） |
|---|---|---|---|
| 数据/样本 | 全市场日线、指数、日历；成员表已有 `as_of_date` | 官方申万 2021 全行业与成分、时点快照、统一 universe；全市场因子覆盖 | 数据底座 + A4 |
| 因子/指标 | 9 个价量指标，2 个日期手工计算 | 因子目录（技术/流动性/风险，基本面待数据授权）、计算批与覆盖率/失败记录、因子验证（IC/RankIC、分层收益等） | 研究底座 / 因子 |
| 规则/策略 | TRIGGER/SCORE、单日 run | 规则→多日策略回测；调仓/权重/持有期；回测参数；与执行同口径 | 策略回测 |
| 实验/评估 | review 1 条；stats 聚合 | 预登记实验、样本门槛、评估报告（基准/超额/回撤/MAE/MFE/费用/换手）、人工 vs 规则同口径 | 评估标准 |
| 决策 | run→decision；strategy 字符串关联 | `source=MANUAL`；`rule_id/run_id` 可空；显式 decision→order→fill→review 绑定与关联查询 | A2 |
| 执行 | OPEN/limit 撮合 + `POST /trade/fills` 直写 | NEXT_OPEN 约束、同日幂等、强制组合风控、/trade/fills 退役 | PHASE3-01（A1，设计中） |
| 自动化 | 全部手工调用 | 日跑编排、幂等、重试、run ledger、失败可见 | A3 调度 |
| 风控 | 限额/告警/ACK | 处置动作/结果/备注/去重周期；ACK 语义 | A5 |
| 前端 | 研究页、决策页、委托/成交页 | 回测/实验/评估视图；多根递归行业树；全链路可跳转 | FE-5/6/7 建议 |

## 3. 设计原则（硬约束）

1. **as-of 与防未来函数**：信号只读 ≤T 已发布数据；行业成员用当时时点快照（不用「今天的成分」回测历史，避免幸存者偏差）；记录 `data_cutoff`。
2. **同一口径**：回测、模拟盘、正式评估统一 NEXT_OPEN（T 收盘→下一交易日开盘）、T+1 可卖、整手、费用、成交量参与率；只有 `NEXT_OPEN + MARKET` 是「开盘价成交」正式评估样本。
3. **可复现**：每个 run 记录 data_cutoff、数据集/快照版本、因子批次、规则/策略版本、参数、引擎版本、初始状态与执行顺序；在相同数据、代码、参数、初始状态及执行顺序下确定性同输出；数据修订产生新版本，不悄悄改写旧结果。
4. **显式关联**：decision↔order↔fill↔凭证↔review 有明确 id 链，可正反向查询证据；`strategy` 字符串不再作为关联依据（旧数据只读兼容）。
5. **先预登记、后看结果**：登记后冻结假设 / 窗口 / 主指标 / 成功标准 / 最小样本；不得事后改标准或挑样本；样本不足只叫探索。
6. **统计上诚实**：20–30 只是预登记下限，不等于统计显著；报告样本量、效应大小与不确定性，注意重叠收益/自相关/多重试验/参数挑选。
7. **小步、可回退、不改历史**：新增可空字段/新表；历史验收数据与凭证不重写；回滚只回退新阶段。
8. **权限与审计**：QUANT_MANAGE 管量化写、TRADE_ORDER 管执行；不跳过风控 / ops / 链。
9. **最小复杂度**：先用好 MySQL 与现有服务；三期 B 等触发条件，不提前引入 Spark/Flink。

## 4. 总体架构（逻辑分层）

```text
┌────────────────────────── 前端研究工作台（FE-5/6/7，Kimi）─────────────────────────────┐
│ 行业/样本 · 因子/指标 · 规则/策略 · 回测/实验 · 决策卡 · 委托/成交 · 复盘/评估 · 告警运营 │
└────────────────────────────────────────┬────────────────────────────────────────────────┘
                                         │ REST（gateway 9000，JWT/RBAC）
┌────────────────────────────────────────▼────────────────────────────────────────────────┐
│ 量化研究服务 hakira-ledger-quant（9045）                                                │
│ 数据快照/时点行业 · 因子目录与计算批 · 规则/策略 · 回测 · 实验预登记 · 决策 · 复盘 · 评估 │
└───────┬───────────────────────┬─────────────────────────┬───────────────────────────────┘
        │ 只读                   │ 受控调用                    │ 只读
┌───────▼───────────────┐ ┌─────▼──────────────────┐ ┌────▼────────────────────────────┐
│ 行情域（market_*）     │ │ 交易域 trade（PHASE3-01） │ │ entry 账簿/审计/链               │
│ daily/calendar/index   │ │ orders→execute→fills    │ │ 凭证→审计→chain verify          │
│ 行业/指标历史与快照     │ │ 风控/权限/ops            │ │                                │
└───────────────────────┘ └─────┬──────────────────┘ └────────────────────────────────┘
                                  │ outbox → Kafka → entry
┌─────────────────────────────────▼───────────────────────────────────────────────────────┐
│ 运营层：日跑编排 + run ledger（幂等/重试/失败可见）· 告警处置 · 可观测性（A3/A5）          │
└─────────────────────────────────────────────────────────────────────────────────────────┘
```

| 层 | 负责 | 不负责 |
|---|---|---|
| 研究数据层 | 行情只读、行业/成员时点快照、指标/因子值、基准、数据版本与覆盖 | 不写交易/账务；不覆盖历史 |
| 研究层 | 因子定义/计算批、规则/策略、回测、实验预登记 | 不直接下单/记账 |
| 决策层 | 决策卡（RULE/MANUAL）、items、exit policy、输入快照、状态机 | 不改成交事实 |
| 执行层（trade） | 委托、撮合、成交、持仓、T+1、组合风控、ops、outbox | 不改研究定义；不写量化结果 |
| 评估层 | 逐笔 review、实验/样本评估报告 | 不改写已发生成交/历史结论 |
| 运营层 | 日跑编排、run ledger、告警处置、提醒 | 不做研究结论；不自动平仓 |

**事实来源（SSOT）：** 行情/行业/指标 = market 与 quant 表；委托/成交 = trade；凭证/链 = entry；研究参数/实验/回测 = quant 新表。跨域只读已有表或经 API，**禁止跨域直接写对方表**。前端只经 gateway 9000，不读数据库、不直连下游。

## 5. 核心领域对象与 ID 关系

最小对象集（建议；字段详各阶段详设定稿）：

`DatasetVersion / UniverseSnapshot / FactorDefinition / FactorBatch / StrategyVersion / BacktestRun / Experiment / Decision / Order / Fill / Review / RunLedger`

| 对象 | 承载（已有/建议新增） | 关键字段（示意） |
|---|---|---|
| 行业/成员时点 | `quant_industry_standard/node/member`（已有 `as_of_date`） | standard/version、code、industry_code、as_of_date、source、snapshot_batch |
| 数据集版本 DatasetVersion | `quant_dataset_version`（建议新） | dataset_version_id、as_of_date、scope、bar_range、row_count、checksum、source、created_at |
| 样本快照 UniverseSnapshot | `quant_universe_snapshot`（建议新） | snapshot_id、dataset_version_id、industry/members as-of、filters、count、frozen_at |
| 因子定义 FactorDefinition | `quant_metric`（已有） | metric_code、window_days、direction、formula、version、status（扩类别/数据来源） |
| 因子计算批 FactorBatch | `quant_metric_run`（建议新） | batch_id、metric_code+version、trade_date、datasetVersionId、universeSnapshotId、engineVersion、inputChecksum、universe_size、value_count、status、started/finished |
| 规则/策略 StrategyVersion | `quant_rule` + items（已有）+ 策略配置（建议） | rule_type(TRIGGER/SCORE)、logic、top_n、version、status；调仓周期/权重/持有/退出 |
| 回测 BacktestRun | `quant_backtest_run`（建议新；或扩 strategy_run） | backtest_id、rule/strategy+version、window、rebalance、fee_model、participation、benchmark、snapshot、initialPortfolioState、engineVersion、metrics_json、status |
| 实验 Experiment | `quant_experiment`（建议新） | experiment_id、hypothesis、样本窗口、universe snapshot、策略版本、主指标、成功标准、min_samples、status、registered_at |
| 决策 Decision | `quant_decision`（已有） | source(RULE/MANUAL)、rule_id/run_id 可空、experiment_id、decision_date、data_cutoff、exit_policy_json、status |
| 决策-交易绑定 | `quant_decision_order` 或 trade_order 的 decision 字段（A2 详设） | decision_id、order_id（唯一归属）、link_time；fill 经 order 关联 |
| 逐笔复盘 Review | `quant_decision_review`（已有） | net_pnl、net_return、benchmark_return、excess_return、mae、mfe、open_gap_pct、exit_reason、detail_json |
| 评估报告 | `quant_evaluation_report`（建议新） | report_id、experiment_id、as_of、sample_count、metrics_json、verdict、generated_at |
| 日跑账本 RunLedger | `quant_pipeline_run`（建议新） | run_id、pipelineDefinitionId、trade_date、stage、run_key UNIQUE(pipelineDefinitionId, trade_date, stage)（必要时含 experiment/account/universe）、status、attempt、started/finished、error、artifact_ref |
| 告警处置 | `risk_alert`（已有 + 处置记录，A5） | action、result、note、operator、dedupe_until |

- 表名/字段是**建议**，不要求一次全建；每阶段只建最小表/列，先兼容 null 后再逐步迁移。
- 主链：`DatasetVersion → UniverseSnapshot → FactorBatch → StrategyVersion → BacktestRun → Experiment → Decision → Order → Fill → Review → EvaluationReport`。
- 不可变：快照、已登记实验、历史结论不改写；修订产生新版本/新 run；旧 id 永远可解析。

## 6. 用户旅程与工作台（Kimi 主笔，联合评审）

1. **研究数据工作台**：选行情/日历/基准、时点行业与成分快照；看覆盖、缺失、异常、采集批次、版本与血缘；冻结研究数据集（datasetVersionId / universeSnapshotId）。
2. **因子与指标研究**：管理因子定义/公式版本/窗口/方向/依赖；看计算批次、覆盖率、缺失率、分布、异常值；做 IC/RankIC、分层收益、衰减、因子相关性（分期实现）。
3. **规则与策略构建**：筛选/评分/权重/参数/执行约束；保存不可变版本，标明使用的数据集、因子批次与策略版本。
4. **回测与样本外验证**：设置窗口/基准/预算/费用/成交约束；预划分训练/验证/样本外；查看净值、回撤、换手、成交与信号明细；与等权、基准和既有策略比较。
5. **实验预登记**：结果可知前冻结假设、样本范围/样本数、基线、预算、费用、执行口径、评价指标、剔除与停止规则；人工决策理由也在结果前留痕，修改产生新版本。
6. **决策与执行**：RULE/MANUAL 决策、确认/取消/关闭；用显式 `decisionId → orderId → fillId → reviewId` 查看全链；展示成交/拒绝/跳过/部分成交剩余过期与风控原因。
7. **复盘与实验报告**：单笔复盘与实验累计评估分层；费后收益、基准、超额、MAE/MFE、回撤、换手、配对差异；样本不足/数据缺失/未闭环明确标识。
8. **日跑运营与追溯**：collect→metric→rule→decision→execute→review→anchor 各阶段状态、输入输出版本、重试与幂等结果；从报告指标一路追溯到样本、规则、数据快照、成交、凭证、ops 与链证明。

### 6.1 前端阶段建议（Kimi；**待用户确认，未落盘**）

| 阶段 | 建议范围 |
|---|---|
| FE-5 | 执行与决策闭环：A1、A2；委托 / 成交 / 复盘与显式关联 |
| FE-6 | 研究与实验工作台：数据快照、因子、策略回测、实验预登记、评估报告、多根行业树 |
| FE-7 | 运营与治理：日跑编排、run ledger、全链血缘、告警处置 |

Kimi 建议不再把整个三期都塞进 FE-5；现有 FE-5 文档中的 A3–A5 部分在用户确认后拆出。若用户选择「FE-5 覆盖全部三期 A」也可行，但文档与验收会较臃肿。**FE-6/FE-7 与 FE-5 边界调整均待用户批准，未写入 ROADMAP。**

## 7. 核心流程

### 7.1 研究工作流（从问题到可复现证据）

1. **定样本**：标准/行业/子行业/全市场 + 信号日 T；读取成员快照（as-of T 或最近可用）与覆盖 → universe snapshot。
2. **看因子**：选指标（方向、窗口、版本）；按快照批量计算/查询；显示覆盖率、缺失原因。
3. **定规则/策略**：TRIGGER 筛选或 SCORE 评分 + topN；设置权重方案、调仓周期、退出策略（止盈/止损/时间）。
4. **回测**：历史窗口按统一口径（NEXT_OPEN、T+1、整手、费用；可设参与率）回放；产出净值/回撤/成交明细/绩效，记录全部参数与快照；预划分训练/验证/样本外。
5. **预登记**：冻结假设、样本窗口、主指标、成功标准、最小样本量；REGISTERED 后不可修改（只可新建实验）。
6. **实际运行**：日跑产出决策卡（RULE）→ CONFIRMED（人工或预登记策略允许的自动确认）→ NEXT_OPEN 委托 → 执行 → 成交 → 复盘。
7. **评估**：达到预登记样本门槛后生成评估报告；结论只按预登记标准给。
8. **留档**：报告、参数、快照、decision→成交 link 永久可查；下一轮实验引用上一轮结论，不回改历史。

### 7.2 每日闭环（A3 调度，自动日跑）

交易日 T 盘后（行情 17:35 采集完成之后；具体时刻 A3 定）按序执行；一步失败不静默继续。**前瞻性边界：** 正式前瞻样本要求决策内容、确认与订单创建在执行日开盘前完成（最早 T 日盘后用 ≤T 数据完成）；盘后 `execute` 只按事先存在的订单补记 T 日开盘的撮合结果；开盘后确认/建单或事后补录 → 标 `BACKFILL` / `EXPLORATORY`，不纳入正式前瞻评估。

```text
T 17:35 采集日线/日历/指数（数据截止 T）
  1) [T] execute(T)：执行 signalDate=T-1 的 NEXT_OPEN 委托（成交价=T 开盘）
  2) [T] review：已完整卖出的 decision → 逐笔复盘
  3) [T] metric compute：按 universe 批量计算 T 的指标/因子
  4) [T] rule run(T) → rule_result
  5) [T] decision DRAFT（RULE）→ CONFIRMED（人工，或预登记策略允许的自动确认）
  6) [T] create NEXT_OPEN orders（signalDate=T，tradeDate=nextTradingDay(T)，DAY，portfolioId）
  7) [T] evaluation report（达到门槛时）/ 告警 / chain anchor
  T+1 重复
```

- **幂等**：`pipelineDefinitionId + tradeDate + stage` 唯一键（必要时含 experiment/account/universe）+ step 状态，`runId`/`attempt` 单独记录重试；同一 stage 重复触发不重复建单/成交/凭证；重试只重跑失败步骤。
- **失败**：日历缺失、核心行情质量失败等阶段级问题 → 该步 FAILED 并有原因/告警，不假装成功或继续下游；人工可重试。停牌、限价未触达、参与率额度耗尽属**订单级** `SKIPPED`（保留原因并纳入样本统计），不是阶段失败。
- **权限**：调度以系统 operator 或 QUANT_MANAGE；执行仍需 trade 的 TRADE_ORDER；人工触发/重试记 ops。
- **自动确认**：默认关闭（留人工确认）；只有预登记实验在登记时明确允许才可开启，且可审计。
- **时间边界**：只以 `tradeDate` 与 `data_cutoff` 判定，不依赖「现在几点」猜；日历非交易日不得跑。
- **调度**：可复用 task 模块（Quartz）或独立编排；调度器只负责触发，状态/幂等/结果落 `quant_pipeline_run`。

### 7.3 手工决策（A2）

1. 研究页选标的（代码）+ 方向（BUY/SELL，不做空）+ 计划数量/金额 + 决策日 + 退出策略 + 理由/笔记 → 新建 `source=MANUAL` 的 DRAFT 决策卡（无需 rule_run）。
2. DRAFT → CONFIRMED；冻结 items 与参数。
3. 下委托必须显式带 `decisionId`（新字段/关联接口）；校验 account、方向、数量、未超出计划；同一委托只能属于一个决策。
4. 成交后按显式 link 生成 review；无关联报「未找到关联委托」，不猜。
5. 手工与规则决策使用同一 preview/review/评估口径，均可纳入预登记实验样本（标注来源与实验）。

### 7.4 复盘、评估与门槛

- **逐笔 review**（已有）：buy/sell 金额、费用、netPnl、netReturn、benchmark、excess、MAE/MFE、openGap、exitReason；要求完整闭环（买卖总股数相等）。
- **样本分母**：预登记且已到评价时点的**决策周期**（`reviewed_count` 只是子集）；未交易、拒绝、跳过、过期、未闭环与排除项均保留数量与原因，并按预登记规则处理；临盘修改记为偏离方案，原样本不得删除。
- **实验评估**：对预登记实验的已复盘决策汇总；至少输出 `sample_count`、`net_return`、`benchmark_return`、`excess_return`、`win_rate`、`profit_factor`、`max_drawdown`、`avg_mae`、`avg_mfe`、`fees`、`turnover`。口径在评估阶段设计里写死（如净收益分母=买入金额+买入费用；基准=000300 同窗口；回撤=按累计净值峰谷）。
- **样本门槛**：预登记 minSamples（建议 ≥20–30 个已复盘决策）；不足只显示 EXPLORATORY，不输出「策略有效」结论。
- **比较公平性**：同行业、等预算/等权、同一时点、同费用；人工 vs 规则对照须预登记；人工临盘修改/跳过/不交易也计入实验，不能只保留成功样本。
- **统计提醒**：注意重叠收益、自相关、多重试验、参数挑选与幸存者偏差；报告样本量、效应大小与不确定性；20–30 次只是下限，不等于统计显著。

## 8. 统一口径与硬规则（不可违反）

1. 信号日 T：只用 ≤T 收盘后已发布数据；行业成员用 as-of 快照；记录 data_cutoff。
2. 执行：唯一正式口径 `executionPolicy=NEXT_OPEN` + `signalDate=T` → 下一交易日开盘价（MARKET）；T+1 可卖、整手、费用、参与率沿用 PHASE2-12。
3. 正式评估样本 = `NEXT_OPEN + MARKET`；LIMIT 触价、legacy、12-23/24 探索数据不混入。
4. 关联只用显式 id；`strategy` 字符串不再是关联依据。
5. 一切研究参数/数据快照/结果都留痕；历史不改写；重算写新版本。
6. 实验先登记再评估；不能先跑多组再挑好的；样本量不足不称「验证通过」。
7. 外部数据须记录来源/授权/日期/版本；官方行业若拿不到授权数据，明确标「非官方/人工种子」。
8. 所有写接口需相应权限；自动步骤有 ops/审计；自动化幂等，失败不静默。
9. 不做实盘；不自动平仓；ACK 只代表知悉。
10. 前瞻边界：正式前瞻样本的决策确认与订单创建必须在执行日开盘前完成；盘后 execute 只补记已存在订单的撮合结果；盘后确认/建单或补录标 BACKFILL/EXPLORATORY，不计入正式前瞻评估。

## 9. 阶段切分与依赖建议（待用户确认；不写入 ROADMAP）

已确认 `PHASE3-01` = A1 模拟执行口径统一（设计已落盘，实现待批）。Kimi 建议把 A3 的「评估方法」与「自动调度」拆开——先把可信实验定义好，再自动化，否则只是批量生产不可靠的比较。建议顺序：

| 建议阶段 | 内容 | 对应工作包 | 主要产出 |
|---|---|---|---|
| PHASE3-01 | 模拟执行口径统一 | A1 | 已设计，待实现 |
| PHASE3-02 | 研究数据底座：时点快照、数据集版本、质量、计算输入血缘 | 新 | DatasetVersion / UniverseSnapshot |
| PHASE3-03 | 因子/规则/策略版本、因子验证、回测与样本外 | 新 | FactorDefinition/Batch、BacktestRun |
| PHASE3-04 | 手工决策 + decision→order/fill→review 显式绑定 | A2 | source=MANUAL、显式 link |
| PHASE3-05 | 实验预登记、人工/规则对照、样本外与累计评估报告 | 新（评估方法） | Experiment、EvaluationReport |
| PHASE3-06 | 日跑编排、run ledger、幂等与重试 | A3（调度） | quant_pipeline_run |
| PHASE3-07 | 官方行业/全市场数据、多根树、覆盖扩展 | A4 | 官方时点样本、多根递归树 |
| PHASE3-08 | 风控告警处置、去重周期与审计留痕 | A5 | 处置记录/语义 |
| PHASE3-09 | 全链可复现性与三期总验收 | 新（验收） | 总验收报告 |

- PHASE3-07 可在数据底座完成后并行推进；初期实验可先冻结现有医药池，但不得把该样本结论外推到全市场。
- 以上阶段编号/顺序**只是讨论建议**，未写入 ROADMAP；等用户批准后再正式编号并同步规则。

## 10. 系统级验收（建议）

1. **数据快照与 as-of**：给定 T 与行业，能拿到 T 时点成员集合并可复算；多根行业树显示全部根（现有医药 7 节点/79 成员基线不破坏）。
2. **因子/规则/回测可重复**：相同数据、代码、参数、初始状态及执行顺序下重复运行结果一致；回测只读 ≤T 数据；关键绩效与手算一致；有 IC/RankIC/分层等验证输出。
3. **决策闭环**：RULE 与 MANUAL 决策都能生成、确认、绑定委托/成交、review；无显式 link 不猜订单。
4. **执行**：NEXT_OPEN（T+1 open）、T+1、费用、部分成交、同日幂等、强制 portfolio 风控；无权限被拒；ops 可查。
5. **自动日跑**：连续至少若干交易日（预登记窗口）可重复；失败可见可重试；不重复凭证/成交；reconcile 三项差 0；chain verify valid。
6. **评估**：达到最小样本（≥20–30）后生成报告，含 net/benchmark/excess/MAE/MFE/回撤/费用/换手；样本不足标 exploratory；报告能追溯到数据/决策/成交/凭证。
7. **风控**：多轮 scan 的 ACK/处置语义按 A5 设计；ACK 文案「已知悉」。
8. **文档**：各阶段三件套、API/OpenAPI、INDEX/ROADMAP 同步；doc-lint / ci-local / 前端四步 / healthcheck 通过。

## 11. 风险与开放问题（待确认）

1. 本总体设计落盘文件名：本文件为 `docs/design/phase3/QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md`，**不占 PHASE 阶段编号**；是否改名/编号（如 PHASE3-00）？
2. 官方行业/全市场数据来源与授权（申万 2021 官方或公开接口）、是否引入基本面数据（估值/质量/成长）？
3. 是否采用 §9 的阶段顺序/编号；是否批准 FE-6/FE-7 并把 FE-5 缩小为执行与决策闭环？
4. 自动日跑的自动确认默认（建议默认人工）；样本单位=决策周期还是交易次数？
5. 默认 minSamples 取 20 还是 30 个决策周期（阈值在实验登记时冻结，不能事后改）；基准：000300、行业等权，还是两者都报？
6. 回测引擎位置：quant 服务 Java 内实现，还是复用 Python `trade-sim` 并发布结果？
7. 是否将「研究回测/实验」作为一个新工作包正式立项（新增 PHASE 编号），还是并入现有 A3？

## 12. 变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-25 | 首版（DeepSeek + Kimi 联合）：三期 A 目标、用户旅程、分层架构、领域对象、流程、口径、阶段与 FE 建议、系统验收、开放问题 |
