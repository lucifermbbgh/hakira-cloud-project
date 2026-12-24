# PHASE2-20 二期验收与收口 — 详细设计

> **版本：** v1.0 · 2026-12-24
> **阶段：** PHASE2-20（二期验收与收口）
> **状态：** ✅ 验收通过
> **上游：** [PHASE2-20 设计](../../design/phase2/PHASE2-20-PHASE2-ACCEPTANCE-DESIGN.md)

---

## 一、验收清单（必须全过）

| # | 检查项 | 方法 | 通过判据 |
|---|--------|------|----------|
| 1 | 文档齐全/登记 | `bash scripts/doc-lint.sh` | 0 error / 0 warning |
| 2 | 后端编译/单测 | `bash scripts/ci-local.sh` | exit 0；BUILD/TEST OK |
| 3 | 只读业务冒烟 | ci-local 的 smoke | 25 PASS；SMOKE PASSED |
| 4 | 前端类型/单测/构建 | 在 frontend 执行 typecheck → test:unit → build | 0 error；16 files/51 tests pass；built |
| 5 | 前端 E2E | `npm run test:e2e` | 11 passed，无写请求/下游直连/page error |
| 6 | 容器/compose | `docker compose ls` | 仅 `hakira-cloud-project running(15)`（另有无关 mba-kb） |
| 7 | 部署健康 | `python3 scripts/docker-healthcheck.py` | exit 0；9/9 应用+采集、5/5 infra、ERROR 0、行情最新=12-24 |
| 8 | 链 | `GET /chain/verify` | valid=true；block 25、record 426、matchedVouchers 197；mismatch 0 |
| 9 | 量化基线 | SQL + gateway 只读 | 行业7/成员79/指标9/规则3/指标值1422 |
| 10 | 结算核对 | 关键账户 `/trade/reconcile` | diffCash/diffCost/diffPnl = 0 |
| 11 | 数据收口 | 临时银行实验回滚 | 行业树7、成员79、rules 3（恢复 PHASE2-18 验收态） |
| 12 | 边界 | 对照设计范围 | 延期项全部归入三期候选，无隐藏阻断 |

## 二、执行记录（2026-12-24）

- 基线 commit: `190c4a02`（healthcheck 提前当日采集 bug 修复）；
- 后端：`bash scripts/ci-local.sh` → `CI LOCAL PASSED`（含 25 个只读冒烟；写链路冒烟按默认跳过）；
- 前端：typecheck通过 / vitest 16 files 51/51 / build 成功 / Playwright 11/11；
- 运行：compose 15；healthcheck 全绿；行情 2026-12-24；collector next 2026-12-25 17:35；
- 链：block 25、record 426、matchedVouchers 197、valid=true；无 unanchored；
- 量化快照：industry 7 / member 79 / metric 9 / rule 3 / metric_value 1422 / rule_run 4 / rule_result 316 / trade_instrument 87；decision 2 / item 20 / review 1；
- 清理：临时 `SW21-BANK`（node/member/metric_value/bank rule/runs/trade_instrument）已从 dev 回滚，UAT 同名临时节点也清除；实验对照 JSON 保留在 `.runtime/decision-compare-20261223.json`，不作为正式验收数据。

## 三、验收中发现的异常与处置

1. **行情早采导致 healthcheck 误报**：我们在 16:45 为 12-24 决策演练提前采到 12-24 日线、而日历/17:35 前逻辑 expecting 12-23 → FAIL；修 `scripts/docker-healthcheck.py`：`pre_collect && latest_bar==today` 时按“提前到位”通过。提交 `190c4a02`。之后同步 calendar（8797 条）并补 510300/38 银行数据。该修复不改变 17:35 前“按上一已结算日”的正常逻辑。
2. **临时银行行业导致前端 E2E 失败**：`QuantCatalog` 只取第一个无父级行业（`industries.find(item => !item.parentCode)`）；新增 `SW21-BANK` 后树只剩该节点（`el-tree-node` 1 个，测试期望7）。这不是二期既有范围缺陷，而是三期多行业支持要修的问题。验收前回滚临时银行数据后 E2E 11/11。三期候选需把树改为多根/可选根。
3. **收盘价成交的临时口径**：12-23/24 对照演练因 `execute` 只支持开盘价，使用 `POST /trade/fills` 直接成交事件记账（trade_time=15:00）并手工补 `filled_amount/avg_fill_price/strategy`。该入口不具正常下单的 TRADE_ORDER 权限校验/portfolio 试算，**不进入二期验收**；三期必须设计规范化模拟成交口径。

## 四、收口动作

- 更新 `docs/requirements/ROADMAP.md`：二期阶段序列到 PHASE2-20；三期候选只列顺序/依赖，不获批编号；
- 更新 `docs/design/ARCHITECTURE.md`：验收矩阵 PHASE2-01–19 全 [x]，新增 PHASE2-20 验收行、二期验收结论；
- 更新 `docs/INDEX.md`：登记 PHASE2-20 三件套，二期状态改“已验收”；
- 更新本阶段三件套并跑 doc-lint；
- 不做新的业务功能、不改动验收后数据。

## 五、三期候选的进入门槛（建议）

1. 统一模拟执行口径（close/开盘、费用、风控校验、audit 留痕）后再做多日评估；
2. 手工决策/规则决策都必须有 decision 记录；trades 关联到 decision；
3. 预登记样本 ≥20、同行业与等资金比较，基准/超额/MAE/MFE/费用；
4. 官方行业全量导入前先修 multi-root 树；
5. 达到“全市场日频批处理压力”或“分钟/实时需求”后再做 Spark/Flink。

## 六、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-24 | 首版验收清单、执行记录、异常处置与三期门槛 |