# PHASE3-18 IT服务第二轮：全年 HFQ 指标、评分规则与 241 日信号测试报告

> **文档 ID：** DOC-PHASE3-18-IT-SERVICE-HFQ-RULE-SIGNAL  
> **版本：** v0.1 · 2026-12-30  
> **阶段：** PHASE3-18（第二轮 IT服务，信号与规则数据；SIM-QTEST-03 尚未交易）  
> **状态：** 🧪 指标/规则/信号持久化完成；未下单、未改账户或交易  
> **目标区间：** 2026-01-01～2026-12-29（240 个交易日，首日 2026-01-05，末日 2026-12-29）  
> **上游：** [IT服务行业名录](PHASE3-18-IT-SERVICES-UNIVERSE-DATA-PREP-TEST-REPORT.md) · [5分钟可行性](PHASE3-18-IT-SERVICE-MINUTE-FEASIBILITY-TEST-REPORT.md) · [文档索引](../../INDEX.md)

## 0. 结论

1. 已新建 **`QR-IT-SERV-SCORE-V1-HFQ`**，行业 `SW21-IT-SERV`，SCORE，TopN10，权重与第一轮 HFQ 评分完全相同：趋势强度30 + ROC20 25 + VOL20 20 + AMT20 15 + RSI14 10；规则版本=1，状态=ACTIVE。
2. 复用现有 5 个 HFQ 指标定义，**未新增/修改 `quant_metric` 定义**；`compute-hfq` 对 108 只 eligible 计算 **2025-01-02～2026-12-29 共 483 个交易日**：2025 243 日、2026 240 日，总计 **259,253** 行 `quant_metric_value`（2025 129,705；2026 129,548）。
3. 已持久化 **241** 个 rule_run（2025-12-31 + 2026 全部 240 日）和 **26,028** 条 `quant_rule_result`。每日结果都是 108 只，**每天 triggered=1 恰好 10 只且互不相同**；无缺 run。
4. 信号首日（T 日）：**2025-12-31**，供 2026-01-05 首笔买入；信号末日：**2026-12-29**。
5. 2026 每个交易日都有 HFQ 指标，但不是每日 108 只×5 个都齐：213 日完整（540 行）、22 日缺 301638 的 `TREND_STRENGTH_HFQ`、5 日另缺 301218 的全部 5 指标（当日无日线）。合计缺 52 个值，**没有补造/补 0**，见 §4。
6. 可以进入 Execution Loop：规则、逐日 Top10、阈值和时点依赖均已落库；不得使用“完整历史时点池”或“全勤指标”表述，限制须继续随结果披露。

## 1. 输入与范围

| 项 | 值 |
|---|---|
| 行业 | `SW21-IT-SERV` IT服务Ⅱ，研究快照 `IND-SW2021-20261229-da8ab1b1`（PUBLIC_POC 非官方） |
| eligible | **108**（详见行业名录报告及 `.runtime/phase318/candidates_eligible.json`） |
| 行情 | `market_daily_bar` 后复权 HFQ 四价 × factor；AMT 用原始成交额；`market_daily_bar` 全 2026-01-05～12-29 有日线 |
| 指标窗口 | 2025-01-02（2025 首个交易日）～2026-12-29；2025-01-01 是休市日，不含 |
| 首日信号 | 2025-12-31（使用 2025 及之前可得数据） |
| 末尾信号 | 2026-12-29（T+1 若在 12-30 执行属于下一阶段口径，本轮不执行） |

### 1.1 HFQ 指标定义（复用旧定义，不改）

| metric_code | 公式 | window | min_history | definition_hash |
|---|---|---:|---:|---|
| TREND_STRENGTH_HFQ | close_hfq / MA60_hfq - 1 | 60 | 60 | `30e6c76e889cd7a49e776340980b50b493eff4c5be16850ba4c86b0d2f7b50e5` |
| ROC20_HFQ | close_hfq / close_hfq[t-20] - 1 | 20 | 21 | `8860c00b709f17f7a2c37c5c9abefc8da81a30fa9d2b41e8a8120512d7d5d877` |
| VOL20_HFQ | stdev(daily_return_hfq,20) × sqrt(252) | 20 | 21 | `28d26f6914ab560cda4743e17ac6b9be2ef40d94cfe65a9c9ffc12e7144b9432` |
| AMT20_HFQ | avg(amount,20)，amount 保持原始成交额 | 20 | 20 | `a72abfeaf3b677e35899f14c745bb1b3f3a0e69cd3906c029407f796a6c1f368` |
| RSI14_HFQ | Wilder RSI(14) on close_hfq | 14 | 15 | `a97e60d2c94b29e2918a55de22e3ff78882c848f4c4b45fefbfd99c215b1391c` |

