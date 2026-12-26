# NOVA 前端系统优化升级方案

**项目名称：** NOVA（Next-Generation Enterprise Platform）\
**文档类型：** 前端系统改造与技术架构设计方案\
**版本：** V1.0\
**技术方向：** Vue 3 + TypeScript + Three.js + GSAP\
**建设模式：** 模块化单体架构 + 空间体验引擎\
**核心定位：** 面向下一代企业应用的融合式交互平台

------------------------------------------------------------------------

# 一、项目背景与建设目标

## 1.1 项目背景

传统企业管理系统通常采用以菜单、表格、表单和数据看板为核心的页面组织方式。这类系统具备较好的业务功能承载能力，但在视觉表现、交互体验、空间化信息呈现和动态展示方面存在一定局限。

随着前端技术的发展，现代 Web 应用已经能够通过 2D 高级动效、3D
实时渲染、空间交互和动态信息可视化，构建具有沉浸感和表现力的企业应用。

本次升级希望改变传统中后台系统的页面组织和视觉表达方式，将原有业务系统升级为一个兼具业务效率、视觉表现力和空间交互能力的现代化企业平台。

项目参考方向包括：

-   科幻电影中的未来操作系统。
-   《明日方舟》莱茵生命终端的空间化交互设计。
-   现代高端企业平台的简洁、专业和易用性。
-   数字孪生、空间地图和数据可视化应用。

本项目并非简单更换 UI
主题，而是对前端应用的整体视觉体系、交互方式和工程架构进行系统性升级。

## 1.2 建设目标

建立统一的 NOVA 前端平台，实现以下目标：

1.  **整体视觉升级：**
    对导航、首页、业务页面、详情页、数据页面和系统管理页面进行统一设计。
2.  **空间化交互：** 建立可复用的 3D
    空间体验引擎，使地图、建筑、资源和业务对象具备空间交互能力。
3.  **2D/3D 融合：** 将 2D 信息界面与 3D
    场景结合，兼顾视觉效果和业务操作效率。
4.  **统一设计体系：** 建立主题、颜色、字体、布局、动效和组件规范。
5.  **模块化工程架构：** 将视觉场景、业务模块和底层引擎解耦。
6.  **可持续扩展：**
    支持后续增加地图空间、组织空间、资源空间、数字孪生和其他业务展示场景。
7.  **性能与稳定性：**
    保证系统在普通浏览器环境中稳定运行，避免复杂视觉效果影响业务操作。

## 1.3 核心设计原则

-   视觉表现服务于业务，而不是让业务迁就视觉。
-   2D 为主，3D 按需使用。
-   空间场景与业务逻辑分离。
-   动画效果统一管理，不在页面中随意堆叠。
-   统一设计语言，不强制所有业务页面采用相同布局。
-   优先保证可维护性、可访问性和性能。
-   先建立可复用能力，再扩展具体业务场景。

------------------------------------------------------------------------

# 二、NOVA 产品与视觉体系设计

## 2.1 产品定位

NOVA
是一个融合未来科幻视觉、空间化交互和现代企业应用体验的下一代企业平台。

它不是传统 Vue Admin
系统的视觉换皮，而是由全局控制界面、业务场景、空间体验引擎和业务数据体系共同组成的应用平台。

## 2.2 整体产品结构

采用三层产品结构，并由空间体验引擎提供横向能力支持。

### 第一层：Command Layer（全局控制层）

负责用户在系统中的全局操作。

主要模块：

-   全局导航。
-   用户工作台。
-   全局搜索。
-   快捷命令。
-   消息通知。
-   用户信息。
-   系统运行状态。
-   主题切换。
-   快捷业务入口。

设计要求：采用轻量化、低干扰的科幻操作系统视觉风格，避免传统后台系统中占据大量空间的固定菜单。

### 第二层：Experience Layer（场景体验层）

负责承载不同类型的业务场景。

主要模块：

-   数据驾驶舱。
-   地图空间。
-   业务工作台。
-   流程中心。
-   数据分析中心。
-   资源展示中心。
-   系统管理中心。
-   空间化展示场景。

不同场景允许拥有不同的页面布局和视觉表现，但必须遵循 NOVA 统一设计体系。

### 第三层：Business Layer（业务数据层）

负责实际业务能力和数据操作。

