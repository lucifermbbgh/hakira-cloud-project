# PHASE2-05 行情数据采集 — 测试报告

> **版本：** v1.2 · 2026-12-15
> **阶段：** PHASE2-05
> **状态：** 🚧 日历/标的/日线/复权/质量规则完成；分钟/指数/每日调度未开始
> **设计：** [设计文档](../../design/phase2/PHASE2-05-MARKET-DATA-DESIGN.md) · [详细设计](../../detailed-design/phase2/PHASE2-05-MARKET-DATA-DETAILED-DESIGN.md)

---

## 一、结论

已完成并验证：

- AkShare 真实交易日历同步：8797 条（1990-12-19 ~ 2026-12-31）；
- 真实 A 股/ETF 标的：6972 条（5223 股票 + 1749 ETF；2026-12-15 重同步由 6971 增至 6972，新增 1 只）；
- 未复权日线：2018-01-02 ~ 2026-12-15，**6972/6972 只标的、10,905,995 行**；多源回退（新浪/腾讯/东财）；
- 复权因子（新浪 hfq.js 变更点）：63,277 行 / 5,521 只标的（股票乘以后复权因子、ETF 累计分红）；
- 质量规则：HIGH 拒绝该标的、MEDIUM 报告并记 WARN；停牌占位行（OHLC 全 0）识别剔除；
- 查询接口 5 个，日线支持 `adjust=none/qfq/hfq`；
- 采集器单测 21/21；后端冒烟 SMOKE PASSED；doc-lint 0/0；
- 断点续采：同截止日重跑 skipped=6972、processed=0、行数不变；
- 独立源对账：6 只股票 2024 年 1452 个交易日原始收盘价与腾讯 100% 一致；因子推导的 hfq 与新浪 hfq 序列 1694/1694 一致（≤0.01）。

未完成：

- 分钟线、指数；
- 每日调度（定时增量）；
- 采集任务表/质量报告的页面（当前只有接口）；
- 前端行情页（另行 FE 阶段）。

---

## 二、日历与标的同步记录

| 数据 | 批次 | 拉取 | 入库 | 重复后总数 |
|------|------|-----:|-----:|-----------:|
| 交易日历 | CAL-20261214175229 | 8797 | 8797 | 8797 |
| 标的（失败重试） | INS-20261214175153 | 7330 | 6971 | 6971 |
| 标的（幂等复跑） | INS-20261214175231 | 7330 | 6971 | 6971 |
| 标的（2026-12-15 重同步，含涨跌停/最小价位修正与新增 1 只） | INS-20261215104335 | 7331 | 6972 | 6972 |

2026-12-15 重同步同时修正了标的元数据：创业板/科创板 20%、主板 ST 5%、其余 10%；ETF `tick_size=0.001`、股票 `0.01`。

---

## 三、日线采集与回填

### 3.1 一次回填运行（建议基线）

```bash
cd data-collector
.venv/bin/python -m market_collector sync-daily --start 2018-01-01 --workers 4 --sleep 0.05 --retries 3
```

运行结果（批次 DAY-20261215104629，dataset_id=5）：

```json
{"requested": 6972, "skipped": 16, "processed": 6953, "failed": 3, "rows": 10869022,
 "sources": {"sina": 5211, "tencent": 1741, "eastmoney": 1},
 "failures": ["688089","688143","688173"], "quality_status": "FAIL", "elapsed_seconds": 2268.9}
```

耗时 37 分 49 秒；随后 3 只失败标的重跑成功（批次 DAY-20261215112444，3817 行，源：新浪）。失败原因见 §4.3。

### 3.2 覆盖率核对（SQL 结果）

```sql
SELECT COUNT(*) rows_, COUNT(DISTINCT code) codes_, MIN(trade_date), MAX(trade_date) FROM market_daily_bar;
SELECT COUNT(*) AS no_bar_codes FROM market_instrument i
  WHERE NOT EXISTS (SELECT 1 FROM market_daily_bar b WHERE b.code=i.code);
```

