# PHASE2-06 组合与风控 — 测试报告

> **版本：** v1.0 · 2026-12-16
> **阶段：** PHASE2-06
> **状态：** ✅ 开发/测试通过（待验收）
> **设计：** [设计文档](../../design/phase2/PHASE2-06-PORTFOLIO-RISK-DESIGN.md) · [详细设计](../../detailed-design/phase2/PHASE2-06-PORTFOLIO-RISK-DETAILED-DESIGN.md)

---

## 一、结论

PHASE2-06 组合与风控已实现并验证：多标的组合/目标权重、组合详情与再平衡建议、限额/止损/止盈评估、委托前试算、告警扫描/去重/确认，以及成交受理后的自动风控触发。测试数据验收后已清理，dev 恢复基线（118 成交 / 118 关联 / 119 凭证 / 现金 184,786.81 / 对账差额 0）。

## 二、环境

| 项 | 值 |
|----|-----|
| 服务 | trade 9040 重新构建并启动（2026-12-16 00:11）；gateway 9000 |
| 数据库 | dev/uat 执行 `file/phase26_portfolio_risk.sql`；dev 含 PF-001 种子 |
| 行情 | `market_daily_bar` 最新收盘（2026-12-14）：600000=10.18、510300=4.07、000001=11.96 |
| 账户 | SIM-001：现金 184,786.81，持仓 600000 1000（成本 9.215）、510300 1000（成本 4.157） |
| 文档 | Knife4j `http://localhost:9040/doc.html`，新增「组合」「风控」分组 |

## 三、验证记录

### 3.1 组合列表 / 详情

`GET /trade/portfolio`：返回 `PF-001 模拟组合-核心`（SIM-001，3 个成分）。

`GET /trade/portfolio/PF-001`：

| 字段 | 值 |
|------|-----|
| 现金 / 可用现金 | 184,786.81 / 184,786.81 |
| 持仓市值 | 14,250.00 |
| 总权益 | 199,036.81 |
| 当前总仓位 | 0.0716（上限 0.9000） |
| 目标权重合计 | 0.9000 |
| 600000 浦发银行 | 目标 0.40 / 当前 0.0511 / 1000 股 / 价 10.18 / 浮盈 +10.47% / 止损 −8% 止盈 +15% / 未触发 |
| 510300 沪深300ETF华泰柏瑞 | 目标 0.30 / 当前 0.0204 / 1000 份 / 价 4.07 / 浮亏 −2.09% / 未触发 |
| 000001 平安银行 | 目标 0.20 / 当前 0 / 无持仓 / 价 11.96 |
| violations | 无 → `/trade/portfolio/PF-001/risk` 返回 OK |

### 3.2 再平衡建议

`GET /trade/portfolio/PF-001/rebalance`：总权益 199,036.81；建议买入合计 **164,044.00**；剩余现金 20,742.81。

| 标的 | 现价 | 当前 | 目标数量 | 差额 | 方向 | 金额 |
|------|------|------|---------|------|------|------|
| 600000 | 10.18 | 1,000 | 7,800 | +6,800 | BUY | 69,224.00 |
| 510300 | 4.07 | 1,000 | 14,600 | +13,600 | BUY | 55,352.00 |
| 000001 | 11.96 | 0 | 3,300 | +3,300 | BUY | 39,468.00 |

### 3.3 委托前风控试算（`POST /trade/portfolio/PF-001/risk/check`）

| 请求 | allowed | 结果 |
|------|---------|------|
| BUY 600000 1000（price 缺省取 10.18） | true | 委托后单标的 10.23%、总仓位 12.27%，均未超限 |
| BUY 600000 5000 | false | `MAX_ORDER_AMOUNT`（50,900 > 50,000） |
| BUY 600000 20000 | false | `MAX_ORDER_AMOUNT` + `MAX_SINGLE_WEIGHT`（1.0741 > 0.5）+ `MAX_TOTAL_POSITION`（1.0945 > 0.9）+ `INSUFFICIENT_CASH` |
| SELL 600000 1000 | true | T+1 可卖 1000 |
| SELL 600000 2000 | false | `INSUFFICIENT_POSITION`（可卖 1000 < 2000） |
| 非法参数（side=XX / 代码不存在 / 150 股） | — | 1000 业务失败（提示正确） |

