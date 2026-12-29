# FE-7 研究与实验工作台 — 指标、规则与行业只读切片测试报告

> **文档 ID：** DOC-FE-7-RESEARCH-EXPERIMENT-WORKBENCH-TEST-REPORT
> **版本：** v1.0 · 2026-12-29
> **状态：** 活跃
> **维护人：** Kimi
> **阶段：** FE-7 · 研究与实验工作台
> **阶段状态：** 🚧 进行中（本报告只覆盖指标、规则与行业只读切片，不代表完整 FE-7 验收）
> **关联：** [总体设计](../design/FE-7-RESEARCH-EXPERIMENT-WORKBENCH-DESIGN.md) · [详细设计](../detailed-design/FE-7-RESEARCH-EXPERIMENT-WORKBENCH-DETAILED-DESIGN.md) · [FE-5 测试报告](FE-5-QUANT-EXECUTION-LOOP-TEST-REPORT.md)

---

## 一、验收范围与结论

本次交付的是可打开、可操作的正式前端页面，不是 HTML 样张或 Mock 数据。所有业务请求统一经过 `src/api/http.ts` 访问 `http://localhost:9000`，E2E 在 Docker Nginx 的 `http://localhost:5173` 上运行。

| 页面 | 路由 | 已验收能力 |
|---|---|---|
| 标的与行业 | `/quant/research/catalog` | 多根递归行业树、未归属节点、真实成员、单股当日指标值、缺失与错误状态 |
| 指标库 | `/quant/research/metrics` | 指标定义/公式/窗口/版本、单日值、真实时间序列、可选累计和、SCORE 横截面证据、实际计算时间与质量缺口 |
| 规则库 | `/quant/research/rules` | SCORE/TRIGGER/EXIT 分类、定义/动作/版本、真实 run 历史与逐项命中证据；维护入口折叠保留 |
| 运行结果 | `/quant/research/runs` | 真实运行汇总、限量历史、排名、命中过滤与逐项指标明细 |

不覆盖完整数据快照管理、因子有效性验证、回测、实验预登记、评估报告和研究写任务。FE-7 仍为进行中。

## 二、真实接口与证据口径

- `GET /quant/industries`、`GET /quant/industry/members`：行业树和成员；现有 7 节点/79 成员仅作为本次真实响应基线，测试按接口动态断言。
- `GET /quant/metrics`、`GET /quant/metrics/values`：9 个指标定义和单股单日值；空值不转 0。
- `GET /quant/metrics/series`：实测 `ROC20 + 000423` 返回真实 `tradeDate/value/computedAt`；`cumulative=true` 返回逐点 `cumulativeValue`。
- `GET /quant/rules`、`GET /quant/rules/{ruleId}/runs`、`GET /quant/runs/{runId}`：规则版本、运行历史、结果、value/percentile/direction/weight 与命中明细。
- 累计值是区间原值的**算术累计和**，不是复合累计收益；区间只含实际入库的交易日。
- 横截面表展示 SCORE 综合评分排名和指标百分位，不能解释为单指标独立排名，也不能用规则运行状态代替指标批次质量。

指标序列实现已在真实环境可用，但本次核对时 API-DOCUMENT 尚未检索到该端点，已通过 `KIMI-20261228-003` 请求后端补齐权威契约/OpenAPI；未手改生成类型。

## 三、Decision 360 边界

FE-5 的 `QD-20261228230511446896` 已验证真实 RULE 快照：`snapshot.rule/factorTrace/candidates/calculation/constraints`、precheck、missing、provenance、unknowns、sourceRefs 和 reviewAudits。DRAFT、NOT_CONFIRMED、无委托、BACKFILL 与正式样本分开；评分贡献不冒充盈亏贡献，零计划数量保留真实原因和计算依据。详见 FE-5 测试报告。

## 四、自动化结果

- `npm run typecheck`：通过。
- `npm run test:unit`：21 个文件，**69/69 通过**；覆盖多根/多层/未归属树、指标序列参数与 0 值、规则类型、EXIT 空态和快照计算。
- `npm run build`：通过，2399 个模块；仅有主包和 BaseChart 分包体积提示。
- `docker compose up -d --build --no-deps frontend`：构建及部署成功，E2E 使用更新后的生产页面。
- `npm run test:e2e`：**15/15 通过**，含独立指标库/规则库、行业与运行结果、Decision 360、B0 和原有全部业务回归。
- 真实 E2E 不使用 Mock；业务写请求、下游端口直连、console/page error 均为 0。
- `python3 scripts/docker-healthcheck.py`：**未通过**。09:26 仍为 Nacos 9848 旧日志与 quant ClientAbort；09:31 这些旧异常已滚出窗口，但剩余 `flink_taskmanager=5`：B2 `CanonicalEventWriter.write` 使用失效 MySQL 连接，触发 `wait_timeout`，导致 Kafka 记录反序列化失败。网关登录、量化接口及三个 Flink LIVE job 探针正常，但全栈健康门禁未通过，已交后端处理。
- 健康检查另有非官方行业种子、研究快照日期差距及 A3 待人工确认等 warning，仍归对应后端阶段复核；本轮不修改业务数据。

截图：

- `frontend/test-results/quant-metrics.png`
- `frontend/test-results/quant-rules.png`
- `frontend/test-results/quant-research.png`

## 五、后端契约缺口与后续边界

1. 指标定义缺少 frequency、定义 as-of、来源与不可变历史定义版本验证；页面显示未提供，不拿单日 tradeDate 冒充定义 as-of。
2. 单指标独立排名需要 `rankNo/rankTotal/percentile/rankDirection/rankedAt/universeId/universeSize`；现有 SCORE 排名只按原含义展示。
3. 批次需要 `batchId/metricCode/version/tradeDate/universeSize/valueCount/status/startedAt/finishedAt/heartbeatAt/inputChecksum`；质量需要覆盖率、缺失、异常、状态、检查时间和来源新鲜度。
4. 当前累计接口只提供算术累计和；若需要复合累计收益，后端需另给方法、窗口、起止日、基准和批次，前端不自行发明。
5. 当前没有独立 EXIT 规则实体，分类显示真实空态。若后续支持，需明确条件、动作、退出策略与版本契约，不能复用 SCORE 表单伪装。
6. 行业接口未提供快照 as-of/历史成分版本；当前只称研究样本树，不宣称时点成分或实时成分。

完整 FE-7 还需按对应后端契约实现研究快照、因子验证、回测、实验与报告，不以本切片替代。

## 六、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-29 | 标的与行业、独立指标库、规则库只读切片；69 单测、15 E2E 通过；B2 Flink JDBC 健康门禁待后端恢复 |