主要内容：

-   用户与组织。
-   业务对象。
-   业务流程。
-   数据查询。
-   业务详情。
-   表格与表单。
-   权限控制。
-   API 服务。
-   文件与资源管理。

业务层不应直接依赖 Three.js 等视觉实现细节。

### 横向能力层：Spatial Experience Engine

负责为 Experience Layer 提供统一的空间交互能力，包括 3D
场景渲染、场景注册与切换、空间对象管理、镜头控制、对象拾取与交互、动画编排、3D/2D
信息联动和模型资源管理。

------------------------------------------------------------------------

# 三、视觉设计规范

## 3.1 三种视觉等级

NOVA 采用分级视觉策略，不要求所有页面都使用复杂 3D。

### Level 1：Advanced 2D

**适用场景：**

-   日常业务管理。
-   数据表格。
-   表单录入。
-   业务详情。
-   用户管理。
-   系统设置。
-   权限管理。

**视觉特征：**

-   高级玻璃拟态。
-   半透明信息面板。
-   清晰的信息层次。
-   精细悬停反馈。
-   轻量级动态效果。
-   高对比度文字和数据。

这是系统的主要视觉形态。

### Level 2：Spatial 2.5D / 3D

**适用场景：**

-   地图展示。
-   城市与区域探索。
-   建筑与地标展示。
-   企业资源分布。
-   组织关系。
-   数据空间可视化。

**视觉特征：**

-   空间对象。
-   镜头缩放与聚焦。
-   3D 对象选择。
-   动态信息面板。
-   对象之间的空间关系。
-   2D 信息与 3D 场景联动。

### Level 3：Immersive 3D

**适用场景：**

-   系统首页重点展示。
-   空间档案终端。
-   数字孪生。
-   企业展示中心。
-   资源展示中心。

**视觉特征：**

-   高精度 3D 场景。
-   空间阵列。
-   透明玻璃材质。
-   镜头运动。
-   复杂动画时间轴。
-   对象展开和空间化信息展示。

此等级用于重点展示，不作为所有业务页面的默认模式。

## 3.2 统一主题系统

建议提供三套基础主题：

**NOVA DARK**

-   深空蓝黑背景。
-   冷色光效。
-   半透明玻璃面板。
-   青蓝色强调色。
-   适合空间展示和数据驾驶舱。

**NOVA LIGHT**

-   未来极简风格。
-   浅色背景。
-   柔和阴影。
-   轻量玻璃质感。
-   适合高频业务操作。

**NOVA NEBULA**

-   紫蓝渐变。
-   动态光晕。
-   更强的空间感。
-   适合沉浸式展示场景。

## 3.3 Design Tokens

建立统一设计变量体系：

-   Color Tokens：颜色。
-   Typography Tokens：字体。
-   Spacing Tokens：间距。
-   Radius Tokens：圆角。
-   Shadow Tokens：阴影。
-   Glass Tokens：玻璃效果。
-   Motion Tokens：动画时间和缓动。
-   Breakpoint Tokens：响应式断点。

示例：

``` scss
:root {
  --bg-primary: #101725;
  --bg-secondary: #19263a;

  --surface-primary: rgba(28, 43, 64, .78);
  --surface-glass: rgba(255, 255, 255, .065);

  --border-subtle: rgba(255, 255, 255, .10);

  --text-primary: #f0f5ff;
  --text-secondary: #a9bdd4;

  --accent-primary: #5d9deb;
  --accent-secondary: #68d8e5;

  --radius-panel: 16px;
  --radius-card: 12px;

  --blur-panel: 18px;

  --duration-fast: 180ms;
  --duration-normal: 320ms;
  --duration-slow: 480ms;
  --duration-scene: 650ms;
}
```

具体颜色、字体和组件尺寸由设计系统统一管理，业务页面不得随意创建重复样式变量。

## 3.4 核心组件

第一阶段建立：

-   GlassPanel：玻璃面板。
-   SpatialNavigation：空间导航。
-   CommandPalette：全局命令面板。
-   DataPanel：数据展示面板。
-   ExpansionDialog：扩散式弹窗。
-   NotificationCenter：消息中心。
-   SpatialToolbar：空间操作工具栏。
-   ObjectInfoPanel：空间对象信息面板。
-   SceneTransition：场景转场。
-   LoadingOverlay：加载状态展示。

