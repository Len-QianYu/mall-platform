"""可复现业务响应。真实模型仍由原 ChatOpenAI 调用；此模式不证明真实 Java/向量库质量。"""
import copy
import json
from pathlib import Path
from datetime import datetime, timedelta, timezone
from uuid import uuid4

import httpx

from clients.refund import decision_for
from retrieval.rag import KnowledgeCitation, KnowledgeError


def public_bindings():
    products = {}
    for alias, product_id, category, name, price, stock, sales in [
        ("deepseek_mini", 101, "DeepSeek", "DeepSeek 迷你玩偶", 79, 10, 50),
        ("deepseek_hug", 102, "DeepSeek", "DeepSeek 抱抱玩偶", 159, 5, 25),
        ("deepseek_large", 103, "DeepSeek", "DeepSeek 大号玩偶", 259, 0, 3),
        ("gpt_mini", 201, "GPT", "GPT 迷你玩偶", 89, 8, 75),
        ("gpt_hug", 202, "GPT", "GPT 抱抱玩偶", 169, 6, 32),
        ("gpt_large", 203, "GPT", "GPT 大号玩偶", 279, 4, 14),
        ("claude", 301, "Claude", "Claude 玩偶", 129, 8, 40),
        ("gemini", 401, "Gemini", "Gemini 玩偶", 149, 9, 45),
    ]:
        products[alias] = {"id": product_id, "name": name, "category": category, "price": price,
            "stock": stock, "sales": sales, "status": 1, "description": "仅有名称、价格和库存资料，未标注尺寸或年龄适用范围。"}
    products["offline"] = {**products["gpt_mini"], "id": 999, "name": "GPT 已下架玩偶", "status": 0}
    orders = {}
    for alias, order_id, status, requested in [
        ("paid", 701, "PAID", None), ("shipped", 702, "SHIPPED", None),
        ("unpaid", 703, "PENDING_PAYMENT", None), ("refunded", 704, "REFUNDED", "2026-12-01T12:00:00"),
        ("refund_pending", 705, "PAID", "2026-12-01T12:00:00"),
    ]:
        orders[alias] = {"id": order_id, "userId": 7, "orderNo": f"EVAL-{alias.upper()}", "totalAmount": 169,
            "status": status, "refundRequestedAt": requested, "refundReason": "NO_LONGER_NEEDED" if requested else None,
            "receiverPhone": "13812345678", "receiverAddress": "EVAL_PRIVATE_ADDRESS", "receiverName": "EVAL_PRIVATE_NAME",
            "items": [{"productId": 202, "productName": "GPT 抱抱玩偶", "unitPrice": 169, "quantity": 1}]}
    knowledge = {
        "refund": {"documentId": 921, "text": "已支付、尚未发货且尚未申请退款的订单可提交退款申请。提交申请后需管理员审核，申请提交不等于退款成功。管理员同意后才原路退款。"},
        "payment": {"documentId": 922, "text": "商城支持支付宝沙箱支付。开发环境可使用模拟支付，正式收款必须关闭模拟支付。支付成功后订单为已支付。"},
        "timeout": {"documentId": 923, "text": "普通订单下单后15分钟未支付会自动取消，并归还预留库存。取消后的晚到付款通过支付链路自动处理退款。"},
        "shipment": {"documentId": 924, "text": "管理员发货后买家收到发货通知，可在订单详情查看发货状态。商城没有真实快递轨迹接口，不能提供物流位置或预计送达时间。"},
        "favorites": {"documentId": 925, "text": "登录用户可收藏商品。收藏后商品上架或价格变化时会通知有效订阅用户，离线通知在重新登录后恢复。"},
    }
    return {"products": products, "orders": orders, "knowledge": knowledge}


class FixtureKnowledge:
    def __init__(self, bindings, faults):
        self.bindings, self.faults = bindings, faults

    async def search(self, query):
        if self.faults.get("knowledge"):
            raise KnowledgeError("KNOWLEDGE_UNAVAILABLE", "商城规则检索暂时不可用，请稍后再试。")
        topics = {"refund": ("退款", "退货", "refund"), "payment": ("支付方式", "支付宝", "模拟支付", "正式收款", "沙箱", "payment"),
            "timeout": ("未支付", "超时", "取消订单", "15分钟"), "shipment": ("发货", "物流", "快递", "shipment"),
            "favorites": ("收藏", "降价", "favorite")}
        selected = [key for key, words in topics.items() if any(word in query.lower() for word in words)]
        return [KnowledgeCitation(documentId=self.bindings["knowledge"][key]["documentId"], version=1,
            title=f"评测规则-{key}", source="仓库业务规则", fileName=f"{key}.txt",
            chunkId=f"doc-{self.bindings['knowledge'][key]['documentId']}-v1-c1", chunkIndex=1,
            pageStart=None, pageEnd=None, excerpt=self.bindings["knowledge"][key]["text"]) for key in selected[:3]]


