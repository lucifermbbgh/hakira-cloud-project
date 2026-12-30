# FE-5 决策执行、反馈与人类评价 — 测试报告

> **文档 ID：** DOC-FE-5-QUANT-EXECUTION-LOOP-TEST-REPORT
> **版本：** v1.8 · 2026-12-30
> **状态：** 活跃
> **维护人：** Kimi
> **阶段：** FE-5 · 决策与执行闭环
> **阶段状态：** 🚧 进行中（A1、Decision 360、独立 SELL、反馈评价与事前/事中/事后人类视图只读验收通过；完整决策闭环写验收待授权）
> **关联：** [总体设计](../design/FE-5-QUANT-EXECUTION-LOOP-DESIGN.md) · [详细设计](../detailed-design/FE-5-QUANT-EXECUTION-LOOP-DETAILED-DESIGN.md) · [PHASE3-01 后端报告](../../test/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-TEST-REPORT.md) · [PHASE3-02 B0 报告](../../test/phase3/PHASE3-02-DATA-STREAM-BATCH-PLATFORM-TEST-REPORT.md)

---

## 一、验收范围与结论

本报告覆盖两部分，**不代表 FE-5 全部完成**：

1. PHASE3-01 NEXT_OPEN 前端适配。
2. `9e6ef9be` Decision 360 只读证据草稿及 Kimi 接管后的契约/空值/legacy 补全。

接受 `9e6ef9be` 作为 FE-5 草稿而非回退：实现调用真实 `/quant/decisions/{id}/360`，能呈现未确认、未关联委托、缺失快照、执行阻塞、历史 legacy 和下一步，不包含静态伪造决策证据。

当前仅认可只读展示，不把其当作完整 decision→order→fill→review 写闭环验收。

## 二、A1 NEXT_OPEN 验收

- 常规新建默认 `NEXT_OPEN + MARKET + DAY`，展示 signalDate、组合和真实下一交易日。
- 组合按账户/ACTIVE 过滤，零组合禁止提交，多组合人工选择，禁止回退到无关组合。
- `/market/calendar` 计算下一交易日；非交易日、日历缺失和无下一交易日明确失败，不按自然日加一。
- 列表/详情区分 NEXT_OPEN 与 legacy；创建后展示后端返回的执行日。
- execute 适配 filled/rejected/skipped/expired 与剩余过期明细；成交时间按响应展示。
- 决策预览日期使用真实日历，日历失败禁用生成。
- 未调用 `POST /trade/fills`，未执行真实业务写操作。

## 三、Decision 360 接管复核

### 3.1 真实样例

| 样例 | 验收结果 |
|---|---|
| 新增 DRAFT | 显示 `NOT_CONFIRMED`、决策尚未确认、先确认决策、未关联及非正式研究状态 |
| `QD-20261223224905901357`（CONFIRMED） | 显示 `NO_LINKED_ORDERS`、尚未关联委托、下一步新建决策或带 reason 取消，不误导为可复盘 |
| `QD-20261223225038781576`（CLOSED） | 显示 legacy、历史只读、快照未冻结及 strategy 命中仅作历史线索，不当作显式执行证据 |

### 3.2 接管修正

- 主阻塞按后端 `primaryBlocker` 匹配，不再固定取 blockers 第一项。
- blockers/warnings/missing/timeline/vouchers/voucherGaps 使用空集合默认值，避免空值导致页面异常。
- `legacyCompat` 补齐 `isLegacy/snapshotMissing/strategyMatchedOrderCount/strategyMatchedOrderIds` 类型，明确历史命中只作线索。
- 真实 E2E 覆盖上述三类决策、执行关联、凭证缺口和状态标签，拦截业务写请求和下游端口直连。
- 原量化决策测试改为读取真实列表/stats，并显式选择 CLOSED，不再写死只有两个决策或默认详情。

### 3.3 RULE 决策说明书与计算证据

真实 `QD-20261228230511446896` 已展开 `snapshot.rule`、79 条 `factorTrace`、79 条 `candidates`、10 条 `calculation` 与冻结 `constraints`：

