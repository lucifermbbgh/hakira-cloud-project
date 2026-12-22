# PHASE2-10 委托管理 — 测试报告

> **版本：** v1.0 · 2026-12-22
> **阶段：** PHASE2-10
> **状态：** ✅ 开发/测试通过（待验收）
> **设计：** [设计文档](../../design/phase2/PHASE2-10-ORDER-MANAGEMENT-DESIGN.md) · [详细设计](../../detailed-design/phase2/PHASE2-10-ORDER-MANAGEMENT-DETAILED-DESIGN.md)

---

## 一、结论

PHASE2-10 v1.0 完成：Java trade 域新增完整的委托生命周期 API（下单 / 撤单 / 详情 / 查询 / 按日撮合执行），成交复用既有 book() → outbox → Kafka → entry 凭证链路。实测 7 笔手工委托（5 笔主流程 + 2 笔边界校验）覆盖 NEW / FILLED / CANCELLED / EXPIRED，限价单按「触达价」、市价单按开盘价成交；成交 2 笔并生成凭证 PZ-20261214-001/002；对账三项差额仍为 0。同时修复了「期间内新增凭证导致期间快照 hash 过期、verify 变红」的问题：期间快照可追加 `period@status#N`，verify 以最新快照为准。

## 二、环境与构建

- 服务：trade 9040（重启，PID 73684）、entry 9020（重启，PID 74055，`--workflow.enabled=true`）；gateway/auth/stock 保持在线；
- 构建：`mvn -q -Dmaven.repo.local=.../.m2repo -DskipTests -pl hakira-ledger-trade -am clean package`、`-pl hakira-ledger-entry -am clean package`；
- 迁移 `file/phase29_order_management.sql` 应用到 `hakira_ledger_dev` 与 `hakira_ledger_uat`（重复执行无报错）；
- 新增 trade_order 列：source / strategy / tif / portfolio_id / created_by / updated_at；索引 idx_trade_order_status_date。

## 三、接口功能测试

### 3.1 下单前风控拒绝（不落单）

`POST /trade/orders {code:"510300", side:"BUY", qty:50000, orderType:"LIMIT", price:4.0, tradeDate:"2026-12-14", portfolioId:"PF-PAPER"}`

→ `resultCode=1`：`业务处理失败：风控试算未通过: MAX_ORDER_AMOUNT(单笔委托金额 200000.00 超过上限 150000.00); MAX_SINGLE_WEIGHT(委托后单标的权重 108.55% 超过上限 50.00%); MAX_TOTAL_POSITION(委托后总仓位 108.55% 超过上限 100.00%); INSUFFICIENT_CASH(可用现金 184253.93 不足委托金额 200000.00)`（无订单创建）。

### 3.2 7 笔手工委托（全部写入 trade_order）

| # | orderId | 方向 / 代码 | 类型 / 价格 / qty | tif | 结果 | 说明 |
|---|---------|------------|-------------------|-----|------|------|
| B | ORD-20261222175843502134 | BUY 510300 | LIMIT 4.000 / 100 | GTC | CANCELLED | 12-14 low=4.057>4.000 → execute skipped（仍 NEW）；cancel 成功；重复 cancel 返回 1000「仅待成交（NEW）委托可撤单，当前状态: CANCELLED」 |
| C | ORD-20261222180048436027 | BUY 510300 | LIMIT 4.000 / 100 | DAY | EXPIRED | execute → skipped + 批量过期；reject_reason「当日有效未成交（DAY）」 |
| D1 | ORD-20261222180048188884 | BUY 510300 | LIMIT 4.057 / 100 | GTC | FILLED | 12-14 open 4.070 / low 4.057 → 成交价 min(4.07, 4.057)=**4.057**；amount 405.70；commission 5.00；fillId **FILL-ORD-20261222180048188884**；凭证 **PZ-20261214-001** |
| D2 | ORD-20261222180048392780 | SELL 510300 | MARKET / 100 | GTC | FILLED | 12-14 open 4.070 → 成交价 **4.07**；amount 407.00；commission 5.00；fillId **FILL-ORD-20261222180048392780**；凭证 **PZ-20261214-002** |
| E | ORD-20261222180111176872 | BUY 510300 | LIMIT 4.000 / 100 | GTC | CANCELLED | 带 portfolioId=PF-PAPER，风控试算 allowed → 创建 NEW → cancel 成功 |

- 将 B/D1/D2 作为一次买入+卖出往返：cost 405.70+5.00，收入 407.00−5.00 → 现金净减少 8.70（184,253.93 → 184,245.23）；
| F（边界） | ORD-20261222180450810023 | BUY 510300 | MARKET / 100 | GTC | CANCELLED | tradeDate=2026-12-13（周日）：初版因 market_calendar 无该日行被放行创建 NEW；随即取消；修复校验后重试同日创建 → 1000「非交易日（或不在交易日历内）」 |
| G（边界） | ORD-20261222180516799971 | BUY 510300 | LIMIT 4.000 / 100 | GTC | CANCELLED | 验证修复后 2026-12-14（日历内）仍可正常创建 → cancel |

- `GET /trade/orders?source=MANUAL` → 7 条（2 FILLED、4 CANCELLED、1 EXPIRED）；`?status=NEW` → 0；`GET /trade/orders` total 140（133 FILL + 7 MANUAL）；
- `GET /trade/orders/{id}` 含 `fills`、voucherNo、entryId（D1/D2 成交后 3 秒内已关联）；
- 字段校验实测：qty 非 lot 倍数 → 1000「数量必须是 100 的整数倍」；LIMIT 缺 price → 1000「限价单必须提供正数 price」；非交易日 2026-12-13 → 修复后 1000。

