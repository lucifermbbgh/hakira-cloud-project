# FE-4 系统与权限字典 — 详细设计

> **文档 ID：** DOC-FE-4-SYSTEM-GOVERNANCE-DETAILED-DESIGN
> **版本：** v1.1 · 2026-12-12
> **状态：** 活跃
> **维护人：** Kimi
> **阶段：** FE-4 · 系统与权限字典
> **阶段状态：** ✅ 已完成
> **关联：** [总体设计](../design/FE-4-SYSTEM-GOVERNANCE-DESIGN.md) · [测试报告](../test/FE-4-SYSTEM-GOVERNANCE-TEST-REPORT.md)

---

## 一、模块结构

- `api/system.ts`：用户、角色、权限、用户角色和当前身份适配。
- `views/system/UsersView.vue`：用户表和角色分配弹窗。
- `views/system/RolesView.vue`：角色表、角色编辑和权限分配弹窗。
- `views/system/DictionariesView.vue`：四类字典 Tab。
- `components/system/`：角色编辑、用户角色和角色权限弹窗及字典表格。

## 二、请求模型

角色写请求使用 `{roleCode,roleName,status,remark}`；权限分配使用 `{permissionIds:number[]}`；用户角色使用 `{roleIds:number[]}`。角色 ID、权限 ID 使用 number，角色 permissionIds 响应 CSV 转数组。创建/编辑、分配和删除后刷新真实列表，失败保留输入。

## 三、用户隐私与降级

用户模型不声明 password。页面不通过插值或展开行显示原始响应。当前 admin 通过 `/rbac/me` 获取 userId 和角色；其他缺 ID 用户显示“用户 ID 未提供，不能分配角色”。

## 四、字典设计

科目展示编码、名称、类别、余额方向；辅助核算展示维度及值；标的展示代码、名称等真实字段；账户展示 ID、名称、现金字段。字典使用现有 dictionary/trade API，不重复创建请求实例。

## 五、测试

单测覆盖 RBAC 适配、请求体、用户字段白名单；E2E 验证真实列表、弹窗打开/取消和敏感文本不存在，不触发角色或权限写操作。

## 六、变更记录

| 版本 | 日期 | 变更 |
|---|---|---|
| v1.0 | 2026-12-12 | 建立系统与权限字典详细设计 |
| v1.1 | 2026-12-12 | 系统管理真实网关验收完成 |
