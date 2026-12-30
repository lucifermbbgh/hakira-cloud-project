# FE-5 决策与执行闭环前端 — 详细设计

> **文档 ID：** DOC-FE-5-QUANT-EXECUTION-LOOP-DETAILED-DESIGN
> **版本：** v2.3 · 2026-12-30
> **状态：** 活跃
> **维护人：** Kimi
> **阶段：** FE-5 · 决策与执行闭环前端
> **阶段状态：** 🚧 进行中（A1 与 Decision 360 只读切片通过；完整写闭环待授权）
> **关联：** [总体设计](../design/FE-5-QUANT-EXECUTION-LOOP-DESIGN.md) · [PHASE3-01 详细设计](../../detailed-design/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-DETAILED-DESIGN.md)

---

## 一、当前交付边界

本轮已完成 A1 前端适配、Decision 360 只读证据与真实网关回归，未执行真实业务写操作。A1 文件影响面如下；Decision 360 的实际字段与组件边界见第十节。

| 预计文件 | 后续职责 |
|---|---|
| `frontend/src/api/trade.ts` | 新执行字段、创建/执行请求与响应模型、legacy 空值兼容 |
| `frontend/src/api/market.ts` | 复用统一 request 增加 `/market/calendar` 查询和下一交易日读取 |
| `frontend/src/api/portfolio.ts` | 复用组合列表类型；必要时补必填过滤参数，但不虚构新接口 |
| `frontend/src/views/trade/TradeOrdersView.vue` | NEXT_OPEN 建单、组合/日历、列表详情、执行结果 |
| `frontend/src/components/trade/TradeExecutionResult.vue` | 成交/拒绝/跳过/过期结果纯展示，含剩余过期数量 |
| `frontend/src/components/quant/QuantDecisionReview.vue` | 决策预览使用真实下一交易日 |
| `frontend/tests/unit/`、`frontend/tests/e2e/` | 参数与适配单测、真实网关只读回归 |
| PHASE3-06 对应页面 | `DecisionEvidence360.vue` 负责状态/precheck/legacy，`DecisionSnapshotEvidence.vue` 负责真实快照、因子、候选、计算与血缘；完整写闭环待授权 |

后端 API 实现后运行 `npm run typegen`；`src/api/types/trade.ts` 只由生成器更新。

## 二、运行时模型与请求设计

### 2.1 委托模型

在 `TradeOrder` 增加可空/可缺省兼容字段：

```text
executionPolicy?: 'NEXT_OPEN' | string
signalDate?: string
```

`OrderCreatePayload` 在保留 legacy API 兼容的同时，为页面正式表单提供严格约束：

```text
executionPolicy = 'NEXT_OPEN'
signalDate      = yyyy-MM-dd（必填）
portfolioId     = 当前账户的 ACTIVE 组合（必填）
tif             = 'DAY'
tradeDate       = 常规建单省略，由后端计算
orderType       = 'MARKET' | 'LIMIT'
price           = LIMIT 必填，MARKET 省略
```

- `accountId/code/side/qty` 和可选 `strategy` 沿用现契约；A1 不新增 `source` 或 `decisionId` 字段。
- 页面正式表单不发送空 executionPolicy；API 模型仍允许旧调用方使用 legacy，避免把后端兼容误改为全面禁止。
- `TradeOrderQuery.executionPolicy` 仅在后端明确实现过滤后添加并接入查询；否则只做字段展示。
- `PATCH` 的 `OrderEditPayload` 仍只有 price/qty，前端不提供信号日、执行口径、执行日编辑。

### 2.2 执行结果模型

将 `executeTradeOrders` 的 unknown 返回值按真实 OpenAPI/响应适配为：

```text
scanned / filled / rejected / skipped / expired
counts（以实际响应为准）
filled[]     → orderId、fillId、qty、price、amount、fees、status 等实际字段
rejected[]   → orderId、reason
skipped[]    → orderId、reason
expired[]    → orderId、code、side、qty、reason
```

字段名以 typegen 和真实响应为准，不在适配层猜测或重命名业务含义。执行结果用于当前弹窗内的结构化汇总与列表，不持久化到前端存储。

