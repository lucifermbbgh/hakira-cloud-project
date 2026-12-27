# PHASE3-11 三期总验收 — 详细设计

> **文档 ID：** DOC-PHASE3-11-DETAILED
> **版本：** v1.0 · 2026-12-27
> **阶段：** PHASE3-11 · 三期总验收（含 4 周缓冲）
> **状态：** 🚧 进行中（预审详细设计；待用户验收，未签收）
> **维护人：** hakira
> **依据：** [PHASE3-11 总验收设计](../../design/phase3/PHASE3-11-THIRD-PHASE-ACCEPTANCE-DESIGN.md) · [阶段步骤与排期](../../design/phase3/THIRD-PHASE-STAGE-PLAN-DESIGN.md) · [总体设计五条判据](../../design/phase3/QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md)
> **关联：** [PHASE3-11 预审报告](../../test/phase3/PHASE3-11-THIRD-PHASE-ACCEPTANCE-TEST-REPORT.md) · [INDEX](../../INDEX.md) · [ROADMAP](../../requirements/ROADMAP.md) · [ARCHITECTURE](../../design/ARCHITECTURE.md) · [API-DOCUMENT](../../design/API-DOCUMENT.md)

> **约束：** 本阶段只新增三份验收文档，不新增功能、不改既有代码/设计/索引/数据、不 commit。所有命令只读；失败的检查照实记录，不得改数为通过。

---

## 一、定位与使用方式

本详细设计是 [总验收设计](../../design/phase3/PHASE3-11-THIRD-PHASE-ACCEPTANCE-DESIGN.md) 的执行手册：规定采集步骤（S1–S10）、命令、通过判据和验收检查清单（AC-01～AC-24）。结果写入 [预审报告](../../test/phase3/PHASE3-11-THIRD-PHASE-ACCEPTANCE-TEST-REPORT.md)；预审报告只代表某次快照，**不代替用户验收结论**。

采集顺序：先固定基线 → 文档/链接 → 本地 CI → 容器/健康 → 链 → Flink → DB → 只读 API → 五判据对账 → 收口。遇到失败先记录，不修改代码，不跳过失败继续声称通过。

## 二、固定基线、变量与纪律

- 工作目录：仓库根 `/Users/hakira/app/hakira-cloud-project`；分支 `release-202612-quantTrading`；时区 Asia/Shanghai。
- 2026-12-27 预审基线：HEAD `8b8e036762e7ca0be48a83473c34c3e5a7852339`。每次采集先执行 `git rev-parse HEAD`；HEAD 变化时重新记录，不沿用旧结论。
- 验收开始前 `git status --short` 仅见宿主维护的 `.agents/leader-leases.json`、`.agents/projects.json`；本轮结束时应仅多出三份 PHASE3-11 文档。不得把 `.agents` 文件算作交付。
- 不执行：`git commit/push`、`docker compose down/up`（除非用户授权）、任何业务写 API、`ci-local.sh --with-write`、事件注入、重锚链、重跑 daily-close/dataset-build、改告警/决策/订单/凭证/快照。
- 只读 SQL 使用 dev 库，`docker exec -i hakira_ledger_mysql mysql -uroot -proot -N -B hakira_ledger_dev -e "..."`（仅本地 dev；不要把口令带出）。
- `bash scripts/ci-local.sh` 会 `mvn clean package` 并重跑单测和只读冒烟，耗时约 3 分钟；它不写业务数据（写链路冒烟默认跳过）。
- 时间、数量、runId、checkpoint 都是时点值；复跑会变化。预审报告记录采集时间；不得把旧快照值冒充当前。

## 三、证据采集步骤（S1–S10）

### S1 固定基线与改动边界

```bash
date '+%Y-%m-%d %H:%M:%S %Z'
git rev-parse HEAD
git branch --show-current
git status --short
docker compose ls
docker compose ps --format '{{.Name}}\t{{.Service}}\t{{.State}}\t{{.Status}}'
```

