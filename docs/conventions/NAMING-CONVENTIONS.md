# 账簿系统 — 命名约定（Naming Conventions）

> **版本：** v1.3 · 2026-12-25
> **定位：** 最小可用的命名纪律。只统一"名字"，不引入元数据平台、质量平台、MDM 等重资产治理工具（见清单 X-12）。
> **适用：** 现有 16 阶段代码保持兼容（历史命名不强制改造），**新增模块/表/接口/Kafka 主题必须遵守**。

---

## 1. 总原则

1. **一致性优先于正确性**：同类东西用同一种命名法，不要一半 snake_case 一半 camelCase。
2. **名字要能看出层与域**：`前缀/域/实体/粒度`，看名字就知道属于哪一层、哪个业务域。
3. **缩写表**：仅允许 `id / no / amt / qty / desc / org / acct / dt / dept` 这类广泛认可的缩写，其余全拼。
4. **不与 MySQL 保留字冲突**（`status` 可用；`order`、`desc`、`group` 慎用，必要时加前缀）。

---

## 2. 数据库（MySQL）

### 2.1 库

| 库 | 用途 |
|----|------|
| `hakira_ledger_dev` | 开发库（可重置、可手工改） |
| `hakira_ledger_sit` | 集成测试库（预留） |
| `hakira_ledger_uat` | 验收库（只追加、人工只读） |
| `hakira_ledger_prod` | 生产库（预留） |
| `hakira_ledger` | legacy 旧单库，待确认后删除 |
| `hakira_auth` | 认证鉴权库 |
| `hakira_nacos` | Nacos 内置配置库（预留） |

### 2.2 表

- 命名：**全小写 + 下划线 + 单数**（`journal_entry`、`account_balance`）
- 前缀：**不加模块前缀**（库已经隔离了域）；仅按语义加后缀：
  - 关联表：`xxx_relation` / `xxx_aux`
  - 字典表：`xxx_dict` 或直接用业务名（`account_subject`）
  - 快照/物化：`xxx_snapshot`、`xxx_balance`
  - 日志/事件：`xxx_log`、`xxx_event`
- 分区表：`PARTITION pYYYYMM`，兜底分区 `pmax`

### 2.3 字段

| 类别 | 约定 | 示例 |
|------|------|------|
| 主键 | 语义 `{实体}_id` 或 `id` | `entry_id`、`line_id`、`log_id` |
| 外键 | 被引用实体名 + `_id`（科目用 `subject_code`） | `entry_id` |
| 金额 | `decimal(18,2)`，字段名 `_amount` 或 `total_debit/total_credit` | `debit_amount` |
| 数量 | `_quantity` 或 `_qty` | `current_quantity` |
| 日期 | `_date`（DATE）、`_time`（DATETIME） | `entry_date`、`create_time` |
| 期间 | `period`，格式 `YYYYMM` | `202612` |
| 状态 | `status`，值全大写 | `POSTED`、`CLOSED` |
| 乐观锁 | `version`（int，默认 0） | — |
| 审计列 | 每表必带 `create_time`、`update_time` | — |
| 布尔 | `is_xxx`（tinyint） | `is_deleted` |

### 2.4 索引

- 普通索引：`idx_{字段或场景}`（`idx_status_date`）
- 唯一索引：`uk_{字段}`（`uk_voucher_no`）
- 主键：`PRIMARY`

---

## 3. Java

### 3.1 包结构

```
com.hakira.ledger.{模块}
  ├── controller      # REST 入口
  ├── service         # 接口；impl 子包放实现
  ├── mapper          # MyBatis Mapper
  ├── pojo            # 数据库实体（与表一一对应）
  ├── config          # 配置类
  └── dto / request / response   # 对外模型（也可放 hakira-ledger-api）
```

### 3.2 类名后缀

| 角色 | 后缀 | 示例 |
|------|------|------|
| 控制器 | `Controller` | `EntryController` |
| 业务接口 | `Service` | `IEntryService`（接口沿用 `I` 前缀） |
| 业务实现 | `ServiceImpl` | `EntryServiceImpl` |
| 数据访问 | `Mapper` | `JournalEntryMapper` |
| 实体 | 表名驼峰，无后缀 | `JournalEntry` |
| 出入参 | `Request` / `Response` | `JournalEntryRequest` |
| 常量 | 全大写下划线 | `STATUS_POSTED` |

### 3.3 方法与变量

- 方法：`动词 + 名词`（`postEntry`、`reverseEntry`、`getBalance`）
- Mapper 方法：`selectXxx / insertXxx / updateXxx / deleteXxx`
- 布尔：`isXxx / hasXxx`

---

## 4. REST 接口

| 项 | 约定 |
|----|------|
| 基础路径 | `/{域}/{动作}`（沿用现有风格：`/entry/post`、`/closing/close`） |
| 动作词 | 统一动词表：`post / submit / approve / reject / reverse / void / query / list / get / create / update / delete / close` |
| 路径参数 | `/entry/{entryId}` |
| 查询参数 | camelCase：`?fromDate=2026-12-01&status=POSTED` |
| 版本 | 新接口暂不加版本；破坏性变更用 `/v3/{域}/...` |
| 返回体 | 统一 `Result<T>`（resultCode/errorCode/errorInfo/data） |
| 文档 | **接口清单唯一维护在 `docs/design/API-DOCUMENT.md`**，不再新增盘点类文档 |
| 时间格式 | `yyyy-MM-dd` / `yyyy-MM-dd HH:mm:ss` |
| 金额 | 两位小数，禁止 float |

---

## 5. Kafka（V3-M4 起）

- Topic：`hakira.{域}.{实体}.{事件}.v{版本}`
  - 例：`hakira.ledger.voucher.posted.v1`
