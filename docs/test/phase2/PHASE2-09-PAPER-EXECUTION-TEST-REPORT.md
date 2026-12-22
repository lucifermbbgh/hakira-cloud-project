# PHASE2-09 模拟盘执行闭环 — 测试报告

> **版本：** v1.0 · 2026-12-22
> **阶段：** PHASE2-09
> **状态：** ✅ 开发/测试通过（待验收）
> **设计：** [设计文档](../../design/phase2/PHASE2-09-PAPER-EXECUTION-DESIGN.md) · [详细设计](../../detailed-design/phase2/PHASE2-09-PAPER-EXECUTION-DETAILED-DESIGN.md)

---

## 一、结论

PHASE2-09 v1.0 打通了「策略信号 → 风控试算 → 成交入账 → 凭证 → 对账 → 存证」的模拟盘执行闭环。在真实日线行情下（2026-06-22~2026-12-14，120 交易日），用 PHASE2-08 默认 `etf_momentum` 策略向 Java trade 实盘账户 **SIM-001** 回填执行了 **15 笔成交**（6 买 / 9 卖，其中 2 笔为清掉账户原有 600000/510300 持仓），全部通过 PF-PAPER 风控试算并入账：成交 118→133 笔，凭证 119→134 张，对账三项差额为 0，链上 7 区块 291 条记录全部匹配，链上对账 PASS。

## 二、环境

| 项 | 值 |
|----|-----|
| 服务 | gateway 9000 · auth 9010 · entry 9020 · stock 9030 · trade 9040（均在线） |
| 数据库 | MySQL 容器 `hakira_ledger_mysql`，库 `hakira_ledger_dev`（UAT 同步执行 phase28） |
| 行情 | 10 只 ETF 日线 + 000300 指数（最新 ETF 2026-12-14；2026-12-15 之后尚未补齐） |
| 账户/组合 | 交易账户 SIM-001（**单账套复用**）；组合 PF-PAPER（新增，挂 SIM-001）；PF-001 保持不变 |
| 策略 | `etf_momentum` 默认参数（20 日动量、MA60、Top3、5 日调仓、−6% 止损、+20% 止盈、大盘 MA60 风控） |
| 初始状态 | 现金 184,786.81；600000 1,000 股；510300 1,000 份（PHASE2-01/02 历史回放遗留） |
| 组合限额 PF-PAPER | 单票 50% · 总仓位 100% · 单笔 150,000 · 止损 −6% · 止盈 +20% |

## 三、执行结果（backfill，真实 Java 入账）

```bash
cd trade-sim
python3 run_paper.py backfill --days 120 --out out-paper
```

| 指标 | 值 |
|------|------|
| 窗口 / 交易日 | 2026-06-22 ~ 2026-12-14 / 120 |
| 初始权益 → 期末权益（本地收盘估值） | 199,037.81 → **184,253.93** |
| 总收益 / 基准（000300） | **−7.43%** / −20.98% |
| 最大回撤 | −8.26% |
| 成交 | 15 笔（6 买 / 9 卖）；风控拒绝 0；失败 0；费用合计 195.12 |
| 决策记录 | 47 条（rebalance_signal / orders / exit / execution） |
| 期末持仓 | 空仓（2026-07-14 清仓后，沪深300 在 MA60 下方一直 risk_off） |

### 3.1 成交明细

