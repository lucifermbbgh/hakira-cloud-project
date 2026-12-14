# PHASE2-05 行情数据采集 — 详细设计

> **版本：** v1.0 · 2026-12-14
> **状态：** 设计已确认；日历/标的已真实入库，日线待开发
> **阶段：** PHASE2-05
> **模块：** 数据采集 CLI + hakira-ledger-trade 查询接口
> **上游：** [设计文档](../../design/phase2/PHASE2-05-MARKET-DATA-DESIGN.md)

---

## 一、模块与目录

```text
data-collector/                 # Python 采集 CLI（新增）
├── main.py
├── sources/
│   ├── akshare_source.py
│   └── tushare_source.py       # 可选备用
├── normalize.py
├── quality.py
├── db.py
├── jobs/
│   ├── sync_calendar.py
│   ├── sync_instruments.py
│   ├── sync_daily.py
│   └── sync_minute.py
└── tests/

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
  trade_date        date        NOT NULL,
  factor            decimal(20,10) NOT NULL,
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

分钟线、指数、质量报告表按同一模式追加。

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
BATCH-{job_type}-{data_date}-{yyyyMMddHHmmss}
```

同一 data_date 重复采集覆盖为最新批次；上游历史修订需保留 `batch_id` 追溯。

---

## 四、AkShare 适配

| 数据 | 接口方向 |
|------|---------|
| 交易日历 | `tool_trade_date_hist_sina` |
| 标的列表 | `stock_info_a_code_name` / ETF 列表 |
| 日线 | `stock_zh_a_hist` / `fund_etf_hist_em` |
| 复权因子 | 优先用日线复权参数 + 除权除息数据 |
| 分钟线 | `stock_zh_a_hist_min_em`（先小范围） |

规则：

- 每个调用设置超时、重试（最多 3 次）、限频；
- 原始响应先落盘，再解析；
- 字段缺失不猜值，记录质量报告；
- AkShare 不可用时任务 FAILED，不生成假数据。

---

## 五、查询 API

### 日线

```http
GET /market/bars/daily?code=600000&start=2026-01-01&end=2026-03-31&adjust=none
```

返回：

```json
{
  "code": "600000",
  "adjust": "none",
  "items": [
    {"tradeDate":"2026-01-05","open":10.1,"high":10.3,"low":10.0,"close":10.2,"volume":123456,"amount":1234567.89}
  ]
}
```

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

## 六、测试计划

| 用例 | 方法 |
|------|------|
| 日历导入幂等 | 连续执行两次，行数不变 |
| 日线 upsert | 同一 code/date 两次，行数不变、值更新 |
| OHLC 违规 | 注入 low>high，批次失败并写报告 |
| 复权因子 | 同一日期因子可查，原始价不变 |
| 查询边界 | 无数据/非法日期/超范围 |
| 回放时点 | 指定 tradeDate 不返回未来行 |
| 任务状态 | SUCCESS/FAILED 可查 |

验收证据：

- 采集日志；
- 质量报告；
- 行数/覆盖率 SQL；
- 接口响应样例。

---

## 七、排期

| 周 | 目标 | 出口 |
|----|------|------|
| W1 | 目录/DDL/日历/标的 | 可重复导入 |
| W2 | 日线/复权/回填 | 2018 至今覆盖率达标 |
| W3 | 质量/任务/重试 | 失败可定位、可重跑 |
| W4 | 分钟/指数/API | 查询接口可用 |

阶段验收勾选见 [QUANT-TRADING-ROADMAP.md](../../requirements/QUANT-TRADING-ROADMAP.md) §10.5。

---

## 八、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-14 | 首版详细设计：目录、DDL、幂等、AkShare、API、测试 |
