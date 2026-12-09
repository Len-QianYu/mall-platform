AGENT.md

本文件是 AI 编程助手在本仓库工作时的项目指引；项目约定变化时与 `CLAUDE.md` 同步更新。

## 项目定位

Prompt Pals：个人作品集项目（AI 全栈方向）——电商平台，Java 后端 + Vue 3 前端 + Python C 端智能客服；后台 AI 模块提供知识库管理、模型状态与客服工具开关。代码以「可运行、能讲清设计取舍」为标准。

## 目录结构

| 目录 | 说明 | 状态 |
|---|---|---|
| `api/` | Java 后端：平台业务 API + 客服业务工具与知识库管理接口 | 商城、支付、秒杀、知识与会话接口已接入 |
| `web/` | Vue 3 前端：商城前台（含 C 端客服）+ 管理端（知识库、模型状态与工具管理） | 已有商城与管理端功能，商城智能客服对话已接入 |
| `ai-project/` | Python C 端智能客服：LangGraph 单 Agent，商品导购、本人订单、知识问答与售后分支 | 已接入商城只读查询、Java 身份校验、SSE 与多轮上下文 |

## 架构约定（重要）

- 商城智能客服的订单查询使用可点击订单号，正文通过查询来源中的真实订单 ID 跳转详情，未在正文出现的订单号以文字入口补充；实时消息与恢复历史共用规则，不展示订单结果卡片。退款选择使用订单号文字行及“申请退款”，确认摘要仍需用户授权。

- 商城聊天内转人工由用户填写“提问问题”并确认，标题根据输入自动生成，附上当前会话最近10轮脱敏对话；与原咨询内容一致时才关联已明确的单笔订单，多个候选或改问其他问题时不自动选择。AI 失败、知识来源无效或明确无法回答时在正文末尾提供转人工文字链接。人工窗口与智能客服窗口同尺寸，等待接单显示绿色断开连接图标，接单后显示紫色连接图标；人工模式隐藏联系人工入口和输入区多余文案。后台聊天面板左侧默认显示转接前消息记录，保持原宽度并占满面板高度；右侧包含顶部信息、实时消息及回复输入框，顶部按钮可收起或展开记录，收起后整个右侧向左扩展并填满面板。两侧独立滚动，窄面板上下排列，收纳保留草稿和记录阅读位置。独立工单仍保留手填表单及可选对话。转接直接调用 Java，不依赖模型，沿用本人归属校验和同号重试。说明见 `docs/human-support.md`。

- 每批项目修改前在 `ai-project/` 运行 `uv run --locked --extra evaluation python -m eval.prechange`，默认只跑确定性回归并保存源码指纹；后台 `/admin/observability` 的“修改时模型测评”开启时才增加七场景真实模型测评，或在用户明确要求模型测评时使用 `--with-model`。不要绕过关闭设置自动消耗模型 token。修改后按同一设置复测并比较失败项，完整开发集用 `--with-model --split dev`；仅根据 dev 调整提示词，test 留作冻结验证。已有断言失败可作基线，环境错误、模型服务中断及源码变化不算完整结果。详见 `docs/observability.md`。
- 后台可观测性设置分别控制运行追踪与修改时模型测评，默认均关闭，配置原子保存到 `OBSERVABILITY_CONFIG_PATH`，重启恢复。开启运行追踪时，工具结果、模型、API、提示词版本、实际执行顺序与耗时直接输出到 Python 终端，不保存 JSONL 追踪文件；请求序号与响应头 trace ID 串联日志。关闭后新请求不采集追踪。`[测评]` 显示真实计划题数与逐题进度，修改后可加 `--phase after` 标记复测。静态提示词在 `ai-project/prompts/` 始终保存版本并校验 SHA-256，修改须新增版本并保留旧文件；生产日志不输出用户问题、工具参数、运行时提示词、回答或凭据。说明见 `docs/observability.md`。

- 商城“我的订单”直接展示全部、待支付、待发货、待收货、已完成五类，取消和退款收进“更多”；按服务端状态分页，显示数量并支持刷新，URL 保存分类，支付、详情与物流返回时保留分类。卡片状态使用买家视角，待支付显示应付金额。详情按状态及操作、商品与金额、发货与收货、售后分区，完整物流轨迹与时间记录默认收起；运单从订单列表打开时直接返回列表。支付页只显示可用方式，已发起支付宝支付时仅展示支付宝。物流查询页保留待收货/已完成入口。说明见 `docs/order-tracking.md`。

- 商城头像下拉菜单在“我的订单”后提供“物流查询”，进入登录后的 `/logistics`。页面复用订单列表并按本人待收货/已完成两类查询，操作从左到右为订单详情、确认收货（仅待收货）、查看物流，使用统一尺寸，查看物流为主按钮；刷新入口带图标与文字。运单带 `from=logistics`，返回保留相应分类。查询复用 Java JWT 归属与状态筛选，不在前端分页后过滤。说明见 `docs/order-tracking.md`。