- 通过：`docker compose ls` 为 `hakira-cloud-project running(17)`（可另有无关 `mba-kb`）；`docker compose ps` 17 个服务 running；未改动代码/既有设计。
- 记录：HEAD、分支、`git status` 的每个文件、时间。若 HEAD 与上表不一致，在报告中说明。

### S2 文档、三件套与独立 review 结论

```bash
bash scripts/doc-lint.sh; echo EXIT:$?
for n in 01 02 03 04 05 06 07 08 09 10; do
  ls docs/design/phase3/PHASE3-$n-*.md \
     docs/detailed-design/phase3/PHASE3-$n-*.md \
     docs/test/phase3/PHASE3-$n-*.md
done
```

- 通过：每个阶段都有设计/详设/测试报告三份（各阶段编号共 3 份）；`doc-lint` 0 error；相对链接全部可解析；warning 逐条记录并归属。
- 预审基线：`doc-lint` 0 error / 2 warning（FE-5、FE-7 文档数量 2，期望 3）。加入本套三份文档后，在 Lead 登记 INDEX 前会多 3 条「文档未在 INDEX 登记」warning；Lead 登记后应回到 0 error。
- 记录各阶段测试报告头部的「独立实现 review APPROVE」字样（或 review 记录），作为审核证据；不代替 review。用 `grep -n 'review' docs/test/phase3/PHASE3-*.md` 提取并人工核对。
- 对照 [INDEX](../../INDEX.md)、[ROADMAP](../../requirements/ROADMAP.md)、[ARCHITECTURE](../../design/ARCHITECTURE.md) 的登记与状态；发现旧状态/缺行列入「文档收口项」，不在此轮改。
- 检查 [API-DOCUMENT](../../design/API-DOCUMENT.md) 是否覆盖最新阶段：

```bash
grep -n '/quant/research/evaluations' docs/design/API-DOCUMENT.md; echo rc:$?
grep -n '/quant/automation' docs/design/API-DOCUMENT.md; echo rc:$?
```

  预审基线（2026-12-27 23:36）：Lead 已把 API-DOCUMENT 从 v3.39 更新到 **v3.40**，收录 3-09（5 端点）与 3-10（17 端点）。若复验时缺失则记为文档 SSOT 阻断；OpenAPI/typegen 未更新归前端暂缓边界。

### S3 本地 CI 与测试数

```bash
bash scripts/ci-local.sh; echo CI_EXIT:$?
```

- 通过：退出码 0；输出包含 `BUILD/TEST OK`、`doc-lint: 0 error(s)`、`SMOKE PASSED`、`CI LOCAL PASSED`；写链路冒烟显示 `SKIP`（未获授权）。
- 记录 25 项只读冒烟为 `SMOKE PASSED`；collector 单测输出 `Ran 147 tests ... OK`；quant/spark/flink/trade 的测试数从本轮 Surefire XML 汇总：

```bash
python3 - <<'PY'
import glob, xml.etree.ElementTree as ET, datetime, os
for m in ['hakira-ledger-quant','hakira-ledger-spark','hakira-ledger-flink','hakira-ledger-trade']:
    t=f=e=s=0; latest=0
    for p in glob.glob(m+'/target/surefire-reports/TEST-*.xml'):
        r=ET.parse(p).getroot()
        t+=int(r.attrib.get('tests',0)); f+=int(r.attrib.get('failures',0))
        e+=int(r.attrib.get('errors',0)); s+=int(r.attrib.get('skipped',0))
        latest=max(latest, os.path.getmtime(p))
    print(m, 'tests=',t,'failures=',f,'errors=',e,'skipped=',s,
          'at', datetime.datetime.fromtimestamp(latest).strftime('%Y-%m-%d %H:%M:%S'))
PY
```

- 预审基线（2026-12-27 23:35 后 Surefire）：quant **311**（68 类；0 fail/0 err/4 skipped，4 个 env-gated 真 MySQL 集成默认跳过）、spark **182**（41 类；0/0/0）、flink **206**（35 类；0/0/0）、trade **36**（5 类；0/0/0）；collector 147。
- 任何 failure/error 都不得写通过；测试数不一致须解释（例如当前 HEAD 比报告晚）。

