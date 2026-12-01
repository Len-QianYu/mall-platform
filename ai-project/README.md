# 智能客服 Python 工程

使用 Python 3.12+。第一阶段依赖包括 FastAPI、LangChain、LangGraph、HTTPX、Pydantic 配置读取及 SSE。`langchain-openai` 用于对接支持 OpenAI 兼容接口的模型服务，可配置魔搭或 DeepSeek 的服务地址与模型名称。

架构约定：**Python 直接连接向量数据库做知识检索。** Python 负责文档分块、生成 embedding 和检索；商品、订单等业务数据继续通过 Java API 获取。

向量数据库选用 **Chroma**。第二阶段实现知识问答时，使用 `chromadb.PersistentClient` 本地持久化知识片段与向量，通过 `langchain-chroma` 接入检索。embedding 模型由 Python 显式配置，文档与查询使用同一模型。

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

当前 `main.py` 使用 FastAPI 和 LangChain 的 `create_agent`（基于 LangGraph）实现 `POST /chat` 普通聊天与 `POST /chat/stream` SSE 流式聊天，均可携带最近几轮上下文。商城前台已接入模型实时增量、打字光标、停止生成及失败重试。商品与订单工具、知识检索、会话持久化、退款申请及后台知识库管理仍待实现。开发范围与阶段验收见 [AGENT.md](AGENT.md)；`chromadb`、`langchain-chroma` 和 Ragas 等依赖在相应阶段再引入。

## 配置与启动

首次运行时，在 `ai-project/` 目录复制配置模板并填写魔搭 API 密钥：

```powershell
Copy-Item .env.example .env
```

`MODELSCOPE_API_KEY` 填写魔搭令牌，`MODELSCOPE_MODEL` 填写模型名称（默认 `Qwen/Qwen3.5-27B`）。`.env` 不提交到仓库；程序始终读取 `main.py` 同目录的 `.env`，同名环境变量优先。超时、最大输出 token、温度及思考开关也可在 `.env` 中设置，默认关闭思考输出。

魔搭账号需完成邮箱验证才能调用模型。如提示账号暂无模型调用权限，请先在[魔搭账号设置](https://modelscope.cn/my/settings/account)完成邮箱验证，并确认所选模型的调用权限。

启动聊天服务（默认 `http://127.0.0.1:8000`）：

```bash
uv run --locked python main.py
```

开发时可使用自动重载：

```bash
uv run --locked uvicorn main:app --reload --host 127.0.0.1 --port 8000
```

打开 `http://127.0.0.1:8000/docs` 可直接测试 `POST /chat`，也可在 PowerShell 中调用：

```powershell
$body = @{ message = "你好，请介绍一下自己" } | ConvertTo-Json
Invoke-RestMethod -Uri http://127.0.0.1:8000/chat -Method Post -ContentType 'application/json; charset=utf-8' -Body ([System.Text.Encoding]::UTF8.GetBytes($body))
```

请求格式为 `{"message":"你好"}`，成功返回 `{"reply":"模型生成的回复"}`。可选 `history` 携带上下文，例如：

```json
{
  "message": "我叫什么？",
  "history": [
    { "role": "user", "content": "我叫小明" },
    { "role": "assistant", "content": "你好，小明" }
  ]
}
```

消息去除首尾空白后须为 1～4000 个字符；`history` 只接受按顺序排列的完整 `user` / `assistant` 消息对，最多 10 轮，本轮及历史总长度不超过 16000 个字符。参数无效返回 422，模型调用失败返回 502，限流或额度不足返回 503，超时返回 504。每次请求独立，服务端不保存历史消息，也不调用商城业务接口。

## SSE 流式回复

`POST /chat/stream` 使用相同的 `message` / `history` 请求格式，返回 `text/event-stream`。LangGraph 的模型文本增量直接形成 `delta` 事件，不展示模型内部思考或工具调用；每 15 秒发送注释心跳。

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

启动前端 `web/` 中的 `npm run dev` 后，商城页面右下角可打开智能客服。前端默认通过 Vite 的 `/ai-api` 同源代理访问 Python 8000 端口；对话只保存在当前页面内存中，跨商城页面保留，清空、刷新、登录、退出或切换账号后重置。

运行聊天接口测试（通过模拟魔搭 HTTP 响应验证接口，不调用真实模型）：

```bash
uv run --locked pytest
```
