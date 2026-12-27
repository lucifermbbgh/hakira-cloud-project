# PHASE3-08 因子验证、策略回测、全市场批与实验预登记（R2 + B3-scale）— 设计文档

> **文档 ID：** DOC-PHASE3-08-DESIGN
> **版本：** v1.3 · 2026-12-27
> **阶段：** PHASE3-08 · 因子验证、策略回测、全市场批与实验预登记（R2 + B3-scale）
> **状态：** 📝 设计中（v1.3 按 Lead focused review 修订；未实现）
> **维护人：** hakira
> **模块：** hakira-ledger-quant（R2 研究验证/回测/实验 API）· hakira-ledger-spark（R2 FactorPanel / Validation / Correlation / Backtest 作业）· `file/phase45_research_validation_backtest.sql`（拟）· `scripts/research-ops.sh`（扩展）· FE-7（Kimi）
> **上游：** [第三期阶段步骤与排期 — 设计](THIRD-PHASE-STAGE-PLAN-DESIGN.md) · [第三期 量化研究分析与大数据平台 — 总体设计](QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md) · [三期 B 大数据与实时智能 — 设计](BIG-DATA-REALTIME-INTELLIGENCE-DESIGN.md)
> **关联：** [PHASE3-07 研究数据底座 — 设计 v1.2](PHASE3-07-RESEARCH-DATA-FOUNDATION-DESIGN.md) · [PHASE3-07 详细设计 v1.2](../../detailed-design/phase3/PHASE3-07-RESEARCH-DATA-FOUNDATION-DETAILED-DESIGN.md) · [PHASE3-01 模拟执行口径 — 设计](PHASE3-01-SIM-EXECUTION-CONVENTION-DESIGN.md) · [PHASE3-06 决策闭环 2.0 — 设计](PHASE3-06-DECISION-CLOSURE-2.0-DESIGN.md) · [FE-7 研究与实验工作台 — 设计](../../frontend/design/FE-7-RESEARCH-EXPERIMENT-WORKBENCH-DESIGN.md) · [FE-7 详细设计](../../frontend/detailed-design/FE-7-RESEARCH-EXPERIMENT-WORKBENCH-DETAILED-DESIGN.md) · [ARCHITECTURE](../ARCHITECTURE.md) · [ROADMAP](../../requirements/ROADMAP.md)
> **配套：** [PHASE3-08 详细设计](../../detailed-design/phase3/PHASE3-08-FACTOR-VALIDATION-BACKTEST-EXPERIMENT-DETAILED-DESIGN.md)

> **本轮约束：** 只新增本设计与对应详细设计两份文档；不改 INDEX / ARCHITECTURE / ROADMAP / API-DOCUMENT / 代码 / 旧数据，不 commit。DDL、类名、接口路径、SQL 文件名、ops 子命令均为实现建议，实际以实现评审与 Lead 分配为准；实现须待评审通过和 Lead 开工确认。
> **设计基线（2026-12-27 只读核查）：** PHASE3-07 设计 v1.2 已 APPROVE；其实现（a4 任务）进行中，`file/phase44_research_data_foundation.sql` 已落盘但 **dev 尚未应用**（`quant_dataset_version` / `quant_universe_snapshot` / `quant_factor_batch` 等表在 `hakira_ledger_dev` 尚不存在），因此本设计以 3-07 契约为准、不假设 dev 已有该数据。既有事实基线：`quant_metric` 9 / `quant_metric_value` 1422 / `quant_rule` 3 / `quant_rule_run` 4 / `quant_decision` 2；`market_instrument` 6972（STOCK 5223、ETF 1749）；`market_daily_bar` 10,968,625（2018-01-02～2026-12-25）；`trade_instrument` 87（默认费率：佣金 0.00025、最低 5、卖出印花 0.0005、过户 0.00001、lot 100）；`quant_decision.experiment_id` 已有可空列（A2 只存不校验）。以上为设计依据，不是验收阈值。
> **v1.1 修订（2026-12-27）：** 处理 Lead review 4 blocking + 非阻断：① FactorPanel parity 唯一算法（Java double 语义 + BigDecimal.valueOf(double).setScale(6) / 250 天窗口 / 五枚举 reasonCode / VEC-9-60 固定向量）；② 回测单一聚合顺序（逐仓 round2→positionValue→equity；initialEquity 同序）；③ K 索引统一（D 行数 K+1、E_0..E_K、年化/波动用 K）；④ §3.0 INDUSTRY 共用窗口守卫落到 FactorPanel/FactorValidation/Backtest 三处并补负例；⑤ mk `GET_LOCK` 必选（含 Experiment definitionHash 并发）、trade UK 生成规则、行业 warnings→报告、floor 分组说明；测试/AC 同步。
> **v1.2 修订（2026-12-27，focused）：** ① mk 锁 key 一律自然键（Validation/Correlation/Backtest=inputChecksum；Experiment 注册=definitionHash；**不随 requestId 变化**），不同 requestId 同自然键并发仅 1 个未失败对象/其余 reused，requestId 唯一键仅兜底；Experiment new-version 用 group 锁 + `MAX(version_no)+1` + `uk_exp_group_version` 冲突重试/`EXPERIMENT_VERSION_CONFLICT`；② warnings/limitations 改为**创建请求时冻结**写入对象列（panel/validation/correlation/experiment 新增 warnings_json/limitations_json），GET/报告只读快照、不重算 guard；后续新快照不改旧对象与 reportHash；③ 同步 §11.2/§4.1/§5.2/§6.2/§6.3、测试与 AC-15/16/18。
> **v1.3 修订（2026-12-27，focused）：** 冻结 warnings/limitations 补进 detail 与 TS 契约：§8.2 端点说明（correlation/experiment）、§8.3 panel/correlation/experiment detail 要点、§9.1 R2FactorPanel/R2FactorCorrelation/R2Experiment TS 接口均含 `warnings: R2Warning[]` 与 `limitations: string[]`；新增 `R2DetailContractTest` 与 AC-22 契约断言；并明确 Experiment 未给 backtestRunId 时按 §3.0 同 warning 公式包含 `INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF`。

---

## 0. 摘要与关键决定

**PHASE3-08 把 PHASE3-07 的「研究输入」推进成可复核的研究证据：全市场多日因子面板 → 因子验证（IC/RankIC/分层/衰减/相关）→ 不可变策略版本 → 与 NEXT_OPEN 同口径的回测 → 预登记且冻结的实验 → 事实性的 Research Report。** 本阶段不做策略有效性的最终判定（3-09），也不做自动化日跑（3-10）。

```text
3-07 DatasetVersion + UniverseSnapshot + MetricVersion/definition_hash
        │
        ├─→ FactorPanel（Spark，全市场 × 多交易日 × 单因子；完整网格）
        │        ├─→ FactorValidation（IC / RankIC / 分层收益 / 衰减）
        │        └─→ FactorCorrelation（因子间 Rank 相关）
        ├─→ StrategyVersion（不可变信号定义 + 调仓/权重/退出）
        │        └─→ BacktestRun（NEXT_OPEN 同口径、初始状态、费用、参与率、基准、engineVersion）
        └─→ Experiment（REGISTERED 不可变；引用数据/策略/回测/窗口/主指标/成功标准/minSamples/排除与停止）
                  └─→ quant_decision.experiment_id（3-06 现有列）→ 前瞻样本（3-09 评估）
        ResearchReport（不可变快照；事实描述，无 verdict）
```

| # | 决定 | 说明 |
|---|---|---|
| D1 | **范围硬边界 = R2 + B3-scale** | 只做因子验证、策略/回测、全市场因子批、实验预登记、Research Report 与 FE-7 契约。**不做** 3-09 的评估标准/评估报告/EXPLORATORY 裁定/样本分母最终口径，不做自动确认、下单、改账；不改 3-07 的表/API/语义与 3-06 的决策状态机。 |
| D2 | **主链全部显式 ID** | `DatasetVersion + UniverseSnapshot + MetricVersion → FactorPanel → FactorValidation / FactorCorrelation`；`StrategyVersion → BacktestRun`；`Experiment → quant_decision.experiment_id → 3-09`；`ResearchReport → refId`。不用名称/`strategy` 字符串拼关系；历史对象不可变，修订=新对象。 |
| D3 | **FactorPanel 是 3-07 FactorBatch 的规模化延伸，不替代它** | 3-07 的 `quant_factor_batch` 仍是「单 metric × 单 tradeDate × ≤1000 代码 universe」的 Java 同步批（不改）；3-08 新表 `quant_factor_panel(_value)` = 单 metric × 数据集 × universe × **多交易日** 的全市场完整网格，由 Spark one-shot 生成；沿用 3-07 `quant_metric_version` 的 `(metricCode, version, definitionHash)`、公式、缺失/异常判定；两引擎必须 parity 对拍（AC-02）。 |
| D4 | **窗口与初始状态（BacktestRun）** | `startDate` = 初始状态估值日 + 首个信号日；`endDate` = 最后估值日。信号 t ∈ [start, end) 的委托在下一交易日 e 的开盘执行（e ≤ end）；权益曲线从 start 到 end 每个交易日 close 估值；初始组合状态在 start close 估值（初始持仓视为开盘前已持有，T+1 解锁，可卖）。窗口必须是 dataset 覆盖内的交易日，asOf T0 ≥ end。 |
| D5 | **回测与 NEXT_OPEN 执行同口径** | `executionPolicy=NEXT_OPEN`、`orderType=MARKET`、`tif=DAY`（回测参数只接受该组合，其它 1000）；执行价 = 执行日 open；仅 `trade_status=NORMAL` 可成交，否则当日过期；参与率 cap = `floor(volume × participationRate / lot) × lot`（lot=100），超 cap 部分当日过期；**先卖后买**，卖单 code 升序、买单 rank 升序+code 升序；现金不足的买单整笔 REJECTED；费用沿用 PHASE3-01/交易链（默认佣金 0.00025 最低 5、卖出印花 0.0005、过户 0.00001、HALF_UP 2 位）；T+1 由「T 收盘信号 → T+1 开盘执行」天然满足。回测无账户/组合风控/凭证/账链，**不写 trade/entry**。 |
| D6 | **费用/参与率/基准/初始状态/engineVersion 全部入参并入 checksum** | 缺省：participationRate=0.10、feeModel=`RESEARCH_FEE_V1`（同交易默认费率，lot=100 固定）、benchmark=`IDX-000300`+`INDEX_CLOSE_V1`。基准 v1 只接受 `quant_benchmark` 中 `INDEX_CLOSE_V1` 类型（行业等权基准留给后续扩展）；基准缺失直接 FAILED `BENCHMARK_DATA_INCOMPLETE`，不补 0。 |
| D7 | **时点与防未来（硬规则）** | 信号只用 ≤t 的 bar；FactorPanel 每个 t 只用 ≤t 数据；数据集/股票池冻结在 T0。`ALL_A_SHARE` 的幸存者偏差、T0 股票池、无 visible_at 等限制必须写入 `limitations`/`warnings`，不隐藏。`INDUSTRY` universe 的窗口研究仅在**所用行业快照 `as_of_date ≤ startDate` 且窗口内没有更晚生效的行业快照**时允许（否则 1000）；禁止用当前成分回溯历史。行业快照非官方/capturedAt 晚于时点的 warning 原样带出。 |
| D8 | **因子验证口径固定（v1）** | 远期收益 `r(t,h) = close(t+h) / open(t+1) − 1`（t+1 须有 bar 且 `trade_status=NORMAL`、open>0；t+h 须有 close>0；h 为从 t 起数的交易日数，h=1 → T+1 收盘）；IC=Pearson，RankIC=Spearman（并列取平均秩）；分层 Q1..Qq 按 factor 升序、code 升序确定；i 为排序后 0-based 位置，1-based 组号 `floor(i×q/n)+1`（Q1=最低组），组收益=等权平均；衰减 = 同一请求多 horizon 汇总；相关性 = 同日跨股票 Spearman 的均值。样本不足 → `sampleStatus=INSUFFICIENT`（200 返回、带 warning，**不叫验证通过**）。 |
| D9 | **StrategyVersion 与 BacktestRun 分层** | StrategyVersion = 不可变信号定义（SCORE/TRIGGER 规则项、topN、weighting、rebalance、exitPolicy；可引用 `quant_rule` 作为来源但复制为自身 spec）。BacktestRun = 执行上下文（dataset/universe/factorPanelIds/窗口/initialPortfolioState/费用/参与率/基准/engineVersion）。两表 `definition_hash`/`input_checksum` 固定；相同定义/相同输入复用；`reproduceOf` 允许同输入另建复跑对照。 |
| D10 | **实验预登记 = 一次冻结的 REGISTERED 记录** | 字段：hypothesis、falsificationCondition、window、dataset/universe/strategy/backtest、benchmark、primaryMetric、successCriteria `{operator, threshold}`、minSamples（**硬下限 20**，<30 给 warning，建议 30）、sampleUnit=`DECISION_CYCLE`、exclusionRules、stoppingRules、autoConfirmAllowed（默认 false）。`POST /experiments` 直接 `REGISTERED`，不存 DRAFT；**无修改/删除接口**；新版本=`new-version` 新 experimentId（同 group、version+1、previous 指向旧、definitionHash 必须不同）。 |
| D11 | **experiment 与决策的关联沿用 A2 的 `quant_decision.experiment_id`（不改列）** | 3-08 新建决策（RULE/MANUAL）时若带 `experimentId`：必须存在且 `status=REGISTERED` 且 `decision_date ≥ DATE(registered_at)`，否则 1000；旧行不改、读取时如实标未知。样本分母/评估归 3-09；3-08 只提供 `GET /experiments/{id}/decisions` 只读与 `linkedDecisionCount`。 |
| D12 | **Research Report = 不可变的事实性报告快照** | 类型 `FACTOR_VALIDATION` / `FACTOR_CORRELATION` / `BACKTEST` / `EXPERIMENT_REGISTRATION`；payload 含数据/方法/指标/limitations/refs/disclaimer；`conclusion.level=DESCRIPTIVE_ONLY` 且 `verdict=null`；**不是** 3-09 评估报告（`quant_evaluation_report`/EXPLORATORY 属 3-09）。同一 ref 以 `reportHash` 幂等；可输出 markdown。 |
| D13 | **计算归 Spark one-shot + ops，轻量登记归 HTTP** | FactorPanel / FactorValidation / FactorCorrelation / BacktestRun 由 `scripts/research-ops.sh` 新子命令驱动 Spark 执行；无调度器、无常驻 worker、无新容器、无新 Kafka 主题；A3（3-10）后续可调用同一命令/请求接口。StrategyVersion / Experiment / Report / 计算请求（REQUESTED 对象）由 `POST /quant/research/**`（QUANT_MANAGE + X-User-Name）创建并审计。 |
| D14 | **请求、幂等、复跑与账本** | 计算对象状态 `REQUESTED → RUNNING → SUCCESS/FAILED`；同 `inputChecksum` 的未失败对象复用（`reused=true`）；`reproduceOf` 对 SUCCESS 同输入另建新对象（复跑对照，`resultHash` 必须相等）；`requestId` 幂等（同 requestId 同 requestHash 返回原对象，不同 → 1000 `REQUEST_ID_CONFLICT`）；FAILED 不复用，重试同对象新 attempt。账本复用 `quant_pipeline_run(_attempt)`：每个对象独立 pipeline_definition_id 为 `P3_R2_<TYPE>:<objectId>`，避免与 3-07/3-10 唯一键冲突。 |
| D15 | **权限/写边界** | 读 QUANT_VIEW；写 QUANT_MANAGE + 非空 X-User-Name + 同事务 `audit_log`；不新增权限码。只写 3-08 的 13 张新表 + `quant_pipeline_run(_attempt)` + `audit_log`；不改 3-07 数据/表、不写 market/trade/entry、不改旧 quant 结果。3-08 唯一对既有代码的改动是决策创建校验 `experimentId`（只读 `quant_experiment`）。 |
| D16 | **三周高风险拆分（W11–W13）** | W11：迁移草案 + FactorPanel/Validation/Correlation + 读/请求 API；W12：Strategy/Backtest 引擎 + Experiment + Report + FE 契约；W13：ops/账本/锁 + healthcheck + parity/复跑/AC + 回归。先保「面板→验证→回测→预登记→报告」全链可复算；全市场性能基准、完整 FE 页面、真实前瞻样本留 W17–W20/3-09。 |
| D17 | **诚实性** | 3-08 的任何结果/报告都不出现「验证通过」「策略有效」或等效断言；只陈述指标、样本量、限制与 `sampleStatus`。`minSamples` 门槛与成功标准由 3-09 对前瞻样本判定；历史回测不是前瞻评估。 |