- 后台订单详情按订单概览、收货信息、售后信息和物流轨迹排列，最大宽度760px；收货信息卡片顶部展示商品表格，其后为收货资料和时间字段，移除商品明细及时间记录小标题，标签与值同行，桌面两列、窄屏单列。退款审核按钮位于售后信息右下角。后台物流使用水平步骤条，当前及已完成节点和连接线为 `#9FDB1D`，未到达节点保持灰色且不显示未来时间，窄屏横向滚动。提前确认只展示已发生节点，说明见 `docs/order-tracking.md`。

- 当前商品压测使用 `product-bench-v2-plush`：10万件 Claude / DeepSeek / GPT / Gemini 玩偶，ID 1001～101000，9万上架；搜索词和详情 ID 与该数据版本匹配。`api/bench/product/data.cmd` 读取 `.env` 目标库或 `-Database`，导入项目玩偶图片并按配置清理四类商品缓存；导入拒绝其他商品的 ID 冲突，清理只删除带专用标记且无业务引用的样品。正式性能实验建议使用独立库，历史数据和指标保持原版本。命令只维护在 `api/bench/README.md`，其他文档通过链接引用；工具说明见 `api/bench/product/README.md`。旧通用商品图片维护工具只维护素材、许可与预览。

- 压测记录统一归档到 `docs/performance/product/` 与 `docs/performance/seckill/`。商品只分 `baseline/` 普通查询、`index/` 加索引、`redis/` 加 Redis 三类；秒杀只分 `baseline/` 同步基线、`thread-pool/` 线程池等待落库、`queued/` 异步排队三类。各类直接保存正式结果的 `raw/`、`reports/`、`sql/`、`scripts/`，补充重跑和诊断收在 `raw/history/`。商品入口只接受三种类别，新运行写到类别内 `runs/日期目录`；秒杀新成对实验写到 `queued/runs/日期目录`。旧线程池对照与新排队对照保持各自版本，报告工具通过 round_directory 读取分类后的基线；新批次只读本批数据，不回退历史结果。原始采样、日志与输入快照保持字节不变，说明文件随实际路径更新；含临时 JWT 的 `raw/` 由 Git 忽略；诊断不混入正式指标。历史 SQL 从 Git 补存时注明来源，不能当作当时实际执行字节的证明。复现工具放在 `api/bench/product/` 和 `api/bench/seckill/`，新运行保存输入副本和哈希，不覆盖旧记录；独立压测结构文件只包含业务表，业务结构变更时同步维护 `api/bench/product/sql/schema.sql` 与 `api/bench/seckill/sql/schema.sql`。索引见 `docs/performance/README.md`。

- 数据库初始化和升级按顺序执行 `api/src/main/resources/db/schema.sql`、`data.sql`。schema 创建或补齐16张业务表、9张 AI 表及旧库字段和索引；data 是当前业务库实际记录的快照，仅在16张业务表全部为空时恢复，有数据时跳过，不再包含虚构演示记录、旧地址自动迁移或角色更新。`api/tools/ExportDatabaseData.java` 只读一致性快照更新 data.sql，并生成忽略的逐表校验摘要；图片维护工具不修改 data.sql。`UpgradeDatabase.java` 依次执行两个文件并沿用 `.env` 的库名，重复执行保留已有数据。数据库测试运行前准备结构和数据，测试内部不执行迁移。新增结构维护 schema.sql，数据文件按实际数据库重新同步。使用与验证见同目录 README.md。

- 商品导购：筛选条件和候选顺序由 ShoppingContext 管理，变化字段合并、清空或重置；序号在本轮查询前绑定，查询最新价格与库存。状态保存在已完成商品来源的 shopping 字段，Java 返回 shoppingContext，长历史、刷新及失败重试仍可恢复；游客携带页面内 shopping_context，登录请求从服务端读取。范围及验收见 docs/product-shopping.md。

- 聊天内退款已接入现有售后：仅可申请退款的本人订单选择、固定理由收集、5 分钟确认卡片、用户确认后提交申请与后台审核。Java 在 mall_ai.conversation_refund 保存确认摘要，conversation_turn.action_response 保存原动作供刷新重试；确认和 OrderService.requestRefund 在同一事务中完成，实际退款继续由管理员审核触发。已有会话库执行 schema.sql，说明与验证见 docs/chat-refund.md。