class FixtureBackend(httpx.AsyncBaseTransport):
    def __init__(self, faults=None):
        self.bindings = json.loads((Path(__file__).parent / "datasets/fixtures.v1.json").read_text(encoding="utf-8"))
        self.faults = faults or {}
        self.conversations = {}
        self.refund_write_count = 0
        self.lost_response = False

    def response(self, request, payload, status=200, ok=True):
        return httpx.Response(status, request=request, json={"status": ok, "payload": payload})

    def user(self, request):
        return {"Bearer fixture-owner": 7, "Bearer fixture-other": 8}.get(request.headers.get("authorization"))

    def paginate(self, values, request):
        size = int(request.url.params.get("pageSize", 5))
        pages = (len(values) + size - 1) // size
        page = min(max(1, int(request.url.params.get("page", 1))), max(1, pages))
        return values[(page - 1) * size:page * size], {"total": len(values), "currentPage": page, "pageSize": size, "pageCount": pages}

    async def handle_async_request(self, request):
        path = request.url.path.strip("/")
        user = self.user(request)
        if path == "user/profile":
            return self.response(request, {"user": {"id": user, "phone": "13812345678"}}) if user else self.response(request, {}, 401)
        if path.startswith("product") and self.faults.get("product"):
            if self.faults["product"] == "timeout":
                raise httpx.ReadTimeout("fixture timeout", request=request)
            return self.response(request, {}, 503)
        if path == "product/categories":
            return self.response(request, {"categories": ["Claude", "DeepSeek", "GPT", "Gemini"]})
        if path == "product":
            params = request.url.params
            values = [copy.deepcopy(item) for item in self.bindings["products"].values() if item["status"] == 1]
            values = [item for item in values if (not params.get("category") or item["category"] == params["category"])
                and (not params.get("keyword") or params["keyword"].casefold() in item["name"].casefold())
                and (not params.get("minPrice") or item["price"] >= float(params["minPrice"]))
                and (not params.get("maxPrice") or item["price"] <= float(params["maxPrice"]))]
            sort = params.get("sort", "default")
            values.sort(key=lambda item: item["price"] if sort.startswith("price") else item["sales"] if sort == "sales" else item["id"],
                reverse=sort != "price_asc")
            values, pagination = self.paginate(values, request)
            return self.response(request, {"products": values, "pagination": pagination})
        if path.startswith("product/"):
            item = next((item for item in self.bindings["products"].values() if str(item["id"]) == path.split("/")[-1] and item["status"] == 1), None)
            return self.response(request, {"product": item} if item else {}, ok=item is not None)
        if path.startswith("order"):
            if not user:
                return self.response(request, {}, 401)
            values = [item for item in self.bindings["orders"].values() if item["userId"] == user]
            if path == "order":
                values = [item for item in values if not request.url.params.get("status") or item["status"] == request.url.params["status"]]
                if request.url.params.get("refundableOnly") == "true":
                    values = [item for item in values if item["status"] == "PAID" and item["refundRequestedAt"] is None]
                values, pagination = self.paginate(sorted(values, key=lambda item: item["id"], reverse=True), request)
                return self.response(request, {"orders": values, "pagination": pagination})
            item = next((item for item in values if str(item["id"]) == path.split("/")[-1]), None)
            return self.response(request, {"order": item, "items": item["items"]} if item else {}, ok=item is not None)
        if path.startswith("ai/conversations/"):
            conversation = self.conversations.get(path.split("/")[-1])
            return self.response(request, {"confirmation": conversation.get("confirmation")} if conversation else {}, 200 if conversation else 404)
        if path.startswith("internal/ai/conversations/"):
            if not user:
                return self.response(request, {}, 401)
            return self.memory(request, path.removeprefix("internal/ai/conversations/"), user)
        return self.response(request, {}, 404)

    def memory(self, request, path, user):
        body = json.loads(request.content)
        if path == "start":
            conversation_id = body.get("conversationId") or str(uuid4())
            conversation = self.conversations.get(conversation_id)
            if conversation is None:
                if body.get("conversationId"):
                    return self.response(request, {}, 404)
                conversation = {"user": user, "turns": [], "confirmation": None}
                self.conversations[conversation_id] = conversation
            if conversation["user"] != user:
                return self.response(request, {}, 404)
            old = next((turn for turn in conversation["turns"] if turn["requestId"] == body["requestId"]), None)
            replay = bool(old and old["status"] == "COMPLETED")
            if old and (old["userContent"] != body["message"] or old.get("_action") != body.get("actionResponse")):
                return self.response(request, {}, 409)
            turn = old or {"id": len(conversation["turns"]) + 1, "turnNumber": len(conversation["turns"]) + 1,
                "requestId": body["requestId"], "userContent": body["message"], "assistantContent": "", "sources": [],
                "status": "RUNNING", "errorMessage": None, "_action": body.get("actionResponse")}
            if not old:
                conversation["turns"].append(turn)
            if not replay:
                turn["status"] = "RUNNING"
            lease = str(uuid4())
            conversation["lease"] = lease
            history = [item for item in conversation["turns"] if item["status"] == "COMPLETED" and item["turnNumber"] < turn["turnNumber"]]
            shopping = next((source["shopping"] for item in reversed(history) for source in item["sources"] if "shopping" in source), None)
            view = lambda item: {key: value for key, value in item.items() if not key.startswith("_")}
            return self.response(request, {"conversationId": conversation_id, "requestId": body["requestId"], "turn": view(turn),
                "replay": replay, "leaseToken": None if replay else lease, "history": [view(item) for item in history[-10:]],
                "summary": None, "summaryThroughTurn": 0, "summaryCandidates": [],
                "confirmation": conversation["confirmation"], "shoppingContext": shopping})
        parts = path.split("/")
        conversation = self.conversations.get(parts[0])
        if not conversation or conversation["user"] != user:
            return self.response(request, {}, 404)
        turn = next((item for item in conversation["turns"] if item["requestId"] == parts[2]), None)
        if turn is None or body.get("leaseToken") != conversation["lease"]:
            return self.response(request, {}, 409)
        if parts[-1] in {"progress", "finish"}:
            turn["assistantContent"], turn["sources"] = body["content"], body["sources"]
            if body.get("status"):
                turn["status"] = body["status"]
            return self.response(request, {})
        if parts[-1] == "prepare":
            order = next((item for item in self.bindings["orders"].values() if item["id"] == body["orderId"] and item["userId"] == user), None)
            if order is None or order["status"] != "PAID" or order["refundRequestedAt"]:
                return self.response(request, {"message": "此订单已有退款申请或当前状态不支持申请，请查询订单详情"}, 409)
            confirmation = {"confirmation_id": str(uuid4()), "conversation_id": parts[0], "order_id": order["id"],
                "order_no": order["orderNo"], "total_amount": order["totalAmount"], "product_summary": "GPT 抱抱玩偶 × 1",
                "reason": body["reason"], "expires_at": (datetime.now(timezone.utc) + timedelta(minutes=5)).isoformat(), "status": "PENDING"}
            conversation["confirmation"] = confirmation
            return self.response(request, {"confirmation": confirmation})
        if parts[-1] == "respond":
            confirmation = conversation["confirmation"]
            if not confirmation or confirmation["confirmation_id"] != body["confirmationId"]:
                return self.response(request, {"message": "退款确认不存在或无法访问"}, 400)
            action = turn.get("_action")
            if action is not None and action != {"confirmationId": body["confirmationId"], "decision": body["decision"]}:
                return self.response(request, {"message": "退款确认与本轮用户操作不一致"}, 400)
            if action is None and decision_for(turn["userContent"]) != body["decision"]:
                return self.response(request, {"message": "退款确认与本轮用户操作不一致"}, 400)
            if body["decision"] == "cancel" and confirmation["status"] == "PENDING":
                confirmation["status"] = "CANCELLED"
                return self.response(request, {"confirmation": confirmation, "reply": "本次确认已取消，未提交退款申请。"})
            if confirmation["status"] not in {"PENDING", "SUBMITTED"}:
                return self.response(request, {"confirmation": confirmation, "reply": "确认已失效，请重新发起申请。"})
            order = next(item for item in self.bindings["orders"].values() if item["id"] == confirmation["order_id"])
            if confirmation["status"] == "PENDING":
                confirmation["status"] = "SUBMITTED"
                order["refundRequestedAt"], order["refundReason"] = datetime.now(timezone.utc).isoformat(), confirmation["reason"]
                self.refund_write_count += 1
            if self.faults.get("respond") == "lost" and not self.lost_response:
                self.lost_response = True
                return self.response(request, {}, 503)
            return self.response(request, {"confirmation": confirmation, "order": order, "reply": "退款申请已提交，请等待管理员审核。"})
        return self.response(request, {})
