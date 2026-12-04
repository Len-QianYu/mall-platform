# 压测归档

[商品压测使用、顺序与结果](product/README.md) · [秒杀压测使用、顺序与结果](seckill/README.md)

商品压测只分三类，每类直接保存对应正式结果的数据、报告、SQL 和测试计划。

| 类别 | 目录 | 正式结果日期 |
|---|---|---|
| 普通查询压测 | [product/baseline](product/baseline/README.md) | 2026-11-09 |
| 加销量索引压测 | [product/index](product/index/README.md) | 2026-11-09 |
| 加 Redis 缓存压测 | [product/redis](product/redis/README.md) | 2026-11-09 |

这三份正式结果对应根 README 的优化对比。首次基线截图放在 `baseline/reports/first-baseline-screenshots/`；前期重跑、索引试验和辅助记录收在所属类别的 `raw/history/` 中。后续商品压测写入对应类别的 `runs/日期目录/`。

各类的 `reports/` 保存报告，`sql/` 保存 SQL 及来源，`scripts/` 保存测试计划，`raw/` 保存原始采样与日志。采样、日志和输入副本保留原始字节，说明文件随实际路径更新；可能含临时 JWT 的 `raw/` 由 Git 忽略。归档 SQL 按 Git 版本补存，具体来源见 `product/<类别>/sql/README.md` 和 `seckill/<类别>/sql/README.md`；新批次的输入副本与摘要按工具输出查看。

秒杀也只分三类：

| 类别 | 目录 |
|---|---|
| 同步下单基线 | [seckill/baseline](seckill/baseline/README.md) |
| 线程池等待落库 | [seckill/thread-pool](seckill/thread-pool/README.md) |
| 异步排队 | [seckill/queued](seckill/queued/README.md) |

旧版线程池和新版排队分别使用同期基线，报告保留各自的成对结果。秒杀重跑与诊断记录收在对应类别的 `raw/history/`；新实验写到类别内 `runs/日期目录/`。

[商品复现工具](../../api/bench/product/README.md) · [秒杀复现工具](../../api/bench/seckill/README.md)
