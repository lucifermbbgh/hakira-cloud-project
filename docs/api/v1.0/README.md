# API 契约快照 v1.0

> **文档 ID：** DOC-API-SNAPSHOT-1.0
> **版本：** v1.0 · 2026-12-08
> **状态：** 已冻结
> **来源：** 网关 `http://localhost:9000/docs/{auth|entry|stock|trade}/v3/api-docs`

---

## 1. 这是什么

- `v1.0` 是 **2026-12-08 会计域交接基线**，不是 URL 路径版本（当前接口仍无 `/v1` 前缀）；
- 目录内 JSON 是四个服务的 OpenAPI 快照，供前端生成类型、对比契约变化；
- 前端以快照为契约，不跟随每次后端提交改动。

## 2. 文件

| 文件 | 服务 | 路径数 |
|------|------|--------|
| `auth.json` | auth（认证/RBAC） | 10 |
| `entry.json` | entry（会计/审计） | 56 |
| `stock.json` | stock（库存） | 7 |
| `trade.json` | trade（交易） | 9 |

## 3. 冻结规则

1. 已有字段/语义**不改**；只允许新增接口/字段；
2. 破坏性变更必须升 `v1.1`，并在下一个闸门统一交接；
3. 不删除/修改旧快照；历史快照保留用于对比；
4. 前端类型从快照生成，后端接口变更后重新导出并对比。

## 4. 重新生成

```bash
for s in auth entry stock trade; do
  curl -s http://localhost:9000/docs/$s/v3/api-docs -o docs/api/v1.0/$s.json
done
```

## 5. 变更记录

| 版本 | 日期 | 变更 |
|------|------|------|
| v1.0 | 2026-12-08 | 会计域 + RBAC + 审计 + 库存 + 交易查询接口快照 |
