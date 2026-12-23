# PHASE2-18 量化研究域（行业分类、指标字典、规则配置） — 测试报告

> **版本：** v1.0 · 2026-12-23
> **阶段：** PHASE2-18
> **状态：** ✅ 开发/测试通过（待验收）
> **设计：** [设计文档](../../design/phase2/PHASE2-18-QUANT-RESEARCH-DOMAIN-DESIGN.md) · [详细设计](../../detailed-design/phase2/PHASE2-18-QUANT-RESEARCH-DOMAIN-DETAILED-DESIGN.md)

---

## 一、结论

独立量化研究域已上线：**7 个申万2021 医药节点（L1+6 L2）、79 只种子成员、9 个指标、2 种规则（TRIGGER/SCORE）、12 个 API**，并接入网关 `/quant/**`、compose（14 容器）、healthcheck 与 `QUANT_MANAGE` 权限。2026-12-22 的 79 只股票完成 711 个指标值计算，触发式命中 28 只，评分式输出 Top10（平均 52.99 分，第一名益丰药房 81.90）。

## 二、部署 / 接入

- 新增 `hakira-ledger-quant` 模块（9045），compose 服务 `quant`，容器 13→14；`docker compose ls` → `hakira-cloud-project running(14)`；
- 网关 `/quant/**` → `http://quant:9045`（env `HAKIRA_GATEWAY_URI_QUANT`）；**踩坑**：首次只改 gateway yml 未重打包 jar → `/quant` 404，`mvn ... -pl hakira-ledger-gateway -am clean package` + `docker compose build gateway` + `up -d gateway` 后 200；
- healthcheck APP 列表加 quant + `GET /quant/industries` 检查；最终 **全绿**：9/9 应用+采集、5/5 基础设施、近10m ERROR 0、login、trade orders 156、quant nodes 7、chain valid 17/332/152、行情 12-23、collector next run 12-24 17:35；
- `file/phase35_quant_research.sql` 已入 db-init/目录约定，dev/uat 已执行；`phase36_quant_rbac.sql` 已应用于共享 hakira_auth（QUANT_VIEW、QUANT_MANAGE → ADMIN）。

## 三、数据 / 指标 / 规则

- `quant_industry_node` 7、`quant_industry_member` 79：CHEM15、TCM13、BIO14、DEVICE12、SERVICE13、COMMERCE12；
- `quant_metric` 9；`quant_metric_value` **711**（79×9，2026-12-22）；
- `quant_rule` 3（2 条 seed + 1 条 CRUD 测试 `QR-TEST-SCORE-001`）、`quant_rule_item` 11、`quant_rule_run` 3、`quant_rule_result` 237；
- 未改 trade / ledger / chain 业务数据：trade_order=156、trade_fill=150、journal_entry=152、chain_block=17（与 PHASE2-17 后一致）。

## 四、实测

| 用例 | 结果 |
|------|------|
| `GET /quant/industries` | 7 节点：SW21-MED 79；六个二级计数 15/13/14/12/13/12 |
| `GET /quant/metrics` | 9 个：ROC20, AMT20, RSI14, CLOSE_MA20_DIST, MA20, MA20_SLOPE, MA60, TREND_STRENGTH, VOL20 |
| `POST /quant/metrics/compute?tradeDate=2026-12-22&industryCode=SW21-MED` | resultCode=0；universeSize 79、codesWithMetrics 79、valueRows 711 |
| `POST /quant/rules/QR-MED-TRIGGER-V1/run?tradeDate=2026-12-22` | resultCode=0；universe 79、**hitCount 28**；结果含逐项 value/operator/pass |
| `POST /quant/rules/QR-MED-SCORE-V1/run?tradeDate=2026-12-22` | resultCode=0；avgScore 52.99；Top10：益丰药房 81.90、东阿阿胶 78.74、大参林 78.52、惠泰医疗 77.23、华润三九 77.10、云南白药 75.93、羚锐制药 75.47、九安医疗 75.03、联影医疗 74.83、康龙化成 74.28 |
| Top1 分项（益丰药房） | TREND_STRENGTH 0.113816 pct .9304；ROC20 .115399 pct .9177；VOL20 .24111 pct .7278（LOWER）；AMT20 383,467,805.15 pct .7532；RSI14 74.053 pct .5189 |
| `POST /quant/rules` 新规则 QR-TEST-SCORE-001 | 成功 version=1，2 项权重 60/40 |
| `PUT /quant/rules/QR-TEST-SCORE-001` | 成功 version=2、topN=3、items 换为 TREND_STRENGTH 50 + VOL20 50 |
| 新规则 run | 成功；Top3 天士力 86.08、联影医疗 86.08、马应龙 85.44 |
| RBAC | 直连不带 X-User-Roles：初版 500 → 补 QuantExceptionHandler 后 **HTTP 200 + resultCode=1**「无权限: 需要权限 QUANT_MANAGE」；网关 admin 重新登录后 compute/run 成功（JWT 含 QUANT_MANAGE） |
| 指标值查询 | `GET /quant/metrics/values?...code=603939` 返回 9 个值（AMT20 383467805.15、RSI14 74.05303、TREND_STRENGTH 0.113816 等） |

## 五、限制（待后续）

- 79 只行业成员为人工种子（非官方全量）；节点 code 对齐申万2021 名称为本地 canonical code，不是官方数字码；
- 还没有 decision_record/decision_review、没有 `17:35 → 次日执行` 自动调度，也没有下单（本期只到规则输出）；
- 无 Flink/Spark 作业（仓库模块仍是空壳）、无实时行情、无做空；
- 规则只支持单层 AND/OR + 指标阈值；不含嵌套条件组；仅按单日 run，无多年回测；
- 未借用/复制 Qlib、vn.py 源码（仅概念参考）；如果后续复制需保留 MIT NOTICE；
- 本期**只有后端 API / 规则引擎**，前端「指标目录 + 规则编辑器 + 运行结果可视化」尚未开发（待 Kimi 接入 `/quant/**`，需重新 typegen）

## 六、变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-23 | 首版：量化研究域上线 + 79 股 711 指标 + 两规则运行 + CRUD + RBAC + healthcheck |
