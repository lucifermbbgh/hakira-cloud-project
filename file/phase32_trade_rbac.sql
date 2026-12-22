-- ============================================================
-- PHASE2-14 交易操作 RBAC 权限（目标库：hakira_auth，共享认证库；与 phase22_rbac.sql 同口径）
-- 不并入 db-init（认证库不在 ledger db-init 处理）；手工执行或按 auth 初始化脚本顺序执行
-- ============================================================
USE hakira_auth;

INSERT INTO sys_permission (perm_code, perm_name, perm_type, parent_code, sort, status)
VALUES ('TRADE_ORDER', '交易委托操作', 'BUTTON', 'MENU_TRADE', 4, 1),
       ('TRADE_ACCOUNT', '交易账户开户', 'BUTTON', 'MENU_TRADE', 5, 1),
       ('TRADE_STRATEGY', '策略结果发布', 'BUTTON', 'MENU_TRADE', 6, 1)
ON DUPLICATE KEY UPDATE perm_name=VALUES(perm_name), perm_type=VALUES(perm_type), parent_code=VALUES(parent_code), status=1;

-- ADMIN：交易操作权限全给；TRADER：只给委托操作（TRADE_ORDER）
INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r JOIN sys_permission p
  ON p.perm_code IN ('TRADE_ORDER', 'TRADE_ACCOUNT', 'TRADE_STRATEGY')
WHERE r.role_code = 'ADMIN';

INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r JOIN sys_permission p ON p.perm_code = 'TRADE_ORDER'
WHERE r.role_code = 'TRADER';
