# 聊天内退款申请

商城客服支持选择本人订单、收集退款理由、展示确认卡片和提交退款申请。申请继续进入现有后台订单管理的“退款待审核”列表，管理员同意后才执行退款。

## 使用

1. 登录商城并打开智能客服，输入“我要申请退款”或查询本人订单。
2. 退款申请时只展示已支付、未发货且尚未申请退款的本人订单，点击“申请退款”，选择理由并生成确认卡片；也可直接在聊天中说明订单号和理由。多个订单由用户选择，理由未明确时客服追问。
3. 核对卡片中的订单号、商品、金额和理由，点击“确认提交”或在下一轮明确回复“确认退款申请”。卡片有效期为 5 分钟，取消确认不提交申请。
4. 提交成功后显示“退款申请已提交，请等待管理员审核”，通过“查看订单”或继续聊天查询进度。
5. 管理员在现有订单管理页面筛选待审核退款，审核同意后复用原支付退款流程。

只有已支付、未发货且尚未申请退款的订单可准备申请。准备卡片不会改变订单、支付流水、库存或销量；确认提交后订单仍保持 `PAID`，保存原退款理由和首次申请时间并暂停发货。管理员审核退款成功后才改变订单与流水状态并回补库存。

`list_my_orders(refundable_only=true)` 使用 Java `/order?refundableOnly=true`，在数据库计数和分页前筛选可申请订单。结果及历史来源中的 `refundableOnly` 标记让前端只展示可申请退款的卡片，提交成功的订单从候选中隐藏；没有可申请订单时显示明确提示。

## 数据库与启动

已有会话库执行 [upgrade-ai-chat-refund.sql](../api/src/main/resources/db/upgrade-ai-chat-refund.sql)。新建会话库直接执行 [upgrade-ai-memory.sql](../api/src/main/resources/db/upgrade-ai-memory.sql)，已包含退款确认表及轮次确认动作字段。脚本均可重复执行。旧业务库还需已执行 [upgrade-order-refund-requests.sql](../api/src/main/resources/db/upgrade-order-refund-requests.sql)。

退款确认保存在 `mall_ai.conversation_refund`，绑定用户、会话、订单、理由与有效期，状态为 `PENDING`、`SUBMITTED`、`CANCELLED` 或 `EXPIRED`。`conversation_turn.action_response` 保存用户的原确认动作，刷新后的失败重试复用原请求号和原卡片。

重启 Java 和 Python，前端构建或开发服务加载新代码。沿用会话记忆的 JWT 与 `X-Memory-Token` 双重鉴权，不需要新增密钥、消息 Topic 或后台页面。

## 接口和提交边界

| 接口/事件 | 用途 |
|---|---|
| `prepare_refund_request(order_id, reason)` | 模型工具，只准备并展示确认卡片 |
| `POST /internal/ai/conversations/{id}/turns/{requestId}/refund/prepare` | Java 验证本人订单、状态和当前生成租约，保存确认摘要 |
| `POST /internal/ai/conversations/{id}/turns/{requestId}/refund/respond` | 验证用户本轮确认动作后，取消卡片或复用 `OrderService.requestRefund` 提交申请 |
| SSE `confirmation` | 当前卡片与状态；`confirmation: null` 清除卡片 |
| `GET /ai/conversations/{id}` | 恢复本人会话、当前卡片和失败轮次的原动作 |

前端确认请求示例：

```json
{
  "message": "确认退款申请",
  "conversation_id": "10000000-0000-0000-0000-000000000001",
  "request_id": "request-0000000002",
  "action_response": {
    "confirmation_id": "20000000-0000-0000-0000-000000000001",
    "decision": "confirm"
  }
}
```

确认请求仅传确认标识和决定，订单、金额和理由取自 Java 保存的卡片。确认动作纳入轮次请求哈希；同号修改卡片或决定会被拒绝。模型没有申请提交工具，确认处理直接走程序分支，不要求模型再次授权。用户修改订单、理由或继续其他消息时旧待确认卡片失效；重新准备后必须再次确认。过期、取消、跨会话及他人订单的卡片不能提交。

确认状态更新与原订单退款申请在同一数据库事务内完成。重复确认不会重复申请或改变首次申请时间。提交超时先查询本人会话和订单实际状态，不自动重放写请求；无法确定结果时保存失败状态，用户可查看订单并主动重试。停止聊天回复不能撤销已经提交的申请。

## 验证

Python `test_refund.py` 覆盖准备与提交隔离、普通/SSE 确认、取消、同号重放、超时结果查询与可重试失败、非法确认数据，以及普通对话中的“确认”不误触发退款。使用模拟模型和 Java HTTP，不调用真实模型。

Java `ConversationControllerTests` 验证双重鉴权；设置 `MEMORY_INTEGRATION_TESTS=true` 运行 `ConversationPersistenceTests`，验证真实 MySQL 的归属、过期、切换理由、取消、重复确认、刷新重试与提交时状态重查。`OrderRefundPersistenceTests` 验证聊天申请进入现有后台待审核查询，审核前支付/库存/销量保持不变，审核后才退款；使用模拟支付和独立随机数据，事务回滚。

前端测试覆盖本人订单选择、必选理由、确认前不提交、重复点击阻止、恢复与重试动作、账号/会话切换隔离和过期卡片。
