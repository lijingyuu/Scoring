 DROP TABLE IF EXISTS tournament_division;
DROP TABLE IF EXISTS match_report_meta;
DROP TABLE IF EXISTS global_theme_config;
DROP TABLE IF EXISTS match_theme_config;
DROP TABLE IF EXISTS match_lineup_config;
DROP TABLE IF EXISTS tournament_custom_item;
DROP TABLE IF EXISTS team_match_item;
DROP TABLE IF EXISTS match_record;
DROP TABLE IF EXISTS tournament_referee_grant;
DROP TABLE IF EXISTS tournament_referee_config;
DROP TABLE IF EXISTS tournament_team_member;
DROP TABLE IF EXISTS tournament_ranking_config;
DROP TABLE IF EXISTS tournament_qualification_override;
DROP TABLE IF EXISTS tournament_round_rule;
DROP TABLE IF EXISTS player;
DROP TABLE IF EXISTS tournament_favorite;
DROP TABLE IF EXISTS app_user;
DROP TABLE IF EXISTS web_login_session;
DROP TABLE IF EXISTS tournament;

CREATE TABLE tournament (
  id VARCHAR(32) NOT NULL,
  name VARCHAR(128) NOT NULL,
  location VARCHAR(255),
  status TINYINT NOT NULL DEFAULT 0,
  sport_type TINYINT NOT NULL DEFAULT 0,
  participant_type TINYINT NOT NULL DEFAULT 0,
  team_match_template TINYINT NOT NULL DEFAULT 0,
  tournament_type TINYINT NOT NULL DEFAULT 0,
  group_size INT,
  knockout_slots INT,
  knockout_rounds INT,
  qualifiers_per_group INT,
  current_stage TINYINT NOT NULL DEFAULT 1,
  knockout_generated BOOLEAN NOT NULL DEFAULT TRUE,
  best_of INT NOT NULL DEFAULT 3,
  games_to_win INT NOT NULL DEFAULT 2,
  points_to_win INT NOT NULL DEFAULT 21,
  deciding_points_to_win INT,
  enable_deuce BOOLEAN NOT NULL DEFAULT TRUE,
  cap_point INT NOT NULL DEFAULT 30,
  -- 镜像占位列：正常流程以 tournament_division 为权威，仅 MatchRuleConfig.fromTournament 在组别数据缺失的异常兑底路径读取
  force_full_games BOOLEAN,
  round_robin_rounds TINYINT NOT NULL DEFAULT 1,
  round_rule_enabled BOOLEAN NOT NULL DEFAULT FALSE,
  third_place_enabled BOOLEAN NOT NULL DEFAULT FALSE,
  third_place_best_of INT,
  third_place_games_to_win INT,
  third_place_points_to_win INT,
  third_place_deciding_points_to_win INT,
  third_place_enable_deuce BOOLEAN,
  third_place_cap_point INT,
  creator_user_id VARCHAR(32) NOT NULL,
  favorite_count INT NOT NULL DEFAULT 0,
  archived BOOLEAN NOT NULL DEFAULT FALSE,
  create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
);
CREATE INDEX idx_tournament_creator_archived ON tournament (creator_user_id, archived);

CREATE TABLE app_user (
  id VARCHAR(32) NOT NULL,
  openid VARCHAR(64),
  username VARCHAR(64),
  password_hash VARCHAR(255),
  nickname VARCHAR(64),
  avatar_url VARCHAR(512),
  profile_completed BOOLEAN NOT NULL DEFAULT FALSE,
  ai_import_enabled BOOLEAN NOT NULL DEFAULT FALSE,
  ai_import_granted_at TIMESTAMP,
  ai_import_expires_at TIMESTAMP,
  ai_import_note VARCHAR(255),
  create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_user_openid UNIQUE (openid),
  CONSTRAINT uk_user_username UNIQUE (username)
);

CREATE TABLE web_login_session (
  id BIGINT NOT NULL AUTO_INCREMENT,
  ticket VARCHAR(32) NOT NULL,
  status VARCHAR(16) NOT NULL DEFAULT 'CREATED',
  user_id VARCHAR(32),
  expire_time TIMESTAMP NOT NULL,
  create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_ticket UNIQUE (ticket)
);

