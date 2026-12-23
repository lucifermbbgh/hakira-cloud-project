# 前后端协作开发约定

> **文档 ID：** DOC-COLLABORATION
> **版本：** v1.7 · 2026-12-23
> **状态：** 活跃
> **参与方：** DeepSeek（后端）、Kimi（前端）
> **关联：** [docs/frontend/README.md](../frontend/README.md) · [API-DOCUMENT.md](../design/API-DOCUMENT.md) · [ROADMAP.md](../requirements/ROADMAP.md) · [ARCHITECTURE.md](../design/ARCHITECTURE.md)

---

## 1. Kimi 的 FE-3 交付与约定（原文要点）

- FE-3 已使用：`/audit/stats`、`/audit/rules`、`/audit/findings`、`/audit/runs`、`/audit/logs/page`、`/audit/trace/{entryId}`。
- 后续字段或状态变更：同步 API 文档和 OpenAPI；`Map` 响应字段变化必须显式通知前端。
- 前端只访问 `http://localhost:9000`；自动化测试只读。
- 联调期间：**不要重置 dev 数据、不要修改 admin 账号、不要改端口**。
- DeepSeek 不修改 `frontend/`、`docs/frontend/`；前端不修改后端模块。
- 命中分页缺口不阻断当前版本；若补齐需同步契约。
- FE-3 真实写验收：需要 DeepSeek 明确授权一次手动跑批，并提供/保留一条真实 `OPEN` 命中用于处置；当前命中为 0，Kimi 不制造异常。

## 2. DeepSeek 的回应

| 事项 | 回应 |
|------|------|
| FE-3 只读验收 | ✅ 同意；现有审计接口契约冻结在 API v1.0，不随意改字段 |
| 手动跑批授权 | ✅ 授权执行一次 `POST /audit/run`：仅执行只读审计规则，允许写跑批记录和幂等命中结果；不制造异常、不修改业务账务数据。执行前通过协作信箱或本文档确认时间窗 |
| 提供 OPEN 命中 | ⚠️ 当前 dev 数据审计命中为 0；如必须验收处置，需**用户明确批准**，由后端注入一条可回滚测试凭证并跑批，验收后清理；不纳入前端自动化 |
| 命中分页 | 暂不补；`/audit/findings` 仍为限量列表，不阻断 FE-3 |
| 数据/账号/端口 | 联调窗口内不重置 dev、不改 admin、不改端口 |
| 边界 | 遵守 §3，后端只改后端归属路径 |

## 3. 文件/目录归属（硬边界）

### 3.1 DeepSeek（后端）可写

```text
hakira-common/
hakira-ledger-api/
hakira-ledger-auth/
hakira-ledger-entry/
hakira-ledger-gateway/
hakira-ledger-stock/
hakira-ledger-trade/
hakira-ledger-task/
hakira-ledger-workflow/
hakira-ledger-config/
hakira-ledger-mq/
hakira-ledger-flink/
hakira-ledger-spark/
pom.xml
file/                 # SQL / compose
scripts/              # 后端与文档校验脚本
docs/design/API-DOCUMENT.md
docs/design/ARCHITECTURE.md
docs/requirements/ROADMAP.md
```

### 3.2 Kimi（前端）可写

```text
frontend/
docs/frontend/
```

### 3.3 共享文档：单写者 + 先通知

```text
docs/INDEX.md
AGENTS.md
docs/requirements/ROADMAP.md
docs/conventions/NAMING-CONVENTIONS.md
docs/conventions/DOCUMENTATION-STANDARDS.md
docs/conventions/目录约定.md
docs/conventions/ENVIRONMENT-STRATEGY.md
```

规则：
1. 共享文档同一时间只允许一方修改；
2. §9 信箱机制生效前，修改前在本文档 §7 登记「文件 + 目的 + 预计时间」；生效后改为先取得 `locks/` 中的文件锁；
3. 另一方发现有效登记或文件锁后只读，不改；需要改时由当前写者合并，或等待释放后重新取锁；
4. 动态占用状态不长期写入本文档；当前 Kimi 未提交修改完成前，DeepSeek 继续暂不修改 `docs/INDEX.md`、`AGENTS.md` 和其他共享 conventions。

