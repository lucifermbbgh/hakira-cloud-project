# PHASE3-12 交易反馈指标与决策经验闭环 — 设计

> **文档 ID：** DOC-PHASE3-12-FEEDBACK-DESIGN
> **版本：** v1.0 · 2026-12-30
> **阶段：** PHASE3-12（用户 2026-12-30 确认阶段完成）
> **状态：** ✅ 阶段完成（用户确认，2026-12-30；已验收范围=分析底座与只读评价；未完成项转 PHASE3-13）
> **维护人：** hakira
> **上游：** [第三期量化研究分析与大数据平台 — 总体设计](QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md) · [三期 B 大数据与实时智能 — 设计](BIG-DATA-REALTIME-INTELLIGENCE-DESIGN.md) · [ROADMAP](../../requirements/ROADMAP.md) · [INDEX](../../INDEX.md)
> **关联：** [PHASE3-06 决策闭环 2.0](PHASE3-06-DECISION-CLOSURE-2.0-DESIGN.md) · [PHASE3-09 评估标准](PHASE3-09-EVALUATION-STANDARD-REPORT-DESIGN.md) · [API 文档](../API-DOCUMENT.md)

---

## 0. 摘要

当前系统已经能记录买入决策、成交、凭证、复盘（`quant_decision_review`）和退出策略结果，但**复盘结果没有回流到下一轮买入决策**。系统每日仍只按 `TREND_STRENGTH / ROC20 / VOL20 / AMT20 / RSI14` 五个行情指标排名选 TopN；它不知道同一只股票最近是否刚刚止损、是否连续亏损、历史上的评分是否真的对应盈利。

本设计提出一个新的**交易反馈指标层（feedback layer）**：把已经闭合的复盘结果按“时点 + 范围 + 窗口”汇总为可复算、可审计、可做 as-of 过滤的指标，先做观察，再通过新版本规则进入触发式闸门或评分式规则。**不直接修改现有 v1 规则。**

当前数据基线：12-01～12-29 有 40 条 BUY 决策、37 条已复盘、3 条未闭合；这 37 条是**样本内回看**，不足以直接训练权重。

## 1. 问题与证据

### 1.1 现有复盘字段

`quant_decision_review` 已有 `review_date`、`buy_amount`、`sell_amount`、`fees`、`gross_pnl`、`net_pnl`、`net_return`、`benchmark_return`、`excess_return`、`mae`、`mfe`、`exit_reason`、`win`、`follow_up`、`detail_json`、`created_at`、`input_digest`。这些已经足够作为反馈指标的原始事实，但当前只在决策详情/统计页展示；`QuantDecisionService` 的 BUY 生成与 `QuantRuleService` 的评分不读取复盘。

### 1.2 两个反例

- **600285 羚锐制药**：12 月 20 次进入医药 SCORE Top10，已实现净盈利 +562.10，期末合计 +547.60。主要高分来自趋势强度（12-28 为行业百分位 98.1%）和 ROC20（96.8%）。这说明它被买的主要理由是价格趋势，不是公司基本面。
- **002948 青岛银行**：18 次进入银行 Top10，累计已实现净亏 -442.13。它在 12-28 分数降到 57.21、排名 17，才跌出 Top10；在此之前，系统**不知道**它上一轮已经亏损，也没有连续亏损/冷却/降权机制。12-25 仍排第 8 并再次触发买入。

这不是“某个因子参数没调好”，而是缺少一条**交易结果反馈路径**。

### 1.3 目标与非目标

**目标：**

1. 以现有 review 为事实源，生成按日可复算的反馈指标；
2. 指标保留 as-of 截止时间、输入版本、样本量和来源 review；
3. 以新规则版本做触发式/评分式验证，不影响现有 v1；
4. 先给用户提供“某只股票/行业/规则的累计经验”证据，再决定是否进入生产。

**非目标：**

- 不直接把 29 天盈亏回填成生产权重；
- 不修改已产出的 `quant_rule` v1 或历史决策；
- 不做自动调参、自动改账、自动下单；
- 不把“复盘未闭合”的浮动盈亏伪造成已实现复盘；
- 不把回补时才生成的复盘当作当日已经可见的信息。

## 2. 总体结构

```text
成交/决策/复盘事实（不可变）
      │  review_date / decision_id / exitReason / netPnl ...
      ▼
反馈指标构建（按交易日、范围、窗口，as-of 截止）
      │  STOCK / INDUSTRY / RULE / ACCOUNT
      ▼
quant_feedback_daily  +  发布到 quant_metric_value（FB_* 只读指标）
      │
      ├─→ 观察与校验 API / 前端证据
      └─→ 新规则版本（闸门/评分）；不能改原 v1
             │
             ▼
         下一期 BUY 决策 → 交易 → 再复盘
```