- 逐股展示 rawValue、percentile、direction、weight、contributionPoints、contributionShare，明确只解释 SCORE 评分而非盈亏。
- 入选与可下单分开；未触发/未入选原因可读，3 只入选但 `plannedQty=0` 标的保留后端 reason，并用真实 calculation 验证目标金额不足一手。
- 展示预算、预计金额、余额、参考价、整手、公式、舍入、NEXT_OPEN/DAY 和退出参数；未确认、无委托、BACKFILL 与非正式样本状态醒目可见。
- 保留 provenance、unknowns、sourceRefs、reviewAudits 的真实状态；没有人工 memo 或审核记录时不生成评价。

### 3.4 候选规则与约束评价读取层

- 每个候选可通过大抽屉打开独立评价明细，保留当前决策报告上下文，显示中文规则名、规则版本、实际指标值、阈值、比较结果、贡献或否决原因。
- 当前真实数据只有一条 SCORE 规则与预算/可下单性约束；两组意见分开呈现，不冒充多规则综合。惠泰医疗显示评分 82.34/100、排名第 4，同时以“一手 100 股金额 29,131.00 元 > 目标金额 9,500.00 元”解释预算否决。
- 指标名、实际值、权重和阈值可打开同一证据弹窗；TRIGGER 使用真实 `detail.passed` 与逐项 pass，SCORE 明确非布尔评分。
- 已支持可选 `ruleEvaluations` 数组和 `evaluationType=RULE/CONSTRAINT/DATA_QUALITY`，按 `PASS/VETO/INSUFFICIENT` 展示多条意见；当前响应未提供，未见伪造多规则数据。精确待补字段见 FE-7 测试报告 §6.4。

### 3.5 独立 SELL/EXIT 决策档案

- `DecisionArchiveView.vue` 提供同层「买入决策档案 / 卖出决策档案」页签；`ExitDecisionReview.vue` 独立实现 SELL 列表、详情、逐项退出判断和 execution，不把 BUY 组件换类型复用。
- 真实 `EXD-20261229151114038DCF8` 展示 7 items：000538 开盘净收益 0.71% 费后止盈，其他 6 只仅 09:30 未触发、等待盘中/收盘复核；HOLD 明确不是最终持有结论，`nextCheck=INTRADAY_STOP_TAKE_OR_TIME_EXIT`。
- execution 独立显示 `ORD-20261229143533828913` 与 `FILL-ORD-20261229143533828913-1`，说明仍挂父 BUY decisionId 用于原闭环对账；可返回父 BUY 原始 360 档案，不改父决策。
- 提供父 BUY 创建 DRAFT、CONFIRMED 确认按钮，均需人工二次确认；E2E 只读取和取消创建弹窗，未调用 POST。
- 候选区默认展示全部入选 TopN，补目标金额/一手金额/计划数量/预估金额；SCORE triggered 改为入选 TopN 而非触发买入，orderable 与真实执行分列。

### 3.6 复盘口径、运行创建与档案信息架构（2026-12-29 17:55 反馈）

