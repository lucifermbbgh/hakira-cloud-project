# PHASE2-06 组合与风控 — 详细设计

> **版本：** v1.0 · 2026-12-16
> **阶段：** PHASE2-06
> **状态：** ✅ 开发/测试完成（待验收）
> **上游：** [设计文档](../../design/phase2/PHASE2-06-PORTFOLIO-RISK-DESIGN.md)

---

## 一、DDL（file/phase26_portfolio_risk.sql）

| 表 | 列 |
|----|----|
| portfolio | portfolio_id varchar(32) PK / name varchar(64) / account_id varchar(32) / status / description / created_at / updated_at；UNIQUE(account_id, name) |
| portfolio_item | PK(portfolio_id, code)；target_weight decimal(8,4) / stop_loss_pct / take_profit_pct / enabled / created_at / updated_at |
| portfolio_risk_limit | portfolio_id PK；max_single_weight decimal(8,4) / max_total_position decimal(8,4) / max_order_amount decimal(14,2) / default_stop_loss_pct / default_take_profit_pct / updated_at |
| risk_alert | alert_id varchar(32) PK / portfolio_id / account_id / code / rule_type / severity / status / message / metric_value decimal(18,6) / limit_value / trade_date / created_at / acked_at / acked_by；索引(portfolio_id,status)、(code) |

已登记：`scripts/db-init.sh`（`run_sql phase26_portfolio_risk.sql`）、`docs/conventions/目录约定.md`；dev/uat 均已执行。

种子：`PF-001 模拟组合-核心`（SIM-001）：600000 0.40 / 510300 0.30 / 000001 0.20；限额 0.50/0.90/50000/-0.08/0.15。

## 二、Java 模块（hakira-ledger-trade）