| 日期 | 方向 | 代码 | 数量 | 成交价 | 金额 | 佣金 | fillId |
|------|------|------|-----:|------:|-----:|-----:|--------|
| 2026-06-23 | SELL | 510300 | 1,000 | 5.079 | 5,079.00 | 5.00 | PAPER-20260623-0001 |
| 2026-06-23 | SELL | 600000 | 1,000 | 9.140 | 9,140.00 | 5.00 | PAPER-20260623-0002 |
| 2026-06-23 | BUY | 159949 | 29,800 | 2.100 | 62,580.00 | 15.65 | PAPER-20260623-0003 |
| 2026-06-23 | BUY | 159915 | 14,300 | 4.379 | 62,619.70 | 15.65 | PAPER-20260623-0004 |
| 2026-06-23 | BUY | 512880 | 55,700 | 1.127 | 62,773.90 | 15.69 | PAPER-20260623-0005 |
| 2026-06-30 | SELL | 159915 | 14,300 | 4.224 | 60,403.20 | 15.10 | PAPER-20260630-0001 |
| 2026-06-30 | SELL | 159949 | 29,800 | 2.022 | 60,255.60 | 15.06 | PAPER-20260630-0002 |
| 2026-06-30 | BUY | 588000 | 27,300 | 2.257 | 61,616.10 | 15.40 | PAPER-20260630-0003 |
| 2026-06-30 | BUY | 510500 | 6,800 | 8.944 | 60,819.20 | 15.20 | PAPER-20260630-0004 |
| 2026-07-03 | SELL | 588000 | 27,300 | 2.089 | 57,029.70 | 14.26 | PAPER-20260703-0001 |
| 2026-07-07 | SELL | 512880 | 3,700 | 1.157 | 4,280.90 | 5.00 | PAPER-20260707-0001 |
| 2026-07-07 | BUY | 588000 | 28,500 | 2.080 | 59,280.00 | 14.82 | PAPER-20260707-0002 |
| 2026-07-14 | SELL | 510500 | 6,800 | 8.293 | 56,392.40 | 14.10 | PAPER-20260714-0001 |
| 2026-07-14 | SELL | 512880 | 52,000 | 1.098 | 57,096.00 | 14.27 | PAPER-20260714-0002 |
| 2026-07-14 | SELL | 588000 | 28,500 | 2.094 | 59,679.00 | 14.92 | PAPER-20260714-0003 |

### 3.2 对账（/trade/reconcile?accountId=SIM-001）

| 项 | 账面 | 账簿 | 差额 |
|----|-----:|-----:|-----:|
| 现金 | 184,253.93 | 184,253.93 | **0** |
| 持仓成本 | 0.00 | 0.00 | **0** |
| 已实现损益 | −15,746.07 | −15,746.07 | **0** |

### 3.3 凭证与存证

| 项 | 执行前 | 执行后 |
|----|-------:|-------:|
| trade_fill | 118 | 133 |
| trade_order | 118 | 133 |
| journal_entry | 119 | 134 |
| trade_voucher_link | 118 | 133 |
| audit_log | 136 | 151 |
| chain_block | 4 | 7 |
| chain_record | 259 | 291 |

- 新凭证操作人 `paper-strategy`（X-User-Name），示例：`PAPER-20260623-0001 → PZ-20260623-002`；
- 区块 5：`height=5`，`MIXED`，`itemCount=30`（15 凭证 + 15 审计事件），blockHash `f25e7522e9455ae70d1e5a84d7da41780cb896002577a308d04a2f6ab6becc6e`；
- 区块 6 / 7：`PERIOD` 期间快照 202606 / 202607（各 1 条）；
- `/chain/verify`：`valid=true, chainValid=true, blockCount=7, recordCount=291, voucherRecords=134, matchedVouchers=134, mismatchedVouchers=0, matchedAudit=151, mismatchedAudit=0, matchedPeriods=6, mismatchedPeriods=0, unanchoredVouchers=0, unanchoredAuditEvents=0`；
- `/chain/reconcile`：`runId=CR-20261222174905970022`，`status=PASS`，`matchedVouchers=134`，`mismatchedVouchers=0`。

### 3.4 风控告警（回填附带，需注意口径）

执行后 `risk_alert` 共 11 条（均为 OPEN，trade_date=2026-12-22）：

- PF-PAPER：STOP_LOSS 5 条（159949/159915/512880/510500/588000）；
- PF-001：STOP_LOSS 5 条 + MAX_TOTAL_POSITION 1 条（metric 0.9150 > 0.90）。