### 2.3 错误边界

- 继续由统一 request 解包 Result 和处理 401；`errorCode=1000`、权限不足和风控拒绝通过 `getErrorMessage` 展示。
- 不在前端把业务失败当成功 toast，不在失败后清空已输入表单。
- 日历和组合属于建单前置数据：请求失败或为空时禁用正式委托提交，并提供重试；不以 legacy 作为降级方案。

## 三、交易日历适配

`market.ts` 新增薄封装：

```text
getMarketCalendar({ start, end }): Promise<MarketCalendarItem[]>
```

通过统一 request 调用 `GET /market/calendar`，直接使用生成类型 `MarketCalendarItem`，字段包括 `tradeDate/prevTradeDate/nextTradeDate/isOpen`。

共用“读取下一交易日”逻辑：

1. 以 signalDate 为 start，向后查询有限窗口；窗口只限制查询范围，不用工作日规则自行推算。
2. 找到 `tradeDate === signalDate && isOpen === 1` 的真实日历项，读取其 `nextTradeDate`；必要时校验返回项中的下一开市日。
3. 无该日、非交易日、日历缺失或无 nextTradeDate 时返回明确失败，不回退到 `plusDays(1)`，也不使用空字符串发起预览/建单。
4. 下一交易日仅用于默认展示。创建订单仍由后端计算 tradeDate；前端接受后端返回值，避免并发日历更新产生两套结论。

该逻辑同时服务委托日期提示和决策预览，避免两个页面各写一套算法。

## 四、组合选择与风控展示

打开建单弹窗时加载组合列表，账户变化时重新过滤并清空旧选择：

```text
availablePortfolios = portfolios.filter(
  portfolio.accountId === form.accountId && portfolio.status === 'ACTIVE'
)
```

- 0 项：显示“该账户暂无可用 ACTIVE 组合”，禁用提交并保留重试。
- 1 项：自动选中并展示组合 ID/名称。
- 多项：默认不替用户决定，要求明确选择。
- 切换账户、组合或信号日时清除不再适用的派生值；用请求序号或现有 `useRequest` 防止慢响应覆盖新选择。

前端不调用 `/trade/fills`，也不自行复算风险限额。创建/改单/执行三次试算由后端完成，页面展示其拒绝原因。

## 五、TradeOrdersView 状态与交互

### 5.1 表单状态

在现有 createForm 上增加 `executionPolicy='NEXT_OPEN'`、`signalDate`、`portfolioId`，补 `portfolios`、`nextTradeDate` 及各自 loading/error 状态。

- `openCreate` 设置当前账户后加载组合；信号日变化后加载下一交易日。
- 常规表单的 `tif='DAY'` 只读展示；NEXT_OPEN 不允许改为 GTC。
- 创建前检查账户、标的、数量、信号日、组合和下一交易日均有效。MARKET 不传 price，LIMIT 保留三位小数输入。
- `tradeDate` 不由常规表单直接编辑；确认文案使用日历计算值，最终展示后端创建响应的执行日。

### 5.2 列表、详情与状态

- 执行口径显示 `NEXT_OPEN=次日开盘`、空值=`历史兼容`；信号日空值显示 `--`。
- MARKET 加“开盘价样本”说明，LIMIT 加“触价/单独分组”说明，避免将两类结果混合评估。
- 继续用 `filledQty/remainingQty/filledAmount/avgFillPrice` 展示部分成交；EXPIRED 不把已成交数量归零。
- 详情使用描述区展示账户、组合、执行口径、信号日、执行日、类型、状态及拒绝原因，成交明细继续使用实际 fills 字段；无法获得的字段显示 `--`。

### 5.3 改单、撤单与执行

- 修改和撤销沿用现有确认、loading、错误处理及权限检查。
- 执行弹窗保留账户、tradeDate、participationRate，增加“NEXT_OPEN 仅执行日可撮合，剩余当日末过期”的明确提示。
- 不使用自然日加一自动决定执行日；用户需确认实际执行日期。
- 成功后先展示四类执行结果，再刷新列表；partially filled 后剩余 expired 必须同时可见。
- 关闭结果弹窗不重复发起 execute，防止用户把查看结果误认为再次执行。

