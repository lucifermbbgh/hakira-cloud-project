# FE-7 研究与实验工作台 — 详细设计

> **文档 ID：** DOC-FE-7-RESEARCH-EXPERIMENT-WORKBENCH-DETAILED-DESIGN
> **版本：** v1.3 · 2026-12-29
> **状态：** 活跃
> **维护人：** Kimi
> **阶段：** FE-7 · 研究与实验工作台
> **阶段状态：** 🚧 进行中（标的与行业、指标库、规则库只读切片通过；完整研究/实验流程待实现）
> **关联：** [总体设计](../design/FE-7-RESEARCH-EXPERIMENT-WORKBENCH-DESIGN.md) · [第三期总体设计](../../design/phase3/QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md) · [FE-5 详细设计](FE-5-QUANT-EXECUTION-LOOP-DETAILED-DESIGN.md)

---

## 一、当前交付边界

本轮已按用户批准实现指标—规则—行业只读切片，不执行研究写任务，不伪造批次质量或独立指标排名。完整研究向导、回测、预登记和评估报告仍按后续契约实现。

| 已落地文件/目录 | 当前职责 |
|---|---|
| `views/quant/QuantMetricsView.vue` | 指标定义、单日值、真实时间序列/累计和、规则横截面证据及质量缺口 |
| `views/quant/QuantMetricDetailView.vue` | 独立指标详情路由：定义、参数、观测、序列、横截面和计算质量 |
| `views/quant/QuantRuleDetailView.vue` | 独立规则详情路由：条件、动作、退出、版本及命中/任务跳转 |
| `components/quant/QuantMetricParameterEditor.vue` | window/输入字段/方向/归一化/频率/版本的可编辑未保存草稿；观测区间独立 |
| `components/quant/QuantMetricEvidenceDialog.vue` | 中文定义、实际观测、阈值、权重与 pass/fail 计算依据 |
| `views/quant/QuantRuleHitsView.vue` | 多规则/行业/日期/命中/条件判定筛选与逐条证据 |
| `components/quant/QuantRunDashboard.vue` | 手工任务/批次/状态/输出摘要；耗时、失败和质量缺口 |
| `components/quant/DecisionCandidateEvaluation.vue` | 每候选多条规则/约束评价；当前仅真实 SCORE 与预算约束，未来读取 ruleEvaluations |
| `views/quant/QuantRulesView.vue` | SCORE/TRIGGER/EXIT 分类、规则定义/版本、运行历史和逐项命中证据 |
| `components/quant/QuantCatalog.vue` | 独立标的与行业页、真实成员与单股指标值 |
| `utils/quantResearch.ts` | 多根递归行业树、未归属节点与数值格式 |

后续实现的建议影响面：

| 建议文件/目录 | 后续职责 |
|---|---|
| `views/quant/` | 研究首页、数据集、因子、回测、实验、评估工作区 |
| `components/research/` | 研究向导、快照摘要、因子分析、实验进度与证据链组件 |
| `components/quant/QuantCatalog.vue` | 多根递归树、成员选择和既有医药基线兼容 |
| `api/quant.ts` 及按领域拆分的研究适配模块 | 真实响应模型与请求，统一 request，不虚构 API |
| `tests/unit/`、`tests/e2e/` | 适配/状态/树、只读研究旅程与回归 |

后端实现后先更新 API-DOCUMENT/OpenAPI，再运行 typegen；不手改 `src/api/types/`。

## 二、核心视图模型

以下均为前端展示所需的最小概念，不要求后端按同名 JSON 返回，字段以实际契约为准。

```text
DatasetVersionRef  { id, asOf, scope, source, checksum, status }
UniverseSnapshotRef { id, datasetVersionId, filters, count, frozenAt }
FactorBatchRef      { id, datasetVersionId, universeSnapshotId, engineVersion, inputChecksum, coverage, status }
StrategyVersionRef  { id, version, factorBatchIds, rules, executionPolicy, status }
BacktestRunRef      { id, strategyVersionId, initialPortfolioState, engineVersion, window, status }
ExperimentRef       { id, hypothesis, sampleUnit, minSamples, primaryMetric, status, registeredAt }
EvaluationSample    { registered, executed, reviewed, noTrade, rejected, skipped, expired, open, excluded }
```

- ID 引用必须可解析，不能只靠名称或 strategy 字符串拼接关系。
- 初始组合状态、代码/引擎版本和执行顺序是回测复现的必要上下文，不能只保存净值。
- 所有历史对象只读；修订创建新版本/新 run，旧结果不被覆盖。

## 三、研究向导状态与导航

研究向导使用明确的草稿状态，不在未冻结前伪造实验 ID：

1. `HYPOTHESIS`：问题、假设、证伪条件完整。
2. `DATA_READY`：数据集和股票池已选择，质量无阻断。
3. `STRATEGY_READY`：因子批次、策略版本、执行约束确定。
4. `BACKTEST_REVIEWED`：回测结果与基准对照已查看。
5. `READY_TO_REGISTER`：样本单位、窗口、主指标、门槛和剔除/停止规则完整。
6. `REGISTERED`：后端返回真实 experimentId 和 registeredAt，转为只读。

- 每一步只启用当前真实可执行动作，返回上一步不会隐式创建新对象。
- 已登记实验不允许编辑；复制为新版本时明确来源 experimentId。
- 页面刷新后的恢复只依赖真实草稿/实验 ID，不把关键参数只保存在内存。
- 关闭向导不运行回测、不登记实验、不创建决策。

## 四、数据快照与质量

### 4.1 快照选择