- **Python 直接连接向量数据库做知识检索。** Python 负责文档分块、生成 embedding 和检索；商品、订单等业务数据继续通过 Java API 获取。
- 当前向量数据库选用 Chroma，由 Python 直接读写；本地开发使用 `chromadb.PersistentClient` 持久化。
- Java（`api/`）统一提供商城业务数据，由 Java 收口权限、审计、限流；Python 不直连商城 MySQL，不执行业务 SQL。
- AI 范围：C 端客服位于商城前台；后台提供知识库管理、只读模型状态、客服工具开关与人工客服工单处理。人工对话通过工单保存记录，在原商城客服窗口实时交流，管理员仅查看工单及用户主动附上的近期对话，不提供全量会话回看、B 端智能客服或运营问数。离线评测与脱敏调用日志用于开发验证，详细范围与阶段验收见 `ai-project/AGENT.md`。
- 人工客服：商城 `/support` 与后台 `/admin/support` 提供工单提交、本人订单关联、可选近期对话、管理员接单/回复和解决；后台未选工单时移除详情占位，商城与后台共用聊天组件，自己的消息居右、对方消息居左，底部输入区支持 Enter 发送、Shift + Enter 换行及输入法保护，历史加载保留阅读位置。创建与留言按请求号幂等，Java 行锁串行化接单，只有接单管理员能回复。工单、人工消息和通知保存到 `mall_ai.support_ticket` / `support_message` / `support_notification`，通知复用现有站内列表与 WebSocket，事务提交后推送人工对话刷新；原客服窗口停止当前 AI 回复并收发人工消息，订单选择展示商品明细，消息按账号恢复。提交直连 Java，不依赖模型。说明与验证见 `docs/human-support.md`。
- 客服工具管理：`/admin/tools` 使用 Vue Flow 展示 LangChain → RAG → LangGraph 和商品、订单、退款工具组。Java 管理员接口代理 Python 内部配置，复用模型状态服务凭据；模型可见工具与执行前检查共用开关。配置保存在 Python `TOOLS_CONFIG_PATH`，原子保存、重启恢复，适用于单实例；关闭总开关保留独立设置，关闭退款工具阻止已有确认提交但允许取消。说明与验证见 docs/tool-management.md。
- 模型路由：Agent 与历史摘要首选 DeepSeek，缺少密钥或模型请求失败时使用现有魔搭千问；单次模型步骤保底、60 秒冷却、到期单请求恢复探测，保持工具结果和确认边界。中途断流通过有序 reset 事件清除未完成文字再恢复，停止生成不触发保底。后台 `/admin/models` 经 Java 管理员鉴权读取 Python 内部快照，服务凭据默认复用知识 token；仅展示公开状态，计数属于当前进程。配置与测试见 docs/model-fallback.md。
- 客服评测与追踪已接入：开启运行追踪时，生产 `/chat`、`/chat/stream` 返回 trace ID，模型、工具与 API 耗时／状态／实际用量输出到 Python 终端；不输出用户问题、工具参数、运行时提示词、答案、凭据或内部思考。`ai-project/eval/` 提供 63 条冻结用例（42 dev／21 test）、真实模型固定业务响应、临时 Java／MySQL／Chroma 联调、知识题对照、可选 Ragas Faithfulness 与空白人工核验标签，离线报告继续隔离保存。固定响应不证明真实检索质量，工具路由不称为独立意图分类准确率。复现与指标边界见 docs/evaluation.md。
- 知识库管理已接入 `/admin/knowledge`：手工文本、TXT / PDF 导入、原文件预览与下载、按页码查看切片、版本发布与停用及失败重试。Java 在独立 `mall_ai` schema 管理文档、版本、切片与结构化解析，RustFS 保存私有原文件。Python 使用 PyMuPDF 解析版面、表格和区域，本地 Tesseract OCR 提取图片文字，可选视觉模型解析图形与统计图；保存清理记录、表头、续表关系和真实页码。后台核对原文区域与结构化内容，商城仅能查看当前生效发布片段的区域，不开放整份原文件。双方配置相同 `KNOWLEDGE_SERVICE_TOKEN`，发布仍需独立 embedding；失败重建索引仅清理同文档同版本的旧切片，保留历史版本。升级及操作见 `docs/knowledge-management.md`，解析与配置见 `docs/pdf-ingestion-design.md`。
- 知识列表和详情提供“删除”：管理员 `POST /admin/ai/knowledge/documents/{id}/delete` 删除全部版本、切片、当前 Chroma collection 的向量和无其他知识引用的 RustFS 原文件。先退出有效清单并持久化操作标识，外部清理不跨数据库事务持锁，全部完成后删除数据库记录；失败保留条目与路径供同号重试，未完成删除不能编辑、发布或复用导入。当前 Python 进程按文档串行化索引与删除，避免迟到结果写回；删除不调用 embedding，未索引草稿不依赖 Python。历史聊天文字保留，原文引用失效；停用继续保留原文和版本。列表九个表头分别在各自列中居中；删除后关闭详情与 PDF 预览并校正分页，说明及验证见 `docs/knowledge-management.md`。
- 智能体 ↔ api/ 走 HTTP；对话流式输出用 SSE。
- HTTP 协议：Java 服务端支持 HTTP/2，`https` 配置使用证书和 ALPN，默认 8443；同时保留仅监听 127.0.0.1 的 HTTP/1.1 8080 入口供 Python 调用。Java 的工具管理、模型状态、知识处理客户端固定 HTTP/1.1。证书与密码不入库，本地生成脚本不自动修改系统信任；配置与验证见 docs/http-protocols.md。
- 会话记忆：Java 在 `mall_ai.conversation` / `conversation_turn` 保存本人会话、消息、来源快照、状态和摘要；Python 通过同时携带用户 JWT 与服务凭据的内部 API 读写，凭据不进入模型消息。登录后服务端加载近期成功对话与较早摘要，游客保留页面内上下文；同号重试幂等、数据库租约阻止并发生成。数据库升级与验收见 `docs/conversation-memory.md`，后台不增加会话回看。
- Python 客服入口为 `ai-project/api/main.py`，业务工具为 `ai-project/tools/mall_tools.py`；`pyproject.toml` 的 `[tool.fastapi] entrypoint = "api.main:app"` 让 `ai-project/` 内的 `uv run fastapi dev` 自动发现入口并启用重载，配置固定读取该项目根目录的 `.env`。
- 单体架构，不引入微服务组件，架构不照搬。

