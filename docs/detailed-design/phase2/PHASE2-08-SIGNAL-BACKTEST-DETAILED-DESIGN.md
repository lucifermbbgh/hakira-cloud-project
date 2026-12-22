# PHASE2-08 信号与策略回测 — 详细设计

> **版本：** v1.0 · 2026-12-22
> **阶段：** PHASE2-08
> **状态：** ✅ 开发/测试完成（待验收）
> **上游：** [设计文档](../../design/phase2/PHASE2-08-SIGNAL-BACKTEST-DESIGN.md)

---

## 一、代码结构（trade-sim/）

| 文件 | 关键内容 |
|------|---------|
| `indicators.py` | `sma(values, n)`、`momentum(values, n)`（最新/ n 期前−1）、`rsi(values, n=14)`、`highest/lowest(values, n)`（不含最新） |
| `strategies.py` | `DEFAULT_PARAMS`、`STRATEGY_LABELS`、`build_strategy(name, codes, benchmark_bars, params)` → `(strategy, state)`；`_make_etf_momentum/_make_ma_cross/_make_rsi_reversal`；`_submit_targets`（目标权重→先卖后买市价单，含最小调仓额 band）；`_bars_until`（≤ day） |
| `backtest.py` | `CollectEmitter`（收集事件与 DAY_SETTLED）、`round_trips(fills)`（卖出盈亏归因）、`max_drawdown`、`compute_summary`、`write_products` |
| `run_strategy.py` | CLI：加载行情/基准、确定交易日窗口、逐策略运行、现金恒等式校验、输出对比与最新决策 |
| `render_chart.py` | 读取 `equity_compare.csv` + `comparison.json`，Pillow 绘制净值曲线 PNG（字体优先级：STHeiti Medium → STHeiti Light → Hiragino Sans GB → Arial Unicode） |
| `test_signals.py` | 指标、防未来函数、盈亏/回撤、默认参数 4 组单测 |
| `market_data.py` | 新增 `fetch_index_bars(base_url, code, start, end)`（`/market/index/bars`） |

## 二、回测流程

1. `run_strategy.py` 解析 `--strategy`（单策略或 all）、`--days`（默认 120）、`--codes`、`--benchmark`（默认 000300）、参数覆盖；
2. 计算 `probe_start = today − (days×2 + 60) 天`；拉取所需标的的 `market_instrument`、日线（含预热）与基准指数日线；
3. 交易日窗口 = 全部标的日线日期的并集，取最后 `--days` 个；基准收盘按日期对齐（缺失前值填充）；
4. 对每个策略：`build_strategy()` 生成回调与 state（含决策日志）；`Account("SIM-STRAT", 初始资金)`；`CollectEmitter`；`Simulator(account, instruments, bars, emitter, participation_rate)`；`sim.run(strategy, days)`；
5. 校验：`现金 = 初始资金 − Σ买入金额 + Σ卖出金额 − Σ费用`（差额必须为 0，否则报错退出；权益由模拟器 DAY_SETTLED 记录）；
6. `compute_summary(...)` 生成绩效；`write_products(...)` 写 `out-strategy/<strategy>/`；
7. 汇总：`comparison.json`（窗口、latest、各策略 summary）、`comparison.csv`（关键指标行）、`equity_compare.csv`（日期 + 各策略净值 + 基准净值，归一化 100）；
8. 可选：用带 Pillow 的 Python 运行 `render_chart.py --dir out-strategy` 生成 `equity_curve.png`。

## 三、策略实现细节

### 3.1 ETF 动量轮动（etf_momentum）