CREATE INDEX idx_web_login_expire_time ON web_login_session (expire_time);

CREATE TABLE tournament_favorite (
  id VARCHAR(32) NOT NULL,
  user_id VARCHAR(32) NOT NULL,
  tournament_id VARCHAR(32) NOT NULL,
  create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_favorite_user_tournament UNIQUE (user_id, tournament_id)
);

CREATE INDEX idx_favorite_tournament_id ON tournament_favorite (tournament_id);

CREATE TABLE tournament_referee_config (
  id VARCHAR(32) NOT NULL,
  tournament_id VARCHAR(32) NOT NULL,
  password_hash VARCHAR(128) NOT NULL,
  admin_password_hash VARCHAR(128) DEFAULT NULL,
  create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_referee_config_tournament UNIQUE (tournament_id)
);

CREATE TABLE tournament_referee_grant (
  id VARCHAR(32) NOT NULL,
  tournament_id VARCHAR(32) NOT NULL,
  user_id VARCHAR(32) NOT NULL,
  grant_role VARCHAR(16) NOT NULL DEFAULT 'SCORER',
  create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_referee_grant_tournament_user UNIQUE (tournament_id, user_id)
);

CREATE INDEX idx_referee_grant_user_id ON tournament_referee_grant (user_id);
CREATE INDEX idx_referee_grant_tour_role ON tournament_referee_grant (tournament_id, grant_role);

 CREATE TABLE player (
   id VARCHAR(32) NOT NULL,
   tournament_id VARCHAR(32) NOT NULL,
   division_id VARCHAR(32) NOT NULL,
   name VARCHAR(64) NOT NULL,
   seed_rank INT,
   group_no INT,
   group_position INT,
   create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
   PRIMARY KEY (id)
 );
 
 CREATE INDEX idx_player_tournament_id ON player (tournament_id);
 CREATE INDEX idx_player_division_id ON player (division_id);
 
 CREATE TABLE tournament_division (
   id VARCHAR(32) NOT NULL,
   tournament_id VARCHAR(32) NOT NULL,
   name VARCHAR(64) NOT NULL,
   sort_order INT NOT NULL DEFAULT 0,
   status TINYINT NOT NULL DEFAULT 0,
   participant_type TINYINT NOT NULL DEFAULT 0,
   entry_player_count TINYINT NOT NULL DEFAULT 1,
   tournament_type TINYINT NOT NULL DEFAULT 0,
   group_size INT,
   knockout_slots INT,
   knockout_rounds INT,
   qualifiers_per_group INT,
   round_robin_rounds TINYINT NOT NULL DEFAULT 1,
   current_stage TINYINT NOT NULL DEFAULT 1,
   knockout_generated BOOLEAN NOT NULL DEFAULT TRUE,
   draw_mode TINYINT NOT NULL DEFAULT 0,
   best_of INT NOT NULL DEFAULT 3,
   games_to_win INT NOT NULL DEFAULT 2,
   points_to_win INT NOT NULL DEFAULT 21,
   deciding_points_to_win INT,
   enable_deuce BOOLEAN NOT NULL DEFAULT TRUE,
   cap_point INT NOT NULL DEFAULT 30,
   force_full_games BOOLEAN NOT NULL DEFAULT FALSE,
   round_rule_enabled BOOLEAN NOT NULL DEFAULT FALSE,
   third_place_enabled BOOLEAN NOT NULL DEFAULT FALSE,
   third_place_best_of INT,
   third_place_games_to_win INT,
   third_place_points_to_win INT,
   third_place_deciding_points_to_win INT,
   third_place_enable_deuce BOOLEAN,
   third_place_cap_point INT,
   create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
   update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
   PRIMARY KEY (id),
   CONSTRAINT uk_division_tournament_name UNIQUE (tournament_id, name)
 );
 
CREATE TABLE tournament_team_member (
  id VARCHAR(32) NOT NULL,
  tournament_id VARCHAR(32) NOT NULL,
  participant_id VARCHAR(32) NOT NULL,
  name VARCHAR(64) NOT NULL,
  jersey_number INT,
  is_libero BOOLEAN NOT NULL DEFAULT FALSE,
  is_captain BOOLEAN NOT NULL DEFAULT FALSE,
  display_order INT NOT NULL DEFAULT 0,
  create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
);

