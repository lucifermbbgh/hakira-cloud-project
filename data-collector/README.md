# PHASE2-05 行情数据采集器

A 股/ETF 行情采集 CLI。当前实现：交易日历、标的元数据；日线/分钟线后续补。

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
python -m market_collector sync-calendar
python -m market_collector sync-instruments
```

只读检查：

```bash
mysql -h127.0.0.1 -P3307 -uroot -proot hakira_ledger_dev   -e "SELECT COUNT(*) FROM market_calendar; SELECT COUNT(*) FROM market_instrument;"
```

## 约束

- 原始响应先落盘 `raw/`，再标准化写库；
- 重复执行幂等；
- AkShare 不可用时任务 FAILED，不生成假数据；
- 存储只使用 MySQL。