- 数据集、行业快照和因子批次采用级联选择，旧响应不得覆盖新选择。
- 快照摘要显示数据范围、来源、版本、校验和、覆盖、冻结时间和修订关系。
- 无合法快照时禁用后续研究动作并提供重试，不自动改用最新数据替代历史时点。

### 4.2 质量展示

- 覆盖、缺失、异常、重复、不可交易、数据年龄分开显示。
- 质量规则区分阻断和警告；警告不能写成“数据完全可信”。
- 非官方人工种子、公开 POC 和正式授权数据使用不同来源标签。
- 数据异常可跳转 FE-6 对应证据卡片，不在 FE-7 另建实时处理页面。

## 五、多根递归行业树

`buildIndustryTree` 按 `parentCode` 建立节点映射后递归组树，`QuantCatalog.vue` 只负责展示与选择：

1. 保留原始 `industryCode` 唯一键，避免不同标准下仅按名称合并。
2. 每个节点挂接其真实 parentCode 对应子节点，不限制只取一层。
3. 无 parentCode 的节点全部成为根，不使用 `find` 只取第一个。
4. 父节点缺失的项进入明确的“未归属”区域或按契约报错，不能静默丢弃。
5. 选择节点后继续按真实 industryCode 加载成员；空树、空成员、加载失败均有独立状态。
6. 数据量大时再按真实成员接口做懒加载，不伪造 total 或成员数量。

现有医药 7 节点/79 成员/3 规则、9 指标及运行结果回归必须保留；扩展后更新 E2E 的真实数量断言，不能用删除新增根的方式通过测试。

## 六、因子、回测与图表适配

- 前端只负责展示后端提供的 IC/RankIC、分层、衰减、相关性和回测指标，不重新实现统计公式。
- 图表显示样本窗口、样本数、基准、费用、数据版本和引擎版本，避免脱离上下文比较。
- 净值、回撤和收益比率使用统一精度；金额使用 Decimal/MoneyText，空值不转 0。
- 训练/验证/样本外用明确区间分隔；参数搜索历史不能替代预登记实验。
- 成交明细区分 FILLED/PARTIALLY_FILLED/REJECTED/SKIPPED/EXPIRED，SKIP 原因与阶段失败不混淆。
- 相同输入复跑展示 run 对照；若结果不同，展示输入/引擎/初始状态差异，不选择较优结果覆盖。

## 七、实验与样本进度

实验详情分为“冻结定义、样本进度、偏离、结果、证据链”。

- 样本分母是预登记且已到评价时点的决策周期；`reviewed_count` 不单独作为分母。
- 各状态计数之和必须能与样本口径对平，未知数量单独标识，不能用前端凑数。
- 未交易、拒绝、跳过、过期和未闭环保留原因；人工临盘修改记为方案偏离，原样本不删除。
- 人工/规则对照展示配对关系和相同条件，不将不同预算、费用、股票池或信息截止的结果直接比较。
- 样本不足时主视觉为 `EXPLORATORY` 和当前进度，不显示“通过/有效”。
- 正式前瞻样本要求确认/建单在执行日开盘前完成，盘后补记和 BACKFILL 单独标识。

## 八、评估报告与跨 FE 导航

报告结构：

1. 结论等级与限制：支持、反对、证据不足、偏离。
2. 实验冻结摘要和实际执行偏差。
3. 样本分母与各处置状态数量。
4. 费后收益、基准、超额、MAE/MFE、回撤、换手、费用、胜率、Profit Factor、配对差异和不确定性。
5. 分窗口/分来源结果，禁止只显示最佳分组。
6. 数据→因子→策略→回测→实验→决策→成交→复盘→凭证的追溯入口。

FE-5 负责 Decision 360、委托/成交和复盘细节；FE-6 负责数据异常、实时风险与运行证据；FE-7 不复制这些页面，只通过明确 ID 跳转。

报告导出不在本轮预设格式，待用户确认实际需要和后端契约后另行设计。

## 九、后续测试设计

### 9.1 单测

- 快照级联、乱序响应、质量阻断、非官方来源和空快照。
- 多根/多层/孤儿/空树，现有医药基线。
- 向导步骤、登记后只读、复制新版本和未提交不写请求。
- 样本计数对平、EXPLORATORY、未闭环/偏离、人工规则配对。
- 指标空值、金额/比率格式、复跑差异和证据链接。

### 9.2 真实网关只读 E2E

- 从今日“验证一个想法”进入研究向导，完成不提交的只读路径。
- 数据/因子/回测/实验/报告与真实响应一致，无伪造分页或结论。
- 多根树和现有医药数据回归。
- 预登记确认弹窗只打开后取消；不真实运行回测、登记实验、确认决策或下单。
- 无下游直连、无业务写请求、无 console/page error，并复核截图。

### 9.3 独立授权研究与写验收

使用固定数据/参数/初始状态验证复算一致、手算指标、样本门槛、实验冻结和全链追溯；真实回测任务、实验登记及决策写操作需用户单独授权，不能用前端 Mock 作为有效性证明。

最终执行 typegen、typecheck、unit、build、E2E、doc-lint 和 Docker healthcheck，结果写入后置测试报告。

## 十、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-26 | FE-7 详设：研究向导、快照/多根树、因子回测、样本进度、评估报告与测试边界 |
| v1.1 | 2026-12-29 | 落地独立指标/规则/行业页面、多根树和只读测试；真实接口缺口及健康门禁见测试报告 |
| v1.2 | 2026-12-29 | 补参数编辑、指标证据弹窗、命中审查、任务看板和候选多评价组件；无数据时保持禁用或空态 |
| v1.3 | 2026-12-29 | 新增指标/规则独立详情视图和动态路由，目录只做筛选与选择，补完整页面返回链路 |