- 原 stats 区已明确为“复盘样本统计”：决策总数与已复盘分列，胜率/净盈亏/费用/收益率/回撤仅统计已有 review；可空比率不再把 null 显示为 0。后端样本增加时，E2E 动态读取 stats 金额，不写死 74.30。
- `AccountRealizedPnlCard.vue` 独立使用 `/trade/pnl/daily`，以 Decimal 汇总 netPnl/fees/realizedGross，默认截至今天并支持区间。真实 SIM-QTEST-01：截至 12-29 净盈亏 187.32、费用 1651.91；12-01～17 净盈亏 284.11、费用 1457.12。查询区间和实际首末记录日同时展示，不与复盘样本相加。
- 创建 BUY 入口移到运行看板已选批次，展示中文规则/run/日期/行业/状态/命中数。DONE、hitCount>0、QUANT_MANAGE 任一不满足均禁用；历史 run 必须 backfillReason，提交负载标 backfill=true，二次确认仅创建 DRAFT。E2E 只打开并取消弹窗，未执行创建。
- BUY/SELL 均为列表优先、点击打开 88% 详情抽屉；同层页签保留各自最近档案，嵌套候选抽屉使用 append-to-body。SELL 决策确认状态与委托成交状态明确分开，详情顶部直接显示 linked/委托数/成交数，DRAFT 不推断撤单。
- BUY/SELL 分别接入 `/quant/decisions/page`、`/quant/exit-decisions/page`，统一读取 items/total/totalPages/page/size，默认 20 条并支持 10/20/50/100。真实 `decision-archive-pages.spec.ts` 已分别翻到第 2 页核对响应、行数、首条 ID 和总页数，不自动堆出详情。
- 创建弹窗不再出现 Run ID/账户编号文本框或退出策略 JSON。run 上下文只读，账户下拉，费后止盈/止损为百分比数字，触发方式与时间退出为中文模板；单测验证 Decimal 映射为既有四字段，真实弹窗截图 `run-decision-create.png`。
- 持仓表格只渲染 quantity>0，真实 SIM-QTEST-01 为 20 行且与 positionCount 一致；持仓页与驾驶舱标明“最新可用日线收盘”和 DAILY 数据集 asOf。截图 `account-cash-overview.png`、`account-realized-pnl-dashboard.png`。
- 专项真实 E2E 已通过：账户截至今日与区间盈亏、BUY 抽屉切换与运行创建、SELL 列表/父子往返/执行证据、运行任务回归。截图：`account-realized-pnl-dashboard.png`、`decision-pnl-separated.png`、`quant-decisions.png`、`exit-decision-list.png`、`exit-decision-archive.png`。

### 3.7 NOT_CLOSED 复盘前置约束

- `QuantDecisionDetail` 新增 reviewPrecheck 运行时适配，按钮不再只检查 CONFIRMED；canReview=false 或 precheck 缺失时禁用，并显示真实 blocker。
- 真实用例动态查找 NOT_CLOSED 决策，核对“尚有持仓未卖出/数量不闭合”，Decision 360 显示阻塞及下一步，复盘页签显示同一原因且“生成复盘”按钮禁用；未发写请求，截图 `decision-not-closed.png`。
- 另一真实决策已为 CLOSED/REVIEWED、blockers=[]，页面显示已复盘及尚未追加复盘审核提示，不伪造旧 NOT_CLOSED 异常。stats 继续只含已复盘样本。

### 3.8 PHASE3-12 交易反馈与评价工作区

- 新增 `/quant/research/feedback` 和左侧「交易反馈与评价」入口。局部页签分离反馈指标、组合评价 v2、Brinson、TCA 和 Shadow，全部 GET 只读，无 rebuild/决策/订单/凭证写按钮。
- 顶部真实验证证据为 INSUFFICIENT、h20 NO_FORWARD_WINDOW、覆盖率 0.48%、h5 9日/215观测；明确 SUCCESS 不是有效因子或晋级。股票/行业反馈展示真实样本与 MANUAL 导致的 stopLossCount=0，NO_FEEDBACK_DATA 使用空态而非 0%。
- 组合评价 v2 展示 21 日短样本、TWR/Sharpe/Sortino/Calmar/IR、权益曲线、资本流与 RISK_FREE_RATE_ZERO_ASSUMED；Brinson 展示内部非官方/静态/毛收益基准及 CASH sector；TCA 区分 NEXT_OPEN 0bps 与 INTRADAY_BF null。
- Shadow 明示 SHADOW ONLY · NOT PRODUCTION，候选时反馈与 retrospectiveOnly 后续结果分开，比较不当组合收益。blockReasons 按真实对象读取中文 message，避免 `[object Object]`。
- 新增 4 个单测文件 12 用例覆盖 API、空态、内部基准、TCA、Shadow 和验证证据；真实 `trading-feedback.spec.ts` 已覆盖正常反馈、合法空数据、反向日期禁用、来源追溯、组合评价、Brinson、TCA、Shadow 与候选证据，写请求/下游直连/浏览器错误均为 0。反向区间不会发送到后端，组合评价/Brinson/TCA 仅在对应页签激活时加载。
- 截图：`feedback-summary.png`、`feedback-source-reviews.png`、`feedback-evaluation-v2.png`、`feedback-brinson.png`、`feedback-tca.png`、`feedback-gate-shadow.png`、`feedback-gate-evidence.png`。