---

## 一、目标、可验证结果与非目标

### 1.1 目标（对应阶段计划 PHASE3-08 步骤 ①～⑦）

| 目标（阶段计划步骤） | 可验证结果 |
|---|---|
| ① 因子验证（IC/RankIC、分层收益、衰减、相关性） | 对 `FactorPanel` 生成 `FactorValidation`（逐日 IC/RankIC + 每 horizon 汇总 + 分层 Q1..Qq 均值 + 多 horizon 衰减 + 样本状态）与 `FactorCorrelation`（同日跨股票 Spearman 均值/标准差/正比例）；全部可按 ID 查询、可复算、与手算一致；无未来数据参与。 |
| ② BacktestRun 数据模型 + 参数 | `quant_strategy_version` + `quant_backtest_run`：窗口、调仓、权重、费用、参与率、基准、initialPortfolioState、engineVersion 全部显式入表/入 checksum；结果含日权益、持仓、成交/跳过明细、metrics_json。 |
| ③ 回测与 NEXT_OPEN 同口径 | 自 t 收盘信号 → t+1 开盘成交；执行价=open；仅 NORMAL 成交；参与率 cap、lot 100、现金不足 REJECTED、剩余当日过期；费用公式与 PHASE3-01 交易链一致；T+1；无未来函数；关键绩效与手算一致。 |
| ④ 全市场因子/回测批（Spark，承接 3-07） | `FactorPanel` 对全市场 universe（>1000 代码，不受 3-07 的 1000 上限）多交易日出完整网格，行数 = universeSize × tradeDayCount，覆盖率/缺失/异常可查；Spark 引擎与 3-07 Java 因子批同定义、同值、同判定（parity）；`BacktestRun` 由同一 Spark 体系执行。 |
| ⑤ 实验预登记 | `POST /experiments` 产生 `REGISTERED` 不可变记录（hypothesis/窗口/主指标/成功标准/minSamples/排除与停止规则/autoConfirm）；无修改/删除接口；新版本另建（同 group、version+1）；`experimentId` 决策关联受校验；旧决策只读兼容。 |
| ⑥ Research Report 输出 | 对 validation / correlation / backtest / experiment 生成不可变 `ResearchReport`（payload + markdown）；含数据/方法/指标/限制/引用/免责声明，`conclusion.level=DESCRIPTIVE_ONLY`、无 verdict、无「验证通过」措辞；可按 ref 列表/详情。 |
| ⑦ FE-7 契约 | `/quant/research/**` 读接口 + 写请求契约（因子面板/验证/策略/回测/实验/报告），FE-7 可只读展示、可从报告追溯、可预登记（只读 E2E 不真写）；typegen 由 API-DOCUMENT 生成；不新建第二条前端入口。 |

### 1.2 非目标（PHASE3-08 明确不做）

- **不做 3-09 评估**：评估标准、正式评估报告、样本分母最终裁定、`EXPLORATORY`/「验证通过」判定、人工 vs 规则公平对照评估、`quant_evaluation_report` 均属 PHASE3-09。3-08 只冻结预登记字段并产出历史描述性结果/报告。
- **不做 3-10 日跑/自动确认**：不建调度器/常驻 worker、不自动创建决策/委托/成交，不执行 `autoConfirmAllowed`（只存字段）、不做全链复现编排。
- **不改 3-07**：不改 `quant_dataset_*`、`quant_universe_*`、`quant_industry_snapshot*`、`quant_metric*`、`quant_factor_batch/value`、`quant_benchmark` 或 3-07 API；不重算/回写 3-07 因子批。
- **不改 3-06**：不改决策状态机/决策说明书/复盘审核/Decision 360/委托绑定；仅新增 `experimentId` 创建校验（读 `quant_experiment`）。
- **不改 3-01/交易链**：不回测写 trade/entry，不新增订单类型/成交口径，不写凭证/链；不修改 `trade_order`。
- **不做基本面因子/新因子公式**：沿用 3-07 的 9 个 v1 因子与 `quant_metric_version`；不新增因子定义写接口。
- **不做未授权数据/新闻情绪/LLM**；不做实盘、高频、日内撮合、滑点模型、集合竞价。
- **不做行业等权回测基准（v1）**、自由流通市值加权、总收益/复权基准；不做幸存者偏差修复（无历史 list/status 数据）；不做 `INDUSTRY` 行业成员在窗口内切换的 PIT 回测（无历史快照，直接拒绝或按其时点静态限制）。
- **不做 Parquet/ClickHouse/新存储**；不新增容器/主题/权限码；不做全市场 9 因子全历史性能承诺（只做验收范围内的实测 + 未验声明）。
- **不做报告导出格式**（PDF/Excel 等）——本期 API JSON + markdown 在线报告；导出格式留后续。

### 1.3 与相邻阶段/既有资产的边界

| 相邻 | PHASE3-08 做 | 留给对方 / 不做 |
|---|---|---|
| PHASE3-01 执行口径 | 回测采用同一 NEXT_OPEN + MARKET + DAY 口径、费用/参与率/lot/T+1；引用其公式与常量 | 不改 `trade_order`/`TradeOrderService`/成交/凭证/链；回测无账户/组合风控（明确不同） |
| PHASE3-06 决策闭环 | 校验新决策的 `experimentId`（存在 + REGISTERED + decision_date ≥ DATE(registeredAt)）；按 `experiment_id` 只读关联 | 不改决策状态机/手工决策/memo/360/订单绑定；不自动确认；不改旧行 |
| PHASE3-07 研究数据底座 | 只读消费 `dataset/universe/metric_version/factor_batch/benchmark`；新增 FactorPanel 与后续对象引用这些 ID | 不改 3-07 表/API/回填/种子；不替代或修改 FactorBatch |
| PHASE3-09 评估 | 冻结 experiment 的 hypothesis/window/primaryMetric/successCriteria/minSamples/exclusion/stopping；提供只读关联决策 | 不做评估报告/EXPLORATORY/正式结论；不定义样本分母最终口径（3-09 接手并引用本设计冻结字段） |
| PHASE3-10 日跑 | 给出 ops 命令、请求 API、账本/锁/退出码；A3 可调用 | 不做调度器/自动重试编排/自动确认/全链复现 |
| FE-7（Kimi） | 给出 `/quant/research/**` R2 契约、视图模型、最小字段、预登记向导/报告/只读 E2E 要求 | 本轮不改前端；typegen/页面/E2E 归 Kimi 后续；不写第二条入口 |
| B0–B3 | 不触碰 B0–B3 表/作业/接口；不写 Kafka | 不消费实时事件；不做实时告警/公告 |

---

## 二、现状盘点（2026-12-27 只读）与缺口

### 2.1 既有资产与硬事实

| 资产 | 现状（仓库 + dev；设计依据，不是验收阈值） | 对本阶段的意义 |
|---|---|---|
| 3-07 契约（v1.2，已 APPROVE） | `quant_dataset_version/component/coverage_daily`、`quant_universe_snapshot(_item)`、`quant_metric_version`、`quant_factor_batch/value`、`quant_benchmark`、行业快照三表与 ISO 权限/审计/读 API；Java FactorBatch v1 上限默认 1000（`FACTOR_BATCH_TOO_LARGE`），同步计算 | 3-08 的输入/引用；不修改。**dev 尚未应用 phase44**（a4 实现进行中）；本设计不假设 dev 有这些表/数据 |
| 3-07 设计 v1.2 的重要约束 | DatasetVersion 不可变清单（非物理副本）、`UNIVERSE_ASOF_MISMATCH`、`trade_date == universe.as_of_date == dataset.as_of_date`（FactorBatch）、`definition_hash`、`UNIVERSE_KIND ∈ {ALL_A_SHARE, INDUSTRY}`、行业按 `as_of_date ≤ T` 解析、warnings 对象数组、`limitations` string[] | 3-08 必须沿用；多日因子需要新的 FactorPanel 抽象（受单日 FactorBatch 约束限制） |
| `quant_rule` / `quant_rule_item` | 3 条规则（QR-MED-SCORE-V1、QR-MED-TRIGGER-V1 等），`rule_type` SCORE/TRIGGER、`logic_op`、`top_n`、权重/阈值；`QuantRuleService.run` 的 SCORE=百分位加权（`(less+0.5eq)/n`，方向 HIGHER/LOWER/NEUTRAL，缺失 p=0，分数=100×Σw·p/Σw，保留 2 位）；TRIGGER=条件（AND/OR） | 策略信号语义复用其定义（copy-in，不引用可变行）；3-08 不改 `quant_rule*`/旧 run 看板 79/10/5 |
| `quant_decision`（A2 后） | `source` RULE/MANUAL、`rule_id/rule_version/run_id` 可空、`experiment_id varchar(40)` 可空（只存不校验）、`decision_date`、`created_at`；`quant_decision.experiment_id` 长度 40 | 3-08 experimentId 校验必须匹配（experimentId ≤40；新 experimentId 规划 ≤40）；旧行读时可能未知 |
| 交易费率常量（PHASE3-01 实现） | `trade_instrument` 当前 87 行：STOCK/ETF `commission_rate 0.00025`、`commission_min 5.00`、STOCK `stamp_duty_rate 0.0005`（仅卖出）、`transfer_fee_rate 0.00001`、`lot_size 100`；`execute` 只对 `trade_status=NORMAL` 成交；`cap=floor(volume×rate/lot)×lot`；成交额/费用 2 位 HALF_UP；time=09:30 | 回测费用/参与率/执行价口径对齐；全市场无 `trade_instrument` 行时用固定 `RESEARCH_FEE_V1`（同默认值） |
| 行情事实 | `market_instrument` 6972 = STOCK 5223 + ETF 1749（全部 ACTIVE，list/delist 全 NULL）；`market_daily_bar` 10,968,625（2018-01-02～2026-12-25），`trade_status` 仅 NORMAL/LIMIT_UP/LIMIT_DOWN；无 visible_at；`market_calendar` 至 2026-12-31；`market_index_bar` 8 指数 | 3-08 全市场 universe 只能来自当前标的表（幸存者偏差限制必须披露）；forward return 用交易日历/日线；基准用指数 |
| `quant_metric` / `quant_metric_value` | 9 个指标（v1）、1422 值（12-18/12-22 各 711）；`quant_metric_version`（3-07 新增）为定义真源 | 3-08 因子/策略只读 `quant_metric_version` 的精确 `(code, version, hash)`；不改旧 `quant_metric_value` |
| FE-7 设计 v1.0 | FE-7 工作台范围含 3-07/08/09；视图模型 `FactorBatchRef/StrategyVersionRef/BacktestRunRef/ExperimentRef/Eval...`；报告导出格式另定；E2E 只读 | 3-08 提供契约（字段以本设计 API 为准）；FE-7 不做统计计算/不伪造分页/不写真实回测 |
| ops 与账本 | 3-07 `research-ops.sh`（拟）`dataset-build/industry-import/status`；B3/B0 使用 `quant_pipeline_run(_attempt)`、MySQL 命名锁、退出码 0/1/2/3；`spark-job` profile；`docker-healthcheck.py` | 3-08 复用同一账本/锁/退出码风格；每对象独立 pipeline_definition_id 避免唯一键冲突 |

### 2.2 要闭合的缺口

| 缺口 | 3-08 闭合方式 |
|---|---|
| 无因子验证（IC/RankIC/分层/衰减/相关） | 新 `quant_factor_validation`（+ horizon/daily）+ `quant_factor_correlation` 表与 Spark 作业、读 API、汇总/样本状态/限制 |
| 3-07 FactorBatch 单日、≤1000、Java 同步，无法做全市场多日因子 | 新 `quant_factor_panel(_value)` + Spark one-shot：多日 × 全市场；同 `metric_version/definition_hash`、同公式/判定；parity 对拍 |
| 无 StrategyVersion；`quant_rule` 可变且用旧行业前缀/旧指标 | 新不可变 `quant_strategy_version`（spec + definition_hash）；引用 `quant_metric_version`；保留 SCORE/TRIGGER 语义 |
| 无回测数据模型/可复现执行/绩效 | 新 `quant_backtest_run` + equity/trade/position 表；Spark 引擎按 NEXT_OPEN 同口径；全部参数入 inputChecksum；metrics/resultHash；初始状态/费用/参与率/基准 |
| 无实验预登记；`experiment_id` 可存任意字符串 | 新 `quant_experiment`（REGISTERED 不可变、new-version 新 ID）；决策创建时校验 experimentId；3-09 接手评估 |
| 无报告输出 | 新 `quant_research_report`（immutable payload/markdown/hash；无 verdict）|
| 无请求/执行分离、无账本/锁 | `REQUESTED→RUNNING→SUCCESS/FAILED` + `research-ops.sh` 执行 + 每对象 ledger/attempt + 命名锁 + 孤儿收口；无调度器 |
| 无 healthcheck/FE-7 R2 契约 | overview 增量 + healthcheck 增量；FE-7 契约与字段（§12）；AC 覆盖 |