> 说明：回填按「最新 12-14 收盘价」对 6 月份的成交做 onFill 评估（stop-loss 值 −51%/−46%/−26% 等是 12-14 价 vs 6 月成本），并非当时交易日的真实风控告警；PF-001 的 0.9 总仓位上限在策略满仓 0.95 时触发告警属正常监控。这些告警不影响交易/入账结果，未清理。

## 四、dry-run 与 daily 验证

- `python3 run_paper.py backfill --days 120 --dry-run --out out-paper-dry`：本地影子账户执行 15 笔，初始 199,037.81 → 184,253.93，收益 −7.43%，最大回撤 −8.26%，风控拒绝 0；与实盘结果一致；
- `python3 run_paper.py daily --out out-paper`：以最新交易日 2026-12-14 运行 → 执行 0 笔（risk_off，无待执行计划 → 新计划 []），权益 184,253.93，写 `state.json`（`last_run_date=2026-12-14, strategy_state={step:1,last_rebalance:0}, pending_orders=[]`）；
- 同日再运行：`[daily] 2026-12-14 已运行过（state.last_run_date 相同），跳过` —— 同日幂等通过；
- `daily` 的 plan 执行路径与 `backfill` 共用 `execute_plan`/`finalize`（后者已被 15 笔真实验证）。

## 五、单测与回归

- `python3 test_paper.py`：3/3 通过（组合详情→账户视图；计划→次日开盘价成交、ETF 佣金 5 元、T+1 解锁；费用口径）；
- `python3 test_signals.py` 4/4、`python3 test_rules.py` 9/9；
- `python3 run_demo.py`（118 笔、恒等式 0）、`python3 run_real.py`（25 笔、恒等式 0）未受本次影响；
- `python3 scripts/smoke_accounting.py` 通过、`bash scripts/doc-lint.sh` 0/0；
- `phase28_paper_portfolio.sql` 已执行 dev 与 uat（`INSERT IGNORE` 幂等），`PF-PAPER` 组合 API 返回 10 个成分、totalTargetWeight 0.95。

## 六、对 dev 数据基线的影响（重要）

- **SIM-001 历史回放基线已变化**：trade_fill 118→133，journal_entry 119→134，cash 184,786.81→**184,253.93**，持仓已清空；`202606`、`202607` 新增 OPEN 期间；新增 15 张凭证（PZ-20260623/0630/0703/0707/0714-*）；
- **新增** PF-PAPER 组合（挂在 SIM-001）；PF-001 组合/限额/成分未改；
- 存证：区块 4→7，记录 259→291；原 PHASE2-07 v1.1 基线（4 区块/259 记录）已被追加新区块，但历史区块哈希不变（height1~4 未动）；
- 新增 11 条 risk_alert（见 3.4）。

## 七、限制与未完成

- 行情仍停在 2026-12-15（ETF 12-14）；`scripts/paper-trade-daily.sh` 与 cron 示例已提供，但**尚未安装 cron、未补 12-16 之后行情**；开机后首次 daily 需要先跑 `scripts/market-collect-daily.sh`；
- 账簿为单账套，模拟盘复用 SIM-001；多账户/多策略分账需要为 1002/1101/6111 增加账户辅助维度（后续阶段）；
- 未提供 Java 侧委托/撤单 API（前端交易操作页仍待后续）；本次仅有策略计划（state.pending_orders）+ 成交入账；
- 回填风控试用最新价估值（伪影告警），日度 forward 模式无此问题；
- 回填无断点续跑（直接重跑可能因状态已变而重新生成计划；fillId 幂等可防重复入账）；
- 无滑点/冲击成本；T+1 在 Java 记账层未强制（依赖「T 收盘决策→T+1 开盘执行」链路）。

## 八、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-22 | 首版：120 日 backfill 15 笔、对账 0、链 7 区块 291 条全匹配、daily 幂等、单测 3/3；记录基线变化与限制 |