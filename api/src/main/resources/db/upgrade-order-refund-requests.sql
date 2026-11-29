-- 已有业务库增加退款申请字段；保留历史订单，不补造申请时间。可重复执行。
-- 新建库直接使用 schema.sql。
SET @order_refund_upgrade = IF(
  EXISTS(SELECT 1 FROM information_schema.columns
         WHERE table_schema = DATABASE() AND table_name = 'orders' AND column_name = 'refund_reason'),
  'SELECT 1',
  'ALTER TABLE orders ADD COLUMN refund_reason VARCHAR(32) NULL COMMENT ''用户选择的退款理由编码'' AFTER cancelled_at'
);
PREPARE order_refund_stmt FROM @order_refund_upgrade;
EXECUTE order_refund_stmt;
DEALLOCATE PREPARE order_refund_stmt;

SET @order_refund_upgrade = IF(
  EXISTS(SELECT 1 FROM information_schema.columns
         WHERE table_schema = DATABASE() AND table_name = 'orders' AND column_name = 'refund_requested_at'),
  'SELECT 1',
  'ALTER TABLE orders ADD COLUMN refund_requested_at DATETIME NULL COMMENT ''用户首次申请退款时间；PAID 且非空表示待审核'' AFTER refund_reason'
);
PREPARE order_refund_stmt FROM @order_refund_upgrade;
EXECUTE order_refund_stmt;
DEALLOCATE PREPARE order_refund_stmt;

SET @order_refund_upgrade = IF(
  EXISTS(SELECT 1 FROM information_schema.statistics
         WHERE table_schema = DATABASE() AND table_name = 'orders' AND index_name = 'idx_refund_requested'),
  'SELECT 1',
  'ALTER TABLE orders ADD KEY idx_refund_requested (status, refund_requested_at)'
);
PREPARE order_refund_stmt FROM @order_refund_upgrade;
EXECUTE order_refund_stmt;
DEALLOCATE PREPARE order_refund_stmt;
