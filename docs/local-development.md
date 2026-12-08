# 本地开发与联调

[返回项目首页](../README.md) · [Python 客服配置](../ai-project/README.md) · [数据库 SQL 说明](../api/src/main/resources/db/README.md)

本文保存本地启动、支付、邮箱、消息通知、库存与文件存储的详细操作说明。首次运行的主要步骤见[项目首页的快速开始](../README.md#quick-start)。

## 环境要求

- JDK 21+
- Node.js `^22.18.0 || >=24.12.0`（与 `web/package.json` 一致）
- Python 3.12+ 与 uv（运行智能客服）
- Maven 3.9+
- MySQL 8（本机安装）
- Docker Desktop（运行 Redis、RocketMQ、RustFS）

## 本地依赖（Redis + RocketMQ + RustFS）

```bash
docker compose up -d     # 仓库根目录执行：Redis 8.10 + RocketMQ 5.5 + RustFS 1.0
docker compose stop      # 停止
```

端口：Redis **6379**、RocketMQ NameServer **9876** / Broker **10911** / Proxy gRPC **8081**、RustFS S3 API **9000** / 控制台 **9001**（`/rustfs/console/`），均只绑定 127.0.0.1。更多命令见 [`docker-compose.yml`](../docker-compose.yml) 顶部注释。

## 后端（api/）

数据库初始化与升级统一按顺序执行 [`schema.sql`](../api/src/main/resources/db/schema.sql)、[`data.sql`](../api/src/main/resources/db/data.sql)。前者创建或补齐业务库与 `mall_ai` 结构，后者恢复当前业务库的实际数据快照；有数据的业务库会跳过恢复，重复执行保留已有数据。快照通过 [`ExportDatabaseData.java`](../api/tools/ExportDatabaseData.java) 只读同步，命令行工具 [`UpgradeDatabase.java`](../api/tools/UpgradeDatabase.java) 依次执行结构与数据文件，具体方法见 [数据库 SQL 说明](../api/src/main/resources/db/README.md)。

已有数据库接入个人资料地点功能时，先执行 [`schema.sql`](../api/src/main/resources/db/schema.sql)，为 `user` 表新增省份和城市列，再重启后端。新建库的 [`schema.sql`](../api/src/main/resources/db/schema.sql) 已包含这两个字段。

个人中心的“收货地址”页签支持保存多个地址，新增、编辑、删除和设为默认；每个地址可填写标签、手机号和详细地址。确认订单页默认选中默认地址，可通过下拉框切换，刷新和失败重试保留所选地址，普通购买、购物车和秒杀均使用所选地址的订单快照。收货人继续使用当前账号的用户名。`schema.sql` 包含地址簿结构，`data.sql` 只保存当前数据库中的实际地址记录。升级命令、接口与验证见 [多收货地址](shipping-addresses.md)。

后端依赖 RocketMQ，启动前先执行 `docker compose up -d`；首次使用还要建一次 Topic 和消费组（命令见 [`docker-compose.yml`](../docker-compose.yml) 顶部注释）。

```bash
cd api
./mvnw spring-boot:run        # Windows 下使用 mvnw.cmd spring-boot:run
```

下单后 15 分钟未支付的订单会自动取消并回补库存（RocketMQ 延时消息 + 定时扫描兜底），时长可用 `ORDER_PAY_TIMEOUT` 调整。

下单接口 `POST /order/create` 必须携带 `requestId`（16～64 位字母、数字、下划线或连字符）。前端为每次结算生成请求号，网络失败和刷新后的重试复用原请求号，成功后再次购买生成新号。同一用户、同一请求号和相同内容会返回已有订单；同号不同内容会被拒绝。后端按「查库幂等 → Redisson 分布式锁 → 锁内再次查库 → 独立事务下单 → 提交后解锁」处理，数据库唯一索引兜底，库存、订单、明细和购物车操作一起提交或回滚。

已有数据库先执行 [`schema.sql`](../api/src/main/resources/db/schema.sql)，增加 `orders.request_id`、`request_hash` 和 `(user_id, request_id)` 唯一索引，再重启后端；脚本可重复执行，旧订单保持为空，新建库的 `schema.sql` 已包含这些字段。Redis 不可用时新下单返回可重试的业务错误，已完成请求仍能按请求号查库返回；等锁时间可用 `ORDER_CREATE_LOCK_WAIT` 调整，默认 3 秒，持锁期间由 Redisson watchdog 自动续期。

下单的真实 Redis / MySQL 并发验证可在 PowerShell 中设置 `$env:ORDER_IDEMPOTENCY_INTEGRATION_TESTS = 'true'` 后运行后端测试。测试使用随机请求号和临时商品，结束后清理自己创建的订单和商品；真实消息消费、超时扫描及支付对账均禁用。

前台商品列表、详情、分类缓存在 Redis（`127.0.0.1:6379`，可用 `REDIS_HOST` / `REDIS_PORT` 修改）；Redis 没启动时后端照常运行，只是每次都查库。

## 商品收藏与通知

商城顶栏的通知铃铛位于主题切换和购物车之间，显示未读数量，点击展开最近 8 条通知，下拉框底部可进入 `/notifications`。商品详情页的爱心收藏按钮与“加入购物车”“立即购买”位于同一行，用户菜单的“我的收藏”进入 `/favorites`，可在收藏列表中取消收藏；下架商品保留在收藏列表中，重新上架后提醒。收藏关系按账号持久化，游客点击详情页的爱心先登录。

管理员编辑商品价格或把商品从下架改为上架时，后端按实际变化生成 `LISTED`、`PRICE_DROP`、`PRICE_RISE` 事件。价格数值不变、重复上架、改名或库存增减不发通知；一次修改同时上架和变价会分别提醒。商品修改与事件在同一数据库事务中提交，发件箱默认每 2 秒经 RocketMQ 发送，失败重试；消费者将通知落库后通过 WebSocket 推送在线用户。事件处理标记和 `(event_id, user_id)` 唯一索引防止重复消费，通知保留商品名、图片及变价前后的价格快照。

只提醒事件发生之前已收藏且消费时仍在收藏的用户，取消后重新收藏不会补发旧事件。通知中心支持全部/未读筛选、单条已读、全部已读和查看商品；离线消息在登录或重连后查询恢复，断线自动重连，退出登录关闭连接并清空角标。单条和全部已读只操作 JWT 对应账号，也同步该账号的其他在线页面。

管理端顶栏也提供通知铃铛和 `/admin/notifications` 通知中心。买家提交普通、购物车或秒杀订单成功后，向当时启用的管理员和 super管理员分别保存一条新订单通知，展示订单号、买家姓名及用户名、订单金额；点击通知或实时提醒会标为已读并打开 `/admin/orders?orderId=...` 的订单详情抽屉。每位管理员的已读状态独立，普通买家无权访问 `/admin/notification` 接口。

新订单通知与订单、明细和库存处于同一数据库事务，提交后复用通知 WebSocket 推送，无需新增 RocketMQ Topic。回滚不留通知，同一 `requestId` 重试不重复提醒；离线、推送失败或提交后进程中断时，已保存的通知在登录、重连或刷新时恢复。只提醒新提交的订单，不补发历史订单。

已有数据库先执行 [`schema.sql`](../api/src/main/resources/db/schema.sql)，新增 `order_notification` 表，再重启后端；脚本可重复执行，新建库的 `schema.sql` 已包含该表。

管理员发货成功后，订单买家会在商城通知铃铛、通知中心和实时弹窗收到“已发货”通知，展示订单号、金额和发货时间，点击可标为已读并打开自己的订单详情。发货通知与订单状态在同一事务中保存，提交后推送；离线时保留通知，登录、重连或刷新后恢复。只通知对应订单买家，重复发货或发货失败不重复提醒，回滚不留通知。

已有数据库先执行 [`schema.sql`](../api/src/main/resources/db/schema.sql)，新增 `order_shipment_notification` 表，再重启后端；脚本可重复执行，不补发历史订单，新建库的 `schema.sql` 已包含该表。商城 `/notification` 将商品通知与发货通知按时间合并分页，并统一未读数量和全部已读；单条发货通知的 `/notification/read` 请求携带 `{id, type: "ORDER_SHIPPED"}`，避免与商品通知相同 ID 的记录混淆。复用现有 WebSocket，无需新增消息 Topic。

在 `api/` 的 PowerShell 中设置 `$env:ORDER_NOTIFICATION_INTEGRATION_TESTS = 'true'`，运行 `mvn.cmd -Dtest=OrderNotificationIntegrationTests test`，可验证真实 HTTP / MySQL / Redis / WebSocket 链路，包括两个管理员角色、同账号多个页面、离线记录、幂等重试、读状态隔离和失败回滚。测试使用随机端口与临时账号、商品，关闭真实消息及定时任务，并在结束后清理自身数据。

已有数据库先执行 [`schema.sql`](../api/src/main/resources/db/schema.sql)，新增 `product_favorite`、`product_notification_event`、`product_notification` 三张表，再重启后端；脚本可重复执行，新建库的 `schema.sql` 已包含这些表。首次使用还需要创建普通消息 Topic 和消费组：

```bash
docker compose exec rmqbroker sh mqadmin updateTopic -n rmqnamesrv:9876 -c DefaultCluster -t product-notification -a +message.type=NORMAL
docker compose exec rmqbroker sh mqadmin updateSubGroup -n rmqnamesrv:9876 -c DefaultCluster -g product-notification-consumer
```

WebSocket 使用 `POST /notification/socket-ticket` 将 JWT 换成 30 秒内有效的一次性短票，再连接 `/ws/notifications?ticket=...`，连接 URL 不携带 JWT 或客户端指定的用户 ID，JWT 到期后关闭连接。允许的前端 Origin 默认是 `http://localhost:5173` 和 `http://127.0.0.1:5173`，部署或修改前端端口时通过 `NOTIFICATION_ALLOWED_ORIGINS` 配置（多个地址逗号分隔）。HTTPS 前端使用 WSS，反向代理须转发 WebSocket Upgrade。

当前实时连接在单个后端进程中管理，适用于本项目的单实例部署；多个实例共享消费组时通知记录仍会保存，但实时推送需要另加跨实例广播。数据库测试默认关闭真实商品通知消息及发件箱扫描，以免消费开发环境消息。

真实 RocketMQ / WebSocket 链路测试使用独立 Topic `product-notification-test` 和消费组 `product-notification-test-consumer`，须先按上面的命令替换名称创建。然后在 `api/` 的 PowerShell 中设置 `$env:PRODUCT_NOTIFICATION_INTEGRATION_TESTS = 'true'`，运行 `mvn.cmd -Dtest=ProductNotificationMqIntegrationTests test`。测试使用随机商品和账号标识，验证三类实时提醒、短票重放拒绝、离线通知与已读隔离，结束后清理自身数据；不扫描或消费开发环境队列。

## 库存调整与秒杀

后台“商品管理”的编辑表单只修改商品信息；补货、减少库存通过列表里的“库存”操作完成。`POST /admin/product/stock` 接收 `{id, delta}`，按提交时的当前库存原子增减，拒绝零增量、负库存和整数溢出。旧客户端即使在商品编辑请求里发送 `stock`，也不会覆盖下单已扣减的库存。

商城 `/seckill` 提供秒杀活动筛选、倒计时、秒杀价、剩余配额和每人限购提示；首页和顶栏均有入口。管理员在 `/admin/seckill` 选择上架商品，配置活动价、配额、限购数量和起止时间。创建时把配额从普通库存划拨到独立的秒杀库存，活动价必须低于当前售价；关闭或到期后自动归还未售配额，默认每 30 秒扫描。

秒杀结算复用收货地址、订单和支付流程：`POST /order/create` 额外携带 `seckillActivityId`，只允许单独结算一个活动商品。价格由服务端确定，活动 ID 参与请求内容哈希；同号同内容的失败重试、刷新和响应丢失仍返回已有订单。取消和退款释放限购额度；活动开放时归还秒杀配额，关闭或结束后归还普通库存。

Redis Lua 把库存检查、每人额度检查、请求预占和扣减合并执行，数据库用活动库存条件更新、用户额度条件更新和订单唯一索引作最终校验。Redis 预扣缓存固定 10 秒过期，数据库失败显式补偿，进程崩溃或缓存重建不会绕过数据库防超卖与限购；Redis 预扣与数据库不构成跨系统事务。Redis 不可用时新秒杀订单返回可重试的错误。

用户发起秒杀后，请求线程先读取 Redis 库存；有库存就提交到线程池的有界 `LinkedBlockingQueue`，立即返回 HTTP 202、`state=QUEUED` 和“排队中”。默认 4 个工作线程、256 个排队任务，满载立即返回 503。工作线程执行 Redis Lua 预扣和原有订单事务，前端通过 `GET /order/seckill-result?requestId=...` 查询本人结果，确认成功后跳转支付页。库存预检查只筛选请求，入队不扣库存；最终仍可能因售罄、限购或事务失败而失败。

同号同内容的排队重试共用任务，已完成订单可按请求号恢复；库存缓存缺失时从数据库加载快照，Lua 初始化不覆盖并发扣减。终态结果默认在 Redis 保存 10 分钟，过期后查订单表；队列和正在处理的请求保存在当前 JVM，适用于单实例。进程异常退出后，未落库任务需复用原请求号重试；多实例需要请求与轮询路由到同一实例，或进一步使用持久化消息队列。关闭 `SECKILL_EXECUTOR_ENABLED` 可复现同步基线，线程数、队列容量、最长排队时间、结果缓存时间分别通过 `SECKILL_EXECUTOR_WORKERS`、`SECKILL_EXECUTOR_QUEUE_CAPACITY`、`SECKILL_EXECUTOR_TIMEOUT`、`SECKILL_EXECUTOR_RESULT_TTL` 调整。普通下单继续同步执行。

事务管理器只对真实事务绑定同步资源，避免 `NOT_SUPPORTED` 的幂等预查询占用连接后，`REQUIRES_NEW` 再申请第二条连接导致满池等待。管理员通知使用用户 `(role, status)` 索引，已有库执行 [`schema.sql`](../api/src/main/resources/db/schema.sql)。订单号与支付号使用秒级时间加 64 位随机后缀，分别为 30、31 字符，现有 32 字符数据库列即可存储。

10 万账号、持续下单与限量抢购的压测工具见 [`api/bench/seckill/README.md`](../api/bench/seckill/README.md)，历史结果见 [`2026-11-28 线程池前后对比`](performance/seckill/thread-pool/reports/README.md)，当前方案见 [`2026-11-29 异步排队重测`](performance/seckill/queued/reports/README.md)。根 README 下方直接展示对比表和简历文案。测试使用独立 MySQL 库和 Redis DB，不消费开发环境 MQ 消息；分别统计受理延迟、最终结果、成功落库吞吐、售罄拒绝和库存核验，支付与 MQ 网络传输不计入指标。

已有数据库先执行 [`schema.sql`](../api/src/main/resources/db/schema.sql)，增加 `seckill_activity`、`seckill_purchase`、订单明细活动字段和索引，脚本可重复执行；新建库直接使用 `schema.sql`。真实 Redis / MySQL 并发验证的运行步骤统一见 [秒杀回归命令](../api/bench/README.md)，覆盖抢完库存、不同请求号限购、数据库兜底、失败补偿、取消、退款和到期回补。测试禁用真实消息和定时任务，只清理自己创建的随机数据。

头像、商品图片上传到 RustFS（AWS SDK for Java 2.x，S3 path-style 访问），默认使用 `mall-uploads` 私有桶，首次上传会自动创建。上传接口保持 `POST /upload/avatars`（需登录）和 `POST /upload/images`（仅管理员），支持 JPG / PNG / GIF / WEBP，单个文件不超过 5MB；扩展名和 Content-Type 按文件内容识别。返回的 `/avatars/...`、`/images/...` 由后端从 RustFS 读取，前端和数据库仍保存这些稳定路径。连接信息可在 `api/.env` 里通过 `RUSTFS_*` 修改（见 [`api/.env.example`](../api/.env.example)）；RustFS 暂未启动时后端仍可启动，上传或读取文件返回 503。

已有本地上传文件时，先迁移到 RustFS 再重启后端。以下命令在 `api/` 下的 PowerShell 中执行，最后的目录替换成原来的 `UPLOAD_ROOT`（原默认目录为 `$env:USERPROFILE/mall-platform/uploads`）：

```powershell
.\mvnw.cmd -DskipTests compile dependency:build-classpath "-Dmdep.outputFile=target/rustfs-classpath.txt"
$rustfsClasspath = (Get-Content -Raw target/rustfs-classpath.txt).Trim() + ';target/classes'
java --class-path $rustfsClasspath tools/MigrateUploads.java D:/mall-platform/uploads
```

迁移工具读取 `api/.env` 中的 `RUSTFS_*`，保留 `avatars/`、`images/` 下的文件名，并用 SHA-256 核对迁移内容；不改数据库、不删除原文件，重复执行会跳过已存在的对象。迁移后 `UPLOAD_ROOT` 不再参与后端存储。

后端测试用 `.\mvnw.cmd test`。需要验证真实 RustFS 时，在 PowerShell 中先设置 `$env:RUSTFS_INTEGRATION_TESTS = 'true'` 再运行测试；集成测试使用独立的随机桶并自动清理，覆盖上传、读取、私有访问和迁移条件写入。

服务默认端口 **8080**。
数据库连接池监控（Druid）：<http://127.0.0.1:8080/druid/>，只允许本机访问，默认账号 druid / druid123（可在 `api/.env` 里改）。
打包命令：`./mvnw clean package`。

## 支付宝沙箱支付

已接入支付宝官方 SDK：下单后跳转收银台，付款返回后主动查询确认支付；异步通知通过 RSA2 验签，并校验应用、金额和交易号。查询与回调共用事务，重复通知不会重复累计销量。管理端支付流水可查看和搜索第三方交易号。

已有数据库先执行 [`schema.sql`](../api/src/main/resources/db/schema.sql)，增加 `payment.trade_no` 及索引；脚本可重复执行，不改动已有流水。新建库的 `schema.sql` 已包含这些字段。

在被 Git 忽略的 `api/.env` 中填写 `ALIPAY_APP_ID`、`ALIPAY_APP_PRIVATE_KEY`、`ALIPAY_PUBLIC_KEY`，设置 `ALIPAY_ENABLED=true` 后重启后端。配置模板见 [`api/.env.example`](../api/.env.example)，网关默认使用支付宝沙箱；可选的 `ALIPAY_SELLER_ID` 用于额外校验回调收款方。

支付宝 SDK 的原始请求日志已关闭，避免记录包含签名的请求 URL；业务日志记录操作与错误码。

| 接口                                                    | 用途                                                              |
| ------------------------------------------------------- | ----------------------------------------------------------------- |
| `GET /payment/methods`                                  | 查询当前启用的支付方式                                            |
| `POST /payment/pay`，JSON `{orderId, method: "ALIPAY"}` | 创建或复用待支付流水，返回 `payment` 和 `payUrl`                  |
| `GET /payment/query?orderId=...`                        | 查询支付宝，同步订单与流水，返回 `order`、`payment`、`paid`       |
| `POST /payment/alipay/notify`                           | 支付宝异步通知，免 JWT，验签后返回纯文本 `success` / `failure`    |
| `POST /order/refund`                                    | `{id, reason}` 提交本人退款申请，保存理由和申请时间，等待后台审核 |
| `POST /admin/order/refund`                              | `{id}` 同意退款申请，支付宝确认原路退款后更新订单、流水和库存     |

操作：提交订单 → 选择支付宝 → 使用**沙箱买家账号**付款 → 返回商城查看订单；未确认时可点“查询支付结果”。默认返回地址为 `http://localhost:5173/payment/return`，通过 `ALIPAY_RETURN_URL` 修改为实际前端地址，浏览器地址和配置应使用同一域名。

`localhost` 无法接收支付宝服务器的异步通知。本机开发通过返回页主动查询和每分钟定时对账同步结果；对账按流水 ID 分页轮询，每轮最多 100 条，查询失败的流水在下一次循环重试，后续流水仍会继续处理。同一订单的旧流水也按其支付流水号查询，重复收款会自动退款。需要验证异步通知时，把 `ALIPAY_NOTIFY_URL` 配置为公网可达的 `/payment/alipay/notify` 地址。取消和超时处理先查询、关闭未付款交易；取消后才打开旧支付链接并完成的付款会自动原路退款。退款失败不会修改本地订单和库存，重试使用同一退款请求号。

支付宝默认关闭，模拟支付默认保留。正式收款时配置正式应用、密钥和 `ALIPAY_GATEWAY_URL=https://openapi.alipay.com/gateway.do`，并设置 `PAYMENT_MOCK_ENABLED=false`。定时对账可通过 `PAYMENT_RECONCILE_ENABLED=false` 关闭；后端应用上下文和支付数据库测试会禁用真实消息消费、定时对账，并回滚测试数据。

用户可在订单详情页的订单信息卡片右下方，为已支付、未发货的订单选择退款理由并提交申请；“我的订单”列表通过“订单详情”进入申请页面。理由包含不想要了、拍错或重复下单、找到更优惠的价格、发货太慢、其他原因。提交后显示“退款待审核”，保留首次申请时间，此时订单保持已支付，暂不退款、回补库存或扣回销量，并暂停发货。管理员与 super管理员在订单列表和详情查看退款理由、申请时间，勾选“只看待审核退款”筛选申请，点击“同意退款”后执行全额原路退款。成功后订单改为已退款，普通或秒杀库存及销量按原逻辑调整；失败保留申请供重试，重复提交不覆盖理由和时间，重复同意不重复退款或回补。

已有数据库执行 [`schema.sql`](../api/src/main/resources/db/schema.sql) 后重启后端，其中包含 `orders.refund_reason`、`refund_requested_at` 和筛选索引。脚本可重复执行，历史订单不补造申请记录；新建库的 `schema.sql` 已包含字段。也可在 `api/` 的 PowerShell 中运行以下统一升级工具，它读取当前项目的数据库配置，执行全部数据库升级：

```powershell
.\mvnw.cmd -DskipTests compile dependency:build-classpath "-Dmdep.outputFile=target/refund-classpath.txt"
$refundClasspath = (Get-Content -Raw target/refund-classpath.txt).Trim() + ';target/classes'
java --class-path $refundClasspath tools/UpgradeDatabase.java
```

`OrderRefundPersistenceTests` 验证真实 MySQL 下的申请理由与时间、审核前库存和流水保持不变、禁止发货、归属校验、状态限制、待审核筛选、重复审批及第三方退款失败。测试数据随事务回滚，支付宝及消息消费均替换为模拟依赖。

## 前端（web/）

```bash
cd web
npm install
npm run dev        # 开发服务器，默认端口 5173
```

打包命令：`npm run build`（类型检查 + 生产构建）

后台仪表盘新增“分类销量”，按商品当前分类展示近期售出件数和每日折线图，支持近 7 天、近 30 天（含今天），与销售趋势共用时间范围。统计汇总订单明细的 `quantity`，按订单 `paid_at` 归属日期，仅计入 `PAID`、`SHIPPED`、`COMPLETED`，退款后从原支付日期的销量中扣除；不使用商品累计销量或订单笔数。下架商品也参与统计，零销量分类和日期保留，缺失商品或空分类归入“未分类”。数据通过现有 `GET /admin/dashboard?days=7|30` 的 `categorySales` 返回，图例可显示或隐藏各分类曲线。

## 个人中心与头像

商城与后台共用个人中心页面，支持基本资料、修改密码和多收货地址。头像下方“随机头像”按钮会打开预览弹窗，自动从 `web/src/assets/random/` 选择图片，可再次随机或取消；确认后调用 `/upload/avatars` 保存到当前账号并同步登录缓存。点击头像区域仍可上传自定义图片，头像更新独立于基本资料保存。

## 邮箱绑定、邮箱登录与找回密码

在商城或管理端的“个人中心”点击“绑定邮箱”，输入当前密码，获取邮件中的 6 位验证码后确认绑定。已绑定的邮箱可以在登录页选择“邮箱登录”，使用邮箱与密码登录；管理员和超级管理员仍选择“管理员登录”入口。绑定成功会更新当前页面的登录凭据。

登录页“忘记密码”打开找回表单，填写已绑定邮箱、邮件验证码和两次新密码。重置成功后返回邮箱登录，密码输入框保持为空；旧密码、旧 JWT 和旧通知连接的授权失效。资料中原有但未验证的邮箱需要先完成绑定验证。

QQ 发信账号在 `api/.env` 中配置（本文件被 Git 忽略）。QQ 邮箱网页版“设置→账户”开启 SMTP 后取得授权码，`MAIL_PASSWORD` 使用授权码，不能使用 QQ 登录密码：

```properties
MAIL_HOST=smtp.qq.com
MAIL_PORT=465
MAIL_USERNAME=你的QQ邮箱地址
MAIL_PASSWORD=QQ邮箱SMTP授权码
MAIL_SSL_ENABLED=true
MAIL_STARTTLS_ENABLED=false
```

验证码 10 分钟有效，同一邮箱 60 秒后可重发，最多 5 次错误尝试，只能成功使用一次；每小时每个邮箱最多发送 5 次、每个 IP 最多 20 次。验证码按用途、账号和登录版本隔离，在 Redis 中仅保存 HMAC；SMTP 或 Redis 不可用时会提示重试。多个后端实例须设置相同的随机 `EMAIL_CODE_SECRET`（至少 32 字节）；单实例未填写时在启动时安全生成，重启后需要重新获取验证码。

已有数据库执行 [`schema.sql`](../api/src/main/resources/db/schema.sql)，新增邮箱验证状态、登录版本及已验证邮箱唯一索引；脚本可重复执行，旧邮箱资料保留，未验证的历史邮箱可以重复。新建库已包含这些字段。本地辅助工具 [`UpgradeDatabase.java`](../api/tools/UpgradeDatabase.java) 从 `api/.env` 读取连接信息，使用 MySQL JDBC 驱动作为 classpath，在 `api/` 下执行即可应用此脚本。

| 接口                                | 用途                                                                               |
| ----------------------------------- | ---------------------------------------------------------------------------------- |
| `POST /login`                       | 发送 `{username, password, role}` 或 `{email, password, role}`，两种账号字段二选一 |
| `POST /account/email/code`          | 登录后用当前密码获取绑定验证码，发送 `{email, password}`                           |
| `POST /account/email/bind`          | 登录后确认绑定，发送 `{email, password, code}`，返回新的 `{user, token}`           |
| `POST /account/password-reset/code` | 匿名获取找回验证码，发送 `{email}`，统一返回受理信息                               |
| `POST /account/password-reset`      | 匿名重置密码，发送 `{email, code, newPassword}`，成功后重新登录                    |

在 `api/` 中设置 `EMAIL_AUTH_INTEGRATION_TESTS=true` 后运行 `mvnw.cmd test -Dtest=EmailAccountIntegrationTests`，可验证真实 MySQL / Redis / JWT 全链路，覆盖验证码重复与并发消费、邮箱大小写及空白归一化、并发绑定唯一性、改绑后旧邮箱找回失效，以及重置后旧密码和登录令牌失效。测试不发送外部邮件；普通用例数据库写入回滚，并发用例使用临时账号并在结束后清理；Redis 使用随机测试命名空间并清理自身数据。设置 `SMTP_CONNECTION_TESTS=true` 后运行 `mvnw.cmd test -Dtest=SmtpConnectionTests` 可检查本地发信配置的 TLS 连接与认证，此检查也不发送邮件。
