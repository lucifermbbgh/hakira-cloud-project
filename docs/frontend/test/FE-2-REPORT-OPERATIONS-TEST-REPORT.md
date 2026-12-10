# FE-2 报表运行与批处理对账 — 测试报告

> **文档 ID：** DOC-FE-2-REPORT-OPERATIONS-TEST-REPORT
> **版本：** v2.0 · 2026-12-10
> **状态：** 活跃
> **维护人：** Kimi
> **阶段：** FE-2 · 报表运行与批处理对账迭代
> **阶段状态：** ✅ 已完成（代码与只读验收通过；真实写操作不在自动化范围）
> **关联：** [总体设计](../design/FE-2-REPORT-OPERATIONS-DESIGN.md) · [详细设计](../detailed-design/FE-2-REPORT-OPERATIONS-DETAILED-DESIGN.md)

---

## 一、环境与只读预检

| 项目 | 结果 |
|---|---|
| 网关与前端 | `http://localhost:9000`、`http://localhost:5173` |
| 模板查询 | HTTP 200、resultCode=0、10 行 |
| 对账历史 | HTTP 200、resultCode=0；修复后返回 10 条历史 |
| 对账结果 | HTTP 200、resultCode=0、4 条规则结果 |
| CSV 导出 | HTTP 200、text/csv、UTF-8 BOM、附件响应头 |

## 二、OpenAPI 修复确认

| 检查 | 最终结果 |
|---|---|
| `/docs/entry/v3/api-docs` | HTTP 200、OpenAPI 3.0.1、59 paths |
| `/docs/task/v3/api-docs` | HTTP 200、OpenAPI 3.0.1、3 paths |
| `npm run typegen:entry` | ✅ 通过 |
| `npm run typegen:task` | ✅ 通过，已生成 `src/api/types/task.ts` |
| task 带 `Accept-Language` 查询 | ✅ HTTP 200、resultCode=0 |

原故障是增量打包的 fat jar 内 Tomcat 嵌套类加载异常。DeepSeek 通过 clean package 和重启修复，前端未绕过浏览器语言头。

## 三、最终自动化结果

| 检查 | 结果 | 证据 |
|---|---|---|
| `npm run typecheck` | ✅ 通过 | `vue-tsc` 无错误 |
| `npm run test:unit` | ✅ 通过 | 11 个文件、30/30 用例 |
| `npm run build` | ✅ 通过 | 2337 个模块；仅分包体积提示 |
| `npm run test:e2e` | ✅ 通过 | 3/3 真实网关 E2E，最终约 13.4 秒 |
| CSV 真实下载 | ✅ 通过 | text/csv、文件名、UTF-8 BOM 和中文内容正确 |
| 报表模板页面 | ✅ 通过 | 真实 10 行、独立草稿、覆盖保存确认可取消，无 PUT |
| 批处理对账页面 | ✅ 通过 | 历史、4 条规则结果、指定 runId 查询和执行取消均通过 |
| 既有 E2E 回归 | ✅ 通过 | FE-0–FE-2 基线与 FE-3 均通过 |
| 写操作零调用 | ✅ 通过 | 除登录和只读 `/entry/search` 外，无其他非 GET 业务请求 |
| 下游端口直连 | ✅ 通过 | 9010/9020/9030/9040/8086 请求断言为空 |
| 页面截图复核 | ✅ 通过 | `test-results/batch-reconciliation.png` 数据和空态正常 |
| 文档校验 | ✅ 通过 | `doc-lint` 0 错误、0 警告；`git diff --check` 通过 |

最终完整序列：`typecheck → test:unit → build → test:e2e`，全部通过。

## 四、单元测试覆盖

- 模板 Map 字段适配、覆盖保存路径和数组请求体。
- CSV Blob 请求、业务错误 JSON 拦截、对象 URL 下载和释放。
- 对账运行/结果适配、runId 参数、手动运行请求。
- 模板编辑器独立草稿，不直接修改查询源数据。
- 新增路由的认证守卫。
- Element Plus 表格列在 jsdom 中异步注册后再执行编辑器断言。

## 五、剩余人工验收与限制

- 模板真实 PUT 保存和对账真实 POST 跑批未由自动化执行；如需业务写验收，按协作约定单独授权。
- 审计命中仍只有 `status/limit`，不宣称支持服务端分页。
- 构建仅有主包和 BaseChart 分包体积提示，不影响本次交付。

## 六、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-10 | 建立测试计划并记录真实只读预检和 OpenAPI 限制 |
| v1.1 | 2026-12-10 | 记录 30 项单测、CSV/模板 E2E 通过及 task Tomcat 类缺失阻塞 |
| v1.2 | 2026-12-10 | 补充文档 lint 和 Git 空白检查通过结果 |
| v2.0 | 2026-12-10 | 后端修复后类型生成与三条 E2E 全部通过，完成只读验收 |