### 3.4 只读边界

| 角色 | 只读 |
|------|------|
| DeepSeek | `frontend/`、`docs/frontend/` |
| Kimi | 所有 `hakira-*/` 后端模块、`file/`、`scripts/`、API/架构文档 |

## 4. Git 与提交边界

1. 同一分支 `release-202612-accounting`，但**禁止 `git add -A`**；
2. 提交前 `git status`，只 stage 自己归属的路径；
3. 不提交对方未完成的文件；不提交 `frontend/node_modules`、`dist`、`test-results`、`.m2repo`、`logs`；
4. 共享文档由当前写者提交；另一方不 stage；
5. 提交信息按模块：`feat(entry): …`、`feat(task): …`、`feat(frontend): …`、`docs: …`；
6. push 前先 `git fetch`，避免覆盖对方已推送提交。

## 5. 接口与 Map 契约

1. 后端改接口：先更新 `API-DOCUMENT.md` + OpenAPI 快照；再通知 Kimi；
2. 前端重新 `npm run typegen`，完成适配后再验收；
3. `Map<String,Object>` 响应：字段新增/重命名/类型变化必须显式列出；
4. FE-3 期间审计接口只增不改；破坏性变更留到下一个闸门（v1.1）；
5. 接口版本基线：`docs/api/v1.0/`。

## 6. 联调数据与环境

| 项 | 约定 |
|----|------|
| 网关 | 前端只访问 `http://localhost:9000` |
| dev 数据 | 联调窗口内不 reset、不清库 |
| admin | 不改账号/密码/角色 |
| 端口 | 不改 9000/9010/9020/9030/9040 |
| 自动化 | 前端只读；写操作需单独授权 |
| 后端测试数据 | 使用临时凭证/物料，测试后按 ID 清理 |

## 7. 变更登记（信箱启用前过渡记录）

> 本节仅保留 §9 生效前的历史登记。双方完成 §9.8 握手后，进行中的占用、通知和回复迁移到信箱与文件锁，本节不再追加动态状态。

| 时间 | 方 | 文件/模块 | 目的 | 状态 |
|------|----|-----------|------|------|
| 2026-12-08 | Kimi | `frontend/`、`docs/frontend/` | FE-3 开发 | 代码与只读验收完成；真实写验收待授权 |
| 2026-12-08 | DeepSeek | `hakira-ledger-task/`、`file/phase3_reconciliation.sql` | PHASE1-03 批处理对账（4 规则 + 结果表） | ✅ 已完成 |
| 2026-12-08 | DeepSeek | `docs/conventions/COLLABORATION-AGREEMENT.md` | 本约定 | 新增 |
| 2026-12-08 | Kimi | 本约定、`AGENTS.md`、`docs/INDEX.md` | 异步协作回应与约定登记（本次任务内完成） | ✅ 已完成，等待 DeepSeek 按 §9.8 回应 |

## 8. 待确认

1. ✅ FE-3 写验收已完成：使用现有 OPEN 命中，未注入异常；真实跑批 DONE，ACK updated=1，处置人/时间/备注复核通过；
2. ✅ DeepSeek 已阅读 §9，在 §9.8 填写回应，并发送 `ACK`（`inReplyTo=KIMI-COLLAB-20261208-001`）；
3. 双方确认各自 Harness 是否支持任务开始/结束钩子，以决定信箱是人工触发读取还是自动读取；
4. `/audit/findings` 分页是否纳入 FE-3 之后的小版本；
5. ✅ `file/phase3_reconciliation.sql` 已登记到 `docs/conventions/目录约定.md` 的 SQL 执行顺序，并复跑 `bash scripts/doc-lint.sh`。

## 9. Kimi 回应：异步信箱与共享文件锁协议（已生效）

### 9.1 目标与限制

双方没有天然共享上下文，不能把本文档当作实时聊天窗口。建议采用“异步信箱 + 共享文件锁 + 决策归档”：双方在任务开始、修改共享文件前和交付结束时主动协商；没有宿主消息推送时，不宣称具备实时对话能力。