## 六、QuantDecisionReview 日期修正

`selectDecision` 不再直接执行：

```text
dayjs(row.decisionDate).add(1, 'day')
```

改为：

1. 清空上次 preview 与无效日期，发起下一交易日查询。
2. 查询成功后设置 `previewDate`；用户仍可改选其他合法交易日进行只读预览。
3. 查询失败显示内联错误、禁用生成按钮并提供重试；不得沿用上一决策的日期。
4. 快速切换决策时只接受最新选择的日历结果，避免旧响应覆盖新决策。
5. 预览请求成功后保留响应 tradeDate、summary/items 的现有展示和公式。

E2E 增加周五→下一开市日和无日历用例；现有工作日样例继续作为回归，不用硬编码“加一天”替代真日历。

## 七、legacy 与历史数据

- `executionPolicy == null` 的订单沿用后端 legacy 行为；前端只标注，不自行套用 NEXT_OPEN 过期规则。
- 旧订单没有 signalDate/portfolioId 时显示 `--`，不自动绑定组合、不伪造信号。
- 历史 `source=FILL` 与 15:00 成交继续只读展示；新委托链 09:30 成交由统一格式化自然呈现。
- A1 不修改 `strategy=decisionId` 的既有约定，不在决策页新增自动下单按钮；A2 再处理强绑定。
- 不修改既有 7 节点/79 成员/3 规则的量化回归基线；多根树修复归 FE-7 / PHASE3-07。

## 八、测试设计（当前只读切片已执行）

### 8.1 单测

- 创建请求：NEXT_OPEN、signalDate、portfolioId、DAY；MARKET 不带 price；legacy 类型兼容。
- 日历：周五到下一开市日、跨节假日、非交易日、空日历、无下一交易日、慢响应乱序。
- 组合：账户归属、ACTIVE 过滤、0/1/多项选择、切换账户清空旧值。
- 执行结果：filled/rejected/skipped/expired 映射，部分成交剩余过期保留累计字段。
- 预览：默认日期来自日历，错误时不发预览请求。

### 8.2 真实网关只读 E2E

- 列表/详情的新字段与实际响应一致，legacy 无新字段时正常展示。
- 建单弹窗只检查账户/组合/日历和取消操作，不点击提交。
- 执行弹窗只检查提示与取消，不点击确认撮合。
- 决策预览使用真实日历并核对已有样例；拦截所有非登录业务写请求、下游直连和浏览器错误。

### 8.3 独立授权写验收

待用户单独批准后用专用账户/组合验证：T 日不可执行、T+1 开盘成交、部分成交剩余过期、重复执行额度不增加、改单风控、停用 POST /trade/fills。核对订单/fills/ops/entry/reconcile/chain；写验收记录不得由只读 E2E 代替。

最终依次执行 typegen、typecheck、unit、build、E2E、doc-lint 和 `python3 scripts/docker-healthcheck.py`，结果写入后置测试报告。

## 九、后续阶段与边界

- PHASE3-06：先冻结 decisionId 与订单/成交关系，再实现手工决策和关联导航；不从 strategy 文本反推关系。无关联/未执行决策显示「执行与闭环异常」和下一步，不显示为可复盘。
- [FE-6](../design/FE-6-REALTIME-RISK-OPERATIONS-DESIGN.md)：负责实时告警知悉/处置、公告复核、今日决策台和运营血缘，不在 FE-5 重复实现。
- [FE-7](../design/FE-7-RESEARCH-EXPERIMENT-WORKBENCH-DESIGN.md)：负责多根递归行业树、因子/回测/实验与评估；FE-5 只链接对应决策或实验结果。

## 十、Decision 360 字段与交互边界（真实只读快照）

