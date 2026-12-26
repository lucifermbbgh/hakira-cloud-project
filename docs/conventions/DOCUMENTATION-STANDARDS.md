# 文档规范（DOCUMENTATION-STANDARDS）

> **文档 ID：** DOC-STANDARDS
> **版本：** v3.2 · 2026-12-25
> **状态：** 活跃
> **适用：** `docs/` 下全部文档
> **关联：** [NAMING-CONVENTIONS.md](NAMING-CONVENTIONS.md) · [目录约定.md](目录约定.md) · [INDEX.md](../INDEX.md)

---

## 1. 单一事实来源（SSOT）

同一主题只允许一份权威文档，其他文档只能链接，不得复制维护。

| 主题 | 唯一权威 | 禁止 |
|------|----------|------|
| 接口契约 | [API-DOCUMENT.md](../design/API-DOCUMENT.md) | 另写接口清单/盘点 |
| 阶段设计 | `PHASE-{NN}-...-DESIGN.md` | 另写阶段设计汇总/报告 |
| 阶段测试与验收 | `PHASE-{NN}-...-TEST-REPORT.md` | 另写平行验收表 |
| 阶段顺序与依赖 | [ROADMAP.md](../requirements/ROADMAP.md)（只含图） | 另写第二份路线图/进度图 |
| 架构、长期设计与跨阶段遗留 | [ARCHITECTURE.md](../design/ARCHITECTURE.md) | 在路线图写设计/进度 |
| 前后端协作与交付节奏 | [COLLABORATION-AGREEMENT.md](COLLABORATION-AGREEMENT.md) | 另写闸门/交接文档 |
| 命名 | [NAMING-CONVENTIONS.md](NAMING-CONVENTIONS.md) | 各文档自定义命名 |
| 目录与文件放置 | [目录约定.md](目录约定.md) | 在 README/其他文档重复目录表 |

---

## 2. 四类目录与命名

| 类别 | 目录 | 命名 | 示例 |
|------|------|------|------|
| 索引 | `docs/` | `INDEX.md` | 固定 |
| 路线 | `docs/requirements/` | `ROADMAP.md`（唯一） | `ROADMAP.md` |
| 总体设计 | `docs/design/phase1|phase2|phase3/` | `PHASE1-{NN}` / `PHASE2-{NN}` / `PHASE3-{NN}` 的 `-DESIGN.md` | `PHASE1-16-AUDIT-DESIGN.md`、`PHASE2-01-TRADE-SIMULATOR-DESIGN.md`、`PHASE3-01-SIM-EXECUTION-CONVENTION-DESIGN.md` |
| 详细设计 | `docs/detailed-design/phase1|phase2|phase3/` | `PHASE1-{NN}` / `PHASE2-{NN}` / `PHASE3-{NN}` 的 `-DETAILED-DESIGN.md` | `PHASE2-02-TRADE-BOOKING-DETAILED-DESIGN.md` |
| 测试 | `docs/test/phase1|phase2|phase3/` | `PHASE1-{NN}` / `PHASE2-{NN}` / `PHASE3-{NN}` 的 `-TEST-REPORT.md` | `PHASE2-03-AUDIT-RULES-TEST-REPORT.md` |
| 前端索引 | `docs/frontend/` | `README.md` | 固定 |
| 前端总体设计 | `docs/frontend/design/` | `FE-{N}-{TOPIC}-DESIGN.md` | `FE-3-AUDIT-DESIGN.md` |
| 前端详细设计 | `docs/frontend/detailed-design/` | `FE-{N}-{TOPIC}-DETAILED-DESIGN.md` | `FE-3-AUDIT-DETAILED-DESIGN.md` |
| 前端测试 | `docs/frontend/test/` | `FE-{N}-{TOPIC}-TEST-REPORT.md` | `FE-3-AUDIT-TEST-REPORT.md` |
| 约定 | `docs/conventions/` | `*-CONVENTIONS.md`、`*-STANDARDS.md`、`目录约定.md` | `NAMING-CONVENTIONS.md` |


**硬规则**：
1. 后端阶段编号两位（`PHASE1-01`…`PHASE2-20`，三期自 `PHASE3-01` 起），前端阶段使用 `FE-0`…`FE-7`（2026-12-26 用户批准重排 FE），不得补零或混用，主题大写英文与连字符；
2. `-DESIGN` 只能在 `design/`，`-DETAILED-DESIGN` 只能在 `detailed-design/`，`-TEST-REPORT` 只能在 `test/`；前端三件套按同样规则放在 `frontend/` 对应子目录；
3. 路线只允许一份 `requirements/ROADMAP.md`，只放顺序图和依赖图；不在路线图写进度、设计、排期；
4. 规范、编号、目录、环境策略只能在 `conventions/`；
5. `docs/frontend/` 由 Kimi 管理，其他人不修改；
6. 不使用临时子编号（如 M1/M2）代替阶段；正式阶段只用 `PHASE1-{NN}` / `PHASE2-{NN}` / `PHASE3-{NN}`。

