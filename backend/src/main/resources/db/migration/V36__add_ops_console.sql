-- V36: 平台运维后台（/ops）—— 管理员 / 操作审计 / 删除快照 三表 + AI 资格元数据列
-- 鉴权与 app_user 完全解耦（实施方案 D1 方案 B）：独立表、独立 JWT 密钥、独立拦截器，
-- 现有用户登录链路零改动；撤销/改密靠 token_version 即时生效（拦截器每次回查本表）。
-- 首个管理员不写进迁移（避免哈希入库）：启动时若本表为空且配置了 OPS_INIT_USERNAME/OPS_INIT_PASSWORD
-- 则自动创建一行，之后这两个环境变量可删除。
-- 只加不改不删；schema-h2.sql 需同步（CI 不跑 Flyway）。

CREATE TABLE `ops_admin` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `username` VARCHAR(32) NOT NULL COMMENT '管理员用户名（小写字母/数字/下划线）',
  `password_hash` VARCHAR(255) NOT NULL COMMENT 'BCrypt',
  `token_version` INT NOT NULL DEFAULT 0 COMMENT '改密/登出时 +1，旧 token 立即失效',
  `enabled` TINYINT(1) NOT NULL DEFAULT 1 COMMENT '0 停用：拦截器回查时拒绝',
  `last_login_time` DATETIME DEFAULT NULL,
  `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_ops_admin_username` (`username`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='运维后台管理员（与 app_user 解耦）';

CREATE TABLE `ops_audit_log` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `admin_username` VARCHAR(32) NOT NULL,
  `action` VARCHAR(64) NOT NULL COMMENT 'auth.login / user.ai_import.set / tournament.archive / tournament.delete / tournament.restore / match.reset …',
  `target_type` VARCHAR(32) DEFAULT NULL COMMENT 'USER / TOURNAMENT / MATCH / …',
  `target_id` VARCHAR(64) DEFAULT NULL,
  `summary_json` MEDIUMTEXT DEFAULT NULL COMMENT '变更摘要（before/after 关键字段；不含口令哈希、票据）',
  `snapshot_path` VARCHAR(255) DEFAULT NULL COMMENT '删除类操作对应的快照文件',
  `result` VARCHAR(16) NOT NULL DEFAULT 'OK' COMMENT 'OK / FAILED',
  `client_ip` VARCHAR(64) DEFAULT NULL,
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  KEY `idx_audit_created` (`created_at`),
  KEY `idx_audit_target` (`target_type`, `target_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='运维操作审计';

CREATE TABLE `ops_delete_snapshot` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `target_type` VARCHAR(32) NOT NULL COMMENT '目前仅 TOURNAMENT',
  `target_id` VARCHAR(32) NOT NULL,
  `display_name` VARCHAR(128) DEFAULT NULL COMMENT '删除时的展示名（赛事名）',
  `row_count` INT NOT NULL COMMENT '快照内总行数',
  `file_path` VARCHAR(255) NOT NULL COMMENT 'gzip JSON 快照路径',
  `file_sha256` VARCHAR(64) DEFAULT NULL,
  `status` VARCHAR(16) NOT NULL DEFAULT 'DELETED' COMMENT 'DELETED 已删除可恢复 / RESTORED 已恢复',
  `created_by` VARCHAR(32) NOT NULL COMMENT '执行删除的管理员',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `restored_at` DATETIME DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `idx_snapshot_target` (`target_type`, `target_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='运维删除快照索引（回收站）';

-- AI 一键建赛资格元数据（开关列 ai_import_enabled 已在 V35）：到期时间是会员制最常见维度，
-- 现在加列避免二次迁移；NULL = 长期有效。判定仍在 AiImportAccessService。
ALTER TABLE `app_user`
  ADD COLUMN `ai_import_granted_at` DATETIME DEFAULT NULL COMMENT '最近一次开通资格的时间' AFTER `ai_import_enabled`,
  ADD COLUMN `ai_import_expires_at` DATETIME DEFAULT NULL COMMENT '资格到期时间；NULL = 长期有效' AFTER `ai_import_granted_at`,
  ADD COLUMN `ai_import_note` VARCHAR(255) DEFAULT NULL COMMENT '运维备注（为何开通/取消）' AFTER `ai_import_expires_at`;
