# trade-sim — A股模拟交易器 / 策略回测（PHASE2-01 / PHASE2-08）

> 目标：产出**结构化成交事件**供账簿记账与对账（PHASE2-01）；并在真实行情上做**信号→策略→模拟执行→绩效评估**的研究回测（PHASE2-08）。只负责"成交是否合理 + 策略决策研究"，不碰会计。

## 目录

| 文件 | 说明 |
|------|------|
| `trade_sim.py` | 核心：标的/账户/持仓/费用/撮合（市价+限价、部分成交、撤单、多 K 线）/事件 |
| `market_data.py` | 真实行情源：读 trade 服务 `/market/**`（标的、日线、分钟线、指数日线；纯标准库） |
| `run_demo.py` | 合成行情演示/回归：60 个交易日、118 笔成交、恒等式校验 |
| `run_real.py` | 真实行情回放：默认最近 **7 个交易日**、日线（`--interval minute` 为 5 分钟线） |
| `test_rules.py` | 模拟器规则单测 9 组：T+1、最小单位、涨跌停、费用、限价、部分成交、撤单、DAY 单、停牌 |
| `indicators.py` | 技术指标（纯标准库）：SMA、动量、RSI、区间高低点 |
| `strategies.py` | 策略与决策：ETF 动量轮动、双均线趋势、RSI 超卖反转（只读 ≤ 当日数据，次日开盘成交） |
| `backtest.py` | 回测统计与产物：绩效指标、卖出盈亏归因、writer |
| `run_strategy.py` | 策略回测入口（真实行情；默认最近 120 个交易日） |
| `render_chart.py` | 净值曲线 PNG 渲染（可选，需要 Pillow；回测引擎本身纯标准库） |
| `test_signals.py` | 指标/回测口径/防未来函数单测（4 组） |
| `run_paper.py` | PHASE2-09 模拟盘执行闭环：策略→风控试算→成交入账→凭证/对账→存证（backfill / daily） |
| `test_paper.py` | 模拟盘执行闭环单测（3 组） |
| `out/`、`out-real/`、`out-strategy*/`、`out-paper*/` | 运行产物（已 gitignore） |

## 运行

```bash
cd trade-sim
# 模拟器 / 回放（PHASE2-01）
python3 run_demo.py        # 合成行情 60 日 → out/（回归用）
python3 test_rules.py      # 9 项规则校验
python3 run_real.py        # 真实行情：最近 7 个交易日、日线 → out-real/
python3 run_real.py --interval minute --days 5
python3 review.py --dir out-real
python3 replay.py --events out-real/events.jsonl   # 回放到 trade 记账服务（POST /trade/fills）
# 策略回测（PHASE2-08）
python3 test_signals.py                          # 指标/回测口径单测
python3 run_strategy.py                          # 默认 ETF 动量轮动，最近 120 个交易日 → out-strategy/
python3 run_strategy.py --strategy all --days 120 # 三个策略 + 沪深300 基准对比
python3 run_strategy.py --strategy all --days 500 --out out-strategy-500d
# 模拟盘执行闭环（PHASE2-09，需 trade 9040 / entry 9020 在线）
python3 run_paper.py backfill --days 120            # 历史窗口逐日执行 → 真实 Java 入账/对账/存证
python3 run_paper.py backfill --days 120 --dry-run  # 影子账户干跑（不写 Java）
python3 run_paper.py daily                           # 每日运行（state.json 幂等）
python3 test_paper.py
```

真实行情回放/回测前需先启动 trade 服务（9040）且行情已采集（`scripts/market-collect-daily.sh`），默认直连 `http://localhost:9040`（dev 免 JWT）。

## 策略回测（PHASE2-08）