### S4 容器、部署健康与 WARN

```bash
python3 scripts/docker-healthcheck.py; echo HEALTHCHECK_EXIT:$?
```

- 通过：exit 0；`应用+采集容器 9/9 running`；`基础设施容器 5/5 running`；近 10 分钟 ERROR/Exception=0；gateway `/login` 成功；`GET /trade/orders`、`/quant/industries`、`/chain/verify` 成功；行情最新交易日与日历一致；B0/B1/B2 LIVE RUNNING；三个 checkpoint age ≤300s。
- 记录全部 WARN；预审基线 WARN：B2 来源新鲜度未强制（NON_TRADING_DAY）、PHASE3-07 行业快照非官方/人工种子、PHASE3-10 A3 2026-12-25 尚无 NORMAL daily_run（BACKFILL 已 SUCCESS，不 FAIL）。WARN 不是 OK，也不是 FAIL，需按 §七分类归属。
- `healthcheck` 会打印 `GET /chain/verify → valid=true, blocks=28, records=434, matchedVouchers=200`；详细字段以 S5 为准。

### S5 链校验

用 gateway 管理员登录后只读调用 `/chain/verify`（不调用 anchor/reconcile 等写接口）：

```bash
python3 - <<'PY'
import json, urllib.request, urllib.parse
BASE='http://localhost:9000'
data=urllib.parse.urlencode({'username':'admin','password':'admin123'}).encode()
j=json.loads(urllib.request.urlopen(urllib.request.Request(BASE+'/login', data=data, method='POST')).read())
tok=(j.get('data') or {}).get('token')
req=urllib.request.Request(BASE+'/chain/verify'); req.add_header('Authorization','Bearer '+tok)
d=json.loads(urllib.request.urlopen(req).read()).get('data') or {}
for k in ['valid','chainValid','blockCount','recordCount','voucherRecords','matchedVouchers',
          'mismatchedVouchers','auditRecords','matchedAudit','mismatchedAudit','periodRecords',
          'matchedPeriods','mismatchedPeriods','unanchoredVouchers','unanchoredAuditEvents','issues','checkedAt']:
    print(k, '=', d.get(k))
PY
```

- 通过：`valid=true`、`chainValid=true`、`mismatchedVouchers=0`、`mismatchedAudit=0`、`mismatchedPeriods=0`、`unanchoredVouchers=0`、`issues=null`。
- `unanchoredAuditEvents` 是「尚未锚定的审计事件数」，是信息项，不等于 mismatch；`valid=true` 不受影响。预审时该值为 39，应照实记录。

### S6 Flink 三 LIVE 作业与 checkpoint

```bash
docker exec -i hakira_ledger_mysql mysql -uroot -proot -N -B hakira_ledger_dev -e \
"SELECT job_code, run_id, attempt, status, flink_job_id, checkpoint_no, checkpoint_at, heartbeat_at, error_code FROM stream_job_run WHERE run_mode='LIVE' AND status='RUNNING' ORDER BY job_code;"
```

- 通过：三行 RUNNING：`STREAM_INGEST_NORMALIZE`（B0）、`STREAM_RISK_REVIEW`（B1）、`STREAM_MARKET_REVIEW`（B2）；`checkpoint_at` 与 `heartbeat_at` 新鲜（checkpoint age ≤300s）；无 error_code。
- 可辅以 `GET /quant/bigdata/stream/runs?jobCode=<JOB>&status=RUNNING` 与 healthcheck 输出。记录 runId/attempt/checkpoint 号（时点值）。

### S7 DB 基线、迁移与阶段状态

只读查询（不写数据）：

```bash
docker exec -i hakira_ledger_mysql mysql -uroot -proot -N -B hakira_ledger_dev -e "
SELECT 'quant_industry_node',COUNT(*) FROM quant_industry_node
UNION ALL SELECT 'quant_industry_member',COUNT(*) FROM quant_industry_member
UNION ALL SELECT 'quant_rule',COUNT(*) FROM quant_rule
UNION ALL SELECT 'quant_metric',COUNT(*) FROM quant_metric
UNION ALL SELECT 'quant_metric_value',COUNT(*) FROM quant_metric_value
UNION ALL SELECT 'quant_decision',COUNT(*) FROM quant_decision
UNION ALL SELECT 'quant_decision_review',COUNT(*) FROM quant_decision_review;"
```

