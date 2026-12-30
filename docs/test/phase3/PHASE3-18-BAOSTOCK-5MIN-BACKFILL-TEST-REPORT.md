# PHASE3-18 第二轮IT服务：Baostock 2026全年5分钟行情回补与QA报告

> **文档 ID：** DOC-PHASE3-18-BAOSTOCK-5MIN-BACKFILL
> **版本：** v0.1 · 2026-12-30
> **阶段：** PHASE3-18（第二轮 IT服务，数据准备）
> **状态：** 🧪 已回补及QA；未交易、未改账户/决策/账簿
> **目标区间：** 2026-01-01～2026-12-29（240个交易日，首个交易日2026-01-05，末日2026-12-29）
> **上游：** [最小时间单位可行性报告](PHASE3-18-IT-SERVICE-MINUTE-FEASIBILITY-TEST-REPORT.md) · [IT服务行业名录](PHASE3-18-IT-SERVICES-UNIVERSE-DATA-PREP-TEST-REPORT.md) · [INDEX](../../INDEX.md)

## 0. 结论

- 从 Baostock 0.9.4 回补申万 **801103 IT服务Ⅱ当前123只**的 **2026-01-01～2026-12-29 5分钟不复权**行情，共 **1,416,384行 / 29,508股票日 / 123只**，全部写入 `market_minute_bar.interval_min=5`。
- 目标区间实际首日2026-01-05、末日2026-12-29。115只覆盖240日，7只239日，301218覆盖235日；共12股票日缺失，且这些日期在 `market_daily_bar` 同样不存在（停牌/无行情），未补0。
- 每个有行情的股票日均为 **48根**，时间 **09:35～15:00**；无半天、无重复、无非法时间、无空/非正OHLC；`adjustflag`全为3。
- `market_minute_bar`目标窗口5min行数由 **893,344 → 2,307,276**；其中 `BAOSTOCK5M-2026FULL-` 批次 **1,416,384行、123只**，其余为原有非候选代码。
- 逐日聚合对比2026日线：**29,334/29,508（99.41%）**股票日的 open/close/volume 三项在容差内一致；OHLCV五项全一致12,085日（40.96%）。差异几乎都在 high/low，另有111日 volume、61日 open、30日 close 不一致，均为局部边界/源差异；最高/最低最大差3.95/9.86元（个别日线极值超出5分钟极值，疑似集合竞价/开盘边界或日线源异常）。**没有发现全序列平移或统一时间错位**；差异已在§3量化，不复权与adjustflag=3已确认。
- 原有000938的5min目标窗口52日/2,452行Sina数据与Baostock同名key全部重叠但数值不同（2,405行差异>0.01元或>0.01股）；先备份原文件，再用Baostock统一源覆盖这些key并补齐原10-19缺失的44根（同日原只有14:45～15:00四根）。12-30的48根原Sina数据未动。
- 1分钟仍无全年来源，本次**没有**把分钟/日线混成1min；本轮数据仍不能支持“全年任意时点1min执行”，5min边界为09:35～15:00，最早可用成交为下一根5min开盘（由后续执行设计决定）。

## 1. 来源与原始数据

- 来源：Baostock 0.9.4，`query_history_k_data_plus`，`frequency='5'`，`adjustflag='3'`（不复权），`start_date=2026-01-01`、`end_date=2026-12-29`。
- 字段：date,time,code,open,high,low,close,volume,amount,adjustflag（10列，CSV gzip）。
- 股票清单：`.runtime/phase318/it_service_members.json` 的当前123只（申万801103；该成员口径见上游IT服务行业名录报告，不是历史时点成员）。本报告按父任务指定的**当前123只**回补；名录验收的eligible108只由另一份报告处理。
- raw：`.runtime/phase318/baostock5m/raw/<code>_5min_2026.csv.gz`，123文件，解压前24,390,368字节；SHA-256见 `.runtime/phase318/baostock5m/raw_sha256.txt`，数据集meta见 `dataset_meta.json`，逐代码获取参数见 `fetch_manifest.json`。
- 读取校验：全部1,416,384行 `adjustflag=3`，badtime=0、非法/空OHLC=0、重复=0。

### 1.1 覆盖与停牌缺口

| 项目 | 数值 |
|---|---:|
| 目标交易日历 | 240日 |
| 有数据股票日 | 29,508 |
| 覆盖240日代码 | 115 |
| 覆盖239日代码 | 7：300044、300096、300212、300245、300290、600476、688066（各缺1日） |
| 覆盖235日代码 | 301218（缺2026-01-13～01-19的5日） |
| 缺失股票日总数 | 12（均在 `market_daily_bar`无该日，不补0） |
| 每天48根 | 29,508/29,508个股票日 |
| 半天/少根 | 0 |
| 重复key | 0 |

缺失日晚于日历但daily也无数据，视为停牌/无行情；如有交易但缺5min，本表不会显示为“无日线”。

## 2. 入库结果