- 消费组：`{服务名}-{用途}`（`entry-readmodel`、`audit-rules`）
- 消息体：CloudEvents 信封（`id/type/source/time/data`），`id` 全局唯一作幂等键
- 分区键：`voucherNo`（保证同一凭证有序）

---

## 6. 数据分层（ClickHouse / Parquet）

- 库名 = 层名：`ods` / `dwd` / `dws` / `ads`
- 表名：`{层}.{类型}_{主题}_{粒度}`
  - `dwd.fact_voucher_line`
  - `dws.agg_subject_period`
  - `ads.rpt_balance_sheet`
- 维度表：`dim_{实体}`（`dim_subject`、`dim_partner`）
- 分区：统一 `dt`（`YYYY-MM-DD`）
- 字段：与源系统同名；派生字段加 `f_`（factor）或 `m_`（metric）

---

## 7. 文件与目录

| 类型 | 约定 | 示例 |
|------|------|------|
| 阶段文档 | `PHASE1-{NN}` / `PHASE2-{NN}` / `PHASE3-{NN}` + `-{主题}-{DESIGN、DETAILED-DESIGN、TEST-REPORT}.md` | `PHASE1-16-AUDIT-DESIGN.md`、`PHASE2-01-TRADE-SIMULATOR-DESIGN.md`、`PHASE3-01-SIM-EXECUTION-CONVENTION-DESIGN.md` |
| 规划/规范文档 | 大写主题词（无编号） | `ROADMAP.md`、`ARCHITECTURE.md`、`INDEX.md` |
| SQL | `{模块}_init.sql` 或 `phase{N}_{主题}.sql` | `phase16_audit.sql` |
| 脚本 | `kebab-case.sh` | `db-init.sh`、`start-service.sh` |
| 前端组件 | PascalCase | `VoucherForm.vue` |
| 前端工具 | camelCase | `formatAmount.ts` |
| 前端阶段文档 | `FE-{N}-{TOPIC}-{DESIGN、DETAILED-DESIGN、TEST-REPORT}.md`，N 为 0–5，不补零 | `FE-3-AUDIT-DESIGN.md` |

---

## 8. 端口分配

| 段 | 用途 | 已占用 |
|----|------|--------|
| 3307 | MySQL | ✅ |
| 6379 | Redis | ✅ |
| 8088 | Nacos 控制台 | ✅ |
| 8848 / 9848 | Nacos API / gRPC | ✅ |
| 8858 | Sentinel Dashboard | ✅ |
| 9000 | Gateway | ✅ |
| 9010 / 9020 / 9030 | auth / entry / stock | ✅ |
| 8085 / 8086 | workflow / task | 预留 |
| 8080 / 8081 / 7077 | Spark（Master UI）/ Flink UI / Spark RPC | V3 |
| 10000+ | V3 新增（链节点、数据服务、前端） | 规划中 |

---

## 9. Git

- 分支：`feature/{域}-{简述}`、`fix/{简述}`、`release-{YYYYMM}-{主题}`
- 提交：`type(scope): 中文简述`，type ∈ feat/fix/docs/refactor/test/chore
  - 例：`feat(entry): 补审计操作人透传`

---

## 10. 编号体系

### 10.1 现行（唯一口径）

| 用途 | 格式 | 示例 |
|------|------|------|
| 交付阶段 | `PHASE1-{NN}` / `PHASE2-{NN}` / `PHASE3-{NN}` | `PHASE2-01` |
| 优先级 | 阻断 / 高 / 中 / 低 | 高 |
| 前端阶段 | `FE-0` ~ `FE-7` | `FE-1` |
| 排期 | `SPRINT-1` ~ `SPRINT-3`、`W01` ~ `W12` | `SPRINT-1` |
| 里程碑 | `M0` ~ `M5` | `M2` |
| 工作项 | `{类}-{NN}` | `F-01` |

### 10.2 遗留代号（逐步废弃）

| 遗留 | 实际含义 | 替换为 |
|------|----------|--------|
| `P1` ~ `P6` | 交易路线阶段 | `PHASE2-01` ~ `PHASE2-06` |
| `P0` ~ `P3` | 优先级 | 阻断 / 高 / 中 / 低 |
| `P3`/`P6`（ROADMAP 简写） | PHASE1-03 / PHASE1-06 | `PHASE1-03` / `PHASE1-06` |
| `Phase N` | 英文阶段名 | `PHASE1-NN` / `PHASE2-NN` |
| `F0` ~ `F4` | 前端阶段 | `FE-0` ~ `FE-4` |
| `S1` ~ `S3` | 排期阶段 | `SPRINT-1` ~ `SPRINT-3` |

> **迁移状态**：截至 2026-12-08，INDEX / QUANT / PENDING / ENVIRONMENT / PHASE2-01/18 / API / VISUALIZATION / ROADMAP / V3 中仍有约 370 处遗留代号，待一次性清扫。

### 10.3 禁止

- 新文档、新表格不得再用 `P0`~`P3` 表示优先级；
- 不得再用 `P1`~`P6` 表示阶段：一期写 `PHASE1-{NN}`、二期写 `PHASE2-{NN}`、三期写 `PHASE3-{NN}`；
- 文件名、正文、索引中的阶段编号必须一致。

---

## 11. 变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-07 | 首版：数据库 / Java / REST / Kafka / 数仓 / 文件 / 端口 / Git 八类命名约定 |
| v1.1 | 2026-12-08 | 新增编号体系：PHASE 唯一阶段码；P/F/S 列为遗留代号 |
| v1.2 | 2026-12-08 | 新增前端 FE 阶段三件套文件命名，与后端 PHASE 编号区分 |
| v1.3 | 2026-12-25 | 三期立项：新增 `PHASE3-{NN}` 编号；前端 FE 阶段扩至 FE-5 |
