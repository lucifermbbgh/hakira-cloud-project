# PHASE3-01 模拟执行口径统一 — 设计文档

> **版本：** v1.2 · 2026-12-26
> **阶段：** PHASE3-01（三期 A1：模拟执行口径统一）
> **状态：** 🚧 实现/验收中（设计已获用户确认 2026-12-25；2026-12-26 用户批准开发）
> **模块：** hakira-ledger-trade（TradeOrderService、TradeOrderController、TradeOrderMapper、TradeController）、trade-sim/run_paper.py、`file/phase39_trade_execution_convention.sql`
> **上游：** [第三期启动交接](../../requirements/THIRD-PHASE-HANDOFF-2026-12-25.md) · [PHASE2-20 验收设计](../phase2/PHASE2-20-PHASE2-ACCEPTANCE-DESIGN.md)
> **关联：** [详细设计](../../detailed-design/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-DETAILED-DESIGN.md) · [PHASE2-10 委托管理](../phase2/PHASE2-10-ORDER-MANAGEMENT-DESIGN.md) · [PHASE2-12 执行语义](../phase2/PHASE2-12-TRADE-EXECUTION-SEMANTICS-DESIGN.md) · [PHASE2-19 决策复盘](../phase2/PHASE2-19-QUANT-DECISION-REVIEW-DESIGN.md)

> **三期上下文：** 本阶段是 [第三期 量化研究分析与大数据平台 — 总体设计](QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md) 的第一步（A1），只覆盖执行口径；总体目标、阶段与 FE 建议见该文。

> **用户确认（2026-12-25）：** 三期从 PHASE3-01 起、`docs/*/phase3/`、同期批准前端 FE-5 三件套；A1 采用「T 收盘→T+1 开盘」；NEXT_OPEN 只在 T+1 当日撮合、未成交当日末 EXPIRED；NEXT_OPEN 强制 portfolioId；A1 一并迁移 run_paper.py 并停用 POST /trade/fills；本轮先落盘设计与详细设计，实现待批准。

---

## 一、背景与目标

PHASE2-20 已验收（二期 v1.0），但模拟执行保留了「收盘价成交走成交事件直写」的临时口径：

- 现行 `POST /trade/orders/execute` 的市价单只按执行日 `open` 成交；限价按 `min/max(open,limit)` 触价成交；没有收盘价成交。
- 12-23/24 人工 vs AI 对照为按 15:00 价成交，使用 `POST /trade/fills` 直接写成交（`trade_time` 固定 15:00），再手工 UPDATE `trade_order` 的 `filled_amount / avg_fill_price / strategy`（12-23 买 20 笔、12-24 卖 11 笔）。
- `POST /trade/fills` 不走 `TRADE_ORDER` 权限校验、没有 portfolio 试算、没有规范 ops log；`TradeMapper.insertOrder` 只写 `filled_qty=qty, status=FILLED, source=FILL`，`filled_amount=0`、`avg_fill_price=null`、`strategy=null`。
- 220 条历史委托中 219 条 `portfolio_id IS NULL`（历史风控基本未启用）；仅 PF-001、PF-PAPER 两个组合（均挂 SIM-001），SIM-QTEST-01/02 没有组合。
- 现有 `execute` 没有「信号日 → 下一交易日」约束：可在信号当日 execute 并吃到当日开盘价；同日重复 execute 还会重新拿满成交量参与率额度。
- `trade-sim/run_paper.py`（PHASE2-09）仍直接 `POST /trade/fills`；`trade-sim/replay.py` 也直连该入口。

**A1 的目标（THIRD-PHASE-HANDOFF §5 A1）：** 冻结一条正式的模拟执行口径，把「权限 + 风控 + ops 审计 + 成交字段」统一到同一条委托链路，为 A2 决策绑定 / A3 自动化评估提供可信输入。不改变 PHASE2 已验收范围，不启动三期 B。

## 二、范围

### 2.1 本期做