------------------------------------------------------------------------

# 四、技术架构设计

## 4.1 技术栈

  技术领域   选型                           作用
  ---------- ------------------------------ ----------------
  前端框架   Vue 3                          页面和组件
  开发语言   TypeScript                     类型安全
  构建工具   Vite                           开发和构建
  3D 引擎    Three.js                       3D 渲染
  动画系统   GSAP                           复杂动画编排
  CSS        SCSS + CSS Variables           主题与样式
  状态管理   Pinia                          全局状态
  数据请求   TanStack Query for Vue         服务端数据缓存
  路由       Vue Router                     页面导航
  UI 基础    Reka UI + 自研组件             业务交互组件
  图表       ECharts                        数据可视化
  API 类型   OpenAPI / openapi-typescript   接口类型管理
  单元测试   Vitest                         逻辑测试
  组件测试   Vue Test Utils                 组件测试
  E2E 测试   Playwright                     端到端测试
  组件文档   Storybook                      设计系统文档

核心空间引擎建议直接使用原生 Three.js。TresJS 可以作为可选的 Vue
集成工具，但不作为核心引擎的强制依赖。

## 4.2 工程架构

采用模块化单体架构，暂不引入微前端。

``` text
src/
├── app/
│   ├── App.vue
│   ├── bootstrap.ts
│   └── router/
│
├── core/
│   ├── auth/
│   ├── permission/
│   ├── api/
│   ├── events/
│   └── config/
│
├── design-system/
│   ├── tokens/
│   ├── themes/
│   ├── components/
│   └── motion/
│
├── shell/
│   ├── CommandBar/
│   ├── GlobalNavigation/
│   ├── Workspace/
│   └── OverlayManager/
│
├── engines/
│   └── spatial/
│       ├── core/
│       ├── scene/
│       ├── camera/
│       ├── interaction/
│       ├── motion/
│       ├── overlay/
│       ├── assets/
│       ├── types/
│       └── composables/
│
├── scenes/
│   ├── dashboard/
│   ├── archive/
│   ├── world-map/
│   ├── resource/
│   └── digital-twin/
│
├── modules/
│   ├── user/
│   ├── organization/
│   ├── building/
│   ├── resource/
│   ├── reports/
│   └── system/
│
├── shared/
├── stores/
├── services/
├── assets/
└── styles/

tests/
├── unit/
├── component/
└── e2e/
```

## 4.3 架构边界

必须明确区分：

-   **engines/spatial：** 负责通用空间能力，不包含具体业务规则。
-   **scenes：** 负责将业务对象组织为具体空间场景。
-   **modules：** 负责业务实体、业务规则和业务操作。
-   **services：** 负责 API 请求和数据转换。

例如建筑场景可以使用空间引擎展示建筑，但建筑名称、状态、负责人和业务详情必须来自业务模块或后端
API。

空间对象与业务对象通过 ID 映射，不直接将完整业务实体绑定到 Three.js
Mesh。

## 4.4 路由设计

Vue Router 管理页面级导航。Spatial Engine 管理页面内部的空间场景切换。

``` ts
{
  path: '/spatial/archive',
  component: () => import('@/scenes/archive/ArchivePage.vue'),
  meta: {
    scene: 'archive',
    layout: 'immersive',
    transition: 'spatial'
  }
}
```

对于地图中的城市、区域、建筑等层级，可以由空间引擎完成内部切换。需要支持浏览器前进后退、分享链接和直接定位时，再同步到路由参数。

------------------------------------------------------------------------

# 五、Spatial Experience Engine 详细设计

## 5.1 建设目标

Spatial Experience Engine 是 NOVA 的核心扩展能力。它将 3D
从一次性的视觉效果转变为可以被多个业务场景重复使用的基础设施。

## 5.2 核心模块

### 01. Scene Manager

场景管理器。

职责：

-   场景注册。
-   场景加载。
-   场景切换。
-   场景生命周期。
-   场景缓存。
-   场景销毁。
-   场景状态恢复。

每个场景实现统一接口：

``` ts
export interface SpatialScene {
  id: string;

  mount(container: HTMLElement): Promise<void>;

  enter(): Promise<void>;

  leave(): Promise<void>;

  update(delta: number): void;

  resize(width: number, height: number): void;

  dispose(): void;
}
```

