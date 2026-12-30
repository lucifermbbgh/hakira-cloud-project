# PHASE3-17 年度回补首日（2026-01-05）试跑 — 测试报告

> ❌ **2026-12-30 复核：本报告为无效试跑（SIM-QTEST-03，HFQ 执行价错误、漏 SELL 委托）。** 其账/凭证保留为废例，不删不改，本报告不再作为通过验收依据。校正账户 SIM-QTEST-04 的5日重跑见 PHASE3-17-PRICE-BASIS-CORRECTION-TEST-REPORT。

> **阶段：** PHASE3-17（2026 全年日线交易模拟 · 首日回补试跑）
> **时间：** 2026-12-30
> **状态：** 🧪 首日 2026-01-05 业务、账务、凭证、审计链对平通过；未启动 1-06 及以后
> **范围：** 仅 2026-01-05 一个交易日（2025-12-31 为入期前种子信号）
> **账户：** SIM-QTEST-03 / 年度模拟-医药半导体
> **结论：** 首日买入、账务、凭证、审计链对平通过；未启动 1-06 及以后

## 1. 执行方式

- 编排脚本：scripts/phase317_annual_loop.py
  - 运行：python3 scripts/phase317_annual_loop.py run-day --date 2026-01-05
  - 校验：python3 scripts/phase317_annual_loop.py verify-day --date 2026-01-05
  - 状态：.runtime/phase317/annual-loop/state.json、runs/2026-01-05.json
- 先为 2025-12-31 HFQ 信号创建入期种子决策（两行业各 1 个），1-05 开盘执行；
- 1-05 收盘后为当日 HFQ 信号创建两个次日决策并 CONFIRMED，但**不创建 1-06 委托**；
- 只写 SIM-QTEST-03；无 1 分钟退出；不使用 1-06 之后的数据。

## 2. 首日结果

### 2.1 种子 BUY 决策（2025-12-31 信号）

| 决策 | 规则 | 候选 | 形成计划 | 计划股数 | 状态 |
|---|---|---|---:|---:|---|
| QD-20261230153136441929 | QR-MED-SCORE-V1-HFQ | 10 | 6只 | 2,200 | CONFIRMED |
| QD-20261230153136173613 | QR-SEMI-SCORE-V1-HFQ | 10 | 2只 | 400 | CONFIRMED |

### 2.2 2026-01-05 开盘委托

共 8 笔 NEXT_OPEN BUY 委托：7 笔 FILLED、1 笔 EXPIRED。

| 订单 | 代码/名称 | 计划/成交股数 | 成交价 | 成交额 | 状态 |
|---|---|---|---:|---:|---|
| ORD-20261230153136026865 | 600332 白云山 | 100/100 | 25.7400 | 2,574.00 | FILLED |
| ORD-20261230153136086488 | 603127 昭衍新药 | 100/0 | — | 0.00 | EXPIRED |
| ORD-20261230153136142424 | 601607 上海医药 | 200/200 | 17.8000 | 3,560.00 | FILLED |
| ORD-20261230153136499304 | 000999 华润三九 | 100/100 | 28.4400 | 2,844.00 | FILLED |
| ORD-20261230153136873654 | 600998 九州通 | 900/900 | 5.1300 | 4,617.00 | FILLED |
| ORD-20261230153136921963 | 000950 重药控股 | 800/800 | 5.8200 | 4,656.00 | FILLED |
| ORD-20261230153237328744 | 600877 电科芯片 | 200/200 | 17.6000 | 3,520.00 | FILLED |
| ORD-20261230153237806602 | 300053 航宇微 | 200/200 | 19.5000 | 3,900.00 | FILLED |

- 计划 2,600 股，实际成交 2,500 股；成交额合计 25,671.00 元；
- 603127 未成交原因：2026-01-05 为 LIMIT_UP（涨停），NEXT_OPEN 日终到期 EXPIRED；非漏单；
- 所有成交 trade_time=2026-01-05 09:30:00；成交号均为 FILL-订单号-1。

### 2.3 凭证/outbox/资金

| 项目 | 数值 |
|---|---:|
| 成交金额 | 25,671.00 |
| 佣金 | 35.00（7×5.00） |
| 过户费 | 0.28 |
| 印花税（买入） | 0.00 |
| 费用合计 | 35.28 |
| 期末现金/可用现金 | 1,974,293.72 |
| 期末持仓成本 | 25,671.00 |
| 持仓数量 | 7 只，2,500 股，全部 qtyAvailable=0（T+1 未解锁） |
| 已实现费用影响（reconcile） | -35.28 |