### 2.3 本阶段不承诺

- 不承诺全市场 9 因子 × 全历史（2018 起）的面板性能/存储已满足；只用验收窗口实测，全量性能/容量在实现验收或 W17–W20 缓冲再评（未验）。
- 不承诺「官方全市场/行业历史成分」：3-07 未授权时只有 MANUAL_SEED 非官方快照；3-08 结果必须带来源/授权/限制，不能宣称官方或正式结论。
- 不承诺「策略有效」；`sampleStatus` 与历史回测只是描述性证据，不代替 3-09 的预登记前瞻评估。
- 不承诺行业等权基准回测/自由流通市值加权/总收益/复权处理（v1 使用不复权日线；费用/分红忽略是已知限制）。
- 不承诺回测能模拟盘中成交/滑点/涨跌停排队/集合竞价；仅按执行日 NORMAL + open 的日线口径（与 Java execute 同）。
- 不承诺用当前标的表的历史 universe 修复幸存者偏差（缺 list/delist/退市数据，只能在 limitations 中说明）。

---

## 三、总体架构、数据流与时间语义

### 3.1 组件与写入边界

```text
 3-07 只读输入：quant_dataset_version (+component)、quant_universe_snapshot(+item)、
                 quant_metric_version、quant_industry_snapshot*、market_daily_bar、market_index_bar、market_calendar
                              │
   ┌──────────────────────────┴──────────────────────────────────┐
   │ hakira-ledger-spark（one-shot，spark-job profile，JDK17）         │
   │  ResearchFactorPanelJob ──→ quant_factor_panel(_value)          │
   │  ResearchFactorValidationJob ──→ quant_factor_validation(+h/d)  │
   │  ResearchFactorCorrelationJob ──→ quant_factor_correlation      │
   │  ResearchBacktestJob ──→ quant_backtest_run/equity/trade/position│
   │  共用：R2RunLedger（quant_pipeline_run/attempt）、命名锁、退出码 0/1/2/3 │
   └──────────────────────────┬──────────────────────────────────┘
                              │ 读写同一 DB（只写 3-08 表/账本；只读 3-07/行情）
   ┌──────────────────────────┴──────────────────────────────────┐
   │ hakira-ledger-quant  /quant/research/**（经 gateway 9000）      │
   │  GET  QUANT_VIEW：面板/验证/相关/策略/回测/实验/报告/overview   │
   │  POST QUANT_MANAGE + X-User-Name：创建请求/策略/实验/报告      │
   │  ExperimentGuard：决策创建校验 experimentId（读 quant_experiment）│
   └───────────────────────────────────────────────────────────────┘
                              │
                 FE-7（Kimi）：因子验证 / 策略回测 / 实验预登记 / 报告
```

| 组件 | PHASE3-08 职责 | 不负责 |
|---|---|---|
| `hakira-ledger-spark`（新增 r2 包） | FactorPanel / Validation / Correlation / Backtest 四个 one-shot 作业；确定性计算、完整网格/汇总/结果哈希；写结果表与账本；只读 3-07/行情 | 不做 HTTP/权限；不写 3-07 表/业务表；不做调度；不跑自动日跑 |
| `hakira-ledger-quant`（新增 research r2 包） | 请求创建/校验、参数规范化、checksum/ID、读 API、报告生成（读结果快照）、实验/策略/报告 HTTP 写；`experimentId` 校验 | 不做重活（由 Spark 执行）；不改 3-07 service/controller；不写 trade/entry/market |
| `scripts/research-ops.sh` + `research_ops.py`（扩展） | `factor-panel-build` / `factor-validate` / `factor-correlate` / `backtest` / `status`；锁/attempt/退出码；触发 spark-job | 不爬取、不改参数、不调度循环、不改 3-07 `dataset-build/industry-import` 语义 |
| `file/phase45_research_validation_backtest.sql`（拟） | 13 张新表；无旧表改动、无种子；`CREATE TABLE IF NOT EXISTS` 幂等 | 不改旧表/旧数据；不 DROP；不建 FK/触发器 |
| `scripts/docker-healthcheck.py` | 增量只读：新表存在性（缺 → WARN）、最近 3-08 作业 FAILED/RUNNING 陈旧、无数据 WARN；不改变旧检查/17 容器 | 不写库、不重试、不修数 |
| `hakira-ledger-quant` 既有 `QuantDecisionService` | 新增 `ExperimentGuard` 调用（只读校验 experimentId） | 不改决策状态机/存储语义；不改旧数据 |
| `frontend/`（Kimi） | 后续实现：因子验证/回测/实验预登记/报告页 + 只读 E2E；typegen 来自 API-DOCUMENT | 本轮不改前端；不在前端重算统计；不伪造数据/分页 |

**写边界（硬约束）：**

- 只写 3-08 新表：`quant_factor_panel(_value)`、`quant_factor_validation(_horizon/_daily)`、`quant_factor_correlation`、`quant_strategy_version`、`quant_backtest_run/_equity_daily/_trade/_position_daily`、`quant_experiment`、`quant_research_report`；共享表只写 `quant_pipeline_run/_attempt`（3-08 每对象的独立 pipeline）与 `audit_log`（HTTP 写镜像）。
- 永远只读：3-07 全部表（dataset/universe/industry snapshot/metric version/factor batch/value/benchmark）、`market_*`、`quant_rule*`、`quant_decision*`（除 ExperimentGuard 只读校验）、`trade_*`、`journal_entry*`、B0–B3 表（`data_snapshot`、`stream_*`、`realtime_alert`、`market_quote_snapshot` 等）。
- 禁止：写任何交易/账务/旧审计/旧告警/旧事件/旧快照；写 Kafka；调用业务写 HTTP API；自动确认/下单/改账；修改 3-07 因子值/目标表。
- 读 API（GET）不写任何表；3-08 的 POST 只创建 3-08 对象 + audit_log，不触发 Spark/不写结果（计算由 ops 执行）。

### 3.2 时间语义（强制区分）

| 名称 | 定义 | 用于 | 不能用于 |
|---|---|---|---|
| `asOfDate` / T0 | `quant_dataset_version.as_of_date`（数据截止交易日，Asia/Shanghai，交易日）| dataset/universe 的 as-of；3-08 所有对象最终引用的数据集时点 | 不是构建时刻；不是信号日窗口 |
| `signalDate` t | 回测/验证窗口内的交易日；`startDate ≤ t < endDate`（回测）；`dateFrom ≤ t ≤ dateTo`（验证）| 计算信号/因子值（只用 ≤t 数据）；信号日 | 不是执行日；不是构建时刻 |
| `executionDate` e | `nextTradingDay(t)`（market_calendar is_open=1 的下一个交易日）；必须 ≤ `endDate`/dataset.as_of_date | 回测委托执行日（open 成交）；forward return 的入场日 | 不能用周末/工作日猜测；不能用 t 当日 open |
| `horizon exitDate` | 以交易日历从 t 起数第 h 个交易日（h=1 → t+1）| 验证远期收益的退出日（close）；| 不能用日历外/未来日期 |
| `windowStartDate` / `windowEndDate` | 回测窗口首末交易日；初始状态在 start close 估值，end close 最后估值 | `quant_backtest_run.start_date/end_date`；研究窗口 | 不是 dataset as_of（end ≤ T0） |
| `asOfTime` | dataset 构建冻结时刻（3-07）；或 attempt 的 data_cutoff | 质量/审计；不作为行情可见性 | 不是 T，不用于 as-of 过滤 |
| `requestedAt` / `registeredAt` | 请求/登记的时刻（Asia/Shanghai，ms）| 审计、排序；Experiment 的 `registered_at` 是「先预登记」的证据：3-09 只能计入 `decision_date ≥ DATE(registered_at)` 的样本 | 不用于历史行情/因子过滤；不改变信号时点 |
| `capturedAt` | 行业快照的采集/导入时刻（3-07）| 来源证据；大于 asOf 时给 warning | 不是 as-of；3-08 沿用 3-07 的 warning，不自行改变解析 |
| `now` | 校验时系统时刻 | 未来日/日期范围校验、created_at、requested_at | 不能作为历史时点过滤条件 |

**防未来硬规则（3-08 必须逐条满足）：**

1. 信号/因子只用 `trade_date ≤ t` 的 `market_daily_bar`；FactorPanel 计算 t 日因子时不得读取 `trade_date > t` 的任何行。仅 forward return 使用 t+1..t+h 的 bar（这是结果变量，不参与信号）。
2. DatasetVersion 的 `as_of_date=T0` 是数据截止；3-08 的窗口 `endDate ≤ T0`；不得读取 >T0 的数据；3-07 的「日线无 visible_at」限制必须写入 limitations。
3. 行业快照只能用 `as_of_date ≤ 当前使用日`；窗口研究使用静态行业池时，要求所用快照 `as_of_date ≤ startDate` 且窗口内没有更晚生效的行业快照（否则拒绝，避免「今天的成分」回测历史）。`ALL_A_SHARE` 的 T0 当前股票池/幸存者偏差必须披露。
4. 回测在 t 收盘产生的委托只在 e=nextTradingDay(t) 开盘执行；不能用 t 日的 close 成交、不能在 t 当日执行；`executionDate > t` 恒成立。初始状态只用于 start close 估值，不来自窗口内未来数据。
5. 基准只用于对照，不参与交易信号；基准序列来自 3-07 同口径（INDEX_CLOSE_V1，close_t/prev_close−1），缺失直接失败不补 0。
6. 复现：同一 `inputChecksum` 的两次成功对象，其 `resultHash` 必须相同；若不同视为缺陷（不覆盖旧结果，报告不一致）。同一数据同参数重跑不允许因哈希/排序不确定而漂移（排序键全部显式：date、code、seq）。
7. 预登记：Experiment 的 `registered_at` 冻结；3-09 只能计入 `decision_date ≥ DATE(registered_at)` 的关联决策；3-08 不因「先看结果再登记」而放宽。

### 3.3 对象关系与主链

```text
quant_dataset_version (T0, checksum) ─┐
quant_universe_snapshot (as_of=T0) ───┼─→ quant_factor_panel（metric@version+hash，dateFrom..dateTo，全网格）
quant_metric_version (code,version,hash)┘             │
                                                        ├─→ quant_factor_validation（+horizon/daily）
                                                        └─→ quant_factor_correlation（panelA×panelB）
quant_strategy_version (definition_hash, spec) ─→ quant_backtest_run（dataset/universe/panelIds/window/initialState/fee/benchmark）
                                                     ├─→ quant_backtest_equity_daily
                                                     ├─→ quant_backtest_trade
                                                     └─→ quant_backtest_position_daily
quant_experiment（REGISTERED, definition_hash） ──→ quant_decision.experiment_id（3-06）→ 3-09 评估
quant_research_report（reportType, refId, reportHash, payload/markdown）
```

- 引用关系全部用显式 ID：`panelId`、`validationId`、`correlationId`、`strategyVersionId`、`backtestId`、`experimentId`、`reportId`；不允许靠名称/`strategy` 字符串。
- 不可变：StrategyVersion、已登记 Experiment、最终 ResearchReport、SUCCESS 的 FactorPanel/Validation/Correlation/Backtest 结果均不更新；修订=新对象（Experiment 新版本；复跑=新对象 `reproduceOf`；面板/验证/回测的失败重试=同对象新 attempt，不覆盖 SUCCESS）。
- 3-07 FactorBatch 与此链并存：3-07 单日 Java 小批仍是其自身接口；3-08 的验证/回测只读 FactorPanel（不读 3-07 FactorBatch，避免混用两种运行时）。

**窗口内的 universe 适用性（3-08 共用守卫 §3.0；FactorPanel / FactorValidation / Backtest 三处同一实现）：**

窗口 `[winFrom, winTo]`：FactorPanel 与 FactorValidation 用 `dateFrom..dateTo`；Backtest 用 `startDate..endDate`。

- 必须先满足 3-07：dataset `PUBLISHED` 且 `quality_status∈{PASS,WARN}`；universe `PUBLISHED`；`universe.as_of_date == dataset.as_of_date`；因子面板 `SUCCESS` 且 dataset/universe 与请求一致。
- `ALL_A_SHARE`：允许；limitations 继承 3-07 universe 清单（含 `UNIVERSE_FROZEN_AT_ASOF`、`SURVIVORSHIP_BIAS_RISK` 等；缺则 3-08 补齐，不删原项）。
- `INDUSTRY`：**三处请求都必须**校验 universe 的 `industrySnapshotId` 对应快照：`industrySnapshot.as_of_date ≤ winFrom`（否则 1000 `INDUSTRY_SNAPSHOT_NOT_EFFECTIVE_AT_WINDOW_START`），且同 standard 下 `(industrySnapshot.as_of_date, winTo]` 无 PUBLISHED 快照（否则 1000 `INDUSTRY_SNAPSHOT_CHANGES_IN_WINDOW`）；通过后给 warnings（对象数组）：`authority != LICENSED_OFFICIAL` / `is_official=0` → `{code:INDUSTRY_SNAPSHOT_NON_OFFICIAL}`；`DATE(captured_at) > winFrom` → `{code:INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF, capturedAt}`；limitations 继承 universe 清单。
- 非 `ALL_A_SHARE`/`INDUSTRY` 的 universe kind：1000 `UNIVERSE_KIND_NOT_SUPPORTED`。
- 守卫的 `warnings`/`limitations` 必须进入 panel/validation/correlation/backtest 响应与 Research Report（报告不得丢弃 `INDUSTRY_SNAPSHOT_NON_OFFICIAL` / `INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF`）；负例与错误码见详设 §3.0、AC-10/AC-18。**快照时机**：warnings/limitations 在**创建请求时**冻结写入对象行（panel/validation/correlation/backtest/experiment 均有该两列），后续 GET/报告只读该快照、不重算 guard；之后导入的新行业快照不得改变旧对象或同一 ref 的 reportHash。

---

## 四、全市场因子面板（FactorPanel，B3-scale）

### 4.1 定位与与 3-07 FactorBatch 的关系

