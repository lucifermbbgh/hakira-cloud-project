# 第三期启动交接 — PHASE2 验收之后

> **文档 ID：** DOC-THIRD-PHASE-HANDOFF  
> **版本：** v1.0 · 2026-12-25  
> **性质：** 会话交接 / 三期启动 brief（不占 PHASE 编号，不是已立项阶段）  
> **基线：** 分支 `release-202612-quantTrading`，本文件落盘前 HEAD `e2fa4ef8`（二期验收收口）  
> **用途：** 三期请另开新对话——新对话先读此文件，不要读旧对话的全文。

---

## 0. 一句话

**二期 v1.0 已于 2026-12-24 验收通过（PHASE2-20），从三期开始新的工作。**

三期建议分两个标段：

- **三期 A（主线，先做）：量化研究 + 交易执行闭环** — 执行口径统一、手工决策、decision→trade→review 强绑定、自动化评估、官方行业/全市场数据、多根行业树 UI、风控告警处置；
- **三期 B（专项，触发式，先不做）：大数据/实时计算** — Spark 全市场日批、Flink 流式实时；等全市场批量压力或实时数据/事件需求出现再立项。

**不要把新功能继续塞进 PHASE2，已经封版；不要为了三期把已验收的 2-20 改回未完成。**

## 1. 新对话开场提示（可直接复制）

```text
请先读 docs/requirements/THIRD-PHASE-HANDOFF-2026-12-25.md 与 docs/design/phase2/PHASE2-20-PHASE2-ACCEPTANCE-DESIGN.md、docs/requirements/ROADMAP.md。
这是三期的新对话；二期 v1.0 已验收（2026-12-24，PHASE2-20）。先复核 git log/status 和 python3 scripts/docker-healthcheck.py，
然后按交接文档的三期 A 建议，先从 A1（模拟执行口径统一）做设计——先不要动 PHASE2 范围、不要启动三期 B；
三期正式编号/文档目录需我确认后你再落盘。
```

## 2. 二期验收基线（已封版）

- 验收日期：**2026-12-24**；结论：**PHASE2-20 二期验收通过，0 阻断**，二期 v1.0 完成。
- 验收设计/详设/报告：
  - `docs/design/phase2/PHASE2-20-PHASE2-ACCEPTANCE-DESIGN.md`
  - `docs/detailed-design/phase2/PHASE2-20-PHASE2-ACCEPTANCE-DETAILED-DESIGN.md`
  - `docs/test/phase2/PHASE2-20-PHASE2-ACCEPTANCE-TEST-REPORT.md`
- 近期关键提交：
  - `50e96978` PHASE2-19 量化决策卡、T+1 预览与复盘（后端）
  - `24622bbd` 前端量化研究工作台 + Docker 部署
  - `616d23af` 前端量化决策与复盘报告
  - `190c4a02` healthcheck 提前当日采集判定修复
  - `933e3b96` PHASE2-20 二期验收收口文档
  - `e2fa4ef8` ROADMAP 尾随空格清理
- **验收测试结果（2026-12-24 实际跑）**：
  - 后端：`bash scripts/ci-local.sh` → exit 0，BUILD/TEST OK，25 项只读冒烟 PASS，`doc-lint: 0 error(s), 0 warning(s)`；
  - 前端：typecheck 通过；16 files / **51/51 unit** passed；build 成功；**11/11 E2E** passed（25.6s）；
  - compose：**`hakira-cloud-project running(15)`**；healthcheck 全绿（9/9 应用+采集、5/5 infra、ERROR 0、行情 2026-12-24、collector next 2026-12-25 17:35）；
  - 链：`valid=true`，**block 25 / record 426 / matchedVouchers 197 / matchedPeriods 6**，unanchored 0、mismatch 0；
  - 4 个账户 reconcile：diffCash / diffCost / diffPnl 全 0；
  - 量化基线：industry 7 / member 79 / metric 9 / metric_value 1422 / rule 3 / rule_run 4 / rule_result 316 / decision 2 / decision_item 20 / decision_review 1；trade_instrument 87；trade_order 220 / trade_fill 193 / trade_account 4。

