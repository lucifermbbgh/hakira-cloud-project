-- ============================================================
-- PHASE-22 前置：RBAC（角色/权限/用户角色）
-- 目标库：hakira_auth（共享认证库）
-- 幂等：可重复执行
-- ============================================================
USE hakira_auth;

CREATE TABLE IF NOT EXISTS `sys_role` (
  `id`          bigint       NOT NULL AUTO_INCREMENT,
  `role_code`   varchar(50)  NOT NULL COMMENT '角色编码',
  `role_name`   varchar(50)  NOT NULL COMMENT '角色名称',
  `status`      tinyint      NOT NULL DEFAULT 1 COMMENT '1=启用 0=禁用',
  `remark`      varchar(200) NULL,
  `create_time` datetime     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_role_code` (`role_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色';

CREATE TABLE IF NOT EXISTS `sys_permission` (
  `id`          bigint       NOT NULL AUTO_INCREMENT,
  `perm_code`   varchar(50)  NOT NULL COMMENT '权限编码',
  `perm_name`   varchar(50)  NOT NULL COMMENT '权限名称',
  `perm_type`   varchar(10)  NOT NULL DEFAULT 'BUTTON' COMMENT 'MENU/BUTTON/API',
  `parent_code` varchar(50)  NULL COMMENT '父权限编码',
  `path`        varchar(200) NULL COMMENT '前端路由',
  `sort`        int          NOT NULL DEFAULT 0,
  `status`      tinyint      NOT NULL DEFAULT 1,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_perm_code` (`perm_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='权限';

CREATE TABLE IF NOT EXISTS `sys_user_role` (
  `user_id` bigint NOT NULL,
  `role_id` bigint NOT NULL,
  PRIMARY KEY (`user_id`, `role_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户-角色';

CREATE TABLE IF NOT EXISTS `sys_role_permission` (
  `role_id`       bigint NOT NULL,
  `permission_id` bigint NOT NULL,
  PRIMARY KEY (`role_id`, `permission_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='角色-权限';

INSERT INTO `sys_role` (`role_code`, `role_name`, `status`, `remark`) VALUES
 ('ADMIN','管理员',1,'全部权限'),
 ('TRADER','交易员',1,'交易与凭证录入'),
 ('AUDITOR','审计员',1,'审计与凭证查询'),
 ('VIEWER','只读',1,'只读查看')
ON DUPLICATE KEY UPDATE `role_name`=VALUES(`role_name`), `status`=VALUES(`status`);

INSERT INTO `sys_permission` (`perm_code`, `perm_name`, `perm_type`, `parent_code`, `path`, `sort`) VALUES
 ('MENU_DASHBOARD','驾驶舱','MENU',NULL,'/dashboard',1),
 ('MENU_TRADE','交易','MENU',NULL,'/trade',2),
 ('MENU_ACCOUNTING','会计','MENU',NULL,'/accounting',3),
 ('MENU_AUDIT','审计','MENU',NULL,'/audit',4),
 ('MENU_SYSTEM','系统','MENU',NULL,'/system',5),
 ('TRADE_VIEW','交易查询','BUTTON','MENU_TRADE',NULL,1),
 ('TRADE_BOOK','交易记账','BUTTON','MENU_TRADE',NULL,2),
 ('TRADE_RECONCILE','交易对账','BUTTON','MENU_TRADE',NULL,3),
 ('ENTRY_VIEW','凭证查询','BUTTON','MENU_ACCOUNTING',NULL,1),
 ('ENTRY_POST','凭证录入','BUTTON','MENU_ACCOUNTING',NULL,2),
 ('ENTRY_AUDIT','凭证审核','BUTTON','MENU_ACCOUNTING',NULL,3),
 ('ENTRY_REVERSE','凭证冲销','BUTTON','MENU_ACCOUNTING',NULL,4),
 ('REPORT_VIEW','报表查看','BUTTON','MENU_ACCOUNTING',NULL,5),
 ('DICT_VIEW','字典查看','BUTTON','MENU_ACCOUNTING',NULL,6),
 ('AUDIT_VIEW','审计查询','BUTTON','MENU_AUDIT',NULL,1),
 ('AUDIT_RUN','审计跑批','BUTTON','MENU_AUDIT',NULL,2),
 ('AUDIT_ACK','审计处置','BUTTON','MENU_AUDIT',NULL,3),
 ('USER_VIEW','用户查看','BUTTON','MENU_SYSTEM',NULL,1),
 ('USER_MANAGE','用户管理','BUTTON','MENU_SYSTEM',NULL,2),
 ('ROLE_MANAGE','角色管理','BUTTON','MENU_SYSTEM',NULL,3)
ON DUPLICATE KEY UPDATE `perm_name`=VALUES(`perm_name`), `perm_type`=VALUES(`perm_type`),
 `parent_code`=VALUES(`parent_code`), `path`=VALUES(`path`), `sort`=VALUES(`sort`);

-- 管理员：全部权限
INSERT IGNORE INTO `sys_role_permission` (`role_id`, `permission_id`)
SELECT r.id, p.id FROM `sys_role` r CROSS JOIN `sys_permission` p WHERE r.role_code='ADMIN';

-- 交易员
INSERT IGNORE INTO `sys_role_permission` (`role_id`, `permission_id`)
SELECT r.id, p.id FROM `sys_role` r JOIN `sys_permission` p
  ON p.perm_code IN ('MENU_DASHBOARD','MENU_TRADE','TRADE_VIEW','TRADE_BOOK','TRADE_RECONCILE',
                     'MENU_ACCOUNTING','ENTRY_VIEW','ENTRY_POST','REPORT_VIEW','DICT_VIEW')
WHERE r.role_code='TRADER';

-- 审计员
INSERT IGNORE INTO `sys_role_permission` (`role_id`, `permission_id`)
SELECT r.id, p.id FROM `sys_role` r JOIN `sys_permission` p
  ON p.perm_code IN ('MENU_DASHBOARD','MENU_AUDIT','AUDIT_VIEW','AUDIT_RUN','AUDIT_ACK',
                     'MENU_ACCOUNTING','ENTRY_VIEW','REPORT_VIEW','DICT_VIEW')
WHERE r.role_code='AUDITOR';

-- 只读
INSERT IGNORE INTO `sys_role_permission` (`role_id`, `permission_id`)
SELECT r.id, p.id FROM `sys_role` r JOIN `sys_permission` p
  ON p.perm_code IN ('MENU_DASHBOARD','MENU_TRADE','TRADE_VIEW','MENU_ACCOUNTING',
                     'ENTRY_VIEW','REPORT_VIEW','DICT_VIEW')
WHERE r.role_code='VIEWER';

-- admin 绑定 ADMIN 角色
INSERT IGNORE INTO `sys_user_role` (`user_id`, `role_id`)
SELECT u.ID, r.id FROM `hakira_user` u JOIN `sys_role` r ON r.role_code='ADMIN'
WHERE u.USERNAME='admin';