**时间语义：** 决策日 T 的买前评分只能看到 T 前完整收盘且已完成的复盘。定义 `available_from = review_date + 下一可交易日`（研究回放），或 `review.created_at` 后下一交易日（前瞻运行）。两者不能混用。

## 3. 反馈指标口径

### 3.1 范围与窗口

- 范围（scope）：`STOCK`（按 code）、`INDUSTRY`（按行业）、`RULE`（按 rule_id/version）、`ACCOUNT`（账户）。
- 窗口：固定 `1/5/20/60` 个交易日；另保留 `ALL` 全期。
- 每个输出必须是 `(as_of_date, scope_type, scope_id, window_days)` 唯一一行；没有样本时为 0/NULL，不得用 0 伪装成“胜率”。

### 3.2 建议首版指标

| 指标编码（提案） | 定义 | 主要用途 |
|---|---|---|
| `FB_REVIEW_COUNT_20D` | 20 交易日内已闭合 review 数 | 样本量、置信度 |
| `FB_WIN_RATE_20D` | 上述 review 中 win=1 的占比 | 胜率 |
| `FB_NET_PNL_20D` | 上述 review 的 Δnet_pnl 合计 | 累计经验盈利 |
| `FB_NET_RETURN_20D` | 净盈亏 ÷ 对应买入金额（按 review 合计） | 盈利率、规模无关比较 |
| `FB_PROFIT_FACTOR_20D` | 盈利和 ÷ 亏损绝对值 | 盈亏特征；样本不足返回 NULL |
| `FB_AVG_WIN_20D` / `FB_AVG_LOSS_20D` | 平均单次盈/亏 | 检查收益是否靠少数大赢 |
| `FB_LOSS_STREAK` | 最近连续净亏 review 次数 | 触发式冷却 |
| `FB_STOP_LOSS_COUNT_20D` | exit_reason=STOP_LOSS 的次数 | 止损密集度 |
| `FB_PCT_STOPPED_20D` | STOP_LOSS 次数 ÷ 已复盘数 | 止损率 |
| `FB_DAYS_SINCE_LAST_LOSS` | 最近一次亏损 review 距 as-of 的交易日数 | 冷却衰减 |
| `FB_AVG_HOLDING_DAYS_20D` | 买入到最终卖出的日历/交易日 | 持仓质量 |
| `FB_FILL_RATE_20D` | 已成交数量 ÷ 计划数量 | 执行质量（与行情分开） |
| `FB_MAE_P50_20D` / `FB_MFE_P50_20D` | review 中 MAE/MFE 中位数 | 风险路径，不只事后 PnL |
| `FB_EXCESS_RETURN_20D` | 超额收益均值 | 相对基准是否有效 |
| `FB_INDUSTRY_NET_PNL_20D` | 行业级滚动已实现净盈亏 | 行业预算/行业闸门 |
| `FB_RULE_NET_PNL_20D` | 规则级滚动业绩 | 规则版本的晋级/降级 |

此表是首版建议；每次只允许少量指标进入规则，其余先观察。所有“已实现”指标只汇总已闭合 review；未闭合持仓只用独立的 unrealized 字段标注，不混入 review 成功率。

### 3.3 关键定义

- **win**：review 的 `net_pnl > 0` 才算 win；不是“卖出成交价高于成本价”这么粗；
- **净盈亏**：沿用 review 的 `net_pnl = gross_pnl - fees`；fees 口径必须固定；
- **盈利金额比例**：`net_pnl / buy_amount`，不使用价格涨跌率替代；
- **连续亏损**：按该 scope 的 `review_date` 顺序，最近连续 `win=0` 的次数；同一 review 不重复计；
- **窗口窗口**：按交易日历计算 20 个交易日，不按自然日；
- **样本不足**：样本小于阈值时，不计算可触发规则的最终指标，或强制置 NULL 并记录 `sample_status=INSUFFICIENT`。

## 4. 数据模型（提案）

### 4.1 新表 `quant_feedback_daily`

| 字段 | 说明 |
|---|---|
| as_of_date | 指标可见日期（决策 T 用 T-1 已收盘） |
| scope_type / scope_id | STOCK: code；INDUSTRY: industry_code；RULE: rule_id；ACCOUNT: accountId |
| window_days | 1/5/20/60/0(ALL) |
| metric_code | 反馈指标编码 |
| value | 数值；NULL 表示无有效值 |
| sample_count / win_count / review_count | 样本量 |
| from_date / to_date | 实际覆盖 review 的 review_date 范围 |
| source_digest | 输入 review_id 列表或摘要的哈希 |
| computed_at / computed_by | 构建时间与任务 |
| data_version | FEEDBACK_V1 等 |