## 3. 现状数据（不要弄错）

### 3.1 账户

| account_id | 当前名称 | 说明 |
|---|---|---|
| SIM-001 | 模拟账户01 | 老样例账户，有 10 只样例持仓；现金 2,929.96 左右 |
| SIM-ACCT-02 | 模拟账户02 | 旧测试账户；**账户号按历史保留，不再改** |
| SIM-QTEST-01 | 量化对照-AI | 12-23 买入 12-24 全卖，现金 **99,903.21**，无有效持仓 |
| SIM-QTEST-02 | 量化对照-人工 | 初始 100,074.30；12-23 买入 12-24 全卖，现金 **99,870.61**，无有效持仓 |

- 账户显示名曾被统一改成上面的名称；`account_id` 主键没改（SIM-ACCT-02 的历史编号因凭证/链记录引用太广不迁移）。**以后新账户用 `SIM-XXX` 规则，别再用 `SIM-ACCT-02` 这种。**
- `SIM-QTEST-01` / `02` 的账户行**仍有数量 0 的旧持仓行**，看 `positionCount` 可能是旧行数，但 positive positions 为 0；不要以此判断持仓。

### 3.2 量化数据

- 唯一正式行业：**SW21 医药生物**，7 节点 / 79 只人工种子（化学制药15、中药13、生物制品14、医疗器械12、医疗服务13、医药商业12）；`quant_metric` 9 个；`quant_metric_value` **1422**（12-18 与 12-22 各711）；
- `quant_rule`=3（2 种子 + CRUD 测试 `QR-TEST-SCORE-001`）、`quant_rule_run`=4（含 12-18 的评分 run）、`quant_rule_result`=316；
- **临时银行池已回滚**：`SW21-BANK` node/member/metrics、`QR-BANK-SCORE-V1` rule/runs、38 家新增的 trade_instrument 都删了。不要再带它做验收；医药 E2E 仍然断言 **7 节点 / 79 成员 / 3 规则**。
- 12-23/24 人工 vs AI 对照数据在 `.runtime/decision-compare-20261223.json`（含买入/卖出现金流、复刻的计算），不在 quant_decision 表：
  - 人工（SIM-QTEST-02）：600036 10 笔×100 股 @43.92 买，@43.80 卖；买费 50.40，卖费 33.29 → 净 **−203.69 (投入资金 −0.4632%)**；
  - AI（SIM-QTEST-01）：银行 Top10 各100股（临时规则选出）买 13,662，卖 13,598，买卖费 50.15+56.94 → 净 **−171.09 (投入资金 −1.2477%)**；
  - 同期 000300 +0.0013%；全银行 38 只等权 −0.4028%；昨日 Top10 等权 −0.6612%；昨日 Top10 今日仍 9/10 在 Top10。**一天一次的探索样本，不能下 AI 有效性结论。**

## 4. 运行环境 / 当前状态

- 仓库 `/Users/hakira/app/hakira-cloud-project`，分支 `release-202612-quantTrading`。
- 服务（15 容器）：gateway 9000 / auth 9010 / entry 9020 / stock 9030 / trade 9040 / **quant 9045** / workflow 8085 / task 8086 + frontend 5173 + collector + mysql/nacos/kafka/redis/sentinel。
- **2026-12-25 17:04 发生过一次容器整体停止**（18 小时前 Exited，疑似环境停机）：已用**根 `docker compose up -d`** 恢复，卷 `hakira_ledger_mysql_data` 还在；重启后要等 `POST /login` 返回 200 再跑 healthcheck（gateway 启动时曾短暂 `No servers available for service: hakira-ledger-auth` → 503；等 Nacos 注册 1–2 分钟恢复）。恢复后 login 200，接口/链正常；启动错误在 10 分钟窗口内会让 healthcheck 暂时 FAIL，过窗后再复跑。
- 命令环境注意：这个机器的 compose 常要 `DOCKER_CONFIG=$PWD/.runtime/docker docker compose ...`；`python3 scripts/docker-healthcheck.py` 是只读门禁。
- **当前数据口径**：2026-12-25 17:04 时 `market_daily_bar` 最新=2026-12-24（12-25 的 17:35 采集尚未到），collector next 2026-12-25 17:35。到 17:35 后会自动采到 12-25；若又手动提前采，**必须同时 `sync-calendar`** 补交易日历，否则 healthcheck 的 freshness 会 FAIL。
- `scripts/docker-healthcheck.py` 已有 `pre_collect && latest_bar == today` 的通过分支（190c4a02）；**手动早采当天日线**仍要跑 `docker exec hakira_ledger_collector python -m market_collector sync-calendar` 和 `sync-daily --incremental --codes ...`，否则日历最新不匹配。
- 如果 Nacos 被单独重建（无卷，IP 会变）：按 AGENTS `docker compose up -d --force-recreate --no-deps gateway auth entry stock trade workflow task`（现 AGENTS 没列 quant；quant 仅用 DB，无 Nacos）。不要单独起 infra。

