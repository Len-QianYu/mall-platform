# 商品接口压测

本目录保存 `product.jmx`、`keywords.csv`、运行入口及 `sql/`。历史数据在 [压测归档](../../../docs/performance/README.md) 中只分普通查询 `baseline/`、加索引 `index/`、加 Redis `redis/` 三类。

当前数据版本为 `product-bench-v2-plush`：生成10万件 Claude、DeepSeek、GPT、Gemini 毛绒玩偶，分类名称与商城预设一致。包含8种款式、4种尺寸、19.90～199.90元的价格、库存与长尾销量；9万件上架，1万件下架。价格、库存、销量和时间使用稳定规则生成。

## 导入与清理

在仓库根目录的 PowerShell / CMD 中执行，默认使用 `api/.env` 的 `DB_NAME`（当前项目通常为 `mall_platform`）：

```powershell
# 导入10万件玩偶，准备图片，并清理商品缓存
.\api\bench\product\data.cmd seed

# 删除本版压测样品，并清理商品缓存
.\api\bench\product\data.cmd cleanup
```

需要 Java 21、Maven、已初始化的 MySQL 业务表、Redis 和 RustFS。命令自动准备 Java 依赖，读取 `.env` 的连接配置；Redis 使用同一文件中的数据库编号及认证配置。

图片优先复用目标库里同分类现有商品的主图；其他分类使用项目 `web/src/assets/ai-pals/` 下的4张玩偶图片，导入 RustFS 后通过 `/images/bench-plush-*.png` 访问。

样品占用 ID `1001～101000`，副标题标记为 `[product-bench-v2] 毛绒陪伴样品`。导入命令遇到该范围内的其他商品会停止；重复导入保留已生成的数据。清理仅删除该范围内带标记且无业务引用的样品，保留订单、购物车、秒杀、收藏和通知已引用的商品，并显示剩余数量。实验期间保留样品标记；图片可供下次导入复用。

正式压测建议使用独立数据库，并将被测后端指向该库；后端和数据命令使用相同的独立 `REDIS_DATABASE`，避免两套数据库共用商品缓存。结构文件 [schema.sql](sql/schema.sql) 只创建业务表：

```sql
CREATE DATABASE IF NOT EXISTS mall_product_bench CHARACTER SET utf8mb4;
USE mall_product_bench;
SOURCE C:/Code-AI/mall-platform/api/bench/product/sql/schema.sql;
```

```powershell
.\api\bench\product\data.cmd seed -Database mall_product_bench
.\api\bench\product\data.cmd cleanup -Database mall_product_bench
```

只执行 SQL 时，在 MySQL 客户端选择已经准备好的目标库和图片，再运行：

```sql
USE mall_platform;
SOURCE C:/Code-AI/mall-platform/api/bench/product/sql/bench-product.sql;
-- 清理时执行
SOURCE C:/Code-AI/mall-platform/api/bench/product/sql/cleanup-product.sql;
```

直接执行 SQL 会跳过已有 ID，但不会清理 Redis；推荐使用上面的 `data.cmd`。预览命令为 `data.cmd seed -DryRun`，只检查参数和图片路径。

## 运行压测

运行入口可以从任意目录调用，默认50并发、每场景60秒，先做10并发、每场景10秒预热：

```powershell
api\bench\product\run.cmd baseline 50 60
api\bench\product\run.cmd index 50 60
api\bench\product\run.cmd redis 50 60
api\bench\product\run.ps1 baseline 50 60 -DryRun
```

首个参数只接受 `baseline`、`index`、`redis`，用于选择归档类别；运行前自行准备该方案对应的索引和缓存配置。

每次输出到 `docs/performance/product/类别/runs/日期_时间-类别-随机后缀/`，北京时间命名，包含 `raw/`、`reports/`、`scripts/` 和 `sql/`。运行前保存测试计划、搜索词、数据工具及导入/清理 SQL 副本与哈希，并记录数据版本；原始采样和日志保留在本地忽略的 `raw/`，HTML 报告在 `reports/jmeter/`。SQL 副本记录准备脚本，运行入口不会自动重造数据库数据。

`JMETER_HOME` 可修改默认 JMeter 目录 `C:/Jmeter/apache-jmeter-5.6.3`。五个场景依次运行：默认列表、关键字搜索、销量列表、商品详情和分类列表。

搜索词与玩偶品牌、款式及尺寸对应；详情请求只随机选择本版数据的上架 ID，并校验业务成功。历史归档仍保存当时的数码、服饰等商品数据和旧计划，当前数据与历史指标应分别记录。
