-- 待确认操作只供本人会话使用，确认与退款申请在同一 Java 数据库事务中提交。
CREATE DATABASE IF NOT EXISTS mall_ai CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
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
-- 保存原确认动作，刷新后重试不会换用其他卡片。
SET @chat_refund_upgrade = IF(
  EXISTS(SELECT 1 FROM information_schema.columns
         WHERE table_schema = 'mall_ai' AND table_name = 'conversation_turn' AND column_name = 'action_response'),
  'SELECT 1',
  'ALTER TABLE mall_ai.conversation_turn ADD COLUMN action_response JSON NULL AFTER request_hash'
);
PREPARE chat_refund_stmt FROM @chat_refund_upgrade;
EXECUTE chat_refund_stmt;
DEALLOCATE PREPARE chat_refund_stmt;
