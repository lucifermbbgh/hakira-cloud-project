# PHASE3-13 术语中文化与人类事前决策简报 — 测试报告

> **文档 ID：** DOC-PHASE3-13-TEST-REPORT
> **版本：** v0.1 · 2026-12-30
> **阶段：** PHASE3-13
> **状态：** 🧪 实现 + 开发自测通过（待用户验收）；只读 Human Brief，未启用反馈闸门
> **维护人：** hakira
> **上游：** [设计](../../design/phase3/PHASE3-13-HUMAN-DECISION-EVALUATION-DESIGN.md) · [详细设计](../../detailed-design/phase3/PHASE3-13-HUMAN-DECISION-EVALUATION-DETAILED-DESIGN.md) · [INDEX](../../INDEX.md)

## 1. 交付

- GET /quant/human/decisions/{decisionId}/brief?focusCode=（可选）：只读 BUY 决策 Human Brief；
- GET /quant/human/glossary：HUMAN_VIEW_BOOK_V1 术语字典；
- 新包 hakira-ledger-quant/.../quant/human/；
- 无新表、无 migration、无规则/决策/订单/凭证写操作。

## 2. 自动测试

- HumanGlossaryTest：3/3 通过；字典有 version，所需指标/状态/退出原因都有中文 label/unit/description；未登记 metric 不会把 code 输出给用户。
- HumanDecisionBriefServiceTest：4/4 通过；覆盖真实 detail_json 取前三理由、最多 3 条、缺明细不造理由、聚焦股票 focusCode、非 BUY 决策被拒。
- HumanDecisionBriefContractTest：1/1 通过；brief/glossary 无 QUANT_VIEW 拒绝，有权限委托 service。
- maven compile/package exit 0；quant 容器已重建部署。

## 3. 真实 API smoke（SIM-QTEST-01）

| 样本 | decision | focusCode | 结果 |
|---|---|---|---|
| 600285 典型正表现 | QD-20261229220213906131（12-28 医药） | 600285 | focusStockName=羚锐制药；3 条中文理由来自本次 detail_json：趋势强度同行业前2%（29.4/30）、20日动量前3%（24.2/25）、流动性前30%（10.5/15）；样本=20；证据不足/OBSERVED_ONLY |
| 002948 典型负表现 | QD-20261229220212671057（12-25 银行） | 002948 | focusStockName=青岛银行；趋势强度前14%、20日动量前25%、14日RSI=43.5；证据不足/OBSERVED_ONLY |
| 最新 12-28 | QD-20261229220214115265（12-28 银行） | 未传 | focusStockName=北京银行；中文风险/理由/动作齐全；无裸代码 |
| 已复盘 600285 | QD-20261229220212396927（12-25 医药） | 未传 | 显示“已复盘（决策后的后续结果）”，净值−173.59 元；明确不是当时买入理由 |

### 中文示例（600285，12-28 医药）

- 标题：2026-12-28 · 医药行业 · 买入决策；
- 结论：10 只候选、6 只形成买入计划、合计 800 股、预估 19,176.00 元、预算 50,000.00 元；4 只无计划数量；
- 反馈经验：仅观察，未用于本次买入判断；理由为反馈因子验证证据不足；
- 可信度：证据不足；同规则截至决策日已复盘 20 条；
- 成功响应 feedbackUse.state=OBSERVED_ONLY（未启用，未出现 APPLIED）；
- 默认响应除 technicalDetails、stage/state 合同值外不含 metricCode、ruleId、runId、decisionId、orderId、内部版本号或 hash；raw 字段仅在 technicalDetails。

### 读-only 与错误

- 调用前后 (quant_decision, trade_order, trade_fill, journal_entry) 计数：45/792/764/776 → 45/792/764/776，未变；
- 对 EXD-20261229151114038DCF8 调用：返回业务错误“目前只提供买入决策的事前简报，卖出决策请看事中评价”；
- 无有效 QUANT_VIEW 的单元契约被拒；有 QUANT_VIEW 正常返回；
- 无数据/无 detail_json：reasons 为空，risks 显示“未找到规则评分明细”，不编造；
- no future review usage for reasons/confidence: sampleCount 仅统计 review_date<=decisionDate；reviewSummary 是明确标注的决策后回看结果。

## 4. 已知限制

- 仅支持 BUY 决策；SELL 属 PHASE3-14。
- focusCode 是可选的候选聚焦参数；不传时以本次“有计划的最高评分股票”为例给出理由。
- 结论仅来自现有 rule detail_json/实际状态，不是投资保证；反馈因子验证仍 INSUFFICIENT，不进入买入依据。
- 当前 brief 仍是后端只读契约；前端展示未在本阶段开发。
- 没有新增表/迁移；未修改 v1 规则、历史决策、订单、成交或凭证。

## 5. 结论

本阶段后端实现和真实烟测通过，等待 Lead/用户验收；可交给 Kimi 按其前端设计消费 /quant/human 的 Human Brief 与 glossary。
