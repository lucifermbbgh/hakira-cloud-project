# PHASE2-13 策略运行结果持久化与查询 API — 测试报告

> **版本：** v1.0 · 2026-12-22
> **阶段：** PHASE2-13
> **状态：** ✅ 开发/测试通过（待验收）
> **设计：** [设计文档](../../design/phase2/PHASE2-13-STRATEGY-RESULT-API-DESIGN.md) · [详细设计](../../detailed-design/phase2/PHASE2-13-STRATEGY-RESULT-API-DETAILED-DESIGN.md)

---

## 一、结论

PHASE2-13 v1.0 完成：`strategy_run` 表落地，`/trade/strategy/runs` 发布/列表/详情/equity/fills/decisions 全部可用；已发布 **7 个 run**（3 策略 × 120/500 回测 = 6 + PHASE2-09 模拟盘 PAPER = 1）。列表字段、最新信号、净值序列、成交与决策明细均与源文件核对一致。

## 二、环境与发布

- 迁移 `file/phase31_strategy_results.sql` 应用于 dev/uat；`strategy_run` 建表成功；
- 重建 trade Docker 镜像并重启（healthcheck 通过）；
- 发布：`cd trade-sim && python3 publish_strategy.py`（读取 out-strategy / out-strategy-500d / out-paper）；
- 发布结果（7 条）：

| runId | mode | 交易日 | 总收益 | equity | fills | decisions |
|-------|------|-------:|-------:|------:|------:|---------:|
| BT-etf_momentum-120-20261214 | BACKTEST | 120 | −7.40% | 120 | 13 | 31 |
| BT-etf_momentum-500-20261214 | BACKTEST | 500 | +34.92% | 500 | 147 | 178 |
| BT-ma_cross-120-20261214 | BACKTEST | 120 | −3.75% | 120 | 4 | 4 |
| BT-ma_cross-500-20261214 | BACKTEST | 500 | +6.15% | 500 | 12 | 12 |
| BT-rsi_reversal-120-20261214 | BACKTEST | 120 | −8.09% | 120 | 5 | 5 |
| BT-rsi_reversal-500-20261214 | BACKTEST | 500 | +4.79% | 500 | 19 | 19 |
| PAPER-etf_momentum-120-20261214 | PAPER | 120 | −7.43% | 120 | 15 | 47 |

> 计数来自 `GET /trade/strategy/runs/{runId}` 的 equity/fills/decisions 数组长度。

## 三、查询验证

- `GET /trade/strategy/runs?strategy=etf_momentum&mode=BACKTEST` → 2 条（120、500）；
- `GET /trade/strategy/runs?mode=PAPER` → 1 条 `PAPER-etf_momentum-120-20261214`（initialCash 199037.81，finalEquity 184253.93，fills 15）；
- `GET /trade/strategy/runs` → 7 条，按 window_end 倒序；列表字段含 runId/strategy/mode/windowStart/windowEnd/tradingDays/totalReturn/maxDrawdown/sharpe/fills/winRate/latestSignal；
- `GET /trade/strategy/runs/BT-etf_momentum-120-20261214` → 详情：summary（35 keys）、window、equity 120、fills 13、decisions 31、latestSignal；
- `.../equity` → 120 行；首 2026-06-22 equity 200000.0/nav 100/benchmarkNav 100，末 2026-12-14 equity 185194.79/nav 92.5974/benchmarkNav 79.0223；
- `.../fills` → 13 行；示例 `FILL-20260623-000001` 159949 BUY 29900 @2.1=62790、commission 15.7、totalFee 15.7；末日 2026-07-14；
- `.../decisions` → 31 行；末条 rebalance_signal 2026-12-08 risk_off=true，benchmark_close 4013.84，benchmark_ma 4179.96，selected []；
- PAPER 详情：equity 120 / fills 15 / decisions 47 / fees_total 195.12；latestSignal 2026-12-08 risk_off=true；
- `GET /trade/strategy/runs/NOPE` → resultCode=1「业务处理失败：策略运行不存在: NOPE」；
- 重跑 publish_strategy.py 后仍 7 行（按 runId upsert 幂等）。

## 四、回归与边界

- `docker-healthcheck.py` 全部通过；`doc-lint` 0 error / 0 warning；
- 无账务/凭证/存证写入（strategy_run 是纯展示结果）；未影响 SIM-001 对账与 chain verify；
- API 未加鉴权（仍靠网关 JwtAuth + PHASE2-14 的 RBAC 细化）；
- payload 未拆分 equity/fills/decisions 独立表：按 run 读全部 JSON 返回；列表 limit 最多 100，无 total；
- 仅发布现有窗口的 6 回测 + 1 PAPER；新窗口需重跑 trade-sim 再 publish。

## 五、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：strategy_run + 6 端点和 7 run 的查询实测、回归 |