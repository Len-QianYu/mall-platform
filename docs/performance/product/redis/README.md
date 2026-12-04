# 商品压测：加 Redis 缓存

在销量索引基础上加入 Redis 商品缓存后的正式结果，对应根 README 的“加 Redis 缓存”列。

首条样本时间：`2026-11-09T22:40:06.685000+08:00`（Asia/Shanghai）。原始目录：`api\bench\results\redis`。

- [聚合统计](reports/statistics.json)
- 原始 JTL、运行日志和完整 JMeter HTML 报告在本地 `raw/` 中。
- `scripts/` 保存最接近首条样本时间的 Git 版本测试计划和搜索词。

- `sql/`：可追溯的历史 SQL 版本及来源。
- `scripts/`：保存的测试计划。
- `reports/`：可分享的报告与统计。
- `raw/`：本地完整记录，保持原始字节并由 Git 忽略。

复现工具见 [商品接口压测说明](../../../../api/bench/product/README.md)。
