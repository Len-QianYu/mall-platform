# 数据库 SQL 使用说明

已有数据库统一执行 [upgrade-latest.sql](upgrade-latest.sql)，当前合并到 2026-12-04 的全部数据库升级。执行前选择已有的商城业务库，脚本在该库补齐字段、表和索引，并创建或升级独立的 `mall_ai` 库。

## 已有数据库升级

在 Navicat、DBeaver 等工具中选择业务库，打开并执行整个 `upgrade-latest.sql`。MySQL 客户端也可以执行：

```sql
USE mall_platform;
SOURCE C:/Code-AI/mall-platform/api/src/main/resources/db/upgrade-latest.sql;
```

业务库名称不同时，将 `mall_platform` 换成实际名称；脚本通过 `DATABASE()` 使用当前选中的业务库，AI 库沿用项目的 `mall_ai` 配置。执行完成后重启 Java 服务。

统一文件涵盖个人资料、邮箱认证、下单幂等、退款申请、支付宝支付、秒杀、收藏与通知、多收货地址、知识库、会话记忆和聊天退款。省份、城市、旧收货地址改为逐字段检查，支持部分升级后继续补齐；会话与聊天退款中的重复表和字段定义已合并，同时补齐早期仅在 `schema.sql` 中添加的商品销量索引。

脚本不删除已有数据，不插入演示商品、订单或压测数据。完整有效的旧收货资料会迁入尚无地址簿记录的账号；已有地址和已删除地址均不被覆盖或恢复。字段和索引存在时跳过，可重复执行。MySQL DDL 逐条提交，执行遇到错误后应修复原因，再重新运行。

历史“千羽”账号提升为超级管理员的更新默认关闭。如仍需要该历史迁移，在同一数据库会话中执行：

```sql
SET @upgrade_legacy_super_admin = 1;
SOURCE C:/Code-AI/mall-platform/api/src/main/resources/db/upgrade-latest.sql;
SET @upgrade_legacy_super_admin = 0;
```

旧分功能升级 SQL 已删除，日常完整升级只执行 `upgrade-latest.sql`。后续数据库变更维护在统一文件中，并同步更新新库的 `schema.sql`。

命令行工具统一为 `api/tools/UpgradeDatabase.java`，在 `api/` 下的 PowerShell 中执行：

```powershell
mvn.cmd -q dependency:build-classpath "-Dmdep.outputFile=target/upgrade-classpath.txt"
$upgradeClasspath = (Get-Content -LiteralPath target/upgrade-classpath.txt -Raw).Trim()
java --class-path $upgradeClasspath tools/UpgradeDatabase.java
```

工具使用 `api/.env` 的数据库配置，并通过 Spring SQL 解析器处理注释和字符串中的分号。数据库测试运行前先完成统一升级，测试内部不执行迁移。

## 新建数据库与演示数据

- `schema.sql`：新建业务库和当前业务表结构。
- `upgrade-latest.sql`：在业务库建好后补齐独立 AI 库。
- `data.sql`：只在需要演示数据的新空库中单独执行。
- `bench-product.sql`：压测数据脚本，仅在测试环境单独使用。

## 合并验证

统一文件使用真实 MySQL 临时库验证最初六表版本、部分升级版本和当前版本：核对已有用户、商品、订单、流水、知识与会话数据保留，完整升级后有14张业务表、6张 AI 表，重复执行不改变已保存的数据；同时验证地址迁移和可选账号角色迁移。临时验证库执行结束后清理，开发库不被执行该统一升级脚本。
