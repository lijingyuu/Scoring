-- V34: AI 建赛复核页人工录入字段（manualFields）元数据列
-- 只加列，不改不删：draft_json 继续存"生效草稿"（人工值已按 {value, confidence, evidence:[]} 写入），
-- 本列单独存 { "<canonical path>": { value, original } } —— 哪些字段是人工录入的、首次编辑前是什么。
-- 用途：详情接口单独回显 manualFields；提交时据此让人工字段免"置信配对 + evidence 锚定"，
--       并把该字段编辑前的 evidence 继续借给未改动的子字段（如姓名改人工后，号码仍能沿用原出处）。
-- 兼容：NULL / 空即"无人工字段"，V33 之前写入的历史草稿行为不变。
ALTER TABLE `tournament_import_draft`
  ADD COLUMN `manual_fields_json` MEDIUMTEXT DEFAULT NULL
    COMMENT '人工录入字段元数据 JSON：{ "<canonical path>": { value, original } }' AFTER `draft_json`;