资源策略分为 Destroy、Cache、Persistent 三种。

### 02. Renderer

负责：

-   Three.js WebGLRenderer。
-   Scene、Camera、Light。
-   材质和环境。
-   渲染循环。
-   窗口尺寸适配。
-   像素比控制。
-   渲染质量控制。

建议共享 Renderer，不为每个场景或 Vue 组件重复创建 WebGLRenderer。

### 03. Interaction

负责：

-   Raycaster 射线拾取。
-   对象悬停。
-   对象点击。
-   对象选择。
-   对象取消选择。
-   对象 ID 与业务 ID 映射。

空间对象接口：

``` ts
export interface SpatialObject {
  objectId: string;
  businessType: string;
  businessId: string;
  name: string;
  position?: [number, number, number];
}
```

### 04. Camera Controller

负责：

-   镜头位置。
-   镜头旋转。
-   镜头缩放。
-   对象聚焦。
-   镜头复位。
-   镜头转场。
-   镜头状态保存。

### 05. Motion Controller

基于 GSAP 建立统一动画编排系统。

预置动画：

-   Scene Enter。
-   Scene Leave。
-   Object Focus。
-   Object Expand。
-   Object Collapse。
-   Data Reveal。
-   Scene Transition。

所有动画必须支持取消、中断和资源清理。

### 06. Overlay Manager

负责 2D 与 3D 的信息联动。

使用 Three.js Canvas 作为 3D 层，Vue DOM 作为信息交互层。

主要组件：

-   SpatialToolbar。
-   ObjectInfoPanel。
-   SpatialTooltip。
-   SpatialMinimap。
-   SpatialAnchor。

支持根据 3D 对象的世界坐标计算屏幕坐标，让 Vue 面板从对象附近展开。

业务详情、表格、按钮、表单和图片使用 Vue DOM，不直接绘制在 3D 纹理上。

### 07. Asset Manager

负责：

-   GLTF/GLB 模型加载。
-   纹理加载。
-   模型缓存。
-   加载进度。
-   资源复用。
-   资源引用计数。
-   场景退出时释放资源。

必要时支持 Draco、KTX2 等资源压缩技术。

## 5.3 引擎初始化接口

建议提供统一入口：

``` ts
const spatialEngine = new SpatialEngine({
  antialias: true,
  maxPixelRatio: 1.5,
  enableShadows: true
});

await spatialEngine.initialize(container);

spatialEngine.registerScene({
  id: 'archive',
  factory: () => new ArchiveScene()
});

spatialEngine.registerScene({
  id: 'world-map',
  factory: () => new WorldMapScene()
});

await spatialEngine.sceneManager.switchTo('archive');
```

业务页面只调用引擎公开接口，不直接操作内部 Renderer、Camera 和 Scene。

## 5.4 2D/3D 联动流程

以用户点击建筑为例：

1.  用户点击建筑。
2.  Three.js Raycaster 检测命中对象。
3.  获取对象的 spatialId。
4.  Spatial Event Bus 发布选择事件。
5.  Pinia 更新当前选中对象。
6.  Three.js 播放对象高亮动画。
7.  Camera Controller 自动聚焦。
8.  业务服务请求建筑详情。
9.  Vue Overlay 展开信息面板。
10. API 返回后更新业务数据。

视觉响应不应等待网络请求。对象高亮和镜头聚焦应即时发生，业务数据异步加载。

## 5.5 Spatial Experience SDK

建议在空间引擎之上提供业务开发接口，避免每个模块直接依赖 Three.js。

``` ts
const building = createSpatialEntity({
  id: 'building-001',
  type: 'building',
  label: '中央档案中心',

  interaction: {
    selectable: true,
    focusOnSelect: true,
    showInfoPanel: true
  }
});
```

业务模块只需订阅对象选择事件：

``` ts
onSpatialObjectSelected((object) => {
  loadBuildingDetail(object.businessId);
});
```

未来可基于同一 SDK 增加：

-   城市地图空间。
-   企业组织空间。
-   建筑与设施空间。
-   资源分布空间。
-   业务流程空间。
-   数据关系空间。
-   生产设备数字孪生。

------------------------------------------------------------------------

# 六、性能与兼容性要求

## 6.1 渲染配置