- 状态：`step`（第几个交易日）、`last_rebalance`（上次调仓 step）、`decisions`；
- 每日：对每个持仓计算 `pnl = 收盘价/成本价 − 1`；`pnl ≤ −stop_loss`（6%）或 `pnl ≥ take_profit`（20%）→ 加入 `exit_codes`；
- 调仓日（首次或 `step − last_rebalance ≥ rebalance_days`）：
  - 大盘风控：`benchmark_bars` 中 `trade_date ≤ day` 的收盘序列取 MA60；最新收盘 < MA60 → `risk_off=true`；
  - 候选：对每只 ETF（`closes ≤ day`）：20 日动量>0 且收盘>MA60；按动量降序，排除当日 `exit_codes`，取前 `top_n`（3）；若 `risk_off` 则空仓；
  - 目标权重 = 0.95 / 选中的数量（等权）；调用 `_submit_targets`：`desiredQty = floor(权益×权重/价格/每手)×每手`；卖出所有持仓中超过目标的部分（目标为 0 的清仓必做），买入不足部分（先卖后买）；
  - 最小调仓额：非清仓的调仓若金额 < 1% × 权益则跳过（`min_trade_ratio=0.01`），减少无意义小额单与换手；
- 非调仓日：仅对 `exit_codes` 提交清仓卖单；
- 决策日志：`rebalance_signal`（risk_off、benchmark_close、benchmark_ma、selected[{code,momentum}]、weight）、`orders`（下单明细与目标）、`exit`。

### 3.2 双均线趋势（ma_cross）

- 标的 `codes[0]`（默认 510300）；`closes ≤ day` 至少 `long+1` 根；
- `cross_up = sma_short(prev) ≤ sma_long(prev) 且 sma_short(now) > sma_long(now) 且 close > sma_long(now)`；`cross_down = 前值 short≥long 且 now short<long`；
- 持仓时：−6% 止损或 `cross_down` → 全部卖出；空仓时：`cross_up` → 以 95% 权益按整手买入；
- 决策日志：`buy`（golden_cross、均线值、close）、`sell`（death_cross/stop_loss、均线值）。

### 3.3 RSI 超卖反转（rsi_reversal）

- 标的 510300；RSI(14)（`≤ day`）；空仓且 RSI ≤ 35 → 95% 权益整手买入；持仓且 RSI ≥ 65 或 −8% 止损 → 清仓；
- 决策日志：`buy`（rsi_oversold）、`sell`（rsi_overbought/stop_loss）。

## 四、执行与撮合口径（复用 trade_sim）

- 策略在每日收盘后（`DAY_SETTLED` 之前）调用；下单用 `sim.new_order(code, side, qty, now, order_type="MARKET")`；
- 下一交易日：`_settle_pending` 按 pending 顺序撮合；市价单成交价=当日开盘价；先卖后买订单顺序保证卖出回款先到账；
- T+1（`Account.apply_buy` 不加 available，日终 unlock）；整手；费用（FeeEngine）；成交量参与率（`Simulator.participation_rate`，默认 0.10）；涨跌停校验（preClose×price_limit_pct）；停牌（无 bar）挂单保留；
- 小瑕疵：订单为 MARKET 且无 `DAY` 过期，遇到停牌可能保留到复牌；对结果影响有限（ETF 极少停牌）。

## 五、绩效统计口径（backtest.py）

- 日收益序列：首日为 `权益_1/初始资金 − 1`，其后为 `权益_i/权益_{i−1} − 1`；
- `volatility = std(日收益) × √252`（样本标准差 n−1）；`sharpe = mean/std × √252`；
- `max_drawdown`：以初始资金为起点、逐日更新峰值；返回最大回撤、峰值日、谷底日；
- 年化：`(期末权益/初始资金)^(252/交易日数) − 1`；Calmar = 年化/|最大回撤|；
- 基准：`benchmark_closes`（与交易日对齐）；基准总收益 `末/首 − 1`；基准最大回撤同理；
- 卖出归因 `round_trips`：维护每标的持有数量与成本金额；卖出时 `cost_basis = 成本金额×卖出数量/持有数量`（2 位四舍五入），`pnl = 卖出金额 − cost_basis − 卖出费用`；买入费用不摊入单笔，但计入 `fees_total`；
- 换手 = Σ成交金额/日均权益；暴露 = mean((权益−现金)/权益)；未完成/被拒订单单独统计。

## 六、CLI 与输出

