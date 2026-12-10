# FE-3 审计中心 — 测试报告

> **文档 ID：** DOC-FE-3-AUDIT-TEST-REPORT
> **版本：** v1.2 · 2026-12-08
> **状态：** 活跃
> **维护人：** Kimi
> **阶段：** FE-3 · 审计中心
> **阶段状态：** ⚠️ 有差距（真实写操作待授权人工验收）
> **关联：** [总体设计](../design/FE-3-AUDIT-DESIGN.md) · [详细设计](../detailed-design/FE-3-AUDIT-DETAILED-DESIGN.md)

---

## 一、测试环境

| 项 | 值 |
|---|---|
| 前端 | `http://localhost:5173` |
| 网关 | `http://localhost:9000` |
| 账号 | admin（不记录 token） |
| 数据边界 | dev 真实数据，只读自动化 |
| Node / npm | v26.13.1 / 11.20.0，满足工程 >=22.12.0 |
| 浏览器 | Playwright Chromium 159 |

## 二、只读接口预检

| 接口 | 预检结果 |
|---|---|
| `GET /audit/stats` | HTTP 200、resultCode=0；当前命中为 0 |
| `GET /audit/rules` | HTTP 200、resultCode=0；8 条规则 |
| `GET /audit/findings?limit=5` | HTTP 200、resultCode=0；当前空列表 |
| `GET /audit/runs?limit=5` | HTTP 200、resultCode=0；返回 5 条 |
| `GET /audit/logs?limit=5` | HTTP 200、resultCode=0 |
| `GET /audit/logs/page?page=1&size=2` | HTTP 200、resultCode=0；预检 total=119 |
| `GET /audit/trace/{entryId}` | HTTP 200、resultCode=0；返回真实凭证、分录与辅助核算 |

`POST /audit/run` 和命中处置未在预检及自动化中调用。

## 三、自动化执行结果

| 检查 | 结果 | 证据 |
|---|---|---|
| `npm run typegen:entry` | ✅ 通过 | 从 9000 网关重新生成 entry（含审计）类型 |
| `npm run typecheck` | ✅ 通过 | `vue-tsc -b --pretty false` 无错误 |
| `npm run test:unit` | ✅ 通过 | 8 个文件、23/23 用例 |
| `npm run build` | ✅ 通过 | 2325 个模块；仅主包和 BaseChart 分包体积提示 |
| `npm run test:e2e` | ✅ 通过 | FE-0–FE-2、FE-3 两条真实网关 E2E，2/2 通过 |
| 直连端口检查 | ✅ 通过 | E2E 对 9010/9020/9030/9040 请求断言为空 |
| 写操作检查 | ✅ 通过 | 除登录与只读 `/entry/search` 外，无其他非 GET 业务请求 |
| 页面截图复核 | ✅ 通过 | 审计看板与追溯页截图，数据、空态和金额展示正常 |
| `bash scripts/doc-lint.sh` | ✅ 通过 | 0 error(s)、0 warning(s) |

最终完整序列：`typecheck → test:unit → build → test:e2e`，总耗时约 15.4 秒，其中 E2E 约 10.6 秒。

## 四、FE-3 页面用例

| 用例 | 结果 | 验证点 |
|---|---|---|
| 审计看板 | ✅ | 真实统计、最近跑批、趋势/分布空态；跑批确认框可取消 |
| 规则目录 | ✅ | 返回并展示 8 条规则，包含 BIG_AMOUNT |
| 异常命中 | ✅ | OPEN 筛选请求正确；当前无数据时展示真实空态 |
| 跑批历史 | ✅ | 返回真实历史并展示 DONE 状态 |
| 操作日志 | ✅ | 第一页总数大于 20，第二页响应 page=2，URL 同步 |
| 凭证追溯 | ✅ | 从真实凭证详情进入，分录非空，辅助核算与流水空态正常 |
| 处置弹窗 | ✅（Mock） | 展示命中，提交 RESOLVED 与备注参数 |
| 手动跑批结果 | ✅（Mock） | 适配规则数、命中数、新增数、openCount 和 PARTIAL |
| 控制台与页面错误 | ✅ | E2E 断言均为空 |

## 五、执行中修正的问题

- 初次 E2E 缺少匹配 Chromium，按项目标准命令 `npx playwright install chromium` 安装后执行。
- 处置弹窗单测改为查询 Teleport 到 `document.body` 的真实内容，并使用 MouseEvent。
- E2E 将只读 `POST /entry/search` 与真实写操作区分，仍对跑批、处置及其他业务写请求执行零调用断言。
- 追溯截图等待路由过渡结束，避免在透明度过渡中截图。

## 六、剩余人工验收与限制

- **真实手动跑批未执行**：需要单独授权后点击并核对新增跑批历史。
- **真实命中处置未执行**：当前命中为 0，需要已有 OPEN 命中及单独授权；不得为验收伪造异常。
- 命中接口没有分页参数，前端只验证限量查询，不宣称命中服务端分页通过。
- 真实写验收未完成，因此 FE-3 标记为“有差距”，而不是完整业务验收通过。

## 七、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-08 | 建立 FE-3 测试计划并记录只读接口预检 |
| v1.1 | 2026-12-08 | 记录 23 项单测、真实网关 E2E、截图复核和人工写验收差距 |
| v1.2 | 2026-12-08 | 补充文档 lint 零错误、零警告结果 |
