# FE-7 研究与实验工作台 — 指标、规则与行业只读切片测试报告

> **文档 ID：** DOC-FE-7-RESEARCH-EXPERIMENT-WORKBENCH-TEST-REPORT
> **版本：** v1.5 · 2026-12-30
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
| 指标库 | `/quant/research/metrics` | 指标定义/公式/窗口/版本、可编辑参数草稿、实际观测区间、单日值、真实序列/累计和、横截面证据及点击弹窗 |
| 规则库 | `/quant/research/rules` | 中文搜索、行业/类型 facet、定义/条件/动作/退出/版本；指标、权重与阈值均可点击复核 |
| 规则命中审查 | `/quant/research/hits` | 多规则/行业/日期/命中/条件判定筛选、逐条 value/operator/threshold/pass 证据、数据日期与最近运行分离 |
| 运行结果 | `/quant/research/runs` | 手工任务/批次/状态/输出摘要与耗时、失败、质量缺口；不重复命中清单 |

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
- `npm run test:unit`：33 个文件，**98/98 通过**；新增参数草稿、指标阈值弹窗、多条规则评价、预算否决、买卖分页、现金/实现盈亏、正持仓、运行创建、复盘前置与反馈因子验证证据测试。
- `npm run build`：通过，2464 个模块；仅有主包和 BaseChart 分包体积提示。
- `docker compose up -d --build --no-deps frontend`：构建及部署成功，E2E 使用更新后的生产页面。
- `npm run test:e2e`：**21/21 通过**，含 PHASE3-12 反馈评价、独立命中审查、参数与弹窗、买卖真实分页、中文退出模板、NOT_CLOSED 禁用、现金/实现盈亏、正持仓 asOf、NEXT_OPEN、Decision 360、动态饼图、B0 和原有全部业务回归。
- 真实 E2E 不使用 Mock；业务写请求、下游端口直连、console/page error 均为 0。
- `python3 scripts/docker-healthcheck.py`：**全部通过**。`GET /chain/verify` 为 valid=true（34 区块、1061 记录、776 匹配凭证）；近 10 分钟错误日志为 0，B0/B1/B2 LIVE 均 RUNNING，checkpoint=391。网关登录、量化接口和 20/20 前端 E2E 均正常。
- 健康检查另有非官方行业种子、研究快照日期差距及 A3 待人工确认等 warning，仍归对应后端阶段复核；本轮不修改业务数据。

截图：

- `frontend/test-results/quant-metric-parameters.png`（可编辑参数与观测区间）
- `frontend/test-results/quant-rules.png`（规则定义、搜索与条件链接）
- `frontend/test-results/quant-rule-hits.png`（独立命中审查）
- `frontend/test-results/quant-metric-evidence-dialog.png`（实际值与阈值判定）
- `frontend/test-results/quant-run-tasks.png`（手工任务/批次与质量缺口）

## 五、后端契约缺口与后续边界

1. 指标定义缺少 frequency、定义 as-of、来源与不可变历史定义版本验证；页面显示未提供，不拿单日 tradeDate 冒充定义 as-of。
2. 单指标独立排名需要 `rankNo/rankTotal/percentile/rankDirection/rankedAt/universeId/universeSize`；现有 SCORE 排名只按原含义展示。
3. 批次需要 `batchId/metricCode/version/tradeDate/universeSize/valueCount/status/startedAt/finishedAt/heartbeatAt/inputChecksum`；质量需要覆盖率、缺失、异常、状态、检查时间和来源新鲜度。
4. 当前累计接口只提供算术累计和；若需要复合累计收益，后端需另给方法、窗口、起止日、基准和批次，前端不自行发明。
5. 当前没有独立 EXIT 规则实体，分类显示真实空态。若后续支持，需明确条件、动作、退出策略与版本契约，不能复用 SCORE 表单伪装。
6. 行业接口未提供快照 as-of/历史成分版本；当前只称研究样本树，不宣称时点成分或实时成分。

完整 FE-7 还需按对应后端契约实现研究快照、因子验证、回测、实验与报告，不以本切片替代。

## 六、交互重构验收与待补契约

### 6.1 已验证的交互边界

- 指标参数草稿可编辑 windowDays、输入字段、方向、归一化、频率和版本；保存/复用实例按钮禁用，不写浏览器伪实例。观测区间单独改变真实 series 的 from/to，表单默认提交已阻止，查询后参数不重置。
- 指标名、实际值、权重和阈值均可打开中文证据弹窗，展示公式、当前观测和 pass/fail 依据；SCORE 非布尔评分不与 TRIGGER 阈值通过混淆。
- 规则库只展示定义/条件/动作/退出/版本；命中审查独立筛选，运行看板只展示任务与质量。`QR-MED-TRIGGER-V1` 实测只有 2026-12-22 一条手工 run，页面不宣称每日自动运行。
- `detail.passed` 已正确适配，逐项 value/operator/threshold/pass 可复核；无运行记录与无命中分别提示。
- 候选评价当前仅由真实 SCORE 规则与预算约束组成，惠泰医疗直接展示“一手 100 股金额 29,131.00 元 > 目标金额 9,500.00 元，预算不足，不可下单”。多规则综合数据未提供时不伪造共识。

### 6.2 指标定义与实例

`GET /quant/metrics` 建议补充可空字段：`inputFields: string[] | null`、`normalization: string | null`、`frequency: string | null`、`definitionAsOf: string | null`、`source: string | null`、`definitionHash: string | null`。

