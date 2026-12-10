# 数据库 SQL 使用说明

结构定义与当前业务数据分别放在 [schema.sql](schema.sql)、[data.sql](data.sql)。

- `schema.sql`：创建或补齐16张业务表、9张 AI 表、旧库字段和索引；人工工单、消息和通知见 [人工客服](../../../../../docs/human-support.md)。
- `data.sql`：当前业务库实际记录的快照，涵盖16张业务表；空表不添加记录。
- 压测 SQL 独立保存在 [api/bench/product/sql](../../../../bench/product/sql) 和 [api/bench/seckill/sql](../../../../bench/seckill/sql)，历史版本与数据见 [压测归档](../../../../../docs/performance/README.md)。

## 初始化与升级

初始化空业务库时依次执行两个文件：

```sql
SOURCE C:/Code-AI/mall-platform/api/src/main/resources/db/schema.sql;
SOURCE C:/Code-AI/mall-platform/api/src/main/resources/db/data.sql;
```

`data.sql` 仅在16张业务表全部为空时恢复快照；已有记录时跳过恢复，不覆盖数据库数据，也不执行地址或角色更新。恢复操作位于同一事务中，重复执行保持现有记录。

文件中的业务库名称对应导出时的数据库，默认为 `mall_platform`。手工使用其他业务库名称时修改建库和选库语句；命令行工具自动沿用 `api/.env` 的 `DB_NAME`：

```powershell
mvn.cmd -q dependency:build-classpath "-Dmdep.outputFile=target/upgrade-classpath.txt"
$databaseClasspath = (Get-Content -LiteralPath target/upgrade-classpath.txt -Raw).Trim()
java --class-path $databaseClasspath tools/UpgradeDatabase.java
```

工具依次执行结构与快照文件，使用 Spring SQL 解析器处理注释和字符串中的分号。旧库结构升级时快照恢复自动跳过。MySQL DDL 逐条提交，遇到错误后修复原因再重新运行；数据恢复失败时工具关闭连接并回滚未提交内容。

## 与当前数据库同步

在 `api/` 下运行只读导出工具：

```powershell
mvn.cmd -q dependency:build-classpath "-Dmdep.outputFile=target/upgrade-classpath.txt"
$databaseClasspath = (Get-Content -LiteralPath target/upgrade-classpath.txt -Raw).Trim()
java --class-path $databaseClasspath tools/ExportDatabaseData.java
```

工具读取 `.env` 的连接配置，在同一个 InnoDB 一致性快照中导出实际业务记录，按主键排序，保留数据库中的字段值与账号角色。生成列由 MySQL 计算，字符串、空值和时间精度按实际内容保存。数据文件替换完成前保持原文件，日志只输出表名和记录数。

导出同时在忽略的 `target/data-snapshot-manifest.properties` 保存列顺序、记录数和校验摘要，用于核对恢复结果。当前数据库发生变化后，重新执行导出即可更新 `data.sql`。图片维护工具不会修改该文件或加入旧演示数据。

## 验证

使用独立的 MySQL 临时库执行 `schema.sql` 和 `data.sql`，将16张业务表的记录数与字段校验摘要逐表比较；再次执行数据文件验证已有记录保持原值。验证后清理临时库，源业务库只做读取。