- 7 张凭证 PZ-20260105-001～PZ-20260105-007 全部 POSTED；
- 7 笔 ORDER_FILLED outbox 全部 SENT（另 ACCOUNT_OPENED 开户事件为 2026-12-30 产生）；
- trade_voucher_link：fills=7 / links=7 / POSTED=7；Decision360 voucherGaps=0；
- 成交 fill_id：FILL-ORD-<订单号>-1，逐笔与凭证、outbox payload.data.fillId 对齐。

### 2.4 对账

GET /trade/reconcile?accountId=SIM-QTEST-03：

- cashAccount=1974293.72，cashLedger=1974293.72，diffCash=0；
- positionCost=25671.00，costLedger=25671.00，diffCost=0；
- realizedPnl=-35.28，pnlLedger=-35.28，diffPnl=0。

GET /trade/account：initialCash=2000000，cash=1974293.72，positionCost=25671，positionCount=7。
说明：账户的 marketValue / totalEquity 由行情接口按当前最新日线（目前 12-29）估值，
不是 2026-01-05 当日 mark-to-market；本报告不以该市值作首日绩效判断。

### 2.5 1-05 当日决策（下一日待执行）

| 决策 | 规则 | 候选 | 形成计划 | 计划股数 | 状态 |
|---|---|---|---:|---:|---|
| QD-20261230153237546543 | QR-MED-SCORE-V1-HFQ | 10 | 5只 | 1,800 | CONFIRMED |
| QD-20261230153238781288 | QR-SEMI-SCORE-V1-HFQ | 10 | 3只 | 500 | CONFIRMED |

这两个决策的 orders=0、fills=0、vouchers=0；未创建 2026-01-06 委托。
SQL 确认 SIM-QTEST-03 无 trade_date > 2026-01-05 的委托。

### 2.6 退出与复盘

- 季初为空账户，2026-01-05 开盘前没有可卖持仓 → 活跃 BUY 决策为空；
- 当日买入 2,500 股 qtyAvailable=0，按 T+1 不能当日卖出；
- 因此 exitDecisions=0、dailyExitRuns=0，无 daily-exit outcome；不发 “未触发” 假信号。
- 未生成 review（没有闭合卖出）；未进入反馈验证。

### 2.7 幂等/重跑

完成后再运行 run-day --date 2026-01-05 --force：
- decisions 4→4、orders 8→8、fills 7→7、voucher links 7→7、accountOutboxSent 7→7；
- unlock 识别到当日已有成交，拒绝重新解锁（保护 T+1）；
- execute 扫描 0 笔，无重复委托、无重复凭证；
- 状态文件：.runtime/phase317/annual-loop/state.json、runs/2026-01-05.json。

## 3. 发现和修复

第一次运行在 semiconductor 选股 300053 航宇微下单时失败：
POST /trade/orders 返回 “标的不存在: 300053”。
根因：trade 域下单校验 trade_instrument，而 PHASE3-17 半导体池只进了 market_instrument / quant_industry_member；trade_instrument 里 180 只半导体全部缺失。
最小修复：新增并应用 file/phase57_quant_phase317_semiconductor_trade_instruments.sql，
从 market_instrument 以 INSERT IGNORE 复制 180 只（交易佣金/过户费/涨跌停/手数），
trade_instrument 计数 124→304；复跑后 300053 正常成交。
该修复是所有半导体研究池交易的必要前提，不是绕过校验。

## 4. 审计链

- 7 张新凭证的后，重新 anchor 202601：
  height=36，blockHash=58bd8e220b21b6b1ab9680d70e731ddaf1977396a611fad0c3f03f9c6e20f455，
  新增 VOUCHER 7 + PERIOD 1，共 8 records；
- GET /chain/verify：valid=true，chainValid=true，blockCount=36，recordCount=1071，
  matchedPeriods=7，mismatchedPeriods=0，unanchoredVouchers=0。

## 5. 健康与遗留

- 首日业务/账务/链校验通过；final anchor height=36、chain/verify valid=true、mismatchedPeriods=0。
- 15:44:10 运行默认 python3 scripts/docker-healthcheck.py：全部通过。
- 检查中曾探测不存在路径产生 404→500 日志（entry=6），以及 Flink TaskManager 旧 MySQL 连接的 wait_timeout ERROR；这些是本次检查/既有连接问题，不影响本日交易余额；日志窗口滚出后已全绿。
- 仅跑 1-05 一天：未做全年 241 日、未做分钟后端退出、未做 1-06 次日执行、未做 review/反馈验证。
- SW21-SEMI 为静态当前研究池，不是历史时点成员。

## 6. 主要文件

- scripts/phase317_annual_loop.py
- file/phase57_quant_phase317_semiconductor_trade_instruments.sql
- .runtime/phase317/annual-loop/state.json
- .runtime/phase317/annual-loop/runs/2026-01-05.json
