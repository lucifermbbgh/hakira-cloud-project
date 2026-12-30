# PHASE3-13 术语中文化与人类事前决策简报 — 详细设计

> **文档 ID：** DOC-PHASE3-13-DETAILED
> **版本：** v0.1 · 2026-12-30
> **阶段：** PHASE3-13
> **状态：** 🧪 实现 + 自测通过（待用户验收）
> **维护人：** hakira
> **上游：** [PHASE3-13 设计](../../design/phase3/PHASE3-13-HUMAN-DECISION-EVALUATION-DESIGN.md) · [INDEX](../../INDEX.md)

## 1. 交付范围

仅实现 **BUY 决策的人类事前简报** 与支撑该简报的最小术语字典。不做事中/事后视图，不改规则、决策、交易、凭证。

## 2. 模块/文件（建议）

- hakira-ledger-quant/.../human/HumanGlossary.java — 术语映射（版本 HUMAN_VIEW_BOOK_V1）
- .../human/HumanDecisionBriefService.java — 读取并组装 BUY Brief
- .../human/HumanDecisionBriefController.java — 只读 API
- .../human/HumanTextFormatter.java — 金额/百分位/数量和中文句子的格式化
- 测试：HumanGlossaryTest、HumanDecisionBriefServiceTest、HumanDecisionBriefContractTest

不新建数据表。只读现有 quant_decision、quant_decision_item、quant_rule、quant_rule_result、quant_rule_run、quant_decision_review、quant_factor_validation、quant_evaluation_report 等。

## 3. API 契约

GET /quant/human/decisions/{decisionId}/brief

- 权限：QUANT_VIEW；
- decision 不存在：现有 1000 业务错误；
- 非 BUY 决策：400/业务错误“目前只提供买入决策的事前简报”；SELL 由 PHASE3-14 负责；
- 返回只读、不产生任何写操作。

顶层响应（建议）：

    {
      "schemaVersion":"human-pre-brief-v1",
      "stage":"pre",
      "asOfDate":"2026-12-04",
      "title":"2026-12-04 · 医药行业 · 买入决策",
      "conclusionText":"……",
      "reasons":[{"text":"……","evidenceRef":"EV-1"}],
      "risks":[{"level":"medium","text":"……"}],
      "actionText":"……",
      "confidence":{"label":"证据不足","sampleText":"……","explanation":"……"},
      "feedbackUse":{"state":"OBSERVED_ONLY","stateText":"仅观察，未用于本次买入","reason":"……","evidenceRef":"EV-2"},
      "evidence":[{"id":"EV-1","label":"本次规则运行","summary":"……"}],
      "technicalDetails":{ ... 原始 ID、ruleId、metricCode、版本 ... }
    }

默认（除 technicalDetails）禁止出现 metricCode、ruleId、runId、decisionId、orderId、status 枚举、内部版本号、hash。

## 4. 数据读取与组装步骤

1. 读 quant_decision（必须 BUY、读 account/status/decisionDate/ruleId/backfill）。
2. 读 quant_decision_item（name、plannedQty、rankNo、score、triggered）：计算计划数量、未取得可买数量、限制等。
3. 读 quant_rule（rule_name、description）和该决策引用的 rule run。
4. 读该 run 的 quant_rule_result(detail_json)：取本决策中最能解释的理由，最多 3 条；输入缺失时宁缺勿造。
5. 读 quant_decision_review：若存在，显示“已复盘”摘要；若不存在，不显示“已盈利”。
6. 读最近的 quant_factor_validation 状态（FB_WIN_RATE_20D 等）：决定 feedbackUse 为 OBSERVED_ONLY / NOT_APPLICABLE；当前验证 INSUFFICIENT，反馈经验只能“仅观察”。
7. 固定快照：返回所有数字的 asOfDate、sampleCount、fromDate/toDate、证据来源；确认不读取 > asOf 的 review。
8. 输入 technicalDetails：decisionId、ruleId/version、runId、metric codes、validationId、raw score/detail_json 引用。

## 5. 文案与语义规则

- conclusionText 必须反映真实计划数量/约束，不写“必涨”“推荐买入”；
- reasons 最多 3 条，来自本决策实际 detail_json；用“趋势强度位于同行业前 X%”等可核实表述；不出现 p=0.123；
- confidence 必须显示“证据不足”；不要把 quant_rule_result 的 SUCCESS 当有效验证；
- feedbackUse 默认文案“近 20 日反馈经验未验证，本次只展示、不参与买入判断”；
- 无计划数量时说明“一手金额/预算约束未通过”，不要补数；
- 无 review：显示“尚未形成复盘”；不复用其他决策的收益；
- 状态中文：DRAFT→草稿；CONFIRMED→已确认；REVIEWED→已复盘；CLOSED→已闭合；按现有语义固定，不自行改变决策状态。

## 6. 术语字典首版（HUMAN_VIEW_BOOK_V1）

TREND_STRENGTH：趋势强度（近期走势相对同行业的强弱）
ROC20：20日动量（近 20 个交易日的涨幅表现）
VOL20：20日波动（近 20 日价格波动大小）
AMT20：20日成交额（近 20 日日均成交活跃度）
RSI14：14日相对强弱
SW21-MED：医药行业
SW21-BANK：银行行业
FB_WIN_RATE_20D：近20日复盘胜率
FB_NET_PNL_20D：近20日累计净盈亏
FB_LOSS_STREAK：连续亏损次数
INSUFFICIENT：证据不足
NO_FORWARD_WINDOW：观察时间还不够
NEXT_OPEN：下一交易日开盘执行
INTRADAY_BF：历史盘中回补成交
EVAL_STD_V2：组合风险评价（内部版本号勿显示）

字典必须有 version；任何未登记的 metric code 在构建阶段直接报错/返回“未翻译术语”，不把 code 输出给交易员。

## 7. 计算与边界

- 所有分数/数量/金额原样取自 DB，仅格式化为中文；不得新算收益率、排名；
- 若 detail_json 存在未知字段，只放入 technicalDetails；
- evaluation/validation 只在“反馈经验是否使用”段应用：当前无足够样本 → OBSERVED_ONLY（不能 APPLIED）；
- 不能修改 quant_decision.status/review/memo，也不写 audit 业务。

## 8. 测试与验收

单元/契约：
- 非 BUY 决策被拒；
- 缺 rule result/detail_json 时不造具体理由；
- 理由最多 3、无 raw code；
- feedbackUse 永远非 APPLIED 直到验证通过且规则绑定；
- 结论数字与 DB 对平；
- 请求前后 quant_decision / trade_order / trade_fill / journal_entry 计数不变。

真实 smoke（SIM-QTEST-01）：
- 600285（12 月入选 20 次、典型表现正）；
- 002948（典型负表现）；
- 最新 12-28 决策；全部可用中文阅读默认字段。

## 9. 实施边界

- 不修改 v1 SCORE；不开启闸门；不改前端；
- 不设计/实现 PHASE3-14～16 的能力；
- 本阶段完成后提供 Kimi 的 API 契约、术语版本文档和真实样本；由她主导页面展现。