3-07 的 FactorBatch 只服务「一个 metric × 一个 tradeDate × 冻结 universe（≤1000）」的 Java 同步批（`trade_date == universe.as_of_date == dataset.as_of_date`）。因子验证与跨日回测需要「同一 dataset/universe 下，多个交易日的因子值」，3-07 的模型不直接支持；3-08 以新表 **FactorPanel** 补齐，不改 3-07 任何不变量。

| 维度 | 3-07 `quant_factor_batch`（不变） | 3-08 `quant_factor_panel`（新增） |
|---|---|---|
| 粒度 | 1 metric × 1 trade_date × universe × dataset | 1 metric × **dateFrom..dateTo 每个交易日** × universe × dataset |
| 执行 | quant Java 同步（POST factor-batches） | Spark one-shot（`research-ops.sh factor-panel-build`，先 POST 请求）|
| 上限 | 单批 universe 默认 1000（`FACTOR_BATCH_TOO_LARGE`） | 无 1000 上限；默认上限 `quant.research.factor-panel.max-universe-size=6000`（全市场 5223 级别可做；超过 1000 为 B3-scale） |
| 值网格 | universe × 1 日 | universe × 区间内全部交易日；每格恰一行 OK/MISSING/INVALID |
| engine | `quant-factor-v1`（3-07） | `spark-factor-v1` |
| 定义真源 | `quant_metric_version(code,version,definition_hash)` | 同左；逐字复用，不另建定义 |
| 复用 | inputChecksum SUCCESS | inputChecksum 的未失败对象（REQUESTED/RUNNING/SUCCESS）复用 |
| 谁消费 | 3-07 因子研究页 | 3-08 validation / correlation / backtest |

- **不废弃、不修改** 3-07 FactorBatch；3-08 的验证/回测只读取 FactorPanel（不混用两种引擎）。3-07 的 `definition_hash` / `FACTOR_DEF_V1`、reasonCode、异常规则（稳健 z：n≥5、MAD>0、`abs(0.6745×(x−median)/MAD)>8` → `EXTREME_ROBUST_Z`，只标不改值）是唯一口径；parity 的唯一算法 = 复刻 3-07 Java `FactorCalculator` 的 **double 中间运算**、最终 `BigDecimal.valueOf(double).setScale(6, HALF_UP)`（不得用 BigDecimal 中间计算）；逐 t bar 窗口同 3-07（`max(dataset.date_from, t−250 天)..t`）；reasonCode 五枚举 = `INSUFFICIENT_HISTORY` / `NO_BAR_ON_T` / `INVALID_CLOSE_ON_T` / `FORMULA_NOT_AVAILABLE` / `NON_FINITE_VALUE`；固定向量 `VEC-9-60` 见详设 §3.4（AC-02）。
- 时间范围：`dateFrom..dateTo` 均为交易日且在 dataset `[date_from, as_of_date]` 内；计算 t 日因子时只用 `trade_date ≤ t` 的 `market_daily_bar`，逐 t 取 250 天窗口且 `validBars` 口径与 3-07 相同（不足 `minHistory` → `INSUFFICIENT_HISTORY` 等，详见详设 §3.3）。

### 4.2 网格、状态、计数与限制

- 每面板固定一个 metric `(metricCode, metricVersion, definitionHash)`；dataset / universe 必须与请求完全一致且 PUBLISHED（universe.as_of_date == dataset.as_of_date）。
- 网格 = 区间内每个交易日 × universe 每个 item：`row_count = trade_day_count × universe_size`；`ok_count + missing_count + invalid_count = row_count`；`coverage_ratio = ok_count / row_count`（6 位）；`anomaly_count` 只标不改值。
- 值表：`OK` 才有 `value`（6 位）；`MISSING` / `INVALID` 的 value 为 NULL（不写 0），带 `reason_code`；五枚举固定为 `INSUFFICIENT_HISTORY`（MISSING）/ `NO_BAR_ON_T`（MISSING）/ `INVALID_CLOSE_ON_T`（INVALID）/ `FORMULA_NOT_AVAILABLE`（MISSING）/ `NON_FINITE_VALUE`（INVALID）（与 3-07 `FactorBatchService` 同序同码）；`anomaly_flags_json` 沿用 `EXTREME_ROBUST_Z`。
- 缺失原因聚合 `missing_reasons_json`；`stats_json` 记 `engineVersion/anomalyRuleVersion/anomalyCount` 等（不落大体量逐日统计；逐日异常在 value 行）。
- 不新增「复权/净利润」等口径；面板沿用 3-07 的原始日线口径与「不复权」限制；`limitations` 响应从 dataset/universe 继承并追加 `RESEARCH_PANEL_SPARK_FORMULA_PARITY_REQUIRED` 等。

### 4.3 幂等、复用与状态

- `inputChecksum = FACTOR_PANEL_INPUT_V1`（metricCode/version/hash + dataset 版本与 checksum + universe 版本与 checksum + dateFrom/to + engineVersion）；同输入且已有 `REQUESTED/RUNNING/SUCCESS` → 返回已有 `panelId`（`reused=true`，不新建）；只有 FAILED 时新建面板（失败材料保留）。
- `POST /factor-panels` 一次可提交多个 metricCodes（请求级校验失败整体 1000，不建面板）；每个 metric 各自一个面板、各自 Spark 运行。状态：`REQUESTED → RUNNING → SUCCESS/FAILED`（`requestedBy/At`、`startedAt/finishedAt`、`errorCode/errorMsg`）。
- 幂等写入：一个面板同一次执行先按 `panel_id` 清掉该面板旧的未完成值（仅允许 FAILED 重试），再写完整结果。读取只看 SUCCESS 面板的完整网格；非 SUCCESS 的值不对任何 API/验证/回测可见。

## 五、因子验证（FactorValidation / FactorCorrelation）

### 5.1 输入与请求

- 以 `panelId` 为输入（一个因子一个面板），窗口默认=面板范围，可缩窄（必须在面板/数据集范围内）。请求参数：`horizons`（默认 `[1,2,3,5,10,20]`；1..120、≤8 个、升序去重）、`quantileCount`（默认 5，2..10）、`minObs`（默认 20，≥5）、`minDates`（默认 20，≥5）。
- 校验：panel SUCCESS；dateFrom/dateTo 是面板内交易日；horizon 合法；样本参数合法；`inputChecksum`（`FACTOR_VALIDATION_INPUT_V1`）；panel 的 dataset/universe/metric 版本信息带入结果。

### 5.2 远期收益口径（固定 `NEXT_OPEN_TO_CLOSE_V1`）

- 对信号日 t（交易日）与 horizon h：`entry = nextTradingDay(t)`，`exit = 以交易日历从 t 起第 h 个交易日`（h=1 即 t+1）。
- 可计算条件：entry ≤ dataset.as_of_date 且 exit ≤ dataset.as_of_date；`market_daily_bar(code, entry)` 存在、`trade_status=NORMAL`、`open>0`；`market_daily_bar(code, exit)` 存在且 `close>0`。
- `forwardReturn = close(exit) / open(entry) − 1`；不含费用、分红、复权（limitation 必带）。不使用 `close(t)` 作为入场、不使用 t 当日 open；不读取 > dataset.as_of_date 的数据。
- 横截面样本 = 当日 panel `OK` 且 `value != null` 且 forwardReturn 可计算的代码（以 code 唯一）。不足 `minObs` → 该日该 horizon IC/RankIC 为空，reason `INSUFFICIENT_SAMPLES`；零方差 → `NO_VARIANCE`；窗口不足 → `NO_FORWARD_WINDOW`。

### 5.3 IC / RankIC / 分层 / 衰减 / 相关性（概要）

| 指标 | 口径 |
|---|---|
| IC_t,h | 横截面 Pearson：`corr(x_i, r_i(t,h))`，n≥minObs；值 8 位存储；null 不写 0 |
| RankIC_t,h | x 与 r 的 Spearman：对两者取**平均秩（ties average）**后的 Pearson（等价于秩相关） |
| 汇总（每 horizon） | nDates（IC 非空日数）、nObs（这些日的样本和）、mean/median/std（样本标准差，n−1）、ICIR=mean/std（std 0/无→null）、positiveRatio=IC>0 日占比；RankIC 同理 |
| 分层收益 | 对每个 t,h：按 (value 升序, code 升序) 排序；i 为排序后 **0-based** 位置，1-based 组号 = `floor(i×q/n)+1`（0-based group=floor(i×q/n)，Q1=group0 最低组）→ Q1..Qq；每组等权平均 forwardReturn；`topReturn=Qq`、`bottomReturn=Q1`、`longShort=Qq−Q1`；跨日聚合=各组的日收益均值；n<max(minObs,q) 的日不计算分层 |
| 衰减 | 同一请求的多个 horizon 汇总即 horizon 衰减：看 meanIC/meanRankIC 与 longShort 随 horizon 变化；不另定义时间滞后 IC（后续可扩展） |
| 相关性 | `FactorCorrelation`：两个 panel（同 dataset/universe；date 范围取交集，可由请求缩窄）逐日取二者都 OK 的代码、Spearman，n≥minObs；汇总 nDates/mean/std/min/max/positiveRatio + `daily_corr_json` |
| 样本状态 | horizon 级：`ADEQUATE` 当 nDates≥minDates；否则 `INSUFFICIENT`。验证头级：所有 horizon 都 ADEQUATE 才 ADEQUATE；`warnings` 带 `{code:INSUFFICIENT_SAMPLE}` 等对象 |

**诚实性**：样本不足、缺失/异常、无方差、区间不足时照实返回「无该指标/样本不足」，不报错、不补 0、不把 `INSUFFICIENT` 叫「验证通过」；不计算显著性/收益承诺。3-08 不做基于 IC 的「因子有效」裁决（3-09 才有评估口径）。

## 六、策略版本与回测（StrategyVersion / BacktestRun）

### 6.1 StrategyVersion（不可变信号定义）

- 字段：`strategyVersionId`、`strategyName`、`versionNo`、`previousStrategyVersionId?`、`ruleType ∈ {SCORE,TRIGGER}`、`logicOp?`（TRIGGER 的 AND/OR）、`topN`（1..100）、`weighting ∈ {EQUAL_WEIGHT,SCORE_PROPORTIONAL}`、`spec`（items、rebalance、exitPolicy、execution 等）、`definitionHash=STRATEGY_DEF_V1`、`status=ACTIVE`。
- `items` 每项 `metricCode/metricVersion`（必须是 `quant_metric_version` 精确存在、带 `definitionHash` 与 `direction` 快照）。SCORE 项含 `weight>0`；TRIGGER 项含 `operator ∈ {>,>=,<,<=,BETWEEN}`、`threshold1`、`threshold2?`；不合法 → 1000。
- 信号语义复用现 `QuantRuleService.run`：SCORE 的百分位 `(less+0.5eq)/n`、方向 HIGHER 取 p、LOWER 取 1−p、NEUTRAL 取 `max(0,1−|v−50|/50)`、缺值 p=0、分数 `100×Σw·p/Σw`，定级 2 位 HALF_UP，排序分降序后**同分按 code 升序**（较旧实现补确定性 tie-break）；TRIGGER 按 logicOp 判真，命中按 code 升序取前 topN（如超过）。
- `rebalance`: `{frequency: DAILY|EVERY_N_DAYS, n?: 2..60}`（锚点=窗口 start 的交易日索引 0）；`weighting`：EQUAL_WEIGHT 或仅 SCORE 可用的 SCORE_PROPORTIONAL（权重=score_i/Σscore）；TRIGGER 必须 EQUAL_WEIGHT。
- `exitPolicy`: 可选 `{stopLossPct?: (0,1), takeProfitPct?: (0,2), maxHoldDays?: 1..250}`（可全空=仅按调仓）；退出在 t 收盘判断、t+1 开盘执行（详见详设 §5.7）。
- 不可变：无 PUT/PATCH/DELETE；`definitionHash` 相同（含规范化 spec）→ 返回既有对象（reused）；否则新建。`previousStrategyVersionId` 仅表示来源，`versionNo=prev+1`；`quant_rule` 可作为来源（`sourceRuleId/sourceRuleVersion` 仅留痕，不改旧规则）。

### 6.2 BacktestRun 参数（全部显式入表 & inputChecksum）

| 参数 | 类型/缺省 | 语义 |
|---|---|---|
| `strategyVersionId` | 必填 | 引用不可变策略；`strategySpec` 快照一并存 run 便于审计 |
| `datasetVersionId` / `universeSnapshotId` | 必填 | 数据集（T0≥end，PUBLISHED，quality≠FAIL）；universe（as_of=T0；窗口适用性按 §3.3 守卫） |
| `factorPanelIds[]` | 必填 | 必须**恰好覆盖**策略用到的每个 `(metricCode,metricVersion,definitionHash)`，每个 panel SUCCESS、同 dataset/universe、覆盖 [start,end]；不匹配 1000 `FACTOR_PANEL_SET_MISMATCH` |
| `startDate` / `endDate` | 必填 | 交易日；`start<end`；都在 dataset 范围内；至少 2 个交易日（否则 `BACKTEST_WINDOW_TOO_SHORT`） |
| `benchmark` | 缺省 `{benchmarkCode: IDX-000300, methodVersion: INDEX_CLOSE_V1}` | 必须是 `quant_benchmark` 的 ACTIVE INDEX 基准且 methodVersion 一致；v1 不支持行业等权（1000 `UNSUPPORTED_BENCHMARK_TYPE`） |
| `initialPortfolioState` | 必填 | `{cash: decimal(18,2) ≥ 0, positions:[{code, qty>0 且 100 的倍数, avgCost>0}]}`；code 必须在 universe items；start 日必须有 close>0（否则 1000）；初始权益 = cash + Σ_c round(qty_c×close(start)_c, 2)（逐仓先 round2 再求和，不再二次 round；= equity_0） |
| `participationRate` | 缺省 0.10 | (0,1]；cap=floor(volume×rate/100)×100；与 Java `execute` 默认一致 |
| `feeModel` | 缺省 `RESEARCH_FEE_V1` | `{commissionRate:0.00025, commissionMin:5.00, stampDutyRate:0.0005(仅卖), transferFeeRate:0.00001, lotSize:100}`；可传覆盖但必须验范围并整体入 checksum；lot 固定 100（v1） |
| `executionPolicy/orderType/tif` | 固定 `NEXT_OPEN/MARKET/DAY` | 传其它 → 1000 `BACKTEST_EXECUTION_NOT_SUPPORTED`；`engineVersion` 缺省 `spark-backtest-v1` |
| `engineVersion` | 缺省 `spark-backtest-v1` | 入 checksum；实现/参数语义变更须新版本（旧 run 可复算对照） |
| `requestId` / `reproduceOf` | 可选 | 幂等键 / 对同输入 SUCCESS 另建复跑（新 id；inputChecksum 必须相同）；见 §11 |

