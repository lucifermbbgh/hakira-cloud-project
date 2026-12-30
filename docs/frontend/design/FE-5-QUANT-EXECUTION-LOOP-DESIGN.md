# FE-5 决策与执行闭环前端 — 总体设计

> **文档 ID：** DOC-FE-5-QUANT-EXECUTION-LOOP-DESIGN
> **版本：** v2.3 · 2026-12-30
> **状态：** 活跃
> **维护人：** Kimi
> **阶段：** FE-5 · 决策与执行闭环前端
> **阶段状态：** 🚧 进行中（A1 与 Decision 360 只读切片通过；完整写闭环待授权）
> **关联：** [前端进度](../README.md) · [PHASE3-01 设计](../../design/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-DESIGN.md) · [PHASE3-01 详细设计](../../detailed-design/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-DETAILED-DESIGN.md) · [FE-6 设计](FE-6-REALTIME-RISK-OPERATIONS-DESIGN.md) · [FE-7 设计](FE-7-RESEARCH-EXPERIMENT-WORKBENCH-DESIGN.md)

---

## 一、目标与原则

FE-5 承载三期「决策与执行闭环」前端，对应 PHASE3-01 模拟执行口径统一与 PHASE3-06 决策闭环 2.0。前端目标是把「信号/人工意图 → 决策 → 委托 → 执行 → 成交 → 复盘」展示清楚，并保证页面不会绕过权限、组合风控、交易日历或显式关联。

- 正式模拟使用 `executionPolicy=NEXT_OPEN`：T 日收盘信号在下一交易日执行；执行日以 `market_calendar` 和后端响应为准。
- `executionPolicy` 与 `orderType` 分开表达。`NEXT_OPEN + MARKET` 才是开盘价正式评估样本；LIMIT 的触价成交单独标识。
- 常规新建委托明确使用 NEXT_OPEN，不再因前端漏传字段而静默生成 legacy 单。旧订单继续兼容展示和后端允许的操作。
- 交易日、组合归属、风控与状态迁移由后端最终裁决；前端不另算成交价、不伪造风控结论。
- 所有请求只经 `src/api/http.ts` 访问网关 9000；自动化保持只读，真实写验收另行授权。

## 二、现状与缺口

| 位置 | 当前行为 | FE-5 处理方向 |
|---|---|---|
| `TradeOrdersView.vue` | 建单默认当天、无执行口径/信号日/组合控件；撮合结果仅 toast | 增加 NEXT_OPEN 表单、日历与组合选择、结构化执行结果 |
| `trade.ts` | 新执行字段尚未建模；execute 响应为 unknown | 接口实现后 typegen，并补运行时模型和请求校验 |
| `QuantDecisionReview.vue` | 预览默认日期为决策日加一个自然日 | 改为真实下一交易日；日历缺失时明确报错，禁止自然日回退 |
| `TradeFillsView.vue` | 只读成交分页查询 | 保持 GET 与页面，不增加 POST /trade/fills 调用 |
| `QuantDecisionReview.vue` | 只有从运行创建决策和 strategy 字符串约定；无委托决策也可误点复盘 | PHASE3-06 做手工决策、显式绑定、复盘前置校验与 Decision 360，不在 A1 提前实现 |

## 三、FE-5 范围与批次

| 批次 | 前端范围 | 当前状态与边界 |
|---|---|---|
| A1 / PHASE3-01 | NEXT_OPEN 委托、组合选择、日历、执行结果、决策预览日期修正、legacy 展示 | 后端接口与前端适配已落盘；全量只读回归通过，真实写验收待授权 |
| A2 / PHASE3-06 | 手工决策入口、decision→order/fill→review 强绑定、复盘 precheck、Decision 360 | Decision 360 真实快照/因子/候选/约束只读证据已通过；手工决策及完整执行写闭环待授权 |

实时账簿/交易复核、持仓与公告事件、告警处置和日跑运营归 [FE-6](FE-6-REALTIME-RISK-OPERATIONS-DESIGN.md)；时点行业、因子验证、回测、实验预登记、评估报告和多根递归树归 [FE-7](FE-7-RESEARCH-EXPERIMENT-WORKBENCH-DESIGN.md)。FE-5 只通过 Decision 360 与上述页面互链，不重复建设。

分钟/高频交易、CLOSE 订单、自动买卖/改账、通用参数中心均不在 FE-5 范围。不修改 PHASE2 已验收页面结论和历史业务数据。

## 四、A1 页面设计