### 3.9 PHASE3-13～16 人类评价视图

- 事前：`/quant/research/decisions?type=BUY` 默认列表使用中文规则/账户/状态，打开档案先读 `DecisionBriefPanel`。真实 `QD-20261229220213906131` 聚焦羚锐制药，结论、三条理由、风险、行动、可信度与反馈仅观察和 Human API 对平；默认可见文本没有决策/规则编号或 OBSERVED_ONLY。技术证据页签按需读取 360，feedbackUse 与简报一致。
- 事中：`/quant/research/in-flight` 使用真实分页。2026-12-29 共 3 组/23 项，首组逐股持有、可卖、原因、结果与复盘对平；2026-12-18 共 14 组，翻到第 2 页核对真实响应，未全量堆叠。开盘快照、历史回放与尚未复盘的语义清楚，默认无 UNFILLED/SIMULATED 等原始码。
- 事后：`/quant/research/post-trade` 首屏只有表现、归因、执行、经验四张问题卡。2026-12-01～12-29 真实短样本、内部基准、现金拖累、执行质量与经验不足均用中文展示；每类完整指标/表格/warnings/来源在独立抽屉。历史盘中回补滑点保持“无法判断”，经验明确“不用于下一笔买入”，标题不再有“组合评价 v2”。
- 旧 `/quant/research/feedback` 已重定向到阶段评价；`/quant/research/feedback/technical` 保留原 PHASE3-12 五类技术证据，原有技术 E2E 继续通过。
- 新增 `humanApi.spec.ts` 4 用例与 `humanComponents.spec.ts` 3 用例，覆盖运行时适配、字典未知码、真实分页、T+1 可卖、无独立基准、默认隐藏技术详情与展开追溯。新增 `human-evaluation.spec.ts` 真实验收上述三页和 feedbackUse，非登录写请求/下游直连/浏览器错误均为 0。
- 截图：`human-pre-trade-brief.png`、`human-inflight-list.png`、`human-inflight-detail.png`、`human-posttrade-four-questions.png`、`human-posttrade-performance.png`、`human-posttrade-execution.png`、`human-posttrade-experience.png`，均在 `frontend/test-results/` 并已人工复核。
- 契约缺口：网关 `/docs/quant/v3/api-docs` 返回 404，`typegen:quant` 本轮无法执行；未直连 9045，使用运行时适配。单组逐股 items 尚无独立分页，当前不伪造；如单组增长需后端补 page/size。复盘后续观点的字典项尚未覆盖全部取值，默认人类区不展示未翻译原值。
- 后端文案待修：上述真实简报主结论为 6 只形成买入计划，但 `evidence` 的规则运行摘要写“0 只入选”，两者不一致。前端未篡改证据原文，默认结论与候选计划使用真实结构化 `plannedQty` 等字段；已列入后端回执，不把该摘要作为买入结论。

## 四、自动化结果

- `npm run typecheck`：通过。
- `npm run test:unit`：35 个文件，**105/105 通过**；含 Decision 360、真实 RULE 因子贡献、买卖分页、账户现金/实现盈亏、正持仓、运行创建、复盘前置、PHASE3-12 反馈评价与 PHASE3-13～16 人类视图测试。
- `npm run build`：通过，2484 个模块，仅有主包和 BaseChart 分包体积提示；Docker 内同一构建也通过，5173 容器 healthy。
- `npm run test:e2e`：**22/22 通过**，包含 PHASE3-13～16 人类评价专项及既有反馈评价、买卖真实分页、中文退出模板、NOT_CLOSED 禁用、账户实现盈亏、正持仓 asOf、NEXT_OPEN、SELL 列表/抽屉、Decision 360、动态饼图、完整 RULE 快照、候选评价、指标参数/弹窗、独立命中审查、运行任务、B0 和原有业务回归。
- `python3 scripts/docker-healthcheck.py`：**全部通过**。`GET /chain/verify` 为 valid=true（34 区块、1061 记录、776 匹配凭证）；近 10 分钟应用/采集/Flink 错误日志为 0，B0/B1/B2 LIVE 均 RUNNING，checkpoint=1111；两个行情/公告来源均 degraded=0。网关登录、量化接口和 22/22 前端 E2E 均正常。此前一次客户端断连日志已滚出统计窗口，公告源自动恢复，未执行后端写操作或重存证。
- `bash scripts/doc-lint.sh`：0 错误、0 警告。
- `git diff --check`：通过。

