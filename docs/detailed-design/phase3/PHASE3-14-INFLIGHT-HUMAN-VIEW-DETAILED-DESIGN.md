# PHASE3-14 事中评价：T+1 持仓处置与复盘人类视图 — 详细设计

> **文档 ID：** DOC-PHASE3-14-DETAILED
> **版本：** v1.0 · 2026-12-30
> **阶段：** PHASE3-14
> **状态：** 🧪 已实现并部署（开发自测通过；待用户验收）
> **维护人：** hakira
> **上游：** [PHASE3-14 设计](../../design/phase3/PHASE3-14-INFLIGHT-HUMAN-VIEW-DESIGN.md) · [INDEX](../../INDEX.md)

## 1. 交付范围与边界

交付只读“事中评价”Human View：针对 SIM-QTEST-01 持仓与退出决策，给交易员解释 T+1 可卖性、当前动作、退出原因、成交结果和最新复盘。不修改引擎、不创建/修改订单、成交、凭证、review；不改前端。

## 2. 模块/接口（建议）

- 新包 com.hakira.ledger.quant.human.inflight
- HumanInflightService — 取一份/一组持仓的当前人类评价
- HumanInflightController — GET /quant/human/in-flight?accountId=&asOfDate=&page=1&size=20 与 GET /quant/human/in-flight/{parentDecisionId}?asOfDate=
- HumanInflightAssembler — 合并 exit decision、1min run、fill、order、review
- 复用 PHASE3-13 的 HumanGlossary / HumanTextFormatter / HumanBrief schema。

## 3. 数据选择规则（确定性优先级）

按 accountId + asOfDate（默认最新）取：

1. trade_position：仅 qty_total>0 的当前持仓；显示 total、qty_available、成本、最新价 asOf；
2. quant_decision：用于读 parent BUY 的 title/行业/date；只读；
3. 最新一份 quant_exit_decision：取 decision_date = 目标交易日、parent_decision_id=本次持仓对应父决策；同 parent+date 若有多条只取最新 status/run，仍向后兼容 DRAFT（中文“待确认”）；
4. 对该 exit decision 的 items：
   - action=SELL → “已触发卖出”；
   - action=HOLD → “暂不卖出/下一时点再检查”。若存在 quant_intraday_exit_run + items，则用其 outcome 覆盖显示“收盘时间退出/盘中止盈/止损/未成交”等；同一 exit decision 多个 run 只取最新 DONE。
5. 当日 SELL 委托/成交：按 decision_id+code+side=SELL+trade_date 聚合当前 trade_order/fill；只读快照，历史重建的已知限制要保留 warning；
6. quant_decision_review（UNIQUE decision_id）若已存在，显示复盘摘要；否则不显示“最终收益”。

asOfDate 限定：review_date <= asOfDate；1min 评估 trade_date <= asOfDate；不得使用未来数据。

## 4. 返回模型

    {
      "schemaVersion":"human-inflight-v1",
      "stage":"in",
      "asOfDate":"2026-12-18",
      "title":"2026-12-18 · 持仓处置",
      "conclusionText":"今天有 2 只持仓需要处理，其余继续观察。",
      "items":[{
        "name":"平安银行", "stockCode":"000001",
        "holdingText":"持有 300 股，今日可卖 300 股，平均成本 12.08 元",
        "actionText":"达到止损条件，已于 13:54 成交卖出",
        "reasonText":"持仓成本约 12.08 元，止损价约 11.74 元；13:53 价格 11.76 元跌破保护线，下一分钟开盘成交 11.77 元。",
        "statusText":"已成交",
        "resultText":"本次卖出共 300 股，净收益约 -2.8%（已扣费用）",
        "feedback/review":{...},
        "evidenceRef":"…", "technicalDetails":{...}
      }],
      "warnings":[{"level":"info","text":"…","whatToDo":"…"}],
      "evidence":[…]
    }

所有默认文本必须来自 glossary；所有原始枚举（HOLD/SELL/STOP_LOSS/SIMULATED_*/UNFILLED_*/MANUAL）只放 technicalDetails。

## 5. 人类文案映射（必须覆盖）

- 持仓状态：继续持有 / 已止盈 / 已止损 / 时间退出 / 未成交 / 部分成交。
- 未成交：跌停无法卖出 / 可卖出量不足 / 没有下一根分钟行情 / 同一分钟同时触及止盈止损，未成交。
- 执行：已提交 / 已成交 / 部分成交 / 未成交 / 已撤单。
- 原因：收盘时间退出（全天未触及止盈止损）；开盘未触发止盈止损；达到净收益止盈/触发止损。
- T+1：今日买入的股份“今日尚不可卖”，次日可卖；可卖数量与总持仓分别显示。
- review：已复盘 → 显示净盈亏、盈亏率、主要退出原因、MAE/MFE（中文标签并保留数字）；未复盘 → “尚未复盘”。

## 6. 必须明确的历史语义

- 09:30 HOLD 仅是开盘时结论；如果当天存在 1min run，须显示后续评估，不得把 HOLD 误当全天最终。
- 1 分钟评估是 12-18 后的补录结果；若有 UNFILLED/AMBIGUOUS，不得显示“已卖出”。
- exitReason 只能单枚举，混合退出显示“人工/混合退出”并显示 followUpNote；没有原值不编造。
- 订单状态为当前快照，asOf 为 trade_date 截断，非真正历史状态；接口 warning 固定返回，UI 原样中文化呈现。
- 所有“建议”只能用“系统规则判定”，不能写“我建议买/卖”，更不得承诺收益。

## 7. 分页与组装

- GET list：按“需处理/观察/已完成”分组筛选（query 可选 status）；默认 page=1,size=20，最大100，返回 items/page/size/total/totalPages；
- 不预加载所有详情：列表只给摘要；详情接口取本条完整理由与证据；
- 同一父决策 code 可能跨多个 lot：按 decision_id 归组，显示每个决策的具体数量，不把总持仓混为一条；
- 若同一日期多个退出决策导致重叠/未成交，优先最新、去重。

## 8. 测试

- 构造四种 outcome：成交/部分成交/跌停未成交/无下一根 bar；默认字段无英文 code；
- HOLD 项存在 1min 结果时显示后置结果；
- qty_available < qty_total 时，中文清楚说明 T+1；
- asOf 前后不泄漏未来 review；
- 检查不出现 internal enum key；
- 只读 assert：请求前后 trade_order/trade_fill/quant_exit_decision/quant_decision_review 行数一致；
- 用 12-18、12-28、12-29 的历史数据抽检。

## 9. 实施顺序

PHASE3-13 完成后 → 先实现只读 list/detail → 做真实 SIM 样本对照 → 交付契约给前端。不改变已有 API 的字段语义；旧的 raw API 保留。


## 10. 实现注（2026-12-30）

根据真实历史数据可回放性调整：asOf 的持仓/可卖数量取自所选交易日 quant_exit_decision_item.held_qty/available_qty 快照（不用当前 trade_position 回填历史）。列表按该交易日 exit decision（按 parent 去重）分组；detailRef 携带 asOfDate。对平：12-18 14组/78项/32500股，12-28 5组/17项/5600股，12-29 3组/23项/8300股。
