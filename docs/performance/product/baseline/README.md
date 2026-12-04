# 商品压测：普通查询

普通查询的正式对比基线，采用 2026-11-09 的测量结果，对应根 README 的“基线”列。

首条样本时间：`2026-11-09T01:41:18.945000+08:00`（Asia/Shanghai）。原始目录：`api\bench\results\baseline3`。

- [聚合统计](reports/statistics.json)
- 原始 JTL、运行日志和完整 JMeter HTML 报告在本地 `raw/` 中。
- `scripts/` 保存最接近首条样本时间的 Git 版本测试计划和搜索词。

- `sql/`：可追溯的历史 SQL 版本及来源。
- `scripts/`：保存的测试计划。
- `reports/`：可分享的报告与统计。
- `raw/`：本地完整记录，保持原始字节并由 Git 忽略。

首次基线的公开截图在 [first-baseline-screenshots](reports/first-baseline-screenshots/)。前期基线重跑、预热和 smoke 记录收在 `raw/history/` 中。

复现工具见 [商品接口压测说明](../../../../api/bench/product/README.md)。