## 常用命令

- 后台客服工单仅允许启用管理员删除已解决的工单，卡片右下角提供垃圾桶图标按钮；删除持有工单行锁并在同一事务中清理工单、人工消息和相关通知，提交后刷新列表与通知数量。删除当前工单时关闭详情，末页删空后返回有效页码。说明见 `docs/human-support.md`。

- 管理后台运单：`/admin/orders/:id/tracking` 复用商城运单组件并使用管理员订单接口；订单列表已发货/已完成可查看物流，详情抽屉展示轨迹与运单入口，发货后同步刷新。`GET /admin/order/{id}` 与 `/{id}/tracking` 复用状态机，由 `/admin/**` 规则限制 `admin` / `super_admin`；返回打开对应订单抽屉并保留通知来源。说明与验证见 `docs/order-tracking.md`。

- 商城独立运单页面 `/orders/:id/tracking`：订单列表“查看物流”与详情“查看运单详情”直接进入，展示可复制的模拟运单号、配送方式、收货信息、包裹商品和物流时间线。页面使用本人订单详情快照，未发货不生成运单，返回详情保留通知来源；中英文、失败重试和每60秒可见页面刷新复用现有约定。说明见 `docs/order-tracking.md`。

- 订单物流：Java `OrderTrackingStateMachine` 依据订单状态和发货时间重放模拟轨迹，0/1/6/24/36/48小时依次出库、揽收、运输、到站、派送、模拟签收；终态优先，买家确认冻结历史，模拟签收不自动确认收货。`GET /order/{id}` 与 `/{id}/tracking` 校验本人归属，Vue 详情和 Python `get_my_order_detail` 共用数据，明确标记模拟；不新增表或真实快递依赖。说明与验证见 `docs/order-tracking.md`。

后端 `api/`（Git Bash 用 `./mvnw`，CMD / PowerShell 用 `mvnw.cmd`）：

```bash
cd api
./mvnw spring-boot:run    # 启动，端口 8080
./mvnw test               # 测试
./mvnw clean package      # 打包
```

前端 `web/`（Node `^22.18.0 || >=24.12.0`）：

```bash
cd web
npm run dev          # 开发服务器，端口 5173
npm run build        # 类型检查 + 生产构建
npm run test:unit    # 单元测试（Vitest）
npm run lint         # oxlint + eslint
npm run format       # prettier
```

本地依赖（仓库根目录，需先启动 Docker Desktop；MySQL 用本机安装的）：

```bash
docker compose up -d     # 启动 Redis 8.10（6379）+ RocketMQ 5.5（NameServer 9876 / Broker 10911 / Proxy gRPC 8081）+ RustFS 1.0（S3 API 9000 / 控制台 9001）
docker compose stop      # 停止；更多命令见 docker-compose.yml 顶部注释
```

后端依赖 RocketMQ（订单支付超时取消）：启动后端前要先 `docker compose up -d`，新环境还要按 `docker-compose.yml` 顶部注释建一次 Topic `order-pay-timeout`（DELAY 类型）和消费组 `order-pay-timeout-consumer`。

多个后端实例用同一个消费组会分摊消息：连测试库的实例不要和连真实库的实例同时运行，否则消息可能被另一边消费。

本地配置：各端 `.env` 均不入库（模板为 `.env.example`，新克隆后复制填写）；后端数据库连接写在 `api/.env`，由 `application.yaml` 的 `spring.config.import` 读入。

## 技术栈

