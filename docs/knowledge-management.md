# 后台知识库管理

管理端入口为 `/admin/knowledge`，仅 `admin` / `super_admin` 可访问。Java 管理文档、版本、发布状态、结构化结果和切片预览；原文件保存到 RustFS 私有桶。Python 解析 TXT 和 PDF 版面、表格，使用本地 Tesseract 识别图片文字，可通过独立配置理解流程图、产品图和统计图，发布时生成文字 embedding、写入 Chroma。客服知识问答与会话持久化已接入，分别见 [RAG 说明](rag.md) 和 [会话记忆](conversation-memory.md)。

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

可直接导入的商城客服 PDF 与对应 Markdown 原文位于 [docs/knowledge-base/](knowledge-base/README.md)，包含商品与地址、订单支付、模拟物流、退款审核和人工客服五个主题。导入前核对文档规则与实际部署，解析后仍需按下面的流程发布才能参与客服检索。

1. 新增手工文本，或导入 UTF-8 TXT（可带 BOM，最大 5 MB）/文本型 PDF（最大 10 MB、500 页）。上传人从登录身份取得，“我上传的”筛选不接受客户端指定上传人。
   导入窗口的知识标题最多50字，文件名自动填入标题时按此限制截取；标题输入框宽280px，文件卡片按文件名在300～420px间自适应，窄屏不超出可用宽度，长文件名在卡片内换行。选中后以 PDF / TXT 类型图标、文件名和大小展示，使用带边框的“移除”文字按钮重新选择。文件导入与新增手工知识均不展示来源填写区，新文件标记为“本地文件”，新手工内容标记为“手工文本”，新版本仍保留原来源。文件导入不展示底部取消按钮。远程文件需先下载到本地再上传。
2. 保存原文件和文档版本，再调用 Python 解析。文件保存成功但解析失败时，原文件、失败记录和草稿仍保留，可下载、查看并重新解析。扫描件通过 OCR 提取可用文字；OCR 或图片模型未就绪时明确提示遗漏的区域，无有效可检索内容、加密和损坏文件不会被当作解析成功。
3. 核对原文与只读切片。PDF 保存内容块、表格行列、原文区域坐标、页码及解析提示；后台可查看结构化表格、OCR 和图形描述、页边文字清理记录，切片支持“查看原文区域”。TXT 仍展示规范化原文字符范围。默认切片长度800字符、重叠120字符；表格按整表或完整行组分片并重复表头，超长单行按列拆分并提示核对。正文暂不跨页合并。
4. 选择生效时间并勾选核对确认，发布时 Python 按稳定切片 ID 幂等写入 Chroma。全部切片就绪后 Java 保存发布状态，失败保留可用旧版本。未来生效的版本到时前仍使用此前已生效版本。
5. 编辑或导入替换文件会创建新版本，历史原文件与切片保留。编辑 PDF 提取文本会产生文本版本，不沿用 PDF 页码。相同上传人再次导入相同文件会提示复用已有版本；同名不同内容不会自动覆盖。
6. 停用整个知识条目，所有已发布版本均被排除于有效版本清单，保留历史原文件和切片。重新使用停用内容需创建并发布新版本。
7. 列表和详情底部的“删除”按钮删除整个条目，包含全部版本、切片、检索向量及 RustFS 原文件；确认框说明历史对话的原文引用将失效。历史聊天文字仍保留，原文件未再被其他知识版本引用时才清理。删除后关闭该条目的详情和 PDF 预览，刷新列表，末页删空时按服务端分页返回有效页码。列表的知识标题、类型、版本、发布状态、解析/索引、切片数量、上传人、上传时间及操作表头和数据分别在各自列中居中对齐。上传人显示最新版本上传账号的用户名，列表接口返回 `createdByUsername`；上传人 ID 继续用于归属筛选。

知识库管理页内容居中，最大宽度1280px；知识版本详情抽屉最大宽度860px，窄屏不超过可用宽度。详情左上角的知识标题使用 `#89E9E0`。预览区右侧下拉按钮切换“原文预览 / 切片预览 / 版本记录”，按钮显示当前页面；切换时保留各页面内容和阅读位置。同一行最左侧的“显示版本信息”按钮打开左下角模态框，尺寸为640×480px，距视口左侧和底部各16px，小屏自动缩小；标题与关闭按钮固定，内容在框内滚动。来源、原文件、发布状态、当前生效版本、解析/索引、切片数量、生效时间、页数/大小统一放在模态框内，宽窗口两列、窄窗口单列，长来源与文件名换行。新打开详情时默认原文预览并关闭版本信息模态框。生效时间与核对确认各占一行。导入和编辑表单的标签位于输入区上方，切片参数按可用宽度排列；较矮窗口只滚动表单内容，标题和保存按钮保持可见。预览内容在固定范围内滚动，操作按钮集中在抽屉底部：“编辑为新版本”使用浅紫色，“导入新版本”使用浅蓝色，“下载原文件”使用浅绿色，悬停和禁用状态保留对应色系；发布仍需填写生效时间并勾选核对确认。