1. 冻结「T 日收盘决策 → 下一交易日开盘成交」为唯一正式模拟执行口径（见 §三）。
2. `trade_order` 增加 `execution_policy` / `signal_date`；`POST /trade/orders` 接受 `executionPolicy=NEXT_OPEN` 与 `signalDate`，后端按 `market_calendar` 计算执行日（§四）。
3. `execute` 的 NEXT_OPEN 边界：只在执行日当日撮合；未成交（含部分成交剩余）当日末 EXPIRED；legacy 保持旧 GTC/DAY 行为（§4.3）。
4. NEXT_OPEN 强制 `portfolioId`（归属校验；创建 / 改单 / 执行三处试算）；补每笔成交的 ops 流水（§五）。
5. `/trade/fills` 退役：加 `TRADE_ORDER` 权限 + `LEGACY_FILL_BOOKED` ops log 后停用 POST（GET 查询不变）；`run_paper.py` 迁移到委托链（§六）。
6. 统一成交字段口径与回测/模拟/复盘说明（§七、§八）；写 PHASE3-01 设计与详细设计，实现与测试另批（测试报告后置）。

### 2.2 本期不做

- 不新增 CLOSE / 集合竞价订单类型，不改回测的 T+1 开盘语义；不重写历史凭证/历史成交/链记录，不改 12-23/24 的 31 笔历史探索数据；
- 不做 A2 手工决策与 `decisionId` 强绑定（`strategy=decision_id` 现状不动）；不做 A3 自动化日跑/评估标准；不做 A4 官方行业/多根树、A5 告警处置；
- 不做三期 B（Spark/Flink）、分钟级/实时撮合、滑点模型、生产硬化；
- 不改 PHASE2 三件套与已验收结论；不改 `docs/frontend/`（Kimi 管理，FE-5 由 Kimi 另立）。

## 三、正式模拟执行口径（已确认）

### 3.1 选择

**采用「T 日收盘 → T+1（下一交易日）开盘」为唯一正式口径。**

| 候选 | 结论 | 原因 |
|---|---|---|
| T 收盘决策 → T+1 开盘成交（`executionPolicy=NEXT_OPEN`） | **采用** | 与 PHASE2-08 回测、PHASE2-09 模拟盘、PHASE2-19 preview 的现有口径一致；日线数据即可落地；无未来函数 |
| 新增 CLOSE / 集合竞价 | 不采用 | 收盘价只有收盘后可得：T 收盘信号按 T close 成交是同 bar 未来函数；改 T+1 close 又与回测/预览分叉；没有正式集合竞价数据（分钟线仅部分标的） |

### 3.2 口径定义

- `signalDate = T`：信号日，必须是交易日（`market_calendar.is_open=1`，用 T 收盘后可见的数据决策）。
- **执行日** = T 之后第一个 `is_open=1` 的交易日，由后端计算（无下一交易日 / 无日历 → 1000，不按工作日猜）。
- `orderType=MARKET`：成交价 = 执行日 `market_daily_bar.open`；当日无日线或 `trade_status != NORMAL` → 不成交。
- `orderType=LIMIT`：沿用既有触价规则（买 `low≤limit → min(open,limit)`，卖 `high≥limit → max(open,limit)`）；**它是触价口径，不纳入「开盘价成交」正式评估样本**，必须单独分组/标注。
- 费率、整手、T+1 可卖、成交量参与率（默认 0.10）、部分成交、`fillId=FILL-{orderId}-{n}` 均沿用 PHASE2-12；不改记账与凭证链路。
- 数据截止由信号/决策域负责（`quant_decision.data_cutoff`）；A1 的 `trade_order.signal_date` 只表达信号日，不新增 signalAt / dataCutoff 字段。

### 3.3 与现有实现的关系