- 后端：Java 21 · Spring Boot 4.1 · Maven（已含 Web MVC / Validation）；已接入 MyBatis-Plus、MySQL、Redis、RocketMQ（消息队列，不用 Kafka；Java 端用 rocketmq-client-java 5.x 经 Proxy gRPC 连接，不用与 Boot 4 不配套的 rocketmq-spring-boot-starter）、RustFS（S3 兼容对象存储）。连接池已换成 Druid（Boot 4 专用的 druid-spring-boot-4-starter，排除了 HikariCP），参数在 `application.yaml` 的 `spring.datasource.druid`；监控页 `/druid/`（只许本机访问 + 登录，Security 对它整段放行）。Redis 已用于前台商品缓存（Spring Cache 注解 + `CacheConfiguration`，写库后在事务提交后删缓存；管理端和下单流程读库不读缓存；Redis 出错只记日志、回退查库）。
- 前端：Vue 3 · TypeScript · Vite · Pinia · Vue Router。界面默认中文，商城与管理端顶部工具栏的语言按钮统一使用图标样式，紧邻深色切换按钮之后，可即时切换中英文，选择保存在浏览器；登录注册页跟随全局语言设置。页面翻译共用 `web/src/i18n/`，中文源文案作为键，动态内容通过参数插值；表单输入、账号和商品数据保持原值，Element Plus 语言随全局设置切换。
- 玩偶分类：首页预设 Claude / DeepSeek / GPT / Gemini，配置共用 `web/src/constants/productCategories.ts`；商城商品列表与管理端将预设分类和后端现有分类合并为选项，首页分类图片来自 `web/src/assets/ai-pals/`。
- 多收货地址：个人中心地址簿支持标签、独立手机号、详细地址、默认地址和下拉切换。`/user/addresses` 按 JWT 隔离，写操作锁账号行，生成列唯一索引保证每账号最多一个有效默认地址；最多20个有效地址，删除默认地址后自动选择剩余地址，逻辑删除避免重跑升级恢复已删除地址。确认订单页下拉选址，普通、购物车与秒杀订单复用现有地址快照和请求哈希；刷新保留选择，从管理页返回携带 addressId。收货人仍使用账号用户名，个人资料手机号与地址手机号独立。data.sql 只保留当前数据库中实际存在的地址记录。说明与验证见 docs/shipping-addresses.md。微信支付不在当前实现计划内。
- 确认订单页：`admin` 与 `super_admin` 显示“当前为管理员身份，无法进行购买”，隐藏收货信息并禁用提交，不加载管理员收货资料；该限制仅应用于前端确认订单页。
- 收藏与通知：用户菜单 `/favorites` 管理收藏，顶栏铃铛打开最近 8 条通知下拉列表，可筛选未读、刷新、查看商品、标记单条或全部已读，底部“查看全部通知”进入 `/notifications`，商品详情页的收藏爱心与加入购物车、立即购买位于同一行，收藏列表可取消收藏。商品编辑/上下架先锁商品行，按真实上架、降价、涨价生成与商品同事务提交的发件箱事件，每 2 秒经 RocketMQ NORMAL Topic `product-notification` / 消费组 `product-notification-consumer` 发送消费；通知先持久化再通过 WebSocket 推送，重复消费幂等，离线、重连可恢复。只通知事件发生前的有效订阅，取消后重订不补旧消息。`/favorite`、`/notification` 都用 JWT 收口账号；WebSocket 通过已认证接口换取 30 秒一次性短票，JWT 到期关闭，允许来源由 `NOTIFICATION_ALLOWED_ORIGINS` 配置。当前实时会话为单实例，扩容时需跨实例广播。已有库执行 `api/src/main/resources/db/schema.sql`，首次使用建 Topic/消费组；测试资源默认 `product-notification.delivery-enabled=false`，不发真实通知或扫描开发库。
- 通知历史页 `/notifications` 与 `/admin/notifications` 的已读标签在左、未读标签在右，已读标签通过 `readOnly=true` 仅查询本人已读记录，进入时按服务端未读数量选择未读或已读，手动切换后刷新列表保留选择；未读标签不显示数量，全部已读按钮仅在未读标签显示，位于标签行最右侧，管理端已发布通知入口紧邻未读标签。从通知页查看订单时携带 `from=notifications`，商城订单详情和管理端订单页／抽屉提供返回通知页按钮，加载失败仍可返回。通知支持确认后删除单条已读或未读记录；`POST /notification/delete` 必须传通知 ID 和类型，`POST /admin/notification/delete` 传通知 ID，按 JWT 校验接收人，只删除本人通知，提交后通过 WebSocket 同步列表和未读数量，末页删空时回到上一页。
- 管理员和超级管理员在通知页面右上角可发布通知，默认群发所有启用账号，也可搜索用户名、姓名或 ID 指定一个或多个启用接收人；最多选择100人，任何接收人无效时整次发送回滚。`POST /admin/notification/publish` 从 JWT 确定发送者，`GET /admin/notification/recipients` 返回账号 ID、用户名、姓名和角色；接收人下拉选项中超级管理员使用 `#C396ED` 背景，管理员使用 `#FDF4BF` 背景。通知按接收人保存标题、正文和收发人快照，与现有通知合并排序分页；发送者与发送对象信息仅向管理员返回。发布、已读和删除提交后通过 WebSocket 刷新商城与管理端通知；两端未读角标统一为 `#7BC0FC`。管理端 `/admin/notifications/sent` 按当前管理员 JWT 展示本人已发送记录，支持群发或指定接收人筛选；发送历史在 `announcement_publication` 独立保存，不随收件人删除通知而消失。已有库执行 `schema.sql` 创建两张通知表，并从仍存在的旧通知恢复可恢复的发送历史。

