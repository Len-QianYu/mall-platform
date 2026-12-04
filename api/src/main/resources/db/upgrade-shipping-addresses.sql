-- 在现有 mall_platform 业务库执行，可重复执行；不会覆盖地址簿或恢复已删除地址。
CREATE TABLE IF NOT EXISTS shipping_address (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  user_id INT UNSIGNED NOT NULL,
  label VARCHAR(32) NOT NULL DEFAULT '',
  receiver_phone VARCHAR(20) NOT NULL,
  receiver_address VARCHAR(255) NOT NULL,
  is_default TINYINT NOT NULL DEFAULT 0,
  deleted_at DATETIME(6) NULL,
  default_user_id INT UNSIGNED GENERATED ALWAYS AS
    (CASE WHEN is_default = 1 AND deleted_at IS NULL THEN user_id ELSE NULL END) STORED,
  created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uk_shipping_address_default_user (default_user_id),
  KEY idx_shipping_address_user (user_id, deleted_at, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT '用户收货地址簿';

-- 只迁移完整、有效的旧收货资料；历史订单继续使用下单时的地址快照。
INSERT INTO shipping_address (user_id, label, receiver_phone, receiver_address, is_default)
SELECT u.id, '', TRIM(u.phone), TRIM(u.receiver_address), 1
FROM `user` u
WHERE TRIM(u.phone) REGEXP '^1[3-9][0-9]{9}$'
  AND CHAR_LENGTH(TRIM(u.receiver_address)) > 0
  AND NOT EXISTS (SELECT 1 FROM shipping_address a WHERE a.user_id = u.id);
