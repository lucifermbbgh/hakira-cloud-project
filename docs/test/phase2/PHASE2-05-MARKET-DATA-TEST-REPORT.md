# PHASE2-05 行情数据采集 — 测试报告

> **版本：** v1.4 · 2026-12-15
> **阶段：** PHASE2-05
> **状态：** 🚧 全部开发/测试项完成（日历/标的/日线/复权/质量/分钟/指数/每日调度）；待验收
> **设计：** [设计文档](../../design/phase2/PHASE2-05-MARKET-DATA-DESIGN.md) · [详细设计](../../detailed-design/phase2/PHASE2-05-MARKET-DATA-DETAILED-DESIGN.md)

---

## 一、结论

已完成并验证：

- AkShare 真实交易日历同步：8797 条（1990-12-19 ~ 2026-12-31）；
- 真实 A 股/ETF 标的：6972 条（5223 股票 + 1749 ETF；2026-12-15 重同步由 6971 增至 6972，新增 1 只）；
- 未复权日线：2018-01-02 ~ 2026-12-15，**6972/6972 只标的、10,905,995 行**；多源回退（新浪/腾讯/东财）；
- 复权因子（新浪 hfq.js 变更点）：63,277 行 / 5,521 只标的（股票乘以后复权因子、ETF 累计分红）；
- 质量规则：HIGH 拒绝该标的、MEDIUM 报告并记 WARN；停牌占位行（OHLC 全 0）识别剔除；
- 查询接口 7 个（标的/日历/日线/分钟线/指数/任务/数据集），日线支持 `adjust=none/qfq/hfq`；
- 分钟线（新浪 5 分钟，沪深 300 成分 + 10 只常用 ETF）：310 只标的、610,700 行、42 个交易日（2026-10-19 ~ 2026-12-15）；
- 指数日线（8 个常用指数）：16,881 行（2018-01-02 ~ 2026-12-14）；
- 每日调度：`sync-daily --incremental`（最近 30 天窗口）+ `sync-index` + `sync-minute`，脚本 `scripts/market-collect-daily.sh`（锁 + SKIP 开关）；结算日口径已验证；
- 采集器单测 25/25；后端冒烟 SMOKE PASSED；doc-lint 0/0；
- 断点续采：同截止日重跑 skipped=6972、processed=0、行数不变；
- 独立源对账：6 只股票 2024 年 1452 个交易日原始收盘价与腾讯 100% 一致；因子推导的 hfq 与新浪 hfq 序列 1694/1694 一致（≤0.01）；
- Knife4j/OpenAPI：行情与交易接口已补中文分组、接口说明、参数说明与示例、响应字段 schema（2026-12-15）。

未完成/边界：

- 采集任务表/质量报告的页面（当前只有接口）；
- 前端行情页（另行 FE 阶段）；
- 分钟线仅新浪源（无东财回退）；分钟历史约 2000 根；指数为固定 8 只清单。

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

### 3.6 分钟线（v1.3）

```bash
cd data-collector
.venv/bin/python -m market_collector sync-minute --interval 5 --workers 3 --sleep 0.03
```

| 项 | 结果 |
|----|------|
| 范围 | 沪深 300 成分 300 只 + 常用 ETF 10 只 = **310 只**（缺失标的 0） |
| 行数 | **610,700 行**（5 分钟） |
| 日期 | 2026-10-19 ~ 2026-12-15，42 个交易日（源约最近 2000 根） |
| 标的构成 | 股票 290,100 行（300 只 × 967 根）、ETF 19,700 行（10 只 × 1970 根） |
| 任务 | MINUTE 310 条全部 SUCCESS，失败 0；数据集 dataset_id=10（PASS，rowCount=606,760） |
| 耗时 | 69 秒（并发 3） |

### 3.7 指数（v1.3）

```bash
.venv/bin/python -m market_collector sync-index
```

| 指数 | 行数 | 区间 |
|------|-----:|------|
| 000001 上证指数 / 399001 深证成指 / 399006 创业板指 / 000300 沪深300 / 000905 中证500 / 000852 中证1000 / 000016 上证50 | 各 2171 | 2018-01-02 ~ 2026-12-14 |
| 000688 科创50 | 1684 | 2020-01-02 ~ 2026-12-14 |
| 合计 | **16,881 行 / 8 个指数** | 数据集 dataset_id=8（PASS），任务 INDEX 8/8 SUCCESS |

### 3.8 每日调度（v1.3）

| 项 | 结果 |
|----|------|
| 增量模式 | `sync-daily --incremental --codes 600000,510300 --force`：各 21 行（近 30 天窗口），总行数保持 10,905,995 不变 |
| 脚本 | `scripts/market-collect-daily.sh`：`bash -n` 通过；`SKIP_DAILY=1 SKIP_INDEX=1 SKIP_MINUTE=1` 跑通（calendar 成功，锁创建/释放正常） |
| 结算日口径 | 15:05 前截止日回退上一交易日；续采仅认「截止日匹配 + 15:05 后（或之后日期）完成 + 日线/指数数据覆盖到截止日」的任务，盘中跑过的历史任务不会被误判为已完成 |
| cron 示例 | `30 17 * * 1-5 cd /Users/hakira/app/hakira-cloud-project && bash scripts/market-collect-daily.sh >> logs/market-cron.log 2>&1` |

