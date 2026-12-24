# PHASE2-20 二期验收与收口 — 测试报告

> **版本：** v1.0 · 2026-12-24
> **阶段：** PHASE2-20（二期验收与收口）
> **状态：** ✅ 验收通过（PHASE2 二期 v1.0 收口）
> **依据：** [设计](../../design/phase2/PHASE2-20-PHASE2-ACCEPTANCE-DESIGN.md) · [详细设计](../../detailed-design/phase2/PHASE2-20-PHASE2-ACCEPTANCE-DETAILED-DESIGN.md)

---

## 一、结论

**2026-12-24，PHASE2 二期验收通过。** 按用户 2026-12-24 的授权执行验收：PHASE2-01–19 的开发/测试/文档均已落地，当前系统基线回归全绿；PHASE2-20 收口后，二期 v1.0 **无阻断缺陷**，可宣布「二期开发完成」。不纳入二期验收的扩展项（官方全行业/全市场、实时/Flink/Spark、FISCO BCOS 真链等）转入三期候选，不算失败。

## 二、本次实际验收（2026-12-24）

| 项 | 命令/结果 | 结论 |
|---|---|---|
| 后端编译+common 单测+冒烟 | `bash scripts/ci-local.sh` → `CI LOCAL PASSED`；BUILD/TEST OK；25 项只读冒烟 PASS（写链路冒烟按默认跳过） | PASS |
| 文档规范 | `bash scripts/doc-lint.sh` → 0 error / 0 warning | PASS |
| 前端类型 | `npm run typecheck` → exit 0 | PASS |
| 前端单测 | `npm run test:unit` → 16 files / **51 tests passed** | PASS |
| 前端构建 | `npm run build` → built | PASS |
| 前端 E2E | `npm run test:e2e` → **11 passed (25.6s)** | PASS |
| 容器 | `docker compose ls` → `hakira-cloud-project running(15)`（另有无关 mba-kb） | PASS |
| 部署健康 | `python3 scripts/docker-healthcheck.py` exit 0；9/9 应用+采集、5/5 infra、近10m ERROR/Exception 0、login OK、orders=220、quant nodes=7、chain valid、行情 2026-12-24、collector next 2026-12-25 17:35 | PASS |
| 链 | valid=true；block 25、record 426、matchedVouchers 197、matchedPeriods 6、mismatchedPeriods 0、unanchoredVouchers 0、unanchoredAuditEvents 0 | PASS |
| 账户对账 | SIM-001 / SIM-ACCT-02 / SIM-QTEST-01 / SIM-QTEST-02 的 diffCash/diffCost/diffPnl 全部 0.0 | PASS |

### 验收快照 DB 计数

| 表/视图 | 数量 |
|---|---:|
| quant_industry_node / member | 7 / 79 |
| quant_metric / metric_value | 9 / 1422 |
| quant_rule / rule_run / rule_result | 3 / 4 / 316 |
| quant_decision / decision_item / decision_review | 2 / 20 / 1 |
| trade_instrument / trade_account | 87 / 4 |
| trade_order / trade_fill | 220 / 193 |

### 文档/范围收口

- `docs/INDEX.md`、`docs/design/ARCHITECTURE.md`、`docs/requirements/ROADMAP.md` 更新：PHASE2-01–19 验收矩阵全部 `[x]`，新增 PHASE2-20 三件套并收口；
- 验收基线 commit：`190c4a02`（含 healthcheck 提前采集判定修复）；
- 二期范围 defined：行情→策略/指标→决策→成交→凭证→审计→链→复盘；延期项写进 PHASE2-20 设计「三期候选」。

## 三、验收中发现并处理的事项

1. **提前采到 12-24 日线时 healthcheck 误报（已修）**：`pre_collect` 逻辑在 17:35 前只接受上一交易日，提前采集了当日数据反而 FAIL。`scripts/docker-healthcheck.py` 增加 `pre_collect && latest_bar==today` 的通过分支；提交 `190c4a02`。并补 `sync-calendar`（8797 条），healthcheck 恢复全绿。
2. **临时 SW21-BANK 数据导致前端 E2E 1 条失败（已回滚）**：为 12-23/24 人工 vs AI 演练临时加了 38 只银行行业/指标/规则；`QuantCatalog` 只取第一个根（`industries.find(item => !item.parentCode)`），于是行业树从 7 个节点变 1 个，E2E 失败。已回滚 dev/uat 的临时银行节点/成员/指标/规则，恢复到 7 节点/79 成员/3 规则/1422 指标值/87 标的；重跑 E2E 11/11。**多根行业树列入三期候选（UI 缺陷）**。
3. **收盘价成交为临时回填口径（转三期）**：12-23/24 对照演练通过 `POST /trade/fills`（成交事件记账，自动将 trade_time 设为 15:00）按收盘价记账，并手工补 `filled_amount/avg_fill_price/strategy`；这绕开账号下单的 TRADE_ORDER 权限校验与 portfolio 风控试算。**不把它当二期正式执行路径，也不把它记入正式验收数据**；三期必须设计统一口径（正式 close/auction 订单类型或次日开盘约定）。

## 四、未纳入二期验收 / 三期候选

- 模拟执行口径统一、手工决策记录、decision→trade→review 强绑定、自动化日跑/评估标准；
- 官方申万 2021 全行业、全市场数据、更多因子/基准，以及多根行业树 UI；
- 风控告警 ACK 后仍可重新生成 OPEN 的处置语义；
- Flink/Spark 实际作业、实时/分钟级、FISCO BCOS 真链、多租户/生产硬化（按需后置）。

详细候选与门槛见 [PHASE2-20 设计 §六](../../design/phase2/PHASE2-20-PHASE2-ACCEPTANCE-DESIGN.md)。

## 五、边界说明

- 本报告只对当前验收快照负责；历史阶段更细的用例证据看各自 `PHASE2-01–19` 测试报告，本轮不再逐个重放；
- 12-23/24 的人工 vs AI 对照是 1 天、1 次的探索性演练（人工 -203.69 元，AI -171.09 元；投入资金收益率 -0.4632% vs -1.2477%），**不用于二期验收，也不能得出 AI 有效性结论**；
- 验收通过不等于“生产就绪”：多租户、密钥外置、可观测性硬化等仍在三期/生产前处理。

## 六、验收签署

- 授权：用户（2026-12-24「按照你的设想，执行验收，完成二期开发，然后评估下一轮…第三期」）；
- 执行：DeepSeek Harness；
- 结果：**PHASE2 二期 v1.0 — ✅ 验收通过（0 阻断）**；验收日期 2026-12-24。

## 七、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-24 | 首版：PHASE2-20 验收通过；验收证据、发现问题与三期候选 |