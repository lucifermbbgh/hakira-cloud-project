# PHASE2-18 量化研究域（行业分类、指标字典、规则配置） — 设计文档

> **版本：** v1.0 · 2026-12-23
> **阶段：** PHASE2-18（独立领域：量化研究域 quant）
> **状态：** ✅ 开发/测试完成（待验收）
> **模块：** `hakira-ledger-quant`（端口 9045，网关 `/quant/**`）、`file/phase35_quant_research.sql`、`file/phase36_quant_rbac.sql`

---

## 一、为什么单独成一个领域

量化研究域（quant）是**第三个领域**，既不塞进交易域也不塞进审计域：

- **交易域**：订单、成交、持仓、T+1、费用、账簿凭证；
- **审计域**：审计规则 → finding → 处置，强调独立性与留痕；
- **量化研究域**：行业/股票池、指标、规则（触发/评分）、运行结果、评分排序、后续的决策与复盘。

数据流：行情 → quant 指标/规则 → 研究结论（可关联交易意图）→ trade 执行 → trade 结果 + quant 复盘；审计域只读连接，不混用 `audit_finding`。

## 二、行业分类（申万 2021）

本次先聚焦医药生物，节点：
- L1 `SW21-MED` 医药生物（79 只种子成员）
- L2：`SW21-MED-CHEM` 化学制药(15)、`SW21-MED-TCM` 中药(13)、`SW21-MED-BIO` 生物制品(14)、`SW21-MED-DEVICE` 医疗器械(12)、`SW21-MED-SERVICE` 医疗服务(13)、`SW21-MED-COMMERCE` 医药商业(12)。

表：`quant_industry_standard` / `quant_industry_node` / `quant_industry_member`。成员有 `as_of_date`、`source`，查询取最新快照；节点 code 为本地 canonical code（对齐申万 2021 名称，不冒充官方数字码）。**79 只是人工种子，不是官方全量**；全量要数据源导入。

## 三、指标（quant_metric，9 个 v0.1）

`TREND_STRENGTH`（close/MA60−1，HIGHER）、`ROC20`（20日动量，HIGHER）、`VOL20`（20日年化波动，LOWER）、`AMT20`（20日均成交额，HIGHER）、`RSI14`（14日 RSI，NEUTRAL：评分时 1−|RSI−50|/50）、`MA20`、`MA60`、`CLOSE_MA20_DIST`、`MA20_SLOPE`。

每日计算 `quant_metric_value(trade_date, code, metric_code, value)` 快照；计算区间截至 tradeDate，用前 250 个自然日日线（≥60 交易日）。

## 四、规则（两种）

- **TRIGGER 触发式**：若干条件用 AND/OR 组合（> >= < <= BETWEEN）；对股票池逐只给「命中/未命中 + 逐项指标值/pass」明细。
- **SCORE 评分式**：每个指标在当日股票池内算横截面百分位（HIGHER 直接、LOWER 取 1−rank、NEUTRAL 按 1−|RSI−50|/50），再按权重加权到 0–100；输出逐项 weight/value/percentile 明细、排名，TopN 的 `triggered=1`。

预置 2 条规则：
- `QR-MED-TRIGGER-V1`：RSI14<70 且 TREND_STRENGTH>0 且 VOL20<0.60 且 AMT20≥5000 万；
- `QR-MED-SCORE-V1`：趋势强度 30 + 20日动量 25 + 低波动 20 + 流动性 15 + RSI 健康 10，TopN=10。

`quant_rule`（规则元数据/version/status/logic/topN）+ `quant_rule_item`（指标项）；更新时 version+1、替换 items，旧 run 保留其 rule_version。

## 五、API 与权限（API-DOCUMENT v3.34）

`GET /quant/industries`、`GET /quant/industry/members`、`GET /quant/metrics`、`POST /quant/metrics/compute`、`GET /quant/metrics/values`、`GET /quant/rules`、`GET /quant/rules/{id}`、`POST /quant/rules`、`PUT /quant/rules/{id}`、`POST /quant/rules/{id}/run`、`GET /quant/rules/{id}/runs`、`GET /quant/runs/{runId}`。

网关新增 `/quant/**`（`HAKIRA_GATEWAY_URI_QUANT=http://quant:9045`）；写接口（compute/rule create/update/run）要求 `X-User-Roles` 含 `QUANT_MANAGE`（ADMIN 已授 QUANT_VIEW、QUANT_MANAGE）；读接口 JWT 即可。

## 六、部署与运行

- 新增 `hakira-ledger-quant` 模块（端口 9045）；compose 的 `quant` 服务；项目容器 13→**14**（8 应用 + collector + 5 基础设施）；
- healthcheck 的 APP 列表加 quant，并新增 `GET /quant/industries` 检查；
- `file/phase35_quant_research.sql` 已入 db-init 与目录约定（dev/uat 已执行）；`phase36_quant_rbac.sql` 手工应用于共享 hakira_auth。

## 七、与开源、Flink/Spark 的关系

参考 Microsoft Qlib（Alpha158 指标思路、横截面 rank/IC 评估）与 vn.py（订单/合约模型思路）的**概念**，没有 vendor 代码（若复制需保留 MIT 版权声明）。当前仓库的 `hakira-ledger-flink`/`hakira-ledger-spark` 仍是空壳、未部署；本期用 Java + MySQL 计算，不依赖集群。以后大规模全市场/流式，可把同一套 metric_code/rule_id 交 Spark 批或 Flink 流执行。

## 八、本期不做

不出具 decision_record/decision_review（下一步）；不自动下单；不接实时行情；不做做空；不跑 Flink/Spark；不做历史序列批量回测（仅按单日 run）。

## 九、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-23 | 首版：量化研究域、申万2021医药二级种子、9指标、TRIGGER/SCORE规则、quant API |