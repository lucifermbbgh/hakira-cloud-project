-- ============================================================
-- PHASE2-18 量化研究域 RBAC 权限（目标库 hakira_auth，共享认证库，手工执行）
--   QUANT_VIEW：查看量化指标/规则/结果（预留）
--   QUANT_MANAGE：新建/修改/运行规则、计算指标
-- ============================================================
USE hakira_auth;

INSERT INTO sys_permission (perm_code, perm_name, perm_type, parent_code, sort, status) VALUES
 ('QUANT_VIEW', '量化研究查看', 'BUTTON', NULL, 7, 1),
 ('QUANT_MANAGE', '量化规则配置与运行', 'BUTTON', NULL, 8, 1)
ON DUPLICATE KEY UPDATE perm_name=VALUES(perm_name), perm_type=VALUES(perm_type), status=1;

INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r JOIN sys_permission p
  ON p.perm_code IN ('QUANT_VIEW', 'QUANT_MANAGE')
WHERE r.role_code = 'ADMIN';