提供三种渲染模式：

  模式          目标       策略
  ------------- ---------- --------------------------------
  Quality       视觉优先   较高材质质量、适量阴影和后处理
  Balanced      默认模式   控制像素比、阴影和特效数量
  Performance   性能优先   降低渲染负载，关闭非必要效果

帧率目标应通过实际设备测试确认，不作为所有场景的固定保证。

## 6.2 性能优化

必须考虑：

-   使用 requestAnimationFrame。
-   非活动场景暂停渲染。
-   页面不可见时暂停非必要动画。
-   按需加载模型。
-   复用 Geometry 和 Material。
-   控制透明物体叠加数量。
-   控制实时阴影。
-   使用 LOD。
-   大量重复对象使用 InstancedMesh。
-   离开场景时释放 Geometry、Material、Texture。
-   限制设备像素比。
-   使用路由级代码分割和懒加载。
-   提供 Reduced Motion 模式。

## 6.3 兼容性

第一阶段重点验证：

-   macOS Chrome。
-   macOS Safari。
-   Windows Chrome。
-   常见桌面屏幕分辨率。
-   基础移动端浏览和触控操作。

复杂 3D 场景可针对桌面端优先优化，移动端提供简化模式。

------------------------------------------------------------------------

# 七、前后端数据架构

## 7.1 数据流

前端：

Vue 3 → Spatial Engine / Business Modules → API Service

后端：

Java Spring Boot → 业务服务 → MySQL

必要时使用：

-   Redis：缓存和状态数据。
-   WebSocket：实时业务状态。
-   消息队列：异步业务事件。

## 7.2 数据职责

Three.js 只保存空间对象所需的最小标识、位置和渲染状态。

业务详情通过 Java API 获取。

数据库保存：

-   空间对象 ID。
-   业务对象 ID。
-   对象类型。
-   空间坐标。
-   模型资源标识。
-   层级关系。
-   展示配置。

模型文件和纹理资源不应直接作为数据库大字段存储，优先采用文件或对象存储，并在数据库保存资源标识和访问信息。

## 7.3 地图空间数据模型建议

对于世界、城市、区域、建筑等层级，可以采用以下基础数据结构：

``` text
spatial_scene
  id
  scene_code
  scene_name
  scene_type
  parent_scene_id
  config_json

spatial_object
  id
  scene_id
  object_code
  object_name
  object_type
  business_type
  business_id
  parent_object_id
  model_asset_id
  position_x
  position_y
  position_z
  rotation_x
  rotation_y
  rotation_z
  scale_x
  scale_y
  scale_z
  display_config

spatial_asset
  id
  asset_code
  asset_type
  asset_url
  format
  metadata_json
```

具体字段和索引应根据实际业务规模进一步设计。

------------------------------------------------------------------------

# 八、Agent 协同开发方案

## 8.1 分工原则

采用 DeepSeek 与 Kimi 双 Agent 协作，保持同一 GitHub
仓库、同一工作区和统一集成分支，保证前后端和页面联调能够及时进行。

避免两个 Agent 同时修改同一核心文件。

## 8.2 DeepSeek 职责

主要负责工程架构和业务逻辑：

-   工程初始化。
-   目录结构。
-   路由和权限。
-   API Service。
-   Pinia。
-   Spatial Engine 核心架构。
-   Renderer。
-   Scene Manager。
-   Interaction。
-   Camera Controller。
-   Asset Manager。
-   资源释放和性能管理。
-   自动化测试。
-   系统集成。

## 8.3 Kimi 职责

主要负责设计系统和视觉体验：

-   NOVA Design System。
-   主题和 Design Tokens。
-   全局 Shell。
-   全局导航。
-   2D 高级视觉组件。
-   GSAP Motion 系统。
-   Spatial Overlay。
-   Archive Scene。
-   3D 对象表现。
-   场景动画。
-   视觉验收。