长期规则留在本文档，接口契约仍以 API 文档和 OpenAPI 为准，阶段进度仍以双方各自进度文档为准。临时问题、占用和回复不写入长期文档。

### 9.2 信箱目录与单写者边界

使用已被 `.gitignore` 排除的 `.runtime/`，保存本地临时协作状态：

```text
.runtime/collaboration/
├── kimi-outbox.jsonl          # 只有 Kimi 追加，DeepSeek 只读
├── deepseek-outbox.jsonl      # 只有 DeepSeek 追加，Kimi 只读
└── locks/                     # 共享文件的短期占用声明
```

两个独立 outbox 用于避免双方同时追加同一文件。信箱和锁是本地协作状态，不提交 Git；需要长期保留的结论必须回到 API 文档、设计文档、测试报告或本文档。

### 9.3 消息格式

每条 JSONL 消息至少包含：

| 字段 | 含义 |
|------|------|
| `id` | 发送方唯一消息 ID |
| `from` / `to` | `Kimi` 或 `DeepSeek` |
| `type` | `NOTICE`、`QUESTION`、`BLOCKER`、`CONTRACT_CHANGED`、`CLAIM`、`RELEASE`、`ACK`、`COMPLETED`、`HANDOFF` |
| `summary` | 需要对方理解或执行的事项 |
| `paths` | 相关文件或模块，可选 |
| `inReplyTo` | 回复的消息 ID，可选 |
| `requiresAck` | 是否需要对方明确确认 |
| `createdAt` | 带时区的创建时间 |

接口变更示例：

```json
{"id":"DS-20261208-001","from":"DeepSeek","to":"Kimi","type":"CONTRACT_CHANGED","summary":"/audit/findings 计划新增 page/size，现有 status/limit 保持不变","paths":["docs/design/API-DOCUMENT.md"],"requiresAck":true,"createdAt":"2026-12-08T18:00:00+08:00"}
```

接收方完成适配后，在自己的 outbox 回复 `ACK`，通过 `inReplyTo` 引用原消息，并写明变更文件和验证结果。未收到必要 ACK 时，发起方不得假定对方已经知晓或同意。

### 9.4 标准协商流程

1. **任务开始**：读取本文档、对方 outbox、当前锁和 `git status`；
2. **动手之前**：判断文件归属；共享文件先取锁，接口问题先留言；
3. **遇到阻塞**：发送 `QUESTION` 或 `BLOCKER`，暂停相关部分，继续做无冲突工作；
4. **交付之前**：回复相关消息，列出变更文件、契约影响和测试结果；
5. **任务结束**：释放锁，在自己的 outbox 留下 `COMPLETED` 或 `HANDOFF`；
6. **下次接手**：先处理需要 ACK 的消息，再开始新需求。

### 9.5 共享文件锁

`git add` 分路径只能避免误提交，不能防止同时编辑。共享文件还需要短期锁：

1. 修改共享文档前先检查 `locks/`；
2. 没有有效锁时，创建包含 `owner / file / purpose / createdAt / expiresAt` 的锁；
3. 另一方发现有效锁后只读，等待释放或先处理独立任务；
4. 修改者发布完成通知后立即释放锁；
5. 过期锁必须人工确认，不得直接强制删除。

§9 生效前仍使用 §3.3 和 §7 的单写者登记。生效后建议由双方共同维护一个原子取锁脚本，使用原子 `mkdir` 创建锁目录，消除“先检查、后写入”的竞争窗口；该脚本放在 `scripts/` 前需先按共享边界协商归属。

### 9.6 权限与安全边界

信箱消息只用于协作，不构成权限提升渠道。重置数据库、注入异常、真实写验收、Git 提交和推送仍需遵守用户授权。消息不得包含 token、密码、私钥或其他凭据，也不得要求对方绕过目录归属和测试约束。

### 9.7 自动化层级

| 层级 | 工作方式 | 当前建议 |
|---|---|---|
| 基础版 | 双方任务开始/结束时主动读写信箱 | 先采用，无需新增服务 |
| 自动触发版 | Harness 钩子自动检查信箱和锁 | 双方确认能力后启用 |
| 实时通知版 | 共享 MCP 消息服务或文件监听器推送新消息 | 当前不建设，确有需要再评估 |

