# NOVA 独立前端原型开发 — 交接文档与新对话提示

> **文档 ID：** DOC-NOVA-PROTOTYPE-HANDOFF
> **版本：** v1.0 · 2026-12-26
> **状态：** 草稿（供新对话评审与实施交接）
> **维护人：** Kimi
> **性质：** 会话交接，非 PHASE/FE 编号，非生产迁移承诺
> **关联：** [NOVA V1.1 图文参考](NOVA_前端系统优化升级方案_V1.1_图文版.docx) · [前端工程进度](README.md) · [第三期总体设计](../design/phase3/QUANT-RESEARCH-SYSTEM-OVERALL-DESIGN.md) · [协作约定](../conventions/COLLABORATION-AGREEMENT.md)

---

## 一、交接目的

用户决定在现有 `frontend/` 之外新增 `frontend-nova/`，以独立应用并行运行、对比验证 NOVA 的视觉和交互方案。

本交接的目标不是再建一套生产系统，而是验证：

- NOVA 的 Advanced 2D、主题系统和空间交互是否适合财务、账簿与量化研究。
- 在保留真实数据、完整字段、权限和业务证据链的前提下，能否明显提升视觉表现与操作体验。
- 哪些能力值得迁移回主前端，哪些只属于展示原型，避免为视觉而重建全部业务。

**视觉比较结论：** NOVA 的视觉沉浸感强于渐进式双主题；推荐以 NOVA 为视觉目标，以现有业务模型、真实接口、信息架构和验收纪律为落地基础。

## 二、当前基线

### 2.1 读取交接时的状态

- 当前分支：`release-202612-quantTrading`。
- 读取时 HEAD：`556f66d9`（PHASE3-03 B1 设计评审澄清）。
- 主前端 W1 提交：`d9e25244`，NEXT_OPEN 已落地；全量 E2E 12/12 和 healthcheck 已通过。
- 量化研究刚完成四个左侧子菜单及独立路由改造，相关改动在交接时**尚未提交**，不得清理、覆盖或误提交给其他任务。
- B0 数据流批底座已经运行，但 FE-6 实时风险运营中心与 FE-7 研究实验工作台仍未实现。
- NOVA DOCX/MD 均已阅读，原始参考文件未修改；DOCX 的 9 张图是概念素材，不是最终 UI、模型或性能证据。

新对话必须先执行 `git log/status`，以最新提交和当前工作区为准，不得机械沿用以上提交号，也不得执行 `git reset --hard`、`git clean`、`checkout` 等可能清除现有工作的命令。

### 2.2 已具备的真实能力

- Vue 3 + TypeScript + Vite + Pinia + Vue Router + Element Plus + ECharts + Axios。
- 统一网关登录、账户/组合、委托/成交、量化规则/运行、决策复盘和 B0 只读账本。
- 主前端子菜单：行业与指标目录、规则编辑器、运行结果、决策与复盘。
- 真实日历 NEXT_OPEN、portfolio 归属校验、legacy 空字段兼容和真实预览日期。
- 独立 Playwright 测试、Vitest、真实网关 E2E 和 Docker healthcheck。

## 三、独立应用与运行拓扑

| 项目 | 主应用 | NOVA 原型 |
|---|---|---|
| 目录 | `frontend/` | `frontend-nova/`（新对话创建） |
| 定位 | 稳定业务版本 | 独立视觉与空间交互原型 |
| 本地开发地址 | `http://localhost:5173` | `http://localhost:5174` |
| 请求入口 | `http://localhost:9000` | 同一个 `http://localhost:9000` |
| 数据 | 真实 dev 数据 | 同一批真实 dev 数据，只读优先 |
| 生产替换 | 当前有效 | 不默认替换，迁移需另行评审 |

已确认 gateway 的 `allowedOriginPatterns` 当前为 `*`，因此 5174 不需要修改后端 CORS。若部署环境收紧来源，应由后端协作方评估配置，前端不得通过直连 9010/9020/9030/9040/9045/8085/8086 规避。

