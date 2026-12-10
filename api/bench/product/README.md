# 商品压测工具说明

[统一压测命令](../README.md) 提供数据导入、清理、环境准备和三轮压测步骤。

数据版本为 product-bench-v2-plush：10万件 Claude、DeepSeek、GPT、Gemini 玩偶，8种款式、4种尺寸，9万上架、1万下架。价格、库存、销量与时间使用稳定规则生成。

样品 ID 为1001～101000，副标题带专用标记。导入遇到其他商品的 ID 冲突会停止；重复导入保留已生成记录。清理只删除带标记且无订单、购物车、秒杀、收藏或通知引用的样品。

图片优先使用目标库同分类商品的主图；其他分类使用 web/src/assets/ai-pals 下的项目图片，通过 RustFS 提供访问。数据工具读取 api/.env 中的数据库、Redis 和文件服务配置，商品操作结束后清理四类商品缓存。

文件包括 [测试计划](product.jmx)、[搜索词](keywords.csv)、[独立业务表结构](sql/schema.sql)、[造数脚本](sql/bench-product.sql) 和 [清理脚本](sql/cleanup-product.sql)。

归档分 baseline、index、redis 三类，新运行在各类 runs 目录保存原始采样、JMeter 图表、输入副本与校验摘要。类别只选择存放位置，索引和缓存按统一命令说明准备。

[测试顺序与结果](../../../docs/performance/product/README.md)
