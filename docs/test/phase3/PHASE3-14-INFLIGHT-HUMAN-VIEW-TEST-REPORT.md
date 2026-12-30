# PHASE3-14 事中评价：T+1 持仓处置与复盘人类视图 — 测试报告

> **文档 ID：** DOC-PHASE3-14-REPORT
> **版本：** v0.1 · 2026-12-30
> **阶段：** PHASE3-14
> **状态：** 🧪 实现、部署、开发自测通过（待用户验收）
> **维护人：** hakira
> **上游：** [PHASE3-14 设计](../../design/phase3/PHASE3-14-INFLIGHT-HUMAN-VIEW-DESIGN.md) · [详细设计](../../detailed-design/phase3/PHASE3-14-INFLIGHT-HUMAN-VIEW-DETAILED-DESIGN.md) · [INDEX](../../INDEX.md)

## 1. 交付

- 新增只读 API：
  - GET /quant/human/in-flight?accountId=&asOfDate=&page=&size=
  - GET /quant/human/in-flight/{parentDecisionId}?accountId=&asOfDate=
- 新包 com.hakira.ledger.quant.human.inflight：HumanInflightController、HumanInflightService。
- 扩展 HumanGlossary（HUMAN_VIEW_BOOK_V1）：增补 HOLD/SELL、1分钟回放 outcome、委托状态的中文术语。
- 无新增迁移；无写入接口；不改 v1 规则、退出引擎、决策、委托、成交、凭证、复盘。
- 文档：设计/详细设计状态更新；API-DOCUMENT v3.47；INDEX。

## 2. 实现口径与数据取法

- as-of 的持仓数量/可卖数量取自所选交易日 quant_exit_decision_item 的 held_qty / available_qty 快照，避免用当前 trade_position 回填历史；列表是“该日开盘持仓处置时点”的快照，不代表当天成交后的最终持仓。
- 09:30 退出决策 items 的 action=SELL/ HOLD 与 exit_reason 经 HumanGlossary 中文化。
- HOLD 项若存在当日最新 DONE 的 quant_intraday_exit_run → items outcome，按中文展示已验证/未成交/部分成交/时间退出；没有 run 时显示“继续观察，等待盘中或收盘”。
- SELL 项成交数量来自关联 SELL trade_order + trade_fill 聚合，平均价与成交时间来自 filled_amount/filled_qty 与 trade_fill.trade_time；没有委托/无成交各给对应中文状态。
- 复盘：quant_decision_review 仅当 review_date <= asOfDate 才展示，避免未来数据。
- 只读；QUANT_VIEW 权限；分页 page 从 1 开始，size 1..100，page/size 在返回中明确给出；detailRef 带 asOfDate，从 12-18 列表进入不会跳到更晚日期。

## 3. 真实 SIM-QTEST-01 对平

| asOfDate | 组数 | item 数 | 持有股数 | 可卖股数 | 触发卖出项 | 需关注项 | 继续观察项 | 已有结果项 |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| 2026-12-18 | 14 | 78 | 32,500 | 32,500 | 13 | 1 | 0 | 77 |
| 2026-12-28 | 5 | 17 | 5,600 | 5,600 | 6 | 2 | 1 | 14 |
| 2026-12-29 | 3 | 23 | 8,300 | 8,300 | 6 | 1 | 6 | 16 |

- 每行组的 item 数/持有股数汇总与列表 totals 一致；逐组数字与 quant_exit_decision_item 快照一致。
- 2026-12-18：78 条 item 的 32500 股 = 当日退出决策项合计；其中 13 条 SELL，1条 HOLD 无下一根分钟行情被列为需关注，其余 HOLD 有 1 分钟或收盘回放结果。
- 详情：detailRef /quant/human/in-flight/QD-...?asOfDate=2026-12-18 显示 asOfDate=2026-12-18、与列表一致（该组 10项/4900股）；修复过 detailRef 未带日期导致跳到更晚处置日的 bug 后再测。
- 实际成交例（12-18）：开盘触发止损的卖出项显示“已成交，均价…，时间 09:30”；某 HOLD 项显示“没有下一根分钟行情 / 本次回放没有成交”，没有显示成已卖出。
- T+1：测试覆盖 held=300 / available=250，显示“另有 50 股当日不可卖（T+1）”。
- 默认中文区（去 technicalDetails）递归检查：未出现 HOLD/SELL/STOP_LOSS/NO_TRIGGER/UNFILLED/SIMULATED/TAKE_PROFIT/CANCELLED/FILLED/EVAL_ 等原始 token。
- asOfDate 缺省：返回最新处置日 2026-12-29；显式 12-18/12-28 返回对应日期；detail 支持 asOfDate 截断。

## 4. 自动测试

- HumanInflightServiceTest：1/1（中文结果、1min outcome、无 raw code、T+1 文案、卖出成交时间）。
- HumanInflightContractTest：2/2（QUANT_VIEW 权限、mock 委派、术语字典）。
- 既有 PHASE3-13 human 测试同时通过（HumanGlossaryTest / HumanDecisionBriefServiceTest / ContractTest）。
- 测试命令：mvn -q -Dmaven.repo.local=.m2repo -pl hakira-ledger-quant -Dtest='HumanGlossaryTest,HumanInflightServiceTest,HumanInflightContractTest,HumanDecisionBriefServiceTest,HumanDecisionBriefContractTest' test → exit 0。
- 构建：mvn -pl hakira-ledger-quant -am -DskipTests package → exit 0；quant 已重建并启动，healthcheck 全部通过，chain verify valid=true。

## 5. 约束/已知限制

- asOfDate 以交易日与退出决策日切片；不是逐秒历史状态。order 状态是当前存储快照（同 API 已写 warning）。
- 退出决策 items 的 held_qty/available_qty 是 decision 时点快照；当天成交后的剩余持仓需看下一期/持仓页，不能从本列表推断收盘持仓。
- 1分钟/收盘结果按历史回放口径；不是正式前瞻，也不是新的交易订单。HOLD 的 outcome 若 UNFILLED/AMBIGUOUS 不显示已卖出。
- 当前最新退出决策仅覆盖当日有 exit 决策的 parent；未建 exit decision 的持仓不在此列表中。本阶段不生成 exit decision。
- exitReason 单枚举不能表达混合退出时仍使用“人工或混合退出”；详细原值只在 technicalDetails。
- 未修改任何现有 API 的语义，旧 raw API 仍可用于证据/审计。

## 6. 待用户验收

- 页面/前端接入由 Kimi 主导，本阶段只提供后端 View Model 与真实 smoke；不据此声称前端已完成。
- PHASE3-15（事后评价）与 PHASE3-16（反馈入决策）仍待各自实现。