- `executionPolicy`（执行时机）与 `orderType`（价格规则）分开表达（Kimi 建议）；v1 只引入 `NEXT_OPEN`。
- **legacy**（`execution_policy IS NULL`）的订单仍是既有行为：`trade_date` 即执行日、GTC/DAY 原样、portfolioId 可选；不算正式口径样本，不倒推补 `signal_date`。
- 正式 NEXT_OPEN 订单：只允许 `tif=DAY`（缺省即 DAY）；GTC 拒绝；执行日当天未成完的部分当日末 EXPIRED，不允许延期补吃后续日期的开盘价。

## 四、数据与接口设计（概要）

### 4.1 迁移

- 新建幂等迁移（暂拟 `file/phase39_trade_execution_convention.sql`，编号随实现落定）：`trade_order` 增加 `execution_policy VARCHAR(16) NULL`、`signal_date DATE NULL`；不改既有行（新列 NULL = legacy）。
- 可选索引 `(execution_policy, status, trade_date)`；登记 `docs/conventions/目录约定.md` 与 `scripts/db-init.sh`。
- 需为 SIM-QTEST-01/02 等账户补 ACTIVE 组合（A1 实现在种子里或由用户指定），否则 NEXT_OPEN 创建时明确 1000「需要 portfolioId」。

### 4.2 接口变化

| 接口 | 变化 |
|---|---|
| `POST /trade/orders` | 请求新增可选 `executionPolicy`、`signalDate`；`NEXT_OPEN` 时 signalDate 必填、tradeDate 可省（后端算 T+1；传入必须相等）、tif 只许 DAY、portfolioId 必填；响应/详情增加 `executionPolicy / signalDate` |
| `GET /trade/orders`、`GET /trade/orders/{orderId}` | 增加 `executionPolicy / signalDate` 字段（向后兼容） |
| `POST /trade/orders/execute` | NEXT_OPEN 只在 `trade_date = tradeDate` 当日撮合；该日终了未成完 → EXPIRED；同日已成交量扣减参与率额度（幂等） |
| `PATCH /trade/orders/{orderId}` | 仍只改 price/qty（不改 signalDate/executionPolicy/tradeDate）；改单需重新做 portfolio 风控试算 |
| `POST /trade/fills` | 加 `TRADE_ORDER` + `LEGACY_FILL_BOOKED` ops log 后停用，返回 1000「已停用：请使用 /trade/orders + /trade/orders/execute」；`GET /trade/fills` 不变 |

### 4.3 生命周期与边界（NEXT_OPEN）

~~~text
signalDate T（交易日）
   │  POST /trade/orders（NEXT_OPEN / signalDate / portfolioId）
   ▼
NEW（trade_date = nextTradingDay(T)）
   │  POST /trade/orders/execute?tradeDate=执行日
   ├─ 有 bar 且 NORMAL → 按 open（MARKET）撮合 → 部分/全部成交 → PARTIALLY_FILLED / FILLED
   └─ 无 bar / 非 NORMAL / 限价未触达 / 额度 0 → skipped
   ▼ 当日终了（同一次 execute 收尾）
NEW / PARTIALLY_FILLED 的剩余 → EXPIRED（保留 filled_qty / filled_amount）
~~~

- `execute` 的同日幂等：可成交上限 `cap = floor(volume×participationRate/lot)×lot`，再减去该 order 当日 `trade_fill.qty` 之和；重复 execute 不得突破，额度用尽 → skipped。
- 创建时校验 `tradeDate` 与「signalDate 的下一交易日」一致；执行时 SQL 只取 `trade_date = 执行日` 的 NEXT_OPEN（不能更早/更晚）；`signalDate` 由后端写入，不允许 PATCH。
- legacy 订单不套用上述限制：仍 `trade_date <= 执行日`、GTC 可续撮、DAY 当日末过期。

## 五、权限、风控与 ops 审计

1. **权限**：`POST /trade/orders`（create）、`execute`、`cancel`、`PATCH` 均需 `TRADE_ORDER`（已有，复用）。
2. **风控**：正式 NEXT_OPEN 必须带 `portfolioId`，且该 portfolio 的 `account_id` 必须等于订单 `accountId`（当前未校验归属，A1 补）。
   - 创建时 `risk/check`（不通过 → 1000，不落单）；
   - 改单（price/qty）后重新试算（当前未做，A1 补）；
   - 执行前对 `fillQty` 复算（已有）；拒绝 → REJECTED / 保留已成交部分并记录原因。
   - 强制只对 NEXT_OPEN；legacy 保持可选。历史 219 条无 portfolio 的旧单不回填。
