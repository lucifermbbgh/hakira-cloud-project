-- ============================================================
-- PHASE3-03（B1）实时告警 RBAC 权限（目标库 hakira_auth，手工执行，不入 db-init）
--   ALERT_VIEW         查看实时风险与交易复核（告警/摘要/详情/证据/规则/eval-skips）
--   ALERT_DISPOSE      实时告警处置（确认/认领/分派/开始/评论/升级/请求复核/请求关闭/抑制等）
--   ALERT_CLOSE_REVIEW 高等级告警关闭复核（REVIEW_CLOSE，复核人须为另一用户）
--   RISK_OVERRIDE      覆盖风控（独立权限：OVERRIDDEN 与 HIGH/CRITICAL 抑制）
-- 执行：docker exec -i hakira_ledger_mysql mysql -uroot -proot < file/phase41_realtime_alert_rbac.sql
-- 执行后需重新登录刷新角色权限。
-- ============================================================
USE hakira_auth;

INSERT INTO sys_permission (perm_code, perm_name, perm_type, parent_code, sort, status) VALUES
 ('ALERT_VIEW',          '实时风险与交易复核查看', 'BUTTON', NULL, 9,  1),
 ('ALERT_DISPOSE',       '实时告警处置',             'BUTTON', NULL, 10, 1),
 ('ALERT_CLOSE_REVIEW',  '高等级告警关闭复核',       'BUTTON', NULL, 11, 1),
 ('RISK_OVERRIDE',       '覆盖风控（独立权限）',     'BUTTON', NULL, 12, 1)
ON DUPLICATE KEY UPDATE perm_name=VALUES(perm_name), perm_type=VALUES(perm_type), status=1;

-- ADMIN：全部四个
INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r JOIN sys_permission p
  ON p.perm_code IN ('ALERT_VIEW','ALERT_DISPOSE','ALERT_CLOSE_REVIEW','RISK_OVERRIDE')
WHERE r.role_code = 'ADMIN';

-- AUDITOR：查看 + 处置 + 复核（不含覆盖风控）
INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r JOIN sys_permission p
  ON p.perm_code IN ('ALERT_VIEW','ALERT_DISPOSE','ALERT_CLOSE_REVIEW')
WHERE r.role_code = 'AUDITOR';

-- TRADER：只读查看
INSERT IGNORE INTO sys_role_permission (role_id, permission_id)
SELECT r.id, p.id FROM sys_role r JOIN sys_permission p
  ON p.perm_code = 'ALERT_VIEW'
WHERE r.role_code = 'TRADER';