## 8.4 任务清单

  编号      任务                        主负责人   协作
  --------- --------------------------- ---------- ----------
  NOVA-01   项目工程结构和基础初始化    DeepSeek   Kimi
  NOVA-02   Design Tokens 与主题系统    Kimi       DeepSeek
  NOVA-03   全局 Shell 和导航           Kimi       DeepSeek
  NOVA-04   路由、权限、API 基础        DeepSeek   Kimi
  SE-01     Spatial Engine 核心架构     DeepSeek   Kimi
  SE-02     Renderer 与 Scene Manager   DeepSeek   Kimi
  SE-03     Interaction 与 Camera       DeepSeek   Kimi
  SE-04     Asset Manager 与性能管理    DeepSeek   Kimi
  SE-05     Motion 动画系统             Kimi       DeepSeek
  SE-06     Spatial Overlay             Kimi       DeepSeek
  SE-07     Archive Scene               Kimi       DeepSeek
  SE-08     World Map Scene             双方协作   双方
  NOVA-05   业务模块迁移                DeepSeek   Kimi
  NOVA-06   集成测试与性能验收          DeepSeek   Kimi

## 8.5 Agent 协作约束

1.  先定义接口，再并行开发。
2.  DeepSeek 先建立 Spatial Engine 核心接口。
3.  Kimi 根据接口实现视觉和场景模块。
4.  接口变更必须先提出变更说明并共同确认。
5.  两个 Agent 不得无协调地同时修改同一个核心文件。
6.  每项任务必须有明确的输入、输出和验收标准。
7.  每项任务完成后提交变更说明。
8.  完成后进行联调和测试，不以代码生成完成作为任务完成标准。

------------------------------------------------------------------------

# 九、实施计划与阶段交付

## 第一阶段：基础架构与设计系统

**目标：** 建立 NOVA 的工程基础和视觉规范。

主要工作：

-   Vue 3 + TypeScript + Vite 初始化。
-   统一目录结构。
-   路由和状态管理。
-   API Service。
-   Design Tokens。
-   Dark / Light / Nebula 主题。
-   全局 Shell。
-   核心 2D 组件。

交付物：

-   NOVA 工程基础版本。
-   设计系统。
-   全局导航。
-   首页基础原型。
-   Storybook 组件文档。

## 第二阶段：Spatial Engine 核心能力

**目标：** 建立可以重复使用的空间引擎。

主要工作：

-   Renderer。
-   Scene Manager。
-   Scene Registry。
-   Interaction。
-   Camera Controller。
-   Motion Controller。
-   Overlay Manager。
-   Asset Manager。
-   生命周期和资源释放。

交付物：

-   Spatial Engine v1.0。
-   场景切换 Demo。
-   3D 对象交互 Demo。
-   2D/3D 信息联动 Demo。

## 第三阶段：空间场景开发

**目标：** 完成首批代表性空间场景。

主要工作：

-   Archive Scene。
-   World Map Scene。
-   对象选择和聚焦。
-   动态信息面板。
-   场景转场。
-   Mock 数据接入。

交付物：

-   NOVA Spatial Prototype v1.0。
-   空间档案终端。
-   地图探索原型。
-   空间对象详情交互。

## 第四阶段：业务系统迁移

**目标：** 将现有业务页面迁移到 NOVA 体系。

主要工作：

-   数据驾驶舱。
-   业务管理。
-   用户和组织管理。
-   业务详情。
-   表格和表单。
-   流程中心。
-   系统管理。
-   权限管理。

交付物：

-   统一 NOVA 视觉体系下的业务模块。
-   统一 API 和权限体系。
-   业务模块与空间场景联动。

## 第五阶段：高级视觉与系统优化

**目标：** 提升整体交互质量和运行稳定性。

主要工作：

-   高级动效。
-   空间镜头优化。
-   模型资源压缩。
-   渲染性能优化。
-   浏览器兼容性测试。
-   内存和 GPU 资源测试。
-   E2E 自动化测试。
-   视觉回归测试。

交付物：

-   NOVA 正式版本。
-   性能测试报告。
-   自动化测试报告。
-   技术文档。
-   Agent 协作和维护规范。

------------------------------------------------------------------------

# 十、验收标准

## 10.1 视觉验收

-   所有页面遵循统一 Design Tokens。
-   三套主题可以正常切换。
-   全局导航和业务页面风格统一。
-   页面动效具有一致的时间和缓动规范。
-   重要业务场景具有明确的视觉层次。
-   3D 场景不影响普通业务页面操作。

## 10.2 空间引擎验收

