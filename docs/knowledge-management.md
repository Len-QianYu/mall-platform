# 后台知识库管理

管理端入口为 `/admin/knowledge`，仅 `admin` / `super_admin` 可访问。Java 管理文档、版本、发布状态和切片预览；原文件保存到 RustFS 私有桶。Python 通过内部接口解析 TXT / 文本型 PDF，并在发布时生成 embedding、写入 Chroma。客服知识问答与会话持久化已接入，分别见 [RAG 说明](rag.md) 和 [会话记忆](conversation-memory.md)。

## 本地准备

数据库包含独立 schema `mall_ai` 的 `knowledge_document`、`knowledge_version` 和 `knowledge_chunk` 三张表。沿用当前 Java 数据源及事务，应用账号需要这些表的读写权限。按顺序执行 `api/src/main/resources/db/schema.sql`、`data.sql`：前者创建或补齐业务与 AI 表，后者仅在空业务库中恢复当前业务快照。重复执行保留已有数据。在 `api/` 的 PowerShell 中也可使用初始化与升级工具：

```powershell
mvn.cmd -q dependency:build-classpath "-Dmdep.outputFile=target/knowledge-classpath.txt"
$knowledgeClasspath = (Get-Content -Raw target/knowledge-classpath.txt).Trim()
java --class-path $knowledgeClasspath tools/UpgradeDatabase.java
```

在 `api/.env` 与 `ai-project/.env` 中设置相同的随机 `KNOWLEDGE_SERVICE_TOKEN`，内部接口使用 `X-Knowledge-Token` 认证，不接受用户 JWT。Java 的 `KNOWLEDGE_PYTHON_BASE_URL` 默认为 `http://127.0.0.1:8000`，`KNOWLEDGE_PROCESS_TIMEOUT` 默认为 90 秒，最大 3 分钟。重启 Java 与 Python 服务使配置生效，Python 启动方式仍为 `uv run fastapi dev`。

Python 用 `uv sync` 安装依赖。导入与解析不需要 embedding 配置；发布需要在 `ai-project/.env` 设置 `EMBEDDING_MODEL`、`EMBEDDING_BASE_URL` 和 `EMBEDDING_API_KEY`，服务须支持 OpenAI 兼容的 embeddings 接口。没有配置或索引失败时，版本保留为草稿，显示失败原因并允许重试发布，不冒充发布成功。

Chroma 默认使用 `ai-project/data/chroma` 和 collection `mall_knowledge`，可通过 `CHROMA_PERSIST_DIR` / `CHROMA_COLLECTION_NAME` 修改。模型或 embedding 地址改变时使用新 collection 并重建索引，不能混用不同模型向量。

## 操作流程

1. 新增手工文本，或导入 UTF-8 TXT（可带 BOM，最大 5 MB）/文本型 PDF（最大 10 MB、500 页）。上传人从登录身份取得，“我上传的”筛选不接受客户端指定上传人。
2. 保存原文件和文档版本，再调用 Python 解析。文件保存成功但解析失败时，原文件、失败记录和草稿仍保留，可下载、查看并重新解析。扫描件、加密、损坏 PDF 和无有效文字的文件不会被当作解析成功。
3. 核对原文与只读切片。PDF 切片保留真实页码，可以定位原文；TXT 切片展示规范化原文的字符范围。默认切片长度 800 字符、重叠 120 字符，可在新建版本时调整。
4. 选择生效时间并勾选核对确认，发布时 Python 按稳定切片 ID 幂等写入 Chroma。全部切片就绪后 Java 保存发布状态，失败保留可用旧版本。未来生效的版本到时前仍使用此前已生效版本。
5. 编辑或导入替换文件会创建新版本，历史原文件与切片保留。编辑 PDF 提取文本会产生文本版本，不沿用 PDF 页码。相同上传人再次导入相同文件会提示复用已有版本；同名不同内容不会自动覆盖。
6. 停用整个知识条目，所有已发布版本均被排除于有效版本清单，保留历史原文件和切片。重新使用停用内容需创建并发布新版本。

解析和发布同步执行，数据库事务只覆盖状态变更及结果保存，不跨 Python HTTP 调用持锁。处理状态及一次性操作标识保存在数据库，阻止同一文档并发操作；进程异常中断后，5 分钟可显式重试。迟到的旧结果不能覆盖新操作的状态。

Chroma 中包含建索引的候选与历史版本。客服 RAG 通过知识工具获取并核对 Java 的已发布、已生效、未停用版本清单，按文档与版本筛选 Chroma，不直接搜索整个 collection。

## 管理接口

所有接口位于 `/admin/ai/knowledge`，沿用商城 `{status, payload}` 响应格式；原文件接口返回经过鉴权的文件流。文档列表支持分页、关键词、类型、发布/解析/索引状态和 `mine=true`。

| 方法与路径 | 用途 |
|---|---|
| `GET /documents` | 文档列表 |
| `POST /documents` | 新增文本草稿，字段 `title`、`source`、`text`、`chunkSize`、`chunkOverlap` |
| `POST /documents/{id}/versions` | 保存新文本版本 |
| `POST /import` | multipart 文件导入：`file`、`title`、`source`，可选 `documentId` 与分块参数 |
| `GET /documents/{id}/versions/{version}` | 指定版本详情、历史版本及当前生效版本 |
| `GET /documents/{id}/versions/{version}/file` | 原文件预览，`download=true` 下载 |
| `GET /documents/{id}/versions/{version}/chunks` | 草稿与历史版本切片分页 |
| `POST /documents/{id}/versions/{version}/parse` | 解析失败后重试 |
| `POST /documents/{id}/versions/{version}/publish` | 核对后发布，字段 `effectiveAt`（上海时间） |
| `POST /documents/{id}/disable` | 停用整个条目 |

## 验证

Python `uv run --locked pytest` 覆盖真实多页 PDF、TXT 编码与字符位置、坏文件、内部认证、embedding 未配置，以及真实临时 Chroma 的幂等写入和模型变更校验。embedding 调用使用模拟服务，不消耗真实模型额度。

Java 管理接口测试覆盖普通用户拒绝、两类管理员权限、JWT 上传人筛选和输入校验。`KNOWLEDGE_INTEGRATION_TESTS=true` 启用真实 MySQL 的 `KnowledgePersistenceTests`，覆盖版本更新、发布失败保留旧版本、未来生效、停用、原文件保留及重试去重；所有测试写入在事务中回滚，文件存储、Python 与消息发送使用模拟服务。

前端 `KnowledgeView.spec.ts` 覆盖上传人筛选、发布前核对、解析失败、创建新版本和中英文切换，生产构建同时进行类型检查。