CREATE INDEX idx_team_member_tournament_id ON tournament_team_member (tournament_id);
CREATE INDEX idx_team_member_participant_id ON tournament_team_member (participant_id);

 CREATE TABLE tournament_round_rule (
   id VARCHAR(32) NOT NULL,
   tournament_id VARCHAR(32) NOT NULL,
   division_id VARCHAR(32) NOT NULL,
   stage_type TINYINT NOT NULL,
   round_num INT NOT NULL,
   best_of INT NOT NULL,
   games_to_win INT NOT NULL,
   points_to_win INT NOT NULL,
   deciding_points_to_win INT,
   enable_deuce BOOLEAN NOT NULL,
   cap_point INT NOT NULL,
   force_full_games BOOLEAN NOT NULL DEFAULT FALSE,
   create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
   update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
   PRIMARY KEY (id),
   CONSTRAINT uk_round_rule_division UNIQUE (division_id, stage_type, round_num)
 );
 
 CREATE INDEX idx_round_rule_tournament_id ON tournament_round_rule (tournament_id);
 CREATE INDEX idx_round_rule_division_id ON tournament_round_rule (division_id);
 CREATE TABLE tournament_ranking_config (
   id VARCHAR(32) NOT NULL,
   tournament_id VARCHAR(32) NOT NULL,
   division_id VARCHAR(32) NOT NULL,
   config_version INT NOT NULL DEFAULT 1,
   config_json CLOB NOT NULL,
   locked_at TIMESTAMP,
   create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
   update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
   PRIMARY KEY (id),
   CONSTRAINT uk_ranking_config_division UNIQUE (division_id)
 );
 CREATE TABLE tournament_qualification_override (
   id VARCHAR(32) NOT NULL,
   tournament_id VARCHAR(32) NOT NULL,
   division_id VARCHAR(32) NOT NULL,
   group_no INT NOT NULL,
   rank_slot INT NOT NULL,
   player_id VARCHAR(32) NOT NULL,
   operator_user_id VARCHAR(32) NOT NULL,
   create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
   PRIMARY KEY (id),
   CONSTRAINT uk_qualification_override_division_slot UNIQUE (division_id, group_no, rank_slot),
   CONSTRAINT uk_qualification_override_division_player UNIQUE (division_id, group_no, player_id)
 );
 
 CREATE INDEX idx_qualification_override_tournament ON tournament_qualification_override (tournament_id);
CREATE TABLE match_record (
  id VARCHAR(32) NOT NULL,
   tournament_id VARCHAR(32) NOT NULL,
   division_id VARCHAR(32) NOT NULL,
  round_num INT NOT NULL,
  match_index INT NOT NULL DEFAULT 0,
  stage_type TINYINT NOT NULL DEFAULT 1,
  match_role TINYINT NOT NULL DEFAULT 0,
  group_no INT,
  left_player_id VARCHAR(32),
  right_player_id VARCHAR(32),
  score_display VARCHAR(255),
  winner_id VARCHAR(32),
  left_game_wins INT,
  right_game_wins INT,
  game_scores CLOB,
  status TINYINT NOT NULL DEFAULT 0,
  next_match_id VARCHAR(32),
  next_match_slot VARCHAR(10),
  loser_next_match_id VARCHAR(32),
  loser_next_match_slot VARCHAR(10),
  retired_side VARCHAR(10),
  locked_by_user_id VARCHAR(32),
  lock_token VARCHAR(64),
  lock_expire_time TIMESTAMP,
  PRIMARY KEY (id)
);

  CREATE INDEX idx_match_tournament_id ON match_record (tournament_id);
  CREATE INDEX idx_match_next_match_id ON match_record (next_match_id);
  CREATE INDEX idx_match_division_id ON match_record (division_id);
CREATE INDEX idx_match_loser_next_match_id ON match_record (loser_next_match_id);
CREATE INDEX idx_match_lock_expire_time ON match_record (lock_expire_time);