| 指标 | 结果 |
|------|------|
| 日线行数 | 10,905,995 |
| 有日线的标的 | 6972 / 6972（100%） |
| 日期范围 | 2018-01-02 ~ 2026-12-15 |
| 无日线标的 | 0 |
| 复权因子变更点 | 63,277 行 / 5,521 只标的 |
| 数据表体积（market_* 合计） | 约 2.0 GB |
| 原始快照（raw/，gitignore） | 390 MB / 13,986 个文件 |

### 3.3 口径

| 字段 | 口径 |
|------|------|
| open/high/low/close | 未复权价（元），保留 4 位 |
| pre_close | 上一未复权收盘；除权除息日按复权数据折算 |
| volume | 股（东财“手”×100） |
| amount | 元 |
| turnover_rate | 百分比；腾讯 ETF 口径不一致置空 |
| trade_status | NORMAL / LIMIT_UP / LIMIT_DOWN（按 `round_half_up(pre_close*(1±limit), 最小价位)` 比较） |
| market_adjust_factor | 股票 factor 为分段常数乘以后复权因子；ETF factor=1、cum_dividend 为累计分红；按日期向前生效 |

### 3.4 断点续采

同截止日再次运行：

```json
{"requested": 6972, "skipped": 6972, "processed": 0, "failed": 0, "rows": 0, "quality_status": "PASS"}
```

### 3.5 独立源对账（抽样）

- 原始收盘价：600036/601318/000858/002594/300059/688111 在 2024 年共 1452 个交易日，DB 与腾讯源 **1452/1452 完全一致（≤0.005）**；
- 复权：按 DB（未复权 close × 生效因子）计算的 hfq 与新浪 hfq 序列在 7 只标的 1694 个交易日 **1694/1694 一致（≤0.01）**；
- 注意：**不同源的后复权基准不同**（腾讯与新浪对同一只股票的 hfq 数值不同），跨源只能核对原始价或同一源口径。

---

## 四、质量规则与实测

### 4.1 规则

| 规则 | 级别 | 处理 |
|------|------|------|
| BAD_ROW（日期/OHLC 缺失或非数值） | HIGH | 拒绝该标的写入 |
| DUP_DATE（同 code 同日重复） | HIGH | 拒绝该标的写入 |
| OHLC_INVALID（low>high 或价格非正等） | HIGH | 拒绝该标的写入 |
| VOLUME_NEGATIVE | HIGH | 拒绝该标的写入 |
| PRICE_JUMP（股票单日涨跌幅超过限制+5 个百分点） | MEDIUM | 写入并报告 |
| SUSPENDED_ROW（OHLC 全 0 且成交量 0 的停牌占位行） | LOW | 剔除该行并报告 |
| EMPTY_DATA（源未返回任何有效行） | MEDIUM | 报告 |

### 4.2 实测分布（截至 2026-12-15）

| 规则 | 级别 | 报告条数 | 影响行数 | 说明 |
|------|------|---------:|---------:|------|
| OHLC_INVALID | HIGH | 3 | 3 | 688089/688143/688173 在 2024-11-06 的新浪停牌占位行；已按 SUSPENDED_ROW 规则修复并重跑成功 |
| SUSPENDED_ROW | LOW | 3 | 3 | 重跑后识别剔除 |
| PRICE_JUMP | MEDIUM | 311 | 3972 | 主要为新股首日及 20% 限制标的的正常大幅波动，写入并报告 |
| NO_FACTOR | LOW | 4 | 4 | 规则已下线（无分红事件不算质量问题），历史记录保留 |

### 4.3 失败与修复记录

首次回填 3 只标的因 `OHLC_INVALID` 被拒绝（任务 FAILED，质量报告写入高优先级记录）。定位为新浪对个别停牌日返回 `open=high=low=0, volume=0` 的占位行；腾讯源无该日行。修复：`normalize_daily_rows` 识别并剔除该占位行，记 `SUSPENDED_ROW` LOW。重跑 3 只标的（3,817 行）成功。**保留 3 条 FAILED 任务与 HIGH 质量报告作为审计证据，不删除。**

### 4.4 采集器单测（21/21）

```bash
cd data-collector
PYTHONPATH=. .venv/bin/python -m unittest discover -s tests -v
```

