/*
 * Prompt Pals 当前业务库数据快照。
 * 先执行 schema.sql，再执行本文件；仅在16张业务表全部为空时恢复快照。
 * 有数据的业务库会跳过恢复，不覆盖现有记录；可重复执行。
 * 所有记录来自当前数据库，空表不添加数据，生成列由 MySQL 计算。
 * 通过 tools/ExportDatabaseData.java 重新同步，导出过程不修改数据库。
 */

-- 同步时间：2026-12-06 12:49:10 Asia/Shanghai
USE `mall_platform`;

SET time_zone = '+08:00';
START TRANSACTION;

SET @mall_restore_data = IF(
  (SELECT COUNT(*) FROM `user`) = 0
  AND (SELECT COUNT(*) FROM `product`) = 0
  AND (SELECT COUNT(*) FROM `orders`) = 0
  AND (SELECT COUNT(*) FROM `order_item`) = 0
  AND (SELECT COUNT(*) FROM `cart`) = 0
  AND (SELECT COUNT(*) FROM `payment`) = 0
  AND (SELECT COUNT(*) FROM `seckill_activity`) = 0
  AND (SELECT COUNT(*) FROM `seckill_purchase`) = 0
  AND (SELECT COUNT(*) FROM `product_favorite`) = 0
  AND (SELECT COUNT(*) FROM `product_notification_event`) = 0
  AND (SELECT COUNT(*) FROM `product_notification`) = 0
  AND (SELECT COUNT(*) FROM `order_notification`) = 0
  AND (SELECT COUNT(*) FROM `order_shipment_notification`) = 0
  AND (SELECT COUNT(*) FROM `shipping_address`) = 0
  AND (SELECT COUNT(*) FROM `announcement_notification`) = 0
  AND (SELECT COUNT(*) FROM `announcement_publication`) = 0
  , 1, 0
);

/* ---------- user ---------- */
INSERT INTO `user` (`id`, `name`, `username`, `password`, `gender`, `email`, `email_verified`, `auth_version`, `phone`, `receiver_address`, `province`, `city`, `avatar_url`, `role`, `status`, `registered_at`, `updated_at`)
SELECT 8, '自律的管理员', 'admin', '$2a$10$BG/3V7siWUdQy33Uc.zm3eGrxywWvXEcRrNXYT6TeAGnnOUCHXAEy', NULL, NULL, 0, 0, NULL, NULL, NULL, NULL, NULL, 'admin', 1, '2026-10-31 19:02:16', '2026-11-27 22:53:51'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 9, '李榆', 'user', '$2a$10$qETbsvtEmMC9HDQ0kTTUNOfvzxauUPSo6eXi.GF/1huTkycC3ai3.', 'M', '676747581@qq.com', 1, 2, '15723877026', '广东1号', '广东省', '广州市', '/avatars/b9e51ec1-1438-4ddf-89cb-b4cce53bd324.jpg', 'user', 1, '2026-11-01 06:03:12', '2026-11-27 22:52:57'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 10, NULL, '千羽', '$2a$10$sE4koVe4SK8dSSOQbVLScOQlRHzAX.VXroMD.MFWM/81/HSJbqFGe', 'M', '3079573272@qq.com', 0, 0, NULL, NULL, '广东省', '广州市', '/avatars/2f3611c1-5461-40fc-8cd5-a4532a971eb0.png', 'super_admin', 1, '2026-11-18 12:19:46', '2026-11-27 12:29:39'
WHERE @mall_restore_data = 1;

/* ---------- product ---------- */
INSERT INTO `product` (`id`, `name`, `subtitle`, `description`, `category`, `price`, `stock`, `sales`, `main_image`, `status`, `created_at`, `updated_at`)
SELECT 101066, 'claude', NULL, '爱心', 'claude玩偶', 28.00, 2, 4, '/images/ff1ac7aa-c3a5-436c-86dd-8c16ba9dc18a.png', 1, '2026-11-23 02:48:54', '2026-12-06 12:06:26'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 101293, 'gpt', '无', NULL, 'gpt玩偶', 20.00, 2, 0, '/images/f5f11fe9-d890-4830-bce7-8760efb2f6ec.png', 1, '2026-12-02 20:45:31', '2026-12-02 20:45:31'
WHERE @mall_restore_data = 1;

