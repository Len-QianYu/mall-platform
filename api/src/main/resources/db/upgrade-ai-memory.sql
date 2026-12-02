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
  action_response JSON NULL,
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
-- 已有会话表保留确认动作，刷新后的同号重试仍绑定原卡片。
SET @chat_refund_upgrade = IF(
  EXISTS(SELECT 1 FROM information_schema.columns
         WHERE table_schema = 'mall_ai' AND table_name = 'conversation_turn' AND column_name = 'action_response'),
  'SELECT 1',
  'ALTER TABLE mall_ai.conversation_turn ADD COLUMN action_response JSON NULL AFTER request_hash'
);
PREPARE chat_refund_stmt FROM @chat_refund_upgrade;
EXECUTE chat_refund_stmt;
DEALLOCATE PREPARE chat_refund_stmt;
-- 聊天内退款确认，已有库也可单独执行 upgrade-ai-chat-refund.sql。
CREATE TABLE IF NOT EXISTS mall_ai.conversation_refund (
  id CHAR(36) NOT NULL PRIMARY KEY,
  conversation_id CHAR(36) NOT NULL,
  user_id INT NOT NULL,
  order_id BIGINT NOT NULL,
  order_no VARCHAR(64) NOT NULL,
  total_amount DECIMAL(12,2) NOT NULL,
  product_summary VARCHAR(1000) NOT NULL,
  reason VARCHAR(32) NOT NULL,
  status VARCHAR(16) NOT NULL COMMENT 'PENDING/SUBMITTED/CANCELLED/EXPIRED',
  expires_at DATETIME(3) NOT NULL,
  created_at DATETIME(3) NOT NULL,
  KEY idx_conversation_created (conversation_id, created_at, id)
) ENGINE=InnoDB;
