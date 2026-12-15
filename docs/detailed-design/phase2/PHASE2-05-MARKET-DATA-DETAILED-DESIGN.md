# PHASE2-05 行情数据采集 — 详细设计

> **版本：** v1.3 · 2026-12-15
> **状态：** 日历/标的/日线/复权/分钟/指数/每日调度已实现并真实入库；待验收
> **阶段：** PHASE2-05
> **模块：** 数据采集 CLI + hakira-ledger-trade 查询接口
> **上游：** [设计文档](../../design/phase2/PHASE2-05-MARKET-DATA-DESIGN.md)

---

## 一、模块与目录

```text
data-collector/
├── market_collector/
│   ├── __main__.py
│   ├── cli.py            # sync-calendar / sync-instruments / sync-daily
│   ├── config.py
│   ├── db.py             # MySQL upsert / 任务 / 数据集 / 质量报告
│   ├── jobs.py           # 任务编排（重试、回退、断点续采、并发取数）
│   ├── normalize.py      # 日历/标的/日线标准化 + 复权上下文
│   ├── quality.py        # 日线质量规则
│   └── source.py         # AkShare 适配：日历/标的/日线多源回退/新浪 hfq.js
├── tests/                # unittest（归一化/质量/解析/任务编排）
└── raw/                  # 原始快照（gitignore）
```

