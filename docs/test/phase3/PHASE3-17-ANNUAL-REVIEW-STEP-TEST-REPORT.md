# PHASE3-17 年度回补逐日 review 自动补录 — 测试报告

> **阶段：** PHASE3-17（2026 全年日线交易模拟 · 逐日 review）
> **时间：** 2026-12-30
> **状态：** 🧪 SIM-QTEST-01 的 2026-01-05～01-09 补 6 条 review；4 条尚未就绪；旧 38 条 review 未动
> **版本：** v0.1

## 1. 背景与范围

此前 annual loop 只有指标、规则、决策、交易和日线退出，没有 review 步骤。用户指出：交易不能只看成交，应验证每一天的决策是否有效；同时只能使用唯一 AI 账户 SIM-QTEST-01。

本次仅处理 **SIM-QTEST-01 的 2026-01-05～01-09**，不碰 2026 年 12 月的旧 38 条 review，不再新建/删除账户，不生成订单或凭证。

## 2. 实现

脚本：scripts/phase317_annual_loop.py。

- 新增 review_pending(as_of)：
  - 候选为 accountId=SIM-QTEST-01、decision_date ∈ [2026-01-05, as_of]、status=CONFIRMED、无 quant_decision_review 的决策；
  - 逐条先读 GET /quant/decisions/{id}/review-precheck，只有 state=READY 且 canReview=true 才 POST review；
  - reviewDate：该 decision 的 MAX(SELL fill.trade_date)（决策真正全平、可复盘的日期），不是今天，也不是固定 decisionDate；与系统自动日跑“在闭合当天 review”的口径一致；
  - exitReason=MANUAL（沿用现有 review API 默认；不把混合策略退出编造成单一 TAKE_PROFIT/STOP_LOSS）；
  - followUp 留空，followUpNote 写“PHASE3-17 annual-loop auto review; no opinion field auto-filled”；
  - 未就绪决策不写，记录 state/primaryBlocker/blockers；下一天由 review_pending 自动重试；
  - WARN：review 的 reviewed_by 实测为 admin（网关登录主体），runner 来源由本次 reviews/YYYY-MM-DD.json、run-day 的 review_ready 步骤及 followUpNote 留痕。
- run_day 在 daily_exit 之后、ensure_today_decisions 之前自动调用 review_pending(day)，并在每日 run record 写 reviewResult；
- 新增命令：
  - python3 scripts/phase317_annual_loop.py review-pending --as-of 2026-01-09
- verify-day 新增 reviewCoverage{newDecisionCount,newReviewedCount,otherReviewCount}（只读，不计为失败）；
- 复盘只调用既有 GET precheck 与 POST review，不写订单、成交、凭证或账户。接口本身是只写一次，已有 review 返回 ALREADY_REVIEWED，不覆盖。

## 3. 2026-01-05～01-09 补 review 结果（6 条）

| 决策日 | 决策 ID | reviewDate（最后卖出日） | reviewId | netPnl |
|---|---|---|---|---:|
| 2026-01-05 | QD-20261230181738065095 | 2026-01-07 | QRV-20261230182300524340 | -372.84 |
| 2026-01-05 | QD-20261230181738278834 | 2026-01-07 | QRV-20261230182300029383 | 83.24 |
| 2026-01-06 | QD-20261230181944114932 | 2026-01-08 | QRV-20261230182300873254 | -73.40 |
| 2026-01-06 | QD-20261230181944123801 | 2026-01-08 | QRV-20261230182300833271 | -233.15 |
| 2026-01-07 | QD-20261230181947454501 | 2026-01-09 | QRV-20261230182300961504 | 284.27 |
| 2026-01-07 | QD-20261230181948113283 | 2026-01-09 | QRV-20261230182300506939 | 30.82 |

这 6 条 review 的 exitReason=MANUAL、followUp=NULL、followUpNote=上述自动注释；reviewed_by=admin；均为只写一次。

## 4. 未就绪 4 条及原因

| 决策日 | 决策 ID | state | primaryBlocker | 原因 |
|---|---|---|---|---|
| 2026-01-08 | QD-20261230181953885313 | NOT_READY | NOT_CLOSED | 尚有持仓未卖完 |
| 2026-01-08 | QD-20261230181953967080 | NOT_READY | NOT_CLOSED | 尚有持仓未卖完 |
| 2026-01-09 | QD-20261230181958579527 | NOT_READY | NO_LINKED_ORDERS | 尚未关联任何委托 |
| 2026-01-09 | QD-20261230181958691970 | NOT_READY | NO_LINKED_ORDERS | 尚未关联任何委托 |

这 4 条保持 CONFIRMED、无 review，等待后续交易日闭合或建单；不是失败，也不应伪造 review。

## 5. 验证

- 复评前：quant_decision_review 全库 38 条（SIM-QTEST-01 2026-12 的旧记录）；
- 新补：6 条；全库 44 条；其中 38 条是未在本次范围的历史 review，6 条是 2026-01-05～01-09 的新 review；旧 38 条未改；
- 6 条决策状态 CONFIRMED→CLOSED（review API 的正常状态跃迁）；另外 4 条保持 CONFIRMED；
- audit_log 新增 6 条 DECISION_REVIEWED（operator=admin）；review 的 input_digest 已生成；
- 重复执行 review-pending(2026-01-09)：candidateCount=4、reviewedCount=0、notReadyCount=4、errorCount=0（无重复 review）；
- verify-day 2026-01-09：reviewCoverage.newDecisionCount=10、newReviewedCount=6、otherReviewCount=38；exitSellAssertions.ok=true；
- 评审对象: review JSON 位于 .runtime/phase317/annual-loop/reviews/2026-01-09.json；
- 本次没有执行任何订单/成交/凭证写接口；无需后端部署或重启。api operator header 设置的 phase317-annual-loop 未成为 reviewed_by，实际由网关主体 admin 记录（本报告如实记录）。

## 6. 限制与后续

- 日度 review 的数值字段（netPnl/netReturn/benchmarkReturn/excessReturn/MAE/MFE/win/inputDigest）全部由 QuantDecisionReviewService 按既有成交和行情公式计算，没有造数；
- exitReason 沿用系统自动复盘默认 MANUAL，不用策略 outcome 自动改写（决策内多股票可混合止盈/止损/时间退出，不宜压缩成一个标签）。这保持了可信度，但下游 3-12 的“止损次数”不会因此自动获得新信息；应由后续研究明确处理，不能为了指标好看乱标；
- followUp 是观点字段，按“无人工判断则不填”留 NULL；
- 未重算 quant_feedback_daily、未启用任何反馈闸门；这些在全年闭合后统一做；
- 旧 38 条 review 的哈希 baseline 在操作前误按 decision_date<2026-01-05 取到空集，不能作为哈希证明；但有操作前全库 reviews=38 的查询记录，操作后为 38 条历史 + 6 条新 review = 44。历史 review 数量未变；之后以 reviewId/time 及新建6条区分；
- 下一步：按用户纠正后的唯一 AI 账户 SIM-QTEST-01，从 2026-01-12 继续逐周批；run-day 已内置 review 自动补录。Jan8 与 Jan9 的未就绪项将由后续 run-day 自动重试。