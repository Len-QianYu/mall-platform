/*
 * 只清理本版商品压测数据：固定 ID 范围 + 专用 subtitle 标记。
 * 被订单、购物车、秒杀、收藏或通知引用的样品保留，避免留下悬空业务记录。
 * data.cmd cleanup 会同步清理商品缓存；重复执行可用。
 */
SET NAMES utf8mb4;
START TRANSACTION;

DELETE p FROM `product` p
WHERE p.`id` BETWEEN 1001 AND 101000
  AND p.`subtitle` = '[product-bench-v2] 毛绒陪伴样品'
  AND NOT EXISTS (SELECT 1 FROM `order_item` r WHERE r.`product_id` = p.`id`)
  AND NOT EXISTS (SELECT 1 FROM `cart` r WHERE r.`product_id` = p.`id`)
  AND NOT EXISTS (SELECT 1 FROM `seckill_activity` r WHERE r.`product_id` = p.`id`)
  AND NOT EXISTS (SELECT 1 FROM `product_favorite` r WHERE r.`product_id` = p.`id`)
  AND NOT EXISTS (SELECT 1 FROM `product_notification_event` r WHERE r.`product_id` = p.`id`)
  AND NOT EXISTS (SELECT 1 FROM `product_notification` r WHERE r.`product_id` = p.`id`);

SELECT ROW_COUNT() AS `删除商品数`;
COMMIT;
ANALYZE TABLE `product`;

SELECT COUNT(*) AS `因业务引用保留的压测商品数`
FROM `product`
WHERE `id` BETWEEN 1001 AND 101000 AND `subtitle` = '[product-bench-v2] 毛绒陪伴样品';