### 3.3 对账与账务（测试后）

| 项 | 测试前 | 测试后 |
|----|-------:|-------:|
| trade_fill | 133 | **135** |
| journal_entry | 134 | **136** |
| trade_order | 133 | **140** |
| audit_log | 151 | **153** |
| 现金（SIM-001） | 184,253.93 | **184,245.23** |
| 已实现损益 | −15,746.07 | **−15,754.77** |
| 对账 diffCash / diffCost / diffPnl | 0 / 0 / 0 | **0 / 0 / 0** |

仓位回到 0（100 份买入后卖出）；risk_alert 仍为 11 条（无新增）；

### 3.4 期间快照过期与修复（实测发现）

- 2 张新凭证（202612）入链后：block 8 = MIXED 4 条（2 凭证 + 2 审计）；此时 `/chain/verify` → `valid=false`、`matchedPeriods=5, mismatchedPeriods=1`（旧的 `202612@OPEN` 快照与当前期间汇总不一致），`/chain/reconcile` FAIL（matchedVouchers 136 / mismatched 0，但 valid=false）；
- 修复（entry 重启）：`POST /chain/anchor {period:"202612"}` → block 9 新增 1 条 PERIOD，bizKey **202612@OPEN#2**；`GET /chain/verify` → `valid=true, chainValid=true, blockCount=9, recordCount=296, voucherRecords=136, matchedVouchers=136, mismatchedVouchers=0, matchedAudit=153, mismatchedAudit=0, matchedPeriods=6, mismatchedPeriods=0, unanchoredVouchers=0, unanchoredAuditEvents=0`；
- `/chain/reconcile` → `CR-20261222180253390500 PASS`（matchedVouchers 136, mismatchedVouchers 0）；
- 旧区块 1–7 哈希不变；新 block 8 hash 0a619461c98ee40d…，block 9 hash d5d82e0cb22a65a4…；
- `run_paper.finalize()` 已补 PERIOD_MISMATCH → anchor 期间的处理；对当前状态调用 finalize 幂等通过（reconcile 0、verify valid、chain reconcile PASS）。

### 3.5 过程中修复的问题

1. `TradeOrderMapper.expireDayOrders` 注解中 `trade_date &lt;= #{tradeDate}` 未包在 `<script>` 里 → MySQL 语法错误（`&lt;=` 原样进 SQL）→ 已改为 `<=`；
2. trade 重启时旧进程未及时退出导致端口占用、且覆盖运行中的 jar 引发 `NoClassDefFoundError` → 改为停服并确认端口释放后再 `clean package`；最终 trade PID 73684、entry PID 74055 正常；
3. 新增 `TradeOrderController` 的 `@RequestBody` 与 OpenAPI `RequestBody` 注解冲突 → 改用唯一 Spring `@RequestBody`（OpenAPI 描述放在 @Operation 中）；
4. 非交易日校验最初只判 `is_open=0`，而 `market_calendar` 只含开市日（全表无 is_open=0）→ 周末日期被放行下单；改为「日历无该日行亦拒绝」后重启，实测 2026-12-13 → 1000；

## 四、回归

- `python3 scripts/smoke_accounting.py` PASS（含 chain verify & proof）；
- `bash scripts/doc-lint.sh` 0 error / 0 warning；
- `trade-sim/test_paper.py` 3/3、`test_signals.py` 4/4、`test_rules.py` 9/9；
- `/trade/orders?page=1&size=1` 仍可用（total 140）；旧 133 条 FILL 行保持 FILLED/source=FILL；
- `GET /trade/portfolio/PF-PAPER` 正常；PF-001 未改；`GET /trade/reconcile?accountId=SIM-001` diff 0。

## 五、对 dev 数据基线的影响

- trade_order 133→140（+7 MANUAL：2 FILLED、4 CANCELLED、1 EXPIRED）；trade_fill 133→135；journal_entry 134→136；audit_log 151→153；
- SIM-001 现金 184,253.93→184,245.23；realized −15,746.07→−15,754.77；持仓 0；
- chain_block 7→9（+block 8 MIXED 4 条、+block 9 PERIOD 202612@OPEN#2），chain_record 291→296；verify 全绿；
- `trade_order` 新增列对旧行的默认值：source=FILL、tif=GTC、updated_at=迁移时刻；
- 新增迁移 `file/phase29_order_management.sql`（已登记 db-init、目录约定；uat 同步已执行）。

## 六、限制

- 整笔成交/整笔拒绝，无部分成交、改单；按日 EOD 撮合；不处理盘中序列；
- 不带 portfolioId 的委托只校验资金/持仓/整手，不走组合限额；建议前端带 PF-PAPER；
- T+1 仍由交易时段策略约束，Java 层未强制（trade_position.qty_available == qty_total）；
- 期间快照追加依赖再次调用 `anchor {period}`（日终 finalize 已处理；单独调用 `/chain/anchor` 无 period 不会自动刷新期间）；
- 前端类型/页面需 Kimi 按 API-DOCUMENT v3.30 更新并重新生成类型；`run_paper.py` 尚未改用委托 API。

## 七、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：5 笔委托全生命周期、风控拒绝、对账/凭证、期间快照版本化修复与回归 |