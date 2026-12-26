# PHASE3-01 模拟执行口径统一 — 测试报告

> **版本：** v1.1 · 2026-12-26
> **阶段：** PHASE3-01（三期 A1：模拟执行口径统一）  
> **状态：** 🧪 测试通过，**待用户验收**（实现 review APPROVE；真实写链路端到端烟测待单独授权）  
> **依据：** [设计](../../design/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-DESIGN.md) · [详细设计](../../detailed-design/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-DETAILED-DESIGN.md)  
> **关联：** [API-DOCUMENT v3.36](../../design/API-DOCUMENT.md) · [阶段步骤与排期](../../design/phase3/THIRD-PHASE-STAGE-PLAN-DESIGN.md)

---

## 一、结论

2026-12-26 完成 PHASE3-01 实现与独立测试/review：**技术验证通过，待用户验收**。

- 独立 review（trade-reviewer）：初评 REQUEST_CHANGES → 1 条 blocking（execute 的日终过期 UPDATE 未按 accountId 限定）已修 → focused 复核 **APPROVE**。
- 后端 trade 单测 **33 / 0 failures**（TradeOrderServiceConventionTest 25、TradeOrderMapperSqlTest 3、TradeBookingServiceTradeTimeTest 3、TradeControllerRetirementTest 2）；common 12 pass。
- trade-sim：`test_paper.py` 7 PASS（含 daily signal_day）、`test_signals.py`/`test_rules.py` ALL PASS；`run_paper.py backfill --days 3 --dry-run --no-finalize` PASS。
- 隔离集成冒烟 59/59 PASS；多账户 account-scoped expiry 回归 20/20 PASS。
- dev/uat 迁移 `phase39_trade_execution_convention.sql` 各执行 2 次 exit 0，幂等；dev 220 单、uat 118 单，新列 NULL，未回填。
- `docker-healthcheck.py` 全绿（trade 重新构建后）；`ci-local.sh --no-smoke` PASSED；`doc-lint` 0 error。

**未完成：** 真实 NEXT_OPEN 写链路（trade→outbox→entry 凭证→reconcile→chain）未在 dev 做端到端写烟测，需用户单独授权；SIM-QTEST-01/02 尚无 portfolio；run_paper 真实模拟盘未跑。**不宣称 PHASE3-01 已验收通过。**

## 二、实际执行与证据

| 项 | 命令/结果 | 结论 |
|---|---|---|
| 后端单测 | `mvn -Dmaven.repo.local=.m2repo -pl hakira-ledger-trade -am test` → BUILD SUCCESS；trade 33 tests / 0 fail；common 12 pass | PASS |
| 模拟盘单测 | `python3 trade-sim/test_paper.py` → 7 PASS；`test_signals.py`、`test_rules.py` → ALL PASS | PASS |
| 迁移 | dev/uat 各重复执行 `phase39...sql` 两次 → exit 0；字段 execution_policy/signal_date、索引 idx_trade_order_policy 存在；dev trade_order 220 行/uat 118 行，新列非空 0 | PASS |
| 隔离集成冒烟 | 临时 schema + 临时账户/组合 + 本地新 jar；59/59 PASS（创建校验、下一交易日、防未来、开盘价成交、字段对平、09:30、ops、同日幂等、部分成交剩余 EXPIRED、改单风控、legacy、/trade/fills 停用） | PASS |
| 多账户 expiry 回归 | 临时账户 A/B/C；execute?accountId=A 只处理 A；B 保持 NEW；不带 accountId 时全量 | PASS |
| services/健康检查 | 重新 build+recreate trade 后 `python3 scripts/docker-healthcheck.py` → 全通过；POST /trade/fills 无权限→1000、有权限→已停用 1000；GET 保留 | PASS |
| 文档 | `bash scripts/doc-lint.sh` → 0 error（余 warning 为待补测试报告/未登记，已在收口补）；API-DOCUMENT v3.36 已更新 | PASS |
| 前端类型 | `npm run typegen:trade`；`npm run typecheck` exit 0 | PASS |
| CI | `bash scripts/ci-local.sh --no-smoke` → CI LOCAL PASSED | PASS |

### 验收项逐条（对照设计 §九）

