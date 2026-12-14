# PHASE2-05 行情数据采集 — 测试报告

> **版本：** v1.1 · 2026-12-14
> **阶段：** PHASE2-05
> **状态：** 🚧 日历/标的真实同步通过；日线/分钟未开始
> **设计：** [设计文档](../../design/phase2/PHASE2-05-MARKET-DATA-DESIGN.md) · [详细设计](../../detailed-design/phase2/PHASE2-05-MARKET-DATA-DETAILED-DESIGN.md)

---

## 一、结论

已完成并验证：

- AkShare 真实交易日历同步：8797 条；
- AkShare 真实 A 股/ETF 标的同步：6971 条（5223 股票 + 1748 ETF）；
- 重复同步计数不增加，幂等成立；
- 5 个查询接口可经网关和 Knife4j 直接访问；
- 采集器归一化单测 3/3。

未完成：

- 日线、复权因子、分钟线、指数；
- 数据质量报告/覆盖率；
- 每日调度；
- 真实行情的业务页面（当前只有接口）。

因此 PHASE2-05 的“测试/验收”仍不勾选；本次可验收的是“日历/标的真实采集”。

---

## 二、真实同步记录

| 数据 | 批次 | 拉取 | 入库 | 重复后总数 |
|------|------|-----:|-----:|-----------:|
| 交易日历 | CAL-20261214175229 | 8797 | 8797 | 8797 |
| 标的（失败重试） | INS-20261214175153 | 7330 | 6971 | 6971 |
| 标的（幂等复跑） | INS-20261214175231 | 7330 | 6971 | 6971 |

标的构成：

| 市场 | 数量 |
|------|-----:|
| SSE | 2318 |
| SZSE | 4653 |
| 合计 | 6971 |

数据库核对 SQL：

~~~sql
SELECT COUNT(*), MIN(trade_date), MAX(trade_date) FROM market_calendar;
SELECT COUNT(*), SUM(asset_type='STOCK'), SUM(asset_type='ETF') FROM market_instrument;
SELECT market, COUNT(*) FROM market_instrument GROUP BY market;
~~~

---

## 三、接口实测

一键脚本：

~~~bash
bash scripts/test_market_api.sh
~~~

当前真实响应（节选）：

~~~text
[200] /market/instruments?page=1&size=20
"total":6971,
"items":[{"code":"510010","name":"180治理ETF交银","assetType":"ETF",...}]

[200] /market/calendar?start=2026-12-01&end=2026-12-31
"data":[{"tradeDate":"2026-12-01","prevTradeDate":"2026-11-30",...}]

[200] /market/jobs?page=1&size=20
"items":[{"jobType":"INSTRUMENT","batchId":"INS-20261214175231","status":"SUCCESS"},...]
~~~

说明：

- 日线接口当前仍返回空数组，因为日线采集尚未开发；
- 任务表里第一条 CALENDAR 是 AkShare 接口改名导致的 FAILED，已修复后成功；保留失败记录用于审计。

---

## 四、在 Knife4j 上直接操作

打开：

~~~text
http://localhost:9040/doc.html
~~~

操作步骤：

1. 展开“行情数据”分组；
2. 选择 GET /market/instruments；
3. 点击 Try it out；
4. page=1，size=20；
5. Execute。

预期：total=6971，items 返回 20 条真实标的。

其他可试：

~~~text
GET /market/calendar?start=2026-12-01&end=2026-12-31
GET /market/jobs?page=1&size=20
GET /market/bars/daily?code=600000&start=2026-12-01&end=2026-12-31
~~~

直连 9040 的 Knife4j 不需要 JWT；经网关 9000 的 Swagger 需要 Authorize Bearer token。

---

## 五、边界

| 可验收 | 不可验收 |
|--------|----------|
| 真实日历/标的入库 | 日线/分钟行情 |
| 重复同步幂等 | 复权/数据质量 |
| 查询接口/Knife4j 操作 | 每日自动调度 |
| 采集器代码/单测 | 前端页面 |

---

## 六、下一步

按 PHASE2-05 阶段任务继续：

1. 日线采集与复权因子；
2. 数据质量规则；
3. 每日调度/失败重试；
4. 分钟线与指数；
5. 前端行情页在接口冻结后另立 FE 阶段。