3. **ops**：保留 ORDER_CREATED / ORDER_EXECUTED / ORDER_CANCELLED / ORDER_AMENDED；新增每笔成交的 `ORDER_FILLED`（operator、orderId、fillId、qty、price、amount、fees、newStatus）；legacy 直写记 `LEGACY_FILL_BOOKED`。
4. 操作人来自网关注入的 `X-User-Name`；直连缺省 system 不变。

## 六、`/trade/fills` 退役与 `run_paper.py` 迁移

- 顺序：先给 `POST /trade/fills` 加 `TRADE_ORDER` 校验 + `LEGACY_FILL_BOOKED` ops log，再在 `run_paper.py` 迁移完成后停用 POST（固定 1000）；`GET /trade/fills` 一直保留。
- `run_paper.py`：`execute_plan()` 从「风控试算 → POST /trade/fills」改为「POST /trade/orders（NEXT_OPEN，signalDate=上一交易日，portfolioId=PF-PAPER，tif=DAY）→ POST /trade/orders/execute?tradeDate=day → 按返回 filled/rejected/skipped 记录结果」；`dry-run` 影子账户逻辑不变。
- `run_paper.py` 直连 9040 的委托调用需带 `X-User-Roles: TRADE_ORDER`（与现有 unlock 一致）；迁移后 fillId 由委托生成 `FILL-ORD-…-1`（不再产生 `PAPER-…`，历史数据不动）。
- `trade-sim/replay.py` 是历史回放调试工具：停用后不能直写；标为 legacy，不再作为验收/生产执行入口。
- 12-23/24 的 31 笔 close 价历史记录保留原样（`source=FILL`、手工补过的字段不改），只作为历史探索。

## 七、成交字段一致性

- 正式委托链（含 A1 的 NEXT_OPEN 与既有 execute）必须满足：
  - `trade_order.filled_qty = Σ trade_fill.qty`；`filled_amount = Σ trade_fill.amount`；`avg_fill_price = filled_amount / filled_qty`（6 位 HALF_UP）；`remainingQty = qty − filledQty`；
  - 状态由数量推出：`filled_qty == qty → FILLED`，0 < filled < qty → PARTIALLY_FILLED；
  - `source`：`strategy` 非空 → STRATEGY，否则 MANUAL；`strategy` 创建后不改（A2 的 decisionId 强绑定另做）；
  - 费用：佣金 = max(amount×commission_rate, commission_min)，印花税仅卖出，过户费按 rate；金额/费用 2 位，均价 6 位。
- **`trade_time` 统一**：委托链成交的 `trade_time` = 执行日 09:30（开盘口径）；legacy 直接 fill 的历史行保留 15:00。`book()` 允许调用方传 tradeTime（可选，缺省 15:00 兼容旧调用）。
- 查询对照：`GET /trade/orders/{id}` 的 `fills` 与订单汇总应可逐笔对平；凭证/entryId 仍由 `trade_voucher_link` 查询。

## 八、回测 / 模拟 / 决策复盘的口径说明

| 环节 | 当前口径 | A1 后 |
|---|---|---|
| PHASE2-08 回测 `trade-sim/trade_sim.py` | 只读 ≤T 数据；T 收盘决策 → 下一根 K 线开盘；T+1、整手、费用、参与率 | 不变，作为口径基准 |
| PHASE2-09 纸面 `run_paper.py` | T 收盘决策 → T+1 open，但 `POST /trade/fills` 直写 | 迁移为 `POST /trade/orders`（NEXT_OPEN）→ execute |
| PHASE2-19 决策 preview | T+1 开盘 gap；前端用 `dayjs(decisionDate).add(1,'day')` 猜日期 | 日期改用 `market_calendar` 真日历（前端 FE-5 / Kimi）；preview 数字公式不变 |
| 12-23/24 人工 vs AI 1 天对照 | T close 价 + 直接 fills + 手工 UPDATE | 仅历史探索，不改写、不纳入评估样本；A3 重做受控对照 |