### 4.4 采集器单测（25/25）

```bash
cd data-collector
PYTHONPATH=. .venv/bin/python -m unittest discover -s tests -v
```

覆盖：日历/标的归一化（含涨跌停、最小价位）、日线排序去重、坏行/占位行、除权日 pre_close 折算（股票乘以后复权因子、ETF 减法）、涨跌停状态、质量规则级别与 summary、hfq.js 解析、编排（成功/质量拒绝/续采/源失败继续）、分钟线归一化与质量规则、指数质量规则、增量窗口计算（coverage − 30 天）。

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

分钟线与指数（v1.3）：

```json
GET /market/bars/minute?code=600000&tradeDate=2026-12-15&interval=5
{"resultCode":0,"data":{"code":"600000","tradeDate":"2026-12-15","interval":5,"items":[
  {"code":"600000","tradeDate":"2026-12-15","barTime":"09:35:00","intervalMin":5,
   "open":10.21,"high":10.24,"low":10.15,"close":10.24,"volume":3765900,"amount":38433161.62,
   "batchId":"MIN-20261215144601-600000"}, ...]}}
```

```json
GET /market/index/bars?code=000300&start=2024-12-02&end=2024-12-03
{"resultCode":0,"data":{"code":"000300","items":[
  {"indexCode":"000300","tradeDate":"2024-12-02","open":3909.7,"high":3955.12,"low":3902.17,
   "close":3947.63,"volume":19728978400,"amount":368591235991.0,"batchId":"IDX-20261215144549-000300"}]}}
```

- 省略 `tradeDate` 取最近有数据交易日（`/market/bars/minute?code=510300` 返回 2026-12-15）；
- 非法参数：`interval=7` → `1000 业务处理失败：interval 只支持 1/5/15/30/60`；`start=2024-13-01` → `1000 业务处理失败：start 日期格式须为 yyyy-MM-dd`；
- 经网关 9000 调用同样返回（JWT 校验通过）。

---

## 六、在 Knife4j 上直接操作

打开：`http://localhost:9040/doc.html`（直连不需要 JWT）

1. 展开“行情数据”分组；
2. 选择 `GET /market/instruments`，Try it out，page=1、size=20，Execute；
3. 预期 total=6972，items 返回 20 条真实标的；
4. 再试 `/market/bars/daily?code=600000&start=2024-12-02&end=2024-12-03&adjust=hfq`，预期 items 2 条且 close≈152.96；
5. 试 `/market/bars/minute?code=600000&interval=5` 与 `/market/index/bars?code=000300&start=2024-12-02&end=2024-12-03`。

接口说明已写入 OpenAPI（2026-12-15）：左侧分组为「行情数据」「交易」；每个接口有中文摘要/说明；参数带说明与示例；响应为带字段说明的 DTO（`MarketDailyBarResponse`、`MarketMinuteBarResponse`、`MarketIndexBarResponse` 等），`Result/PageResult` 公共字段也有说明。

经网关 9000 的 Swagger 需要先 Authorize Bearer token。

---

## 七、边界

| 可验收 | 不可验收 |
|--------|----------|
| 真实日历/标的/日线/复权/分钟/指数入库 | 前端行情页 |
| 采集幂等、断点续采、失败重试、每日调度脚本 | 定时任务 8086 触发（后续可选） |
| 质量规则与报告 | 实时行情/Level-2 |
| 查询接口（含 adjust/分钟/指数）与 Knife4j 说明 | 分钟线东财回退、分钟更长历史 |
| 采集器 25 条单测、独立源对账 | 交易所逐笔级一致性 |

---

## 八、下一步

PHASE2-05 开发/测试项已完成，等待验收：

1. 用户按 §六 在 Knife4j 验证接口（含新增的复权/分钟/指数）；
2. 验收后进入 PHASE2-04 事件化；
3. 每日定时任务由用户按 §3.8 配置 cron（本机未安装 cron，脚本已就绪）；
4. 前端行情页在接口冻结后另立 FE 阶段。

---

## 九、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-14 | 首版：日历/标的真实同步与幂等验证 |
| v1.1 | 2026-12-14 | 补充 5 个查询接口实测与 Knife4j 操作说明 |
| v1.2 | 2026-12-15 | 日线/复权/质量规则：6972 标的、10,905,995 行、63,277 因子变更点；失败与重试、续采、独立源对账、单测 21/21、adjust 接口 |
| v1.3 | 2026-12-15 | 分钟线 310 只 / 610,700 行、指数 8 个 / 16,881 行、每日调度增量与结算日口径、Knife4j 接口说明补齐、单测 25/25 |
| v1.4 | 2026-12-15 | 响应返回中文名称（日线 name=浦发银行、分钟 name=沪深300ETF华泰柏瑞、指数 name=沪深300、任务 targetName）；新增 market_index 字典（8 条） |