截图：`frontend/test-results/decision-evidence-360.png`（候选与零数量原因）、`decision-evidence-360-factors.png`（评分贡献）、`decision-candidate-evaluation.png`（单评分规则与预算约束分项评价）、`exit-decision-archive.png`（独立 SELL 档案）、`account-cash-overview.png`（现金概览）、`decision-evidence-360-legacy.png`（历史兼容）。

## 五、完整 FE-5 闭环仍需

1. **受控手工决策样本**：包含完整 question/thesis/evidence/invalidation/memo、CONFIRMED、显式 decisionId 委托、成交、review 与 review-audits；或由用户提供一次授权创建并执行该样本。
2. **前端关联建单适配**：`POST /trade/orders` 请求需支持并提交 `decisionId`，从决策详情进入时预填且不可错绑其他账户；后端已提供显式 `trade_order.decision_id` 语义。
3. **解释与审核展示**：真实 RULE 的指标命中/评分贡献、未选原因、数量约束已完成；仍需真实 CONFIRMED 样本的 memo、过程审核、review-audits、局限与下一次建议，不能用 BACKFILL 或空审核记录代替。
4. **单独授权写验收**： memo→confirm→linked order→execute→review→review-audits，核对 reconcile、chain、权限和幂等。自动化只读 E2E 不替代该步骤。

当前只读 Decision 360 无需另造解释字段；后续过程审核必须提供可追踪证据与评价方法。评分贡献沿用后端 contributionPoints/contributionShare 和 roundingNote，不能用 weight 伪造 PnL 贡献。FE-7 指标序列契约、独立排名、批次质量与 EXIT 缺口另见 FE-7 测试报告。

## 六、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-28 | A1 与 Decision 360 只读切片验收；接受 `9e6ef9be` 为草稿，补主阻塞/legacy/动态样例，完整写闭环待授权 |
| v1.1 | 2026-12-29 | 真实 RULE 快照、79 条因子/候选轨迹、零数量计算与约束验收；69 单测、15 E2E 通过，B2 Flink JDBC 健康门禁待恢复 |
| v1.2 | 2026-12-29 | 候选多规则评价读取层与一手预算否决说明；73 单测、16 E2E 通过，当前真实多规则数据仍待后端 |
| v1.3 | 2026-12-29 | 候选评价改为大抽屉，指标/规则目录与独立详情分离，命中审查提供显式判定入口 |
| v1.4 | 2026-12-29 | 独立 SELL/EXIT 同层档案、父 BUY 导航与执行证据；78 单测、17/18 E2E，链上期间哈希校验待后端 |
| v1.5 | 2026-12-29 | 复盘样本与账户实现盈亏分区、运行创建来源/回补校验、买卖详情抽屉和 SELL 分页兼容；83 单测、18/19 E2E，完整分页与链上/基础设施健康待后端 |
| v1.6 | 2026-12-29 | 买卖真实 /page 与第 2 页验收、中文退出模板、正持仓 asOf、NOT_CLOSED 按钮约束与 REVIEWED 分支通过专项 E2E；86 单测、20/20 E2E，健康检查全部通过 |
| v1.7 | 2026-12-30 | 新增 PHASE3-12 交易反馈与评价工作区；33 文件 98 单测、21/21 E2E，样本不足、内部基准、TCA 空滑点和 Shadow 事后语义均通过，健康检查全部通过 |
| v1.8 | 2026-12-30 | PHASE3-13～16 事前/事中/事后人类视图与 feedbackUse 验收；35 文件 105 单测、22/22 E2E，补量化 OpenAPI 网关与逐股分页契约缺口 |