### 6.3 回测执行（与 NEXT_OPEN 同口径）

```text
D[0]=startDate ... D[K]=endDate（交易日；K=交易日索引差≥1，D 共 K+1 行）；初始状态在 D[0] close 估值
对 i = 0..K：
  a) 用 D[i] open 执行 D[i-1] 产生的待执行委托（先卖后买；i=0 无）
  b) 以 D[i] close 估值：逐仓 marketValue=round2(qty×lastPrice(D[i])) → positionValue=ΣmarketValue → equity_i=cash+positionValue（详设 §5.9 单一聚合）；记录权益/持仓
  c) 若 i<K 且 i 是调仓日：用 ≤D[i] 的 panel 信号计算 SCORE/TRIGGER→topN→权重→目标持仓
     否则（i<K）：目标=现持仓（仅考虑退出规则）
  d) 退出规则在 D[i] close 判定（stopLoss/takeProfit/maxHold，含费用 avgCost）；命中→剔除目标
  e) 目标数量=floor(targetWeight×equity_i / close(D[i]) / 100)×100；
     与现持仓差→生成 D[i+1] open 的 BUY/SELL 委托（BUY 记 rank，SELL 记原因）；i=K 不发新信号
D[K] close：最后估值；计算 metrics/resultHash（K=D 行数−1；年化用 250/K）
```

- **委托执行（在 e 开盘）**：卖单 code 升序 → 买单 rank 升序、code 升序。每条委托：`bar(e)` 缺失 → EXPIRED（`NO_BAR`）；`trade_status≠NORMAL` → EXPIRED（`NON_NORMAL_TRADE_STATUS`）；`open` 缺失/≤0 → EXPIRED；`cap=floor(volume×rate/100)×100`（0 → EXPIRED `VOLUME_CAP_ZERO`）；`filled=min(requested, cap, heldQty 对卖单)`；`price=open(e)`；`amount=round(price×filled,2)`；费用按默认费率 2 位 HALF_UP；`filled<requested` → PARTIALLY_FILLED 且 `expiredQty=requested−filled`（`reasonCode=PARTICIPATION_CAP`）；卖单余量当日作废。买单 `cash < amount+fees` → 整笔 REJECTED（`INSUFFICIENT_CASH`）。`filled==0` → 无成交（状态见 §5.8 详设）。
- **T+1**：所有委托来自上一交易日收盘信号、次一交易日开盘执行；在 e 开盘买入的股票只能在 e 收盘及以后产生卖出信号、e+1 开盘成交 → 当日买入当日不可卖，T+1 自然满足。初始持仓视为已解锁。
- **估值（单一聚合顺序）**：当日无 bar 用最近可得 close（`priceDate` 记录）；停牌日不触发退出信号；逐仓 `marketValue=round(qty×valuationPrice,2)` → `positionValue=ΣmarketValue`（2 位不再舍入）→ `equity=cash+positionValue`（不再二次 round）。`initialEquity` 同序。不得用 `positionValue=equity−cash` 反推。
- **禁止**使用 `D[i]` 之后的任何 bar 来算 D[i] 的 target（退出规则使用 D[i] close 合法）；不使用 t 当日 open 成交；不得读取 >T0 的数据。
- **avgCost**：含买入费用的加权平均成本价（6 位）用于 exitPolicy 的涨跌阈值；卖出不改变剩余 avgCost；清仓后重开重新计 `entryDate`。`maxHoldDays` 从首次建仓执行日计（加仓不重置）。
- **回测不写交易链**：无账户、无风控/凭证/链；仅用于研究对照。费用/价格口径与 Java 相同不代表回测=模拟盘执行。

### 6.4 基准、绩效与复现

- **基准**（INDEX_CLOSE_V1）：在 dataset 范围内取该指数每个交易日 close；`benchmarkDailyReturn_t = close_t / close_prev − 1`（close_prev = 前一可得交易日，3-07 口径）；`benchmarkValue` 从 start=1 开始累乘；任一 D[i]（i≥1）缺 close 或无前值 → 整次 FAILED `BENCHMARK_DATA_INCOMPLETE`（不补 0）。
- **关键绩效**（metrics_json，`r2-backtest-metrics-v1`）：`initialEquity/finalEquity/totalReturn/annualizedReturn(250 日)/annualizedVolatility(样本标准差×√250)/maxDrawdown(正幅 0..1，区间峰谷日期)/benchmarkTotalReturn/excessTotalReturn/turnoverRatio(单边=(买额+卖额)/(2×平均权益))/totalFees/feeRatio(totalfees/平均权益)/buyAmount/sellAmount/trade 计数（filled/partial/expired/rejected/skipped）/holdingsCountEnd/cashEnd`；全部数值按定义舍入（比率 10 位、金额 2 位 HALF_UP）。收益区间数 `K = 交易日索引(end) − 交易日索引(start) = D 行数 − 1`，`E_0..E_K` 共 K+1 行；`annualizedReturn=(E_K/E_0)^(250/K)−1`、`annualizedVolatility` 用 dailyReturn(1..K)（K<2 → null）、`finalEquity=E_K`、`averageEquity` 为 E_0..E_K 均值。
- **resultHash**：`R2_BACKTEST_RESULT_V1` canonical 文本（inputChecksum + metrics + 有序 equity 行 + 有序 trade 行）的 SHA-256；同 inputChecksum 的两次成功对象必须 resultHash 相等（复跑对照），不一致为缺陷，不覆盖旧 run。
- **复跑**：`POST /backtests` 同 inputChecksum 默认返回现有未失败对象（reused=true）；要另建对照需带 `reproduceOf=<existingId>`（引用必须 SUCCESS、同 inputChecksum），生成新 backtestId 且 resultHash 应相同；列表可按 inputChecksum/status 查。

## 七、实验预登记（Experiment）

### 7.1 预登记字段（REGISTERED 后冻结）

| 字段 | 要求 |
|---|---|
| `title` / `hypothesis` / `falsificationCondition` | 非空；说明「想验证什么、怎样算不支持/证伪」；不做事后补写 |
| `windowStartDate` / `windowEndDate` | 前瞻样本的决策日期窗口；`start ≤ end`；与 dataset/universe/strategy/backtest 引用一起冻结 |
| `datasetVersionId` / `universeSnapshotId` / `strategyVersionId` | 必填，存在且可用；`universe.as_of_date==dataset.as_of_date`；dataset/universe 与 backtest（若给）一致 |
| `backtestRunId?` | 可选；若给必须 SUCCESS，且与 strategy/dataset/universe 一致（用于关联历史回测，非评估依据） |
| `benchmark?` | 可空；若给必须为 ACTIVE INDEX 基准（3-09 评估可用；不参与本阶段） |
| `primaryMetric` | `NET_RETURN` / `EXCESS_RETURN` / `MAX_DRAWDOWN` / `WIN_RATE` / `PROFIT_FACTOR`（v1；3-09 可扩展） |
| `successCriteria` | `{operator: >= 或 > 或 <= 或 <, threshold: number}`；与 primaryMetric 一起冻结；3-09 判定 |
| `minSamples` | 整数，**硬下限 20**（<20 → 1000 `MIN_SAMPLES_BELOW_FLOOR`）；<30 → warning `MIN_SAMPLES_BELOW_RECOMMENDED`（建议 30）；冻结后不能改 |
| `sampleUnit` | v1 只接受 `DECISION_CYCLE`（决策周期） |
| `exclusionRules` | 布尔键：`excludeBackfill`（默认 true）、`excludeCancelled`（默认 true）、`excludeManualOverride`（默认 false）；未知键 1000 `UNSUPPORTED_EXCLUSION_RULE` |
| `stoppingRules` | 可空字段：`stopAfterDate`（日期 ≥ windowStart）、`stopIfDrawdownExceeds`（(0,1)）、`stopIfLossStreak`（1..100）；未知键 1000；3-08 只冻结，3-09 解释 |
| `autoConfirmAllowed` | 默认 false；3-08 只存（不实施自动确认，3-10 才可能使用） |
| `experimentId` / `versionNo` / `experimentGroupId` / `previousExperimentId` / `registeredAt` / `registeredBy` / `definitionHash` | 服务端生成/冻结；`definitionHash=EXPERIMENT_DEF_V1(spec)` |

### 7.2 冻结、新版本与真实性

- `POST /quant/research/experiments` 直接写 `status=REGISTERED`（无 DRAFT 表/无草稿 API；FE 草稿只在浏览器内存，关闭向导不写库）。
- **无 PUT/PATCH/DELETE**；任何修改 = `POST /experiments/{id}/new-version`：新 `experimentId`、`experimentGroupId=原 group`、`versionNo=原+1`、`previousExperimentId=原 id`、`registeredAt/by` 新写；新 `definitionHash` 必须 ≠ 原（否则 1000 `IDENTICAL_EXPERIMENT_DEFINITION`）。旧版本原样可查。
- `GET /experiments/{id}` 返回冻结 spec、definitionHash、linkedDecisionCount、`warnings`、`limitations`；`GET .../decisions` 只读列出 `quant_decision.experiment_id = id`（按 decision_date desc，真实分页），不做评估。
- Experiment 的 warnings/limitations 登记时冻结（`warnings_json`/`limitations_json` 列）：给 `backtestRunId` → 取其冻结快照；**未给且 universe 为 INDUSTRY → 按 §3.0 同 warning 公式（winFrom=windowStartDate）含 `INDUSTRY_SNAPSHOT_NON_OFFICIAL` 与 `INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF`（`DATE(captured_at)>windowStartDate` 时，明确包含）**；ALL_A_SHARE 无行业 warning；登记不做拒绝式窗口守卫。
- **3-09 将使用的样本资格约定（本设计冻结、供后续引用）**：`decision_date ∈ [windowStartDate, windowEndDate]` 且 `decision_date ≥ DATE(registeredAt)`（只计登记后日期的决策），按 `quant_decision.experiment_id` 关联；样本分母/各状态数量/排除处理以 3-09 详细设计为准，3-08 不实现评估。

### 7.3 与决策的关联校验（3-06 边界）

- 保持 `quant_decision.experiment_id` 为唯一关联来源；3-08 不新增关联表。
- 新决策（`QuantDecisionService.create` 与 `createManual`）若 `experimentId` 非空：查 `quant_experiment`，不存在 → 1000 `EXPERIMENT_NOT_FOUND`；`status≠REGISTERED` → 1000 `EXPERIMENT_NOT_REGISTERED`；`decision_date < DATE(registered_at)` → 1000 `EXPERIMENT_NOT_YET_REGISTERED`。
- 历史（3-08 之前创建）的决策行不回填/不改写；读接口按原值显示，未知 experimentId 不作为 3-08 的样本。A2 时期允许任意 experimentId 的旧测试需以合法 REGISTERED 夹具更新（实现时处理）。

### 7.4 样本门槛 / 无结论诚实性

- 3-08 只冻结 `minSamples`/`successCriteria`/`exclusionRules`/`stoppingRules`，不产生「达到门槛/验证通过/策略有效」结论；这些由 3-09 对**前瞻样本**判定；样本不足时 3-09 只能给 EXPLORATORY。
- 3-08 的因子验证 `sampleStatus` 仅是**描述性样本量标记**（nDates≥minDates），不冒充 3-09 的门槛；报告写明「不是评估结论」。
- 历史回测 ≠ 前瞻评估：`BacktestRun` 结果不参与 `Experiment` 的成功标准判定；禁止把回测指标当「验证通过」。

## 八、Research Report（事实性研究快照）

- 类型：`FACTOR_VALIDATION`、`FACTOR_CORRELATION`、`BACKTEST`、`EXPERIMENT_REGISTRATION`。
- 生成：`POST /quant/research/reports {reportType, refId}`（QUANT_MANAGE + X-User-Name）；ref 必须存在且终态（validation/correlation/backtest `SUCCESS`；experiment `REGISTERED`），否则 1000 `REPORT_REF_NOT_READY`。
- 内容：schemaVersion=`r2-report-v1`、reportType、refId、title、dataAsOf、`sections[]`（QUESTION/DATA/METHOD/RESULTS/LIMITATIONS/REPRODUCE 的 label/value）、`metrics`、`refs`（datasetVersionId、universeSnapshotId、panelIds、strategyVersionId、backtestId、experimentId…）、`limitations[]`、`warnings[]`、`disclaimer`、`conclusion={level: DESCRIPTIVE_ONLY, verdict: null}`。
- 对 EXPERIMENT_REGISTRATION：列出冻结假设/窗口/主指标/成功标准/minSamples/排除与停止规则；状态写「已预登记；尚无评估/无结论」，不写「通过」。
- `reportHash = SHA-256(canonical payload)`（payload 不含 generatedAt/generatedBy/reportId，保证同 ref 同内容可幂等）；`reportId` 新生成；同一 (reportType, refId, reportHash) 已存在 → 返回既有（reused=true）。payload 与 markdown 一并存；markdown 由 payload 确定性渲染。
- 不可变：无 update/delete；`GET /reports`（按 type/refId 过滤、真实分页）与 `GET /reports/{id}`（含 payload、markdown、hash、generatedBy/At）。
- 报告仅描述历史/预登记事实，不含 3-09 的评估结论；不承诺收益；不出现「验证通过/策略有效」等同义句；limitations 必含数据时点/来源/非官方/幸存者偏差/成本简化的适用项。payload 的 warnings/limitations 只从对象冻结快照列读取（不重查 universe/guard；后续新快照不改旧报告/ reportHash）。

---

## 九、数据模型与迁移（概要）

**新增 13 张表（独立新表；不改旧表/旧列/旧数据；无 FK/触发器；全部 `ENGINE=InnoDB utf8mb4_unicode_ci`、`datetime(3)`、JSON 按项目惯例）：**

