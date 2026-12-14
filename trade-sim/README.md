# trade-sim — A股模拟交易器（P1）

> 目标：产出**结构化成交事件**，供账簿系统记账与对账；只负责"成交是否合理"，不碰会计。

## 目录

| 文件 | 说明 |
|------|------|
| `trade_sim.py` | 核心：标的/账户/持仓/费用/撮合/事件 |
| `run_demo.py` | 合成行情演示：60 个交易日、118 笔成交、恒等式校验 |
| `test_rules.py` | 规则单测：T+1、最小单位、涨跌停、费用 |
| `out/` | 运行产物（events.jsonl / blotter.csv / summary.json），已 gitignore |

## 运行

```bash
cd trade-sim
python3 run_demo.py        # 输出 out/ 并做恒等式校验
python3 test_rules.py      # 4 项规则校验
python3 review.py          # 复核报告（汇总 + 首尾成交 + 按标的统计）
python3 review.py --n 20   # 展示首尾各 20 笔
python3 replay.py          # 把成交回放到交易记账服务（PHASE-18）
```

## 如何复核

> **路径说明**：下表命令默认在 **`trade-sim/` 目录内**执行（与"运行"一节一致）。
> 若你当前在仓库根目录，把 `out/` 换成 @@trade-sim/out/@@ 即可；也可以先 `cd trade-sim` 再执行。

| 想看什么 | 命令 / 文件 |
|---|---|
| 总览（笔数、现金、权益、校验差额） | `python3 review.py` 或 `cat out/summary.json` |
| 全部成交流水 | `out/blotter.csv`（Excel/Numbers 可直接打开） |
| 单笔明细 | `grep FILL-20260106-000001 out/blotter.csv` |
| 事件流（订单/成交/日终） | `head -20 out/events.jsonl` |
| 某一标的的成交 | `grep 600000 out/blotter.csv` |
| 重跑并复现同样结果 | `python3 run_demo.py`（固定随机种子 42） |

**注意**：模拟器的成交目前只落在 `out/` 文件里，**尚未写入数据库**（`trade_order` / `trade_fill` 为空）；写入数据库并生成凭证是 P2 的工作。

## 已实现规则

| 规则 | 实现 |
|------|------|
| T+1 | 当日买入不增加 `qty_available`，日终结算后解锁 |
| 最小交易单位 | 数量必须是 `lot_size`（100）整数倍 |
| 涨跌停 | 成交价必须落在 `prev_close ± price_limit_pct` 内 |
| 佣金 | `max(amount × rate, min 5 元)` |
| 印花税 | 仅卖出，股票 0.05%，ETF 0 |
| 过户费 | 股票 0.001%，ETF 0 |
| 事件 | `ORDER_CREATED` / `ORDER_FILLED` / `ORDER_REJECTED` / `DAY_SETTLED` |

## 校验口径

```
现金 = 初始资金 − Σ买入金额 + Σ卖出金额 − Σ费用
权益 = 现金 + 持仓市值
初始资金 + 已实现毛收益 − 费用 + 浮动盈亏 = 权益
```

演示结果：118 笔成交，`equity_diff = 0.00`、`cash_diff = 0.00`、`pending_orders = 0`。

## 下一步

1. 接 **AkShare** 真实行情（日线/分钟线），替换合成数据；
2. 事件写入 `trade_event_outbox`，由 Java 交易域消费并生成凭证（P2）；
3. 增加部分成交、限价单、停牌/不可交易标的。

## 与数据库的对应

表结构见 `file/phase18_trade.sql`：`trade_instrument / trade_account / trade_order / trade_fill / trade_position / trade_settlement / trade_event_outbox`。