## 5. 三期 A（主线，先做）— 工作包建议

> 前提：三期还没有正式编号。现 `scripts/doc-lint.sh` **只认 phase1/phase2**（`PHASE[12]-NN`），**不要把三期文档塞进 phase2 编号**或根目录。要先和用户确认三期文档命名/目录（建议加 `phase3` 支持与 `PHASE3-NN` 编号规则，并同步 doc-lint / 规范 / INDEX）。

### A1（第一项）模拟执行口径统一

- 现状：`TradeOrderService.execute` 的撮合只有 MARKET（开盘价）和 LIMIT（`min/max(open,limit)`，触及才成交），**没有收盘价成交**；12-23/24 对照为了按15:00价成交，用了 `POST /trade/fills`（成交事件记账）直接写成交（`trade_time` 自动=15:00）并手工补 `filled_amount/avg_fill_price/strategy`。
- 问题：`POST /trade/fills` 不走正常 `TRADE_ORDER` 权限校验、没有 portfolioId 时的试算、没有规范 ops log，容易绕过风控；不适合作为长期模拟执行入口。
- 需要设计：正式 `CLOSE` / 集合竞价 or“收盘决策→次日开盘”口径（二选一），走权限+风控+ops 审计；成交字段一致；回测/模拟说明；测试覆盖。

### A2 手工决策与 decision→trade→review 强绑定

- `quant_decision` 只能从 `quant_rule_run` 生成；这次人工 600036 是手选，没法形成 decision 记录（只有 strategy 字符串/成交）。
- 需要 `source=RULE|MANUAL` 决策入口（或 manual decision API），并让 review 能明确找到对应成交；建议不再靠约定 `trade_order.strategy=decisionId` 唯一关联。

### A3 自动化日跑 + 评估标准

- 现在：collector→metrics→rules→decision→nextday execute→review→anchor 靠人手动跑；没有调度和幂等链。
- 评估建议：预登记样本 ≥20–30、同行业、等预算/等权、同一时点、同费用口径，报告 netReturn / benchmark / excess / MAE/MFE / drawdown；防止 1 天 1 次的结论。

### A4 官方行业/全市场数据 + 多根行业树 UI

- 正式申万2021 全行业/全市场（当前只有 79 只医药人工种子 + 9 个日频指标；没有基本面/多年滚动回测/官方行业成分）；
- **已知 UI bug**：`frontend/src/components/quant/QuantCatalog.vue` 树只取第一个无父级行业（`industries.find(item => !item.parentCode)`），加 `SW21-BANK` 后整棵树只剩 1 个 `.el-tree-node`，E2E 失败。多行业需要改多根树（可选根/懒加载）并更新 E2E，不要用回滚掩盖。

### A5 风控告警处置语义

- `risk_alert` ACK 只改 `status=ACKED, acked_at, acked_by`（如 `RA-20261222174901714439`：PF-001 / SIM-001 / MAX_TOTAL_POSITION，0.915 vs 0.90）；不改限额/持仓，不自动平仓；
- 去重只看 `OPEN`，**ACK 后仍超限再 scan 会新建同规则 OPEN**。建议加“处置动作/结果/备注/去重周期”；ACK 文案建议“已知悉”。
- 带有 `portfolioId` 的正常下单才有 order-time risk check；`POST /trade/fills` 不走它（见 A1）。

