<div align="center">
  <img src="web/src/assets/logo/logo.png" alt="Prompt Pals" width="520" />
  <h1>Prompt Pals</h1>
  <p><b>电商平台 · AI 智能客服 · 知识库管理</b></p>
  <p>Java + Vue + Python，让购物、业务查询与人工服务在同一个项目中协作。</p>
  <p>
    <a href="https://github.com/Len-QianYu/mall-platform/stargazers"><img src="https://img.shields.io/github/stars/Len-QianYu/mall-platform?style=flat-square" alt="GitHub stars" /></a>
    <a href="https://github.com/Len-QianYu/mall-platform/forks"><img src="https://img.shields.io/github/forks/Len-QianYu/mall-platform?style=flat-square" alt="GitHub forks" /></a>
    <img src="https://img.shields.io/badge/Java-21-ED8B00?style=flat-square&amp;logo=openjdk&amp;logoColor=white" alt="Java 21" />
    <img src="https://img.shields.io/badge/Vue-3-4FC08D?style=flat-square&amp;logo=vuedotjs&amp;logoColor=white" alt="Vue 3" />
    <img src="https://img.shields.io/badge/Python-3.12%2B-3776AB?style=flat-square&amp;logo=python&amp;logoColor=white" alt="Python 3.12+" />
  </p>
  <p>
    <a href="#introduction">项目简介</a> ·
    <a href="#features">核心功能</a> ·
    <a href="#architecture">系统架构</a> ·
    <a href="#quick-start">快速开始</a> ·
    <a href="#evidence">验证与压测</a> ·
    <a href="#documentation">文档导航</a>
  </p>
</div>

<a name="introduction"></a>

## 📖 项目简介

Prompt Pals 是一个面向 AI 全栈开发的个人作品集项目，包含商城前台、管理后台、Python 智能客服和人工客服工单。商城提供商品浏览、购物车、下单、支付、物流与售后；智能客服通过业务工具查询真实商品和本人订单，通过 RAG 回答已发布的商城规则。

项目采用 **Java 单体后端 + Vue 3 前端 + 独立 Python 客服服务**。Java 管理业务数据、身份权限和事务；Python 负责工具调用、文档解析、向量检索与流式回答。

<a name="features"></a>

## ✨ 核心功能

| 模块          | 已实现能力                                                                                           |
| ------------- | ---------------------------------------------------------------------------------------------------- |
| 🛍️ 商城购物   | 商品搜索与排序、收藏、购物车、多收货地址、订单分类、支付宝沙箱支付、模拟物流与退款申请               |
| 🧑‍💼 管理后台   | 仪表盘与分类销量、用户和商品管理、独立库存调整、秒杀活动、订单发货、退款审核与站内通知               |
| 🤖 智能客服   | 多轮预算与分类筛选、商品指代、本人订单查询、带来源的规则问答、退款确认、SSE 流式回复与会话恢复       |
| 📚 知识库     | 手工文本、TXT / PDF 导入、版面与表格解析、扫描页 OCR、可选图形理解、原文件与切片核对、版本发布与停用 |
| 🎧 人工客服   | 用户填写问题并转人工、近期脱敏对话附带、管理员接单与回复、原聊天窗口实时交流、工单状态与消息通知     |
| 👤 账号与界面 | 用户与管理员权限、邮箱绑定与登录、验证码找回密码、随机头像与自定义上传、中英文切换和深色模式         |
| 🛠️ 客服管理   | DeepSeek 优先与魔搭千问保底、模型状态、Vue Flow 工具开关、按需开启运行追踪与修改时评测               |

聊天内退款先展示确认卡片，用户确认后才提交申请，实际退款由管理员审核。物流轨迹为模拟数据，支付默认使用沙箱或模拟方式。

## 🧭 功能体验