- 通过：`quant_industry_node/member/rule/metric` 7/79/3/9 与历史 `quant_metric_value` 1422（12-18、12-22 各 711）未变；A3 BACKFILL 于 12-25 新增合法 711 个指标值 → 总 **2133**（`quant_decision` 3、`quant_rule_run` 5、`quant_rule_result` 395、`quant_pipeline_run` 18 / attempt 24）；旧数据不回填；新表存在（phase39～47）且迁移重复执行幂等记录可查。
- 附加只读快照（记录到报告）：
  - `stream_event_record` / `stream_dlq_event` / `stream_job_run` / `data_snapshot` / `data_quality_result` / `data_lineage` / `quant_pipeline_run(_attempt)`；
  - `alert_rule`（18）、`realtime_alert`、`alert_occurrence`、`alert_disposition`、`alert_suppression`、`alert_event_outbox`（状态分布）；
  - `market_watch_item`、`market_quote_snapshot`、`announcement_event`；
  - `quant_dataset_version`、`quant_factor_panel`、`quant_factor_validation`（`sample_status`）、`quant_factor_correlation`、`quant_strategy_version`、`quant_backtest_run`、`quant_experiment`、`quant_research_report`；
  - `quant_evaluation_report`、`quant_evaluation_sample`（预审 0/0）、`quant_daily_experiment_stop`（0）为未验证据；`quant_daily_pipeline_def 1 / quant_daily_run 1 / quant_daily_action 2 / quant_chain_replay 1` 是 Lead 23:39 BACKFILL 实测（`P3_A3_ACCEPT_R16` → `QDR-20261225-72c2b223` SUCCESS）；`quant_daily_run` 目前仅 1 条 BACKFILL，无 NORMAL；
  - `stream_batch_reconcile_summary` / `_diff`（未解释差异必须为 0）；`chain_block` / `chain_record` / `chain_reconcile`（最近 PASS 记录、时点）。
- SQL 列名以 `SHOW COLUMNS FROM <table>` 实际结果为准；遇到列名不符先查 schema，不猜测、不写错数据。

### S8 只读 API 核对

同一 gateway token（只读 GET，禁止 POST/PUT/DELETE）：

| 路径 | 用途 | 预审期望/事实 |
|---|---|---|
| `/quant/research/overview` | 研究底座/R2 状态 | resultCode=0；counts 中 datasetVersions=1、industrySnapshots=2（均 isOfficial=false） |
| `/quant/bigdata/b3/overview?tradeDate=2026-12-25` | B3 三阶段 | resultCode=0；AUDIT_FULL / MARKET_QUALITY / RECONCILE 有终态 SUCCESS；无未解释差异 |
| `/quant/realtime/alerts/summary` | B1 告警摘要 | resultCode=0 |
| `/quant/market/summary` | B2 行情/公告摘要 | resultCode=0；来源/POC/stale 等字段可读 |
| `/quant/automation/overview` | A3 总览 | resultCode=0；`tradeDate=2026-12-25`；`P3_A3_ACCEPT_R16` ACTIVE v1（`latestRun=null`，overview 只取 NORMAL 日跑；当前只有 BACKFILL） |
| `/quant/automation/pipelines` | A3 定义 | total=1；`P3_A3_ACCEPT_R16` ACTIVE（Lead 23:39 创建） |
| `/quant/automation/attention` | A3 今日关注 | cards=[]（BACKFILL 不产生待确认卡） |
| `/quant/automation/daily-runs` | A3 日跑 | total=1；`QDR-20261225-72c2b223` BACKFILL SUCCESS；6 stages SUCCESS、replay valid、lineage 8/7 |

- 记录 resultCode、关键字段、时间；`resultCode=0` 但为空数组是事实，不能当作已跑通。
- 如 API 路径变化，以当前 controller 与实际响应为准，并记录差异。

