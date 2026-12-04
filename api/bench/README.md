# 压测命令

PowerShell 命令在仓库根目录执行；SQL 段在 MySQL 客户端执行。本文件统一保存数据准备、压测、回归与报告命令。

## 导入测试数据

商品命令默认读取 `api/.env`；独立商品库可追加 `-Database mall_product_bench`。秒杀每次使用新的运行目录，自动创建独立测试库。

```powershell
# 商品：导入10万件玩偶，并准备图片、清理商品缓存
.\api\bench\product\data.cmd seed

# 秒杀：创建本次运行目录，准备10万个测试账号
$seckillRun = "docs/performance/seckill/queued/runs/$([DateTime]::UtcNow.AddHours(8).ToString('yyyy-MM-dd_HHmmss'))"
python api/bench/seckill/benchmark_data.py --run-dir "$seckillRun/raw" --users 100000
```

手工 MySQL 导入商品时，先选择目标压测库；图片准备和 Redis 缓存清理由上面的商品入口负责：

```sql
SOURCE C:/Code-AI/mall-platform/api/bench/product/sql/bench-product.sql;
```

## 删除测试数据

测试结束后执行。商品只删除带标记且无业务引用的样品；秒杀核验随机库名和归属标记后删除本次测试库，保留归档文件。新终端需先将 `$seckillRun` 设为待清理的运行目录。

```powershell
# 商品：删除压测样品，并清理商品缓存
.\api\bench\product\data.cmd cleanup

# 秒杀：删除本次拥有标记的独立测试库
python api/bench/seckill/benchmark_data.py --run-dir "$seckillRun/raw" --cleanup
```

手工 MySQL 清理商品的等效脚本：

```sql
SOURCE C:/Code-AI/mall-platform/api/bench/product/sql/cleanup-product.sql;
```

## 环境与准备

需要 Java 21、JMeter 5.6.3、MySQL、Redis、RustFS。Python 需安装秒杀工具依赖：

```powershell
python -m pip install pymysql psutil
```

商品独立库首次使用时初始化业务表；后端和商品数据命令使用同一数据库、同一独立 Redis DB，后端端口为8080。随后在顶部商品导入命令追加独立库参数。

```sql
CREATE DATABASE IF NOT EXISTS mall_product_bench CHARACTER SET utf8mb4;
USE mall_product_bench;
SOURCE C:/Code-AI/mall-platform/api/bench/product/sql/schema.sql;
```

秒杀工具使用 Redis DB 15、端口8086并自行启动测试后端。首次运行前准备 Java 类与依赖：

```powershell
Push-Location api
.\mvnw.cmd -DskipTests compile dependency:build-classpath "-Dmdep.includeScope=test" "-Dmdep.outputFile=target/seckill-benchmark-classpath.txt"
Pop-Location
```

## 商品压测顺序

三轮使用相同数据与后端启动方式。每轮先10并发预热，每场景10秒；正式50并发、每场景60秒。首个参数只选择归档类别，开始前手工调整压测库索引及后端缓存配置。

第一轮移除已有的销量索引，后端使用 `--spring.cache.type=none`：

```sql
DROP INDEX idx_sales ON product;
```

```powershell
.\api\bench\product\run.cmd baseline 50 60
```

第二轮建立销量索引，保持商品缓存关闭：

```sql
CREATE INDEX idx_sales ON product(sales);
```

```powershell
.\api\bench\product\run.cmd index 50 60
```

第三轮保留索引，后端使用 `--spring.cache.type=redis` 重启：

```powershell
.\api\bench\product\run.cmd redis 50 60

# 只预览路径和参数
.\api\bench\product\run.cmd baseline 50 60 -DryRun
.\api\bench\product\data.cmd seed -DryRun
```

新报告位于 `docs/performance/product/<类别>/runs/<运行编号>/reports/jmeter/index.html`，运行结束后打印完整路径。`JMETER_HOME` 可修改默认 JMeter 目录。

## 秒杀压测顺序

沿用顶部创建的 `$seckillRun`。先比较1万笔持续下单，再比较10万请求争抢1000件库存；每轮100并发、预热2000次，依次运行。