- 文件存储已接入 RustFS（AWS S3 SDK 2.x + path-style），配置为 `rustfs.*` / `api/.env` 的 `RUSTFS_*`；首次上传自动创建私有桶，头像和商品图片仍使用 `/avatars/**`、`/images/**`，由 Java 后端流式读取。上传权限和 5MB 图片校验保持不变，文件服务不可用时返回 503。
- 商品编辑抽屉提供“删除商品”，确认后调用管理员 `POST /admin/product/delete`，按数据库中的主图路径清理商品及购物车、收藏关联，刷新列表、分类与商品缓存，末页删空返回有效页。RustFS 删除失败时回滚数据库并返回可重试错误；历史订单、通知、头像和其他商品仍引用的图片保留。关联秒杀活动的商品不能删除，使用下架操作以保留活动及库存池。MySQL 与 RustFS 不支持分布式事务，图片删除成功后数据库提交失败仍可能留下缺图，需依靠存储备份恢复。
- 商城与后台个人中心共用 `ProfileView.vue`，头像下方“随机头像”打开预览弹窗，自动从 `web/src/assets/random/` 的 JPG / PNG / GIF / WEBP 图片中随机选择，可再次随机或取消。确认后通过现有 `/upload/avatars` 保存本人头像并同步登录缓存，不提交未保存的基本资料；点击头像仍可上传自定义图片。
- 支付已接入支付宝官方 SDK（默认沙箱），仍使用单体的订单与支付流水：收银台跳转、RSA2 回调验签、主动查询、每分钟按流水 ID 分页轮询对账、关闭交易和原路退款。对账逐笔处理被扫描的流水，查询失败也推进游标，轮询完再重试，避免旧流水阻塞后续支付。配置为 `alipay.*` / `api/.env` 的 `ALIPAY_*`，默认关闭；正式收款须关闭 `PAYMENT_MOCK_ENABLED`。只有 `POST /payment/alipay/notify` 免 JWT，其余支付接口校验订单归属。支付、取消、退款统一先锁订单行，再锁流水和商品；成功只累加一次销量，取消后的晚到收款自动退款。已有库升级脚本为 `api/src/main/resources/db/schema.sql`，密钥只保存在被忽略的 `.env`。数据库测试禁用真实消息和对账任务并回滚写入。
- C 端智能客服：商城右下角悬浮入口接入 Python `/chat/stream`，游客、普通用户、管理员与超级管理员在商城页面均可通过顶栏星光图标切换客服入口，支持 SSE 实时打字、连续聊天、停止生成、失败重试和清空；前端通过 `fetch` 与 `/ai-api` 同源代理读取 `status` / `sources` / `delta` / `error` / `done` 事件，模型密钥只保存在 Python `.env`。停止或失败保留已生成文字，重试清除该条未完成回复，登录会话由 Java 持久化并按 JWT 隔离，Python 读取最近成功对话与较早摘要；游客使用页面内历史，上下文不超过 16000 字符。身份变化后重载本人历史。服务每 15 秒发送心跳，代理须关闭响应缓冲和缓存；断开连接取消模型流，模型总超时默认 60 秒，前端 70 秒。已接入商品搜索、详情、分类及本人订单列表／详情五个只读工具，登录请求先经 Java `/user/profile` 验证身份，订单仍由 Java 校验归属，令牌和收货资料不进入模型；已注册 search_knowledge 规则检索工具，展示来源版本与 PDF 页码；每轮最多查询 3 次，商品预算由 Java `minPrice` / `maxPrice` 筛选且纳入缓存键。Chroma 已用于后台版本建索引；客服知识检索已接入；会话持久化与较早消息摘要已接入。后台知识库管理复用 Vue 管理端与 Java API。
- 退款需先申请再审核：`POST /order/refund` 接收 `{id, reason}`，按 JWT 校验归属并锁订单，保存固定理由编码和数据库首次申请时间；已支付且 `refund_requested_at` 非空表示待审核，暂停发货，审核前保持流水、库存和销量。管理员 `POST /admin/order/refund` 同意申请后复用原路退款，成功才改变订单和库存，失败可重试，重复申请或同意不重复处理。订单列表和详情展示理由及申请时间，管理端 `refundPending=true` 筛选待审核申请。已有库执行 `api/src/main/resources/db/schema.sql`；真实数据库回归为 `OrderRefundPersistenceTests`，测试事务回滚且不调用真实支付宝或消息。
- 下单幂等：`POST /order/create` 必须携带 16～64 位 ASCII 请求号 `requestId`，同一用户同号同内容返回已有订单，同号不同内容拒绝。先查库，再获取 Redisson 锁，锁内重查后开启独立事务；提交或回滚完成后解锁，watchdog 自动续期。`orders.request_id` / `request_hash` 和 `(user_id, request_id)` 唯一索引随订单一起落库，已有库执行 `api/src/main/resources/db/schema.sql`。Redisson 沿用 `spring.data.redis` 配置，Redis 不可用时新下单失败、已完成请求仍可查库返回；`ORDER_CREATE_LOCK_WAIT` 默认 3 秒。前端失败和刷新重试复用请求号，成功后再次购买生成新号。下单独立事务创建的测试订单、商品须在测试结束后清理；真实 Redis / MySQL 并发测试通过 `ORDER_IDEMPOTENCY_INTEGRATION_TESTS=true` 显式开启。