### S9 五条产品终局判据对账

1. 逐条读取 [总体设计 §1.5](../../design/phase3/QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md) 判据 1～5 与设计 §五的证据要求；
2. 对每条至少引用一个 EV-ID、一个文件链接与当前运行/测试证据；无证据写 NOT VERIFIED，只有单测/文档写 PARTIAL；
3. 用 [预审报告 §五](../../test/phase3/PHASE3-11-THIRD-PHASE-ACCEPTANCE-TEST-REPORT.md) 的当前矩阵核对；发现不一致以本轮采集结果为准并注明；
4. 任何「正式结论」「验证通过」「策略有效」字样必须能追到报告、样本与门槛；否则记为表述不当/阻断。

### S10 收口确认

```bash
git status --short
bash scripts/doc-lint.sh; echo EXIT:$?
```

- 确认本轮只新增三份 PHASE3-11 文档，无业务代码改动、无 commit；
- Lead 收口项：登记三份 PHASE3-11 文档到 INDEX；修正 INDEX 中 3-07 行的「review 待审」旧写法（与 §二表/3-07 测试报告 APPROVE 不一致）；更新 ARCHITECTURE 头部（第 9 行）与 §6.2.6 的旧「设计中」文字、加入 PHASE3-11 行；ROADMAP 已含 PHASE3-11，无需改图（除非用户验收后更新状态）；
- `doc-lint` 最终应 0 error；FE-5/FE-7 两条既有 warning 与三份新文档的登记 warning 需处置/登记；
- 未获用户决定前，报告状态保持「待用户验收（未签收）」。

## 四、验收检查清单（AC-01～AC-24）

| AC | 检查项 | 方法/证据 | 通过判据 |
|---|---|---|---|
| AC-01 | 范围与不新增功能 | S1、S10；`git status` | 仅三份新文档；无代码/业务数据改动；不 commit |
| AC-02 | 三件套齐全、链接有效 | S2；doc-lint | PHASE3-01～10 每阶段 3 份；链接可打开；PHASE3-11 三份存在 |
| AC-03 | 独立实现 review 结论 | 测试报告头/§四；S2 | 10 个阶段均记为 APPROVE，blocking 已关；无未归属的旧 blocking |
| AC-04 | 本地 CI | S3；`bash scripts/ci-local.sh` | exit 0；BUILD/TEST OK；SMOKE PASSED；CI LOCAL PASSED |
| AC-05 | 测试总数与失败数 | S3 Surefire 统计 | quant 311 / spark 182 / flink 206 / trade 36 / collector 147；0 failure/error；quant 4 skipped 已说明 |
| AC-06 | 文档规范 | S2；`doc-lint` | 0 error；warning 逐条有归属；登记后无新增 warning |
| AC-07 | 容器 | S1、S4 | 17 个服务 running；compose ls 为 hakira-cloud-project running(17) |
| AC-08 | 部署健康与实时作业 | S4、S6 | healthcheck exit 0；B0/B1/B2 三个 LIVE RUNNING、checkpoint ≤300s、10m ERROR 0 |
| AC-09 | 链校验 | S5 | valid=true、chainValid=true、三类 mismatch 0、unanchoredVouchers=0 |
| AC-10 | 数据基线/迁移 | S7 | 7/79/3/9 与历史 1422 不变，A3 后 metric_value 2133（+711）；phase39～47 已用；旧数据未回填 |
| AC-11 | B0 AC 矩阵 | 3-02 报告 §七/§八；报告 §六 | 汇总与缺口一致（11 PASS / 9 PARTIAL / 1 NV）；AC-17、non-root 等未验不写通过 |
| AC-12 | B1 AC 矩阵 | 3-03 报告 §六；报告 §六 | 9 PASS / 9 PARTIAL / 4 NV；处置 E2E 与 sourceEvents 修复有据 |
| AC-13 | B2 AC 矩阵 | 3-04 报告 §七；报告 §六 | 3 PASS / 11 PARTIAL / 1 NV；无隐藏 blocking |
| AC-14 | R1/R2 真实 E2E 对象 | 报告 §三、§六；S7 | DatasetVersion / 2 panel / validation INSUFFICIENT / correlation / strategy / backtest / experiment / 2 reports 存在且状态如实 |
| AC-15 | R3 评估现状 | S7、S8；3-09 报告 | 报告 0 / sample 0 如实；负例与时间限制说明；不谎称生成评估报告 |
| AC-16 | A3 全链日跑 | S7、S8；3-10 报告 | 至少真实 pipeline + BACKFILL 6-stage + replay/lineage 跑通；NORMAL 11-stage/真实 trade-entry 未跑仍记未验/阻断，不写全链通过 |
| AC-17 | API-DOCUMENT/OpenAPI/typegen | S2；API-DOCUMENT 最后 changelog | 3-09/3-10 端点被收录；未收录即阻断（文档 SSOT） |
| AC-18 | 五条判据矩阵 | 报告 §五；S9 | 每条有证据或缺口；无无证据 PASS |
| AC-19 | 数据授权与来源 | S4、S8；S7 行业快照 | isOfficial=false / 人工种子 / POC 如实标注；不称正式实时 |
| AC-20 | 前端交付状态 | 报告 §七；[前端 README](../../frontend/README.md) | FE-5/6/7 状态如实；缺测试报告写缺口；不称前端验收完成 |
| AC-21 | INDEX/ARCH/ROADMAP 收口 | S2、S10；报告 §六 | 现状已核；Lead 收口项有清单；ROADMAP 含 3-11；未改索引的事实在报告说明 |
| AC-22 | 不替用户签收 | 文档状态、报告结论 | 不出现「验收通过/正式签收」；状态为待用户验收 |
| AC-23 | 不宣称策略有效/生产就绪 | 报告全文 | 没有收益承诺；样本不足、POC 等边界明确 |
| AC-24 | 不影响 PHASE2 | S7；git 边界 | PHASE2 数据基线未变；旧结论未被改写 |

