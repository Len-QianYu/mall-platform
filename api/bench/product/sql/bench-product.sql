/*
 * Prompt Pals 商品压测：10 万件 AI 玩偶，匹配商城当前四个预设分类。
 * 先执行本目录 schema.sql；data.cmd seed 自动准备项目现有玩偶图片并执行本文件。
 * ID：1001 ~ 101000；专用标记：subtitle = '[product-bench-v2] 毛绒陪伴样品'。
 * 只插入不存在的 ID，不删除或覆盖商品；重复执行保留已生成的数据。
 * 使用 CRC32 和固定日期生成价格、库存、销量，90% 上架。
 * 手工 SQL：选择目标库后 SOURCE 本文件；清理使用 cleanup-product.sql。
 */
SET NAMES utf8mb4;
START TRANSACTION;

INSERT INTO `product` (`id`, `name`, `subtitle`, `description`, `category`, `price`, `stock`, `sales`, `main_image`, `status`, `created_at`, `updated_at`)
WITH
  `digit` AS (
    SELECT 0 AS `n` UNION ALL SELECT 1 UNION ALL SELECT 2 UNION ALL SELECT 3 UNION ALL SELECT 4
    UNION ALL SELECT 5 UNION ALL SELECT 6 UNION ALL SELECT 7 UNION ALL SELECT 8 UNION ALL SELECT 9
  ),
  `catalog` AS (
    SELECT 0 AS `cat`, 'Claude' AS `brand`, 'claude玩偶' AS `category`, '/images/bench-plush-claude.png' AS `fallback_image`
    UNION ALL SELECT 1, 'DeepSeek', 'deepseek玩偶', '/images/bench-plush-deepseek.png'
    UNION ALL SELECT 2, 'GPT', 'gpt玩偶', '/images/bench-plush-gpt.png'
    UNION ALL SELECT 3, 'Gemini', 'gemini玩偶', '/images/bench-plush-gemini.png'
  ),
  `images` AS (
    SELECT c.*,
      COALESCE((
        SELECT p.`main_image` FROM `product` p
        WHERE p.`category` = c.`category`
          AND COALESCE(p.`subtitle`, '') <> '[product-bench-v2] 毛绒陪伴样品'
          AND p.`main_image` IS NOT NULL AND p.`main_image` <> ''
        ORDER BY p.`id` LIMIT 1
      ), c.`fallback_image`) AS `main_image`
    FROM `catalog` c
  ),
  `hashed` AS (
    SELECT `id`, CRC32(`id`) AS `h1`, CRC32(CONCAT(`id`, '#')) AS `h2`, CRC32(CONCAT(`id`, '@')) AS `h3`
    FROM (
      SELECT 1001 + d1.`n` + d2.`n` * 10 + d3.`n` * 100 + d4.`n` * 1000 + d5.`n` * 10000 AS `id`
      FROM `digit` d1, `digit` d2, `digit` d3, `digit` d4, `digit` d5
    ) AS `seq`
  ),
  `picked` AS (
    SELECT h.*, i.`brand`, i.`category`, i.`main_image`,
      ELT(MOD(h.`h1` DIV 4, 8) + 1, '经典款', '迷你款', '抱枕款', '挂件款', '睡衣款', '旅行款', '节日款', '限定款') AS `variant`,
      ELT(MOD(h.`h3`, 4) + 1, '15cm', '25cm', '35cm', '45cm') AS `size`
    FROM `hashed` h JOIN `images` i ON i.`cat` = MOD(h.`h1`, 4)
  )
SELECT
  p.`id`,
  CONCAT(p.`brand`, ' ', p.`variant`, '毛绒玩偶 ', p.`size`, ' B', LPAD(p.`id` - 1000, 6, '0')),
  '[product-bench-v2] 毛绒陪伴样品',
  CONCAT(p.`brand`, ' ', p.`variant`, '毛绒玩偶，尺寸 ', p.`size`, '。\n',
    '柔软短绒面料与饱满填充，适合桌面摆放、日常陪伴和礼物赠送。\n',
    '清洁时建议轻柔手洗并自然晾干，具体颜色与外观以商品图片为参考。'),
  p.`category`,
  ROUND(19.9 + MOD(p.`h2` DIV 100000, 18001) / 100, 2),
  MOD(p.`h3` DIV 5, 500),
  FLOOR(10 / (1 - MOD(p.`h2` DIV 10, 10000) / 10000)) - 10,
  p.`main_image`,
  IF(MOD(p.`id` - 1001, 10) = 0, 0, 1),
  TIMESTAMP('2026-12-01 00:00:00') - INTERVAL MOD(p.`h3` DIV 2500, 525600) MINUTE,
  TIMESTAMP('2026-12-01 00:00:00')
FROM `picked` p
WHERE NOT EXISTS (SELECT 1 FROM `product` existing WHERE existing.`id` = p.`id`);

COMMIT;
ANALYZE TABLE `product`;

SELECT COUNT(*) AS `压测商品数`, SUM(`status` = 1) AS `上架数`, COUNT(DISTINCT `category`) AS `分类数`
FROM `product`
WHERE `id` BETWEEN 1001 AND 101000 AND `subtitle` = '[product-bench-v2] 毛绒陪伴样品';