管理员切片的“查看原文区域”优先加载对应 PDF 的裁剪图片；Python 区域服务不可用时，通过管理员鉴权加载该版本的原 PDF，并自动打开切片对应页。没有区域元数据的历史切片可使用已保存的页码预览。切换页码复用已加载的 PDF，切换切片、版本或关闭详情时取消未完成请求并释放预览地址。原文件也不可用时展示接口的具体错误并允许重试。商城公开来源仍只提供当前生效版本的区域图片。

切片卡片使用 `#FFE4BA` 背景与深色文字。导入区选中的 PDF 图标、文件名和大小区域可直接点击预览，不触发上传；列表和版本信息中的 PDF 文件名直接打开独立阅读窗口，通过管理员鉴权加载对应版本的原文件，列表预览无需加载版本详情与切片。关闭窗口保留列表筛选及导入表单，下载失败可重试；关闭或切换文件时取消未完成下载并释放预览地址。

解析和发布同步执行，数据库事务只覆盖状态变更及结果保存，不跨 Python HTTP 调用持锁。处理状态及一次性操作标识保存在数据库，阻止同一文档并发操作；进程异常中断后，5 分钟可显式重试。迟到的旧结果不能覆盖新操作的状态。

删除先将条目退出有效版本清单，并在最新版本保存停用状态和操作标识，再清理 Chroma、RustFS，最后删除数据库中的文档、版本和切片。外部清理不跨数据库事务持锁；正在解析、发布或删除的文档拒绝并发删除。清理失败时保留对象路径及“知识删除未完成，请重试删除”，同入口可继续清理，已删除的文件和向量重复清理不报错。进程中断后需等待5分钟重试；未完成删除的条目不能编辑、发布或复用导入，新导入创建独立条目。已经完成的外部清理不回滚，条目保持停用，全部清理完成后才从数据库移除。

Python 的 `/internal/knowledge/delete` 使用同一服务令牌，只按文档 ID 删除当前配置 collection 内的所有版本，不需要 embedding 密钥或调用模型。当前单进程按文档串行化索引和删除，并拒绝已删除文档的迟到索引请求。历史 collection 的维护由更换模型时的存储清理流程负责。未建立过索引的草稿可直接删除，不依赖 Python 服务。

Chroma 中包含建索引的候选与历史版本。客服 RAG 通过知识工具获取并核对 Java 的已发布、已生效、未停用版本清单，按文档与版本筛选 Chroma，不直接搜索整个 collection。

当前 PDF 的解析方式、800 / 120 参数含义、OCR 与图片模型配置及尚存限制见 [PDF 解析与切片说明](pdf-ingestion-design.md)。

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
| `GET /documents/{id}/versions/{version}/chunks/{index}/regions` | 原文区域元数据 |
| `GET /documents/{id}/versions/{version}/chunks/{index}/region?region=0` | 从对应原 PDF 渲染区域 PNG，需管理员权限 |
| `POST /documents/{id}/versions/{version}/parse` | 解析失败后重试 |
| `POST /documents/{id}/versions/{version}/publish` | 核对后发布，字段 `effectiveAt`（上海时间） |
| `POST /documents/{id}/disable` | 停用整个条目 |
| `POST /documents/{id}/delete` | 永久删除整个条目及全部版本、切片、检索索引和无其他知识引用的原文件；同号可重试 |

## 验证

Python `uv run --locked pytest` 覆盖真实多页 PDF、TXT 编码与字符位置、坏文件、内部认证、embedding 未配置，以及真实临时 Chroma 的幂等写入和模型变更校验。embedding 调用使用模拟服务，不消耗真实模型额度。

Java 管理接口测试覆盖普通用户拒绝、两类管理员权限、JWT 上传人筛选和输入校验。`KNOWLEDGE_INTEGRATION_TESTS=true` 启用真实 MySQL 的 `KnowledgePersistenceTests`，覆盖版本更新、发布失败保留旧版本、未来生效、停用、原文件保留及重试去重；所有测试写入在事务中回滚，文件存储、Python 与消息发送使用模拟服务。

前端 `KnowledgeView.spec.ts` 覆盖上传人筛选、发布前核对、解析失败、创建新版本和中英文切换，生产构建同时进行类型检查。

`KnowledgeDeletionPersistenceTests` 使用随机测试账号和文档验证真实 MySQL 的多版本删除、有效清单退出、原文件共享、并发保护和失败重试，结束后清理本次测试记录；Python、RustFS 和消息发送使用模拟服务。Python 通过临时真实 Chroma 验证按文档删除全部版本、保留其他条目、内部鉴权、迟到索引保护和失败响应，embedding 使用模拟服务。前端回归覆盖列表与详情删除、取消、失败重试、重复点击、分页与英文文案。