- 自定义配置元数据统一维护在 `api/src/main/resources/META-INF/additional-spring-configuration-metadata.json`。新增 `@Value` 或条件开关配置时，同步登记分组、属性类型和默认值，并与 `application.yaml` 保持一致；修改后重新生成 `target/classes/META-INF/spring-configuration-metadata.json`，供编辑器识别和补全。

## 数据模型（规划）

库存与秒杀约定：商品编辑接口不修改库存，库存使用 `POST /admin/product/stock` 按 `delta` 条件增减。商城 `/seckill` 和管理端 `/admin/seckill` 提供完整活动流程；创建时从普通库存划拨独立配额，价格冻结，每人额度持久化。秒杀下单仍走 `/order/create`，活动 ID 参与幂等哈希；Redis Lua 预扣固定 10 秒过期，数据库条件库存与额度更新最终兜底。取消、退款和到期归还正确的库存池，到期每 30 秒扫描（`SECKILL_EXPIRY_ENABLED`）；数据库测试禁用扫描。已有库执行 `api/src/main/resources/db/schema.sql`；真实 Redis / MySQL 测试通过 `SECKILL_INTEGRATION_TESTS=true` 显式开启，并清理本测试随机数据。

秒杀 HTTP 请求线程先查 Redis 库存（缓存缺失时加载 DB 快照，Lua 初始化不覆盖并发预扣），有库存就提交到有界业务线程池的 `LinkedBlockingQueue`（默认 4 个工作线程、256 个排队任务），立即返回 HTTP 202 / `QUEUED` /“排队中”；满载返回 503，普通订单同步执行。工作线程执行原有独立订单事务，`GET /order/seckill-result?requestId=...` 只查询本人结果，前端轮询成功后进入支付。相同请求号、相同规范化内容共用排队任务；终态结果 Redis 缓存默认 10 分钟，成功结果可按请求号查库恢复。队列和处理中状态位于当前 JVM，单实例使用；进程退出时未提交的任务需原号重试，多实例需要粘性路由或持久化消息队列。`SECKILL_EXECUTOR_ENABLED` 可关闭线程池复现同步基线，`SECKILL_EXECUTOR_TIMEOUT` 表示开始执行前的最长排队时间，`SECKILL_EXECUTOR_RESULT_TTL` 控制结果缓存时间。事务管理器仅为真实事务启用同步，避免 `NOT_SUPPORTED` 幂等预查询保留连接后再为 `REQUIRES_NEW` 申请第二条连接。管理员通知使用用户 `(role, status)` 索引，已有库升级脚本为 `schema.sql`。真实连接池回归通过 `TRADE_CONNECTION_POOL_TESTS=true` 开启。压测工具见 `api/bench/seckill/README.md`，使用独立 MySQL 库与 Redis DB，不连接开发环境 MQ 消费组；分别记录受理延迟、轮询后的最终结果、落库吞吐和售罄拒绝，支付与 MQ 网络传输不计入压测指标。

订单号、支付号采用秒级时间加 64 位随机后缀，分别 30、31 字符，数据库唯一索引继续兜底。压测发现原六位随机后缀的生日碰撞后扩大了随机空间；`TradeNoTests` 各用 10 万并发生成样本验证唯一性与存储长度。

- 业务库 16 表：用户 / 商品 / 订单主表 + 订单明细 / 购物车 / 支付流水 / 秒杀活动 / 秒杀用户额度 / 商品收藏 / 通知发件箱 / 商品通知 / 管理员新订单通知 / 买家发货通知 / 收货地址簿 / 管理员发布通知 / 通知发送历史。
- AI 域独立库 `mall_ai` 包含知识文档、版本、切片、会话、轮次、退款确认及人工工单、消息、通知9张表，使用 `api/src/main/resources/db/schema.sql` 初始化。Java 管理发布、索引状态、本人会话、退款确认与人工工单，Python 写入 Chroma。