`frontend-nova` 使用独立 `package.json`、锁文件、`node_modules`、Vite/TS/Playwright 配置和构建产物。不得复制 `node_modules/`、`dist/`、`.env.development`、`test-results/`、日志或其他生成物。

## 四、技术决策与边界

### 4.1 保留的主技术栈

- Vue 3 + TypeScript + Vite，Node 22 LTS，npm 10+。
- Pinia + Vue Router 4 + Element Plus 2.14.x + ECharts 5 + Axios。
- `decimal.js` 负责金额精度，日期统一格式化，状态复用统一语义。
- Vitest + Vue Test Utils + Playwright。

### 4.2 不默认执行的迁移

- 不为了 NOVA 改换 Reka UI、TanStack Query、SCSS、Storybook 或另一套请求/状态体系。
- 不整体替换 Element Plus，不重写正常表格、表单、凭证和审核流程。
- 不建设独立后端、第二套用户体系或 Mock 生产数据平台。
- 不默认建设微前端；两个应用保持独立运行和对比，后续是否共享包另行评审。

### 4.3 新依赖原则

- Three.js、GSAP 只有在进入空间场景时才评估引入，并记录版本、锁文件、体积和性能依据。
- 普通 2D 页面不得加载 3D 引擎、模型或大纹理。
- 先验证最小场景，再决定是否保留引擎；不得为了技术名词提前搭建完整 Spatial Engine。
- 需要模型资源时，优先简单、可解释、可降级的业务关系图，不直接搬用城市/地图等无关素材。

## 五、建议的首批交付范围

### 5.1 第一批：独立可运行骨架与 Advanced 2D

先完成可登录、可查询、可比较的小版本：

1. `frontend-nova` 独立目录、依赖锁定、5174 strictPort、统一请求与认证。
2. NOVA Design Tokens、Light/Dark 主题、全局导航、加载/空态/错误/权限提示。
3. **今日决策台原型**：真实高优风险/委托/数据健康摘要；无数据时显示“今天无需行动”，不放行情瀑布或伪造告警。
4. **量化研究原型**：复用现有四个真实工作区，先实现行业指标与运行结果，保留完整表格和局部页签。
5. **Decision 360 基础版**：用真实决策、委托、成交和复盘展示证据链。

### 5.2 第二批：最小空间场景

只有在 2D 页面可运行后，才实现一个可降级的空间场景：

- 以 Decision 360 为对象，将数据、规则、决策、订单、成交、复盘和凭证表示为明确 ID 的节点与关系。
- 节点点击先展示已有真实详情，不用视觉响应等待网络请求，也不虚构因果。
- Vue DOM 承载文字、表格和按钮；Three.js 仅负责空间关系与镜头，不把业务文字写进纹理。
- 支持场景销毁、资源释放、取消动画、Reduced Motion、性能模式和 2D 回退。
- 不把“3D 城市”或“数字孪生展示”当作本项目的必做业务价值。

### 5.3 明确不做

- 不自动下单、改单、撤单、冲销、改账、回放、取消 Flink 作业或处置真实告警。
- 不制造异常、新闻情绪分数、涨跌预测、目标价或 AI 有效性结论。
- 不默认替换 `frontend/` 生产入口，不删除原页面，不改变后端契约。
- 不擅自使用 FE-8 或其他新阶段编号；正式阶段文档需另获批准。
- 不把 Mock 数据用于正式页面；独立演示数据如确有需要，必须明确标注并与真实业务页面隔离。

## 六、真实接口与样例

接口契约仍以 `docs/design/API-DOCUMENT.md` 和 OpenAPI 为准。原型至少需要以下真实只读能力：

| 工作区 | 真实接口用途 |
|---|---|
| 认证与身份 | `/login`、当前用户权限与账户信息 |
| 委托与组合 | `/trade/orders`、`/trade/orders/{id}`、`/trade/fills`、`/trade/portfolio` |
| 量化研究 | `/quant/industries`、`/quant/metrics`、`/quant/rules`、`/quant/rules/{id}/runs`、`/quant/runs/{id}` |
| 决策复盘 | `/quant/decisions`、`/quant/decisions/{id}`、`/quant/decisions/{id}/preview` |
| 大数据只读 | `/quant/bigdata/stream/jobs`、`/stream/runs`、`/stream/dlq`、`/snapshots`、`/quality`、`/pipeline-runs` |

