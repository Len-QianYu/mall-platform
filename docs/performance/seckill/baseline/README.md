# 秒杀压测：同步基线

同步下单、等待订单落库后返回结果。主结果采用 2026-11-29 的 `baseline-sync` 与 `pressure-baseline-sync`，对应异步排队方案的同期基线。

- [同步基线指标](reports/README.md)
- [SQL 版本与来源](sql/README.md)
- `raw/`：两轮正式请求、资源采样、日志、运行配置与 SQL 核验。
- `scripts/`：两轮测试计划。

2026-11-28 的旧版同步对照保存在 `raw/history/thread-pool/`，仅用于 [线程池等待落库对比](../thread-pool/reports/README.md)。最新版对比见 [异步排队报告](../queued/reports/README.md)。

复现工具见 [秒杀压测说明](../../../../api/bench/seckill/README.md)。