```powershell
python api/bench/seckill/run_benchmark.py --run-dir "$seckillRun/raw" --name baseline-sync --requests 10000 --warmup 2000 --threads 100
python api/bench/seckill/run_benchmark.py --run-dir "$seckillRun/raw" --name queued --requests 10000 --warmup 2000 --threads 100 --pool --workers 4 --queue 256
python api/bench/seckill/run_benchmark.py --run-dir "$seckillRun/raw" --name pressure-baseline-sync --requests 100000 --quota 1000 --warmup 2000 --threads 100
python api/bench/seckill/run_benchmark.py --run-dir "$seckillRun/raw" --name pressure-queued --requests 100000 --quota 1000 --warmup 2000 --threads 100 --pool --workers 4 --queue 256
```

当前 `--pool` 对应异步排队。旧版线程池等待落库方案需使用当时版本复测。每轮统计在 `raw/<轮次>/summary.json`，采样在 `measured.jtl`；HTTP 202 计为受理，成功以最终订单落库为准。

## 秒杀回归与报告

完整报告需要本次后端回归日志和前端测试、构建日志。以下命令临时使用秒杀测试库，完成后恢复当前终端的环境变量。

```powershell
$seckillRaw = (Resolve-Path "$seckillRun/raw").Path
$seckillConfig = Get-Content "$seckillRaw/run.json" -Raw | ConvertFrom-Json
if ($seckillConfig.database -notmatch '^mall_seckill_bench_[a-f0-9]{12}$') { throw '运行配置不是秒杀测试库' }
$benchEnvNames = @('DB_NAME','REDIS_DATABASE','TRADE_CONNECTION_POOL_TESTS','SECKILL_INTEGRATION_TESTS','ORDER_IDEMPOTENCY_INTEGRATION_TESTS')
$benchOldEnv = @{}
foreach ($benchEnvName in $benchEnvNames) { $benchOldEnv[$benchEnvName] = [Environment]::GetEnvironmentVariable($benchEnvName, 'Process') }
try {
    $env:DB_NAME = $seckillConfig.database
    $env:REDIS_DATABASE = '15'
    $env:TRADE_CONNECTION_POOL_TESTS = 'true'
    $env:SECKILL_INTEGRATION_TESTS = 'true'
    $env:ORDER_IDEMPOTENCY_INTEGRATION_TESTS = 'true'
    Push-Location api
    try { .\mvnw.cmd test *> (Join-Path $seckillRaw 'backend-tests.log') } finally { Pop-Location }
} finally {
    foreach ($benchEnvName in $benchEnvNames) { [Environment]::SetEnvironmentVariable($benchEnvName, $benchOldEnv[$benchEnvName], 'Process') }
}
Push-Location web
try {
    npm.cmd run test:unit -- --run src/__tests__/CheckoutView.spec.ts src/__tests__/SeckillView.spec.ts *> .seckill-queue-tests-final.log
    npm.cmd run build *> .seckill-queue-build.log
} finally { Pop-Location }
python api/bench/seckill/build_queue_report.py --run-dir "$seckillRun/raw" --output "$seckillRun/reports" --screenshots --dashboards
```

已有记录可重新导出；生成器会读取分类后对应版本的基线。

```powershell
python api/bench/seckill/build_queue_report.py --run-dir docs/performance/seckill/queued/raw --output docs/performance/seckill/queued/reports --screenshots --dashboards
python api/bench/seckill/finalize_report.py --run-dir docs/performance/seckill/thread-pool/raw --output docs/performance/seckill/thread-pool/reports
```

仅从本次请求采样生成 JMeter 图表：

```powershell
java -jar C:/Jmeter/apache-jmeter-5.6.3/bin/ApacheJMeter.jar -g "$seckillRun/raw/queued/measured.jtl" -o "$seckillRun/raw/queued/manual-dashboard-$(Get-Date -Format yyyy-MM-dd_HHmmss)"
```

仅验证秒杀清理入口的保护规则：

```powershell
python -B -m unittest discover -s api/bench/seckill -p test_benchmark_data.py
```

[商品工具说明](product/README.md) · [秒杀工具说明](seckill/README.md) · [商品结果](../../docs/performance/product/README.md) · [秒杀结果](../../docs/performance/seckill/README.md)