### 4.1 委托与执行管理 `/trade/orders`

不新增路由，在现有页面完成以下调整：

1. **新建委托**
   - 常规入口明确使用 `NEXT_OPEN`，展示信号日、下一交易日、组合和 `DAY`；不在普通表单中继续暴露 legacy 新建选项。
   - 信号日必须由用户选择或以后由决策上下文带入；缺少合法日历时不能提交。
   - 下一交易日只用于展示与确认，创建时可不传 `tradeDate`，由后端计算并返回最终值。
   - 组合只列与所选账户匹配且 `ACTIVE` 的选项。唯一匹配可自动选择，多项必须由用户确认，零匹配显示空态并禁用提交；不得回退到 PF-001 或其他账户组合。
   - MARKET 显示“下一交易日开盘价”，LIMIT 显示“下一交易日触价，非开盘价正式评估样本”。`tif` 固定 DAY，NEXT_OPEN 不允许 GTC。

2. **列表与详情**
   - 增加执行口径、信号日、执行日展示；空 `executionPolicy` 标为“历史兼容”，不得伪造信号日或组合。
   - 委托价、成交均价、成交金额继续分列；部分成交后剩余过期时保留成交数量和金额，并展示过期原因。
   - 执行口径筛选仅在后端正式支持后接入，不在前端假造服务端过滤。
   - 详情逐步从纯 JSON 调整为关键字段加成交明细；本次不扩大到决策绑定或新增凭证写操作。

3. **改单、撤单与按日撮合**
   - 改单仍只改 price/qty；页面不允许修改 signalDate、executionPolicy、tradeDate。失败时展示后端风控原因。
   - 撮合弹窗明确账户、执行日、参与率和 NEXT_OPEN 当日失效规则，提交前二次确认。
   - execute 返回后展示 filled/rejected/skipped/expired 及数量汇总，特别是“部分成交 + 剩余 EXPIRED”，然后刷新委托列表。
   - 创建、改单、撤单、执行均沿用 TRADE_ORDER；业务失败即使 HTTP 200 也按 Result 错误展示。

### 4.2 成交记录 `/trade/fills`

保持现有 GET 查询与分页，不把“停用 POST”误解为删除页面。新成交的 `tradeTime=09:30` 继续由统一日期时间格式化展示，历史 15:00 记录原样保留。决策/账户关联筛选留待 A2 契约。

### 4.3 量化研究 `/quant/research`

- 决策预览选择决策后，通过 `/market/calendar` 获取真实下一交易日，不再使用 `dayjs.add(1, 'day')`。
- 日历加载、无下一交易日和接口错误均有可见状态；失败时清空无效默认日期并禁用“生成只读预览”。
- 预览仍由用户主动点击生成，不改变现有公式、决策状态或写权限，不自动下单。

### 4.4 组合与风控支撑

复用 `GET /trade/portfolio` 的 `portfolioId/name/accountId/status` 进行前端候选过滤。前端过滤只用于选择，后端归属校验和创建/改单/执行三次试算仍是最终依据；不额外复制风险算法。

## 五、接口映射

| 接口 | 页面用途 |
|---|---|
| `GET /trade/orders`、`GET /trade/orders/{id}` | 委托列表、执行口径/信号日/执行日、成交汇总与明细 |
| `POST /trade/orders` | NEXT_OPEN 新建；传 executionPolicy、signalDate、portfolioId、DAY 等已冻结字段 |
| `PATCH /trade/orders/{id}`、`POST .../cancel` | 既有改单与撤单，展示风控/业务错误 |
| `POST /trade/orders/execute` | 指定账户与执行日撮合，展示四类结果和过期信息 |
| `GET /trade/fills` | 现有成交查询，保持不变 |
| `GET /trade/portfolio` | 按账户选择 ACTIVE 组合 |
| `GET /market/calendar` | 信号日校验和下一交易日展示/预览默认日期 |

接口字段以 API-DOCUMENT 和实现后的 OpenAPI 为唯一权威；当前设计不替代后端契约，也不手改生成类型。

## 六、兼容、异常与验收边界