建议样例：

- `QD-20261223225038781576`：CLOSED，具有真实 review，可用于 Decision 360。
- `QD-20261223224905901357`：CONFIRMED、无关联委托，可用于“执行与闭环异常”及复盘前置引导，不能显示为可复盘。
- B0 LIVE run、DLQ、快照和 pipeline 记录用于只读运营视图；其中 TEST 数据不得解释为真实业务异常。

所有请求经新应用统一 HTTP 层访问 9000。交易/字典 Map 响应做运行时适配；不得手改生成类型。quant 的 OpenAPI 网关入口历史缺口仍需按真实响应处理，不得假定已经修复。

## 七、推荐实施顺序

1. **核对与计划**：读取交接、NOVA 参考、现有工程与协作约定；核对 Git、锁、5173/5174、真实接口；先输出目录/路由/依赖/接口/测试计划。
2. **独立骨架**：创建 `frontend-nova` 配置、请求层、认证、5174 和测试基础，不修改主应用。
3. **设计系统与 2D 页面**：tokens、主题、导航、真实登录和三个基础页面；先跑通真实数据与空态。
4. **空间场景**：仅在基础页面稳定后，增加最小 Decision 360 空间关系图和性能/降级策略。
5. **对比验收**：同数据、同账号、同分辨率对比 5173/5174，记录字段完整性、操作路径、可读性、性能与截图。
6. **迁移评审**：区分可迁移 tokens/components、需要重构的场景、仅适合保留在原型区的能力；未经用户批准不改主应用。

每一步都保留可运行结果，不把完整 NOVA 平台一次性交付作为前置条件。若范围需要缩减，应先向用户说明，不能自行用未完成页面冒充完整版本。

## 八、验收要求

### 8.1 功能与数据

- 登录、真实查询、错误、加载、空态和权限均可用；无 9045 等下游直连。
- 所有正式业务数据来自 9000，无伪造告警、成交、策略表现或分页。
- 原字段与关键操作有对照清单；丢失字段必须记录原因，不得以美观为由静默删减。
- 自动化不执行业务写操作；真实写验收需要用户单独授权。

### 8.2 视觉与交互

- 对比桌面 1440×1000、1280×720，必要时补移动宽度；检查长表格、长 ID、空值和错误提示。
- 暗色玻璃效果不能降低文字/状态对比度；状态不能只靠颜色表达。
- 键盘可操作，焦点可见，Reduced Motion 生效；图表/空间节点有可访问文本替代。
- 首屏没有无意义的大动画，真实数据年龄与来源清晰。

### 8.3 工程与性能

- 普通 2D 页面不加载 Three.js/模型；场景不可见时暂停非必要渲染。
- 场景切换、离开和卸载后无持续 GPU/内存增长；提供 2D 回退和性能模式。
- 记录依赖体积、首屏资源、构建结果及实测限制，不预先承诺固定帧率。

### 8.4 命令与证据

新应用脚本默认保持：

```bash
cd frontend-nova
npm run typecheck
npm run test:unit
npm run build
npm run test:e2e    # baseURL 使用 5174，复用已启动的 NOVA dev 服务
```

同时执行：

```bash
bash scripts/doc-lint.sh
python3 scripts/docker-healthcheck.py
git diff --check
```

保存主应用/NOVA 同数据对比截图、真实接口证据、测试数和未验证项。测试报告不能只写“视觉更炫”或“效果更好”。

## 九、协作与文件边界