覆盖：日历/标的归一化（含涨跌停、最小价位）、日线排序去重、坏行/占位行、除权日 pre_close 折算（股票乘以后复权因子、ETF 减法）、涨跌停状态、质量规则级别与 summary、hfq.js 解析、编排（成功/质量拒绝/续采/源失败继续）。

---

## 五、接口实测

登录后经网关 9000 调用（脚本 `bash scripts/test_market_api.sh`）：

```text
[200] /market/instruments?page=1&size=20      data.total=6972
[200] /market/calendar?start=2026-12-01&end=2026-12-31   返回 23 个交易日
[200] /market/bars/daily?code=600000&start=2024-12-02&end=2024-12-03   items=2（未复权）
[200] /market/bars/daily?...&adjust=hfq      close=152.9622/155.5412（=原价×16.1182559331）
[200] /market/bars/daily?...&adjust=qfq      close=8.7952/8.9434（=原价×f/f_latest）
[200] /market/jobs?page=1&size=20            含 targetCode、dataDate=2026-12-15
[200] /market/datasets?dataType=DAILY        7 条运行批次，含 rowCount/qualityStatus
```

```json
GET /market/bars/daily?code=600000&start=2024-12-02&end=2024-12-03&adjust=hfq
{"resultCode":0,"data":{"code":"600000","adjust":"hfq","items":[
  {"tradeDate":"2024-12-02","open":152.3175,"high":153.1234,"low":151.0281,"close":152.9622,
   "preClose":152.4787,"volume":46604260,"amount":440070881.00,"turnoverRate":0.158776,
   "tradeStatus":"NORMAL","adjustFactor":16.1182559331,"batchId":"DAY-20261215104356-600000"},
  {"tradeDate":"2024-12-03","open":152.4787,"high":155.5412,"low":151.6728,"close":155.5412, ...}]}}
```

ETF 复权（510300）：`hfq` close=4.7000（=原价 4.031+累计分红 0.669）；`qfq` close=3.8200（=原价 −(0.880−0.669)）。

错误分支：

```json
GET /market/bars/daily?...&adjust=bad → {"resultCode":1,"errorCode":"1000","errorInfo":"业务处理失败：adjust 只支持 none/qfq/hfq"}
```

响应的 `data` 在原实现中是数组，v1.1 起按详细设计改为 `{code, adjust, items}`；当前没有前端调用方，未见兼容问题。

---

## 六、在 Knife4j 上直接操作

打开：`http://localhost:9040/doc.html`（直连不需要 JWT）

1. 展开“行情数据”分组；
2. 选择 `GET /market/instruments`，Try it out，page=1、size=20，Execute；
3. 预期 total=6972，items 返回 20 条真实标的；
4. 再试 `/market/bars/daily?code=600000&start=2024-12-02&end=2024-12-03&adjust=hfq`，预期 items 2 条且 close≈152.96。

经网关 9000 的 Swagger 需要先 Authorize Bearer token。

---

## 七、边界

| 可验收 | 不可验收 |
|--------|----------|
| 真实日历/标的/日线/复权入库 | 分钟线、指数 |
| 采集幂等、断点续采、失败重试 | 每日定时调度 |
| 质量规则与报告 | 前端行情页 |
| 查询接口（含 adjust）与 Knife4j 操作 | 实时行情/Level-2 |
| 采集器 21 条单测、独立源对账 | 交易所逐笔级一致性 |

---

## 八、下一步

按 PHASE2-05 阶段任务继续：

1. 每日调度与增量采集（cron + 仅补最近区间）；
2. 分钟线、指数与对应查询接口；
3. 前端行情页在接口冻结后另立 FE 阶段；
4. 保留独立源对账作为日线质量的周期检查。

---

## 九、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-14 | 首版：日历/标的真实同步与幂等验证 |
| v1.1 | 2026-12-14 | 补充 5 个查询接口实测与 Knife4j 操作说明 |
| v1.2 | 2026-12-15 | 日线/复权/质量规则：6972 标的、10,905,995 行、63,277 因子变更点；失败与重试、续采、独立源对账、单测 21/21、adjust 接口 |
