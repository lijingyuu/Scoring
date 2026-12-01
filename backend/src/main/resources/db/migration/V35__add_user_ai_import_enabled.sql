-- V35: AI 一键建赛使用资格（账号维度开关）
-- 目的：AI 秩序册解析要调用外部 LLM，按账号控制谁能用；默认全员关闭（DEFAULT 0），
--       资格的授予 / 取消规则（人工开通、会员、有效期等）后续再定，本列先只承载"有无资格"这一事实。
-- 只加列，不改不删：存量用户全部为 0（无资格），新注册用户沿用列默认值同样无资格。
-- 判定入口统一在 AiImportAccessService，后续换规则（如有效期、按次配额）不必改表也只需改该服务。
ALTER TABLE `app_user`
  ADD COLUMN `ai_import_enabled` TINYINT(1) NOT NULL DEFAULT 0
    COMMENT '是否拥有 AI 一键建赛使用资格：1 有 / 0 无（默认）' AFTER `profile_completed`;
