# PHASE2-16 SIM-001 多品类持仓样例与 healthcheck 盘前判定 — 测试报告

> **版本：** v1.0 · 2026-12-23
> **阶段：** PHASE2-16
> **状态：** ✅ 已完成并验证（待验收）
> **设计：** [设计文档](../../design/phase2/PHASE2-16-SIM001-DIVERSIFIED-PORTFOLIO-DESIGN.md) · [详细设计](../../detailed-design/phase2/PHASE2-16-SIM001-DIVERSIFIED-PORTFOLIO-DETAILED-DESIGN.md)

---

## 一、结论

SIM-001 已从「全 0 持仓 + 7 片等分误导」变成 **8 只有真实市值、权重有明显梯度的多品类持仓**：宽基/成长/红利/黄金/国债/中盘/行业/个股，权重 29.12% → 3.50%；同时把 `trade_instrument` 从 2 只补到 8 只，并修复了交易日 17:35 采集前 healthcheck 的行情新鲜度误报。

## 二、执行与数据

- 起始：现金 184,245.23；`/trade/positions?accountId=SIM-001` 7 条全部 quantity=0；可交易词典仅 510300、600000；
- 词典补充后：trade_instrument 8 只（新增 159915/510500/510880/511010/512880/518880，均为 ETF）；
- 通过真实 API 下 8 笔 MARKET BUY（tradeDate=2026-12-22，X-User-Roles: TRADE_ORDER）：

| 代码 | 名称 | 品类 | 数量 | 市值 | 权重 |
|------|------|------|-----:|-----:|-----:|
| 510300 | 沪深300ETF华泰柏瑞 | 宽基 | 13,000 | 52,780.00 | 29.12% |
| 159915 | 创业板ETF易方达 | 成长 | 15,000 | 35,595.00 | 19.64% |
| 510880 | 红利ETF华泰柏瑞 | 红利 | 8,000 | 27,392.00 | 15.11% |
| 518880 | 黄金ETF华安 | 商品 | 3,000 | 22,221.00 | 12.26% |
| 511010 | 国债ETF国泰 | 债券 | 100 | 14,080.70 | 7.77% |
| 510500 | 中证500ETF南方 | 中盘 | 2,000 | 13,224.00 | 7.30% |
| 512880 | 证券ETF国泰 | 行业 | 10,000 | 9,620.00 | 5.31% |
| 600000 | 浦发银行 | 个股 | 600 | 6,348.00 | 3.50% |

- `POST /trade/orders/execute?tradeDate=2026-12-22&accountId=SIM-001&participationRate=0.10` → scanned=8、filled=8、rejected=0、skipped=0、expired=0；
- `POST /trade/positions/unlock?...` → unlockedRows=8；8 只持仓 qtyAvailable = 各自 quantity；
- `GET /trade/reconcile?accountId=SIM-001` → cashAccount=cashLedger=2,929.96；positionCost=costLedger=181,260.70；realizedPnl=pnlLedger=−15,809.34；**diffCash=diffCost=diffPnl=0**；
- `GET /trade/account?accountId=SIM-001` → cash 2,929.96，positionCost 181,260.70，marketValue 181,260.70，totalEquity 184,190.66，positionCount=10；
- **`/trade/positions?accountId=SIM-001` 返回 10 行，其中 8 行有市值，另 2 行 `quantity=0` 旧残留：159949 创业板50ETF华安、588000 科创50ETF华夏** → 前端图表必须过滤 `marketValue>0`，否则仍会有 0 值图例/切片。

## 三、账务 / 存证

- `trade_order` 148→156（+8）、`trade_fill` 142→150（+8）、`journal_entry` 144→152（+8）；旧 144 张凭证未改；
- 经 trade-sim `finalize()` 锚定后：`/chain/verify` valid=true、blockCount 15→17、recordCount 315→332、matchedVouchers 152、matchedPeriods 6、unanchoredVouchers 0；
- 新凭证全部带 TRADE_ACCOUNT=SIM-001 辅助维度，账户级对账 0 差错。

## 四、healthcheck 盘前修正

- 买入后第一次跑（12-23 上午）：`[FAIL] 行情未补齐：交易日历最新=2026-12-23，510300 日线最新=None` —— 不是数据缺失，是 collector 17:35 才采当日行情；
- 修正 `scripts/docker-healthcheck.py`：本地时间 <17:35 且日历最新=今天时，预期日线取上一个已开市交易日；17:35 后仍严格按今天；
- 复跑：**全部通过**；输出 `[OK] 行情最新交易日 2026-12-22（510300 与交易日历一致；今日 17:35 采集前，按上一已结算交易日）`；其它项：8/8 应用、5/5 基础设施、近 10m ERROR/Exception 0、login OK、orders total=156、chain valid blocks=17 records=332 matchedVouchers=152、collector next run 17:35；
- `bash scripts/doc-lint.sh`：0 error / 0 warning。

## 五、备注

- 该组合是用户指定用途的**样例数据**：为饼图演示构造，不是策略推荐；买入按 12-22 行情回放（下单时间 12-23），现价=成本价故 unrealizedPnl=0；
- 数据变更仅 sim001（dev），已写入 `scripts/seed_sim001_diversified.py` 与 `file/phase34_sim001_diversified_instruments.sql` 供复现；
- 本次没有修前端饼图（Kimi 负责）；给 Kimi 的修改提示通过 outbox DS-20261223-001 发送。

## 六、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-23 | 首版：SIM-001 8 只样例持仓 + 链校验 + healthcheck 盘前修正实测 |