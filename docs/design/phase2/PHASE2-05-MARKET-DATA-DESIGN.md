# PHASE2-05 行情数据采集 — 设计文档

> **版本：** v1.3 · 2026-12-15
> **状态：** 日历/标的/日线/复权/分钟/指数/每日调度已实现并真实入库；待验收
> **阶段：** PHASE2-05（交易域数据底座）
> **模块：** 数据采集 + hakira-ledger-trade 查询接口
> **关联：** [ROADMAP](../../requirements/ROADMAP.md) · [ARCHITECTURE](../../design/ARCHITECTURE.md)

---

## 一、总体目标

> **先建立 A 股/ETF 可复现的行情数据底座，再让模拟交易、信号和组合风控使用同一份数据。**

PHASE2-05 的第一交付不是策略，而是：

1. 标的、交易日历、日线、复权因子可重复采集；
2. 数据质量可检查、失败可重试、批次可追溯；
3. 查询接口可供后续模拟器/策略/前端使用；
4. 回放和回测不读取未来数据。

### 当前范围

| 维度 | 本期 |
|---|---|
| 市场 | A 股股票、场内 ETF（上交所/深交所） |
| 数据 | 交易日历、标的、日线、复权因子、停牌/涨跌停状态 |
| 扩展 | 沪深 300/常用 ETF 分钟线；指数行情 |
| 数据源 | AkShare 主；Tushare 可选备用 |
| 存储 | **MySQL 单库**（用户确认） |
| 调度 | 采集 CLI + 本机定时任务；后续接 task 8086 |
| 查询 | trade 服务提供只读接口 |

### 非目标

- 加密货币、外汇、期货、期权；
- Tick / Level-2 / 高频；
- 真实券商下单；
- ClickHouse / Parquet / DuckDB / MinIO；
- Flink / Spark 平台化；
- 策略收益承诺。

---

## 二、数据分层

```text
AkShare / Tushare
        │
        ▼
原始快照 raw snapshot（文件 + 批次号）
        │
        ▼
标准化（代码/日期/单位/复权）
        │
        ▼
MySQL market_* 表
        │
        ├─ 质量检查 / 任务状态
        └─ trade 查询 API
```

原则：

- 原始快照保留，标准化表可重建；
- 原始价与复权因子分列，不把复权价当成交价；
- 采集幂等：同一批次重复执行不产生重复行；
- 数据质量失败不静默跳过，任务标记 FAILED。

---

## 三、MySQL 数据模型

| 表 | 关键字段 | 说明 |
|----|---------|------|
| `market_instrument` | code, name, market, board, asset_type, list_date, delist_date, lot_size, tick_size, price_limit_pct, t_plus, status | 标的元数据 |
| `market_calendar` | trade_date, prev_trade_date, next_trade_date, is_open | 交易日历 |
| `market_daily_bar` | code, trade_date, open, high, low, close, pre_close, volume, amount, turnover_rate, trade_status | 未复权日线 |
| `market_adjust_factor` | code, trade_date, factor, cum_dividend, reason | 复权变更点（稀疏）：股票乘以后复权因子，ETF 累计分红 |
| `market_minute_bar` | code, trade_date, bar_time, interval, open, high, low, close, volume, amount | 分钟线，先小范围 |
| `market_index_bar` | index_code, trade_date, open, high, low, close, volume, amount | 指数日线 |
| `market_collect_job` | job_id, job_type, data_date, status, batch_id, target_code, started_at, finished_at, error_msg | 采集任务（日线按标的记一条） |
| `market_dataset` | dataset_id, data_type, date_from, date_to, row_count, quality_status, created_at | 数据集版本（每次运行一条，结束回写 PASS/WARN/FAIL） |
| `market_quality_report` | batch_id, rule_code, severity, affected_rows, detail, created_at | 质量报告 |
| `market_index` | index_code, index_name, market, category | 指数元数据/名称字典（v1.3；8 个常用指数） |

索引：

- `market_daily_bar`：`UNIQUE(code, trade_date)`，`idx_trade_date`；
- `market_minute_bar`：`UNIQUE(code, trade_date, bar_time, interval)`；
- `market_calendar`：主键 `trade_date`；
- `market_instrument`：主键 `code`，`idx_market_status`。

---

## 四、采集流程

1. 读取交易日历，确定待采日期；
2. 按标的/日期调用 AkShare；
3. 原始响应写入 raw snapshot（JSON/CSV + hash）；
4. 标准化字段，校验代码/日期/数值；
5. 质量规则检查；
6. 事务 upsert 到 MySQL；
7. 写 `market_collect_job` 与 `market_quality_report`；
8. 失败重试，超过阈值标记 FAILED 并保留错误。