| 类 | 说明 |
|----|------|
| controller/PortfolioController | `/trade/portfolio/**`：列表、创建、详情、设置成分、再平衡、查询/更新限额 |
| controller/PortfolioRiskController | `/trade/portfolio/{id}/risk`、`/risk/check`、`/trade/risk/scan`、`/trade/risk/alerts`、`/ack` |
| service/PortfolioService | 组合 CRUD、snapshot（detail）、再平衡、限额校验；价/名/手数回退查询 |
| service/PortfolioRiskService | 评估、委托前试算、扫描落告警、成交后 onFill、告警列表/确认 |
| mapper/PortfolioMapper | portfolio/portfolio_item/limit 读写；trade_account/trade_position 读取；market_daily_bar 最新收盘；market_instrument/trade_instrument 名称与每手；risk_alert 读写 |
| dto/portfolio/* | 14 个带 @Schema 说明的 DTO：Violation、RiskLimitRequest/View、PortfolioItemRequest/View、PortfolioCreateRequest、PortfolioSummary、PortfolioDetail、RebalanceResponse、RiskCheckRequest/Response、RiskEvaluation、RiskAlertView、RiskScanResult |
| TradeBookingService.book() | 新增：受理成交后调用 `portfolioRiskService.onFill(accountId)`（try/catch，失败只记日志不影响受理） |

## 三、计算口径

```text
当前价(code)   = COALESCE(最新日线收盘, trade_position.last_price, cost_price)
持仓市值       = Σ(qty_total × 当前价)
总权益         = cash_total + 持仓市值
权重           = 持仓市值 / 总权益  (scale 4)
pnlPct         = (当前价 − cost_price) / cost_price  (scale 4)
生效止损/止盈  = 成分级阈值 ?? 组合默认值
触发止损       = pnlPct ≤ 止损阈值；触发止盈 = pnlPct ≥ 止盈阈值
目标数量       = floor(总权益 × 目标权重 / 当前价 / 每手) × 每手
调仓差额       = 目标数量 − 当前持仓数量（正买负卖）
```

委托前试算（BUY）：

```text
orderAmount      = price × qty（price 缺省取最新收盘）
singleWeightAfter = (当前标的市值 + orderAmount) / 总权益
totalAfter        = (当前持仓市值 + orderAmount) / 总权益
违规：orderAmount > maxOrderAmount（MAX_ORDER_AMOUNT）；
      singleWeightAfter > maxSingleWeight（MAX_SINGLE_WEIGHT）；
      totalAfter > maxTotalPosition（MAX_TOTAL_POSITION）；
      orderAmount > cash_available（INSUFFICIENT_CASH）
```

委托前试算（SELL）：qty > qty_available → INSUFFICIENT_POSITION；并估算卖出后权重。

## 四、告警生命周期

1. 来源：`POST /trade/risk/scan`（指定/全部组合）或 `TradeBookingService.book()` 成交后 → `PortfolioRiskService.onFill(accountId)`；
2. 评估：`PortfolioService.detail(id)` 产出 `violations`（MAX_SINGLE_WEIGHT / MAX_TOTAL_POSITION / STOP_LOSS / TAKE_PROFIT）；
3. 去重：`countOpenAlert(portfolioId, code, ruleType)` > 0 则跳过；否则 `insertAlert(alertId="RA-"+ID, ..., status=OPEN, trade_date=当天)`；
4. 查询：`GET /trade/risk/alerts?portfolioId=&status=&ruleType=&limit=`（默认 50，最多 200，按创建时间倒序）；
5. 确认：`ack` 仅对 OPEN 生效（`UPDATE ... WHERE status=OPEN`），置 ACKED 并记录 `acked_at/acked_by`（X-User-Name，缺省 system）；不存在或非 OPEN 返回 1000；
6. 不做自动关闭；价格恢复后由人工确认或后续增加自动关闭策略。

## 五、校验规则（统一 1000 业务失败）

- 组合：名称必填且同账户唯一；账户必须存在（缺省 SIM-001）；
- 成分：代码不能为空/重复，须在 `market_instrument` 或 `trade_instrument` 存在；目标权重 0~1；单标的 ≤ maxSingleWeight；合计 ≤ maxTotalPosition；止损 ∈ (-1,0)；止盈 > 0；
- 限额：maxSingleWeight/maxTotalPosition 必填 (0,1] 且 maxSingle ≤ maxTotal；maxOrderAmount ≥ 0；默认止损 (-1,0)；默认止盈 > 0；更新限额时校验既有成分满足新限额；
- 委托试算：side 仅 BUY/SELL；qty > 0 且为该标的每手整数倍；标的须存在；无价格返回 1000。

## 六、运行与验证

- 服务：trade（9040），新接口在 `/trade/**` 路由下，无需改网关；
- 数据依赖：`file/phase26_portfolio_risk.sql` 已执行；`market_daily_bar` 有该标的行情（无则回退持仓价）；
- 验证：`bash scripts/smoke_accounting.py`（新增 portfolio & risk 只读检查）；`curl` 手工用例见测试报告。

## 七、测试计划

| 用例 | 方法 |
|------|------|
| 组合列表/详情 | GET /trade/portfolio、GET /trade/portfolio/PF-001（现金/持仓/权益/权重/浮盈亏/止损止盈状态） |
| 再平衡建议 | GET /trade/portfolio/PF-001/rebalance（目标数量、差额、金额、剩余现金） |
| 委托前试算 | POST /trade/portfolio/PF-001/risk/check（通过/超单笔金额/超权重/超仓位/现金不足/持仓不足/非法参数） |
| 限额校验 | PUT risk-limit（低于成分目标权重、总仓位不足）；PUT items（合计超上限） |
| 扫描/去重/确认 | PUT 收紧默认止损止盈 → scan 创建两条告警 → 再 scan 不重复 → alerts 列表 → ack → 重复 ack 返回 1000 |
| 成交后触发 | PUT 收紧止盈 → POST /trade/fills 测试成交 → 自动生成 TAKE_PROFIT 告警 |
| 清理与基线 | 删除测试成交/凭证/告警并恢复账户、持仓、限额；reconcile 差额 0 |

## 八、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-16 | 首版：DDL、Java 类、计算口径、告警生命周期、校验与测试计划 |