# PHASE2-12 交易执行语义补全 — 测试报告

> **版本：** v1.0 · 2026-12-22
> **阶段：** PHASE2-12
> **状态：** ✅ 开发/测试通过（待验收）
> **设计：** [设计文档](../../design/phase2/PHASE2-12-TRADE-EXECUTION-SEMANTICS-DESIGN.md) · [详细设计](../../detailed-design/phase2/PHASE2-12-TRADE-EXECUTION-SEMANTICS-DETAILED-DESIGN.md)

---

## 一、结论

PHASE2-12 v1.0 已落地并验证：**T+1 可卖冻结 + 日终解锁**、**部分成交 / 撤单余量 / 改单**、**多账户 + TRADE_ACCOUNT 辅助维度 + 账户级对账** 全部通过。实测新开第二个交易账户 SIM-ACCT-02（100,000）并完成买入、T+1 拒绝、解锁、卖出、部分成交、撤单余量、改单、DAY 部分成交过期等流程；两个账户的账户级对账三项差额均为 0；链校验全绿（15 区块 / 315 记录 / 144 凭证）。

## 二、环境与部署

- 迁移 `file/phase30_trade_execution_semantics.sql` 已应用于 dev、uat：trade_order 增加 `filled_amount` / `avg_fill_price`；`auxiliary_dimension` 新增 `TRADE_ACCOUNT`（交易账户），`auxiliary_value` 写入 SIM-001；
- 重建 trade（9040）、entry（9020）Docker 镜像并重启；`docker-healthcheck.py` 通过；
- 测试全部通过 gateway 不用的直连 9040/9020 调用（dev 直连）；未改 SHA/基线以外的旧数据；
- 原有 `trade_order` 140 条 → 147 条、`trade_fill` 135 → 142、`journal_entry` 136 → 144、`trade_account` 1 → 2；
- 测试后 SIM-ACCT-02 持有 510300 19,400 份（qty_available=0，当日买入尚未解锁）、现金 21,207.00；
- **SIM-001 未受影响**：现金 184,245.23，diffCash/diffCost/diffPnl = 0（其历史无维度凭证仍按 SIM-001 归属）。

## 三、T+1 测试（SIM-ACCT-02）

| 步骤 | 结果 |
|------|------|
| 2026-12-22 市价 BUY 510300 100 份（tradeDate=2026-12-22） | 成交 100 @4.06，FILLED；`/trade/positions?accountId=SIM-ACCT-02` → quantity 100，**qtyAvailable 0** |
| 同日再 SELL 100 | 撮合被拒：`可用数量不足（T+1）: 可卖 0，卖出 100`；订单 `REJECTED` |
| `POST /trade/positions/unlock?tradeDate=2026-12-22&accountId=SIM-ACCT-02` | `{tradeDate:2026-12-22, accountId:SIM-ACCT-02, unlockedRows:1}`；随后 qtyAvailable 100 |
| 再 SELL 100 同日 | 成交 @4.06，FILLED（证明 unlock 后才会放行） |

- unlock 幂等（重复调用只影响当前状态；对空仓不明细）；
- 自动解锁方法 `@Scheduled(cron="0 5 15 * * MON-FRI", zone="Asia/Shanghai")` 已注册（本次测试时间 22:xx，未等到自动触发；用解锁接口验证了同一逻辑）；
- 受影响的旧用例：PHASE2-10 测试中“同日买 100→卖 100”的行为按新 T+1 口径不再允许（预期修正）。

## 四、多账户与账簿账户维度

| 步骤 | 结果 |
|------|------|
| `POST /trade/accounts {accountId:"SIM-ACCT-02", name:"模拟账户二号", initialCash:100000}` | resultCode=0，eventId=`EVT-20261222221228694480`；账户行 + TRADE_ACCOUNT 辅助值创建 |
| 等待 ACCOUNT_OPENED 消费 → entry 生成开户凭证 | voucherNo=`PZ-20261222-001`（借 1002 100,000 / 贷 4001 100,000）；两行都写 `journal_entry_line_aux(TRADE_ACCOUNT, SIM-ACCT-02)`；event_consume_log SUCCESS |
| `GET /trade/reconcile?accountId=SIM-ACCT-02`（开户后） | cashAccount/ cashLedger = 100,000，diffCash=0；diffCost=0；diffPnl=0 |
| `GET /trade/reconcile?accountId=SIM-001`（开户后） | 仍 diffCash=0、diffCost=0、diffPnl=0（未把新账户凭证算进来） |
| 交易后 SIM-ACCT-02 | 现金 21,207.00 = 账簿 1002；持仓成本 78,758.00 = 账簿 1101；已实现 −35.00 = 6111；`diffCash/diffCost/diffPnl = 0` |
| `GET /trade/account?accountId=SIM-ACCT-02` | positionCost 78,758，marketValue 78,758，totalEquity 99,965.00；持仓 19,400 |
| `GET /trade/accounts` | 2 个账户（SIM-001、SIM-ACCT-02） |

