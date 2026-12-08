# 智能客服 Python 工程

“订单到哪了”复用 `get_my_order_detail` 查询 Java 状态机生成的模拟物流，回答明确区分模拟位置、预计时间和真实订单状态；旧轨迹在追问时重新查询。实现与验证见 [订单物流](../docs/order-tracking.md)。

Agent 默认首选 DeepSeek，未配置或失败时自动使用现有魔搭千问；长历史摘要也使用同一路由。管理端 `/admin/models` 展示当前路由、失败原因及恢复状态，配置、流式恢复与验证见 [模型保底](../docs/model-fallback.md)。

后台 `/admin/tools` 使用 Vue Flow 管理工具调用总开关及七项工具开关，Python 在模型选择与实际执行前检查，普通聊天、SSE 和保底路由均生效。配置持久化到 `TOOLS_CONFIG_PATH`，默认 `data/tool-config.json`，详细说明见 [客服工具管理](../docs/tool-management.md)。

客服调用追踪与离线评测已接入，包含确定性回归、63 条冻结样本的真实模型评测、独立 Java／MySQL／Chroma 联调、知识题模型对照和可选 Ragas 忠实度评分。`eval/results/` 保存脱敏报告，生产调用日志在 `data/traces/`；方法与复现见 [客服评测](../docs/evaluation.md) 和 [评测入口](eval/README.md)。

每批修改前运行 `uv run --locked --extra evaluation python -m eval.prechange`，默认只跑普通回归并保存源码指纹；修改后按同一设置加 `--phase after` 复测。后台 `/admin/observability` 分别控制运行追踪和修改时模型测评，默认关闭；模型测评开启或显式指定 `--with-model` 才消耗真实模型 token。`prompts/` 始终保存静态提示词版本；开启追踪后，工具结果、提示词版本、执行过程与耗时直接显示在 Python 服务终端，不保存追踪文件。`[测评]` 显示实际计划题数和执行进度。见 [项目可观测性](../docs/observability.md)。

多轮导购通过 `ShoppingContext` 保存筛选条件和候选顺序，查询工具只修改明确变化的条件，序号与单一商品指代由程序绑定。登录状态从 Java 已完成的来源记录恢复，游客携带页面内状态；协议与验证见 [商品导购](../docs/product-shopping.md)。

登录后的持久化聊天通过 Java 加载本人会话上下文，保存回复、来源、状态和较早消息摘要。支持 SSE `meta`、同号重放、停止后的部分回复和失败重试。配置与验证见 [会话记忆](../docs/conversation-memory.md)。

聊天内退款已接入：`prepare_refund_request` 工具准备本人订单确认卡片，用户确认后由程序调用 Java 现有退款申请服务，管理员审核后才执行退款。数据库升级、确认协议与测试见 [聊天退款申请](../docs/chat-refund.md)。

使用 Python 3.12+。第一阶段依赖包括 FastAPI、LangChain、LangGraph、HTTPX、Pydantic 配置读取及 SSE。`langchain-openai` 用于对接支持 OpenAI 兼容接口的模型服务，可配置魔搭或 DeepSeek 的服务地址与模型名称。

架构约定：**Python 直接连接向量数据库做知识检索。** Python 负责文档分块、生成 embedding 和检索；商品、订单等业务数据继续通过 Java API 获取。

向量数据库使用 **Chroma**，通过 `chromadb.PersistentClient` 本地持久化，并通过 `langchain-chroma` 检索。`search_knowledge` 工具先从 Java 获取有效版本清单，再直接查 Chroma，输出带来源和 PDF 页码的回答。embedding 独立配置，当前推荐百炼 `text-embedding-v4`，文档与查询使用同一模型，千问与 DeepSeek 可共用。配置与验证见 [RAG 说明](../docs/rag.md)。

后台知识处理已接入：`/internal/knowledge/parse` 解析 TXT 和 PDF 版面、表格、本地 OCR 与可选图片理解，保留结构化内容和页码区域；`/internal/knowledge/region` 从原 PDF 渲染可核对区域；`/internal/knowledge/index` 在发布时调用独立 embedding 服务，幂等写入 Chroma并清理同版本过时切片。Java 与 Python 配置相同的 `KNOWLEDGE_SERVICE_TOKEN`，原文件、草稿切片与结构化内容由 Java 管理。未配置 embedding 时可保存、解析与预览草稿，发布显示配置缺失并保留旧版本。配置及边界见 [PDF 解析说明](../docs/pdf-ingestion-design.md) 与 [知识库管理](../docs/knowledge-management.md)。客服知识检索、会话持久化与较早摘要已接入。

