-- V33: AI 秩序册一键建赛 —— 导入任务 / 中间草稿 / 规则映射失败记录三表（实施方案 §7）
-- 链路：job(一次上传解析) -> draft(复核页中间 Schema JSON，过期 +7 天) -> mapping_failure(需人工处理的组别规则映射)
-- 原则：只加不改不删，一次性写入全部 DDL（Flyway checksum 校验要求首版即完整）；
--       文件本体不落库，存本地 data/import/ 由草稿过期定时任务物理删除（§7 合规）。
-- 风格对齐说明：user_id 与 app_user.id(字符串雪花) 同型 VARCHAR(32)，不用 BIGINT；
--       时间列沿用项目 create/update 时间列默认值策略（DEFAULT CURRENT_TIMESTAMP / ON UPDATE）。

CREATE TABLE `tournament_import_job` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `user_id` VARCHAR(32) NOT NULL COMMENT '发起导入的用户，同 app_user.id',
  `status` VARCHAR(32) NOT NULL COMMENT '任务状态：PENDING待解析/PARSING解析中/COMPLETED已产出草稿/FAILED失败(含 QUOTA)',
  `doc_type` VARCHAR(16) NOT NULL COMMENT '文档类型：XLSX/PDF',
  `file_name` VARCHAR(255) DEFAULT NULL COMMENT '原始文件名（仅展示与排障，不落文件内容）',
  `file_hash` VARCHAR(128) DEFAULT NULL COMMENT '文件内容哈希（SHA-256 hex），用于重复上传识别',
  `page_count` INT DEFAULT NULL COMMENT '页数（PDF/XLSX 折算），配额上限 60',
  `error_code` VARCHAR(64) DEFAULT NULL COMMENT '失败原因码，如 QUOTA/PARSE_FAILED/LLM_TIMEOUT',
  `model_gl` VARCHAR(64) DEFAULT NULL COMMENT '主解析模型标识（GLM），prompt_version 一起锁定可复现性',
  `model_ds` VARCHAR(64) DEFAULT NULL COMMENT '交叉模型标识（DeepSeek），扫描页不交叉时为 NULL',
  `prompt_version` VARCHAR(32) DEFAULT NULL COMMENT '提示词版本（§6 提示词版本化）',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'create time',
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT 'update time',
  PRIMARY KEY (`id`),
  KEY `idx_job_user_created` (`user_id`, `created_at`),
  KEY `idx_job_file_hash` (`file_hash`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 秩序册导入任务';

CREATE TABLE `tournament_import_draft` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `job_id` BIGINT NOT NULL COMMENT '来源导入任务 id',
  `user_id` VARCHAR(32) NOT NULL COMMENT '归属用户，同 app_user.id',
  `schema_version` INT NOT NULL COMMENT '中间 Schema 版本（§4 v1 起步）',
  `draft_json` MEDIUMTEXT NOT NULL COMMENT '中间 Schema JSON 全量（复核页增量保存覆盖）',
  `status` VARCHAR(16) NOT NULL COMMENT '草稿状态：EDITING编辑中/SUBMITTED已提交建赛/EXPIRED已过期',
  `submitted_tournament_id` VARCHAR(64) DEFAULT NULL COMMENT 'submit 后创建的赛事 id（tournament.id 同型）',
  `expires_at` DATETIME NOT NULL COMMENT '过期时间（创建 +7 天），到期定时任务删文件+置 EXPIRED',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'create time',
  `updated_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT 'update time',
  PRIMARY KEY (`id`),
  KEY `idx_job` (`job_id`),
  KEY `idx_user` (`user_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 导入中间草稿（复核页）';

CREATE TABLE `tournament_import_mapping_failure` (
  `id` BIGINT NOT NULL AUTO_INCREMENT,
  `draft_id` BIGINT NOT NULL COMMENT '所属草稿 id',
  `division_name` VARCHAR(64) DEFAULT NULL COMMENT '映射失败涉及的组别名（LLM 原文截取）',
  `raw_rule_text` TEXT COMMENT '规则原文片段（人工补录依据）',
  `nearest_suggestion` VARCHAR(255) DEFAULT NULL COMMENT '最近可映射建议（供复核页一键采纳）',
  `resolution` VARCHAR(16) NOT NULL DEFAULT 'PENDING' COMMENT '人工处理状态：PENDING待处理/MAPPED已映射/MANUAL手录/REJECTED弃用',
  `created_at` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT 'create time',
  PRIMARY KEY (`id`),
  KEY `idx_draft` (`draft_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='AI 导入规则映射失败记录';
