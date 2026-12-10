# 正式轮次 SQL 版本

| 轮次 | 元数据代码版本 | 结构脚本 |
|---|---|---|
| baseline-sync | `f35357fd6859` | [baseline-sync/schema.sql](baseline-sync/schema.sql) |
| pressure-baseline-sync | `f35357fd6859` | [pressure-baseline-sync/schema.sql](pressure-baseline-sync/schema.sql) |

结构脚本按原始 metadata.json 的 source_commit 补存。历史运行没有保存当时执行的 SQL 字节，来源不能证明未提交改动与该版本一致。真实 SQL 核验保存在对应原始轮次。

其他历史轮次的 SQL 和计划与其原始数据一同保存在 raw/history 中。