### 3.4 限额与成分校验

| 操作 | 结果 |
|------|------|
| PUT risk-limit maxSingleWeight=0.05 | 1000：成分 600000 目标权重 0.4000 超过单标的上限 0.0500 |
| PUT risk-limit maxTotalPosition=0.8 | 1000：成分目标权重合计 0.9000 超过总仓位上限 0.8000 |
| PUT items 合计 1.0（0.5+0.5） | 1000：目标权重合计 1.0000 超过总仓位上限 0.9000 |

### 3.5 告警扫描 / 去重 / 确认

临时将默认止损/止盈改为 −1% / +10%（`PUT /trade/portfolio/PF-001/risk-limit`）后：

| 步骤 | 结果 |
|------|------|
| `POST /trade/risk/scan?portfolioId=PF-001` | scanned=1, created=2：`TAKE_PROFIT` 600000（浮盈 10.47% ≥ 10%，LOW）与 `STOP_LOSS` 510300（浮亏 −2.09% ≤ −1%，HIGH） |
| 再次 scan | scanned=1, created=0（去重生效） |
| `GET /trade/risk/alerts?portfolioId=PF-001&status=OPEN` | 2 条，含 message/metricValue/limitValue/tradeDate |
| `POST /trade/risk/alerts/{id}/ack` | status → ACKED，记录 ackedAt/ackedBy |
| 再次 ack 同一告警 | 1000：告警已处理 |
| `GET /trade/risk/alerts?status=XX` | 1000：status 只支持 OPEN/ACKED |

### 3.6 成交后自动触发（onFill）

1. 通过 `PUT risk-limit` 将默认止盈改为 +9%，清空告警；
2. `POST /trade/fills` 提交测试成交 `FILL-P206-TEST-001`（BUY 100 股 600000 @10.18，tradeDate 2026-12-15）→ 返回 `status=ACCEPTED`；
3. 成交后自动生成告警：`TAKE_PROFIT` 600000 — “浦发银行(600000) 浮动盈亏 9.43% 达到止盈阈值 9.00%”，severity=LOW；
4. 联动正常：outbox SENT → entry 消费 SUCCESS → 凭证 `PZ-20261215-001`（entry `20261216001210837308`）。

### 3.7 测试数据清理与基线恢复

| 项 | 清理后 |
|----|--------|
| 现金 / 600000 持仓 | 184,786.81 / 1000 股（成本 9,215.00） |
| trade_fill / trade_voucher_link / journal_entry | 118 / 118 / 119 |
| risk_alert / trade_event_outbox | 0 / 0 |
| PF-001 限额 | 恢复种子：0.50 / 0.90 / 50,000 / −8% / +15% |
| `/trade/reconcile?accountId=SIM-001` | diffCash=0, diffCost=0, diffPnl=0 |
| `/trade/portfolio/PF-001/risk` | OK，无违规项 |

### 3.8 回归与文档

- `python3 scripts/smoke_accounting.py`：新增 `portfolio & risk` 只读检查后 **SMOKE PASSED**；
- `bash scripts/doc-lint.sh`：0 error / 0 warning；
- Knife4j `/v3/api-docs` 已含「组合」「风控」分组与 DTO 字段说明（可查看 `/trade/portfolio` 与 `/trade/risk/alerts`）。

## 四、未覆盖 / 边界

- 未做定时自动扫描、净值曲线与多账户资金分配（本期设计范围外）；
- 止损/止盈基于最新日线收盘价（非实时）；
- 告警不自动关闭、不自动下单（仅告警与建议，符合不做实盘自动执行的边界）；
- `POST /trade/fills` 不因限额拒绝成交（仅告警）；如需强约束应在委托入口（如模拟器策略）先调用 `/trade/portfolio/{id}/risk/check`。

## 五、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-16 | 首版：组合/再平衡/试算/限额校验/扫描去重/确认/成交触发/清理基线/smoke |