## 开发优先级

登录权限细节 > 管理端页面＞核心业务与 AI 链路 。

用户角色编码为 `user` / `admin` / `super_admin`，显示为用户 / 管理员 / super管理员。super管理员使用管理员登录入口并拥有管理端权限；前端保存后端返回的真实角色。data.sql 保留当前数据库账号的实际角色，不执行角色更新。

仪表盘用户总数右侧按管理员、用户、超级管理员分别显示全部账号人数（包含禁用账号），由 `stats.userRoleCounts` 返回。分类销量曲线按 `web/src/assets/ai-pals/` 图片主题固定配色：Claude 陶橙、DeepSeek 靛蓝、Gemini 玫紫、GPT 灰紫，亮色与深色模式的色值共用 `PLUSH_CATEGORIES.chartColors`；其他分类按名称分配颜色，曲线、数据点和图例颜色一致。左侧分类名称与销量所在行使用对应主题色的浅色背景及颜色侧边标记，表格与曲线共用 `getCategorySalesColors`，悬停和深色模式同步调整。超级管理员不可禁用、不可降级，管理端仍可编辑其资料；提升为超级管理员时自动启用。用户管理不提供删除入口或删除接口，超级管理员不可删除。

登录页“记住账号”保存用户名和登录方式，自成功登录起 7 天有效；再次打开登录页时恢复，过期或取消勾选时清除。注册后跳转携带的用户名优先填入，并使用用户登录方式。

仪表盘顶部统计卡片采用原来的桌面四列布局，窗口宽度不超过 1200px 时两列、不超过 600px 时一列，总数右侧以小字展示分类：商品按上架/下架（`stats.productStatusCounts`）；订单总数统计全部订单，明细仅展示待支付/已支付/已发货（复用 `orderStatuses`）；累计销售额按已支付/已发货/已完成（`stats.salesAmountsByStatus`）拆分。销售额总计与明细来自同一次数据库汇总，退款、取消和待支付均不计入；卡片统计为全部历史数据，不随图表的 7/30 天范围改变。

仪表盘趋势图的柱状数据为成交订单数，`trend.orderCount` 与 `trend.salesAmount` 来自同一次按支付日期的汇总，只计已支付、已发货和已完成订单，排除待支付、已取消、已退款和缺少支付时间的记录；没有成交的日期补零。期间合计、图例和坐标轴使用同一成交口径，退款后原支付日的数量与金额同步减少。

仪表盘分类销量表在“销量（件）”右侧展示“库存（件）”，由 `categorySales.stockQuantity` 返回该分类所有上架和下架商品的当前库存合计；库存按当前商品数据汇总，销量按所选日期统计，两次查询在同一只读事务中完成。分类库存使用 long 合计，空分类归入未分类，没有当前商品的历史销量分类库存为零。

仪表盘“最近订单”默认收起，底部居中按钮可展开或收起，面板使用高度过渡动画并遵循减少动态效果偏好；展示仪表盘已加载的数据，展开时不重复请求，展开后可通过“查看全部”进入订单管理。

后台内容区共用 `--admin-panel-bg`：亮色为 `#E8F7FF`，深色为 `#1C303D`，由 `rootConfig.scss` 定义、`AdminLayout.vue` 应用于卡片、表头、详情标签和内容背景。表格悬停使用对应蓝色色阶，统计和模型卡片继续用各自主题色区分数据；个人中心、通知及后台表单也沿用此配色。

邮箱认证：个人中心使用当前密码和邮件验证码绑定唯一邮箱，登录页提供用户名/邮箱两种方式与“忘记密码”表单；`/login` 的 `username` / `email` 二选一，用户角色入口规则相同。旧资料邮箱默认未验证，不用于登录或找回密码；绑定邮箱必须走 `/account/email/code` 与 `/account/email/bind`，普通资料编辑不修改已绑定邮箱。匿名找回接口为 `/account/password-reset/code` 和 `/account/password-reset`。验证码在 Redis 中保存 HMAC，10 分钟有效、60 秒重发间隔、最多 5 次错误，按用途/账号/版本隔离；每小时每邮箱 5 次、每 IP 20 次。QQ SMTP 配置为 `MAIL_*`，授权码只放在 `api/.env`，不记录验证码或授权码。已有库执行 `schema.sql`；`email_verified`、`auth_version` 和生成列 `login_email` 的唯一索引保留未验证历史邮箱。修改密码/绑定邮箱递增登录版本，JWT 和通知连接校验当前版本；绑定成功更新当前登录令牌，重置成功重新登录。“记住账号”仍有效 7 天，邮箱方式同时保存登录方式。`EMAIL_AUTH_INTEGRATION_TESTS=true` 验证真实数据库/Redis且不发送外部邮件，`SMTP_CONNECTION_TESTS=true` 仅检查 SMTP 连接与认证。