| 体验方向   | 操作入口                      | 可以验证的流程                                         |
| ---------- | ----------------------------- | ------------------------------------------------------ |
| 购物与售后 | 商城商品页、`/orders`         | 选购 → 地址选择 → 下单支付 → 查看物流 → 申请退款       |
| 智能导购   | 商城客服窗口                  | 按预算找商品 → 调整分类和排序 → 追问候选库存或本人订单 |
| 规则问答   | `/admin/knowledge` 与商城客服 | 导入规则 → 核对原文与切片 → 发布版本 → 查看回答来源    |
| 人工服务   | 商城客服与 `/admin/support`   | 填写问题 → 转人工 → 管理员接单 → 实时回复 → 解决工单   |

<a name="architecture"></a>

## 🏗️ 系统架构

```mermaid
flowchart LR
    Web["Vue 3<br/>商城 / 管理后台"]
    Java["Java 21 · Spring Boot<br/>业务 API / 权限 / 事务"]
    Python["Python · FastAPI · LangGraph<br/>智能客服 / 文档处理"]
    DB[(MySQL)]
    Cache[(Redis)]
    MQ[RocketMQ]
    Files[RustFS]
    Vector[(Chroma)]
    Model[DeepSeek / 魔搭千问]
    Embedding[Embedding 服务]

    Web -->|业务 API| Java
    Web -->|SSE 流式对话| Python
    Java -->|业务与会话数据| DB
    Java -->|缓存与幂等锁| Cache
    Java -->|延时消息与商品通知| MQ
    Java -->|原文件与图片| Files
    Java -->|解析与索引| Python
    Python -->|商品与本人订单查询| Java
    Python -->|直接写入与检索| Vector
    Python -->|工具调用与回答| Model
    Python -->|生成向量| Embedding
```

**Python 直接连接 Chroma，商品和订单数据通过 Java API 获取。** Java 收口身份校验、订单归属与业务操作，原文件保存在 RustFS 私有桶；模型密钥配置在 Python 服务端。

Java 对外可启用 HTTPS / HTTP/2，同时保留本机 HTTP/1.1 入口供 Python 调用，配置见 [HTTP 协议说明](docs/http-protocols.md)。

## 🧰 技术栈

| 层次           | 技术                                                                        |
| -------------- | --------------------------------------------------------------------------- |
| 前端           | Vue 3、TypeScript、Vite、Pinia、Vue Router、Element Plus、Vue Flow          |
| Java 后端      | Java 21、Spring Boot 4.1、MyBatis-Plus、Druid、Maven                        |
| 数据与基础设施 | MySQL、Redis、Redisson、RocketMQ、RustFS                                    |
| Python 客服    | Python 3.12+、FastAPI、LangChain、LangGraph、Chroma、PyMuPDF、Tesseract OCR |
| 验证与实验     | Vitest、Java 测试、pytest、JMeter、固定评测集与可选 Ragas                   |

<a name="quick-start"></a>

## 🚀 快速开始

### 1. 准备环境与配置

需要 **JDK 21+、Node.js `^22.18.0 || >=24.12.0`、Python 3.12+、uv、Maven 3.9+、MySQL 8 与 Docker Desktop**。MySQL 在本机安装，Docker Compose 启动 Redis、RocketMQ 和 RustFS。

以下命令以 Windows PowerShell 为例，首次克隆后复制配置模板：

```powershell
git clone https://github.com/Len-QianYu/mall-platform.git
cd mall-platform
Copy-Item api/.env.example api/.env
Copy-Item web/.env.example web/.env
Copy-Item ai-project/.env.example ai-project/.env
docker compose up -d
```

| 配置文件                                                                 | 需要填写的内容                                                     |
| ------------------------------------------------------------------------ | ------------------------------------------------------------------ |
| [`api/.env.example`](api/.env.example) → `api/.env`                      | MySQL 连接、知识服务凭据；邮件、支付宝和存储按所用功能配置         |
| [`web/.env.example`](web/.env.example) → `web/.env`                      | Java API 地址与本地 Python 代理目标                                |
| [`ai-project/.env.example`](ai-project/.env.example) → `ai-project/.env` | 可用文本模型、Java API 地址；知识发布与检索需要独立 embedding 服务 |

