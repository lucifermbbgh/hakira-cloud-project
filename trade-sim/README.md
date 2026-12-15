# trade-sim — A股模拟交易器（PHASE2-01）

> 目标：产出**结构化成交事件**，供账簿系统记账与对账；只负责"成交是否合理"，不碰会计。

## 目录

| 文件 | 说明 |
|------|------|
| `trade_sim.py` | 核心：标的/账户/持仓/费用/撮合（市价+限价、部分成交、撤单）/事件 |
| `market_data.py` | 真实行情源：读 trade 服务 `/market/**`（标的、日线、分钟线、交易日历；纯标准库） |
| `run_demo.py` | 合成行情演示/回归：60 个交易日、118 笔成交、恒等式校验 |
| `run_real.py` | 真实行情回放：默认最近 **7 个交易日**、日线（`--interval minute` 为 5 分钟线） |
| `test_rules.py` | 规则单测 9 组：T+1、最小单位、涨跌停、费用、限价、部分成交、撤单、DAY 单、停牌 |
| `out/` | 合成回放产物（events.jsonl / blotter.csv / summary.json），已 gitignore |
| `out-real/` | 真实行情回放产物（同上），已 gitignore |

## 运行

```bash
cd trade-sim
python3 run_demo.py        # 合成行情 60 日 → out/（回归用，固定种子 42）
python3 test_rules.py      # 9 项规则校验
python3 run_real.py        # 真实行情：最近 7 个交易日、日线 → out-real/
python3 run_real.py --interval minute --days 5   # 5 分钟线逐根撮合
python3 run_real.py --participation-rate 0.00001 # 观察部分成交
python3 review.py          # 复核 out/
python3 review.py --dir out-real   # 复核真实行情回放
python3 replay.py --events out-real/events.jsonl   # 回放到 trade 记账服务（POST /trade/fills）
```

真实行情回放前需先启动 trade 服务（9040）且行情已采集（`scripts/market-collect-daily.sh`），默认直连 `http://localhost:9040`（dev 免 JWT）。

## 如何复核

> **路径说明**：下表命令默认在 **`trade-sim/` 目录内**执行。

| 想看什么 | 命令 / 文件 |
|---|---|
| 总览（笔数、现金、权益、校验差额） | `python3 review.py`（真实行情加 `--dir out-real`）或 `cat out-real/summary.json` |
| 全部成交流水 | `out-real/blotter.csv`（Excel/Numbers 可直接打开） |
| 事件流（订单/成交/撤单/日终） | `head -20 out-real/events.jsonl` |
| 某一标的的成交 | `grep 600000 out-real/blotter.csv` |
| 重跑合成回归并复现同样结果 | `python3 run_demo.py`（固定随机种子 42） |

**注意**：模拟器本身只产出文件，不写数据库；经 `replay.py` 回放到 trade 记账服务（`POST /trade/fills`）后才写入 trade_* 并生成凭证（PHASE2-02/04）。

## 已实现规则

| 规则 | 实现 |
|------|------|
| T+1 | 当日买入不增加 `qty_available`，日终结算后解锁 |
| 最小交易单位 | 数量必须是 `lot_size`（100）整数倍 |
| 涨跌停 | 成交价/限价必须落在 `prev_close ± price_limit_pct` 内（按最小价位取整） |
| 市价单 | 下一根 K 线**开盘价**成交 |
| 限价买/卖 | 触达规则：买 low≤限价（成交价 min(open,限价)）；卖 high≥限价（成交价 max(open,限价)）；未触达挂单保留 |
| 部分成交 | 单日单标的可成交量 = 当日成交量 × 参与率（默认 10%，按手取整）；余量留待后续 K 线（GTC） |
| 撤单 / DAY 单 | 未完成挂单可撤（ORDER_CANCELLED）；DAY 单次一交易日未成交 → EXPIRED |
| 停牌 | 当日无行情不撮合，挂单保留 |
| 佣金 | `max(amount × rate, min 5 元)` |
| 印花税 | 仅卖出，股票 0.05%，ETF 0 |
| 过户费 | 股票 0.001%，ETF 0 |
| 事件 | `ORDER_CREATED` / `ORDER_FILLED` / `ORDER_REJECTED` / `ORDER_CANCELLED` / `DAY_SETTLED` |

## 校验口径

```
现金 = 初始资金 − Σ买入金额 + Σ卖出金额 − Σ费用
权益 = 现金 + 持仓市值
初始资金 + 已实现毛收益 − 费用 + 浮动盈亏 = 权益
```

- 合成回归：118 笔成交，`equity_diff = 0.00`、`cash_diff = 0.00`、`pending_orders = 0`；
- 真实行情（日线 7 日，2026-12-04~2026-12-14）：30 单（市价 18/限价 12）、25 笔成交、4 笔撤单、`cash_diff = equity_diff = 0.00`；
- 详见 [PHASE2-01 测试报告](../docs/test/phase2/PHASE2-01-TRADE-SIMULATOR-TEST-REPORT.md)。

## 与数据库的对应

表结构见 `file/phase18_trade.sql`：`trade_instrument / trade_account / trade_order / trade_fill / trade_position / trade_settlement / trade_event_outbox`。