### 质量规则（第一版）

| 规则 | 级别 | 处理 |
|------|------|------|
| 主键重复 | 高 | 拒绝批次 |
| OHLC 逻辑违规 | 高 | 拒绝该行并报告 |
| low > high / volume < 0 | 高 | 拒绝该行 |
| 日历缺失 | 中 | 报告，停牌需解释 |
| 复权因子为空 | 中 | 报告，不阻断原始价 |
| 价格/成交额异常跳变 | 中 | 报告，人工确认 |
| 标的退市/停牌 | 低 | 标记 trade_status |

---

### 4.1 数据源与回退（v1.1 实现补充）

AkShare 1.20.x 的东财 push2 行情接口在批量采集时会快速限流（实测连续数次即触发 5–40 分钟拒绝），因此日线按资产类型设回退梯子，任一源失败自动换下一个，全部失败才记任务 FAILED：

| 资产 | 优先级 | 复用接口 |
|------|--------|----------|
| 股票 | 新浪 → 腾讯 → 东财 | `stock_zh_a_hist_sina` / `stock_zh_a_hist_tx` / `stock_zh_a_hist_em` |
| ETF | 腾讯 → 东财 → 新浪 | `stock_zh_a_hist_tx`（3 位小数）/ `fund_etf_hist_em` / `stock_zh_a_hist_sina`（仅 2 位小数，兜底） |

统一口径：volume 为股（东财“手”×100）、amount 为元、turnover_rate 为百分比（新浪/腾讯的换手比例×100；腾讯 ETF 口径不一致，置空）；`pre_close` 取上一未复权收盘，除权除息日按复权数据折算；`trade_status` 由 `round_half_up(pre_close×(1±limit), 最小价位)` 与收盘价比较得出（NORMAL/LIMIT_UP/LIMIT_DOWN，停牌日无行）。

复权因子取新浪 `hfq.js`（每标的一个小文件，不依赖行情接口，避免限流），天然是“变更点”序列：

- 股票：`factor` 为分段常数的乘以后复权因子（除权除息日变化）；
- ETF：`factor` 恒为 1，`cum_dividend` 为累计分红（加法复权）。

复权口径（查询 API 实现）：`hfq` 股票为 close×f_t、ETF 为 close+u_t；`qfq` 股票为 close×f_t/f_latest、ETF 为 close−(u_latest−u_t)。f/u 按日期向前生效。

### 4.2 质量规则的拒绝语义（v1.1 补充）

- HIGH（BAD_ROW/DUP_DATE/OHLC_INVALID/VOLUME_NEGATIVE）：拒绝该标的本次写入，任务 FAILED，质量报告留证；
- MEDIUM（PRICE_JUMP：股票单日涨跌幅超过涨跌停限制 +5 个百分点）与 LOW：写入并报告，数据集记 WARN；
- 无复权事件（如 ETF 无分红）不视为质量问题。

### 4.3 断点续采

每个成功标的记 `market_collect_job(target_code, data_date=截止交易日, status=SUCCESS)`；同截止日重跑默认跳过已成功标的（`--force` 强制重采）。

### 4.4 每日调度（v1.2 补充）

- 采集 CLI：`python -m market_collector sync-daily --incremental`（每个标的只回补最近 30 天窗口）、`sync-index`、`sync-minute --interval 5`；
- 定时脚本：`scripts/market-collect-daily.sh`（`mkdir` 锁防并发；按序执行 calendar → daily → index → minute；`SKIP_DAILY/SKIP_INDEX/SKIP_MINUTE=1` 可跳过某类）；
- cron 建议（交易日收盘后）：`30 17 * * 1-5 cd <repo> && bash scripts/market-collect-daily.sh >> logs/market-cron.log 2>&1`；
- **结算日口径**：15:05 前运行视为当日未收盘，数据截止日回退到上一交易日；只有“截止日匹配 + 收盘后成功完成（或之后日期完成）+ 数据覆盖到截止日”的任务才计入已完成（`completed_settled_codes` + 覆盖度校验），避免盘中运行把当日标记完成导致收盘后漏采；
- 任务 8086 接入（可选）：后续可由 task 服务定时触发同一 CLI。

### 4.5 分钟线与指数（v1.2 补充）