Java 与 Python 的 `KNOWLEDGE_SERVICE_TOKEN` 使用同一个随机值。`.env` 文件不提交到仓库，模型密钥保存在服务端。

### 2. 初始化数据库与消息队列

按顺序执行 [`schema.sql`](api/src/main/resources/db/schema.sql)、[`data.sql`](api/src/main/resources/db/data.sql)。结构脚本创建或补齐业务表与 `mall_ai`，数据脚本只在业务表全部为空时恢复当前业务快照；已有数据时跳过恢复。命令行初始化与升级见 [数据库 SQL 说明](api/src/main/resources/db/README.md)。

首次启动后端前，还需要创建 RocketMQ Topic 和消费组：

<details>
<summary>展开消息队列初始化命令</summary>

在仓库根目录执行：

```powershell
docker compose exec rmqbroker sh mqadmin updateTopic -n rmqnamesrv:9876 -c DefaultCluster -t order-pay-timeout -a +message.type=DELAY
docker compose exec rmqbroker sh mqadmin updateSubGroup -n rmqnamesrv:9876 -c DefaultCluster -g order-pay-timeout-consumer
docker compose exec rmqbroker sh mqadmin updateTopic -n rmqnamesrv:9876 -c DefaultCluster -t product-notification -a +message.type=NORMAL
docker compose exec rmqbroker sh mqadmin updateSubGroup -n rmqnamesrv:9876 -c DefaultCluster -g product-notification-consumer
```

服务端口、容器状态与其他操作见 [`docker-compose.yml`](docker-compose.yml) 顶部说明。

</details>

### 3. 分别启动三个工程

在三个终端中，从仓库根目录进入对应工程：

**Java 后端**

```powershell
cd api
.\mvnw.cmd spring-boot:run
```

**Python 智能客服**

```powershell
cd ai-project
uv sync --locked
uv run fastapi dev
```

**Vue 前端**

```powershell
cd web
npm ci
npm run dev
```

| 服务            | 默认地址                                          |
| --------------- | ------------------------------------------------- |
| 商城前台        | <http://localhost:5173>                           |
| 管理后台        | <http://localhost:5173/admin>，使用管理员账号登录 |
| Java API        | <http://127.0.0.1:8080>                           |
| Python API 文档 | <http://127.0.0.1:8000/docs>                      |
| RustFS 控制台   | <http://127.0.0.1:9001/rustfs/console/>           |

Linux / macOS 使用 `./mvnw` 启动 Java。生产环境的 SSE、WebSocket 代理与 HTTPS 配置分别见 [前端说明](web/README.md)和 [HTTP 协议说明](docs/http-protocols.md)。

详细的支付、邮箱、通知、库存与文件迁移操作见 [本地开发与联调](docs/local-development.md)。PDF 扫描页 OCR 的环境配置见 [PDF 解析说明](docs/pdf-ingestion-design.md)。

<a name="evidence"></a>

## 📊 验证与压测

项目保留原始记录、测试条件和复现命令，分别记录 HTTP 受理、最终订单结果与实际落库。商品与秒杀结果来自本地同机单实例实验；AI 测试区分确定性回归、固定事实下的真实模型评测和 Java / MySQL / Chroma 联调。

| 证据     | 内容与入口                                                                                                                                                                    |
| -------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 商品查询 | [普通查询 → 销量索引 → Redis 缓存](docs/performance/product/README.md)，含数据版本、SQL、原始记录与图表                                                                       |
| 秒杀下单 | [历史线程池实验](docs/performance/seckill/thread-pool/reports/README.md)与 [2026-11-29 异步排队实验](docs/performance/seckill/queued/reports/README.md)，分别使用各自同期基线 |
| 客服评测 | [评测方法与指标边界](docs/evaluation.md)、[2026-12-03 测试结果](docs/evaluation-results-2026-12-03.md)，冻结数据集共 63 条，按 dev / test 划分                                |
| 复现命令 | [统一压测入口](api/bench/README.md)、[Python 评测入口](ai-project/eval/README.md)                                                                                             |

<details>
<summary>展开秒杀异步排队实测对比</summary>