| 接口 | 请求 / 响应契约 |
|---|---|
| `POST /quant/metric-instances` | body：`baseMetricCode: string`、`instanceName: string`、`windowDays: number`、`inputFields: string[]`、`direction: HIGHER/LOWER/NEUTRAL`、`normalization: string?`、`frequency: string?`、`version: string` |
| 实例响应 | `instanceId: string`、上述参数、`definitionHash: string`、`status: string`、`createdBy: string`、`createdAt: string`、`updatedAt: string` |
| `GET /quant/metric-instances?metricCode=&status=&limit=&offset=` | `{items: 实例数组, total: number, limit: number, offset: number}`，真实分页 |
| `POST /quant/metric-instances/{instanceId}/versions` | 与创建参数一致，返回新 `instanceId/version/definitionHash`；不可变版本，不覆盖历史 |

保存与重算必须分开。重算沿用研究批次契约并关联 `instanceId/definitionHash/inputChecksum`，需 QUANT_MANAGE 和单独授权，编辑草稿不得在浏览器自动触发写任务。

### 6.3 命中审查与任务查询

`GET /quant/rule-hits?ruleIds=&industryCodes=&from=&to=&triggered=&evaluation=&code=&keyword=&limit=&offset=`：

- `ruleIds/industryCodes`：逗号分隔字符串数组；`from/to`：YYYY-MM-DD；`triggered`：boolean；`evaluation`：`PASS | FAIL | UNKNOWN`；`code/keyword`：string。
- 返回 `{items, total, limit, offset}`；每项包含 `runId/ruleId/ruleName/ruleVersion/tradeDate/createdAt/industryCode/code/name/score/triggered/passed/detail`。
- `passed: boolean | null`，`null` 表示 SCORE 非布尔或信息不足；不能用 triggered 替代 passed。`detail.items[]` 保留 `metricCode/metricName/value/percentile/direction/weight/operator/threshold1/threshold2/pass`。

`GET /quant/rule-runs?ruleIds=&from=&to=&status=&limit=&offset=` 除现有 run 字段外需要：

```text
startedAt: string | null
finishedAt: string | null
durationMs: number | null
errorCode: string | null
errorMessage: string | null
qualityStatus: string | null
coverageRatio: number | null
missingCount: number | null
datasetVersionId: string | null
inputChecksum: string | null
runMode: MANUAL | SCHEDULE | STREAM
```

### 6.4 多规则评价读取契约

在现有 `GET /quant/decisions/{id}/360` 根节点新增可选 `ruleEvaluations` 数组，前端已兼容该结构；当前真实响应未提供时不显示伪造数据。

```text
evaluationId: string
candidateCode: string
evaluationType: RULE | CONSTRAINT | DATA_QUALITY
ruleId: string | null
ruleName: string | null
ruleVersion: number | null
ruleType: string | null
outcome: PASS | VETO | INSUFFICIENT
reasonCode: string | null
reason: string | null
evidenceRef: string | null
sourceRunId: string | null
evaluatedAt: string | null
metrics[]: {
  metricCode: string
  metricName: string | null
  value: number | null
  operator: string | null
  threshold1: number | null
  threshold2: number | null
  pass: boolean | null
  percentile: number | null
  weight: number | null
  contributionPoints: number | null
  message: string | null
}
```

每条候选可有多条评价，预算、可下单性和数据质量约束使用 `evaluationType` 区分，不强塞进单个 ruleId。后端负责提供中文原因和原始证据；前端只格式化，不自行生成多规则共识。

### 6.5 目录与独立详情的信息架构

- 指标主页 `/quant/research/metrics` 只保留组合筛选与全宽目录，点击 `/quant/research/metrics/{metricCode}` 后展示定义、参数、观测、序列和质量，支持返回目录。
- 规则主页 `/quant/research/rules` 只保留组合筛选与全宽目录，点击 `/quant/research/rules/{ruleId}` 后展示定义、条件、动作、退出和版本，再按上下文跳转命中审查或运行任务。
- 命中审查提供明确“查看判定”按钮，逐项展开实际值、阈值、权重和通过结果；运行看板不再重复股票命中清单。
- 跨页指标小弹窗保留快速核对，并提供“打开完整指标页”；决策候选使用大抽屉展示多规则/约束评价，保留决策报告上下文。
- 截图新增 `quant-metric-catalog.png`、`quant-metric-detail.png`、`quant-rule-catalog.png`、`quant-rule-detail.png`，均由真实网关和生产页面生成。

## 七、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-29 | 标的与行业、独立指标库、规则库只读切片；69 单测、15 E2E 通过；B2 Flink JDBC 健康门禁待后端恢复 |
| v1.1 | 2026-12-29 | 参数草稿、指标证据弹窗、独立命中审查、运行任务与多规则评价读取层；73 单测、16 E2E 通过；补实例/命中/任务/多评价契约 |
| v1.2 | 2026-12-29 | 目录与独立指标/规则详情分离，跨页小弹窗与候选大抽屉按场景区分；真实往返和截图验收通过 |
| v1.3 | 2026-12-29 | 候选默认全部入选 TopN，补一手/目标/预估金额与可下单性语义；78 单测、17/18 E2E，链上校验待后端 |
| v1.4 | 2026-12-29 | 回归更新为 83 单测、18/19 E2E；近期错误日志恢复为 0，链上与三个 LIVE 健康门禁待后端 |
| v1.5 | 2026-12-30 | 回归更新为 33 文件 98 单测、21/21 E2E；链上 valid=true、三个 LIVE RUNNING，健康检查全部通过 |
