# 秒杀同步基线结果

2026-11-29 同步下单，100 并发客户端、10 个数据库连接；与异步排队使用同版代码、相同数据规模和请求流程。

| 指标 | 持续下单 | 限量抢购 |
|---|---:|---:|
| 提交请求数 | 10,000 | 100,000 |
| 成功落库订单 | 10,000 | 1,000 |
| 提交 P95（ms） | 1,731.00 | 281.00 |
| 非预期失败 | 0 | 0 |

持续成功落库吞吐为 69.90 orders/s。全部数值来自原始 summary.json，样本与 SQL 核验保存在 `../raw/`。

- [同期完整对比与核验](../../queued/reports/README.md)
- [持续下单 JTL 压缩样本](../../queued/reports/baseline-sync-measured.jtl.gz)
- [限量抢购 JTL 压缩样本](../../queued/reports/pressure-baseline-sync-measured.jtl.gz)
- [持续下单 JMeter 截图](../../queued/reports/baseline-sync-jmeter.png)
- [限量抢购 JMeter 截图](../../queued/reports/pressure-baseline-sync-jmeter.png)
- [旧版线程池的同期基线与对比](../../thread-pool/reports/README.md)