<!-- SECKILL_QUEUED_RESULTS_START -->

### 秒杀异步排队重测（2026-11-29）

主线程查 Redis 库存 → 提交有界阻塞队列 → 立即返回“排队中” → 后台事务落库 → 前端轮询确认。沿用 100 并发、4 工作线程、256 队列、10 个数据库连接、512 MiB 最大堆，在同一份新代码上重测同步基线与异步排队；每轮预热 2,000 次请求。

| 指标                                           | 同步基线（等待落库） | Redis 库存检查 + 异步排队 |
| ---------------------------------------------- | -------------------: | ------------------------: |
| 1 万笔：最终成功落库订单                       |               10,000 |                    10,000 |
| 1 万笔：提交接口 P95（ms）                     |             1,731.00 |                     18.00 |
| 1 万笔：最终结果 P95（含排队、轮询，ms）       |             1,731.00 |                  2,362.00 |
| 1 万笔：最终成功落库吞吐（orders/s）           |                69.90 |                     58.98 |
| 1 万笔：应用线程采样峰值                       |                  161 |                       157 |
| 10 万抢购：HTTP 吞吐（含售罄拒绝，requests/s） |               619.91 |                  1,009.48 |
| 10 万抢购：全部提交响应 P95（ms）              |               281.00 |                    145.00 |
| 10 万抢购：最终成功落库订单                    |                1,000 |                     1,000 |
| 10 万抢购：非预期失败                          |                    0 |                         0 |

提交接口 P95 降低 98.96%；最终落库吞吐变化 -15.62%，已把排队和轮询时间纳入最终结果口径。两轮抢购均为 1,000 笔成功订单、99,000 次售罄拒绝，库存守恒、无重复订单、无超限购买。完整 [最新结果、原始 JTL 压缩包和截图](docs/performance/seckill/queued/reports/README.md)、[JSON 证据](docs/performance/seckill/queued/reports/results.json)、[可复制的简历文案](docs/performance/seckill/queued/reports/resume.txt) 均保存在仓库，可直接在 GitHub 查看。

> 基于 Redis 库存预检查、Lua 预扣、Redisson 幂等锁和 MySQL 条件更新实现异步秒杀下单，采用 4 工作线程与 256 容量的有界阻塞队列，受理后立即返回排队状态并轮询最终结果；在 10 万账号、100 并发客户端、每轮 1 万笔成功下单的同机单实例压测中，提交接口 P95 从 1731.00 ms 降至 18.00 ms（降低 98.96%），最终成功落库吞吐为 58.98 orders/s；完成每轮 10 万请求抢 1,000 件库存验证，0 超卖、0 重复订单、0 超限购买、0 非预期失败。

<details>
<summary>最新实测截图</summary>

![异步排队持续下单对比](docs/performance/seckill/queued/reports/comparison.png)

![10 万请求抢购对比](docs/performance/seckill/queued/reports/pressure.png)

</details>
<!-- SECKILL_QUEUED_RESULTS_END -->

</details>

<details>
<summary>展开商品接口优化对比与实测截图</summary>

商品接口使用 JMeter 压测，数据准备、清理和运行步骤统一见 [压测命令](api/bench/README.md)。

商品压测按 [普通查询](docs/performance/product/baseline/README.md)、[加销量索引](docs/performance/product/index/README.md)、[加 Redis 缓存](docs/performance/product/redis/README.md) 三类保存在 [压测归档](docs/performance/README.md)，每类保存原始数据、报告、SQL 版本和测试计划；后续运行按类别写入 `runs/日期目录`。

当前商品压测使用 Claude、DeepSeek、GPT、Gemini 玩偶样品，数据工具读取 api/.env 的目标库，并准备图片、清理商品缓存。操作统一见 [压测命令](api/bench/README.md)。下方指标的来源与 SQL 版本见各批归档。