在 `ai-project/` 目录使用 uv 安装运行依赖：

```bash
uv sync --locked --no-dev
```

使用 uv 安装运行依赖及开发依赖（pytest、pytest-asyncio）：

```bash
uv sync --locked
```

依赖统一在 `pyproject.toml` 中维护，`uv.lock` 锁定版本。修改依赖后更新锁文件并同步环境：

```bash
uv lock
uv sync --locked
```

当前 `api/main.py` 使用 FastAPI 和 LangChain 的 `create_agent`（基于 LangGraph）实现 `POST /chat` 与 `POST /chat/stream`，`tools/mall_tools.py` 注册商品搜索、商品详情、分类、本人订单列表和订单详情及知识检索六个只读查询工具及退款确认卡片准备工具。模型通过工具调用选择查询，Python 使用 HTTPX 调用固定 Java API，由 Java 查库、鉴权并校验订单归属，不生成或执行 Text2SQL。商城前台支持流式文字、查询进度、商品与订单入口、停止生成及失败重试。后台知识库管理已接入；客服知识检索已接入；会话持久化与较早消息摘要已接入，聊天内退款申请已接入，模型仅准备确认卡片，用户确认后由程序提交。开发范围与阶段验收见 [AGENT.md](AGENT.md)。

## 配置与启动

首次运行时，在 `ai-project/` 目录复制配置模板并填写魔搭 API 密钥：

```powershell
Copy-Item .env.example .env
```

`.env.example` 随功能更新，已有 `.env` 需要补齐模板新增配置项，并保留已填写的密钥和自定义值；配置类提供默认值时，省略相应配置也能运行。配置变更后重启 Python 服务生效。

`MODELSCOPE_API_KEY` 填写魔搭令牌，`MODELSCOPE_MODEL` 填写模型名称（默认 `Qwen/Qwen3.5-27B`）。`.env` 不提交到仓库；程序始终读取 `ai-project/` 根目录的 `.env`，同名环境变量优先。超时、最大输出 token、温度及思考开关也可在 `.env` 中设置，默认关闭思考输出。