/* ---------- orders ---------- */
INSERT INTO `orders` (`id`, `order_no`, `user_id`, `request_id`, `request_hash`, `total_amount`, `status`, `receiver_name`, `receiver_phone`, `receiver_address`, `remark`, `paid_at`, `shipped_at`, `completed_at`, `cancelled_at`, `refund_reason`, `refund_requested_at`, `created_at`, `updated_at`, `refund_status`, `refund_request_id`, `refund_rejection_reason`, `refund_handled_at`)
SELECT 77, '20261124024119298552', 9, '1e417741-2e2c-44b5-95db-9ef1f07d43ac', 'b6de39791999f8309fd415904e9abcb38426854587c1b7293a49533fc651a1f3', 28.00, 'SHIPPED', '客户1', '15723877026', '广东1号', NULL, '2026-11-24 02:43:41', '2026-11-25 01:50:05', NULL, NULL, NULL, NULL, '2026-11-24 02:41:19', '2026-11-25 01:50:04', NULL, NULL, NULL, NULL
WHERE @mall_restore_data = 1
UNION ALL
SELECT 123, '20261125123105339863', 9, 'cb67c7bb-c840-4d99-8e29-f25d3a54a2f2', 'b6de39791999f8309fd415904e9abcb38426854587c1b7293a49533fc651a1f3', 28.00, 'COMPLETED', '客户1', '15723877026', '广东1号', NULL, '2026-11-25 12:31:09', '2026-11-25 12:35:38', '2026-11-25 12:36:09', NULL, NULL, NULL, '2026-11-25 12:31:05', '2026-11-25 12:36:08', NULL, NULL, NULL, NULL
WHERE @mall_restore_data = 1
UNION ALL
SELECT 202, '202611291706433e688d6c182611c7', 9, 'c4173963-ed5b-4b78-b2a2-f22c595abf7b', '97176622d67173828389a004bafe58e9ab90a32877623b824909c96966e05850', 28.00, 'REFUNDED', 'user', '15723877026', '广东1号', NULL, '2026-11-29 17:06:47', NULL, NULL, NULL, 'NO_LONGER_NEEDED', '2026-11-29 17:23:32', '2026-11-29 17:06:43', '2026-11-29 17:24:46', 'APPROVED', '1d7403ba-f12a-11f1-aabc-00fffaad7222', NULL, '2026-11-29 17:24:46'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 224, '2026112917254532ec35d15693c462', 9, '19440c6a-8529-410f-ad48-1bff1bc45337', '97176622d67173828389a004bafe58e9ab90a32877623b824909c96966e05850', 28.00, 'REFUNDED', 'user', '15723877026', '广东1号', NULL, '2026-11-29 17:25:49', NULL, NULL, NULL, 'NO_LONGER_NEEDED', '2026-11-29 21:30:08', '2026-11-29 17:25:45', '2026-12-02 19:19:01', 'APPROVED', '1d744e51-f12a-11f1-aabc-00fffaad7222', NULL, '2026-12-02 19:19:01'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 412, '202612021919359a9ec93a21245ad9', 9, '4f79f90a-0817-4c6b-9244-21c7d6a98e1a', '97176622d67173828389a004bafe58e9ab90a32877623b824909c96966e05850', 28.00, 'PAID', 'user', '15723877026', '广东1号', NULL, '2026-12-02 19:19:38', NULL, NULL, NULL, NULL, NULL, '2026-12-02 19:19:35', '2026-12-02 19:19:39', NULL, NULL, NULL, NULL
WHERE @mall_restore_data = 1
UNION ALL
SELECT 623, '20261206120558dfb80829f126603c', 9, 'a7f37616-db41-47fa-af52-b3c683707503', '725299ea8551ffc6b2b3ce6575e174ad6089d7ffca729bf19e6e46ec8ecf437c', 28.00, 'CANCELLED', 'user', '15723877026', '广东1号', NULL, NULL, NULL, NULL, '2026-12-06 12:06:10', NULL, NULL, '2026-12-06 12:05:58', '2026-12-06 12:06:10', NULL, NULL, NULL, NULL
WHERE @mall_restore_data = 1
UNION ALL
SELECT 624, '20261206120622c5fceeca953e05b9', 9, 'da66a497-ac69-43be-bb63-5001364fae2a', '97176622d67173828389a004bafe58e9ab90a32877623b824909c96966e05850', 28.00, 'PAID', 'user', '15723877026', '广东1号', NULL, '2026-12-06 12:06:25', NULL, NULL, NULL, 'NO_LONGER_NEEDED', '2026-12-06 12:06:39', '2026-12-06 12:06:22', '2026-12-06 12:06:39', 'PENDING', '3b576e96-7364-472d-a63c-efada8486e85', NULL, NULL
WHERE @mall_restore_data = 1;

