# 秒杀压测：异步排队

Redis 库存预检查后入队，HTTP 202 立即返回排队状态，客户端轮询最终订单。正式结果采用 2026-11-29 的 `queued` 与 `pressure-queued`。

- [异步排队与同期基线对比](reports/README.md)
- [SQL 版本与来源](sql/README.md)
- `raw/`：排队两轮正式记录、运行配置与回归日志。
- `scripts/`：两轮测试计划。
- `raw/history/`：排队试跑与对应 SQL、测试计划。

同期同步对照位于 `../baseline/raw/`，对应 [baseline](../baseline/README.md)。后续新实验保存在 `runs/日期目录/`。

复现工具见 [秒杀压测说明](../../../../api/bench/seckill/README.md)。