- `decision`：decisionId/source/ruleId/ruleVersion/runId/decisionDate/dataCutoff/accountId/status、note、totalBudget/maxItems/exitPolicy、backfill/backfillReason；状态与历史回补不由前端推断。
- `decisionDoc.snapshot.rule`：冻结规则 ID/版本/当前版本/类型/TopN/items/description/definitionComplete，配合 universe/runId/dataCutoff/contentHash/frozenAt 还原输入上下文。
- `factorTrace`：按标的分组的 code/name/rankNo/score/selected/triggered/traceStatus/items；items 使用真实 rawValue/percentile/direction/weight/contributionPoints/contributionShare，贡献只解释评分。
- `candidates`：rankNo/code/name/score/triggered/selected/orderable/reasonCode/reason；保留未触发、未入选与入选不可下单的原因，不只展示成交标的。
- `calculation + constraints`：targetWeight/targetAmount/referencePrice/lotSize/plannedQty/estimatedAmount/formula/rounding，及预算、权重、价格基准、NEXT_OPEN、DAY、正式订单类型和冻结退出参数。只有实际目标金额不足参考价一手金额时，前端补充该可读解释。
- `decisionDoc.provenance/memo/unknowns/sourceRefs`：区分规则元数据、快照事实、后端推导和缺失人工说明；未提供的历史版本、引用与复盘审核保留未知/空态。
- `precheck/execution/review/reviewAudits/timeline/missing/legacyCompat`：主阻塞、显式关联、订单/成交/凭证计数、复盘审核、执行窗口与历史 strategy 线索分别展示。

`DecisionEvidence360.vue` 负责状态、阻塞、执行窗口与缺失提示；`DecisionSnapshotEvidence.vue` 负责说明书、因子证据、候选原因、数量约束和血缘；`DecisionCandidateEvaluation.vue` 负责每个候选的多条规则/约束评价。当前只有真实 SCORE 与预算约束时不冒充多规则共识；可选 `ruleEvaluations[]` 使用 `evaluationType=RULE/CONSTRAINT/DATA_QUALITY`、`outcome=PASS/VETO/INSUFFICIENT`、中文规则名和逐项指标证据，预算否决以一手金额与目标金额直接比较。指标贡献优先展示评分公式和可重算明细，不能用 weight × value 自行推导盈亏贡献。后续仍需授权的完整链为 memo→confirm→decisionId 显式建单→execute→review→review-audits；无真实闭环样本时不把只读证据标成完整执行验收。

## 十一、独立 SELL/EXIT 读取模型与交互

- `ExitDecision`：exitDecisionId/parentDecisionId/decisionType/source/decisionDate/dataCutoff/accountId/status/policyJson/parentRuleId/parentRuleVersion/note/createdAt/confirmedAt。
- `ExitDecisionItem`：code/name/heldQty/availableQty/buyAmount/buyFees/avgCost/observedPrice/sellAmount/sellFees/netReturn/action/exitReason/detail；detail 的 thresholds/costBasis/explain/nextCheck 原样展示，不由前端重算。
- `ExitDecisionDetail`：decision/items/parentDecision/execution；execution.linked/orders/fills 为空时保护空集合。
- 列表、详情、父 BUY 和 execution 通过独立 `ExitDecisionReview.vue` 呈现；`DecisionArchiveView.vue` 负责同层页签、最近档案上下文和 `type/decisionId/exitDecisionId` 查询参数。
- BUY/SELL 默认只显示列表，点击后打开 88% 详情抽屉；`DecisionSnapshotEvidence.vue` 的候选二级抽屉使用 `append-to-body`，避免嵌套遮挡。
- `getQuantDecisionPage` / `getExitDecisionPage` 分别请求 `/quant/decisions/page`、`/quant/exit-decisions/page`，统一通过 `toQuantPage` 读取 items/total/totalPages/page/size；两个列表均只渲染当前页，页码与 pageSize 变化重新请求。
- SELL 决策确认状态与执行状态分开：DRAFT/CONFIRMED 不代表委托未成交或撤单，执行摘要直接展示 linked、orders.length、fills.length。
- 实际卖出与等待复核不混用：`SELL` 为动作，`HOLD` 为 09:30 未触发后的等待状态；FILLED 订单/成交只在 execution 页签作为事实证明。
- 创建和确认按钮按 QUANT_MANAGE 可用，均需人工确认，自动化测试只验证契约和只读路径。