| # | 表 | 用途 / 关键约束 |
|---|---|---|
| 1 | `quant_factor_panel` | 单因子多日全市场面板头：id `FP-yyyyMMdd-<8hex>`、metric code/version/hash、dataset/universe、dateFrom/to、engine、inputChecksum、universeSize、tradeDayCount、rowCount、ok/missing/invalid/anomaly 计数、coverage、missingReasons、status/错误、requestedBy/At、started/finished |
| 2 | `quant_factor_panel_value` | PK `(panel_id, trade_date, code)`；value（6 位，NULL 不算 0）、value_status、reason_code、anomaly_flags_json |
| 3 | `quant_factor_validation` | 验证头：panel/metric、dataset/universe、区间、horizons、quantileCount、minObs、minDates、forwardReturnMethod、engine、inputChecksum、sampleStatus、warnings、status、reproduceOf、resultHash、requestId/hash、createdBy/At、started/finished |
| 4 | `quant_factor_validation_horizon` | PK `(validation_id, horizon_days)`；nDates/nObs/mean/median/std/ICIR/positiveRatio（IC 与 RankIC）、top/bottom/longShort、quantileMeanReturns、sampleStatus、reasons |
| 5 | `quant_factor_validation_daily` | PK `(validation_id, signal_date, horizon_days)`；n、ic、rankIc、reasonCode、quantileReturns、top/bottom/longShort |
| 6 | `quant_factor_correlation` | 相关性：correlationId、panelA/B（metric 冗余）、dataset/universe、dateFrom/to、method、minObs、minDates、engine、inputChecksum、nDates/nObs/mean/std/min/max/positiveRatio、sampleStatus、dailyCorrJson、status、reproduceOf、resultHash、requestId/hash、createdBy/At |
| 7 | `quant_strategy_version` | 策略不可变版本：strategyVersionId、name、versionNo、previousId、ruleType、logicOp、topN、weighting、spec_json、definitionHash（UNIQUE）、status ACTIVE、createdBy/At |
| 8 | `quant_backtest_run` | 回测头：backtestId、strategyId/hash + spec 快照、dataset/universe、factorPanelIds、start/end、benchmark fields、initialPortfolioStateJson、initialEquity、participationRate、feeModelJson、executionPolicy/orderType/tif、engineVersion、inputChecksum、status、error、metricsJson、warnings、limitations、reproduceOf、resultHash、requestId/hash、createdBy/At、started/finished |
| 9 | `quant_backtest_equity_daily` | PK `(backtest_id, trade_date)`：equity/equityIndex/cash/positionValue/dailyReturn/benchmarkValue/benchmarkIndex/benchmarkDailyReturn/drawdown/holdingsCount/buyAmount/sellAmount/fees |
| 10 | `quant_backtest_trade` | PK `(backtest_id, trade_seq)`，UK `(backtest_id, signal_date, code, side)`；signal/execution date、code、side、requestedQty、filledQty、expiredQty、price、amount、commission、stampDuty、transferFee、status∈{FILLED,PARTIALLY_FILLED,EXPIRED,REJECTED,SKIPPED}、reasonCode、triggerCode、rankNo、targetWeight |
| 11 | `quant_backtest_position_daily` | PK `(backtest_id, trade_date, code)`：qty、avgCost、entryDate、valuationPrice、priceDate、marketValue、weight |
| 12 | `quant_experiment` | 预登记：experimentId、experimentGroupId、versionNo、previousExperimentId、status=REGISTERED、schemaVersion、title、hypothesis、falsificationCondition、primaryMetric、successCriteriaJson、minSamples、sampleUnit、windowStart/End、dataset/universe/strategy/backtest、benchmarkJson、specJson、definitionHash、registeredBy/At、requestId/hash；UK (group,versionNo) |
| 13 | `quant_research_report` | reportId、reportType、refId、title、schemaVersion、payloadJson、markdown、reportHash、limitationsJson、generatedBy/At；UK (reportType, refId, reportHash)；不可变 |

- 迁移文件：`file/phase45_research_validation_backtest.sql`（**拟**，最终编号由 Lead 分配）；只 `CREATE TABLE IF NOT EXISTS`，无 ALTER、无 seed、无 DROP；登记 `scripts/db-init.sh` 与 `docs/conventions/目录约定.md`（Lead）。
- 回退：不自动 DROP；停用新 API/ops 即可停止新增，旧表/旧接口不受影响。若需清理，须用户确认 + 备份后人工处理。

---

## 十、API 概要（经 gateway 9000 → quant 9045；完整契约见详细设计 §8）

| 方法与路径 | 权限 | 用途 |
|---|---|---|
| `POST /quant/research/factor-panels` | QUANT_MANAGE + X-User-Name | 请求因子面板（body: datasetVersionId, universeSnapshotId, metricCodes?, dateFrom, dateTo；每个 metric 生成/复用面板；返回带 reused） |
| `GET /quant/research/factor-panels?metricCode=&datasetVersionId=&universeSnapshotId=&status=&limit=&offset=` / `GET .../{panelId}` / `GET .../{panelId}/values?tradeDate=&code=&status=&limit=&offset=` | QUANT_VIEW | 面板列表/详情/值（真实 SQL 分页） |
| `POST /quant/research/factor-validations` | QUANT_MANAGE + X-User-Name | 请求验证（body: panelId, dateFrom?, dateTo?, horizons?, quantileCount?, minObs?, minDates?, requestId?, reproduceOf?） |
| `GET /quant/research/factor-validations?...` / `GET .../{validationId}` / `GET .../{validationId}/daily?horizonDays=&from=&to=&limit=&offset=` | QUANT_VIEW | 验证列表/详情（含 horizonSummaries、sampleStatus、warnings）/逐日序列 |
| `POST /quant/research/factor-correlations` | QUANT_MANAGE + X-User-Name | 请求相关性（panelAId, panelBId, dateFrom?, dateTo?, minObs?, minDates?, requestId?, reproduceOf?） |
| `GET /quant/research/factor-correlations?...` / `GET .../{correlationId}` | QUANT_VIEW | 相关性列表/详情（含 daily） |
| `POST /quant/research/strategies` | QUANT_MANAGE + X-User-Name | 创建不可变策略版本（spec；同 definitionHash 复用） |
| `GET /quant/research/strategies?...` / `GET .../{strategyVersionId}` | QUANT_VIEW | 策略列表/详情 |
| `POST /quant/research/backtests` | QUANT_MANAGE + X-User-Name | 创建回测请求（REQUESTED）；请求参数全量入 inputChecksum |
| `GET /quant/research/backtests?...` / `GET .../{backtestId}` / `/equity` / `/trades` / `/positions` | QUANT_VIEW | 回测列表/详情（metrics）/日权益/成交明细/持仓（真实分页） |
| `POST /quant/research/experiments` | QUANT_MANAGE + X-User-Name | 预登记（直接 REGISTERED）；校验成功标准/minSamples/排除与停止规则 |
| `GET /quant/research/experiments?...` / `GET .../{experimentId}` / `GET .../{experimentId}/decisions` | QUANT_VIEW | 实验列表/详情/关联决策（只读） |
| `POST /quant/research/experiments/{experimentId}/new-version` | QUANT_MANAGE + X-User-Name | 以旧实验为基准创建新版本（同 group、version+1、previous 指向旧） |
| `POST /quant/research/reports` | QUANT_MANAGE + X-User-Name | 生成 Research Report 快照（reportType + refId） |
| `GET /quant/research/reports?...` / `GET .../{reportId}` | QUANT_VIEW | 报告列表/详情（payload + markdown + hash） |
| `GET /quant/research/overview` | QUANT_VIEW | 3-08 增量摘要（r2 块：最近面板/验证/回测/预登记、pending/failed 计数；不改旧字段） |

**通用约定：** 统一 `Result<T>`；业务失败 `resultCode=1,errorCode=1000`，`errorInfo` 以稳定 reasonCode 开头；写请求需 `QUANT_MANAGE` + 非空 `X-User-Name`（缺失 1000 `MISSING_OPERATOR`）；日期 `yyyy-MM-dd`、时间 ISO-8601 `+08:00`；空值为 `null`；列表真实 `total/limit/offset`（没有真实分页的端点不提供 offset）；读接口无副作用；3-07 API 与旧 `/quant/**` 响应不变。成功路径 `reused=true` 表示返回既有对象（未新建）。

---

## 十一、权限、审计与不变量

### 11.1 权限矩阵

| 动作 | 权限 | 操作人/审计 |
|---|---|---|
| `/quant/research/**`（3-08 新端点）全部 GET | `QUANT_VIEW` | 只读；不写 audit_log |
| 3-08 全部 POST | `QUANT_MANAGE` + 非空 `X-User-Name`（≤64） | 同事务 `audit_log`：operation `QUANT_FACTOR_PANEL_REQUEST` / `QUANT_FACTOR_VALIDATION_REQUEST` / `QUANT_FACTOR_CORRELATION_REQUEST` / `QUANT_STRATEGY_CREATE` / `QUANT_BACKTEST_REQUEST` / `QUANT_EXPERIMENT_REGISTER` / `QUANT_EXPERIMENT_NEW_VERSION` / `QUANT_REPORT_CREATE`；entity_id=对象 id；detail≤500 字只放关键 ID/计数/checksum 前缀 |
| 决策创建 `experimentId` 校验 | 沿用决策创建现有权限 | 只读 `quant_experiment`；不改决策写语义 |
| ops 执行 | 主机 Docker/运维权限（沿用 B3/3-07 ops） | `triggered_by` 写 ledger；不给 HTTP 开放 |
| 无新权限码；不新增 RBAC 行 | — | ADMIN 已具备 QUANT_VIEW/QUANT_MANAGE（phase36） |

### 11.2 不变量（实现/测试逐条覆盖）

1. **旧基线不动**：3-07 既有表/数据、`quant_metric_value` 1422、`quant_rule` 3、`quant_rule_run` 4、`quant_decision` 2、旧 E2E 7/79/3 全部不变；3-08 不改 3-07 表/API；不写 trade/entry/market。
2. **FactorPanel**：网格恰为 universe × 区间交易日；每格恰一行；`ok+missing+invalid=row_count`；值只在 OK 有值，MISSING/INVALID 为 NULL；异常只标不改值；同一 inputChecksum 的未失败对象复用；非 SUCCESS 值不可被消费；只读 ≤t 数据。
3. **验证/相关性**：forwardReturn 只用 t+1 开盘入场、t+h 收盘退出；`minObs` 不足不计算 IC（不补 0）；IC/Rank/分层聚合可由 daily 行重算；样本不足标 INSUFFICIENT；数值/计数与 independent 手算/脚本一致；窗口/日历/交易日不越界。
4. **Strategy**：不可变；definitionHash 由规范化 spec 决定；同 hash 复用；引用 metric version 精确（不存在/哈希不符 1000）；`previousStrategyVersionId` 不改旧对象。
5. **回测**：NEXT_OPEN 同口径；无 t 日成交；所有委托来自上一日 close 信号；执行价=open；费用/参与率/整手/现金/过期/REJECTED 规则与设计一致；T+1；**单一聚合**：逐仓 round2 → positionValue=Σ → equity=cash+positionValue（initialEquity 同序；`equity=cash+positionValue`、`positionValue=ΣmarketValue` 精确无容差）；`K=D 行数−1`；同一 `(signal_date,code,side)` 委托至多一行（`uk_bt_trade`）；同 inputChecksum 两次成功 resultHash 相等；旧 SUCCESS 不被覆盖；FAILED 重试不产生重复行。
6. **实验**：REGISTERED 后无修改接口；新版本新 id、同 group、version+1、previous 指向旧、definitionHash 不同；minSamples≥20（<30 warning）；未知排除/停止键/主指标 1000；3-06 决策校验只在新建时拒绝非法 experimentId（旧行不改）。
7. **报告**：只对终态对象生成；payload 含 refs/limitations/disclaimer；`conclusion.level=DESCRIPTIVE_ONLY`、`verdict=null`；无「有效/通过」结论；reportHash 幂等；不可修改。
8. **安全边界**：GET 不写；POST 要 QUANT_MANAGE + X-User-Name；写有 audit_log；只写 3-08 白名单表 + 账本 + audit_log；不写其它表；无新容器/主题/权限码；迁移可重复执行。
9. **账本**：每个对象独立 pipeline_definition_id + stage；attempt 唯一 `(run_id, attempt)`；旧 attempt 只读；RUNNING 孤儿收口 `ORPHANED_ATTEMPT`；同对象 SUCCESS 不重跑（ops 退 0）。
10. **诚实性**：无「验证通过/策略有效」；`sampleStatus` 仅描述性；3-08 不代替 3-09 评估；报告/文案统一。
11. **守卫/并发/告警传递**：INDUSTRY 共用窗口守卫在 FactorPanel、FactorValidation、Backtest 三处执行同一规则（as_of≤winFrom + 窗口内无更晚 PUBLISHED 快照）并导致同样 1000 错误码；所有自然键创建路径必须 `GET_LOCK` mk 锁，**锁 key 一律自然键（inputChecksum/definitionHash；Experiment new-version 用 group 锁），不随 requestId 变化**——不同 requestId 同自然键并发也只能有 1 个未失败对象/1 个注册（其余 reused），requestId 唯一键仅兜底；行业 `INDUSTRY_SNAPSHOT_NON_OFFICIAL` / `INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF` warnings 必须进入响应/报告，且在创建时冻结为对象快照，后续新快照不改旧对象/reportHash。

---

## 十二、FE-7 契约（概要；完整 TS/字段见详细设计 §9）

### 12.1 视图模型（最小集，字段以详细设计 §8 为准）

```ts
type R2FactorPanelRef = { panelId; metricCode; metricVersion; definitionHash; datasetVersionId; universeSnapshotId; dateFrom; dateTo; engineVersion; status; coverageRatio; okCount; missingCount; invalidCount; rowCount }
type R2FactorValidationRef = { validationId; panelId; metricCode; metricVersion; dateFrom; dateTo; horizons; sampleStatus; status; horizonSummaries; warnings; resultHash }
type R2FactorCorrelationRef = { correlationId; panelAId; panelBId; dateFrom; dateTo; method; nDates; meanCorr; sampleStatus; status }
type R2StrategyRef = { strategyVersionId; strategyName; versionNo; ruleType; topN; weighting; definitionHash; status }
type R2BacktestRef = { backtestId; strategyVersionId; datasetVersionId; universeSnapshotId; factorPanelIds; startDate; endDate; benchmark; initialPortfolioState; engineVersion; status; metrics; warnings; resultHash; reproduceOf }
type R2ExperimentRef = { experimentId; experimentGroupId; versionNo; title; hypothesis; windowStartDate; windowEndDate; primaryMetric; successCriteria; minSamples; status; registeredAt; definitionHash }
type R2ResearchReportRef = { reportId; reportType; refId; title; reportHash; generatedAt }
```

### 12.2 页面最小字段与行为