| # | 验收点 | 结果/证据 |
|---|---|---|
| 1 | 日历：周五→周一、跨节日、非交易日 1000、无下一交易日 1000、tradeDate 不等 T+1 提示正确日期 | PASS（单测 + 隔离冒烟） |
| 2 | 创建校验：NEXT_OPEN 必填 signalDate、tif 仅 DAY、portfolio 必填且归属、legacy 兼容 | PASS（9 个负例均 1000、不落单） |
| 3 | 防未来：signalDate 当天的 execute 扫不到；T+1 才成交；tradeDate/signalDate 不可 PATCH | PASS；PATCH 该字段被忽略/不可修改 |
| 4 | 成交：T+1 open、qty/amount/fees/avgFillPrice/status、ORDER_FILLED ops、凭证链路 | 单测/隔离冒烟 PASS；**真实 outbox→entry 凭证未端到端验证** |
| 5 | 生命周期：NEXT_OPEN 当日未成/部分成交剩余→EXPIRED；legacy GTC 续撮；同日额度幂等 | PASS（单测 + 隔离冒烟） |
| 6 | 权限：无 TRADE_ORDER 的 create/cancel/amend/execute 与 POST /trade/fills 被拒；有权限通过 | PASS（运行中实例 + 隔离冒烟） |
| 7 | 风控：创建/改单/执行三处；组合归属；拒绝不留脏单 | PASS |
| 8 | 回归：ci-local/doc-lint/前端 typecheck+unit+build+E2E/healthcheck；量化基线 7/79/3；12-23/24 历史不改；迁移幂等 | ci-local、doc-lint、typecheck、healthcheck PASS；FE-5 W1：typecheck PASS、unit 56/56 PASS、build PASS、专项 E2E PASS；**环境恢复后全量 E2E 重跑 12/12 PASS（29.8s）**；量化基线只读检查不变；历史 fills 31 条不变 |
| 9 | run_paper 迁移走委托链；dry-run 不变；POST /trade/fills 停用；历史调用方清理 | dry-run/test_paper PASS；真实 run_paper 未跑（待授权）；POST 已停用 |

## 三、Review 发现与修复

**Blocking（已修）**：`execute` 的日终过期 UPDATE 未带 accountId，`execute?accountId=SIM-001` 会把其他账户当日到期单静默 EXPIRED，而响应看不到。

- 修复：`expireNextOpenOrders` / `expireDayOrders` 加 `accountId` 参数，SQL 加 optional `AND account_id = #{accountId}`；select 与 UPDATE 使用同一过滤；`execute` 传 acc（null 保持全量）；新增 2 个 service 测试 + MapperSqlTest 断言；详细设计 v1.1 同步。
- 独立复核：trade-reviewer focused review **APPROVE**，33 tests 重新跑通。

**一并修复的 non-blocking**：`run_paper.py` daily 的 signalDate 改取 `all_dates` 中 day 的前一交易日（不盲用 last_run_date，防漏跑导致 execute 扫不到→EXPIRED），加测试。

**保留风险/后续**：并发 execute 无行锁（无超买，但第二路可能 duplicate key 报错；非阻断）；`trade-sim/publish_strategy.py` 仍只接受 ACCEPTED/FILLED、time 15:00，非本阶段写范围，需另排；PATCH executionPolicy/signalDate/tradeDate 被 Jackson 忽略（不会修改，设计允许）；NEXT_OPEN 过期 SQL 的 trade_date<= 与 legacy DAY 语义一致，accountId 传入时只本账户。

## 四、改动文件（PHASE3-01）

- 迁移：`file/phase39_trade_execution_convention.sql`；`scripts/db-init.sh`；`docs/conventions/目录约定.md`。
- 后端：`TradeOrderService`、`TradeOrderMapper`、`TradeBookingService`、`TradeOrderController`、`TradeController`、`OrderCreateRequest`（路径见详细设计）。
- 测试：`hakira-ledger-trade/src/test/...`（4 类 33 tests、mockito-extensions、logback-test.xml）。
- 模拟盘：`trade-sim/run_paper.py`、`replay.py`、`test_paper.py`。
- 文档：API-DOCUMENT v3.36、设计 v1.2、详细设计 v1.1、本报告、INDEX/ARCHITECTURE 状态（Lead 收口）。
- 前端（Kimi FE-5 W1，另入本次提交）：`frontend/src/api/trade.ts`、`frontend/src/api/market.ts`、`TradeOrdersView.vue`、`QuantDecisionReview.vue`、`TradeExecutionResult.vue`、`frontend/src/api/types/trade.ts`；测试 `frontend/tests/unit/phase3.spec.ts`、`frontend/tests/e2e/phase3-next-open.spec.ts`；FE-5 文档 v1.2 / README。

## 五、未验证 / 待用户授权

1. **真实 NEXT_OPEN 写链路烟测**：成交→outbox→entry 凭证→trade_voucher_link→reconcile 三项差 0→chain verify valid。隔离冒烟为防污染 dev 禁用了 outbox；未在 dev 写。需用户单独授权。
2. **SIM-QTEST-01/02 无 portfolio**：NEXT_OPEN 创建会 1000「必须 portfolioId」；A1 不擅自新建/设限额（设计 §十）。
3. **run_paper 真实模拟盘**：未跑（需授权）；dry-run 与 fake API 测试已过。
4. **前端全量 E2E**：FE-5 W1 专项 E2E 单独通过；全量 E2E 曾在 Nacos OOM/服务 503 期间 9/12；后端修复、healthcheck 通过后 **2026-12-26 12:15 重跑全量 E2E → 12/12 passed (29.8s)**。此项已关闭。

## 六、验收签署（待用户）

- 实施/测试：DeepSeek Harness + trade-builder / trade-reviewer（2026-12-26）；
- 用户验收：⏳ 待签（未进入下一门禁）；下一步可安排授权的端到端写烟测（建议先给 QTEST 测试账户建小限额 portfolio）。
