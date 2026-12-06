# 人工客服对话与工单

商城智能客服通过人工工单保存对话，并在原客服窗口与人工实时交流。工单和消息由 Java 保存，前端直接调用 Java；Python、模型或知识检索不可用时仍可以联系人工。未接单时展示等待状态，用户可以先发送消息；管理员接单后实时收发。

## 使用

1. 点击客服窗口顶部的“联系人工客服”，或在聊天中输入“转人工”“人工客服”。AI 回复失败或知识检索没有有效来源时，消息旁也显示人工入口。
2. 登录后填写标题和问题，可关联本人订单：选项展示商品图片、名称、数量、金额、状态和下单时间，支持按商品名或订单号筛选；选中后展示完整商品明细。可选择附上当前会话最近10轮对话，附带内容是提交时的脱敏快照。游客先登录，再提交。
3. 提交后原客服窗口切换为人工对话，停止当前 AI 回复。输入框直接给人工发送消息，管理员回复自动显示；可结束人工对话或返回智能客服。关闭、刷新后可恢复上次人工对话；“我的客服工单”页面也可点击“在客服窗口交流”继续。
4. 管理员在 `/admin/support` 筛选待处理工单并接单，接单后回复。两位管理员同时领取时仅一人成功；已禁用或降级管理员的工单可由其他管理员重新接单。
5. 新工单提醒启用的管理员，用户发送消息提醒接单管理员；人工接单、回复和解决会通知用户。每次工单或消息提交后，Java 通过现有 WebSocket 发送 `support_refresh`，携带工单标识，刷新用户窗口与后台队列。消息正文仍通过本人/管理员接口鉴权读取。断线时打开的窗口每5秒同步，重连和重新获得焦点后立即恢复，离线消息不会丢失。
6. 用户或接单管理员可以标记已解决，已解决工单不再接受新留言；新的问题另建工单。每人最多同时保留5个未解决工单。

## 数据库与启动

执行 [schema.sql](../api/src/main/resources/db/schema.sql)，新增 `mall_ai.support_ticket`、`support_message`、`support_notification` 三张表，支持重复执行并保留记录。沿用统一数据库升级方式，见 [SQL 使用说明](../api/src/main/resources/db/README.md)。重启 Java，前端使用开发服务器或重新构建，不需要修改模型配置或新增消息 Topic。

## 接口和边界

| 接口 | 用途 |
|---|---|
| `GET/POST /support/tickets` | 本人工单列表、创建工单 |
| `GET /support/tickets/{id}?before=...` | 本人工单详情，消息每次50条 |
| `POST /support/tickets/{id}/reply` | 用户补充留言 |
| `POST /support/tickets/{id}/resolve` | 用户标记已解决 |
| `GET /admin/support/tickets?status=...&mine=...` | 管理员工单队列和本人接单筛选 |
| `GET /admin/support/tickets/{id}` | 管理员查看工单及用户附带内容 |
| `POST /admin/support/tickets/{id}/claim` | 串行领取工单 |
| `POST /admin/support/tickets/{id}/reply` | 接单管理员人工回复 |
| `POST /admin/support/tickets/{id}/resolve` | 接单管理员标记已解决 |

创建接收 `requestId`、`subject`、`content`、可选 `orderId` 和 `conversationId`，用户身份取自已验证 JWT。标题最多120字，留言最多4000字；关联订单和会话再次校验本人归属，正文及快照使用现有会话脱敏规则。人工消息记录发送者身份，与 AI 问答轮次分别保存；人工回复不会直接执行退款等业务操作。

创建请求号绑定用户和内容，留言请求号绑定工单、发送者身份和内容；同号同内容返回已有结果，同号不同内容返回409。创建锁定用户行检查未解决数量，接单、留言和解决锁定工单行。前端提交超时后保留原内容和请求号重试，避免重复工单和重复留言。

通知类型为 `SUPPORT_TICKET` / `SUPPORT_REPLY`，独立持久化、合并排序分页；已读和删除仍按接收人归属处理，不删除工单或消息。

AI 会话和人工消息分别保存、切换展示，人工交流不调用模型。浏览器只按账号保存上次人工工单标识和窗口模式，不保存消息正文；账号变化丢弃旧请求的迟到结果。实时推送沿用当前单实例 WebSocket，消息先提交再推送，事务回滚不发布事件。

## 验证

Java `SupportTicketControllerTests` 和 `SupportTicketServiceTests` 覆盖 JWT、管理员权限、内容校验、订单/会话归属、重复创建与回复、接单冲突、脱敏及终态限制。`SupportTicketPersistenceTests` 使用 `SUPPORT_INTEGRATION_TESTS=true` 显式启用，验证真实数据库事务和通知合并，测试使用临时账号并回滚写入，不发送外部消息。

前端 `SupportTickets.spec.ts` 验证订单明细选择、原窗口人工交流、双方实时消息、停止 AI、刷新恢复、断线同步、账号隔离及同号重试；`NotificationsStore.spec.ts` 验证人工事件与普通通知隔离。Java `SupportNotificationServiceTests`、`NotificationSocketTests` 验证提交后推送、回滚不推送、鉴权接收人和不广播正文。构建同时检查类型和页面模板。