- 账户级 `positions / accountSummary / reconcileDetail / pnlDaily` 均按 accountId 查询；`GET /trade/positions?accountId=` 可选（不传仍全量）；
- 旧 136 张凭证（无 TRADE_ACCOUNT 维度）的 payload hash 未变；新开户/交易凭证都带 aux；`/chain/verify` 通过；
- 新凭证经链：block 10（开户+买卖 3 凭证+3 审计）→ block 11 期间快照 → block 12（4 凭证+4 审计）→ block 13 期间快照 → block 14/15（迟到 DAY 凭证补锚）→ 最终 **valid=true, blockCount=15, recordCount=315, matchedVouchers=144, mismatchedVouchers=0, matchedPeriods=6**；chain reconcile PASS。

## 五、部分成交 / 撤单余量 / 改单

| 场景 | 测试输入 | 结果 |
|------|---------|------|
| 部分成交（A） | BUY 510300 20,000 份 MARKET，`participationRate=0.000001`（12-22 volume 4,840,924,500 → cap 4,800） | fillQty=4,800 → **PARTIALLY_FILLED**；filled_qty=4,800、filled_amount=19,488.00、avg_fill_price=4.06；fillId `FILL-ORD-…-1` |
| 撤单余量（A） | `POST /trade/orders/{A}/cancel` | → **CANCELLED**，filledQty 保留 4,800（已成交不撤） |
| GTC 续撮（B） | BUY 9,600 MARKET，先 rate 0.000001 → 4,800 PARTIALLY_FILLED；再 execute rate 0.10 | 第二笔 fillQty 4,800 → **FILLED**；fills 两条 `…-1`、`…-2`；filled_qty 9,600 |
| 改单（C） | LIMIT BUY 100 @4.00 → execute：low 4.027>4.00 → skipped；`PATCH /trade/orders/{C} {price:4.03, qty:200}` → execute | 改后 price 4.03、qty 200；成交价 min(4.06,4.03)=**4.03**，200 份，金额 806.00，FILLED |
| DAY 部分成交（D） | BUY 20,000 MARKET，tif=DAY，rate 0.000001 | 成交 4,800 → 当日末 **EXPIRED**（filledQty 保留 4,800，reject_reason `当日有效未成交（DAY）`） |
| 非法改单 | 对 EXPIRED 单 PATCH | 1000「仅 NEW/PARTIALLY_FILLED 委托可改单，当前状态: EXPIRED」 |

- 参与率 cap 公式实测：volume×rate 向下取整手（4800）；
- 交易额核算：A 4800×4.06=19,488.00，佣金 5.00（min 5）；B 同；C 200×4.03=806.00 佣金 5；D 19,488.00 佣金 5；
- 上述成交均成功入账（trade_fill 135→142：7 笔成交：T+1 买卖 2 笔 + A1 + B2 + C1 + D1 = 7），全部凭证入账；
- `filled_amount/avg_fill_price` 查询字段返回一致；`remainingQty` 也在列表/详情返回。

## 六、回归

- `python3 scripts/docker-healthcheck.py`：全部通过（8 应用+采集 / 5 基础设施 / 近 10m ERROR 0 / login / orders total 147 / chain valid / 行情 12-22 / collector next run）；
- `python3 scripts/smoke_accounting.py` PASS；`bash scripts/doc-lint.sh` 0/0；
- `trade-sim/test_signals.py`、`test_paper.py` 等未受影响（本轮未改 Python 测试；`run_paper.py` 已为 T+1 补 unlock 调用，但未回放 120 日窗口）；
- 旧 136 凭证未改；SIM-001 对账仍 0；
- 额外发现：PHASE2-09 `finalize()` 轮询的是 SIM-001 的 reconcile，新账户成交后的凭证异步入账若未完成，可能先锚定而漏一张（测试中第二次 finalize 补锚了 1 张迟到的 DAY 凭证）→ 多账户场景需按账户调用或短暂等待；已记入限制。

## 七、限制与后续

- execute 的 participationRate 上限按「订单每次 execute」计算：同一交易日重复 execute 可多次获得 cap（未做当日累计成交量占用表）——已知简化；
- 改单不留改单历史（仅更新 order 当前值/updated_at）；
- T+1 自动解锁 15:05 未在本次测试时钟点实测（接口逻辑已验证）；
- 多账户场景 `run_paper.finalize` 的 reconcile 轮询仍写死 SIM-001（PHASE2-09 口径）；对其它账户需单独调用 `/chain/anchor`/`/chain/verify`；
- 测试账户 SIM-ACCT-02 留有 19,400 份 510300（可后续用卖出/解锁清掉）；该账户属于 dev 数据，非生产账户；
- `trade-sim` 旧回填/单测未按新 T+1 unlock 重新执行 120 日（回归待后续）。

## 八、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 实现并实测：T+1 可卖冻结/解锁、部分成交/撤单余量/改单、多账户 + TRADE_ACCOUNT 维度 + 账户级对账；回归通过 |