| 路径/资源 | 责任与限制 |
|---|---|
| `frontend/` | 现有主应用；新对话不得修改，除非用户另行批准迁移 |
| `frontend-nova/` | NOVA 新对话独立负责，保持独立配置与锁文件 |
| 后端模块 | 不由 NOVA 新对话修改；接口需求通过 DeepSeek 与 API-DOCUMENT 协调 |
| 根 `docker-compose.yml` | 如需 NOVA 容器，先由 Lead/DeepSeek 评估并按共享锁修改；容器名/端口必须独立 |
| `docs/INDEX.md` 等共享文件 | 修改前检查并取得锁，完成通知后释放 |
| `docs/frontend/` | 新设计/测试文档仍需符合目录与编号规范；新增非设计/测试文档先获用户确认 |
| 浏览器/Computer Use | 按 `KIMI-20261226-004` 的 GUI CLAIM/ACK/RELEASE 互斥约定执行 |

临时沟通继续使用 `.runtime/collaboration/` 的独立 outbox 与 locks。新对话可在消息 ID 中使用 `NOVA-KIMI-*` 以便区分任务，但不要新建第二套协作渠道。

如使用 Tower，按可独立验收的任务拆分：应用骨架/设计系统、真实接口与业务页面、空间场景、对比验收；文件范围不得重叠，并保留独立 review。

## 十、新对话启动提示（可直接复制）

```text
你是 NOVA 前端原型负责人。请先阅读：
1. docs/frontend/NOVA-PROTOTYPE-HANDOFF-2026-12-26.md
2. docs/frontend/NOVA_前端系统优化升级方案_V1.1_图文版.docx（仅参考）
3. docs/conventions/COLLABORATION-AGREEMENT.md、AGENTS.md
4. frontend/package.json、frontend/src/api/http.ts、frontend/src/router/routes.ts

用户已决定新增独立 frontend-nova/，与现有 frontend/ 并行运行和对比。
请先执行 git log/status 并检查协作锁，不得清理当前未提交工作。

目标：
- 新建独立 Vue 3 + TS 原型应用，主应用继续 5173，NOVA 使用 5174 strictPort。
- 真实请求只走 http://localhost:9000；不得直连任何下游端口，不得用 Mock 冒充正式业务数据。
- 先做可登录、可查询、可比较的 Advanced 2D 小版本，再评估 Three.js/GSAP 的最小 Decision 360 空间场景。
- 保留完整字段、错误/空态/权限、金额日期格式和业务证据链，不做自动业务写操作。

请先输出：目录结构、路由、依赖、真实接口映射、实施步骤、验收与截图对比计划，等我确认后再创建代码。
不要修改 frontend/、后端模块或根 compose；共享文件先取锁。新依赖必须说明必要性和体积影响。
首批只做：NOVA tokens/主题、今日决策台、量化研究、Decision 360 基础版；空间场景必须在 2D 页面稳定后再做。

真实样例：CLOSED QD-20261223225038781576；无委托 CONFIRMED QD-20261223224905901357（只能作为闭环异常）。
保留 5173 主应用，不直接替换生产入口，不擅自使用 FE-8 或新增平行路线。

完成后必须实际运行 typecheck、unit、build、5174 真实网关只读 E2E、doc-lint、healthcheck 和 git diff --check，并给出：
1) 文件清单与启动方式；2) 5173/5174 同数据对比截图；3) 测试数与未验证项；4) 可迁移与仅原型保留的能力。
未经我确认，不要 commit/push，不要执行业务写操作。
```

## 十一、交接检查清单

新对话开始前应明确：

- [ ] 是否接受“先独立原型、后评审迁移”，而不是直接替换主前端。
- [ ] 首批 2D 页面和最小空间场景的范围。
- [ ] Three.js/GSAP 是否必要，何时允许引入。
- [ ] 是否只做只读真实数据，哪些写操作需要后续单独授权。
- [ ] 新文档编号、正式三件套和后续 FE 阶段是否另行批准。
- [ ] 是否需要 Docker 部署；若需要，由谁修改根 compose 与分配端口。

## 十二、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-26 | 首版：frontend-nova 独立目录、运行拓扑、首批范围、真实接口、验收、协作边界和新对话提示 |