主键建议：`(as_of_date, scope_type, scope_id, window_days, metric_code)`。

同时提供一张**只有审计所需的最小证据**视图：每个值可以回到 `review_id / decision_id / review_date / input_digest`。不复制个人敏感数据。

### 4.2 与既有指标/规则的关系

- 复用 `quant_metric` 目录登记 `FB_*` 指标元数据，并通过既有 `quant_metric_value` 发布“决策日可读”的样本（可选），这样现有 Rule Engine 不用改读库协议；
- 但 `quant_feedback_daily` 是源表，规则只能读取已发布、带 as-of 的日期；不能直接读 `quant_decision_review` 全表（避免未来泄漏）；
- 反馈指标属于**新 metric 家族**，不得覆盖原五个价格指标；
- 新规则必须带新版本（如 `QR-MED-SCORE-V2-FEEDBACK`），并保存 `feedback_profile_version`。

### 4.3 时间与回放字段（必须处理）

当前 37 条 review 的 `created_at` 是 12-29 回补时生成，而 `review_date` 是最后卖出日。因此：

1. 本文的“回放研究”可以用 `review_date` 把已闭合结果当作当日后可用的假设；必须标注 `BACKFILL_REPLAY`；
2. 前瞻运行必须记录 `available_from`，只能用实际 review 完成后下一交易日的数据；
3. 任何“今天跑回测结果很好”的因子，不能冒充当时已有因子，除非有逐日原始快照和 `input_digest` 证明。

## 5. 如何进入规则

### 5.1 阶段 A：只观察（必须先做）

- 每天产 `quant_feedback_daily`；
- 新增只读 API；
- 历史回放显示指标覆盖率、样本量、分布；
- **不改**任何 BUY 评分、阈值、交易规则。

### 5.2 阶段 B：触发式闸门

建议把反馈闸门放在候选产生后、`quant_decision_item` 固化前：

- `FB_LOSS_STREAK >= N` 或 `FB_STOP_LOSS_COUNT_20D >= M` → 标的进入 `COOLDOWN`，下一 N 个交易日内 `orderable=false`；
- `FB_NET_PNL_20D <= -X`（按相对买入成本而非绝对元）→ 降级为观察；
- 行业级 `FB_INDUSTRY_NET_PNL_20D` 连续为负 → 降低该行业当日预算；
- 冷却只作用于**新 BUY**，不阻止已持仓的风险退出。

闸门必须是独立规则/独立策略开关，不能直接改现版 v1；每次触发要写原因、阈值和 feedback 样本日期。

### 5.3 阶段 C：评分式

- 现有 5 指标总分保留为 `score_v1`；新增 `feedback_score` 作为较小权重的独立分项，或作为不超过 X 分的 penalty；
- 公式与权重先不冻结，必须用滚动样本外验证；首版可只做阈值减分而非复杂权重；
- 不允许使用“本次交易结果”回算本次评分；所有输入日期必须早于决策日。

### 5.4 选择原则

**先用闸门，后做评分。** 闸门更可解释、可审计；评分要证明增量信息，不是把过去亏损简单当成预测因子。

## 6. 验证与抗过拟合

1. **同一 as-of 重放**：同一个 as-of 重算两次必须完全一致；输入 review_id 可回链；
2. **时间切分**：按时间做训练/验证，严格比决策日晚；不能用未来样本倒灌；
3. **预登记**：每个反馈指标、窗口、阈值、方向先登记假设，再跑历史；
4. **样本门槛**：样本不足时展示“样本不足”，不展示胜率；低样本权重需平滑；
5. **对照**：与不加反馈的 v1 在同一批可交易区间对比：净收益、胜率、最大回撤、换手、集中度；
6. **前瞻观察**：至少一段 NEW 的逐日前瞻样本（非本次回补）通过后，才进入正式评分；
7. **防止反馈自锁**：冷却期有限；不要让一次亏损永久改权重；避免因自己被降分而永远没有新样本；
8. **多重比较**：只从少数先验假设里选，记录被否决的尝试。

当前 29 天 / 37 条复盘样本只够用来检查链路与数据；**不足以确认任何因子权重的有效性**。


## 6A. 与成熟评价框架的整合（v0.2 新增）

这次不再另外发明一套“评价体系”，而是把公开成熟方法映射到我们已有的 R1/R2/R3：能复用的先用，缺的再补。

### 6A.1 已存在、直接复用

