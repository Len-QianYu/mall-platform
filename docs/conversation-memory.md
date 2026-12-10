# 客服会话记忆

聊天内退款确认卡片与失败重试动作也按本人会话保存，协议和升级说明见 [聊天退款申请](chat-refund.md)。

登录后的商城客服自动保存会话、消息及当时的商品、订单和知识来源。重新打开客服、刷新页面或重新登录后，可以恢复本人会话、切换历史会话、加载更早消息或新建对话。游客继续使用当前页面内的上下文。

会话归属由 Java 的已验证 JWT 确定，Python 通过 Java HTTP 接口获取上下文，不直连 MySQL。管理员只能在商城客服中访问自己的 AI 会话；后台人工工单仅展示用户主动附上的近期对话快照，不开放全量会话回看，见 [人工客服](human-support.md)。

## 数据库与配置

按顺序执行 `api/src/main/resources/db/schema.sql`、`data.sql`。schema 创建或补齐商城业务与 AI 表，包括独立 `mall_ai` schema 的 `conversation` 与 `conversation_turn`；data 只在空业务库中恢复当前业务快照。每条轮次记录包含用户消息、助手回复、请求号、状态和来源快照，会话记录包含用户归属及历史摘要。重复执行保留已有数据。

在 `api/` 的 PowerShell 中也可使用：

```powershell
mvn.cmd -q dependency:build-classpath "-Dmdep.outputFile=target/knowledge-classpath.txt"
$memoryClasspath = (Get-Content -Raw target/knowledge-classpath.txt).Trim()
java --class-path $memoryClasspath tools/UpgradeDatabase.java
```

内部会话写入同时要求用户 JWT 与 `X-Memory-Token` 服务凭据。默认复用双方已有的 `KNOWLEDGE_SERVICE_TOKEN`，如需独立配置，在 Java/Python `.env` 中同时设置 `MEMORY_SERVICE_TOKEN`；未设置时无需新增密钥。Python 的 `MEMORY_SUMMARY_TIMEOUT_SECONDS` 默认为 10 秒，Java `ai.memory.turn-lease-seconds` 默认为 120 秒。

配置和代码变更后重启 Java、Python；启动方式不变。

## 使用与上下文

- 登录后打开客服，会恢复上次选择的本人会话；浏览器只保存当前会话 ID，消息及摘要保存在 Java 数据库。
- 订单查询直接将回复正文中的订单号显示为链接，跳转路径使用该轮查询来源里的真实订单 ID；不会把展示订单号当成数据库 ID。正文未提及的订单号以简洁文字入口补充，已出现的订单不重复展示卡片。实时回复和恢复后的历史使用同一规则，退款选择保留订单号旁的“申请退款”按钮。
- “新对话”开始空白会话，历史会话保留。聊天窗口左侧列出历史会话，点击标题即可切换，当前会话高亮显示；窄屏通过“历史会话”按钮展开侧栏，选择后自动收起。列表支持刷新与加载更多会话，较长会话可加载更早消息。
- 删除会话需要界面确认，服务端将其停用，后续查询和模型生成不能再使用该会话；迟到的旧结果不能恢复已删除记录。
- 每轮由服务端加载最近最多 10 轮成功对话。较早成功对话由聊天模型压缩成摘要并保存，保留用户明确表达的名字、预算、目标与商品/订单标识。生成摘要失败时使用用户原话及对象标识的简短记录，后续仍可继续聊天。
- 输入上下文总长度不超过 16000 字符；超出时按完整轮次裁剪。历史完整内容仍可在会话列表查看。失败、已停止和未完成的轮次不进入后续模型上下文，部分输出可在界面查看和重新生成。
- 摘要及历史都作为上下文数据，不能覆盖系统指令。历史价格、库存、订单状态和规则回答需要重新查询；来源快照保留当时的文件、版本与 PDF 页码。
- 登录凭据和模型密钥不会作为会话字段保存。明确的密钥、Bearer 凭据、手机号及“收货地址：…”文本在持久化前做基础脱敏；工具不输出收货资料，内部推理内容不保存。

## 幂等与停止生成

