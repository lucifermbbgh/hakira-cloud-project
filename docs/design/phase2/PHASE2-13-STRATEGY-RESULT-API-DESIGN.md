# PHASE2-13 策略运行结果持久化与查询 API — 设计文档

> **版本：** v1.0 · 2026-12-22
> **阶段：** PHASE2-13（交易域：策略运行结果服务化）
> **状态：** ✅ 开发/测试完成（待验收）
> **模块：** hakira-ledger-trade（StrategyRunController / StrategyRunService / StrategyRunMapper / StrategyRunPublishRequest）、`file/phase31_strategy_results.sql`、`trade-sim/publish_strategy.py`
> **关联：** [PHASE2-08](../phase2/PHASE2-08-SIGNAL-BACKTEST-DESIGN.md) · [PHASE2-09](../phase2/PHASE2-09-PAPER-EXECUTION-DESIGN.md)

---

## 一、背景与目标

PHASE2-08 的回测与 PHASE2-09 的模拟盘结果此前只存在 `trade-sim/out-strategy*/`、`out-paper/` 的本地 JSON/CSV/PNG 中；前端无法读取，也没有统一入口。

PHASE2-13 将策略运行结果**落库并提供只读查询 API**：
- 6 个回测 run（3 策略 × 120/500 交易日）+ 1 个 PAPER run（PHASE2-09 模拟盘 120 日回填）；
- 前端可直接展示列表、汇总指标、净值曲线、成交明细、决策/最新信号；
- 发布由 `trade-sim/publish_strategy.py` 完成（幂等 upsert）。

## 二、范围

**做**：`strategy_run` 表（汇总列 + `payload_json` 完整发布体）；`POST /trade/strategy/runs` 发布；`GET /trade/strategy/runs` 列表（strategy/mode/limit 过滤）；`GET .../runs/{runId}` 详情；`GET .../runs/{runId}/equity|fills|decisions`；Python 发布脚本。

**不做**：在线回测/重跑接口（仍由 trade-sim CLI 产出再发布）；逐行 equity/fills/decisions 的独立表（存 payload JSON，查询接口从 JSON 返回）；图表服务端渲染（前端用 equity 数组自行画）；权限（PHASE2-14 RBAC 统一做）。

## 三、数据模型（file/phase31_strategy_results.sql）

`strategy_run`：

| 列 | 说明 |
|----|------|
| run_id (PK) | `BT-{strategy}-{days}-{yyyymmdd}` / `PAPER-etf_momentum-120-20261214`；发布可由请求指定，缺省 SR-xxxx |
| strategy / label / mode | 策略名；显示名；`BACKTEST` / `PAPER` |
| window_start / window_end / trading_days | 窗口 |
| initial_cash / final_equity / total_return / benchmark_code / benchmark_return / excess_return / annualized_return / max_drawdown / sharpe / calmar / exposure / turnover / fees_total / fills / closed_trades / win_rate / profit_factor | 从 summary 提取的列表展示列 |
| params_json / summary_json | 原样保存 params / summary.json |
| payload_json (NOT NULL LONGTEXT) | 完整发布体（含 equity/fills/decisions/latestSignal）——详情/三个子查询都读此列 |
| latest_signal_json | 最新信号（优先取请求 latestSignal，否则最后一个 rebalance_signal，否则最后决策） |
| created_at / updated_at | 创建/更新时间 |

- 索引：`(strategy, mode, created_at)`、`(window_end)`；
- 已登记 db-init 与目录约定；dev/uat 已执行。

## 四、API（API-DOCUMENT v3.32）

| 方法 | 路径 | 说明 |
|------|------|------|
| POST | `/trade/strategy/runs` | 发布（upsert by runId：相同 runId 覆盖）；返回完整详情 |
| GET | `/trade/strategy/runs?strategy=&mode=&limit=20` | 列表（`window_end DESC, created_at DESC`；最多 100）；每项含汇总列 + latestSignal |
| GET | `/trade/strategy/runs/{runId}` | 详情：runId/strategy/label/mode/window/benchmarkCode/initialCash/params/summary/equity/fills/decisions/latestSignal/createdAt |
| GET | `/trade/strategy/runs/{runId}/equity` | 净值序列（date/equity/cash/strategyNav/benchmarkNav/benchmarkClose/exposure） |
| GET | `/trade/strategy/runs/{runId}/fills` | 成交（fillId/orderId/tradeDate/time/code/side/price/qty/amount/commission/stampDuty/transferFee/totalFee） |
| GET | `/trade/strategy/runs/{runId}/decisions` | 决策（date/event/detail）；`rebalance_signal` 含 risk_off/benchmark_close/benchmark_ma/selected/weight |

**发布体**（`StrategyRunPublishRequest`）：`runId?, strategy, label, mode, window{start,end,trading_days}, benchmarkCode, initialCash, params, summary, equity[], fills[], decisions[], latestSignal?`。

## 五、发布脚本（trade-sim/publish_strategy.py）

- 读取 `out-strategy/<strategy>/` 与 `out-strategy-500d/<strategy>/`（summary.json、equity.csv、fills.csv、decisions.csv）；
- `out-paper/backfill_summary.json` + equity.csv + fills.json + decisions.csv → 1 个 `PAPER` run；
- runId：`BT-{strategy}-{days}-{end}` / `PAPER-etf_momentum-120-20261214`；最新信号取最后一个 rebalance_signal；
- POST `/trade/strategy/runs`（X-User-Name: strategy-publisher）；相同 runId 幂等覆盖；
- 用法：`cd trade-sim && python3 publish_strategy.py [--base-url http://localhost:9040] [--dirs out-strategy,out-strategy-500d]`。

## 六、验收标准与实测摘要

- 7 个 run 发布成功：6 BACKTEST + 1 PAPER；list 两种过滤均正确；detail 的 equity/fills/decisions 数量与源文件一致（etf_momentum 120d：equity 120 / fills 13 / decisions 31；500d：500 / 147 / 178；PAPER：120 / 15 / 47）；
- 示例指标：`BT-etf_momentum-120-20261214` totalReturn −0.074026、maxDrawdown −0.082565、sharpe −1.103999、fills 13、winRate 0.285714；latestSignal 2026-12-08 risk_off=true；
- 不存在 runId 返回 1000「策略运行不存在」；重复运行发布脚本后 strategy_run 仍为 7 行（幂等）；
- 健康检查、doc-lint、smoke 通过。详见测试报告。

## 七、限制

- 没有 RBAC 限制发布接口（PHASE2-14 统一做）；发布者操作人仅写日志 `X-User-Name`；
- 查询读取 payload_json，未建立按日期/策略的 equity 子表索引；`limit` 最多 100 条（不提供分页 total）；
- 不含回测参数重跑、图表渲染、收益率曲线前端画图所需的更多指标（summary 全量 JSON 可取）；
- 回测/模拟盘数据是 2026-12-14 的窗口（PHASE2-08/09 产物），后续新窗口需重跑 trade-sim 并再 publish。

## 八、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：strategy_run 表 + 发布/列表/详情/equity/fills/decisions API + publisher；7 个 run |