hakira-ledger-trade/
└── src/main/java/.../market/   # 查询 Controller/Service/Mapper
```

边界：

- Python 只负责采集、标准化、质量检查、写库；
- Java 只负责查询 API；
- 不把 AkShare 依赖引进 Java 服务。

---

## 二、DDL 草案

```sql
CREATE TABLE market_calendar (
  trade_date        date        NOT NULL,
  prev_trade_date   date        NULL,
  next_trade_date   date        NULL,
  is_open           tinyint     NOT NULL DEFAULT 1,
  PRIMARY KEY (trade_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE market_instrument (
  code              varchar(16) NOT NULL,
  name              varchar(64) NOT NULL,
  market            varchar(8)  NOT NULL,
  board             varchar(16) NULL,
  asset_type        varchar(16) NOT NULL,
  list_date         date        NULL,
  delist_date       date        NULL,
  lot_size          int         NOT NULL DEFAULT 100,
  tick_size         decimal(10,4) NOT NULL DEFAULT 0.01,
  price_limit_pct   decimal(6,4)  NULL,
  t_plus            int         NOT NULL DEFAULT 1,
  status            varchar(16) NOT NULL DEFAULT 'ACTIVE',
  updated_at        datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP
                                ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (code),
  KEY idx_market_status (market, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE market_daily_bar (
  code              varchar(16) NOT NULL,
  trade_date        date        NOT NULL,
  open              decimal(18,4) NULL,
  high              decimal(18,4) NULL,
  low               decimal(18,4) NULL,
  close             decimal(18,4) NULL,
  pre_close         decimal(18,4) NULL,
  volume            bigint      NULL,
  amount            decimal(20,2) NULL,
  turnover_rate     decimal(12,6) NULL,
  trade_status      varchar(16) NULL,
  batch_id          varchar(64) NOT NULL,
  PRIMARY KEY (code, trade_date),
  KEY idx_trade_date (trade_date),
  KEY idx_batch (batch_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE market_adjust_factor (
  code              varchar(16) NOT NULL,
  trade_date        date        NOT NULL COMMENT '除权除息/分红生效日（变更点）',
  factor            decimal(20,10) NOT NULL COMMENT '乘以后复权因子（股票）；ETF 恒为 1',
  cum_dividend      decimal(20,10) NULL COMMENT '累计分红（ETF 加法复权）',
  reason            varchar(64) NULL,
  batch_id          varchar(64) NOT NULL,
  PRIMARY KEY (code, trade_date),
  KEY idx_batch (batch_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE market_collect_job (
  job_id            bigint      NOT NULL AUTO_INCREMENT,
  job_type          varchar(32) NOT NULL,
  data_date         date        NULL,
  status            varchar(16) NOT NULL,
  batch_id          varchar(64) NULL,
  target_code       varchar(16) NULL COMMENT '按标的采集时的代码（日线）',
  started_at        datetime    NULL,
  finished_at       datetime    NULL,
  error_msg         varchar(500) NULL,
  PRIMARY KEY (job_id),
  KEY idx_type_date (job_type, data_date),
  KEY idx_status (status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE market_dataset (
  dataset_id        bigint      NOT NULL AUTO_INCREMENT,
  data_type         varchar(32) NOT NULL,
  date_from         date        NULL,
  date_to           date        NULL,
  row_count         bigint      NOT NULL DEFAULT 0,
  quality_status    varchar(16) NOT NULL,
  created_at        datetime    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (dataset_id),
  KEY idx_type (data_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
```

分钟线、指数、质量报告表按同一模式追加。v1.3 新增 `market_index(index_code PK, index_name, market, category)`（`file/phase25_market_names.sql`，`sync-index` 时由采集器 upsert）；日线/分钟线/指数查询响应加 `name`，任务列表加 `targetName`（INDEX 取指数名、其余取标的名称）。DDL 以 `file/phase23_market_data.sql` 为准；v1.1 新增 `market_adjust_factor.cum_dividend` 与 `market_collect_job.target_code`（dev/uat 已同步 ALTER）。

---

## 三、采集幂等

日线 upsert：

```sql
INSERT INTO market_daily_bar(...)
VALUES(...)
ON DUPLICATE KEY UPDATE
  open=VALUES(open), high=VALUES(high), low=VALUES(low),
  close=VALUES(close), pre_close=VALUES(pre_close),
  volume=VALUES(volume), amount=VALUES(amount),
  trade_status=VALUES(trade_status), batch_id=VALUES(batch_id);
```

批次号：

```text
运行批次（数据集）  DAY-{yyyyMMddHHmmss}
标的批次（任务/行）  DAY-{运行批次}-{code}
原始快照            raw/daily-{code}-{yyyyMmddHHmmss}.json.gz / raw/factor-{code}-*.json
```

同一 code/trade_date 重复采集走 upsert 覆盖为最新批次；上游历史修订通过 `batch_id` 追溯。

断点续采：成功标的写一条 `market_collect_job(job_type=DAILY, target_code=code, data_date=截止交易日, status=SUCCESS)`；同截止日重跑跳过已成功标的，`--force` 强制重采。数据抓取用 fetch_start = start − 30 天作为前收上下文，入库仍从 start 起。

---

## 四、AkShare 适配

| 数据 | 实际接口（AkShare 1.20.78） |
|------|------------------------------|
| 交易日历 | `calendar_trade_date_hist_sina`（旧名 `tool_trade_date_hist_sina` 已改名） |
| 标的列表 | `stock_info_a_code_name` + `fund_etf_spot_em`（东财限流回退 `fund_etf_category_sina`） |
| 日线（股票） | `stock_zh_a_hist_sina` → `stock_zh_a_hist_tx` → `stock_zh_a_hist_em` |
| 日线（ETF） | `stock_zh_a_hist_tx`（3 位小数）→ `fund_etf_hist_em` → `stock_zh_a_hist_sina`（2 位小数，兜底） |
| 复权因子（股票） | 新浪 `hfq.js`：`{d: 生效日, f: 乘以后复权因子}`（变更点稀疏） |
| 复权因子（ETF） | 新浪 `hfq.js`：`{d, f: 1, u: 累计分红}`（加法复权） |
| 分钟线 | `stock_zh_a_hist_min_em`（未开始） |

规则：

- 每个调用设置重试（默认 3 次，指数退避）、标的间休眠（`--sleep`）、取数并发（`--workers`，写库串行）；
- 原始响应先落盘（日线 gzip），再解析；
- 字段缺失不猜值，记录质量报告；
- AkShare 不可用时任务 FAILED，不生成假数据；
- 东财 push2 易限流，因此默认把新浪/腾讯放前面、东财兜底（见设计文档 §4.1）；
- 单位统一：volume 股、amount 元、turnover_rate 百分比；腾讯 ETF 换手率口径不一致置空。

---

## 五、查询 API

### 日线

```http
GET /market/bars/daily?code=600000&start=2026-01-01&end=2026-03-31&adjust=none
```

`adjust` 取 `none`（默认）/`qfq`/`hfq`；非法值返回 `1000 业务处理失败：adjust 只支持 none/qfq/hfq`；日期非法或 start>end 同样返回 1000。返回：

```json
{
  "code": "600000", "adjust": "hfq",
  "items": [{
    "tradeDate": "2024-12-02", "open": 152.3175, "high": 153.1234, "low": 151.0281, "close": 152.9622,
    "preClose": 152.4787, "volume": 46604260, "amount": 440070881.00, "turnoverRate": 0.158776,
    "tradeStatus": "NORMAL", "adjustFactor": 16.1182559331, "batchId": "DAY-20261215104356-600000"
  }]
}
```

- 股票复权：`hfq` = 原价 × f_t；`qfq` = 原价 × f_t / f_latest；
- ETF 复权：`hfq` = 原价 + u_t；`qfq` = 原价 − (u_latest − u_t)；
- 返回包含 `adjustFactor`（股票）或 `cumDividend`（ETF）；`preClose` 同样按复权口径折算；
- 无日线或 `adjust=none` 时原样返回未复权行；
- 任务列表新增 `targetCode` 字段。

### 任务

```http
GET /market/jobs?page=1&size=20
GET /market/datasets?dataType=DAILY
```

实现要点：

- MyBatis 注解 Mapper；
- 参数校验（日期范围、code 必填）；
- 查询结果按日期升序；
- 空数据返回空数组，不返回假数据；
- 只读，暂不提供触发采集的写接口。

---

### 分钟线

```http
GET /market/bars/minute?code=600000&tradeDate=2026-12-15&interval=5
```

返回 `{code, tradeDate, interval, items:[{tradeDate, barTime, intervalMin, open, high, low, close, volume, amount, batchId}]}`：

- `tradeDate` 省略时取该标的该周期最近有数据的交易日；无数据时 `tradeDate` 为空、`items` 为空数组；
- `interval` 取 1/5/15/30/60（默认 5），非法值返回 1000；`barTime` 为该 K 线结束时间（5 分钟线为 09:35…15:00）；
- 数据来源新浪 `stock_zh_a_hist_min_sina`（约最近 2000 根），单位：volume 股、amount 元。

### 指数日线

```http
GET /market/index/bars?code=000300&start=2024-12-01&end=2024-12-31
```

返回 `{code, items:[{indexCode, tradeDate, open, high, low, close, volume, amount, batchId}]}`（按交易日升序，不复权）；默认采集 8 个指数：000001、399001、399006、000300、000905、000852、000688、000016。

### 每日调度（CLI + 脚本）

```bash
# 增量日线（每标的只回补最近 30 天窗口）
python -m market_collector sync-daily --incremental --workers 4 --sleep 0.05 --retries 3
# 指数日线（默认 8 个）
python -m market_collector sync-index
# 分钟线（默认沪深300成分股 + 10 只常用 ETF；interval=5）
python -m market_collector sync-minute --interval 5 --workers 3
```

- 定时脚本：`scripts/market-collect-daily.sh`（`mkdir` 锁；按序 calendar → daily → index → minute；`SKIP_DAILY/SKIP_INDEX/SKIP_MINUTE=1` 可跳过）；cron 示例见设计文档 §4.4；
- **结算日口径**：15:05 前运行视为当日未收盘，截止日回退到上一交易日；只有收盘后（或之后日期）完成且数据覆盖到截止日的 SUCCESS 任务才计入续采（`completed_settled_codes`：`DATE(finished_at) > data_date OR TIME(finished_at) >= '15:05:00'`，daily/index 另需 coverage ≥ 截止日）；
- 分钟线默认范围：`source.hs300_codes()`（中证官方 HS300 成分，快照落 raw/）+ `DEFAULT_MINUTE_ETFS` 10 只；指数默认 `DEFAULT_INDEX_CODES` 8 只；
- 截止日过滤：只写入 `trade_date <= 截止日` 的行，盘中未完成 bar 不落库。

## 六、测试计划

| 用例 | 方法 |
|------|------|
| 日历导入幂等 | 连续执行两次，行数不变 |
| 日线 upsert | 同一 code/date 两次，行数不变、值更新 |
| OHLC 违规 | 注入 low>high，批次失败并写报告 |
| 复权因子 | 除权日 pre_close 按因子折算；hfq/qfq 查询与源数据一致 |
| 查询边界 | 无数据返回空 items / 非法日期 / 非法 adjust / start>end |
| 回放时点 | 指定 tradeDate 不返回未来行 |
| 任务状态 | SUCCESS/FAILED 按标的可查，含 target_code |
| 断点续采 | 同截止日重跑跳过已成功标的；--force 强制重采 |
| 质量拒绝 | HIGH 规则拒绝该标的写入；MEDIUM 写入并记 WARN |
| 分钟线 | 归一化（时间拆分/排序/去重）、check_minute、真实 310 只入库与幂等 |
| 指数 | 真实 8 个指数 2018 至今入库、check_index |
| 每日调度 | `--incremental` 只回补近 30 天、结算日续采规则、脚本锁与 SKIP 开关 |
| 采集器单测 | unittest：归一化/复权上下文/质量规则/解析/编排/分钟·指数规则/增量窗口，共 25 条 |

验收证据：

- 采集日志；
- 质量报告；
- 行数/覆盖率 SQL；
- 接口响应样例。

---

## 七、排期

> v1.2 状态：W1–W4 全部完成（日历/标的、日线/复权/回填、质量/续采、分钟/指数/每日调度）；待验收。

| 周 | 目标 | 出口 |
|----|------|------|
| W1 | 目录/DDL/日历/标的 | 可重复导入 |
| W2 | 日线/复权/回填 | 2018 至今覆盖率达标 |
| W3 | 质量/任务/重试 | 失败可定位、可重跑 |
| W4 | 分钟/指数/API | 查询接口可用 |

阶段验收见对应测试报告与阶段设计。

---

## 八、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-14 | 首版详细设计：目录、DDL、幂等、AkShare、API、测试 |
| v1.1 | 2026-12-15 | 日线/复权实现细节：实际接口与回退、批次与续采、DDL 两列、复权查询口径、测试项 |
| v1.2 | 2026-12-15 | 分钟线/指数查询 API、每日调度脚本与结算日续采规则、测试项 |
| v1.3 | 2026-12-15 | 名称字典 market_index 与响应 name/targetName 字段 |