每轮客户端生成 `request_id`，重试复用原请求号。同一会话同号不同消息会被拒绝；已完成的请求直接返回已有答案，不再次调用模型。失败或停止的最后一轮可使用同号重新生成，替换该轮未完成回复，不增加重复用户消息。

同一会话只允许一轮生成，状态在数据库中控制，适用于多个 Python 进程。Python 每 5 秒保存部分回复和来源、续期生成租约；完成后先保存，再发送 SSE `done`。断开连接时尝试保存为 `STOPPED`。进程异常退出后保留最后保存的部分文本，租约过期后可恢复为失败并重试。新的生成令牌防止旧请求的迟到写入覆盖新结果。

订单来源快照保留 `id`、`orderNo`、`totalAmount`、`status`、`refundRequestedAt` 和 `refundStatus`。Java 保存接口接受空退款状态或 `PENDING`／`APPROVED`／`REJECTED`／`WITHDRAWN`，兼容没有 `refundStatus` 的旧快照，并继续拒绝收货资料等非公开字段。Python 与 Java 字段约定须一致，否则进度与完成保存会被拒绝，租约到期后历史会显示“回复已中断”。这种失败记录需要重新发送，不能直接改成成功状态。

## 接口

| 接口 | 说明 |
|---|---|
| `GET /ai/conversations` | 分页查询本人会话，每页默认 20 条 |
| `POST /ai/conversations` | 创建会话，字段 `creationId`，同号创建返回已有会话 |
| `GET /ai/conversations/{id}?before=...` | 查询本人消息，每次 20 轮，`before` 加载更早记录 |
| `POST /ai/conversations/{id}/delete` | 本人删除会话 |
| `POST /internal/ai/conversations/start` | AI 开始或重放一轮，返回上下文和受控生成令牌 |
| `POST /internal/ai/conversations/{id}/turns/{requestId}/progress` | AI 保存部分回复及续期 |
| `POST /internal/ai/conversations/{id}/turns/{requestId}/finish` | AI 保存终态与回复 |
| `POST /internal/ai/conversations/{id}/turns/{requestId}/summary` | AI 保存摘要及覆盖位置 |

普通用户即使拥有本人 JWT，也不能伪造助手回复或摘要写入，内部写接口另外检查服务凭据，所有操作仍按 JWT 归属查询。

Python `/chat` 与 `/chat/stream` 的持久化调用携带用户 JWT、`message`、`request_id` 和可选 `conversation_id`。首次没有会话 ID 时自动创建；不接收客户端 `history`。SSE 新增 `meta`，包含会话 ID、轮次 ID、用户/助手消息标识和请求号，生成令牌不发送给浏览器。

旧客户端不携带这些字段时继续使用原 `message` / `history` 协议。商城登录后的新客户端自动启用持久化，游客保持原协议。

## 验证

Java `ConversationControllerTests` 验证 JWT 归属和双重写入鉴权；`MEMORY_INTEGRATION_TESTS=true` 启用真实 MySQL 的 `ConversationPersistenceTests`，覆盖身份隔离、幂等、停止与失败、租约恢复、摘要位置、敏感字段及两个线程的并发生成。测试使用独立随机账号和请求号，事务回滚；并发用例显式清理自身数据，不发送真实消息或支付请求。

Python `test_memory.py` 验证服务端上下文、摘要、完成请求重放、来源保存、SSE 身份标识、保存失败以及断开连接时的部分回复。前端测试覆盖恢复、切换身份后的迟到响应和同号重试。

真实模型与 Java 验证需显式开启，测试使用临时账号，调用当前聊天模型并在恢复与摘要测试之间等待一分钟，以适应开发模型限速。按以下顺序运行并清理：

```powershell
# api/：准备临时账号，凭据只保存在被 Git 忽略的 target 文件
java --class-path $memoryClasspath tools/MemorySmokeData.java seed
# ai-project/
$env:MEMORY_LIVE_TESTS = 'true'
uv run --locked pytest -q test_memory_live.py
# 无论测试成功或失败，回到 api/ 清理本工具创建的账号和会话
java --class-path $memoryClasspath tools/MemorySmokeData.java cleanup
```

真实测试验证 Python 客户端重建后的历史恢复、较早消息被摘要后继续回忆名字和预算，不修改已有用户的会话。