| 已有能力 | 现有出处 | 反馈层怎么用 |
|---|---|---|
| IC / RankIC、分层 Q1..Qq、多 horizon 衰减、因子相关性 | PHASE3-08 的 `quant_factor_validation` / `quant_factor_correlation` | 把 `FB_*` 当作新的 factor panel，调用既有验证；**不另写一套 IC 公式**。只有通过验证的反馈特征才允许进入规则 |
| 固定基准、逐周期 benchmarkReturn / excessReturn、样本状态、n、warnings | PHASE3-09 评估规范 | 继续用预登记 benchmark；不允许用 review 中硬编码 000300 的值代替。反馈评价与正式评估分开 |
| 决策、成交、费用、review、MAE/MFE、netReturn | PHASE3-06 / trade | 作为 feedback 的唯一事实来源；不复制、不手改；所有汇总按 `review_date/as_of` 可回链 |

因此：**IC/RankIC/分层/衰减不是本次新造，而是把既有 R2 验证框架接到反馈因子上。**

### 6A.2 业绩风险与资金口径（补 PHASE3-09 v1 的缺口）

PHASE3-09 v1 明确不支持 Sharpe、Sortino、Calmar、年化收益、IR、t 值/置信区间。建议新增一个独立的“评估 v2”仅做展示/评价，不改其 v1 冻结集合：

- 收益：**时间加权收益率 TWR**（账户有 12-01 前 1.9M 注入，不能直接拿期末权益除初始资金）、年化收益；
- 风险调整：Sharpe、Sortino、Calmar、信息比率 IR、最大回撤及回撤持续时长；
- 收益/回撤要注明样本长度；短样本年化收益只能标为“年化换算，不可当预测”。

### 6A.3 Brinson 归因（区分行业配置与选股）

借用 Brinson 归因，将组合相对基准的超额收益拆成：**配置（allocation）、选股（selection）、交互（interaction）**。

- 两行业问题要回答：赚的钱是“超配医药”还是“医药内部选股好”；不能用行业盈亏简单相加替代。
- 需要连续、时点的行业权重与行业基准；当前只有行业等权可作内部参照时必须标 `INTERNAL_EW`，不称官方基准。
- 反馈层先在 STOCK/INDUSTRY 上暴露，Brinson 只作为评估输出，不直接变成买入评分。

### 6A.4 因子评价（借鉴 Qlib / Alphalens，不复制代码）

Qlib 和 Alphalens 的公开做法适合把“交易结果反馈”当 alpha 因子来验证：

- **IC / RankIC / ICIR**：反馈分数是否能预测未来收益；逐日横截面相关，不能用全期一个汇总值；
- **分层收益**：按反馈分数分组，比较 Q1..Qq 的 forward return，并计算 top-bottom；
- **Turnover / 衰减**：反馈分数变化导致多频繁换仓；roll window 的衰减；
- **信号覆盖**：每个日期有 feedback 的股票数，样本不足显式置空；
- **样本外**：只能把 T-1 的反馈分数映射到 T 的 forward return，绝不能用 T 的结果回算 T 的因子。

这些评价直接走已有的 `FactorValidation` 管道。首版建议只尝试 3 个候选反馈因子：`FB_LOSS_STREAK`、`FB_WIN_RATE_20D`、`FB_NET_PNL_20D`；`FB_STOP_LOSS_COUNT_20D` 作为预警，不直接做打分。

### 6A.5 多重检验与回测过拟合

参考 Harvey, Liu & Zhu (2016) 与 Bailey & López de Prado (2014) 的 Deflated Sharpe Ratio：

- 记录**试过多少种窗口/阈值/权重**，不能只报最好的一组；
- 因子晋级门槛包含多重比较/Deflated Sharpe/PBO（建议）；
- 没有预登记的新规则只允许 shadow，不允许进生产 BUY；
- 样本量不足（例如每层 <20 个已闭合 review，或回看交易日不足）就显示 INSUFFICIENT，不产出可执行结论。

### 6A.6 交易执行质量（TCA）

借鉴 implementation shortfall（Perold 1988）思想，补执行层：

- 滑点 = 实际成交价 vs 决策当时可见价/开盘参考价（按 side 符号定义）；
- 成交率、部分成交剩余、未成交原因、机会成本；
- 换手率、容量与行业集中度；
- TCA 只反映“执行好不好”，不能混进“选股 alpha”的胜率。

### 6A.7 推荐调整后的五层评价