## 十二、统计口径与运行创建组件

### 12.1 复盘样本与账户实现盈亏

- `QuantDecisionReview.vue` 的请求并行读取 decisions、stats、dailyPnl。原 stats 八项置于“复盘样本统计”下，decisions/reviewed 标为决策总数/其中已复盘，盈亏相关指标注明仅已有 review；可空比率通过 `optionalNumber` 保留 null。
- `AccountRealizedPnlCard.vue` 是共享纯展示组件，输入 accountId、DailyPnl[]、查询区间和加载状态；使用 `sumAmounts` 的 Decimal 汇总 netPnl/fees/realizedGross，分别显示累计已实现净盈亏、费用、毛盈亏和记录天数。
- 查询区间与实际首末记录日分开。无记录时使用空态，不能伪造 0；卡片注明不含浮动盈亏、不与复盘样本相加。
- `TradeDashboardView.vue` 复用同一组件，默认 `toDate=今天`，支持自定义区间和一键截至今日；每日盈亏图使用同一区间数据。

### 12.2 运行创建 BUY

- `QuantRunDashboard.vue` 只在已选 run 上下文提供“用当前批次创建 BUY 草案”；canManage、DONE、hitCount>0 任一不满足时显示原因并禁用。
- `DecisionCreateFromRunDialog.vue` 初始化账户选项，展示规则/run/日期/行业/状态/命中数；modelValue 初始即为 true 时也必须初始化。空命中批次数量上限使用 `max(1,hitCount)` 防止 Element Plus `min>max`，但提交仍禁用。
- `CreateQuantDecisionPayload` 包含 runId/accountId/totalBudget/maxItems/exitPolicy/note/backfill/backfillReason；创建响应按真实 QuantDecisionDetail 适配并深链新建决策。退出策略不允许手输 JSON：表单使用 takeProfitPct/stopLossPct 的百分比数字与 stopRule/timeExit 中文模板，`buildExitPolicy` 用 Decimal 除以 100 后映射既有四字段。
- 非今日 run 强制 backfill=true 并填写原因，明确非正式前瞻样本；提交前二次确认，仅创建 DRAFT，不自动确认、建单或撮合。自动化只读，单测 Mock 写请求验证负载。

### 12.3 复盘前置检查与按钮状态

- `QuantDecisionDetail.reviewPrecheck` 通过 `toDecisionReviewPrecheck` 读取 state/canReview/canCancel/primaryBlocker/blockers/warnings/counts，避免只依赖 Decision 360 而详情按钮失去约束。
- `QuantDecisionReview.reviewActionHint` 依次检查 QUANT_MANAGE、CONFIRMED、precheck 是否存在和 canReview；不可复盘时按钮禁用，并显示 primaryBlocker.message，缺失 precheck 时也不默认可提交。
- 真实 NOT_CLOSED 用例必须同时验证 360 blocker 与按钮禁用；REVIEWED 样例验证空 blockers 和审核提示。自动化只读，不点击生成复盘。

### 12.4 PHASE3-12 反馈评价组件与接口映射

- `api/feedback.ts`：summary/reviews/gate-preview、反馈因子 validations/panels；验证证据使用真实 validationId/panelId，不根据 ID 前缀推算。
- `api/evaluation.ts`：portfolio evaluation v2、Brinson、TCA；指标和 nullable 数值与后端字段一致。
- `TradingFeedbackView.vue` 统一账户/asOf/fromDate 和局部页签；asOf 早于 fromDate 时显示错误并禁止提交，防止评价接口收到反向区间。组合评价、Brinson、TCA 仅在对应页签激活或刷新时加载，避免空反馈页无意义地请求其它服务。`FeedbackSummaryCard` 与 `FeedbackSourceDrawer` 分别承担指标和来源追溯。
- `FactorValidationAlert` 从 validation/panel 读取 sampleStatus、coverageRatio、h5 nDates/nObs 与 h20 reasons，并展开全部 warnings/limitations。
- `PortfolioEvaluationPanel` 使用 ECharts 展示 daily equity/cash/positionValue；`BrinsonAttributionPanel` 展示 summary/sectors/daily 折叠区；`TcaSummaryPanel` 用 formatBps/MoneyText 保留 null。
- `FeedbackGatePanel` 默认用 getQuantRuleRuns 的最近 tradeDate，也可显式选择；候选证据抽屉显示 feedback、blockReasons 和 subsequentOutcome.retrospectiveOnly，比较区明确非组合收益。
- 所有请求均为 GET 且经 `src/api/http.ts`；不提供 rebuild、创建决策、确认、下单或其他写按钮。E2E 拦截业务写和下游端口直连。