- legacy 行的空新字段原样兼容，历史 `source=FILL`、15:00 成交和无组合记录均不回填。
- 日历无数据、信号日非交易日、无下一交易日、组合为空/跨账户、风控拒绝、无权限均显示明确错误或空态，不自动换日期、换组合或降级 legacy。
- 金额使用 Decimal/MoneyText，日期统一格式化，状态使用 StatusTag；页面具备 loading、空态、错误和重试。
- 实现后先 typegen，再执行 typecheck、unit、build、真实网关只读 E2E、doc-lint 和 Docker healthcheck。
- 单测覆盖 NEXT_OPEN 参数、legacy 兼容、周五到下一开市日、无日历、组合过滤和执行结果映射；E2E 不真实建单、改单、撤单、撮合或写 fills。
- 真实 NEXT_OPEN 写链路需用户另行授权，使用专用账户/组合并核对 fills、委托汇总、凭证、reconcile、chain 和 ops；未执行前不得宣称写链路验收完成。
- 测试报告 [FE-5-QUANT-EXECUTION-LOOP-TEST-REPORT.md](../test/FE-5-QUANT-EXECUTION-LOOP-TEST-REPORT.md) 记录当前只读验收；后续完整写闭环另行授权。

## 七、Decision 360 解释与复盘审核（只读快照已落地，完整闭环待授权）

Decision 360 在现有决策列表与数值复盘之上，分为三个工作区，不虚构解释字段：

1. **决策说明书**：决策假设、数据截止、规则/策略版本、指标命中与评分贡献、选中/未选原因、预算与执行约束。
2. **执行证据**：预览与实际的计划数量、价格、成交、费用、拒绝/跳过/过期、订单/成交/凭证时间线。
3. **复盘审核与启发**：保留现有盈亏/MAE/MFE，新增分析过程审核、计划与实际差异、评价依据、局限和下一次实验建议。

页面明确区分事实、后端可重算推导和人工/模型评价，不能用盈亏反推分析过程一定正确，也不能把指标权重直接解释为盈亏贡献。已有 `/quant/runs/{runId}` 的指标值、percentile、weight、direction、score、rankNo 可用于解释；缺失信息通过空态和“暂不支持”展示。

完整决策闭环还需：真实 CONFIRMED 样本的假设与 memo、计划与实际执行对照、过程审核评价及证据引用、局限与下一次建议。自动评价如采用模型，还需模型版本、提示/输入校验和与证据边界；不得只返回无出处的结论文本。

当前 `GET /quant/decisions/{id}/360` 已提供 RULE 真实快照，页面已展开 rule、factorTrace、candidates、calculation、constraints、precheck、missing、provenance、unknowns、sourceRefs 和 reviewAudits。DRAFT/NOT_CONFIRMED、无委托、BACKFILL 与正式前瞻资格明确分开；`plannedQty=0` 保留后端 reason，只有目标金额确实不足参考价一手金额时才补充对应解释。legacy 无快照时不伪造因子贡献，复盘审核空数组不生成自动评价。完整确认、建单、成交与审核写闭环仍待授权。

## 八、独立 SELL/EXIT 决策档案

- 同层页签只负责导航：`DecisionArchiveView.vue` 按 `type=BUY/SELL` 分开买入和卖出，不在旧 BUY 组件上叠加类型分支；各自保留最近打开的 decisionId/exitDecisionId，往返时不丢上下文。
- BUY/SELL 均为列表优先，点击“查看档案”后打开 88% 详情抽屉，不自动把首条长报告堆在列表下；候选评价二级抽屉挂到页面主体。
- BUY/SELL 列表分别使用 `GET /quant/decisions/page`、`GET /quant/exit-decisions/page` 的 accountId/date/status/page/size，读取 `{items,total,totalPages,page,size}`；只渲染当前页，不发起 N+1 详情请求。
- SELL 的 DRAFT/CONFIRMED 只表示档案确认状态，与委托 NEW/FILLED/CANCELLED 和实际成交分开；DRAFT 不代表未成交或撤单，必须打开 execution 核验 linked/orders/fills。
- 每个 item 按 heldQty/availableQty/avgCost/observedPrice/buy/sellAmount/buy/sellFees/netReturn/action/exitReason/detail 展示实际成本与阈值；HOLD 只表示 09:30 未触发，必须显示 nextCheck 与等待语义。
- execution.orders/fills 独立展示并说明仍挂父 BUY decisionId；父决策只读深链，不把父决策改成 SELL。
- 创建与确认分别调用 POST `/quant/exit-decisions`、`POST /quant/exit-decisions/{id}/confirm`，只在用户二次确认后执行，自动化不真实提交。
- 买入候选区的 SCORE triggered 统一为“入选 TopN”，selected/orderable/linkedOrder/linkedFill 不混用。

## 九、统计口径与运行创建流程