HFQ 四价 = raw OHLC × 截至当日生效的 factor，保留 4 位；amount 不缩放。指标定义与第一轮相同，未修改旧 med/semi 的 `quant_metric` 与 `quant_metric_value`。

## 2. 规则与无未来口径

规则通过 `POST /quant/rules` 写入：

```json
{
  "ruleId": "QR-IT-SERV-SCORE-V1-HFQ",
  "ruleName": "IT服务趋势质量评分（后复权）",
  "ruleType": "SCORE",
  "industryCode": "SW21-IT-SERV",
  "topN": 10,
  "items": [{"metricCode":"TREND_STRENGTH_HFQ","weight":30},{"metricCode":"ROC20_HFQ","weight":25},{"metricCode":"VOL20_HFQ","weight":20},{"metricCode":"AMT20_HFQ","weight":15},{"metricCode":"RSI14_HFQ","weight":10}]
}
```

- `rule_version=1`，`status=ACTIVE`；rule item seq=1..5、权重 30/25/20/15/10。
- 规则定义哈希（canonical JSON、排除 createdAt/updatedAt）：**`ccc8de12de3e637e9a0f6009dacf3bd854d2da6116bf6e8631db576b70b28143`**。
- 同日横截面：每个交易日对 108 只（当日有指标的）在后复权指标上做百分位评分，再按权重汇总；`triggered=1` 为当日 TopN。方向：趋势、动量、流动性 HIGHER；波动 LOWER；RSI14 NEUTRAL（健康分）。
- **无未来引用**：`QuantMetricService.computeHfq(date)` 只取 `market_daily_bar` 的 `date.minusDays(250) .. date` 与截至当日的 factor；`QuantRuleService` 的 HFQ 分支先按同一 tradeDate compute 再读同日 `quant_metric_value` 打分，无后续日期输入。
- 本次计算全部通过 `POST /quant/metrics/compute-hfq?tradeDate=&industryCode=SW21-IT-SERV`（幂等 upsert）与 `POST /quant/rules/QR-IT-SERV-SCORE-V1-HFQ/run?tradeDate=`；没有直接写指标结果或规则结果来绕过 API。

## 3. 指标覆盖结果

| 年度 | 交易日 | `quant_metric_value` 行数 |
|---|---:|---:|
| 2025 | 243 | 129,705 |
| 2026 | **240** | **129,548** |
| 合计 | **483** | **259,253** |

计算日志（逐日 `universeSize/codesWithMetrics/valueRows/codesSkippedNoBar/staleHfqRowsRemoved`）：`.runtime/phase318/rule/metric_compute_log.jsonl`；0 个 API error。2025 的缺口来自 2025 年内新上市/无历史数据的前段，2026 见下。

### 3.1 2026 缺口与不补造处理

| 日期 | 情况 | 处理 |
|---|---|---|
| 2026-01-13～01-19（5 日） | 301218 无 `market_daily_bar`（无行情，非缺值；其他股票有） | 不为该股生成 HFQ；当日 107 只、534 行 |
| 2026-01-05～02-10（27 个交易日） | 301638（2025-11-18 首个日线）尚无 60 日均线历史，只能缺 `TREND_STRENGTH_HFQ` | 不补 0、不造历史；其余 4 指标正常 |

按日计数：**540 行×213 日、539 行×22 日、534 行×5 日**；合计缺 **52** 个指标观测（25 个来自 301218 的 5 个指标、27 个来自 301638 的 TREND）。受影响范围内没有用未来历史/模拟填补。

### 3.2 未改旧值

旧非 IT 股票 HFQ 指标值的 SHA256：计算前后相同，`d3cf645dd45973ad8c7f92738180b68ac304c3cd284203863f94eab184f38464`（403,463 行）。旧规则 runs：`QR-MED-SCORE-V1-HFQ` 397 条、`QR-SEMI-SCORE-V1-HFQ` 397 条，均未变。

## 4. 规则运行与 Top10

- 运行日期：**2025-12-31 + 2026 全部 240 个交易日 = 241**；状态全部 DONE；`quant_rule_result` 共 **26,028** 行（每 run 108 只）。
- 每日 `triggered=1`：**10 只**，10 只 code 互不重复（241/241 日）；`hit_count=10`；无缺 run、无重复 run。
- 平均分：全 universe 均值 52.37；Top10 平均分 **75.14**；`avg_score` 的日均范围 48.62～53.89。
- Top10 完整 CSV：`.runtime/phase318/rule/top10_daily_241dates.csv`（2,410 行，含 tradeDate/runId/rankNo/code/name/score）。