| 工作区 | 必须展示/行为 | 数据来源 |
|---|---|---|
| 因子研究 · 验证 | 选择 panel（metric@version+hash、dataset/universe、日期）；显示 `sampleStatus`（ADEQUATE/INSUFFICIENT）与 warnings 原样；IC/RankIC 按 horizon 表 + 逐日曲线（nDate/nObs/mean/ICIR/positiveRatio）；分层 Q1..Qq 柱；多 horizon 衰减；相关性（panel A/B、nDates、meanCorr）；不把不足样本叫通过；不重算统计 | `/factor-panels*`、`/factor-validations*`、`/factor-correlations*` |
| 因子/策略 · 回测 | 选择不可变 StrategyVersion + dataset/universe + 对应 panelIds + 窗口 + 初始状态 + 基准 + 费用/参与率 → POST backtests → 显示 REQUESTED（等待 ops）→ 读状态；结果：权益/基准曲线、回撤、换手、费用、key metrics、trades（5 状态、原因）、按日持仓；显示 limitations/warnings；支持按 inputChecksum 找复跑对照、reproduceOf | `/strategies`、`/backtests*` |
| 实验管理 · 预登记 | 分步向导（假设/证伪 → 数据/股票池 → 策略/基准 → 窗口 → 主指标/成功标准/minSamples → 排除/停止规则 → 确认）；提交前做只读校验/摘要；成功后只读显示 REGISTERED、definitionHash、registeredAt、linkedDecisionCount；「复制为新版本」→ new-version；不展示「验证通过」 | `/experiments*` |
| 报告 | 按 type/ref 生成 Research Report（可仅展示已存在的报告）；展示结论等级 DESCRIPTIVE_ONLY、样本量、限制、refs、markdown；跳转 FE-5 Decision 360 / FE-6 数据健康；不把报告当评估报告 | `/reports*` |

### 12.3 FE 硬约束

- 前端**不**重算 IC/RankIC/分层/回测统计/绩效；只展示后端字段；空态/加载/错误/无数据分页各自明示；真实分页（`total/limit/offset`）不得伪造。
- 非官方行业/数据限制、`limitations`、`warnings`、`sampleStatus`、`reproducedFrom` 必须原样展示；质量 WARN 不得写成「数据完全可信」；颜色不能把 INSUFFICIENT/非官方标成「通过」。
- 回测只读 E2E 不真写：只走 GET + 展示；预登记确认弹窗只打开后取消；不 POST backtests/experiments/reports、不运行回测、不确认决策；不直连下游/数据库。
- 3-08 实现后由 Lead 更新 API-DOCUMENT/OpenAPI，Kimi 跑 typegen（不手改生成物）；不新增第二条前端入口；旧 `/quant/research` 3-07 页面保留。

---

## 十三、验收标准（AC-01～AC-22；命令/断言见详细设计 §12）

| ID | 场景 | 期望 |
|---|---|---|
| AC-01 | 全市场因子面板：3-07 dataset+universe（ALL_A_SHARE，如 2026-12-25；>1000 代码）、1 个 metric、3 个交易日窗口 → POST factor-panels → ops factor-panel-build | 面板 SUCCESS，engine=spark-factor-v1；`rowCount = universeSize × tradeDayCount`（>1000 不被 3-07 上限拒）；`ok+missing+invalid=rowCount`；每格一行；coverage/缺失原因/异常可查；GET 值分页一致；无 5000 上限误报 |
| AC-02 | Spark/Java parity：79 代码 universe（3-07 文档示例）@2026-12-25，对 9 个 v1 metric 的 Java FactorBatch 与 Spark FactorPanel（1 日）比较 | 逐格 value（6 位）、valueStatus、reasonCode、anomalyFlags 完全一致（value 相等；NULL 位置相同）；coverage/count 一致；同时覆盖 3-07 AC-15 的短历史/无 bar/异常夹具（MISSING/INVALID，不写 0）；固定向量 `VEC-9-60` 的 9 指标逐项相等（详设 §3.4）；边界原因码与 3-07 一致（`NO_BAR_ON_T` / `INVALID_CLOSE_ON_T` / `INSUFFICIENT_HISTORY` 等；250 天窗口 / validBars 口径） |
| AC-03 | FactorPanel 校验/幂等/失败：重复 POST 同输入；改 engine/universe/date；未知 metric/version；dataset 非 PUBLISHED；universe 与 dataset as_of 不一；空 universe；超上限；失败重试 | 同输入返回同 panelId reused=true（不新增值/新批）；不同输入新 panel；非法 1000 对应 reasonCode；FAILED 无半可用值、重试同对象新 attempt（成功后有完整网格且不重复行）；旧 SUCCESS 不可改；并发同输入 POST → GET_LOCK 后仅 1 REQUESTED/其余 reused（锁超时 `CONCURRENT_CREATE_RETRY`）；INDUSTRY 窗口守卫负例 → 1000 `INDUSTRY_SNAPSHOT_*` 不写行 |
| AC-04 | IC/RankIC 手算：小面板（如 10 代码 × 2 日，含 ties）horizon=1 | 逐日 Pearson/Spearman（平均秩）与独立 Python/SQL 手算一致（容差≤1e-6，存储 8 位）；n 正确；ties 平均秩正确；零方差 → rankIC null 且 reason=NO_VARIANCE 不写 0 |
| AC-05 | forward return / 交易日历 / 过滤：含周末、节假日、停牌、非 NORMAL、缺 entry/exit、h=1/2/5 | entry=nextTradingDay(t)、exit=第 h 个交易日；`close(exit)/open(entry)−1`；仅 T+1 NORMAL 且 open>0、exit close>0 的代码入样本；缺数据天数与 reason 正确；`NO_FORWARD_WINDOW`；n<minObs 日不计算 IC；改 t+1 之后数据不影响 t 的因子/信号（无未来） |
| AC-06 | 分层收益：quantileCount=5、含并列、n 不能整除 5；n<max(minObs,q) | 按 (value,code) 排序，`floor(i×q/n)+1` 分组；组大小符合公式；Q1..Q5 等权均值与手算一致；top/bottom/longShort=Q5−Q1；不足样本无分层（null）；跨日聚合=日均值；不写伪造 0 |
| AC-07 | 衰减：同一验证请求多 horizon（如 1,2,5,10,20） | horizonSummaries 每个 horizon 的 nDates/nObs/meanIC/meanRankIC/ICIR/positiveRatio/分层均值/longShort 齐全；与逐日行重算一致；sampleStatus 与 minDates 匹配；warnings 含 INSUFFICIENT_SAMPLE（当不足） |
| AC-08 | 因子相关性：两个 panel（不同因子；A=B 自相关）；范围/数据集不一致；短样本 | 逐日 Spearman 平均正确；A=B → meanCorr=1（n≥minObs 日）；nDates/nObs/std/min/max/positiveRatio 手算一致；不一致 dataset/universe → 1000；不足样本 → sampleStatus INSUFFICIENT，不报「显著」 |
| AC-09 | StrategyVersion：SCORE/TRIGGER 创建；非法权重/阈值/operator/topN/weighting/rebalance/exit；同 spec 重复；新版本 | 合法返回 id/definitionHash/spec；同 spec 复用（reused）；新 spec 新 id；`previousStrategyVersionId` 新对象 versionNo+1；未知 metric/version 或 hash 不符 1000；无 PUT/PATCH/DELETE；旧对象不变 |
| AC-10 | 三处窗口守卫 + Backtest 请求校验：① FactorPanel（dateFrom）、FactorValidation（dateFrom）、Backtest（startDate）的 `industrySnapshot.as_of_date > winFrom` 或窗口内更晚 PUBLISHED 快照；② Backtest 非法窗口/跨 dataset、universe 非 PUBLISHED/as_of 不一致、panel 集不匹配/非 SUCCESS、initialPortfolioState 非法、基准非 INDEX、executionPolicy 非 NEXT_OPEN、participation 越界 | ① 三处均 1000 `INDUSTRY_SNAPSHOT_NOT_EFFECTIVE_AT_WINDOW_START` / `INDUSTRY_SNAPSHOT_CHANGES_IN_WINDOW` 且不落对象；成功路径三处响应含非官方/capturedAfterAsOf warnings；② 合法 → REQUESTED（requestedBy/At）；非法 → 1000 对应 reasonCode 且不落半对象；同输入复用/`reproduceOf` 正确；inputChecksum 含所有参数（更改初值/费用/participation/benchmark → 变） |
| AC-11 | 回测核心手算：2 只股票、start→end 几个交易日：T 收盘信号→T+1 开盘成交、价格=open、整手 qty=floor(weight×equity/close(start)/100)×100、费用公式、T+1、D0 初始状态估值 | 权益曲线/成交明细与逐日手算一致（金额 2 位、价格 4 位、avgCost 6 位、return 舍入按设计）；成交只发生在 e=t+1 open，绝不在 t 当日；cash/position/equity 对平（逐仓 round2→positionValue=Σ→equity=cash+positionValue，initialEquity 同序；`equity=cash+positionValue` 与 `positionValue=ΣmarketValue` 精确无 0.01 差）；equity 行数=K+1；`uk_bt_trade` 下 COUNT=COUNT(DISTINCT signal_date,code,side)；`resultHash` 可重算；指标与手算一致 |
| AC-12 | 参与率/整手/现金/T+1：volume×rate 限 cap（非整百）、部分成交、cap=0、无 bar/LIMIT_UP（非 NORMAL）、现金不足（先卖后买之后仍不足）、当日买入当日不可卖 | cap=floor(vol×rate/100)×100；部分成交 `expiredQty` 且状态 PARTIALLY_FILLED、余量当日作废不补吃；无 bar/非 NORMAL/无效 open → EXPIRED + reason；现金不足 → REJECTED 不部分成交、无负现金；买入 e 日不可卖、e+1 才可能卖；买单按 rank/code 顺序消耗现金；`BELOW_LOT` SKIPPED（0 qty）记录规则 |
| AC-13 | 调仓/权重/退出：EVERY_N_DAYS=3 锚定 start；EQUAL_WEIGHT 与 SCORE_PROPORTIONAL；stopLoss/takeProfit/maxHoldDays；退出日不得同日再买入；非调仓日只卖不买 | rebalance 日索引为 0,3,6…；SCORE 百分位/分数与既有规则一致、同分 code 升序；权重公式正确（TRIGGER 只 EQUAL_WEIGHT）；退出在 t close 判断、t+1 open 卖；退出代码当日不进目标；maxHold 从 entryDate 计、加仓不重置；非调仓日只生成 exit 卖单 |
| AC-14 | 基准与绩效：IDX-000300（或其它 8 指数）与 3-07 benchmark series 对拍；构造缺基准日；含初始持仓与分红不可得场景 | benchmark daily return/benchmarkValue 与 3-07 口径一致；缺数据 → FAILED `BENCHMARK_DATA_INCOMPLETE`（不补 0）；metrics_json 的 total/annualized return、volatility、maxDrawdown、benchmarkReturn、excess、turnover、fees、counts 与独立手算一致；limitations 含不复权/幸存者偏差/无 visible_at；`K=D 行数−1`：`annualizedReturn` 用 250/K、volatility 用 dailyReturn(1..K)、`finalEquity=E_K`、`averageEquity` 含 K+1 点 |
| AC-15 | 复跑/幂等：同 inputChecksum 两次 POST（新 requestId）；同 requestId 重放；不同 payload 同 requestId；`reproduceOf`；FAILED 重试；改 input（initial state/engine/fee） | 同输入默认复用同一对象（reused）；不同 requestId 的新建需 reproduceOf 才另建，resultHash 与前者相等；requestId 同 payload → 原对象，不同 payload → 1000 `REQUEST_ID_CONFLICT`；改 input → 新 inputChecksum/新对象；旧 SUCCESS 不被覆盖；FAILED 重试新 attempt 结果一致；**不同 requestId、同 inputChecksum 并发创建（validation/correlation/backtest）→ 锁按自然键串行，仅 1 个未失败对象/其余 reused（不双 INSERT；锁超时 1000 `CONCURRENT_CREATE_RETRY`）**；同 requestId 并发唯一键兜底 |
| AC-16 | 实验预登记：合法 POST；反复 GET；尝试 PUT/PATCH/DELETE；new-version；非法：minSamples<20、未知 primaryMetric、非法 operator、未知 exclusion/stopping 键、空 hypothesis；同 definition 新版本 | 合法 → REGISTERED、registeredAt、definitionHash、wg spec 可查；无修改/删除路由（1000/405）；new-version 新 id 同 group version+1 previous 指向旧、registeredAt 新；非法 1000 对应 reasonCode 且不落库；minSamples 20..29 警告但仍登记；同 definition 新版本 1000 `IDENTICAL_EXPERIMENT_DEFINITION`；**不同 requestId、同 definitionHash 并发 → mk:ex 自然键锁后仅 1 REGISTERED/其余 reused**；并发 new-version（同 old、不同 requestId）→ mk:exg group 锁后 versionNo 连续唯一（同 newHash 后到者 1000；`uk_exp_group_version` 冲突重试/`EXPERIMENT_VERSION_CONFLICT`） |
| AC-17 | experimentId 关联：新建 RULE/MANUAL 决策带合法 REGISTERED experimentId（decision_date≥登记日）成功；未知/非 REGISTERED/decision_date 早于登记日 → 1000；GET 实验 decisions；旧未知 experiment_id 行不改 | 合法决策写入原字段；非法拒绝且不留决策行；GET decisions 只读按 decision_date 分页且只列该实验；旧行（3-08 前）仍可读且显示为未知/未解析（不崩不自动改）；原 A2 测试用合法夹具更新 |
| AC-18 | Research Report：对 validation/correlation/backtest/experiment 各生成；对 REQUESTED/FAILED 生成；重复生成；GET 列表/详情 | 生成 SUCCESS/REGISTERED 才可；payload 含 refs/limitations/disclaimer/`conclusion.level=DESCRIPTIVE_ONLY` verdict=null；同一 ref 同内容 reportHash 幂等（不存在新 id）；markdown 存在且无「验证通过/策略有效」；不可改；FAILED → 1000 `REPORT_REF_NOT_READY`；warnings 负例：非官方/capturedAfterAsOf 行业快照窗口的报告 warnings 保留 `INDUSTRY_SNAPSHOT_NON_OFFICIAL` 与 `{code:INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF,capturedAt}`，warnings 不同则 reportHash 不同；**对象 warnings/limitations 在创建时冻结**（panel/validation/correlation/backtest/experiment 的冻结列）；报告生成后导入新行业快照 → 旧对象与同 ref 新生成报告 reportHash 不变（不重算 guard/不重查 universe） |
| AC-19 | 账本/ops/锁：ops 执行 REQUESTED 的 panel/validation/correlation/backtest；SUCCESS 再执行；并发锁冲突；RUNNING 孤儿；失败退出码 | 每次执行新 attempt（ledger attempt 递增、旧 attempt 只读）；`pipeline_definition_id=P3_R2_<TYPE>:<id>` 且与 3-07/3-10 键不冲突；成功 exit 0；失败 exit 1 且对象 FAILED/errorCode；参数/未知 id exit 2；锁冲突 exit 3 且不建 attempt；拿锁后旧 RUNNING → `ORPHANED_ATTEMPT`；SUCCESS 再执行 exit 0 不重算 |
| AC-20 | 权限/审计/写边界：无 QUANT_VIEW GET；无 QUANT_MANAGE POST；缺 X-User-Name；有效写审计；GET 前后全表 checksum 不变；白名单表行变化 | 无权限/缺操作人 → 1000（权限文案）；有效写写 audit_log（operation/entityId/operator，detail≤500）；GET 不写任何表；不写 trade/entry/market/3-07 表/B0–B3 表；只新增 3-08 白名单 + 账本 + audit_log |
| AC-21 | 迁移/基线/健康/门禁：phase45 连跑两次；旧表/旧接口基线 7/79/3/9/1422/4/2 不变；无 3-08 数据时 healthcheck；制造最近 FAILED/RUNNING 陈旧；doc-lint；ci-local；容器数 | 迁移幂等无错；旧行数/checksum 不变；新表 13 张；healthcheck 无数据只 WARN、新表缺只 WARN、FAILED/陈旧 RUNNING 能报 FAIL，旧检查/17 容器不破；doc-lint 0 error（INDEX 未登记 warning 由 Lead 收口）；ci-local 通过 |
| AC-22 | FE-7 契约/只读 E2E：按 API-DOCUMENT 生成类型；FE-7 页面能展示 validation/backtest/experiment/report 真实只读数据；空态/错误；不写 | typegen 由生成物；页面显示 sampleStatus/warnings/limitations 不误标「通过」；只读 E2E 无写请求、无 console/page error、无下游直连；预登记弹窗只打开取消；旧 3-07 页面/E2E 不回归；`R2DetailContractTest` 断言 panel/correlation/experiment/validation/backtest detail 的 `warnings`/`limitations` 字段存在（空则 []）且与详设 §9.1 TS 一致 |