| 策略 | 规则（收盘后决策，次日开盘成交） |
|------|----------------------------------------|
| `etf_momentum`（默认） | 10 只宽基/风格 ETF；每 5 个交易日按 20 日动量排序，选前 3 名等权（95% 仓位）；要求 ETF 收盘>MA60 且动量>0；沪深300 收盘<MA60 时空仓；持仓每日检查 −6% 止损 / +20% 止盈；≤1% 权益的小额调仓跳过 |
| `ma_cross` | 510300（沪深300ETF）：MA10 上穿 MA30 且收盘>MA30 → 95% 买入；死叉 → 清仓；−6% 止损 |
| `rsi_reversal` | 510300：RSI(14) ≤35 → 95% 买入；≥65 → 卖出；−8% 止损 |

约束：T+1、100 股/份整手、真实费用（ETF 免印花税/过户费、佣金万 2.5 最低 5 元）、成交量参与率 10%、涨跌停校验、停牌不交易；策略只使用 `trade_date ≤ 当日` 的行情（防未来函数）。

输出（`out-strategy/<strategy>/`）：`summary.json`、`equity.csv`、`fills.csv`、`realized_trades.csv`、`decisions.csv`（每日信号/决策/订单）、`events.jsonl`；顶层 `comparison.json`、`comparison.csv`、`equity_compare.csv`；可选 `equity_curve.png`（用带 Pillow 的 Python 运行 `render_chart.py --dir out-strategy`）。

2026-12-22 实测（真实日线，详情见 [PHASE2-08 测试报告](../docs/test/phase2/PHASE2-08-SIGNAL-BACKTEST-TEST-REPORT.md)）：

- 最近 120 交易日（2026-06-22~2026-12-14，沪深300 −20.98%）：etf_momentum **−7.40%**（最大回撤 −8.26%，超额 +13.58pct，13 笔成交）、ma_cross −3.75%（回撤 −5.09%）、rsi_reversal −8.09%；
- 500 交易日（2024-11-22~2026-12-14，沪深300 +3.43%）：etf_momentum **+34.92%**（最大回撤 −14.54%，Sharpe 0.87，147 笔成交，胜率 51.3%）、ma_cross +6.15%、rsi_reversal +4.79%；
- 最新决策（2026-12-08）：沪深300 4013.84 < MA60 4179.96 → 风险关闭，空仓观望；etf_momentum 自 2026-07-13 清仓后保持空仓。

> 说明：回测为研究用途，不构成投资建议；策略结果受参数选择/样本期影响，存在过拟合与幸存者偏差（当前 10 只 ETF 列表）、未复权价格不含分红、无滑点/model 简化等限制。

## 模拟盘执行闭环（PHASE2-09）

`run_paper.py` 把 PHASE2-08 策略从「本地回测」接到真实 Java 账务：

1. 交易日 T 收盘后，用 ≤T 的日线运行策略 → 生成 T+1 开盘执行的计划（`pending_orders`）；
2. T+1 开盘：先卖后买；每笔先 `POST /trade/portfolio/PF-PAPER/risk/check`，通过后 `POST /trade/fills`（fillId `PAPER-YYYYMMDD-NNNN`，幂等）→ trade 更新持仓/现金 → outbox → Kafka → entry 生成凭证；
3. 收尾：轮询 `/trade/reconcile?accountId=SIM-001` 至三项差额为 0 → `/chain/anchor`（新凭证 + 审计）→ 期间快照 → `/chain/reconcile` / `/chain/verify`；
4. `daily` 用 `out-paper/state.json` 保存 pending 计划与策略步进；同一交易日重跑被拒绝。

每日脚本：`bash scripts/paper-trade-daily.sh`（行情增量采集 → `run_paper.py daily`；可 `SKIP_COLLECT=1`；crontab 示例在脚本注释）。

实测（2026-12-22，dev，120 交易日回填）：15 笔成交（6 买 / 9 卖），初始 199,037.81 → 184,253.93（−7.43%，基准 −20.98%），对账现金/成本/损益差额均为 0，凭证 119→134，存证区块 4→7 / 记录 259→291，链校验全匹配。详见 [PHASE2-09 测试报告](../docs/test/phase2/PHASE2-09-PAPER-EXECUTION-TEST-REPORT.md)。

