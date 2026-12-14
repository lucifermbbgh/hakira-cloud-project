# PHASE2-05 行情数据采集 — 测试计划与报告

> **版本：** v1.0 · 2026-12-14
> **阶段：** PHASE2-05
> **状态：** 🚧 开发中（表/API/归一化已验证；AkShare 实采未执行）
> **设计：** [设计文档](../../design/phase2/PHASE2-05-MARKET-DATA-DESIGN.md) · [详细设计](../../detailed-design/phase2/PHASE2-05-MARKET-DATA-DETAILED-DESIGN.md)

---

## 一、说明

本文件先登记测试计划；开发完成后补真实执行结果、证据和通过/失败结论。未执行前不得在里程碑表中勾选“测试/验收”。

---

## 二、测试范围

| 编号 | 用例 | 预期 |
|------|------|------|
| T-01 | 日历连续导入两次 | 行数不变 |
| T-02 | 日线同一 code/date 重复 upsert | 行数不变，值更新 |
| T-03 | 注入 OHLC 违规 | 批次失败并写质量报告 |
| T-04 | 复权因子查询 | 原始价不变，因子可追溯 |
| T-05 | 查询无数据/非法日期 | 空数组/参数错误，不返回假数据 |
| T-06 | 指定 tradeDate 回放 | 不返回未来数据 |
| T-07 | 采集任务失败重试 | 状态可查，可重跑 |
| T-08 | 覆盖率统计 | 日线覆盖率 ≥ 99% |

---

## 三、执行结果

> 待开发完成后填写。

| 用例 | 结果 | 证据 |
|------|------|------|
| T-01–T-08 | ⬜ 未执行 | — |

---

## 四、结论

**开发中；完整测试/验收未通过。**

---

## 五、元数据/API 开发中验证（2026-12-14）

> 真实 AkShare 采集尚未执行；以下为表结构/API/归一化单测结果。

| 项 | 结果 |
|----|------|
| DDL | 9 张 market_* 表在 dev/uat 创建成功 |
| API | /market/instruments、/market/calendar、/market/bars/daily、/market/jobs、/market/datasets 均 200 |
| 样本校验 | 2 个标的、2 个交易日可查；查询后已清理 |
| 采集器单测 | 3/3 通过（日历前后链接、市场推断、去重） |
| AkShare 实采 | ⬜ 未执行（环境未安装 akshare/pymysql） |

结论：代码骨架可用；测试/验收不勾选，待 AkShare 实采与幂等验证。

---

## 六、接口验收与样例（2026-12-14）

> **重要：当前没有真实 AkShare 采集结果。** 已完成的是表结构、5 个查询接口、采集器代码骨架；数据库中的行情表为空。此前的 2 个标的/2 个交易日只是临时校验数据，已清理。

### 6.1 一键测试脚本

```bash
bash scripts/test_market_api.sh
```

默认参数：

| 参数 | 默认值 |
|------|--------|
| BASE | http://localhost:9000 |
| PERIOD_START | 2026-12-01 |
| PERIOD_END | 2026-12-31 |
| CODE | 600000 |

脚本会登录 admin，依次请求：

```text
GET /market/instruments?page=1&size=20
GET /market/calendar?start=2026-12-01&end=2026-12-31
GET /market/bars/daily?code=600000&start=2026-12-01&end=2026-12-31
GET /market/jobs?page=1&size=20
GET /market/datasets?dataType=DAILY
```

### 6.2 当前真实响应

```text
[200] /market/instruments...
{"resultCode":0,"data":{"items":[],"total":0,"page":1,"size":20}}

[200] /market/calendar...
{"resultCode":0,"data":[]}

[200] /market/bars/daily...
{"resultCode":0,"data":[]}
```

空数组是**正确结果**：还没有采集数据，不返回假数据。

### 6.3 可选样例数据

仓库提供测试样例，但**不会自动导入**：

```bash
docker exec -i hakira_ledger_mysql mysql -uroot -proot hakira_ledger_dev \
  < file/phase2_market_sample.sql
bash scripts/test_market_api.sh
```

导入后预期：

- instruments：2 条（600000 / 510300）；
- calendar：3 条；
- daily bars：2 条（600000，2026-12-15/16）；
- jobs：1 条 SAMPLE；
- datasets：1 条 SAMPLE。

清理：

```sql
DELETE FROM market_daily_bar WHERE batch_id='SAMPLE';
DELETE FROM market_instrument WHERE code IN ('600000','510300');
DELETE FROM market_calendar WHERE trade_date BETWEEN '2026-12-14' AND '2026-12-16';
DELETE FROM market_collect_job WHERE batch_id='SAMPLE';
DELETE FROM market_dataset WHERE batch_id='SAMPLE';
```

### 6.4 结论

| 可验收 | 不可验收 |
|--------|----------|
| 表结构、查询接口、鉴权、空态 | 真实行情采集 |
| 采集器代码/归一化单测 | AkShare 实际下载 |
| 样例数据导入后的查询 | 数据质量/覆盖率 |

在 AkShare 真实采集跑通前，PHASE2-05 不勾选“测试/验收”。
