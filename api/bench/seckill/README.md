# 秒杀压测

使用真实 HTTP、生产 RS256 JWT 编码与账号校验、Redisson、Redis Lua、MySQL 事务和订单通知。每个请求使用独立账号和请求号，只有最终返回本人订单 ID，且订单、账号和请求号通过独立 SQL 核验的请求计为成功下单；HTTP 202“排队中”只计为受理。

本工具创建随机命名的 `mall_seckill_bench_*` 数据库，并以所有权标记限制清理范围；保留 100,000 个普通账号及两个管理员。使用独立 Redis DB 15、HTTP 端口 8086。生产开发库不参与压测。支付和真实 MQ 网络传输不在本次测量范围；两种模式均使用相同的 MQ 发送桩，不消费开发环境队列。

基线是 Tomcat 同步执行下单。实验模式由 HTTP 请求线程读取 Redis 库存，有库存就提交到线程池的有界阻塞队列，立即返回 HTTP 202；工作线程执行原有独立订单事务。JMeter 使用真实、已认证的 `GET /order/seckill-result?requestId=...` 轮询，确认最终结果后才开始这个客户端的下一次购买。两轮使用相同源代码、数据、索引、10 个 Druid 连接、200 个 Tomcat 最大线程及 512 MiB 最大堆。普通订单继续同步执行。

根 [README](../../../README.md) 直接展示历史与最新对比；[历史等待落库方案](../../../docs/performance/seckill/thread-pool/reports/README.md) 与 [最新异步排队重测](../../../docs/performance/seckill/queued/reports/README.md) 分开保留。连接池故障和索引修复是历史诊断，两种正式模式包含同样的修复。

秒杀只分三类：`baseline/` 同步基线、`thread-pool/` 线程池等待落库、`queued/` 异步排队。各类首页直接列出对应正式结果，重跑与诊断收在 `raw/history/`。

后续成对实验放在 `docs/performance/seckill/queued/runs/日期-名称/`，同一次实验的同步对照与排队数据保存在该次 `raw/` 内，避免跨版本比较：

- `raw/`：账号输入、各轮采样、日志和数据库核验，保留原始记录，由 Git 忽略。
- `reports/`：可分享的报告、截图和经过凭据检查的采样压缩包。
- `sql/`：准备时复制的独立业务表结构及其 SHA-256（记录在 `raw/run.json`）。
- `scripts/`：数据生成脚本及各轮实际使用的 JMeter 计划副本。

`benchmark_data.py` 使用 [独立压测结构](sql/schema.sql)，并生成合成账号；不读取应用的实际业务数据快照。历史 SQL 来源说明保存在各批次的 `sql/README.md`，归档索引见 [压测归档](../../../docs/performance/README.md)。

## 准备

在 `api/` 目录执行。需要 Java 21、MySQL、Redis、JMeter 5.6.3，以及 Python 的 `pymysql` 和 `psutil`。

```powershell
mvn.cmd -DskipTests compile dependency:build-classpath "-Dmdep.includeScope=test" "-Dmdep.outputFile=target/seckill-benchmark-classpath.txt"
python bench/seckill/benchmark_data.py --run-dir ../docs/performance/seckill/queued/runs/2026-12-04-my-run/raw --users 100000
```

本次环境使用已有 Maven 缓存，构建时额外传入 `-o -s target/payment-maven-settings.xml`。其他环境使用自己的 Maven 仓库配置即可。

## 同条件对比

每个命令都先重建本次测试库中的订单、活动和商品数据，重新签发账号令牌并预热；先前的原始记录保留在对应目录。不要同时运行两种模式。默认 JMeter 目录为 `C:/Jmeter/apache-jmeter-5.6.3`，可通过 `--jmeter-home` 修改。

```powershell
# 持续落库：每轮 10,000 个独立账号、10,000 次请求、10,000 件配额。
python bench/seckill/run_benchmark.py --run-dir ../docs/performance/seckill/queued/runs/2026-12-04-my-run/raw --name baseline-sync --requests 10000 --warmup 2000 --threads 100
python bench/seckill/run_benchmark.py --run-dir ../docs/performance/seckill/queued/runs/2026-12-04-my-run/raw --name queued --requests 10000 --warmup 2000 --threads 100 --pool --workers 4 --queue 256

# 抢购：100,000 个独立账号争抢 1,000 件配额。售罄拒绝单独统计，不计为成功下单。
python bench/seckill/run_benchmark.py --run-dir ../docs/performance/seckill/queued/runs/2026-12-04-my-run/raw --name pressure-baseline-sync --requests 100000 --quota 1000 --warmup 2000 --threads 100
python bench/seckill/run_benchmark.py --run-dir ../docs/performance/seckill/queued/runs/2026-12-04-my-run/raw --name pressure-queued --requests 100000 --quota 1000 --warmup 2000 --threads 100 --pool --workers 4 --queue 256
```