| 项 | 方案 |
|----|------|
| 分钟线范围 | 沪深 300 当前成分股（`index_stock_cons_csindex`，快照落 raw/）+ 常用 ETF 10 只（510300/510050/510500/159915/159919/588000/512880/512690/159949/512100） |
| 分钟线源 | 新浪 `stock_zh_a_hist_min_sina`（1/5/15/30/60 分钟，约最近 2000 根）；默认 5 分钟 |
| 指数 | 默认 8 个：000001 上证指数、399001 深证成指、399006 创业板指、000300 沪深300、000905 中证500、000852 中证1000、000688 科创50、000016 上证50；源：新浪 `stock_zh_a_hist_sina`（与个股同一接口） |
| 单位 | 分钟线 volume 股、amount 元；指数沿用新浪口径（不复权） |
| 截止日过滤 | 只写入 `trade_date <= 结算截止日` 的行，盘中采到的当日未完成 bar 不落库（已落库的旧数据在收盘后重采覆盖） |
| 质量 | `check_minute` / `check_index`：BAD_ROW、DUP_BAR/DUP_DATE、OHLC_INVALID、VOLUME_NEGATIVE（HIGH 拒绝该标的） |
| 断点续采 | 按 job_type + 截止日 + 收盘后完成条件续采；`--force` 强制重采 |
| 已知限制 | 分钟线仅新浪源（无东财回退）；分钟历史约 2000 根；指数为固定清单、不含成分权重 |

## 五、查询接口（trade 服务）

| 方法 | 路径 | 说明 |
|------|------|------|
| GET | `/market/instruments?market=&type=&status=` | 标的列表 |
| GET | `/market/calendar?start=&end=` | 交易日历 |
| GET | `/market/bars/daily?code=&start=&end=&adjust=` | 日线，adjust=none/qfq/hfq |
| GET | `/market/bars/minute?code=&tradeDate=&interval=` | 分钟线 |
| GET | `/market/index/bars?code=&start=&end=` | 指数日线 |
| GET | `/market/jobs?page=&size=` | 采集任务状态 |
| GET | `/market/datasets?dataType=` | 数据集版本/质量 |

约束：

- 只读接口，先不做管理端写操作；
- 分页参数明确，不用假分页；
- 返回字段与 OpenAPI 一致，前端只经网关 9000。

---

## 六、阶段任务与验收

| 任务 | 目标 | 开发 | 测试 | 验收 |
|------|------|:---:|:---:|:---:|
| 元数据与日历 | 标的/日历/采集适配 | [x] | [x] | [ ] |
| 日线与复权 | 2018 至今日线、复权因子 | [x] | [x] | [ ] |
| 质量与重试 | 幂等、重试、质量报告、断点续采 | [x] | [x] | [ ] |
| 每日调度 | 定时增量采集 + 定时任务 | [x] | [x] | [ ] |
| 分钟/指数/查询 API | 小范围分钟线、指数、查询接口 | [x] | [x] | [ ] |

> 勾选规则见 [DOCUMENTATION-STANDARDS.md](../../conventions/DOCUMENTATION-STANDARDS.md)：只有测试报告和验收记录齐全才可标 `[x]`。

---

## 七、验收指标

- 日线覆盖率 ≥ 99%，缺失可解释；
- 重复主键 0，OHLC 违规 0；
- 同一批次重跑结果一致；
- 任一日线可追溯到 raw snapshot / batch_id；
- 模拟器回放指定周不读取未来数据；
- 日线单标的查询 < 500ms（本机 MySQL）。

---

## 八、风险

| 风险 | 影响 | 应对 |
|------|------|------|
| AkShare 限频/字段变更 | 采集中断 | 重试、原始快照、适配层隔离 |
| MySQL 分钟线膨胀 | 查询变慢 | 本期只做小范围；后续再评估列存 |
| 复权价误用 | 记账/回测错 | 原始价、复权因子分离 |
| 退市/停牌缺失 | 回测存活偏差 | 标的表保留 delist/status |
| 定时任务漏跑 | 数据缺口 | 任务表 + 日历补偿 + 告警 |

---

## 九、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-14 | 首版：确定 A 股/ETF、MySQL、数据先行、四个里程碑 |
| v1.1 | 2026-12-15 | 日线/复权实现：多源回退、hfq.js 复权变更点、质量拒绝语义、断点续采 |
| v1.2 | 2026-12-15 | 分钟线（沪深300+常用ETF，5分钟）、指数（8个）、每日调度（增量+脚本+结算日口径） |
| v1.3 | 2026-12-15 | 新增 market_index 名称字典；日线/分钟线/指数响应与任务列表返回中文名称 |