# PHASE2-18 量化研究域 — 详细设计

> **版本：** v1.0 · 2026-12-23
> **阶段：** PHASE2-18（独立领域：量化研究域 quant）
> **状态：** ✅ 开发/测试完成（待验收）
> **上游：** [设计文档](../../design/phase2/PHASE2-18-QUANT-RESEARCH-DOMAIN-DESIGN.md)

---

## 一、文件

| 文件 | 内容 |
|------|------|
| `hakira-ledger-quant/pom.xml` | 新 Maven 模块（common/web/mybatis/mysql/lombok/springdoc） |
| `HakiraLedgerQuantApplication.java` | Spring Boot 启动（9045） |
| `controller/QuantController.java` | `/quant/**` 12 个端点 |
| `service/QuantMetricService.java` | 行业成员、9 指标计算（MA/趋势/动量/波动/流动性/RSI） |
| `service/QuantRuleService.java` | TRIGGER/SCORE 规则校验、CRUD、run、结果 |
| `mapper/Quant{Industry,Metric,Rule}Mapper.java` | 表访问 |
| `dto/QuantRuleRequest.java`、`QuantRuleItemRequest.java` | 规则请求 |
| `security/QuantPermission.java` | `QUANT_MANAGE` 检查 |
| `config/QuantExceptionHandler.java` | BizException → resultCode 1（同 trade） |
| `file/phase35_quant_research.sql` | 9 张 quant 表 + 行业节点/成员 + 9 指标 + 2 规则 |
| `file/phase36_quant_rbac.sql` | QUANT_VIEW/MANAGE 权限及 ADMIN 映射 |
| `docker-compose.yml`、`pom.xml`、网关 `application.yml`、`scripts/docker-healthcheck.py` | 接入 14 容器、路由 `/quant/**`、APP 列表、行业检查 |
| `docs/conventions/目录约定.md`、`scripts/db-init.sh` | 登记 phase35 |

## 二、数据表（phase35）

`quant_industry_standard`（SW2021）、`quant_industry_node`（7 节点）、`quant_industry_member`（standard, code, industry_code, as_of_date, source；PK standard+as_of+code）、`quant_metric`（9）、`quant_metric_value`（trade_date, code, metric_code, value；PK 三者）、`quant_rule`（rule_id, rule_name, rule_type, logic_op, industry_code, description, version, top_n, status, created_by）、`quant_rule_item`（rule_id, seq, metric_code, operator, threshold1, threshold2, weight）、`quant_rule_run`（run_id, rule_id, rule_version, trade_date, industry_code, universe_size, hit_count, avg_score, top_n, status, created_at）、`quant_rule_result`（run_id, code, name, triggered, score, rank_no, detail_json）。

## 三、指标计算（QuantMetricService.calc）

- `MA20/MA60` = 最近 n 日 close 简单均值；
- `TREND_STRENGTH = close/MA60 − 1`；`CLOSE_MA20_DIST = close/MA20 − 1`；`MA20_SLOPE = MA20 / MA20[t−5] − 1`；
- `ROC20 = close / close[t−20] − 1`；
- `VOL20 = std(近20日收益率, 样本) × sqrt(252)`；
- `AMT20 = mean(amount,20)`；
- `RSI14 = 100 − 100/(1 + avgGain14/avgLoss14)`（14 日涨跌均值的简化 RSI；avgLoss=0→100/50）。
- 缺数据不足（<窗口）则不写该指标；`compute` 对 79 只全部有值（711 行）。

## 四、规则算法

`normalize`：ruleName 必填；ruleType TRIGGER/SCORE；logic AND/OR 默认 AND；industryCode 必须为 quant_industry_node 已有 code；SCORE topN 默认 10（1-100）、权重 >0；TRIGGER operator ∈ {>,>=,<,<=,BETWEEN} 且 threshold1 必填。

TRIGGER：逐只取 5 个指标值（null 视为不通过）；按 logic 合并；`triggered` 1/0；结果按 triggered 优先、code 排序后写 rank_no（展示序）。

SCORE：每个指标值在 79 只中计算 percentile = (less + 0.5·equal)/N；direction：HIGHER 用 p，LOWER 用 1−p，NEUTRAL 用 clamp(1−|v−50|/50)；score = 100·Σ(w·p)/Σw，保留两位；按 score 降序排名，前 topN 标 triggered=1。`hit_count=topN`（或触发命中数），avgScore 为全体均分。

run 生成 `QRUN-<IdGeneratorUtil>`，写 `quant_rule_run` + 每只一行 `quant_rule_result`（detail_json 含逐项 value/weight/percentile 或 value/operator/pass）；`GET /quant/runs/{runId}` 会解析 detail_json 成对象。

## 五、API 示例

`POST /quant/rules/QR-MED-SCORE-V1/run?tradeDate=2026-12-22` → `{resultCode:0, data:{run:{runId,...}, results:[{rankNo,code,name,score,triggered,detail}]}}`。
`POST /quant/rules` body：`{ruleId?, ruleName, ruleType, logicOp?, industryCode?, description?, topN?, status?, items:[{metricCode, operator?, threshold1?, threshold2?, weight?}]}`；写操作需 `X-User-Roles: QUANT_MANAGE`（或网关注入 admin JWT 的 QUANT_MANAGE）。

## 六、限制

- 行业成员只有 79 只人工种子（6 个二级）；`quant_industry_node` code 为本地 canonical，不是申万官方数字码；
- 无历史序列批量回测；`run` 一次只算一个 tradeDate（可以循环调用）；
- 暂无 decision_record/decision_review、无自动调度、无实时行情、无做空；
- Flink/Spark 仍空壳，未接入；当前 Java 计算全市场可能慢，全市场建议后续上 Spark；
- 规则支持单个 AND/OR、指标阈值比较，不支持嵌套条件组/公式。

## 七、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-23 | 首版：9 表、9 指标、TRIGGER/SCORE 引擎、12 端点、quant 服务接入 |