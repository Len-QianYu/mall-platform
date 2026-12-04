# 秒杀压测：线程池等待落库

历史线程池方案：工作线程执行订单事务，HTTP 响应等待落库。正式结果采用 2026-11-28 的 `pool-final` 与 `pressure-pool-final`。

- [线程池与同期基线对比](reports/README.md)
- [SQL 版本与来源](sql/README.md)
- `raw/`：线程池两轮正式记录与回归日志。
- `scripts/`：两轮测试计划。
- `raw/history/`：前期重跑、索引和连接池诊断及对应输入。

同期同步对照位于 `../baseline/raw/history/thread-pool/`，保持同版本比较。当前异步排队结果见 [queued](../queued/README.md)。

复现工具见 [秒杀压测说明](../../../../api/bench/seckill/README.md)。