-   可以独立初始化和销毁引擎。
-   可以注册和切换多个场景。
-   可以点击和选择 3D 对象。
-   可以通过业务 ID 加载真实业务数据。
-   镜头可以聚焦指定对象。
-   对象可以触发信息面板展开。
-   面板可以跟随 3D 对象定位。
-   支持场景离开和资源释放。
-   支持多种渲染配置。

## 10.3 工程验收

-   TypeScript 类型检查通过。
-   ESLint 和 Prettier 检查通过。
-   核心模块具备单元测试。
-   主要业务流程具备 E2E 测试。
-   核心模块具有清晰接口和文档。
-   场景和业务模块不存在不合理的循环依赖。
-   不允许业务页面直接管理底层 WebGL 渲染循环。

## 10.4 性能验收

-   普通业务页面不加载不必要的 3D 资源。
-   非活动场景暂停渲染。
-   场景切换不会导致明显的资源持续增长。
-   模型支持按需加载。
-   页面在目标浏览器和设备上稳定运行。
-   复杂场景能够切换到 Balanced 或 Performance 模式。

具体帧率、内存和加载时间阈值，应在原型完成后根据实际设备和场景复杂度制定。

------------------------------------------------------------------------

# 十一、第一阶段优先交付：NOVA Prototype v1.0

建议不要立即重构全部业务页面。

先建立一个独立、可运行、可展示的 NOVA
原型，验证视觉体系、工程架构和空间引擎的可行性。

原型至少包含以下页面：

1.  启动与登录页面。
2.  NOVA 全局工作台。
3.  数据驾驶舱。
4.  业务管理页面。
5.  Archive 空间档案终端。
6.  World Map 地图空间。
7.  对象详情交互面板。
8.  系统设置页面。

原型必须支持：

-   Dark / Light / Nebula 三种主题。
-   全局导航和场景切换。
-   2D 高级动效。
-   Three.js 3D 场景。
-   GSAP 镜头和对象动画。
-   3D 对象选择。
-   Vue DOM 信息面板。
-   Mock API 数据。
-   基础性能模式。
-   自动化测试。

原型阶段允许使用 Mock 数据，但必须保留后续真实 API 接入所需的接口边界。

------------------------------------------------------------------------

# 十二、最终技术决策

  项目             最终方案
  ---------------- -------------------------------------------------
  产品定位         下一代融合式企业交互平台
  视觉方向         科幻操作系统 + 莱茵生命式空间交互 + 高端企业 UI
  改造范围         全系统
  视觉策略         2D 为主，3D 按场景启用
  前端框架         Vue 3
  开发语言         TypeScript
  构建工具         Vite
  3D 引擎          原生 Three.js
  动画             GSAP
  状态管理         Pinia
  服务端数据缓存   TanStack Query
  UI 体系          Reka UI + NOVA Design System
  图表             ECharts
  工程模式         模块化单体
  空间引擎         独立 Spatial Experience Engine
  数据后端         Java Spring Boot + MySQL
  Agent 协作       DeepSeek + Kimi
  第一阶段交付     NOVA Prototype v1.0

------------------------------------------------------------------------

# 十三、项目实施建议

本项目最重要的不是一次性制作出多少炫酷页面，而是建立一套能够长期扩展的前端平台能力。

建议严格按照以下顺序推进：

**第一步：建立工程和设计规范。**

先让两个 Agent 对项目目录、组件规范、主题体系、API
规范和协作边界达成一致。

**第二步：建立 Spatial Engine 核心接口。**

先完成 Renderer、Scene Manager、Interaction、Camera 和 Asset Manager
的基本能力。

**第三步：完成第一个高质量空间场景。**

以 Archive Scene 为代表，验证 3D 对象、镜头、GSAP 动画和 Vue DOM Overlay
的完整联动。

**第四步：完成第二个空间场景。**

通过 World Map Scene
验证引擎能否支持不同类型的空间业务，而不是只适用于单一档案终端。

**第五步：迁移和改造业务系统。**

将成熟的设计系统和空间引擎逐步推广到原有业务模块。

最终目标是让 NOVA
成为一个统一的企业前端平台：普通业务操作保持高效、清晰和专业，重要业务场景具备空间化交互能力，重点展示页面拥有沉浸式视觉体验。

**NOVA
的核心不是让企业系统看起来像游戏，而是让企业业务拥有更丰富、更直观、更自然的数字化表达方式。**
