-- 新会话以到期时间减 75 秒计算最后操作时间，保留微秒以免提前释放。
ALTER TABLE match_record
  MODIFY COLUMN lock_expire_time DATETIME(6) DEFAULT NULL,
  ADD COLUMN lock_session_version VARCHAR(36) DEFAULT NULL,
  ADD COLUMN lock_activity_seq BIGINT DEFAULT NULL;