/* ---------- order_item ---------- */
INSERT INTO `order_item` (`id`, `order_id`, `product_id`, `seckill_activity_id`, `product_name`, `product_image`, `unit_price`, `quantity`, `created_at`)
SELECT 83, 77, 101066, NULL, 'claude', '/images/ff1ac7aa-c3a5-436c-86dd-8c16ba9dc18a.png', 28.00, 1, '2026-11-24 02:41:19'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 87, 123, 101066, NULL, 'claude', '/images/ff1ac7aa-c3a5-436c-86dd-8c16ba9dc18a.png', 28.00, 1, '2026-11-25 12:31:05'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 145, 202, 101066, NULL, 'claude', '/images/ff1ac7aa-c3a5-436c-86dd-8c16ba9dc18a.png', 28.00, 1, '2026-11-29 17:06:43'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 167, 224, 101066, NULL, 'claude', '/images/ff1ac7aa-c3a5-436c-86dd-8c16ba9dc18a.png', 28.00, 1, '2026-11-29 17:25:45'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 282, 412, 101066, NULL, 'claude', '/images/ff1ac7aa-c3a5-436c-86dd-8c16ba9dc18a.png', 28.00, 1, '2026-12-02 19:19:35'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 325, 623, 101066, NULL, 'claude', '/images/ff1ac7aa-c3a5-436c-86dd-8c16ba9dc18a.png', 28.00, 1, '2026-12-06 12:05:58'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 326, 624, 101066, NULL, 'claude', '/images/ff1ac7aa-c3a5-436c-86dd-8c16ba9dc18a.png', 28.00, 1, '2026-12-06 12:06:22'
WHERE @mall_restore_data = 1;

/* ---------- cart ---------- */
-- 当前表为空。


/* ---------- payment ---------- */
INSERT INTO `payment` (`id`, `payment_no`, `trade_no`, `order_id`, `user_id`, `amount`, `method`, `status`, `paid_at`, `created_at`, `updated_at`)
SELECT 29, 'P20261124024123061064', '2026112422001494550510649527', 77, 9, 28.00, 'ALIPAY', 'SUCCESS', '2026-11-24 02:43:41', '2026-11-24 02:41:23', '2026-11-24 02:43:41'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 31, 'P20261125123109796370', NULL, 123, 9, 28.00, 'MOCK', 'SUCCESS', '2026-11-25 12:31:09', '2026-11-25 12:31:09', '2026-11-25 12:31:09'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 32, 'P2026112917064790cde827ea45bcc3', NULL, 202, 9, 28.00, 'MOCK', 'REFUNDED', '2026-11-29 17:06:47', '2026-11-29 17:06:47', '2026-11-29 17:24:46'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 54, 'P20261129172549117e712f1b640217', NULL, 224, 9, 28.00, 'MOCK', 'REFUNDED', '2026-11-29 17:25:49', '2026-11-29 17:25:49', '2026-12-02 19:19:01'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 109, 'P20261202191938b803eb39083e5db4', NULL, 412, 9, 28.00, 'MOCK', 'SUCCESS', '2026-12-02 19:19:38', '2026-12-02 19:19:38', '2026-12-02 19:19:39'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 134, 'P202612061206252f367a37991e858c', NULL, 624, 9, 28.00, 'MOCK', 'SUCCESS', '2026-12-06 12:06:25', '2026-12-06 12:06:26', '2026-12-06 12:06:26'
WHERE @mall_restore_data = 1;

/* ---------- seckill_activity ---------- */
-- 当前表为空。


/* ---------- seckill_purchase ---------- */
-- 当前表为空。


/* ---------- product_favorite ---------- */
-- 当前表为空。


/* ---------- product_notification_event ---------- */
INSERT INTO `product_notification_event` (`id`, `product_id`, `type`, `product_name`, `product_image`, `old_price`, `new_price`, `created_at`, `published_at`, `consumed_at`)
SELECT 29, 101066, 'PRICE_RISE', 'claude', '/images/ff1ac7aa-c3a5-436c-86dd-8c16ba9dc18a.png', 18.00, 28.00, '2026-11-24 02:27:38.311013', '2026-11-24 02:27:39.608594', '2026-11-24 02:27:39.678574'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 30, 101066, 'LISTED', 'claude', '/images/ff1ac7aa-c3a5-436c-86dd-8c16ba9dc18a.png', 28.00, 28.00, '2026-11-24 12:47:08.667479', '2026-11-24 12:54:07.654704', '2026-11-24 12:54:07.762877'
WHERE @mall_restore_data = 1;

/* ---------- product_notification ---------- */
INSERT INTO `product_notification` (`id`, `user_id`, `event_id`, `product_id`, `type`, `product_name`, `product_image`, `old_price`, `new_price`, `read_at`, `created_at`)
SELECT 23, 10, 29, 101066, 'PRICE_RISE', 'claude', '/images/ff1ac7aa-c3a5-436c-86dd-8c16ba9dc18a.png', 18.00, 28.00, '2026-11-24 23:50:52.924988', '2026-11-24 02:27:38.311013'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 24, 10, 30, 101066, 'LISTED', 'claude', '/images/ff1ac7aa-c3a5-436c-86dd-8c16ba9dc18a.png', 28.00, 28.00, '2026-11-24 23:50:52.924988', '2026-11-24 12:47:08.667479'
WHERE @mall_restore_data = 1;