1. **事实层**：decision、order、fill、review、voucher（不可变）；
2. **反馈指标层**：`quant_feedback_daily` 的 `FB_*`（作为候选因子）；
3. **因子验证层**：复用 IC/RankIC/分层/衰减/相关性；
4. **组合评价/归因层**：TWR、Sharpe/Sortino/Calmar/IR、回撤、Brinson 归因；
5. **统计与晋级门禁**：样本量、置信区间、DSR/PBO、多重检验、样本外、影子运行。

### 6A.8 实施优先级（仍为提案）

- 必做且改动小：把 `FB_*` 接到既有 `FactorValidation`；补 TWR；补评价 v2（Sharpe/Sortino/Calmar/IR）；
- 必做但需要数据：Brinson 归因（需要时点行业权重与行业基准）；
- 后置：DSR/PBO、完整 TCA、容量模型；这些先作为评价报告，不进入当前 v1 规则。

### 6A.9 参考来源

- [CFA Institute — GIPS 2020 概览](https://www.cfainstitute.org/insights/professional-learning/refresher-readings/2026/overview-of-the-global-investment-performance-standards)
- [CFA Institute — Performance Attribution（Brinson 归因综述）](https://rpc.cfainstitute.org/-/media/documents/book/rf-lit-review/2019/rflr-performance-attribution.pdf)
- [Alphalens](https://pypi.org/project/alphalens/0.1.2/) · [Microsoft Qlib 文档](https://qlib.readthedocs.io/en/latest/)
- [Harvey, Liu & Zhu (2016) — … and the Cross-Section of Expected Returns](https://academic.oup.com/rfs/article-abstract/29/1/5/1843824?login=false)
- [Bailey & López de Prado — The Deflated Sharpe Ratio](https://development.semanticscholar.org/paper/The-Deflated-Sharpe-Ratio%3a-Correcting-for-Selection-Bailey-Prado/950f37470615dc6ae6e1f45f735408af11c48251)
- 实现落差（Implementation Shortfall）为 Perold (1988) 提出的交易成本分析框架；本设计只借用概念，不引入新的交易算法。

上述来源用于方法与验收口径参考；不代表我们已经引入这些项目的代码、数据或许可。

## 7. 拟增 API（未实现）

- `GET /quant/feedback/summary?scopeType=STOCK&scopeId=600285&asOf=2026-12-28&window=20`：指标值 + sample_count + 覆盖日期 + 来源摘要；
- `GET /quant/feedback/reviews?scopeType=STOCK&scopeId=...&from=&to=`：构成指标的 review 列表（可审计）；
- `POST /quant/feedback/rebuild?asOf=YYYY-MM-DD`：受权限保护的重算（幂等，不写回规则）；
- 规则预览接口必须返回 `feedbackAsOf`、`feedbackProfileVersion` 与每个被闸门/评分引用的输入值。

## 8. 实施顺序（提案，须用户确认）

1. 把本设计审批为阶段/议题，决定是否进入 ROADMAP；
2. **反馈指标表 + 回填器**：先只用已闭合 review，生成 3 个 scope 的最小集合（STOCK / INDUSTRY / RULE）；
3. 只读 API + 展示：显示“某股最近 20 日复盘表现/胜率/连续亏损/止损次数”；
4. 评估报告：检验覆盖率、泄漏、样本量、与 v1 业绩的差异；
5. 新规则版本做 BACKFILL 影子运行，不起真实成交；
6. 通过验收后才允许进入新 BUY 决策。

### 验收门槛（提案）

- 指标数可追溯到 review，且汇总值与 SQL 复算一致；
- 任一 as-of 输出不使用该时点之后的数据；
- 无样本不显示为 0% 胜率；
- 原 v1 规则、历史决策、历史成交、凭证和链均不被改写；
- 回放结果、样本量和限制在报告中明示。

## 9. 风险与待决策问题

- 反馈指标到底进入**入场**还是**仓位**？本提案先只作用于入场闸门/评分；
- 指标窗口取 5/20/60 还是按 review 次数？建议先做交易日窗口，review 次数作为样本量；
- 是否允许行业级反馈影响预算/单票上限？需要用户定；
- 回补 review 只可做“研究回放”，不可冒充当时可见；正式前瞻需要新交易样本；
- 新增 `PHASE3-12` 是否进入 ROADMAP？在用户确认前本文只是设计草案，不改变既定三期范围。

## 12. 2026-12-30 用户验收与移交

用户 2026-12-30 确认 PHASE3-12 已交付的分析底座算完成。以下未完成项转入 [PHASE3-13 人类决策评价体系与人机双视图](PHASE3-13-HUMAN-DECISION-EVALUATION-DESIGN.md)：术语中文化、三阶段人类评价、人类 Brief / View Model、按决策任务的信息架构、决策报告消费反馈经验、可信度标签与验收场景。