CREATE TABLE team_match_item (
  id VARCHAR(32) NOT NULL,
  match_id VARCHAR(32) NOT NULL,
  tournament_id VARCHAR(32) NOT NULL,
  display_order INT NOT NULL,
  item_code VARCHAR(16) NOT NULL,
  item_name VARCHAR(32) NOT NULL,
  player_count INT NOT NULL,
  left_member_ids_json CLOB,
  right_member_ids_json CLOB,
  child_match_id VARCHAR(32),
  winner_side VARCHAR(10),
  status TINYINT NOT NULL DEFAULT 0,
  create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_team_match_item_match_code UNIQUE (match_id, item_code)
);

CREATE INDEX idx_team_match_item_tournament_id ON team_match_item (tournament_id);
CREATE INDEX idx_team_match_item_child_match_id ON team_match_item (child_match_id);

CREATE TABLE tournament_custom_item (
  id VARCHAR(32) NOT NULL,
  tournament_id VARCHAR(32) NOT NULL,
  display_order INT NOT NULL,
  item_code VARCHAR(16) NOT NULL,
  item_type VARCHAR(8) NOT NULL,
  item_name VARCHAR(32) NOT NULL,
  player_count INT NOT NULL,
  create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_custom_item_order UNIQUE (tournament_id, display_order)
);

CREATE TABLE match_lineup_config (
  id VARCHAR(32) NOT NULL,
  match_id VARCHAR(32) NOT NULL,
  game_no INT NOT NULL,
  left_court_json CLOB NOT NULL,
  right_court_json CLOB NOT NULL,
  left_middle_pair_indexes_json VARCHAR(64) NOT NULL,
  right_middle_pair_indexes_json VARCHAR(64) NOT NULL,
  left_libero1_id VARCHAR(32),
  left_libero2_id VARCHAR(32),
  right_libero1_id VARCHAR(32),
  right_libero2_id VARCHAR(32),
  serve_side VARCHAR(10) NOT NULL,
  create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_lineup_match_game UNIQUE (match_id, game_no)
);

CREATE TABLE match_theme_config (
  id VARCHAR(32) NOT NULL,
  match_id VARCHAR(32) NOT NULL,
  theme_json CLOB NOT NULL,
  create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_match_theme_match UNIQUE (match_id)
);

CREATE TABLE global_theme_config (
  id VARCHAR(32) NOT NULL,
  scene_key VARCHAR(64) NOT NULL,
  theme_json CLOB NOT NULL,
  create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_global_theme_scene UNIQUE (scene_key)
);

CREATE TABLE match_report_meta (
  id VARCHAR(32) NOT NULL,
  match_id VARCHAR(32) NOT NULL,
  meta_json CLOB NOT NULL,
  create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_match_report_meta_match UNIQUE (match_id)
);

CREATE TABLE match_event (
  id VARCHAR(32) NOT NULL,
  match_id VARCHAR(32) NOT NULL,
  event_seq INT NOT NULL,
  event_type VARCHAR(32) NOT NULL,
  game_no INT NOT NULL,
  left_score INT NOT NULL,
  right_score INT NOT NULL,
  serve_side VARCHAR(10) NOT NULL,
  payload_json CLOB NOT NULL,
  create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_match_event_seq UNIQUE (match_id, event_seq)
);


DROP TABLE IF EXISTS tournament_import_mapping_failure;
DROP TABLE IF EXISTS tournament_import_draft;
DROP TABLE IF EXISTS tournament_import_job;

-- V33: AI 秩序册一键建赛（与 db/migration/V33__add_tournament_import.sql 同构；H2 方言：TIMESTAMP/CLOB 替代 DATETIME/MEDIUMTEXT/TEXT）
CREATE TABLE tournament_import_job (
  id BIGINT NOT NULL AUTO_INCREMENT,
  user_id VARCHAR(32) NOT NULL,
  status VARCHAR(32) NOT NULL,
  doc_type VARCHAR(16) NOT NULL,
  file_name VARCHAR(255),
  file_hash VARCHAR(128),
  page_count INT,
  error_code VARCHAR(64),
  model_gl VARCHAR(64),
  model_ds VARCHAR(64),
  prompt_version VARCHAR(32),
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
);
CREATE INDEX idx_job_user_created ON tournament_import_job (user_id, created_at);
CREATE INDEX idx_job_file_hash ON tournament_import_job (file_hash);

