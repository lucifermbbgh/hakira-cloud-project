# 前端工程文档与交付进度

> **文档 ID：** DOC-FE-INDEX
> **版本：** v1.3 · 2026-12-10
> **状态：** 活跃
> **维护人：** Kimi
> **关联：** [../INDEX.md](../INDEX.md) · [../requirements/VISUALIZATION-REQUIREMENTS.md](../requirements/VISUALIZATION-REQUIREMENTS.md) · [../design/API-DOCUMENT.md](../design/API-DOCUMENT.md)

---

## 一、定位与单一事实来源

本目录是前端工程设计、详细设计、测试报告和交付进度的唯一入口。页面需求、接口契约和接口缺口仍分别由既有权威文档维护，本目录不复制其完整内容。

| 主题 | 唯一权威 |
|---|---|
| 前端页面与角色需求 | [可视化需求](../requirements/VISUALIZATION-REQUIREMENTS.md) |
| 接口契约 | [API 文档](../design/API-DOCUMENT.md) |
| 接口缺口 | [当前前端分期与接口缺口](../FRONTEND-KICKOFF.md) 第 2 节 |
| 前端工程进度 | 本文档 |
| 前端阶段设计与测试 | `design/`、`detailed-design/`、`test/` 三件套 |
| 历史会话 | `../sessions/`，仅作追溯 |

## 二、目录与命名

```text
docs/frontend/
├── README.md
├── design/
│   └── FE-{N}-{TOPIC}-DESIGN.md
├── detailed-design/
│   └── FE-{N}-{TOPIC}-DETAILED-DESIGN.md
└── test/
    └── FE-{N}-{TOPIC}-TEST-REPORT.md
```

- 前端阶段沿用 `FE-0` 至 `FE-4`，不补零，与后端 `PHASE-{NN}` 区分。
- `{TOPIC}` 使用大写英文和连字符；三类文档只能在对应目录。
- 新阶段从总体设计开始，详细设计确认后编码，测试完成后填写报告并更新本页进度。
- FE-0–FE-2 是既有交付，不追溯补写重复三件套；后续对这些阶段做结构性迭代时，按同一规则新增文档。

## 三、交付进度

| 阶段 | 范围 | 状态 | 交付证据 |
|---|---|---|---|
| FE-0 | 工程、登录、布局、认证与请求基础设施 | ✅ 已完成 | `frontend/` 既有工程及单元/E2E 基线 |
| FE-1 | 交易驾驶舱、持仓、对账 | ✅ 已完成 | `frontend/tests/e2e/f0-f2.spec.ts` |
| FE-2 | 凭证、账簿、报表；报表模板、CSV 导出、批处理对账迭代 | ✅ 已完成（真实写操作不在自动化范围） | [设计](design/FE-2-REPORT-OPERATIONS-DESIGN.md) · [详细设计](detailed-design/FE-2-REPORT-OPERATIONS-DETAILED-DESIGN.md) · [测试报告](test/FE-2-REPORT-OPERATIONS-TEST-REPORT.md) |
| FE-3 | 审计看板、规则、命中、跑批、追溯、日志 | ⚠️ 有差距（代码与只读验收完成，真实写操作待授权） | [设计](design/FE-3-AUDIT-DESIGN.md) · [详细设计](detailed-design/FE-3-AUDIT-DETAILED-DESIGN.md) · [测试报告](test/FE-3-AUDIT-TEST-REPORT.md) |
| FE-4 | 用户、角色与字典 | ⬜ 未开始 | 待 FE-3 验收后立项 |

## 四、FE-3 实施步骤

1. 通过网关核对审计 OpenAPI 和只读响应，记录 Map 契约与真实状态值。
2. 建立审计 API 适配、页面模型、路由、菜单和凭证详情追溯入口。
3. 实现看板、规则、命中、跑批、追溯和日志页面，统一加载、空态、错误、金额和时间展示。
4. 增加运行时适配、交互和路由单元测试，以及真实网关只读 E2E。
5. 依次执行类型检查、单元测试、生产构建、E2E 和文档校验。
6. 将真实结果写入测试报告，完成进度复核；真实跑批与处置不纳入自动化写操作。

## 五、前后端联合开发约定

| 边界 | 约定 |
|---|---|
| 请求入口 | 浏览器与前端测试只访问 `http://localhost:9000`，禁止直连下游服务端口 |
| 接口变更 | 后端先更新 API 文档与 OpenAPI；前端重新生成类型并完成适配后再验收 |
| Map 契约 | 后端新增或调整字段需显式通知前端，不能只依赖 OpenAPI 的 `Map<String,Object>` 声明 |
| 文件归属 | DeepSeek 不修改 `frontend/`、`docs/frontend/`；Kimi 不修改后端模块 |
| 共享文档 | API 文档由后端维护；前端缺口登记在 KICKOFF 3.2，避免并发覆盖 |
| 联调数据 | 前端自动化只读；后端在 E2E 窗口内不重置 dev 数据、不改变账号和端口 |
| 写操作 | 审计跑批与命中处置的真实写入须单独授权，不由自动化测试触发 |
| 当前依赖 | FE-3 无阻断依赖；命中分页缺口不阻断限量列表，后端若补齐需同步契约 |

## 六、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-08 | 建立前端工程文档体系、交付进度、FE-3 步骤和联合开发边界 |
| v1.1 | 2026-12-08 | 记录 FE-3 代码与只读验收结果，保留真实写操作人工验收差距 |
| v1.2 | 2026-12-10 | 新增 FE-2 报表运行与批处理对账三件套；移除已完成交接文档引用 |
| v1.3 | 2026-12-10 | 后端修复后 FE-2 类型生成、单测、构建和三条 E2E 全部通过 |
