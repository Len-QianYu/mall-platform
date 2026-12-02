-- 会话只供本人访问，沿用 Java 数据源与 mall_ai schema；可重复执行。
CREATE DATABASE IF NOT EXISTS mall_ai CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS mall_ai.conversation (
  id CHAR(36) NOT NULL PRIMARY KEY,
  user_id INT NOT NULL,
  creation_key VARCHAR(64) NOT NULL,
  title VARCHAR(120) NOT NULL DEFAULT '新对话',
  summary TEXT NULL,
  summary_through_turn INT NOT NULL DEFAULT 0,
  next_turn INT NOT NULL DEFAULT 1,
  active_request_id VARCHAR(64) NULL,
  lease_token CHAR(36) NULL,
  lease_expires_at DATETIME(3) NULL,
  deleted_at DATETIME(3) NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  UNIQUE KEY uk_owner_creation (user_id, creation_key),
  KEY idx_owner_updated (user_id, deleted_at, updated_at)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS mall_ai.conversation_turn (
  id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  conversation_id CHAR(36) NOT NULL,
  request_id VARCHAR(64) NOT NULL,
  request_hash CHAR(64) NOT NULL,
  turn_number INT NOT NULL,
  user_content TEXT NOT NULL,
  assistant_content TEXT NOT NULL,
  sources MEDIUMTEXT NOT NULL,
  status VARCHAR(16) NOT NULL COMMENT 'RUNNING/COMPLETED/FAILED/STOPPED',
  lease_token CHAR(36) NOT NULL,
  error_message VARCHAR(200) NULL,
  created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  completed_at DATETIME(3) NULL,
  UNIQUE KEY uk_conversation_request (conversation_id, request_id),
  UNIQUE KEY uk_conversation_position (conversation_id, turn_number)
) ENGINE=InnoDB;