| 参数 | 默认 | 说明 |
|------|------|------|
| `--strategy` | etf_momentum | etf_momentum / ma_cross / rsi_reversal / all |
| `--days` | 120 | 回测交易日数（不含预热） |
| `--codes` | 按策略 | etf_momentum 默认 10 只 ETF；其余默认 510300 |
| `--benchmark` | 000300 | 基准指数 |
| `--cash` | 200000 | 初始资金 |
| `--participation-rate` | 0.10 | 日成交量参与率 |
| `--out` | out-strategy | 输出根目录 |
| `--top-n` / `--momentum-days` / `--rebalance-days` | 3 / 20 / 5 | 动量策略参数 |
| `--ma-short` / `--ma-long` | 10 / 30（ma_cross）；60（动量 ma_days） | 均线参数 |
| `--rsi-n` / `--buy-below` / `--sell-above` | 14 / 35 / 65 | RSI 策略参数 |
| `--stop-loss` / `--take-profit` | 按策略 | 覆盖止损/止盈阈值（小数） |
| `--no-market-filter` | 关 | 关闭动量策略的大盘 MA 过滤 |

**输出文件**：

| 文件 | 内容 |
|------|------|
| `summary.json` | 策略/参数/窗口/收益/基准/超额/回撤/Sharpe/Calmar/暴露/换手/费用/成交/胜率/盈亏比/期末持仓/最近 10 条决策 |
| `equity.csv` | date, equity, cash, strategy_nav, benchmark_nav, benchmark_close, exposure |
| `fills.csv` | 全部成交（fill_id/order_id/日期/时间/代码/方向/价格/数量/金额/费用） |
| `realized_trades.csv` | 卖出归因（date/code/qty/price/amount/fee/cost_basis/pnl） |
| `decisions.csv` | date/event/detail(JSON)：rebalance_signal / orders / exit / buy / sell |
| `events.jsonl` | 模拟器事件（ORDER_CREATED/ORDER_FILLED/ORDER_REJECTED/DAY_SETTLED 等） |
| `comparison.json` / `comparison.csv` | 本次运行各策略汇总对比 + latest（最新决策） |
| `equity_compare.csv` | 各策略与基准归一化净值序列（图表数据源） |

## 七、图表渲染

- `render_chart.py --dir out-strategy [--out out-strategy/equity_curve.png]`；读取 `equity_compare.csv` 与 `comparison.json`；
- 画布 1440×820、白底、4 条线（策略 + 基准）、图例含各策略总收益与最大回撤、日期刻度、来源与免责声明脚注；
- 依赖 Pillow（工作区 bundled Python 自带）；**回测引擎本身不依赖 Pillow**。

## 八、测试计划

| 用例 | 方法 |
|------|------|
| 指标 | `test_signals.py`：SMA/动量/RSI/区间高低点 |
| 防未来函数 | `_bars_until` 只返回 `trade_date ≤ day`；增量未来数据不影响当日可见性 |
| 盈亏与回撤 | 买入 1000 元+费用 5、卖出 1100−5 → +95；回撤 120→90 = −25% |
| 默认参数 | 动量 MA60/Top3/周度；均线 10/30；RSI 14/35/65 |
| 回测恒等式 | 3 策略每次运行现金恒等式差额 0、被拒 0、未处理 0 |
| 真实回测 | `--strategy all --days 120` 与 `--days 500`：结果写入测试报告 |
| 回归 | `test_rules.py` 9/9、`run_demo.py` 118 笔、`run_real.py` 25 笔、`smoke_accounting.py`、`doc-lint` |

## 九、扩展点

- 策略：新增行情指标/因子→在 `strategies.py` 注册 + 默认参数；
- 分钟级：`market_data.fetch_minute_bars` 已有，Simulator 支持多时间片；需在策略回调中引入盘中决策钩子（当前回调每日一次）；
- 执行层：`events.jsonl` 可经 `replay.py` 回放到 Java（风控试算/组合/记账）；
- 研究：滚动窗口评估、参数敏感性脚本、基准替换（510300/000905）、交易成本参数化。

## 十、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：指标/3 策略/回测 CLI/绩效口径/输出/图表/测试计划 |