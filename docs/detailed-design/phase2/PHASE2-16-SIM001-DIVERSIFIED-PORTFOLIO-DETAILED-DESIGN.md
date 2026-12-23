# PHASE2-16 SIM-001 多品类持仓样例与 healthcheck 盘前判定 — 详细设计

> **版本：** v1.0 · 2026-12-23
> **阶段：** PHASE2-16
> **状态：** ✅ 已完成并验证（待验收）
> **上游：** [设计文档](../../design/phase2/PHASE2-16-SIM001-DIVERSIFIED-PORTFOLIO-DESIGN.md)

---

## 一、文件

| 文件 | 内容 |
|------|------|
| `file/phase34_sim001_diversified_instruments.sql` | 从 `market_instrument` 补 6 只 ETF 到 `trade_instrument`（幂等 INSERT IGNORE；已写 db-init 与目录约定） |
| `scripts/seed_sim001_diversified.py` | 8 笔 REAL 委托→撮合→unlock→等 entry 记账→校验 reconcile→打印权重；已有正持仓直接退出 |
| `scripts/docker-healthcheck.py` | PHASE2-16：17:35 采集前，最新预期日线取上一已结算交易日 |

## 二、交易词典补充

`trade_instrument` 原仅 510300（ETF）与 600000（STOCK）。新增 6 只 ETF：159915、510500、510880、511010、512880、518880；字段来自 `market_instrument`，佣金率 0.00025 / 最低 5 / ETF stamp_duty=0 / transfer_fee=0 / lot 100 / t_plus 1；`INSERT IGNORE` 对已有行无影响。

## 三、下单与撮合

- 请求头（直连 9040，PHASE2-14 起写接口需权限）：`X-User-Name: admin`、`X-User-Roles: TRADE_ORDER`；
- 每只：`POST /trade/orders {accountId: SIM-001, code, side: BUY, qty, orderType: MARKET, tradeDate: 2026-12-22}`；
- 一次 `POST /trade/orders/execute?tradeDate=2026-12-22&accountId=SIM-001&participationRate=0.10`（8 笔全部在 10% 成交量上限内）；
- `POST /trade/positions/unlock?tradeDate=2026-12-22&accountId=SIM-001`（unlockedRows=8，买到次日可卖）；
- 轮询 `GET /trade/reconcile?accountId=SIM-001` 直到 diffCash/diffCost/diffPnl=0；
- 用 trade-sim `finalize()` 等 entry 消费并锚定 8 张凭证 + 刷新 202612 期间快照（block 17）；
- 脚本从 `/trade/positions?accountId=SIM-001` 取市值并算权重（按市值倒序）。

## 四、healthcheck 时点判断

```text
if opens[-1] == today and datetime.now().time() < 17:35 and len(opens) > 1:
    pre_collect = True; opens = opens[:-1]
latest_expected = opens[-1]
```

- 17:35 来自 collector 每日调度（`daily_scheduler.py`，日志 `next run 2026-12-23T17:35:00+08:00`）；
- 输出注明：`行情最新交易日 2026-12-22（510300 与交易日历一致；今日 17:35 采集前，按上一已结算交易日）`；
- 17:35 后仍按今日严格比较；没有放宽「历史数据缺失」的判定。

## 五、结果与限制

- 8 只全 FILLED；现持仓 8 只有市值 + 2 只 0 股残留（159949、588000）→ 前端必须过滤 `marketValue>0`；
- `positionCost` = `marketValue` = 181,260.70（当日刚买入，无估值差异）；
- 旧 144 张凭证与历史账未改；新增 8 张凭证、8 条审计、2 个链块（16/17）；
- 该组合为演示/测试数据，不代表策略推荐，也不构成收益承诺；下单日 12-23 但成交行情日为 12-22（历史行情回放）。

## 六、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-23 | 首版：词典/下单脚本/healthcheck 修改与结果 |