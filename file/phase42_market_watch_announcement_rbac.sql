-- ============================================================
-- PHASE3-04（B2）持仓/关注行情与官方公告事件中心 RBAC（目标库 hakira_auth，手工执行，不入 db-init）
--   WATCHLIST_MANAGE   持仓/关注列表与阈值维护（PUT/DELETE /quant/market/watchlist）
--   ANNOUNCEMENT_REVIEW 官方公告事件复核（POST .../review-actions）
-- 读 /quant/market/** 复用 ALERT_VIEW；market 告警处置复用 B1 四权限。
-- 执行：docker exec -i hakira_ledger_mysql mysql -uroot -proot < file/phase42_market_watch_announcement_rbac.sql
-- ============================================================
USE hakira_auth;

INSERT INTO sys_permission (perm_code, perm_name, perm_type, parent_code, sort, status) VALUES
 ('WATCHLIST_MANAGE',    '持仓/关注列表与阈值维护', 'BUTTON', NULL, 13, 1),
 ('ANNOUNCEMENT_REVIEW', '官方公告事件复核',         'BUTTON', NULL, 14, 1)
ON DUPLICATE KEY UPDATE perm_name=VALUES(perm_name), perm_type=VALUES(perm_type), status=1;

-- ADMIN：两个新权限
INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r JOIN sys_permission p
  ON p.perm_code IN ('WATCHLIST_MANAGE','ANNOUNCEMENT_REVIEW')
WHERE r.role_code = 'ADMIN';

-- AUDITOR：两个新权限
INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r JOIN sys_permission p
  ON p.perm_code IN ('WATCHLIST_MANAGE','ANNOUNCEMENT_REVIEW')
WHERE r.role_code = 'AUDITOR';

-- TRADER：不授予（只读，ALERT_VIEW 在 phase41 已授予）