- 写入表：`market_minute_bar`，`interval_min=5`，主键 `(code,trade_date,bar_time,interval_min)`。
- 新数据 `batch_id` 前缀 **`BAOSTOCK5M-2026FULL-<code>`**，保留来源可追溯；没有单独的source列。
- 写入前目标窗口5min全表 **893,344行**；其中候选123只内只有 **000938 2,452行**（52日，Sina批次）；写入后目标窗口 **2,307,276行**；Baostock批次 **1,416,384行 / 123只 / 240日**。
- 写入后按代码覆盖：115只×240日、7只×239日、1只×235日；所有有行情日恰好48根；候选代码无任何非Baostock目标行。
- `000938`：目标窗口11520行全部是Baostock批次；12-30的48行Sina数据未动（仍在目标窗口外）。
- 旧000938目标窗口2,452行备份在 `.runtime/phase318/baostock5m/existing_000938_sina_5min_target.csv`；原始34位batch id保留在备份，可回滚。
- 入库方式：带`ON DUPLICATE KEY UPDATE`的幂等upsert，按代码事务；任何异常回滚该代码。脚本 `scripts/phase318_baostock_5min_apply.py`。

## 3. 与日线的逐日聚合对比

对比窗口内 **29,508股票日**（仅两边都有数据的日）。容差：OHLC 0.0001元，volume/amount 0.01。

| 指标 | 天数/数值 |
|---|---:|
| open/close/volume三项在容差内 | **29,334 / 29,508（99.41%）** |
| OHLCV五项全在容差内 | 12,085 / 29,508（40.96%） |
| OHLCV至少一项有差 | 17,423 |
| vol不一致日 | 111；最大454,000股（600131 2026-03-20） |
| open不一致日 | 61；最大1.09元（688229 2026-07-20） |
| close不一致日 | 30；最大0.26元（688343 2026-06-17） |
| high不一致日 | 12,177；最大3.95元 |
| low不一致日 | 9,897；最大9.86元（301248 2026-07-14，日线59.81 vs 5min最低69.67） |
| amount不一致日（仅供核对，非OHLCV） | 14,831；最大13,413,423元 |

差异定性：open/close/volume的边界不一致集中在少数股票日（尤其688开头与个别日期（如2026-06-17））；high/low差占比高，但绝大多数幅度为0.01～0.2元，且不影响open/close/volume。没有统一的除数/复权偏移；`adjustflag=3`、成交量为股、金额为元。疑似集合竞价/开盘边界与日线源极端值口径差，不是把5min价格整体错位。**使用本5min数据时不要把daily high/low当作必然在5min内可成交的价位**；例如301248的日线最低59.81不在5min的低点69.67中，不能提前知道也不能伪造。

### 3.1 旧000938 Sina 5min与Baostock对比

| 项目 | 数值 |
|---|---:
| 旧Sina目标行 / 日 | 2,452 / 52 |
| 两者同名key重叠 | 2,452（100%） |
| 仅Sina有 | 0 |
| 仅Baostock有（缺的日子） | 9,068行（全部是Baostock补齐） |
| 2,405行有差异（价格>0.01元或volume>0.01） | 2,405 |
| 最大差（open/high/low/close/volume/amount） | 0.12/0.11/0.14/0.06/147,400/3,711,759.04 |

旧Sina 5min中2026-10-19只有最后4根（14:45～15:00），其它51个完整日按5min聚合与daily的OHLC完全一致，2日volume各差500股；Baostock的high/low与daily有更多小幅差异。因需要全年统一源且需要补10-19和全年，**经QA、备份后选择用Baostock统一替换000938目标窗口**（不是盲覆盖）；如果下游要优先保留Sina原始精度，可从备份恢复——但会变成双源，并仍缺全年。该选择是本报告的唯一替换数据动作。

## 4. 验证记录

- `scripts/phase318_baostock_5min_fetch.py`：Baostock 5min fetch，可重入；首次并行因Baostock会话过期导致5只失败，逐只重登补回；最终123/123成功。
- `scripts/phase318_baostock_5min_qa.py`：对123份raw做日期/时刻/唯一性/OHLC/每日根数校验，再与daily与旧000938比对，输出 `.runtime/phase318/baostock5m/qa_report.json`。
- `scripts/phase318_baostock_5min_apply.py`：幂等写入并输出 `.runtime/phase318/baostock5m/apply_report.json`。
- 写后验证：`.runtime/phase318/baostock5m/post_apply_verify.json`（123只、1,416,384行、days_not48=0、候选非Baostock目标行=0、000938 12-30行=48未动）。
- raw集sha256：`427c8858981b970c588bd2a3bffab91e4cc9525b484533e7bf653290fad935ce`（`raw_sha256.txt`中逐文件）。

## 5. 局限与下一步

1. 本次只补 **5min**；**1min全年仍不可得**（Baostock 1min返回10004012；其他源只有短期）。因此不能声称任意秒/分钟时点可执行。
2. 当前123只是**当前801103成员**，不是2025-12-31历史时点成员；`eligible108` 由上游名录报告另行筛选。本回补按父任务要求覆盖当前123只，不把eligible或ST/上市状态当成本报告结论。
3. 与daily的high/low/个别open/close/volume差异是源口径边界，已量化；未补0、未把daily极值强塞回5min。后续交易引擎需按5min自身开盘/收盘及可成交顺序，不使用未来bar。
4. 数据未改交易/账户/决策/账簿；不需要重算账务、未跑审计链变更（非会计凭证）。
5. 1min、集合竞价/开盘首笔与盘后交易的数据源边界，是下一步执行规则设计必须显式处理的限制。

## 6. 交付路径

- 原始行情与meta：`.runtime/phase318/baostock5m/raw/`、`dataset_meta.json`、`fetch_manifest.json`、`raw_sha256.txt`
- QA/apply：`.runtime/phase318/baostock5m/qa_report.json`、`apply_report.json`、`post_apply_verify.json`
- 旧000938备份：`.runtime/phase318/baostock5m/existing_000938_sina_5min_target.csv`