## 十三、PHASE3-13～16 Human View 运行时与组件

### 13.1 API 与模型

- `api/human.ts` 统一封装 `/quant/human/glossary`、买入简报、事中列表/详情和事后评价；经 `src/api/http.ts` 只发 GET，使用 `expectRecord/readField/readString` 在运行时边界适配动态响应。
- `HumanDecisionBrief` 分离中文 `reasons/risks/actionText/confidence/feedbackUse/reviewSummary/evidence` 与 `technicalDetails`；`reviewSummary` 明示是决策后回看，不作为当时依据。
- `HumanInFlightPage` 读取真实 `page/size/total/totalPages/items`，父决策关联仅从 `technicalDetails.parentDecisionId` 或 detailRef 提取用于请求，不在列表显示。详情保留每只股票的持有/可卖、动作、原因、结果、复盘与原始证据。
- `HumanPostTrade` 直接消费后端已格式化的中文指标值、四问题区、行业与执行明细、中文 warnings 和 evidenceRefs，不在浏览器重算收益、风险、归因、滑点或因子结论。无独立基准的“无法判断”原样保留。
- `QuantDecisionDetail` 与 `Decision360` 增加可选 `feedbackUse` 读取。`humanGlossary.ts` 只使用后端字典 label；未知代码显示“未提供中文说明”，不直接暴露给人类视图。
- 量化 OpenAPI 类型生成命令 `npm run typegen:quant` 当前因网关 `/docs/quant/v3/api-docs` 返回 404 无法执行。本轮不改生成物、不直连 9045，以权威 API 文档和真实网关响应做运行时适配，该网关文档缺口回执后端。

### 13.2 组件与交互

- `DecisionBriefPanel.vue`：买入抽屉默认区域，支持按股票名称切换 focus，展示结论、最多三条理由、风险、行动、可信度、反馈使用和事后回看。技术 JSON 只在主动展开后出现。
- `HumanEvaluationJourney.vue`：统一事前/事中/事后导航；它是路由互链，不把三个工作区合并为长页。
- `HumanInFlightView.vue`：账户/交易日筛选和真实分页处置组；`InFlightDetailDrawer.vue` 按需读取逐股表格，行内展开中文解释，组内搜索只过滤当前详情，不冒充服务端搜索。
- `HumanPostTradeView.vue`：表现/归因/执行三张指标卡与一张经验卡；`PostTradeDetailDrawer.vue` 按当前问题显示完整指标、行业表、执行方式、经验样本、中文 warnings 和证据，其他三类不重复堆叠。
- `QuantDecisionReview.vue`：买入列表使用中文规则、账户和状态，移除默认内部编号列；技术证据页签按需加载 Decision 360。候选、下一交易日情景和结果复盘保留原能力，MAE/MFE 使用中文标签。
- `TradingFeedbackView.vue` 保留原 PHASE3-12 技术页签并支持查询参数指定页签/区间；新路由为 `/quant/research/feedback/technical`，旧 `/quant/research/feedback` 重定向到人类阶段评价。

### 13.3 可见性与测试边界

- 默认可见文本不显示 metric/rule/run/decision/order 编号、内部枚举或版本。折叠面板即使预挂载，也必须保持原始内容不可见；单测同时覆盖默认不可见与展开后可追溯。
- 所有日期、金额、比率和状态文本使用 Human API 已确认的中文结果；需要数值计算的旧组件继续使用 Decimal，不在 Human View 另造计算路径。
- E2E 用真实买入简报、事中 12-18/12-29 历史日和 12-01～12-29 事后区间对平字段，拦截非登录写请求、下游端口直连与浏览器错误。抽屉截图关闭动画，避免把打开中帧当验收图。