CREATE TABLE tournament_import_draft (
  id BIGINT NOT NULL AUTO_INCREMENT,
  job_id BIGINT NOT NULL,
  user_id VARCHAR(32) NOT NULL,
  schema_version INT NOT NULL,
  draft_json CLOB NOT NULL,
  manual_fields_json CLOB,
  status VARCHAR(16) NOT NULL,
  submitted_tournament_id VARCHAR(64),
  expires_at TIMESTAMP NOT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
);
CREATE INDEX idx_job ON tournament_import_draft (job_id);
CREATE INDEX idx_user ON tournament_import_draft (user_id);

CREATE TABLE tournament_import_mapping_failure (
  id BIGINT NOT NULL AUTO_INCREMENT,
  draft_id BIGINT NOT NULL,
  division_name VARCHAR(64),
  raw_rule_text CLOB,
  nearest_suggestion VARCHAR(255),
  resolution VARCHAR(16) NOT NULL DEFAULT 'PENDING',
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
);
CREATE INDEX idx_draft ON tournament_import_mapping_failure (draft_id);

-- match_runtime_state：V21 建表但 Java 侧无实体（PROJECT-DIAGNOSIS P1-2），此前 H2 schema 缺失；
-- 运维删除赛事时按 match_id 顺带清理，需有表可删。
CREATE TABLE match_runtime_state (
  id VARCHAR(32) NOT NULL,
  match_id VARCHAR(32) NOT NULL,
  schema_version INT NOT NULL DEFAULT 1,
  last_event_seq INT NOT NULL DEFAULT 0,
  current_game_no INT NOT NULL DEFAULT 1,
  left_score INT NOT NULL DEFAULT 0,
  right_score INT NOT NULL DEFAULT 0,
  serve_side VARCHAR(10) NOT NULL DEFAULT 'left',
  state_json CLOB NOT NULL,
  updated_by VARCHAR(32) NOT NULL DEFAULT '',
  create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_match_runtime_state_match UNIQUE (match_id)
);

-- V36 运维后台：管理员 / 审计 / 删除快照
CREATE TABLE ops_admin (
  id BIGINT NOT NULL AUTO_INCREMENT,
  username VARCHAR(32) NOT NULL,
  password_hash VARCHAR(255) NOT NULL,
  token_version INT NOT NULL DEFAULT 0,
  enabled BOOLEAN NOT NULL DEFAULT TRUE,
  last_login_time TIMESTAMP,
  create_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  CONSTRAINT uk_ops_admin_username UNIQUE (username)
);

CREATE TABLE ops_audit_log (
  id BIGINT NOT NULL AUTO_INCREMENT,
  admin_username VARCHAR(32) NOT NULL,
  action VARCHAR(64) NOT NULL,
  target_type VARCHAR(32),
  target_id VARCHAR(64),
  summary_json CLOB,
  snapshot_path VARCHAR(255),
  result VARCHAR(16) NOT NULL DEFAULT 'OK',
  client_ip VARCHAR(64),
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id)
);
CREATE INDEX idx_audit_created ON ops_audit_log (created_at);
CREATE INDEX idx_audit_target ON ops_audit_log (target_type, target_id);

CREATE TABLE ops_delete_snapshot (
  id BIGINT NOT NULL AUTO_INCREMENT,
  target_type VARCHAR(32) NOT NULL,
  target_id VARCHAR(32) NOT NULL,
  display_name VARCHAR(128),
  row_count INT NOT NULL,
  file_path VARCHAR(255) NOT NULL,
  file_sha256 VARCHAR(64),
  status VARCHAR(16) NOT NULL DEFAULT 'DELETED',
  created_by VARCHAR(32) NOT NULL,
  created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
  restored_at TIMESTAMP,
  PRIMARY KEY (id)
);
CREATE INDEX idx_snapshot_target ON ops_delete_snapshot (target_type, target_id);