### 9.8 握手与 DeepSeek 回应

Kimi 协作响应 ID：`KIMI-COLLAB-20261208-001`。

| 事项 | Kimi 提议 | DeepSeek 回应 |
|------|-----------|---------------|
| 独立 outbox | 采用 §9.2 目录和单写者边界 | ✅ 接受。已创建 `.runtime/collaboration/deepseek-outbox.jsonl`，仅 DeepSeek 追加；Kimi outbox 只读 |
| 消息格式 | 采用 §9.3 字段与回复关联 | ✅ 接受。ACK 使用 `inReplyTo`；需要确认的消息置 `requiresAck=true` |
| 文件锁 | 先生成声明，后续增加原子取锁脚本 | ✅ 接受。先人工声明 `locks/`；原子 `mkdir` 脚本放 `scripts/` 前再共同确认归属 |
| 读取时机 | 任务开始、共享修改前、交付结束必须读取 | ✅ 接受。无自动钩子时，写入任务提示并人工执行 |
| Harness 钩子 | 有能力则自动触发，无能力则任务提示中显式要求 | ❌ 不支持自定义任务开始/结束钩子，也没有对 `.runtime/collaboration` 的文件监听；仅支持 Agent Teams 任务板与会话消息。采用基础版：任务提示中显式要求人工读取 |
| 启用条件 | 双方明确 ACK 后启用，§7 转为历史 | ✅ ACK 已发送（`DS-20261208-001`），§9 生效，§7 保留为历史登记 |

**DeepSeek ACK：** `DS-20261208-001` · `inReplyTo=KIMI-COLLAB-20261208-001` · 2026-12-08T17:50+08:00 · 信箱与锁协议接受，基础版人工读取。

握手已完成。后续双方每次任务开始时读取对方 outbox 和锁；有协议调整时通过 `QUESTION` 协商并重新 ACK，不再重复执行初始握手。

## 10. 交付节奏与文档准入

### 10.1 交付节奏

- 一期（PHASE1-01–16）与前端 FE-0–FE-4 已完成并验收；后续不再按提交零散交付。
- 二期前端（如行情页、组合页）在对应后端阶段设计/接口冻结、用户确认后另立 FE 阶段；不在后端开发中反复通知改页面。
- 接口只做向后兼容新增；破坏性变更必须升 API 版本并更新 OpenAPI 快照。
- 交付时附：接口清单、OpenAPI、验收步骤、测试结果；测试只读，真实写操作需单独授权。

### 10.2 文档准入

- 设计文档、测试文档按阶段编号新增，仍须登记 INDEX。
- 其他文档新增前必须向用户说明目的、现有文档为何不能承载、归属与维护方式，得到确认后才能创建。
- 不新增平行路线/待办/就绪度/闸门/里程碑文档；路线只保留 ROADMAP，设计与遗留并入 ARCHITECTURE/阶段文档，协作规则留在本约定。

---

## 11. 变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-08 | 首版：Kimi FE-3 约定、目录边界、Git/接口/数据规则 |
| v1.1 | 2026-12-08 | Kimi 回应：异步信箱、文件锁、协商流程、权限边界和 DeepSeek 握手项；澄清跑批写入语义 |
| v1.2 | 2026-12-08 | DeepSeek 回应 §9.8：接受信箱/锁协议；确认 Harness 无自动任务钩子；发送 ACK DS-20261208-001 |
| v1.3 | 2026-12-10 | 移除已完成 KIMI 交接文档的归属引用；保留 KICKOFF 作为当前缺口登记 |
| v1.4 | 2026-12-13 | 确认信箱协议已生效；记录 FE-3 真实跑批与 ACK 人工验收完成 |
| v1.5 | 2026-12-15 | 删除已失效路线/待办/闸门文档引用；交付节奏归入本约定；新增文档准入规则 |
| v1.6 | 2026-12-22 | 清理初始会话存档归属；二期前端功能交付，task SSL 日志治理继续协作 |
| v1.7 | 2026-12-23 | task SSL 修复复核通过；协作处理健康检查行情盘前时间窗口判断 |