### 4.1 首尾 Top10

| 日期 | Top10（rank 1→10） |
|---|---|
| 2025-12-31（信号首日） | 688568 中科星图、600271 航天信息、300674 宇信科技、688562 航天软件、600850 电科数字、002373 千方科技、688158 优刻得、002657 中科金财、300496 中科创达、301248 杰创智能 |
| 2026-12-29（信号末日） | 300017 网宿科技、600845 宝信软件、000555 神州信息、002649 博彦科技、600536 中国软件、002368 太极股份、600850 电科数字、300674 宇信科技、002657 中科金财、600446 金证股份 |

出现频次最高的 Top10 代码（前 5）：300017（89 日）、301396（81 日）、000938（80 日）、000815（71 日）、300496（66 日）。

### 4.2 Top10 名单换手

换手定义：`1 - |top10_t ∩ top10_{t-1}| / 10`，比较 240 次相邻信号（含 2025-12-31→2026-01-05）：

- 平均 **22.5%**，最小 0%，最大 60%
- 名单完全不变 10 日；名单完全更换（换手 100%）0 日
- 逐日明细：`.runtime/phase318/rule/top10_turnover_daily.json`

## 5. 证据与可复现文件

| 文件 | 内容 |
|---|---|
| `.runtime/phase318/rule/rule_definition.json` | GET 规则的完整 JSON（含 ruleId/items/version/industryCode） |
| `.runtime/phase318/rule/rule_definition_hash.json` | 规则定义哈希与哈希方法 |
| `.runtime/phase318/rule/hfq_metric_definitions.json` | 5 个 HFQ 指标定义（名称、公式、window、hash） |
| `.runtime/phase318/rule/metric_compute_log.jsonl` | 483 个交易日 compute-hfq 返回 |
| `.runtime/phase318/rule/rule_runs_2026.jsonl`、`rule_runs_2026_summary.json` | 240 日 run_id 与 Top10 概览 |
| `.runtime/phase318/rule/first_run_2025-12-31.json` | 2025-12-31 首个 run 完整响应 |
| `.runtime/phase318/rule/top10_daily_241dates.csv` | 241 日、2,410 条 Top10 明细 |
| `.runtime/phase318/rule/coverage_and_turnover_summary.json` | 2026 指标/运行/换手汇总 |
| `.runtime/phase318/rule/it_hfq_rule_evidence_summary.json` | 汇总证据（definition hash、覆盖缺口、旧值基线等） |
| `.runtime/phase318/rule/hfq_metrics_before_nonit.sha256` / `hfq_metrics_after_nonit.sha256` | 旧值未变基线 |

## 6. 限制

1. 行业池为 `SW21-IT-SERV` 当前 801103 的 current-survivor 代理（eligible108），**不是完整 2025-12-31 历史时点行业成员**；仍存在幸存者/前视偏差。历史权重不可得。
2. 规则沿用第一轮 IT服务 HFQ 公式，但 5 分钟执行层与 T+1 交易/退出合同、还有待 Execution Loop 建立；本报告没有下单、没有写 `quant_decision`/`trade_order`/`trade_fill`，也没有改任何账户。
3. 2026 指标不是“每日108只×5全齐”：301218 5 日无日线，301638 27 日无 60 日历史；未填充。其余 213 日为 108×5 全齐。
4. 2025 指标段的数据缺口包含历史不足（尤其2025年11-18才首日上市的301638）与无日线；2025 仅作为指标/信号历史背景，不用于本轮交易评估。
5. 规则引用 108 只 eligible 的**当前**行业成员（未被时间截面重选），这继承了行业池的 current-survivor 偏差；后续评价需一并披露。

## 7. 验收结论

- 新建规则：`QR-IT-SERV-SCORE-V1-HFQ`（v1、ACTIVE、TopN10）
- 指标完成：483交易日 / 259,253行 / 0错误；2026每日有指标，覆盖缺口如上
- 信号：241/241日运行成功、每日10只不同Top；首日 2025-12-31、末日2026-12-29
- 旧值：非IT HFQ 403,463行 hash 前后一致；旧规则 runs 397/397 未变
- **可进入执行 loop**；尚未交易，账户 SIM-QTEST-03 仍为 100,000 现金、0 持仓
