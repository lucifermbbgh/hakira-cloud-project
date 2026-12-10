# AGENTS.md — hakira-cloud-project（账簿系统）

本项目是「财务账簿会计审计一体化系统」：Spring Boot 多模块后端（gateway/auth/entry/stock/trade/…）+ 独立 Vue 3 前端（`frontend/`）。

## 文档索引（改动前必读）

| 文档 | 作用 |
|---|---|
| `docs/INDEX.md` | 文档总索引 |
| `docs/design/ARCHITECTURE.md` | 总体架构与模块划分 |
| `docs/design/API-DOCUMENT.md` | **唯一权威**接口文档 |
| `docs/FRONTEND-KICKOFF.md` | 当前前端分期与接口/契约缺口登记 |
| `docs/frontend/README.md` | **前端工程文档唯一入口**：交付进度、阶段三件套与联合开发约定 |
| `docs/conventions/COLLABORATION-AGREEMENT.md` | **前后端协作双方必读**：目录边界、接口协调、异步信箱、共享文件锁与握手协议 |
| `docs/conventions/NAMING-CONVENTIONS.md` / `docs/requirements/VISUALIZATION-REQUIREMENTS.md` | 命名约定 / 页面与数据需求 |
| `docs/conventions/DOCUMENTATION-STANDARDS.md` / `docs/conventions/目录约定.md` | 文档规范 / 目录与文件放置规则 |
| `docs/sessions/dsh-session-f7113131-transcript.md` | 前端 FE-0–FE-2 的完整历史对话（含决策与排错过程） |
| `docs/requirements/PENDING-WORK-CHECKLIST.md` | 后端待办清单 |

## 运行环境

- 后端服务：gateway 9000 / auth 9010 / entry 9020 / stock 9030 / trade 9040 / workflow 8085 / task 8086；前端**只能**调用网关 `http://localhost:9000`。
- 前端：`frontend/`，Node 22 LTS，`npm run dev` → `http://localhost:5173`（`strictPort`，端口占用会失败）。
- 登录：`POST /login`，`username=admin&password=admin123`，表单格式。

## 前端约定（frontend/）

- 技术栈：Vue 3 + Vite + TS + Pinia + Vue Router 4 + Element Plus **2.14.9**（5.x 不存在）+ ECharts 5 + Axios。
- 所有请求经 `src/api/http.ts`：Bearer 注入、`Result<T>` 解包、401 清 token 回登录；新接口不得另建 axios 实例。
- `src/api/types/*.ts` 是 `openapi-typescript` 生成物，禁止手改；后端改接口后跑 `npm run typegen`。
- 交易与字典接口在 OpenAPI 中是 `Map<String,Object>`，由 `src/api/runtime.ts` 运行时适配，字段以真实响应为准。
- 金额统一 `formatAmount` + `decimal.js`；日期用 `formatDate`/`formatDateTime`；状态用 `StatusTag`；每页需 loading/空态/错误提示。
- 分页只能用于文档和真实契约明确支持的接口（当前已验证 `POST /entry/search`、`GET /audit/logs/page`），不得伪造服务端分页；缺口接口登记到 `docs/FRONTEND-KICKOFF.md` 第 2 节，用空态占位，**禁止造假数据**。
- 校验：`npm run typecheck` → `npm run test:unit` → `npm run build` → `npm run test:e2e`（E2E 复用已启动的 5173）。
- 自动化测试**不执行**凭证保存/提交/审核/冲销/作废等后端写操作。

## 后端约定

- 接口变更必须同步 `docs/design/API-DOCUMENT.md`，并重新生成前端类型。
- 不改动与任务无关的模块；提交按模块拆分，示例提交信息风格：`feat(entry): …` / `fix(stock): …` / `docs: …`。

## 文档规范（强制）

- 阶段只写 `PHASE1-{NN}`（一期）或 `PHASE2-{NN}`（二期），禁止路线代号与英文 Phase 写法；
- 优先级只写 阻断/高/中/低，禁止 P 编号；
- 前端阶段只写 `FE-0`–`FE-4`；
- 新增/改名文档必须登记 `docs/INDEX.md`，并遵循 `docs/conventions/DOCUMENTATION-STANDARDS.md`；
- 提交前执行 `bash scripts/doc-lint.sh`（可安装 pre-commit：`bash scripts/install-git-hooks.sh`）。

## 交付习惯

- 每个阶段结束输出：变更文件清单、启动方式、验收步骤、验证命令结果。
- 不提交 `node_modules/`、`dist/`、`test-results/`、`.m2repo/` 等生成物。
