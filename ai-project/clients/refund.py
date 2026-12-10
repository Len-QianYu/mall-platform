"""模型只准备申请；确认由用户动作与 Java 保存的操作共同决定。"""

from typing import Literal
from uuid import UUID
from pydantic import AwareDatetime, BaseModel, ConfigDict, Field, ValidationError

RefundReason = Literal["NO_LONGER_NEEDED", "ORDERED_BY_MISTAKE", "FOUND_BETTER_PRICE", "SHIPPING_TOO_SLOW", "OTHER"]


class RefundAction(BaseModel):
    model_config = ConfigDict(extra="forbid")
    confirmation_id: UUID
    decision: Literal["confirm", "cancel"]


class RefundConfirmation(BaseModel):
    model_config = ConfigDict(extra="forbid")
    confirmation_id: UUID
    conversation_id: UUID
    order_id: int = Field(gt=0)
    order_no: str = Field(min_length=1, max_length=64)
    total_amount: float = Field(ge=0, allow_inf_nan=False)
    product_summary: str = Field(max_length=1000)
    reason: RefundReason
    expires_at: AwareDatetime
    status: Literal["PENDING", "SUBMITTED", "CANCELLED", "EXPIRED"]


def decision_for(message: str):
    text = message.strip().lower().rstrip("。！!．.")
    if text in {"确认", "确认退款", "确认退款申请", "确定退款", "confirm", "confirm refund", "confirm refund request"}:
        return "confirm"
    if text in {"取消", "取消退款", "取消退款申请", "不退了", "cancel", "cancel refund", "cancel refund confirmation"}:
        return "cancel"
    return None


async def emit_confirmation(memory, value):
    from clients.memory import MemoryError
    try:
        confirmation = RefundConfirmation.model_validate(value) if value else None
        if confirmation and confirmation.conversation_id != memory.started.conversationId:
            raise ValueError()
    except (ValidationError, ValueError):
        raise MemoryError(503, "退款确认数据无效，请重新查询订单。") from None
    memory.context.confirmation = confirmation
    await memory.context.emit("confirmation", {"confirmation": confirmation.model_dump(mode="json") if confirmation else None})
    return confirmation


async def prepare_refund(memory, order_id, reason):
    payload = await memory.api.post(memory.path + "refund/prepare", memory.context.authorization,
        {"leaseToken": str(memory.started.leaseToken), "orderId": order_id, "reason": reason})
    confirmation = await emit_confirmation(memory, payload.get("confirmation"))
    if confirmation is None:
        from clients.memory import MemoryError
        raise MemoryError(503, "退款确认数据无效，请重新查询订单。")
    # 确认标识不交给模型，模型不能调用提交接口。
    return {"ok": True, "order_id": confirmation.order_id, "order_no": confirmation.order_no,
        "reason": confirmation.reason, "message": "已准备退款确认卡片，尚未提交申请。请用户核对并点击确认；提交后等待管理员审核。"}


async def respond_refund(memory, action):
    from clients.memory import MemoryError
    from tools.mall_tools import MallApiError, order_view
    control = memory.context.tool_control
    if action.decision == "confirm" and control is not None and not control.allowed("prepare_refund_request"):
        return "聊天内退款申请已停用，请前往商城订单页面申请退款。"
    await memory.context.emit("status", {"message": "正在提交退款申请…" if action.decision == "confirm" else "正在取消退款确认…"})
    try:
        payload = await memory.api.post(memory.path + "refund/respond", memory.context.authorization,
            {"leaseToken": str(memory.started.leaseToken), "confirmationId": str(action.confirmation_id), "decision": action.decision})
    except MemoryError as error:
        if error.status in (400, 409):
            return str(error)
        if error.status != 503:
            raise
        # 响应丢失时先读实际结果，不自动重放写请求。
        payload = None
        try:
            detail = await memory.context.api.get(f"ai/conversations/{memory.started.conversationId}", authorization=memory.context.authorization)
            confirmation = await emit_confirmation(memory, detail.get("confirmation"))
            if confirmation and confirmation.confirmation_id == action.confirmation_id:
                if confirmation.status == "SUBMITTED" and action.decision == "confirm":
                    order = await memory.context.api.get(f"order/{confirmation.order_id}", authorization=memory.context.authorization)
                    payload = {"confirmation": confirmation.model_dump(mode="json"), "order": order.get("order"),
                        "reply": "此订单已完成退款，请查看订单详情。" if order.get("order", {}).get("status") == "REFUNDED" else "退款申请已提交，请等待管理员审核。"}
                elif confirmation.status == "CANCELLED" and action.decision == "cancel":
                    return "已取消本次退款确认，未提交退款申请。"
        except (MallApiError, MemoryError):
            pass
        if payload is None:
            raise MemoryError(503, "提交结果暂时无法确认，请查看订单详情后重试。") from None
    await emit_confirmation(memory, payload.get("confirmation"))
    if payload.get("order"):
        order = order_view(payload["order"])
        safe_order = {key: order[key] for key in ("id", "orderNo", "totalAmount", "status", "refundRequestedAt") if key in order}
        await memory.context.emit("sources", {"kind": "order", "orders": [safe_order]})
    return payload.get("reply", "请查看订单详情确认退款申请状态。")