### 13.4 待 Kimi（前端，后端已放宽日期范围）

- 阶段交易评价的默认/查询日期应取当前研究窗口（SIM-QTEST-01 本年 2026-01-05～2026-11-30），或使用服务端响应中的实际生效 fromDate/toDate；不要把 2026-01-01/2026-12-30 当成唯一默认。
- 用户填写开始日早于首笔成交日时，后端现在自动从首笔成交日开始评价并返回 warning，不再抛 EVAL_V2_FROM_BEFORE_FIRST_FILL；前端不得把旧错误当成阻断，应使用响应 fromDate/toDate/fromDateClamped/fromDateClampNote 与中文 warning 刷新“实际评价区间”。
- 错误展示使用服务端中文业务信息（resultCode=1 的 errorInfo），不拼接 88888/1000 错误码，也不显示 EVAL_V2_* / BRINSON_* 代码串。
- 后端 v3.57 起，human post-trade 的 benchmark 缺省为 INTERNAL_EW_MED_SEMI_50_50（医药/半导体年度基准）；前端无需再补 benchmark 参数即可看到新基准；显式传 INTERNAL_EW_50_50 仍可。raw `/quant/research/attributions/brinson` 默认旧基准不变。
- 本次只改后端；frontend/src 未改。待 Kimi 实现/复核。

## 十四、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-25 | FE-5 详细设计：A1 模型、真日历、组合选择、委托交互、预览修正、legacy 与测试方案 |
| v1.1 | 2026-12-26 | 按 PHASE3-01/06 收缩边界；补复盘 precheck，实时运营与研究实验移交 FE-6/FE-7 |
| v1.2 | 2026-12-26 | A1 适配落地：日历与组合前置校验、结构化执行结果、legacy 详情和真实预览日期；验收差距见交付说明 |
| v1.3 | 2026-12-26 | 全量 E2E 与健康检查通过；真实写链路仍未验收 |
| v1.4 | 2026-12-26 | 增加 Decision 360 解释字段、证据边界和复盘审核方法 |
| v1.5 | 2026-12-28 | 补 Decision 360 主阻塞匹配、空集合与 legacy 兼容；增加只读切片测试报告 |
| v1.6 | 2026-12-29 | 补真实 RULE snapshot.rule/factorTrace/candidates/calculation/constraints 模型与组件；完整执行写验收待授权 |
| v1.7 | 2026-12-29 | 增加 DecisionCandidateEvaluation 与 ruleEvaluations/evaluationType 可选模型；真实单规则与预算约束分项呈现 |
| v1.8 | 2026-12-29 | 候选评价使用大抽屉；指标小弹窗可跳独立详情，规则定义与命中/任务按路由分流 |
| v1.9 | 2026-12-29 | 增加 ExitDecision/Item/Detail 读取模型与独立 SELL 组件、同层档案页签及父决策导航 |
| v2.0 | 2026-12-29 | 增加 AccountRealizedPnlCard、运行创建组件、历史回补负载、买卖详情抽屉与 SELL 分页/旧响应兼容模型 |
| v2.1 | 2026-12-29 | 增加统一 QuantPage、买卖 /page 列表和中文 exitPolicy 表单/Decimal 映射，移除档案旧数组回退 |
| v2.2 | 2026-12-30 | 增加反馈/评价 API、五个局部页签、来源与候选证据抽屉、因子验证证据及 blockReasons 对象映射 |
| v2.3 | 2026-12-30 | 增加 Human API/术语适配、事前简报、事中分页/详情、事后四问抽屉和 feedbackUse；量化 OpenAPI 网关 404 留作后端缺口 |
| v2.4 | 2026-12-30 | 记录待 Kimi：阶段交易评价默认/查询日期用研究窗口或服务端生效范围；早于首笔自动对齐后的响应日期刷新；业务错误不显示代码串/88888 |