### 2.1 新增文档审批（强制）

- **设计文档、测试文档**按既定阶段编号可直接新增，但仍须登记 INDEX；
- 除这两类外，**新增任何文档前必须先向用户说明**：
  1. 要解决什么问题；
  2. 现有文档为什么不能承载；
  3. 归属/维护者、更新频率、生命周期；
  4. 与现有文档的引用关系。
- 用户确认后才能创建；未确认不得新建。
- 禁止新建平行的路线、待办、就绪度、闸门、里程碑汇总文档；这些内容分别并入 ROADMAP、ARCHITECTURE、COLLABORATION-AGREEMENT 或阶段测试报告。

---

## 3. 头部元数据（必须）

每份文档开头必须有引用块，至少包含：

```markdown
> **文档 ID：** DOC-API
> **版本：** v3.5 · 2026-12-08
> **状态：** 活跃
> **维护人：** hakira
> **关联：** INDEX.md · NAMING-CONVENTIONS.md
```

阶段文档额外两行：

```markdown
> **阶段：** PHASE2-01 · 交易模拟器
> **状态：** 🚧 进行中
```

### 状态词表

| 状态 | 含义 |
|------|------|
| 草稿 | 尚未评审，不可作为依据 |
| 活跃 | 当前有效，持续维护 |
| 已冻结 | 内容定稿，只允许修错别字 |
| 已取代 | 有更新文档，保留供追溯 |
| 历史 | 仅存档，不再更新 |

阶段状态只用：⬜ 未开始 / 🚧 进行中 / 📝 设计中 / ✅ 已完成 / ⚠️ 有差距。

---

## 4. 生命周期与取代

1. 新文档取代旧文档时：
   - 旧文档头部改 `状态：已取代`，加 `> **取代者：** 新文档.md`；
   - 新文档头部加 `> **取代：** 旧文档.md`；
   - 在 [INDEX.md](../INDEX.md) 的「生命周期」表登记。
2. 禁止两份文档同时声称自己是权威；
3. 历史文档不再修改内容，只允许补充「取代说明」。

---

## 5. 变更记录

- 每份文档末尾必须有「变更记录」表：版本 / 日期 / 变更；
- 任何语义变更都要升版本（v1.0 → v1.1；结构性调整升大版本）；
- 只改错别字可不升版本，但需在同一天合并提交。

---

## 6. 编号规则

遵循 [NAMING-CONVENTIONS.md §10](NAMING-CONVENTIONS.md#10-编号体系)：

| 用途 | 唯一格式 |
|------|----------|
| 阶段 | `PHASE1-{NN}` / `PHASE2-{NN}` / `PHASE3-{NN}` |
| 优先级 | 阻断 / 高 / 中 / 低 |
| 前端阶段 | `FE-0`–`FE-7` |
| 排期 | `SPRINT-1`–`SPRINT-3`、`W01`–`W12` |


**禁止**：`P1`–`P6` 表示阶段、`P0`–`P3` 表示优先级、`Phase N` 英文写法、`F0`–`F4` 前端阶段（应为 `FE-`）。

---

## 7. 提交前评审清单

- [ ] 头部元数据完整、状态正确；
- [ ] 链接可打开（相对路径正确）；
- [ ] 已在 INDEX 登记（新文档）；
- [ ] 非设计/测试文档新增已获用户确认；
- [ ] 没有复制其他文档的内容（改为链接）；
- [ ] 没有遗留代号（`P0`–`P6`、`Phase N`、`F0`–`F4`、`S1`–`S3`）；
- [ ] 变更记录已追加；
- [ ] `bash scripts/doc-lint.sh` 通过。

---

## 8. 自动化保障

| 手段 | 说明 |
|------|------|
| `scripts/doc-lint.sh` | 检查四类目录、文件名/类型、头部、链接、遗留代号、阶段编号唯一性、SQL 登记、INDEX 覆盖 |
| pre-commit hook | 提交前自动跑 doc-lint（安装：`bash scripts/install-git-hooks.sh`） |
| INDEX 登记 | 新文档未登记会被 lint 警告 |
| 评审清单 | PR 描述中逐项勾选 |

---

## 9. 变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-08 | 首版：SSOT、类型、头部、生命周期、编号、评审、自动化 |
| v2.0 | 2026-12-08 | 四类目录重构：requirements/design/detailed-design/test + conventions |
| v2.1 | 2026-12-08 | 新增前端工程索引及 FE 阶段三件套目录、命名和归属规则 |
| v3.0 | 2026-12-15 | 收敛文档模型：ROADMAP 仅图；移除平行路线/待办/就绪/闸门文档；新增文档审批规则 |
| v3.1 | 2026-12-22 | 删除已无维护价值的初始会话存档目录约定 |
| v3.2 | 2026-12-25 | 三期立项：新增 `phase3` / `PHASE3-{NN}` 编号与目录；前端开放 FE-5 |