每轮保存 JTL、不可变的 JMeter 计划副本、控制台日志、JVM 日志、每秒资源记录、源码摘要、启动参数和 SQL 核验结果。HTTP 连接持续复用，每条请求的 JWT 和请求号仍不同；防止每次迭代重建连接耗尽本机临时端口。账号 JWT 文件属于临时测试凭据，位于已被 Git 忽略的 `docs/performance/**/raw/` 中。

报告分开记录 POST 受理延迟、最终结果耗时和成功落库吞吐。JTL 的 `elapsed` 是提交 HTTP 响应时间；`endToEndMs` / `completionTimeMs` 是轮询得到最终结果的时间，`pollRequests` 统计额外查询次数。结果查询同样使用真实 JWT 与账号校验，轮询间隔为 250 ms。最终落库吞吐覆盖首笔提交到末笔最终结果被观察到的整段时间，包含队列排空及末次轮询。

每次运行的请求号包含运行目录摘要，避免复用前一轮的 Redis 终态结果。只读库存预筛选不预占配额，入队后仍可能售罄；售罄、队列容量拒绝和非预期失败分别统计。报告还核验库存守恒、购买限额、订单 ID / 用户 ID / 请求号、管理员通知数量，并记录源码、计划与原始 JTL 的 SHA-256。

## 报告和截图

```powershell
# 将后端回归日志保存为本次 raw/backend-tests.log；前端相关测试和构建日志按本次命名保存。
python bench/seckill/build_queue_report.py --run-dir ../docs/performance/seckill/queued/runs/2026-12-04-my-run/raw --output ../docs/performance/seckill/queued/runs/2026-12-04-my-run/reports --screenshots --dashboards --update-readme
```

本次完整复现与导出（运行目录保留在本机，报告可在 GitHub 查看）：

```powershell
python bench/seckill/build_queue_report.py --run-dir ../docs/performance/seckill/queued/raw --output ../docs/performance/seckill/queued/reports --screenshots --dashboards --update-readme
```

生成器先验证四轮 SQL 结果和样本摘要，再导出 Markdown、JSON、可复制的简历文案、四份不含 JWT 的原始 JTL 压缩包和真实 Chrome 截图。官方 JMeter 报告的响应时间对应提交接口；最终结果耗时另见对比表与 JTL 扩展字段。`build_report.py` 和 `finalize_report.py` 用于重新导出历史等待落库方案。报告工具会读取分类后的对应基线；新批次只读取本批次目录，不回退使用历史数据。

原始 JMeter 报告也可从各轮 `measured.jtl` 生成：

```powershell
java -jar C:/Jmeter/apache-jmeter-5.6.3/bin/ApacheJMeter.jar -g ../docs/performance/seckill/queued/runs/2026-12-04-my-run/raw/queued/measured.jtl -o ../docs/performance/seckill/queued/runs/2026-12-04-my-run/raw/queued/dashboard
```

## 回归

真实数据库回归使用自己创建的临时用户、商品、活动、请求，结束后清理对应数据。

```powershell
$env:TRADE_CONNECTION_POOL_TESTS = 'true'
$env:SECKILL_INTEGRATION_TESTS = 'true'
$env:ORDER_IDEMPOTENCY_INTEGRATION_TESTS = 'true'
# 从本工具创建的运行配置读取独立测试库名。
$benchConfig = Get-Content ../docs/performance/seckill/queued/runs/2026-12-04-my-run/raw/run.json -Raw | ConvertFrom-Json
$env:DB_NAME = $benchConfig.database
$env:REDIS_DATABASE = '15'
mvn.cmd test *> ../docs/performance/seckill/queued/runs/2026-12-04-my-run/raw/backend-tests.log
```

前端回归日志在 `web/` 目录生成：

```powershell
npm.cmd run test:unit -- --run src/__tests__/CheckoutView.spec.ts src/__tests__/SeckillView.spec.ts *> .seckill-queue-tests-final.log
npm.cmd run build *> .seckill-queue-build.log
```

生产开关为 `SECKILL_EXECUTOR_ENABLED`；工作线程数、队列容量、最长排队时间和终态结果缓存 TTL 分别通过 `SECKILL_EXECUTOR_WORKERS`、`SECKILL_EXECUTOR_QUEUE_CAPACITY`、`SECKILL_EXECUTOR_TIMEOUT`、`SECKILL_EXECUTOR_RESULT_TTL` 配置。超时重试必须复用原 `requestId`，已有幂等与库存事务继续生效。队列和处理中状态位于当前 JVM，单实例使用；终态缓存过期后查订单表，进程退出后尚未落库的请求需原号重试。