1. **复盘样本统计**：`GET /quant/decisions/stats` 的 decisions/reviewed 显示“决策总数/其中已复盘”；胜率、累计净盈亏、费用、收益率、Profit Factor 和最大回撤明确只统计已有 review。空比率保持未提供，不把 null 当 0。
2. **账户实现盈亏**：`GET /trade/pnl/daily` 是另一口径，按 accountId/fromDate/toDate 查询真实日序列，以 Decimal 汇总 netPnl/fees/realizedGross；默认截至今天，支持自定义区间，显示查询区间与实际首末记录日，不含浮动盈亏且不与复盘样本相加。
3. **运行创建 BUY**：入口位于运行结果看板的已选 run，不再裸填 Run ID。展示中文规则名、ruleId/version、runId、tradeDate、行业、状态和命中/TopN；仅 DONE、hitCount>0 且有 QUANT_MANAGE 时可进入。
4. **创建确认**：用户通过账户下拉、预算、maxItems、中文退出模板和备注完成配置；费后止盈/止损用百分比数字输入，触发方式和时间退出用中文选项，提交时由 Decimal 转换为既有 exitPolicy。非今日 run 必须 `backfill=true + backfillReason`，明确 BACKFILL 非正式前瞻样本。创建只生成 DRAFT，不自动确认或下单，自动化只打开并取消。
5. **长列表边界**：BUY/SELL 均通过 `/page` 使用真实 page/size/total/totalPages，默认每页 20，支持 10/20/50/100；页码和每页条数变化都重新查询服务端，不在前端累计拼接或全量渲染。
6. **复盘动作约束**：详情读取 reviewPrecheck，CONFIRMED 之外或 canReview=false 时禁用“生成复盘”，并显示 primaryBlocker 的人话原因。NOT_CLOSED 是尚有持仓未卖出/数量不闭合，不能误写为系统 bug；已 REVIEWED 决策不伪造阻塞。

## 十、PHASE3-12 交易反馈与评价工作区

### 10.1 信息架构

- 新增 `/quant/research/feedback`，归入左侧「量化研究 → 交易反馈与评价」，使用局部页签分离反馈指标、组合评价 v2、Brinson、TCA 和反馈闸门 Shadow，不把五类内容堆成长页。
- 顶部固定反馈因子验证证据：INSUFFICIENT、h20 NO_FORWARD_WINDOW、覆盖率 0.48%、h5 9日/215观测。计算 SUCCESS 只表示任务结束，不表示因子有效或晋级。
- 账户、反馈 asOf 和评价区间共享；反馈股票/行业卡与来源 review 抽屉分离，gate 候选证据独立抽屉。当前只支持 20D，不伪造 5D/60D、分页或 rebuild 按钮。

### 10.2 展示口径

- 股票与行业反馈仅使用已闭合 review，NO_FEEDBACK_DATA 使用空态；stopLossCount=0 明确来自当前源 exit_reason 全为 MANUAL，其他 null 显示 `--`。
- 组合评价 v2 展示 TWR、年化、Sharpe/Sortino/Calmar/IR、回撤、权益曲线、资本流与数据质量；21 日短样本的年化与风险调整指标只作信息性展示，warnings 完整可见。
- Brinson 拆解 allocation/selection/interaction 和 CASH sector，明确内部政策基准、静态成员、毛收益和非官方/不可交易；逐日归因默认收起。
- TCA 展示成单率、数量成交率、费用、换手、执行口径、方向、滑点与未成交原因。NEXT_OPEN 的 0bps 是约定，INTRADAY_BF 无独立基准保持 `--`，决策参考价只作信息。
- Shadow 固定 SHADOW ONLY · NOT PRODUCTION；候选时反馈与 retrospectiveOnly 后续 review 分开，比较不作为组合收益，不生成决策/订单/凭证，不调用写接口。

## 十一、PHASE3-13～16 人类评价体验

### 11.1 设计判断

- 接受“默认视图必须让不懂英文、代码和量化术语的交易员读懂”的要求。机器字段不再直接等同于人的工作界面，先回答结论、理由、风险、行动与可信度，再按需下钻。
- 接受“事前、事中、事后”三阶段划分：事前从既有买入档案进入中文简报；事中独立处理持仓处置；事后按一段时间评价表现、归因、执行和经验，不把所有内容塞入一个页面。
- 对“页面不应存在任何编号”作可审计调整：默认人类视图不显示内部代码、枚举、规则/运行/决策/委托编号和内部版本；显式展开的技术详情及独立研究证据仍保留原始编号，避免失去复核能力。
- 不删除 PHASE3-12 的机器分析体系。原始技术面板迁至 `/quant/research/feedback/technical`，仅供研究与审计；`/quant/research/feedback` 转向新阶段评价。人类标题不再出现“组合评价 v2”。