## 五、证据记录模板

预审报告与后续复验统一使用：

```text
| 证据 ID | 检查项 | 命令/方法 | 采集时间（Asia/Shanghai） | 基线 HEAD | 结果摘要 | 结论 | 证据位置 |
```

- 结论只用 PASS / PARTIAL / NOT VERIFIED / 阻断；必须能追到命令输出或文件链接；
- 命令输出请保留关键行（不要只写「通过」）；数量、ID、hash 要写全；
- 原始 SQL 或脚本片段引用 [S3–S8](#三证据采集步骤s1s10) 的编号，不另造口径；
- 对 FAIL/WARN 写「影响 + 归属 + 下一步」，不要掩盖。

## 六、阻断发现记录模板

```text
| 编号 | 级别 | 文件:行 / 运行证据 | 说明 | 需要谁 | 关闭条件 |
```

每个新阻断必须包含 **文件:行（或 DB/API 证据与时间）+ 证据 + 需要谁来修**。预审报告 §六已按此登记：B-01（A3 已跑通 BACKFILL 6-stage/replay/lineage；仍缺 NORMAL 11-stage 与真实 trade/entry 全链，a7-architect/Lead）。原 B-02（API-DOCUMENT 缺 3-09/3-10 接口）已于 2026-12-27 23:36 由 Lead 以 v3.40 补齐，关闭；其余为收口项或待用户决定的边界，不混称阻断。

## 七、证据来源与文件清单

**本轮只新增：**

- [PHASE3-11 总验收设计](../../design/phase3/PHASE3-11-THIRD-PHASE-ACCEPTANCE-DESIGN.md)
- [PHASE3-11 详细设计](../../detailed-design/phase3/PHASE3-11-THIRD-PHASE-ACCEPTANCE-DETAILED-DESIGN.md)（本文）
- [PHASE3-11 预审报告](../../test/phase3/PHASE3-11-THIRD-PHASE-ACCEPTANCE-TEST-REPORT.md)

**只读引用的主要来源：** 各阶段测试报告（[3-01](../../test/phase3/PHASE3-01-SIM-EXECUTION-CONVENTION-TEST-REPORT.md)、[3-02](../../test/phase3/PHASE3-02-DATA-STREAM-BATCH-PLATFORM-TEST-REPORT.md)、[3-03](../../test/phase3/PHASE3-03-REALTIME-LEDGER-RISK-TRADE-REVIEW-TEST-REPORT.md)、[3-04](../../test/phase3/PHASE3-04-WATCHLIST-MARKET-ANNOUNCEMENT-TEST-REPORT.md)、[3-05](../../test/phase3/PHASE3-05-DAILY-AUDIT-QUALITY-RECONCILE-TEST-REPORT.md)、[3-06](../../test/phase3/PHASE3-06-DECISION-CLOSURE-2.0-TEST-REPORT.md)、[3-07](../../test/phase3/PHASE3-07-RESEARCH-DATA-FOUNDATION-TEST-REPORT.md)、[3-08](../../test/phase3/PHASE3-08-FACTOR-VALIDATION-BACKTEST-EXPERIMENT-TEST-REPORT.md)、[3-09](../../test/phase3/PHASE3-09-EVALUATION-STANDARD-REPORT-TEST-REPORT.md)、[3-10](../../test/phase3/PHASE3-10-AUTOMATED-DAILY-RUN-FULL-CHAIN-REPLAY-TEST-REPORT.md)）、[INDEX](../../INDEX.md)、[ROADMAP](../../requirements/ROADMAP.md)、[ARCHITECTURE](../../design/ARCHITECTURE.md)、[API-DOCUMENT](../../design/API-DOCUMENT.md)、[前端 README](../../frontend/README.md)；代码侧仅引用 `hakira-ledger-quant/.../evaluation/controller/EvaluationController.java`、`.../automation/AutomationController.java` 与 `hakira-ledger-entry/.../ChainService.java` 的路径行号，用于核对 API/链语义。

**不得修改：** 业务代码、前端、SQL、配置、既有设计/测试报告、INDEX/ARCHITECTURE/ROADMAP、`file/` 迁移、历史数据；不 commit。

## 八、复跑与差异处理

- 复跑前记下时间与 HEAD；运行中数量（event 行数、checkpoint、告警、流水、metric_value）会变，历史基线 7/79/3/9/1422 不得回改；A3 后 metric_value 2133 是合法新增（+711，2026-12-25）；
- 复跑若与报告快照不同：在报告中另起「复验快照」，记录差异原因（时间推移/作业推进），不覆盖旧记录；
- 任一硬门禁失败：先记阻断并报告，不改代码、不跳过；CI 失败时不进入后续「通过」判定；
- 新发现 blocking 时用 §六模板回填；已关闭项要写关闭证据（commit/文件/行/复跑结果）。

## 九、收口与移交（Lead）

1. 待用户验收前：保持三份文档状态为「待用户验收」；不写「通过/签收」；
2. Lead 在 INDEX 的总体设计/详细设计/测试报告三处登记 PHASE3-11 三份文档；更新阶段状态表（新增 PHASE3-11 行）；
3. 修正 INDEX 中 PHASE3-07 测试报告行的「review 待审」为已 APPROVE 的当前事实；修正 ARCHITECTURE 头部第 9 行与 §6.2.6 的旧状态并加入 PHASE3-11 行；ROADMAP 已有 PHASE3-11（无需改顺序，用户签收后再更新状态）；
4. 关闭或移交 B-01 剩余（A3 NORMAL 11-stage + 真实 trade/entry 全链；BACKFILL 6-stage 已跑通）；API-DOCUMENT v3.40 文档阻断已由 Lead 关闭，OpenAPI/typegen 的更新随前端恢复另排；
5. 用户验收决定后，由 Lead 在报告/索引中登记日期与决定，不更改历史阶段已验收结论；
6. 一切遗留（官方行业授权、样本积累、FE-5–7、B0 non-root 等）只列后续，不在本轮新增功能。

## 十、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-27 | 首版：采集步骤 S1–S10、AC-01～24、证据/阻断模板、文件清单与收口说明 |
