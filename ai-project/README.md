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

当前入口仍为初始化示例，客服功能与 Chroma 检索尚未实现。开发范围与阶段验收见 [AGENT.md](AGENT.md)；`chromadb`、`langchain-chroma` 和 Ragas 等依赖在相应阶段再引入。