/* ---------- order_notification ---------- */
INSERT INTO `order_notification` (`id`, `user_id`, `order_id`, `order_no`, `buyer_id`, `buyer_username`, `buyer_name`, `total_amount`, `read_at`, `created_at`)
SELECT 153, 1, 123, '20261125123105339863', 9, '12', '客户1', 28.00, NULL, '2026-11-25 12:31:05'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 155, 10, 123, '20261125123105339863', 9, '12', '客户1', 28.00, '2026-11-27 22:54:15.652261', '2026-11-25 12:31:05'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 192, 8, 202, '202611291706433e688d6c182611c7', 9, 'user', '李榆', 28.00, '2026-11-30 20:09:52.350772', '2026-11-29 17:06:43'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 193, 10, 202, '202611291706433e688d6c182611c7', 9, 'user', '李榆', 28.00, '2026-11-29 17:24:38.025523', '2026-11-29 17:06:43'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 198, 8, 224, '2026112917254532ec35d15693c462', 9, 'user', '李榆', 28.00, '2026-11-29 21:30:40.541218', '2026-11-29 17:25:45'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 199, 10, 224, '2026112917254532ec35d15693c462', 9, 'user', '李榆', 28.00, NULL, '2026-11-29 17:25:45'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 318, 8, 412, '202612021919359a9ec93a21245ad9', 9, 'user', '李榆', 28.00, '2026-12-05 22:27:13.706233', '2026-12-02 19:19:35'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 319, 10, 412, '202612021919359a9ec93a21245ad9', 9, 'user', '李榆', 28.00, '2026-12-06 09:16:19.991539', '2026-12-02 19:19:35'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 545, 8, 623, '20261206120558dfb80829f126603c', 9, 'user', '李榆', 28.00, NULL, '2026-12-06 12:05:58'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 546, 10, 623, '20261206120558dfb80829f126603c', 9, 'user', '李榆', 28.00, NULL, '2026-12-06 12:05:58'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 548, 8, 624, '20261206120622c5fceeca953e05b9', 9, 'user', '李榆', 28.00, NULL, '2026-12-06 12:06:22'
WHERE @mall_restore_data = 1
UNION ALL
SELECT 549, 10, 624, '20261206120622c5fceeca953e05b9', 9, 'user', '李榆', 28.00, NULL, '2026-12-06 12:06:22'
WHERE @mall_restore_data = 1;

/* ---------- order_shipment_notification ---------- */
INSERT INTO `order_shipment_notification` (`id`, `user_id`, `order_id`, `order_no`, `total_amount`, `shipped_at`, `read_at`, `created_at`)
SELECT 11, 9, 123, '20261125123105339863', 28.00, '2026-11-25 12:35:38', '2026-11-25 12:36:01.009315', '2026-11-25 12:35:38'
WHERE @mall_restore_data = 1;

/* ---------- shipping_address ---------- */
INSERT INTO `shipping_address` (`id`, `user_id`, `label`, `receiver_phone`, `receiver_address`, `is_default`, `deleted_at`, `created_at`, `updated_at`)
SELECT 1, 9, '', '15723877026', '广东1号', 1, NULL, '2026-12-03 23:35:43.592319', '2026-12-03 23:35:43.592319'
WHERE @mall_restore_data = 1;

/* ---------- announcement_notification ---------- */
INSERT INTO `announcement_notification` (`id`, `batch_id`, `user_id`, `recipient_username`, `recipient_name`, `sender_id`, `sender_username`, `sender_name`, `title`, `content`, `audience`, `read_at`, `created_at`)
SELECT 59, '86224f93-99d9-4aa8-9c4b-8ae28b56261c', 9, 'user', '李榆', 8, 'admin', '自律的管理员', '你好', '你好', 'INDIVIDUAL', '2026-12-06 10:08:44.928948', '2026-12-06 10:07:46.351575'
WHERE @mall_restore_data = 1;

/* ---------- announcement_publication ---------- */
INSERT INTO `announcement_publication` (`batch_id`, `sender_id`, `sender_username`, `sender_name`, `title`, `content`, `audience`, `recipient_count`, `recipients_json`, `created_at`)
SELECT '86224f93-99d9-4aa8-9c4b-8ae28b56261c', 8, 'admin', '自律的管理员', '你好', '你好', 'INDIVIDUAL', 1, '[{"id": 9, "name": "李榆", "username": "user"}]', '2026-12-06 10:07:46.351575'
WHERE @mall_restore_data = 1;

COMMIT;
