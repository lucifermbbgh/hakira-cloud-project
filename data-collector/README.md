# PHASE2-05 行情数据采集器

A 股/ETF 行情采集 CLI：交易日历、标的元数据、未复权日线、复权因子（股票乘以后复权因子、ETF 累计分红）。

## 安装

```bash
cd data-collector
python3 -m venv .venv
source .venv/bin/activate
pip install -r requirements.txt
```

## 配置

```bash
export MARKET_DB_HOST=127.0.0.1
export MARKET_DB_PORT=3307
export MARKET_DB_NAME=hakira_ledger_dev
export MARKET_DB_USER=root
export MARKET_DB_PASSWORD=root
```

## 单测

```bash
cd data-collector
PYTHONPATH=. python3 -m unittest discover -s tests -v
```

## 执行

```bash
# 交易日历 / 标的（幂等）
python -m market_collector sync-calendar
python -m market_collector sync-instruments

# 日线 + 复权因子（2018 至今，默认断点续采）
python -m market_collector sync-daily --start 2018-01-01 --workers 4 --sleep 0.05 --retries 3

# 日线增量（每日调度用：每标的只回补最近 30 天）
python -m market_collector sync-daily --incremental --workers 4 --sleep 0.05

# 指数日线（默认 8 个常用指数）
python -m market_collector sync-index

# 分钟线（默认沪深300成分股 + 10 只常用 ETF；interval=1/5/15/30/60）
python -m market_collector sync-minute --interval 5 --workers 3

# 只采指定标的 / 只采 ETF / 强制重采
python -m market_collector sync-daily --codes 600000,510300 --force
python -m market_collector sync-daily --asset-type ETF --limit 10
```

每日调度脚本（收盘后，含锁与 calendar/daily/index/minute 顺序）：

```bash
bash scripts/market-collect-daily.sh
# cron: 30 17 * * 1-5 cd <repo> && bash scripts/market-collect-daily.sh >> logs/market-cron.log 2>&1
```

参数：`--start/--end/--codes/--asset-type/--limit/--sleep/--retries/--workers/--incremental/--interval/--force`。

## 数据源

- 交易日历：新浪 `calendar_trade_date_hist_sina`；
- 分钟线：新浪 `stock_zh_a_hist_min_sina`（约最近 2000 根）；指数：新浪 `stock_zh_a_hist_sina`（与个股同一接口）；HS300 成分：`index_stock_cons_csindex`；
- 标的：`stock_info_a_code_name` + `fund_etf_spot_em`（东财限流回退 `fund_etf_category_sina`）；
- 日线：股票 新浪 → 腾讯 → 东财；ETF 腾讯 → 东财 → 新浪（任一源失败自动回退）；
- 复权因子：新浪 `hfq.js`（变更点；股票 f 为乘以后复权因子，ETF u 为累计分红）。

## 约束

- 原始响应先落盘 `raw/`（gitignore），再标准化写库；
- 重复执行幂等：upsert；同截止日默认跳过已成功标的（`--force` 强制重采）；
- 质量规则：HIGH 拒绝该标的（任务 FAILED 并写 `market_quality_report`）；MEDIUM/LOW 写入并报告；
- AkShare 不可用时任务 FAILED，不生成假数据；
- 存储只使用 MySQL；单位：volume 股、amount 元、turnover_rate 百分比。

## 检查

```bash
mysql -h127.0.0.1 -P3307 -uroot -proot hakira_ledger_dev -e "
  SELECT COUNT(*), COUNT(DISTINCT code), MIN(trade_date), MAX(trade_date) FROM market_daily_bar;
  SELECT rule_code, severity, COUNT(*) FROM market_quality_report GROUP BY rule_code, severity;"
```