- 数据量：商品表 **10 万条**（`api/bench/product/sql/bench-product.sql` 生成）
- 压测方式：5 个场景**依次**执行（线程组串行），每个场景 **50 并发、持续 60 秒**，ramp-up 5 秒
- 环境：本机单机（后端、MySQL、Redis、JMeter 同一台 Windows 笔记本，插电），结果仅作优化前后对比参考
- 三轮在同一天夜里依次跑完，后端都用 `java -jar` 启动打包好的 jar（`spring-boot:run` 会带上 devtools 和 `-XX:TieredStopAtLevel=1`，JIT 只做初级编译，压测数据偏低）

### 优化前后对比

| 场景              | 接口                                 |                 基线 |           加销量索引 |            加 Redis 缓存 |
| ----------------- | ------------------------------------ | -------------------: | -------------------: | -----------------------: |
| 分类列表          | `GET /product/categories`            | 3502 req/s · 13.5 ms | 4107 req/s · 11.5 ms |  **6567 req/s · 7.2 ms** |
| 商品详情          | `GET /product/{id}`（随机 id）       | 3822 req/s · 12.4 ms | 3718 req/s · 12.7 ms | **3930 req/s · 12.0 ms** |
| 商品列表-默认排序 | `GET /product?page=1~10&pageSize=20` |    98 req/s · 488 ms |    97 req/s · 494 ms |   **1529 req/s · 31 ms** |
| 商品搜索-关键字   | `GET /product?keyword=...`           |    63 req/s · 754 ms |    69 req/s · 691 ms |   **2000 req/s · 23 ms** |
| 商品列表-销量排序 | `GET /product?sort=sales`            |   20 req/s · 2394 ms |    85 req/s · 563 ms |   **1462 req/s · 33 ms** |

每格为「吞吐量 · 平均响应时间」，三轮错误率均为 0%。P99：销量排序 3860 → 1631 → 62 ms，关键字搜索 1288 → 1191 → 67 ms，商品详情 53 → 57 → 27 ms。

**加销量索引** `idx_sales (sales)`：销量排序原来全表扫描 + filesort，加索引后倒序读索引、读够一页就停，单条 SQL 从约 270 ms 降到 20 ms，接口吞吐量 ×4.3。剩下的时间花在每次请求都要做的 `COUNT(*)`（统计在售总数，约 50~100 ms）上，和默认排序持平；其余接口不受影响。

- 没用 `(status, sales)`：先试过这个组合索引，销量排序一样快，但 `status` 只有 0/1 且九成是 1，优化器会拿它走 ref——关键字搜索的 COUNT 先读 9 万条索引项再逐条回表，接口吞吐量从 77 掉到 13 req/s；按价格 / 最新排序也慢了一倍多（单条 SQL 实测）。

**加 Redis 缓存**（Spring Cache + Redis，Cache Aside，配置见 `CacheConfiguration`）：前台列表、计数、详情、分类都先查 Redis。列表类接口吞吐量提高 15~30 倍，响应时间从数百毫秒降到 30 ms 左右。

- 详情接口吞吐量基本没变：按主键查一行本来就不到 2 ms，瓶颈在 HTTP 和 JSON 序列化；而且压测在 10 万个 ID 里随机取，平均每个 ID 只被访问两三次，首次访问都要查库（未命中约四成）。缓存主要压低了长尾（P99 减半）、减轻了数据库压力
- 这是缓存的最佳情况：压测只读，列表只有 10 页、搜索词只有 16 个，几乎全部命中；真实流量里搜索词分散、还有写操作，提升幅度会小一些
- 一致性：后台改商品后立即删详情、清空列表缓存；下单、支付、取消改了库存 / 销量只删详情，列表里的库存、销量最多旧 1 分钟（列表缓存的过期时间）。删缓存都在事务提交之后
- 防护：不存在的商品缓存空值 1 分钟（缓存穿透）；过期时间随机加 0~10%（缓存雪崩）；Redis 挂了只记日志、直接查库，接口照常返回

<details>
<summary>首次基线压测截图（2026-11-06，JMeter 报告 / Druid 监控）</summary>

首次基线用 `spring-boot:run` 启动，数据和上表的「基线」列接近（销量排序 23.8 req/s · 1994 ms，默认排序 110.6 req/s · 434 ms）。

