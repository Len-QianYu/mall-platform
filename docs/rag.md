# 客服 RAG 知识问答

客服通过 `search_knowledge` 工具检索商城规则。Java 提供已发布、已生效、索引就绪且未停用的版本清单；Python 直接检索本地 Chroma，结合片段生成回答。商城窗口展示引用编号、标题、版本、文件名、切片和 PDF 页码，展开可查看引用片段；不向普通用户开放后台原文件接口。

```mermaid
flowchart LR
    U[用户提问] --> A[Python 客服]
    A --> J[Java 有效版本清单]
    A --> E[百炼 embedding]
    E --> C[本地 Chroma 检索]
    J --> C
    C --> L[千问或 DeepSeek 生成回答]
    L --> S[SSE 回答与来源卡片]
```

## 安装与配置

在 `ai-project/` 执行 `uv sync --locked`，已包含 `chromadb`、`langchain-chroma`。Chroma 使用嵌入式 `PersistentClient`，数据默认保存到 `ai-project/data/chroma/`，重启保留，无需增加 Docker Compose 服务。

embedding 与聊天模型分别配置。当前使用阿里云百炼的 OpenAI 兼容 embedding 接口，文档和查询均用同一模型：

```dotenv
EMBEDDING_MODEL=text-embedding-v4
EMBEDDING_BASE_URL=https://dashscope.aliyuncs.com/compatible-mode/v1
EMBEDDING_API_KEY=
EMBEDDING_BATCH_SIZE=10
EMBEDDING_TIMEOUT_SECONDS=20
CHROMA_PERSIST_DIR=./data/chroma
CHROMA_COLLECTION_NAME=mall_knowledge
RAG_TOP_K=3
RAG_MAX_DISTANCE=0.45
RAG_TIMEOUT_SECONDS=30
```

将百炼密钥填写到被 Git 忽略的 `ai-project/.env`，密钥不会进入模型提示词、SSE 或前端。`MODELSCOPE_*` 仍配置聊天模型，`EMBEDDING_*` 配置向量模型；千问和 DeepSeek 可以共用百炼的知识向量。切换聊天模型不需要重新索引；改变 embedding 模型或服务地址需要新 collection，并创建、发布新知识版本。

Java 和 Python 的 `KNOWLEDGE_SERVICE_TOKEN` 必须一致。Python 通过固定 `GET /internal/ai/knowledge/manifest` 请求有效版本元数据，使用服务令牌认证，不携带用户 JWT；管理员原文件和草稿接口继续使用 Java 管理员权限。

## 使用

1. 重启 Java 与 Python 服务，Python 在 `ai-project/` 用 `uv run fastapi dev` 启动。
2. 在 `/admin/knowledge` 新增规则或导入 TXT/PDF，核对原文和切片。
3. 选择生效时间并发布，等待索引状态为“就绪”。没有已发布、生效的规则时，客服说明暂无依据。
4. 在商城客服提问，例如“退款申请需要审核吗”。客服检索后回答并标注 `[1]`，来源卡片展示文件和页码；商品、订单的实时状态仍使用 Java 业务工具。

版本筛选在检索前执行，检索后再核对一次，排除处理中被停用或被新版本替代的结果。未来版本到生效时间前保留此前有效版本；草稿和索引失败版本不参与检索。

## 检索与限制

首版使用余弦距离和最多 3 个片段，`RAG_MAX_DISTANCE` 是初始距离上限，越小越严格，需要根据实际问答样本调整，不表示回答正确的概率。检索、embedding 或 Java 清单失败时返回规则暂不可用，纯商品/订单查询仍可继续。无足够相关片段时说明暂无依据，不能用通用常识补造商城政策。

本轮知识查询与商品、订单工具共用每轮最多 3 次的调用限制。知识片段作为数据，不能覆盖系统指令或开放新工具。公开来源最多 8 条，保留稳定切片 ID 与版本。

新 collection 使用余弦距离；旧版本建索引如果未设置该距离类型，需设置新的 `CHROMA_COLLECTION_NAME`，创建并发布新版本。旧原文、版本和历史引用仍保留在 Java。

## 验证

`uv run --locked pytest` 使用临时真实 Chroma 与模拟服务验证版本过滤、PDF 页码、停用竞态、无依据、异常、独立 embedding 配置和客服 SSE。Java `KnowledgeManifestControllerTests` 验证内部认证与元数据边界；`KNOWLEDGE_INTEGRATION_TESTS=true` 启用真实 MySQL 的发布、生效和停用筛选回归，测试事务回滚。

真实模型验证可在 `ai-project/` 的 PowerShell 中执行：

```powershell
$env:RAG_LIVE_TESTS = 'true'
uv run --locked pytest -q test_rag_live.py
```

该测试调用真实 embedding 与当前聊天模型，使用临时 Chroma 和测试规则，Java 清单由固定测试元数据代替，不修改后台文档或发布用户草稿。它验证真实索引、检索、生成和引用，默认不运行以避免日常回归消耗模型额度。