魔搭账号需完成邮箱验证才能调用模型。如提示账号暂无模型调用权限，请先在[魔搭账号设置](https://modelscope.cn/my/settings/account)完成邮箱验证，并确认所选模型的调用权限。

同时启动 Java 商城服务，默认地址为 `http://127.0.0.1:8080`。Python `.env` 可设置 `JAVA_API_BASE_URL` 和 `JAVA_API_TIMEOUT_SECONDS`（默认 10 秒）。模型须支持 OpenAI 兼容工具调用；现有配置默认使用 Qwen。商品预算使用 Java `/product` 的 `minPrice` / `maxPrice` 参数，须加载本次 Java 修改。

在 `ai-project/` 目录启动开发服务（默认 `http://127.0.0.1:8000`，自动重载）：

```bash
uv run fastapi dev
```

`pyproject.toml` 已通过 `[tool.fastapi]` 将默认入口设置为 `api.main:app`，无需指定文件路径。配置仍读取 `ai-project/` 根目录的 `.env`。

打开 `http://127.0.0.1:8000/docs` 可直接测试 `POST /chat`，也可在 PowerShell 中调用：

```powershell
$body = @{ message = "你好，请介绍一下自己" } | ConvertTo-Json
Invoke-RestMethod -Uri http://127.0.0.1:8000/chat -Method Post -ContentType 'application/json; charset=utf-8' -Body ([System.Text.Encoding]::UTF8.GetBytes($body))
```

请求格式为 `{"message":"你好"}`，成功响应的主要字段为 `reply`；有知识来源、导购状态或持久化会话时还会返回相应元数据，追踪 ID 位于响应头 `x-chat-trace-id`。可选 `history` 携带游客或旧客户端的页面内上下文，例如：

```json
{
  "message": "我叫什么？",
  "history": [
    { "role": "user", "content": "我叫小明" },
    { "role": "assistant", "content": "你好，小明" }
  ]
}
```

消息去除首尾空白后须为 1～4000 个字符；`history` 只接受完整 `user` / `assistant` 消息对，最多 10 轮，本轮及历史总长度不超过 16000 个字符。参数无效返回 422，模型调用失败返回 502，限流返回 503，超时返回 504。登录用户携带 `request_id` 和可选 `conversation_id` 启用 Java 会话持久化，历史由服务端加载，此时不接受客户端 `history`；不携带 `request_id` 的旧协议继续使用页面内历史。游客可查询公开商品；登录请求在 `Authorization: Bearer ...` 头中传递商城 JWT，Python 先通过 Java `/user/profile` 验证身份，订单工具沿用该 JWT 调用 Java 本人订单接口。无效登录返回 401，无权访问返回 403；令牌不放入请求体、模型消息或工具参数。

## 商城数据工具

| 工具 | Java API | 行为 |
|---|---|---|
| `search_products` | `GET /product` | 关键词、真实分类、预算、排序和分页，只查在售商品 |
| `get_product_detail` | `GET /product/{id}` | 查询最新价格、库存和商品描述 |
| `list_product_categories` | `GET /product/categories` | 查询实际在售分类 |
| `list_my_orders` | `GET /order` | 当前登录账号的订单及状态，每页最多 8 条 |
| `get_my_order_detail` | `GET /order/{id}` | 本人订单、支付、发货及退款申请状态 |
| `search_knowledge` | `GET /internal/ai/knowledge/manifest` + Python 直连 Chroma | 只检索有效知识版本，返回引用片段及 PDF 页码 |

每轮最多执行 3 次业务工具查询，超限后禁用本轮工具，让模型依据已有结果回答。工具输入校验 ID、分页、价格和状态，不能传入 SQL、接口 URL 或用户 ID。订单的数据库 `id` 与展示 `orderNo` 分开；手机号、地址、备注和个人资料不进入模型及 SSE 结果。接口失败会返回明确的工具错误，不当作空列表；不存在与不可访问的订单不暴露他人数据。查询工具保持只读；prepare_refund_request 仅准备确认卡片，用户确认后程序提交退款申请，实际退款由管理员审核触发。

## SSE 流式回复

`POST /chat/stream` 使用相同请求格式，返回 `text/event-stream`。工具执行前发送 `status`，查询成功后发送 `sources`（`kind` 为 `products` / `product` / `orders` / `order` / `knowledge`，携带脱敏结果），模型回答形成 `delta`。持久化会话通过 `meta` 返回会话与轮次标识，退款卡片通过 `confirmation` 更新；模型中途保底时通过 `reset` 清除未完成文字后继续生成。不展示内部思考或工具参数，每 15 秒发送注释心跳。历史来源和导购状态用于候选绑定，实时价格与状态仍通过工具重新查询。

```text
event: delta
data: {"content":"你好"}

event: delta
data: {"content":"，有什么想聊的吗？"}

event: done
data: {"status":"success"}

```

模型失败、限流、超时、空回复或上游流异常结束时，发送 `error` 事件（`code` 为 502 / 503 / 504，`message` 为脱敏提示，`retryable` 为 `true`），随后发送 `done` 事件 `{"status":"error"}`。流开始后 HTTP 状态保持 200，客户端应以事件判断结果；无效请求仍在建立流前返回 HTTP 422。客户端主动断开时取消并关闭模型流，不继续生成或自动重试。

代理须关闭响应缓冲及缓存，保留 SSE 长连接；服务返回 `Cache-Control: no-cache, no-transform` 和 `X-Accel-Buffering: no`。模型总超时仍由 `MODELSCOPE_TIMEOUT_SECONDS` 控制。

启动前端 `web/` 中的 `npm run dev` 后，商城页面右下角可打开智能客服。前端默认通过 Vite 的 `/ai-api` 同源代理访问 Python 8000 端口。登录会话由 Java 持久化，刷新或重新登录后可恢复；“新对话”保留历史，“删除会话”经确认后停用该会话。游客使用页面内历史，账号变化时重载本人会话。

运行聊天接口测试（通过模拟魔搭 HTTP 响应验证接口，不调用真实模型）：

```bash
uv run --locked pytest
```