![JMeter 统计](docs/performance/product/baseline/reports/first-baseline-screenshots/jmeter-statistics.png)
![吞吐量](docs/performance/product/baseline/reports/first-baseline-screenshots/jmeter-TransactionsPerSecond.png)
![响应时间](docs/performance/product/baseline/reports/first-baseline-screenshots/jmeter-ResponseTimesOverTime.png)
![响应时间百分位](docs/performance/product/baseline/reports/first-baseline-screenshots/jmeter-ResponseTimesPercentiles.png)
![Druid 数据源](docs/performance/product/baseline/reports/first-baseline-screenshots/druid-datasource.png)
![Druid SQL 监控](docs/performance/product/baseline/reports/first-baseline-screenshots/druid-sql.png)
![Druid URI 监控](docs/performance/product/baseline/reports/first-baseline-screenshots/druid-weburi.png)

</details>

</details>

<details>
<summary>展开常用构建与测试命令</summary>

分别在对应工程目录执行：

```powershell
# web/
npm run build
npm run test:unit -- --run

# api/
.\mvnw.cmd test

# ai-project/
uv run --locked --extra evaluation python -m eval.prechange
```

真实服务集成测试、模型评测开关与参数见各模块文档；修改时评测默认只运行确定性回归。

</details>

<a name="documentation"></a>

## 📚 文档导航

| 主题             | 文档                                                                                                                                                            |
| ---------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 本地开发与数据库 | [开发与联调](docs/local-development.md) · [数据库 SQL](api/src/main/resources/db/README.md) · [前端](web/README.md) · [Python 客服](ai-project/README.md)       |
| 商城业务         | [多收货地址](docs/shipping-addresses.md) · [模拟物流](docs/order-tracking.md) · [人工客服工单](docs/human-support.md)                                           |
| 客服业务流程     | [多轮商品导购](docs/product-shopping.md) · [会话记忆](docs/conversation-memory.md) · [聊天退款](docs/chat-refund.md)                                            |
| 知识库与 RAG     | [知识库管理](docs/knowledge-management.md) · [RAG 问答](docs/rag.md) · [PDF 解析](docs/pdf-ingestion-design.md) · [规则文档素材](docs/knowledge-base/README.md) |
| 客服管理与运行   | [模型保底](docs/model-fallback.md) · [工具开关](docs/tool-management.md) · [可观测性](docs/observability.md) · [HTTP 协议](docs/http-protocols.md)              |
| 实验与评测       | [性能归档](docs/performance/README.md) · [客服评测](docs/evaluation.md) · [模型测试结果](docs/evaluation-results-2026-12-03.md)                                 |

## 📁 项目结构

```text
mall-platform/
├── api/                 # Java 业务 API、权限、支付、知识与工单管理
├── web/                 # Vue 商城、管理后台与客服窗口
├── ai-project/          # Python 智能客服、文档处理、检索与评测
├── docs/                # 功能说明、规则文档、联调与性能证据
└── docker-compose.yml   # Redis、RocketMQ、RustFS 本地依赖
```

## 🗺️ 项目状态

- [x] 商城与管理后台的核心业务流程
- [x] 登录鉴权、邮箱认证、多地址、随机与自定义头像
- [x] 支付宝沙箱、退款审核、模拟物流与站内通知
- [x] 秒杀库存与限购校验、幂等下单和异步排队
- [x] 多轮智能客服、带来源的知识问答与会话记忆
- [x] TXT / PDF 知识版本管理与人工客服接入
- [x] 模型保底、工具开关、调用追踪与离线评测

后续改进围绕现有商城与客服流程，通过开发集评测、失败样本核对和复测推进。功能边界与开发约定见 [项目指引](AGENT.md)和 [客服工程指引](ai-project/AGENT.md)。

<div align="center">
  <a href="https://github.com/Len-QianYu/mall-platform">查看源码</a> ·
  <a href="https://github.com/Len-QianYu/mall-platform/issues">问题反馈</a>
</div>