**注意**：模拟盘复用单一交易账户 SIM-001（账簿未按账户分账），新增组合 PF-PAPER（风控限额 0.50/1.00/150000/−6%/+20%）；执行后 SIM-001 的旧基线（118 成交 / 119 凭证）已变为 133 / 134。

## 如何复核

> 以下命令默认在 `trade-sim/` 目录执行。

| 想看什么 | 命令 / 文件 |
|---|---|
| 回放总览 | `python3 review.py --dir out-real` 或 `cat out-real/summary.json` |
| 策略对比 | `cat out-strategy/comparison.json` / `comparison.csv` |
| 策略每日决策 | `out-strategy/etf_momentum/decisions.csv` |
| 逐笔成交/卖出盈亏 | `out-strategy/etf_momentum/fills.csv`、`realized_trades.csv` |
| 净值曲线 | `out-strategy/equity_curve.png`（Pillow 渲染，可选） |
| 模拟盘执行结果 | `out-paper/backfill_summary.json`、`out-paper/fills.json`、`out-paper/decisions.csv`、`out-paper/equity.csv` |

**注意**：模拟器/回测本身只产出文件，不写数据库；经 `replay.py` 回放到 trade 记账服务（`POST /trade/fills`）后才写入 trade_* 并生成凭证（PHASE2-02/04）。

## 已实现规则

| 规则 | 实现 |
|------|------|
| T+1 | 当日买入不增加 `qty_available`，日终结算后解锁 |
| 最小交易单位 | 数量必须是 `lot_size`（100）整数倍 |
| 涨跌停 | 成交价/限价必须落在 `prev_close ± price_limit_pct` 内（按最小价位取整） |
| 市价单 | 下一根 K 线**开盘价**成交 |
| 限价买/卖 | 触达规则：买 low≤限价（成交价 min(open,限价)）；卖 high≥限价（成交价 max(open,限价)） |
| 部分成交 | 单日单标的可成交量 = 当日成交量 × 参与率（默认 10%，按手取整） |
| 撤单 / DAY 单 | 未完成挂单可撤（ORDER_CANCELLED）；DAY 单次一交易日未成交 → EXPIRED |
| 停牌 | 当日无行情不撮合，挂单保留 |
| 佣金 / 印花税 / 过户费 | 佣金 `max(amount×rate, 5元)`；印花税仅股票卖出 0.05%；过户费股票 0.001%、ETF 0 |
| 事件 | `ORDER_CREATED` / `ORDER_FILLED` / `ORDER_REJECTED` / `ORDER_CANCELLED` / `DAY_SETTLED` |

## 校验口径

```
现金 = 初始资金 − Σ买入金额 + Σ卖出金额 − Σ费用
权益 = 现金 + 持仓市值
初始资金 + 已实现毛收益 − 费用 + 浮动盈亏 = 权益
```

- 合成回归：118 笔成交，`equity_diff = 0.00`、`cash_diff = 0.00`、`pending_orders = 0`；
- 真实行情回放（日线 7 日，2026-12-04~2026-12-14）：30 单（市价 18/限价 12）、25 笔成交、4 笔撤单、`cash_diff = equity_diff = 0.00`；
- 策略回测：每次运行校验现金恒等式（初始资金 − 买入 + 卖出 − 费用 == 现金），3 个策略均通过；
- 详见 [PHASE2-01 测试报告](../docs/test/phase2/PHASE2-01-TRADE-SIMULATOR-TEST-REPORT.md)、[PHASE2-08 测试报告](../docs/test/phase2/PHASE2-08-SIGNAL-BACKTEST-TEST-REPORT.md)。

## 与数据库的对应

表结构见 `file/phase18_trade.sql`：`trade_instrument / trade_account / trade_order / trade_fill / trade_position / trade_settlement / trade_event_outbox`。