## 6. 三期 B（大数据/实时专项）— 先不做

- `hakira-ledger-flink` / `hakira-ledger-spark` 只有 2 个启动类，没有 Job、没在 compose 里；一期 PHASE1-06「大数据审计」实际是 **Kafka + Spring Consumer**，不是 Flink/Spark。
- 组合风控（限额/止损/告警）和审计规则是 Java/MySQL 业务，不叫“大数据层”。
- 触发条件（满足任一才立项）：全市场日频批量压力、多年回测、分钟/逐笔实时、实时告警 SLA。
- 先 Spark 日批，再 Flink 流；不要在 A1–A4 前开跑。

## 7. 已知坑位 / 不要重复踩

1. `QuantCatalog.vue` 单根假设（见 A4）；不要以为是数据错了。
2. `QuantResearchView` E2E 断言：7 `.el-tree-node`、79 member rows、9 metrics、3 rules、9 指标 values、run 79/10、5 detail rows、益丰药房等；改动量化数据前看 `frontend/tests/e2e/quant-research.spec.ts`。
3. 12-23 19 是周六，建单被「非交易日」拒；12-24 是交易日。
4. 12-24 日线曾早采：没有 `sync-calendar` 时 healthcheck FAIL；healthcheck 修了 `pre_collect` 分支。
5. 临时数据要回滚干净（node/member/indicator/rule/run/trade_instrument）；**量化 E2E 已按 7/79/3 验证**。不要带 `SW21-BANK` 做验收。
6. 不要改 `account_id`（凭证/链引用广），不要动 001 的样例持仓。
7. 新对话不需重读旧对话；权威资料 = 本 handoff + PHASE2-20 三件套 + ROADMAP/ARCHITECTURE/INDEX。
8. 文档规范：除设计/测试文档外新增文档先问用户；阶段只写 PHASE1/PHASE2（三期编号先确认）；提交前 `bash scripts/doc-lint.sh`。
9. 发现健康检查不通过先看 healthcheck 输出，不宣称完成；2026-12-25 17:04 重启后的 10 分钟窗口已有旧 ERROR 计数。

## 8. 常用命令

```bash
cd /Users/hakira/app/hakira-cloud-project
git log --oneline -3 && git status --short
DOCKER_CONFIG=$PWD/.runtime/docker docker compose ls
python3 scripts/docker-healthcheck.py
bash scripts/doc-lint.sh
bash scripts/ci-local.sh
cd frontend && npm run typecheck && npm run test:unit && npm run build && npm run test:e2e
# 登录：POST http://localhost:9000/login  表单 username=admin&password=admin123
```

## 9. 交接相关的下一步（待用户定）

- 确认三期编号 / 文档目录规范（doc-lint 当前只支持 phase1/phase2）；
- 确认三期 A 先做 A1 还是 A1+A2 一起；
- 是否保留当前 4 个账户与 QTEST 对照样本做历史档案；
- 三期 B 的触发条件/预算先不承诺。

## 10. 相关文档

- `docs/design/phase2/PHASE2-20-PHASE2-ACCEPTANCE-DESIGN.md`（§六 三期候选） / `…-DETAILED-DESIGN.md` / `…-TEST-REPORT.md`
- `docs/requirements/ROADMAP.md`（二期收口 + 三期候选，未立项）
- `docs/design/ARCHITECTURE.md`（验收矩阵、遗留与风险）
- `docs/design/API-DOCUMENT.md`（v3.35，quant 对接口）
- `docs/design/phase2/PHASE2-19-QUANT-DECISION-REVIEW-DESIGN.md` / detailed / test（decision+review）
- `docs/design/phase2/PHASE2-18-QUANT-RESEARCH-DOMAIN-DESIGN.md` / detailed / test（quant domain）

## 11. 变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-25 | 首版：二期验收后交接，三期 A/B 建议与 A1–A5 工作包、坑位、命令 |