- 回测与 Java 模拟的边界：回测没有账户权限、组合风控和账簿（用途是策略回测）；Java 委托链是模拟账务的唯一事实来源。两者只要「信号→执行时点、费用、成交量参与率、T+1」一致即可比较。
- A3 评估必须固定：同行业、等预算/等权、同一时点、同费用，预登记样本 ≥20–30 次；不能用 1 天 1 次对照下结论。

## 九、验收标准与测试覆盖（设计级，详细用例见详设）

1. 交易日历：周五→周一；跨节假日；signalDate 非交易日 → 1000；无下一交易日/无日历 → 1000；tradeDate 传入不等于 T+1 → 1000（并给出正确日期）。
2. 创建校验：executionPolicy 只收 NEXT_OPEN；NEXT_OPEN 必填 signalDate、只许 tif=DAY、必须 portfolioId 且组合归属 account；legacy 无新字段照常。
3. 防未来函数：signalDate=T 当天 execute(T) 扫不到该 NEXT_OPEN；execute(T+1) 才成交；`tradeDate/signalDate` 不能 PATCH。
4. 成交：价格 = T+1 open；qty/amount/fees/avgFillPrice/status 与 fills 一致（§七）；ops 有 ORDER_FILLED；凭证→entry；reconcile 三项差 0；chain verify valid。
5. 生命周期：NEXT_OPEN 未成交或部分成交剩余 → 当日末 EXPIRED；legacy GTC 续撮保持；同日重复 execute 不突破参与率额度。
6. 权限：无 TRADE_ORDER 调 create/cancel/amend/execute、以及 POST /trade/fills 被拒；有权限通过。
7. 风控：创建 / 改单 / 执行三处 portfolio 试算；组合归属 account 校验；拒绝不留脏订单。
8. 回归：`ci-local.sh`、`doc-lint`、前端 typecheck/unit/build/E2E、`docker-healthcheck.py`；量化基线 7/79/3 等不变；12-23/24 历史行不改；迁移幂等重跑。
9. 迁移：`run_paper.py` 改走委托链（dry-run 不变；真实模拟盘烟测需用户单独授权），`POST /trade/fills` 停用返回明确 1000；历史 POST 调用方清理完。

## 十、风险、限制与后续

- 需新建/补组合（SIM-QTEST-01/02）才能下 NEXT_OPEN 单；A1 不擅自设限额，额度由用户/种子确定。
- 强制 NEXT_OPEN 的 tif=DAY 是严格评估口径；legacy 订单保持旧语义，二者查询上靠 executionPolicy 区分。
- 成交量参与率上限仍按订单计（不做跨订单共享）；LIMIT 触价与 MARKET 开盘价属于不同价格口径；A1 不改。
- `execute` 的“当日”以参数 tradeDate 为准，不校验系统当前时间；历史回填仍可用；正式日跑由 A3 调度约束。
- `trade_time` 改动只影响新委托链成交；历史行不改。
- 后续（另立阶段/另获确认）：A2 手工决策与 decisionId 强绑定；A3 自动化日跑与评估；A4 官方行业与多根树；A5 告警处置；三期 B 等触发条件。

## 十一、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-25 | 首版：PHASE3-01 A1 设计（NEXT_OPEN 口径、NEXT_OPEN 边界、强制 portfolio 风控、/trade/fills 退役、run_paper 迁移、测试与验收） |
| v1.1 | 2026-12-25 | 增加三期 A 总体设计（联合设计）互链；确认 A1 只覆盖执行口径 |
| v1.2 | 2026-12-26 | 用户确认开发；实现评审修复 execute 日终 EXPIRED 的 account 范围（详见详细设计 v1.1） |