---

## 十四、作业、调度、运维与健康（概要）

- **ops（扩展 `scripts/research-ops.sh` + `research_ops.py`）：** `factor-panel-build --panel <id>`、`factor-validate --validation <id>`、`factor-correlate --correlation <id>`、`backtest --backtest <id>`、`status [--type ...]`（只读）。退出码 0=成功/已 SUCCESS；1=失败（对象 FAILED + errorCode）；2=参数/未知 id；3=命名锁冲突（不建 attempt）。不自动重试、不常驻、不调度。
- **锁与孤儿：** MySQL `GET_LOCK(hakira:r2:<fp|vl|fc|bt>:<id>, 0)` 独立连接全程持有；拿锁后先收口同对象旧 RUNNING attempt（FAILED `ORPHANED_ATTEMPT`）再建新 attempt；释放前校验连接；对象 `RUNNING` 与 ledger 同步；不持跨对象长事务。
- **账本：** 每对象一条 `quant_pipeline_run`：`pipeline_definition_id=P3_R2_FP|VAL|CORR|BT:<objectId>`、stage=`FACTOR_PANEL_BUILD|FACTOR_VALIDATION|FACTOR_CORRELATION|BACKTEST`、`trade_date=dataset.as_of_date`、`run_id=QPR-<objectId>`、attempt 唯一 `(run_id, attempt)`；`data_cutoff=now`、`triggered_by`；`input_snapshot_ids` 记 dataset/universe/panel/reproduce 等；`output_snapshot_id=<objectId>`；`metrics_json` 记计数/耗时；成功/失败状态同步。
- **healthcheck（只读增量）：** 新表缺失 → WARN（未迁移环境不误红）；最近一次 3-08 作业 FAILED（可配置时间窗）→ FAIL；RUNNING 超过 30 分钟/有孤儿 → WARN/FAIL（按状态）；无 3-08 数据 → WARN；`/quant/research/overview` 的 r2 块可读；不改变旧检查、不写库、不重试；容器仍 17。
- **配置/部署：** 只加 `quant.research.factor-panel.max-universe-size`（默认 6000）等只读配置；复用 `spark-job` profile/`SPARK_JOB_SERVICE`/`MYSQL_*`/`HAKIRA_DB_NAME`；不改 compose 服务数；无新权限码/RBAC。
- **回退：** 停用 3-08 新 API/ops 即停止新增；不 DROP 新表；旧 3-07/旧 `/quant/**` 与既有 E2E 不受影响。

---

## 十五、实施顺序、依赖与三周拆分（W11–W13）

**前置/依赖：** 3-07（dataset/universe/industry snapshot/metric_version/factor_batch/benchmark）实现与 phase44 落 dev 是强依赖；3-07 设计 v1.2 是契约（本设计按它写，若实现变更需同步）。3-01 执行口径/费率/参与率为口径依据；3-06 的 `experiment_id` 已在 dev。FE-7 依赖本设计 API。

| 步 | 工作 | 依赖 | 产出/AC |
|---|---|---|---|
| 1 | 设计评审；迁移草案 13 表（临时 schema 验证两次） | 设计通过 | AC-21 基础 |
| 2 | Spark FactorPanel 作业（公式 parity/完整网格/checksum/账本/锁）+ ops factor-panel-build；请求/读 API | 3-07 表/数据（或夹具） | AC-01~03 |
| 3 | FactorValidation/Correlation 作业 + 请求/读 API | 2 | AC-04~08 |
| 4 | StrategyVersion + Backtest 引擎（执行/费用/参与率/退出/基准/绩效/resultHash）+ 请求/读 API + ops backtest | 2 | AC-09~15 |
| 5 | Experiment（登记/新版本/校验/ExperimentGuard）+ Report（生成/payload/markdown/hash）+ API | 4 | AC-16~18 |
| 6 | ops status/锁/孤儿/healthcheck 增量；权限/审计；FE-7 契约/类型（Kimi） | 2–5 | AC-19~22 |
| 7 | 全量 AC 回归、parity/复跑/性能 baseline 记录、未验清单、评审收口 | 全部 | 阶段验收 |

**三周排布建议：**

- **W11（03-08～03-12）**：评审冻结设计；迁移草案/临时 schema 验证；3-07 phase44 落 dev 协调；FactorPanel 引擎 + parity；Validation/Correlation 作业与 API；开始 Strategy 规格。
- **W12（03-15～03-19）**：StrategyVersion；Backtest 引擎全量（执行/费用/基准/metrics/resultHash）；Experiment/Guard；Report；请求/读 API；FE-7 页面按契约开工（Kimi）。
- **W13（03-22～03-26）**：ops/账本/锁/healthcheck；全 AC 跑 + 手工对拍；全市场窗口实测记录；回归（旧 3-07 页面/E2E、17 容器、doc-lint、ci-local）；缺陷修复；收口文档/INDEX/测试报告由 Lead/Kimi 做。

**若三周做不完的缩小顺序：** 先保 FactorPanel + FactorValidation（AC-01~08 核心）、Backtest 核心（AC-09~15）、Experiment+Report（AC-16~18）、权限/迁移（AC-20/21）；可后置：全市场多日大规模性能、FE-7 完整页面与 E2E（AC-22）、相关性扩展、更多 horizon 默认值。**不缩**：不可变/预登记、防未来、同口径、不造假结论、样本不足诚实标注。

---

## 十六、风险、未验与待确认

### 16.1 风险与缓解

| 风险 | 影响 | 缓解/边界 |
|---|---|---|
| 3-07 实现滞后/契约变更（phase44 未落 dev） | 3-08 无 dataset/universe/panel 输入，AC 难跑 | 以 3-07 设计 v1.2 为契约；先在临时 schema/fixture 验证；并行 push 3-07；变更走评审同步 |
| Spark 公式与 Java 3-07 引擎漂移 | 因子值/缺失/异常不一致，验证/回测失真 | 同 `quant_metric_version`/`definition_hash`；parity 测试（AC-02）；结果哈希；版本化 engineVersion |
| 全市场多日网格体量（5000×250×9 行级） | MySQL 写入/查询慢、任务超时 | 验收只跑全市场小窗口；按日分区/批量写；ops 单对象锁；时间/内存未验写明；不承诺全历史性能 |
| 幸存者偏差 / 静态 universe / 无 visible_at / 不复权 | 研究结论偏差、被过度解读 | limitations 必带（UNIVERSE_FROZEN_AT_ASOF、SURVIVORSHIP_BIAS_RISK、DAILY_BAR_NO_VISIBLE_AT、UNADJUSTED_PRICE、NO_DIVIDEND_ADJUSTMENT）；报告展示；不得称正式有效 |
| 回测未来函数（误用 T close、T0 之后数据、行业快照晚于窗口） | 结论无效 | 窗口守卫（INDUSTRY snapshot as_of≤start 且窗口内无新快照）；只在 e=nextTradingDay(t) open 执行；AC-05/10/11；代码审查 |
| 回测口径与 Java 执行不一致（费用/participation/状态） | 回测与模拟盘不可比 | 默认费率/参与率/100 股/先卖后买/现金拒绝/EXPIRED/PARTIALLY_EXPIRED 逐条对齐 PHASE3-01；AC-11/12；engineVersion |
| 预登记可被绕过（先看结果再登记；改已登记） | 研究纪律失效 | 无修改/删除接口；definitionHash；3-09 只计 decision_date≥DATE(registered_at)；新版本另建；审计 |
| 声称「验证通过」/样本不足被夸大 | 合规/诚信风险 | 3-08 无 verdict；sampleStatus/warnings/disclaimer 强制；报告模板禁止字词测试；评审检查 |
| 行业等权基准/复杂退出/多策略组合未支持 | 功能预期落差 | 列为非目标/后续；v1 只 INDEX 基准、SCORE/TRIGGER、固定调仓与简单退出；文档明示 |
| 并发/重复请求/锁/孤儿 | 重复结果/半写/僵尸 RUNNING | requestId 幂等；inputChecksum 复用；命名锁 + attempt/孤儿收口；值只在 SUCCESS 可见；失败清理；AC-15/19 |
| 迁移编号/文件名与并行任务冲突 | 迁移/目录混乱 | 文件名由 Lead 分配；本设计用 phase45 拟名；登记 db-init/目录约定（Lead）；只新表不改旧表 |

### 16.2 未验 / 必须后续取证

- 3-07 phase44 未落 dev：3-08 的 AC 依赖其数据集/universe 数据；本轮只设计，未跑实现/AC。
- 全市场全历史 FactorPanel 构建耗时/存储/MySQL 批量写性能——**未验**（实现后以 5000+ × 小窗口测，全历史需 W17–W20 评估）。
- Spark 端口公式与 Java 3-07 逐值 parity（9 个 metric 全量）——设计已定 AC-02，未测。
- 3-07 数据集「无 visible_at/源表可修订」对 3-08 复算的影响——只能 checksum 发现，不能时间旅行；未验/已知限制。
- 回测权益/绩效与独立手算的逐日一致性——设计已定 AC-11/14，未实现。
- FE-7 页面/typegen/E2E 实际实现——未验（Kimi 后续）。
- 真实前瞻样本与 3-09 评估结论——不属于 3-08；样本门槛最终口径归 3-09。
- `quant_experiment` 与 A2 旧测试的兼容（A2 测试中 dummy experimentId）——实现时需更新夹具并验证旧接口不回归。

### 16.3 待确认（默认按本设计，不阻塞评审）

1. **FactorPanel 方案**：新增多日 panel 表（不改 3-07 FactorBatch，并存，parity）是否接受？默认：接受。
2. **v1 回测范围**：universe 只允许 `ALL_A_SHARE` 或「快照在窗口起点生效且窗口内不切换」的 `INDUSTRY`；基准只 `INDEX_CLOSE_V1`；不接受行业等权基准/复合 strategy。默认：接受；后续扩展。
3. **费用/参与率默认**：`RESEARCH_FEE_V1` 取交易默认费率，lot 固定 100，participation 0.10。默认：接受。
4. **minSamples 硬下限 20、<30 警告**；`primaryMetric` 五个枚举；成功标准只支持单指标 operator+threshold。默认：接受，3-09 可扩展。
5. **预登记即 REGISTERED、不存 DRAFT**；FE 草稿只在内存；新版本必须 definitionHash 不同。默认：接受。
6. **实验-决策关联唯一来源 = quant_decision.experiment_id**，不建关联表；新建决策校验。默认：接受。
7. **POST 创建 REQUESTED，Spark 由 ops 执行**（无 API 同步计算）；FE 显示等待执行（3-10 接调度）。默认：接受。
8. **报告只 API JSON+markdown**，不做 PDF/Excel 导出；报告无 verdict/EXPLORATORY。默认：接受。
9. 迁移文件名 `phase45_research_validation_backtest.sql` 与新增 13 表——**待 Lead 分配/确认**。
10. 逐日 `FactorValidation` `horizon` 默认 `[1,2,3,5,10,20]`、`minDates/minObs` 默认 20，是描述性标记而非 3-09 门槛。默认：接受。

---

## 十七、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版：PHASE3-08 R2/B3-scale 总体设计（因子面板/因子验证/策略回测/实验预登记/Research Report；13 张新表草案；API/权限/AC-01~22/三周拆分/未验与待确认） |
| v1.1 | 2026-12-27 | 按 Lead 独立 review 修订：parity 唯一算法/reasonCode/VEC-9-60；逐仓 round2 聚合顺序；K（区间数）索引；INDUSTRY 共用窗口守卫三处落地；GET_LOCK 必选与 Experiment 并发；trade UK 规则；warnings 传递；floor 说明；AC/测试同步（详见详细设计 v1.1） |
| v1.2 | 2026-12-27 | 按 Lead focused review 修订：mk 锁 key 一律自然键（不随 requestId）→ 不同 requestId 同自然键并发仅 1 个对象；Experiment new-version group 锁+versionNo 唯一/冲突重试；warnings/limitations 创建时冻结快照（不重算 guard，后续新快照不改旧对象/reportHash）；测试/AC-15/16/18 同步 |
| v1.3 | 2026-12-27 | 按 Lead focused review 修订：detail 响应与 TS（R2FactorPanel/R2FactorCorrelation/R2Experiment）补齐冻结 warnings/limitations 字段；§8.2 端点说明、§8.3 detail 要点同步；新增 R2DetailContractTest + AC-22 契约断言；明确 Experiment 无 backtestRunId 时按 §3.0 同公式含 INDUSTRY_SNAPSHOT_CAPTURED_AFTER_ASOF（+ ExperimentSnapshotWarningTest） |
