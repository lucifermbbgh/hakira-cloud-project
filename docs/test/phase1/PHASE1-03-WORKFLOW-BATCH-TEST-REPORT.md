# hakira-cloud-project — PHASE1-03 审批流与批处理测试报告

> **阶段：** PHASE1-03 · 审批流与批处理
> **状态：** ✅ 后端单级审批 + 批处理通过（2026-12-10）；多级/会签二期

---

## 一、测试范围

| 测试项 | 内容 |
|--------|------|
| Flowable 审批 | 发起、待办、通过、驳回、回调 entry |
| 状态机兼容 | workflow.enabled=false 时本地状态机 |
| 批处理 | 手动对账、规则结果 |
| 构建 | workflow/entry/task 编译与启动 |

## 二、测试环境

| 项目 | 值 |
|------|-----|
| 系统 | macOS + Docker MySQL/Nacos |
| JDK | OpenJDK 21 |
| workflow | 8085，MySQL hakira_workflow，Nacos 注册 |
| entry | 9020，workflow.enabled=true / false 两轮 |
| gateway | 9000 |

## 三、测试用例与结果

| 用例 | 预期 | 结果 |
|------|------|------|
| 草稿提交审批 | DRAFT → PENDING，返回流程实例 ID | ✅ |
| 查询待办任务 | 返回 entryId 对应的主管审批任务 | ✅ |
| 审批通过 | PENDING → POSTED，回调落库 | ✅ |
| 审批驳回 | PENDING → DRAFT，回调落库 | ✅ |
| 关闭 Flowable 开关 | DRAFT → PENDING → POSTED 走本地状态机 | ✅ |
| 对账手动触发 | 4 条规则，返回 runId/hitCount | ✅ |
| 重复跑批 | 结果表追加，不修改凭证 | ✅ |
| 服务启动 | workflow/entry/task 正常注册 | ✅ |

## 四、问题与处理

| 问题 | 根因 | 处理 | 结果 |
|------|------|------|------|
| workflow 待办 500 | RequestParam/PathVariable 未显式命名，编译未保留参数名 | 显式写 value | ✅ |
| entry 启动 Feign 契约异常 | Spring Cloud 版本下 Method 未识别 HTTP 注解 | 改为可配置 URL 的 RestTemplate 客户端 | ✅ |
| 增量 fat jar Tomcat 类缺失 | 增量 repackage 残留 | clean package + 重启 | ✅ |

## 五、结论

PHASE1-03 后端单级 Flowable 审批已接入 entry：提交→PENDING、通过→POSTED、驳回→DRAFT，回调幂等；workflow.enabled=false 可回退本地状态机。批处理对账 4 条规则已验证。多级审批/会签/加签放二期。
