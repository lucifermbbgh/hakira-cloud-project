# PHASE3-15 事后评价：组合回顾、归因、执行与经验 — 详细设计

> **文档 ID：** DOC-PHASE3-15-DETAILED
> **版本：** v1.0 · 2026-12-30
> **阶段：** PHASE3-15
> **状态：** 🧪 已实现并部署，开发自测通过（待用户验收）
> **维护人：** hakira
> **上游：** [PHASE3-15 设计](../../design/phase3/PHASE3-15-POSTTRADE-HUMAN-VIEW-DESIGN.md) · [INDEX](../../INDEX.md)

## 1. 交付范围

把 PHASE3-12 的组合评价、Brinson、TCA、feedback validation 汇总成人类可读“事后评价” View Model。只读、不重算基础指标、不新造数据表；不改变既有 /quant/research/evaluations/v2、/attributions/brinson、/tca/summary 的原始语义。

## 2. 模块与接口（建议）

新包 com.hakira.ledger.quant.human.posttrade：

- HumanPostTradeController：GET /quant/human/post-trade?accountId=&fromDate=&toDate=
- HumanPostTradeService：调用现有 EvaluationV2/Brinson/TCA 服务，生成摘要与人类标签；
- HumanPostTradeGlossary：使用 HUMAN_VIEW_BOOK_V1，补映射；不重复计算。
- 复用 HumanBrief schema，stage=post。

参数：accountId 必填；fromDate/toDate 可选（缺省取账户可用区间），toDate=asOfDate；所有子服务只读。

## 3. 返回顶层 View Model

    {
      "schemaVersion":"human-posttrade-v1",
      "stage":"post",
      "accountId":"SIM-QTEST-01",
      "fromDate":"2026-12-01",
      "toDate":"2026-12-29",
      "asOfDate":"2026-12-29",
      "headline":"2026-12-01 至 12-29：时间加权收益 -0.16%，同期沪深300 -4.92%，跑赢基准 4.76 个百分点；仍处于短样本。",
      "performance":{ "metrics":[...], "warnings":[...] },
      "attribution":{ "allocation":"-0.83%", ... "cashDrag":"-0.79%", "warnings":[...]},
      "execution":{ "fillRate":"98.15%", ... "warnings":[...]},
      "experience":{ "status":"INSUFFICIENT", "statusText":"证据不足", "details":[...], ... },
      "warnings":[...],
      "evidenceRefs":[...]
    }

每个数字指标 card 形如：

    { "label":"时间加权收益", "value":"-0.16%", "description":"扣掉资金进出时点影响后的期间收益",
      "quality":"样本较短", "sample":"21 个交易日", "evidenceRef":"EVAL-V2-…" }

默认所有 label/description/statusText 中文；原 raw code 和原始标准标识只放 evidence/technicalDetails。

## 4. 四个区块的组装

### 4.1 表现
- 输入：EvaluationV2Service.evaluate(accountId, from, to, benchmarkCode=IDX-000300, riskFreeRate=0)
- 必需：TWR、年化、波动、Sharpe、Sortino、Calmar、最大回撤及持续时间、benchmarkTwr、excessReturn、年化超额、跟踪误差、IR；dataQuality/warnings。
- 人类摘要必须包含 “仅 21 个交易日；年化/风险比率只是机械换算；riskFreeRate=0 假设”。

### 4.2 归因
- 输入：BrinsonAttributionService.evaluate(accountId, from, to)
- 必须显示：allocation / selection / interaction 与现金 sector、平均组合权重、基准内部政策基准、静态行业成员、毛收益等。
- 使用中文 “行业配置贡献 / 选股贡献 / 交互贡献 / 现金拖累”，不得用英文 allocation 直接当标题。
- 当基准为 INTERNAL_EW_50_50：在标题旁展示“内部参考基准，不是官方指数”。

### 4.3 执行
- 输入：TcaService.summary(accountId, from, to, asOf)
- 必须显示：成单率、数量成交率、费用、换手、NEXT_OPEN 与日线开盘比较的滑点；INTRADAY_BF 的 benchmark null → “无法判断（无独立基准）”。
- “决策参考价变动”只作信息，不能当执行滑点；asOf 的 current snapshot 限制必须保留 warning。
- 展示的是成交质量，不和选股收益混算。

### 4.4 经验
- 输入：3-12 的 feedback validation 最新数据（FB_WIN_RATE_20D 等）。
- 状态必须读 validation.sampleStatus；当前 INSUFFICIENT。human headline 写“证据不足，目前只作研究，不用于下一步买入”。
- 显示 20D 指标的有效样本、覆盖率、h5 RankIC 等时都要有中文解释；不得把 SUCCESS 当“验证通过”。
- “经验可用于下一轮”只有 PHASE3-16 的新规则版本通过后才可显示。

## 5. 警告中文化

输入各子服务 warnings[].code 需有 human 层映射，例如：

- BENCHMARK_INTERNAL_NOT_OFFICIAL → “基准为内部政策参考，不是官方或可交易指数”；
- INDUSTRY_MEMBERSHIP_STATIC → “行业成分使用某日静态名单，早期日期可能不准确”；
- BRINSON_RETURNS_GROSS_OF_FEES → “归因按毛收益计算，未扣交易费用”；
- INTRADAY_BF_NO_INDEPENDENT_BENCHMARK → “盘中回补没有独立成交基准，无法判断滑点”；
- CURRENT_ORDER_STATUS_NOT_RECONSTRUCTED_HISTORICALLY → “订单状态来自当前快照，不代表当时时点状态”；
- INSUFFICIENT/NO_FORWARD_WINDOW → “证据不足 / 观察期还没有走完”；
- SHORT_SAMPLE_DIAGNOSTIC_ONLY → “仅 20 个交易日，只作诊断，不能预测”。

默认展示中文 text + whatToDo，原始 code 隐藏到 evidence。

## 6. 信息架构与分页

- 3-15 只提供“四块摘要卡 + 下钻证据”；不按接口模块返回 5 个并列面板。
- 第一屏最大 4 个卡；每卡最多 3 个数字；全部明细由详情页按需拉取。
- 列表/样本用 page,size,total；单页≤100；如需要原始日线序列或全量 review 列表，必须服务端分页。
- HumanPostTrade API 返回与现有原始 API 一致的数字；不允许前端另算。
- 前端版式和页面导航由 Kimi 决定；后端 ViewModel 必须给 issue/priority/primary conclusion。

## 7. 验收/测试

- 数值对齐：human 输出每个指标与 3-12 raw API 相同（容差=0）；
- 缺数据：不补0；INTRADAY_BF 滑点显示“无法判断（无独立基准）”；
- 无 raw code 出现在默认字段（测默认 JSON 字符串）；
- 内部版本号 v2、EVAL_STD_V2、SHORT_SAMPLE_DIAGNOSTIC_ONLY 不在 headline/label 里；
- 无写操作；
- 固定 from=2026-12-01,to=2026-12-29 的 SIM smoke：四区块均非空且有 warnings；
- 先通过设计评审再开始实现。

## 8. 不做

- 不新增 evaluation 指标，不修改已有 coefficient、risk-free 假设和评估结论；
- 不改 3-12 raw API；不启用反馈闸门；
- 不直接写前端页面。