### 11.2 路由与阅读路径

| 阶段 | 正式入口 | 默认回答 | 下钻方式 |
|---|---|---|---|
| 事前 | `/quant/research/decisions?type=BUY` → 查看事前简报 | 为什么买、风险是什么、反馈经验是否参与 | 聚焦股票、候选计划、事中链接、结果复盘、技术证据页签 |
| 事中 | `/quant/research/in-flight` | 今天哪些持仓要处理、为什么、是否成交、是否复盘 | 真实分页处置组 → 逐股抽屉 → 行内解释/证据 |
| 事后 | `/quant/research/post-trade` | 表现怎样、钱从哪里来、执行怎样、经验能否使用 | 四张问题卡 → 对应详情抽屉 → 独立研究证据 |

三段通过统一阶段导航互链，但不改成一个长页面。事中只渲染当前服务端分页；详情按父买入决策和交易日读取，不用当前持仓伪造历史快照。事后第一屏最多四张问题卡，每卡最多三个关键数字，完整指标、行业/执行表、中文警告和来源进入独立抽屉。

### 11.3 反馈入决策的事实边界

- 人类简报直接读取后端 `feedbackUse.stateText/reason`，显示“仅观察，未用于本次买入判断”及证据不足原因；原始 state 只留技术字段。
- 决策详情和 Decision 360 同步展示相同中文反馈说明，不需要等待新交易，也不要求前端回填快照。
- 当前所有反馈经验仍是观察状态，未启用生产评分或闸门。历史回补快照是现在的回看记录，不冒充当时已完成的验证。
- 若未来验证和规则晋级通过，前端只能按新快照展示真实采用/排除状态，不能自行把观察结果改写成买入依据。

## 十二、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-25 | FE-5 三期 A 前端总体设计；A1 NEXT_OPEN 页面、日历、组合与兼容方案；实现待批准 |
| v1.1 | 2026-12-26 | FE-5 收缩为 PHASE3-01/06 决策与执行闭环；实时运营、研究实验分别移交 FE-6/FE-7 |
| v1.2 | 2026-12-26 | A1 前端实现：NEXT_OPEN 表单、组合、真实日历、执行结果与复盘预览；全量回归受环境阻塞，真实写验收未执行 |
| v1.3 | 2026-12-26 | 环境恢复后全量 12/12 E2E 与健康门禁通过；真实写验收仍待单独授权 |
| v1.4 | 2026-12-26 | 增加 Decision 360 决策说明书、执行证据、复盘审核与下一次启发方案 |
| v1.5 | 2026-12-28 | 接受 `9e6ef9be` 为只读草稿；补 primaryBlocker、legacy 类型与动态样例，完整闭环待授权 |
| v1.6 | 2026-12-29 | Decision 360 展开真实 RULE 快照、因子评分贡献、候选排除原因、数量计算与约束；仍不替代写闭环 |
| v1.7 | 2026-12-29 | 每候选支持多条规则/约束评价读取层与一手预算否决说明；当前不伪造多规则综合数据 |
| v1.8 | 2026-12-29 | 候选评价改为大抽屉，指标/规则目录与独立详情分离，命中审查提供显式判定入口 |
| v1.9 | 2026-12-29 | 独立 SELL/EXIT 同层档案、父 BUY 导航与执行证据；买入候选语义统一为入选 TopN |
| v2.0 | 2026-12-29 | 复盘样本与账户实现盈亏分区；运行批次创建 BUY 上下文、历史回补校验、买卖列表/详情抽屉及 SELL 真实分页契约 |
| v2.1 | 2026-12-29 | BUY/SELL 均接入真实 /page 与 totalPages；退出策略改为百分比与中文模板，不再手输 JSON |
| v2.2 | 2026-12-30 | 新增 PHASE3-12 交易反馈与评价工作区：20D 反馈/来源、组合评价 v2、Brinson、TCA、Shadow 和样本不足证据 |
| v2.3 | 2026-12-30 | PHASE3-13～16 人类事前/事中/事后评价：中文简报、分页处置组、四问题卡与反馈仅观察；技术证据独立保留 |
