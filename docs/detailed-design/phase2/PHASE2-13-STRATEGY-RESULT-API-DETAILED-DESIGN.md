# PHASE2-13 策略运行结果持久化与查询 API — 详细设计

> **版本：** v1.0 · 2026-12-22
> **阶段：** PHASE2-13
> **状态：** ✅ 开发/测试完成（待验收）
> **上游：** [设计文档](../../design/phase2/PHASE2-13-STRATEGY-RESULT-API-DESIGN.md)

---

## 一、文件

| 文件 | 内容 |
|------|------|
| `file/phase31_strategy_results.sql` | `strategy_run` 表（汇总列 + payload_json）；已登记 db-init/目录约定，dev/uat 已执行 |
| `hakira-ledger-trade/.../dto/strategy/StrategyRunPublishRequest.java` | 发布体 DTO（runId/strategy/label/mode/window/benchmarkCode/initialCash/params/summary/equity/fills/decisions/latestSignal） |
| `hakira-ledger-trade/.../mapper/StrategyRunMapper.java` | deleteRun / insertRun(Map) / listRuns(strategy,mode,limit) / selectRunPayload(runId) |
| `hakira-ledger-trade/.../service/StrategyRunService.java` | publish（upsert）、list、detail、part、JSON 解析、数值提取 |
| `hakira-ledger-trade/.../controller/StrategyRunController.java` | `/trade/strategy/runs` 6 个端点 |
| `trade-sim/publish_strategy.py` | 读回测/模拟盘产物并发布（含 PAPER run） |

## 二、表（摘要）

```sql
CREATE TABLE IF NOT EXISTS strategy_run (
  run_id varchar(64) PRIMARY KEY, strategy varchar(64) NOT NULL, label varchar(128), mode varchar(16) DEFAULT 'BACKTEST',
  window_start date, window_end date, trading_days int,
  initial_cash decimal(18,2), final_equity decimal(18,2), total_return decimal(12,6),
  benchmark_code varchar(16), benchmark_return decimal(12,6), excess_return decimal(12,6),
  annualized_return decimal(12,6), max_drawdown decimal(12,6), sharpe decimal(12,6), calmar decimal(12,6),
  exposure decimal(12,6), turnover decimal(12,6), fees_total decimal(18,2),
  fills int, closed_trades int, win_rate decimal(12,6), profit_factor decimal(12,6),
  params_json longtext, summary_json longtext, payload_json longtext NOT NULL, latest_signal_json longtext,
  created_at datetime DEFAULT CURRENT_TIMESTAMP, updated_at datetime DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  KEY idx_strategy_run_strategy (strategy, mode, created_at), KEY idx_strategy_run_window (window_end)
)
```

## 三、Service 逻辑要点

- `publish`：`strategy` 必填；`mode` 只允许 BACKTEST/PAPER（默认 BACKTEST）；`runId` 缺省 `SR-`+IdGeneratorUtil.getId()，正则 `[A-Za-z0-9_.:-]{1,64}`；
- window 转 LocalDate（`java.sql.Date`）；summary 取 `final_equity/total_return/benchmark_total_return/excess_return/annualized_return/max_drawdown/sharpe/calmar/exposure/turnover/fees_total/fills/closed_trades/win_rate/profit_factor/initial_cash/benchmark_code`；
- latestSignal：请求字段优先 → 取 decisions 最后一个 event=rebalance_signal → 否则最后一条决策；
- 已存在相同 runId → `deleteRun` 再 `insertRun`（upsert）；
- `list`：strategy/mode 可选，limit 1-100 默认 20；`latestSignalJson` 解析为 latestSignal；
- `detail`：读 payload_json → objectMapper.readValue → 加上 createdAt/updatedAt 返回；
- `part(runId, key)`：从 detail 取 equity/fills/decisions 数组（非 List → 空数组）；
- 不存在 runId → BizException 1000「策略运行不存在: {runId}」。

## 四、发布体字段约定（publish_strategy.py 生成）

```json
{
  "runId": "BT-etf_momentum-120-20261214", "strategy": "etf_momentum", "label": "ETF 动量轮动",
  "mode": "BACKTEST", "window": {"start":"2026-06-22","end":"2026-12-14","trading_days":120},
  "benchmarkCode": "000300", "initialCash": 200000, "params": {...}, "summary": {...35 keys...},
  "equity": [{"date":"2026-06-22","equity":200000.0,"cash":200000.0,"strategyNav":100.0,"benchmarkNav":100.0,"benchmarkClose":5059.66,"exposure":0.0}],
  "fills": [{"fillId":"FILL-20260623-000001","orderId":"ORD-20260622-000001","tradeDate":"2026-06-23","time":"15:00","code":"159949","side":"BUY","price":2.1,"qty":29900,"amount":62790.0,"commission":15.7,"stampDuty":0.0,"transferFee":0.0,"totalFee":15.7}],
  "decisions": [{"date":"2026-06-22","event":"rebalance_signal","detail":{...}}],
  "latestSignal": {"date":"2026-12-08","event":"rebalance_signal","detail":{...}}
}
```

- 回测 runId：`BT-{strategy}-{trading_days:120|500}-{window_end:yyyyMMdd}`（3 策略 × 2 窗口 = 6）；
- PAPER runId：`PAPER-etf_momentum-120-20261214`；PAPER equity 的 strategyNav = equity/initial_equity×100、benchmarkNav = close/firstClose×100、exposure=null；PAPER summary 由 backfill_summary 缩放并补 `fees_total`（15 笔 commission 合计 195.12）。

## 五、测试计划

| 用例 | 期望 |
|------|------|
| publish 6 个回测 run + 1 个 PAPER run | 返回 resultCode=0；list 共 7 |
| list 过滤 strategy=etf_momentum / mode=BACKTEST、mode=PAPER | 2 条 / 1 条 |
| detail | equity/fills/decisions 数量与源文件一致 |
| equity / fills / decisions 子查询 | 数组长度与内容一致，首尾日期正确 |
| 不存在 runId | resultCode=1「策略运行不存在」 |
| 重复 publish 幂等 | strategy_run 仍 7 行 |
| 回归 | healthcheck 全绿、doc-lint 0/0 |

## 六、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：DDL/服务/接口/publisher/测试计划 |