-- 旧协议单独记录业务活动，不用心跳续租时间推断操作时间。
ALTER TABLE match_record
  ADD COLUMN legacy_activity_at DATETIME(6) DEFAULT NULL,
  ADD COLUMN lock_release_by VARCHAR(32) DEFAULT NULL,
  ADD COLUMN lineup_pending_game INT DEFAULT NULL;
