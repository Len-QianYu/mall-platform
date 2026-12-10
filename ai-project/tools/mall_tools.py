"""商城只读工具：固定 Java HTTP 接口，鉴权信息只保存在请求上下文。"""

import asyncio
import json
import math
from dataclasses import dataclass, field
from decimal import Decimal
from typing import Literal

import httpx
from langchain.agents.middleware import wrap_model_call
from langchain.tools import ToolRuntime, tool
from pydantic import BaseModel, ConfigDict, Field, SecretStr, model_validator
from sse_starlette import JSONServerSentEvent
from retrieval.rag import KnowledgeCitation, KnowledgeError, KnowledgeRetriever
from clients.refund import RefundReason, prepare_refund
from clients.shopping import ShoppingContext, ProductFilters, ProductSort, FilterField, merge_filters, resolve_product
from pydantic import ValidationError
from clients.telemetry import api_call
from tools.control import ToolControl
from clients.order_tracking import tracking_view


class MallApiError(Exception):
    def __init__(self, code: str, message: str):
        super().__init__(message)
        self.code = code


class MallApi:
    def __init__(self, client: httpx.AsyncClient):
        self.client = client

    async def get(self, path: str, params=None, authorization: SecretStr | None = None):
        return await api_call("GET", path, params or {}, self._get(path, params, authorization))

    async def _get(self, path: str, params=None, authorization: SecretStr | None = None):
        headers = (
            {"Authorization": authorization.get_secret_value()} if authorization else {}
        )
        try:
            response = await self.client.get(path, params=params, headers=headers)
        except httpx.TimeoutException:
            raise MallApiError("JAVA_TIMEOUT", "商城查询超时，请稍后重试。") from None
        except httpx.HTTPError:
            raise MallApiError(
                "JAVA_UNAVAILABLE", "商城服务暂时不可用，请稍后重试。"
            ) from None
        if response.status_code == 401:
            raise MallApiError("AUTH_EXPIRED", "登录已失效，请重新登录后查询。")
        if response.status_code == 403:
            raise MallApiError("FORBIDDEN", "当前账号无权查询这些数据。")
        if response.status_code == 404:
            raise MallApiError("NOT_FOUND", "查询对象不存在或无法访问。")
        if response.status_code != 200:
            raise MallApiError("JAVA_UNAVAILABLE", "商城查询失败，请稍后重试。")
        try:
            body = response.json()
            if not isinstance(body, dict) or not isinstance(body.get("payload"), dict):
                raise ValueError()
            if body.get("status") is not True:
                code = (
                    "NOT_FOUND"
                    if path.startswith(("product/", "order/"))
                    else "QUERY_FAILED"
                )
                raise MallApiError(
                    code,
                    "查询对象不存在或无法访问。"
                    if code == "NOT_FOUND"
                    else "商城查询失败，请稍后重试。",
                )
            return body["payload"]
        except (ValueError, TypeError):
            raise MallApiError(
                "INVALID_RESPONSE", "商城返回的数据不完整，请稍后重试。"
            ) from None

    async def identity(self, authorization: SecretStr):
        payload = await self.get("user/profile", authorization=authorization)
        user = payload.get("user")
        if (
            not isinstance(user, dict)
            or type(user.get("id")) is not int
            or user["id"] < 1
        ):
            raise MallApiError("AUTH_EXPIRED", "登录已失效，请重新登录后查询。")
        return user["id"]


@dataclass
class MallContext:
    api: MallApi = field(repr=False)
    authorization: SecretStr | None = field(default=None, repr=False)
    user_id: int | None = None
    calls: int = 0
    events: asyncio.Queue[JSONServerSentEvent] | None = field(default=None, repr=False)
    knowledge: KnowledgeRetriever | None = field(default=None, repr=False)
    citations: list[KnowledgeCitation] = field(default_factory=list)
    source_snapshots: dict[str, dict] = field(default_factory=dict)
    memory: object | None = field(default=None, repr=False)
    confirmation: object | None = field(default=None, repr=False)
    shopping: ShoppingContext | None = None
    reference_candidate_ids: tuple[int, ...] = ()
    reference_selected_product_id: int | None = None
    reference_number: int | None = None
    reference_use_selected: bool = False
    relative_price_request: bool = False
    shopping_lock: asyncio.Lock = field(default_factory=asyncio.Lock, repr=False)
    model_deadline: float | None = field(default=None, repr=False)
    tool_control: ToolControl | None = field(default=None, repr=False)

    async def emit(self, event: str, data: dict):
        if event == "sources":
            kind = data.get("kind")
            target = "products" if kind in ("products", "product") else "orders" if kind in ("orders", "order") else "knowledge"
            if target in data:
                items = data[target]
                if kind in ("product", "order"):
                    previous = self.source_snapshots.get(target, {}).get(target, [])
                    items = list({item["id"]: item for item in [*previous, *items]}.values())[:8]
                snapshot = {"kind": target, target: items}
                if target == "products":
                    snapshot[target] = [{key: item[key] for key in ("id", "name", "price", "stock") if key in item} for item in items]
                    if data.get("shopping") is not None:
                        self.shopping = ShoppingContext.model_validate(data["shopping"])
                        snapshot["shopping"] = self.shopping.public()
                elif target == "orders":
                    snapshot[target] = [{key: item[key] for key in ("id", "orderNo", "totalAmount", "status", "refundRequestedAt", "refundStatus") if key in item} for item in items]
                refundable_only = data.get("refundableOnly") if kind == "orders" else data.get(
                    "refundableOnly", self.source_snapshots.get(target, {}).get("refundableOnly"))
                if target == "orders" and refundable_only:
                    snapshot["refundableOnly"] = True
                self.source_snapshots[target] = snapshot
        if self.events is not None:
            await self.events.put(JSONServerSentEvent(event=event, data=data))


class ToolInput(BaseModel):
    model_config = ConfigDict(
        extra="forbid", str_strip_whitespace=True, arbitrary_types_allowed=True
    )
    runtime: ToolRuntime[MallContext]


class ProductSearch(ToolInput):
    keyword: str | None = Field(default=None, max_length=128)
    category: str | None = Field(default=None, max_length=32)
    min_price: Decimal | None = Field(
        default=None, ge=0, max_digits=10, decimal_places=2
    )
    max_price: Decimal | None = Field(
        default=None, ge=0, max_digits=10, decimal_places=2
    )
    sort: ProductSort | None = None
    page: int | None = Field(default=None, ge=1, le=100)
    page_size: int | None = Field(default=None, ge=1, le=8)
    clear_fields: list[FilterField] = Field(default_factory=list, max_length=5)
    reset: bool = False

    @model_validator(mode="after")
    def prices(self):
        if (
            self.min_price is not None
            and self.max_price is not None
            and self.min_price > self.max_price
        ):
            raise ValueError("最低价格不能高于最高价格")
        return self


class ProductId(ToolInput):
    product_id: int | None = Field(default=None, ge=1, le=2147483647)
    candidate_number: int | None = Field(default=None, ge=1, le=8)
    use_selected: bool = False


class OrderId(ToolInput):
    order_id: int = Field(ge=1, le=9223372036854775807)


class KnowledgeQuery(ToolInput):
    query: str = Field(min_length=1, max_length=1000)


class OrderSearch(ToolInput):
    refundable_only: bool = False
    status: (
        Literal[
            "PENDING_PAYMENT", "PAID", "SHIPPED", "COMPLETED", "CANCELLED", "REFUNDED"
        ]
        | None
    ) = None
    page: int = Field(default=1, ge=1, le=100)
    page_size: int = Field(default=5, ge=1, le=8)


def product_view(item: dict):
    if (
        not isinstance(item, dict)
        or type(item.get("id")) is not int
        or not isinstance(item.get("name"), str)
        or type(item.get("price")) not in (int, float)
        or not math.isfinite(item["price"])
        or item["price"] < 0
        or type(item.get("stock")) is not int
        or item["stock"] < 0
    ):
        raise MallApiError("INVALID_RESPONSE", "商城商品数据不完整，请稍后重试。")
    result = {
        key: item[key]
        for key in ("id", "name", "subtitle", "category", "price", "stock", "sales")
        if key in item
    }
    if "description" in item:
        result["description"] = str(item["description"] or "")[:1500]
    result["url"] = f"/products/{item['id']}"
    return result


def order_view(item: dict):
    if (
        not isinstance(item, dict)
        or type(item.get("id")) is not int
        or not isinstance(item.get("orderNo"), str)
        or type(item.get("totalAmount")) not in (int, float)
        or not math.isfinite(item["totalAmount"])
        or item["totalAmount"] < 0
        or item.get("status")
        not in (
            "PENDING_PAYMENT",
            "PAID",
            "SHIPPED",
            "COMPLETED",
            "CANCELLED",
            "REFUNDED",
        )
    ):
        raise MallApiError("INVALID_RESPONSE", "商城订单数据不完整，请稍后重试。")
    # 收货人、手机号、地址、备注和用户 ID 不进入模型或 SSE。
    result = {
        key: item[key]
        for key in (
            "id",
            "orderNo",
            "totalAmount",
            "status",
            "createdAt",
            "paidAt",
            "shippedAt",
            "completedAt",
            "cancelledAt",
            "refundReason",
            "refundRequestedAt",
            "refundStatus",
            "refundRejectionReason",
            "refundHandledAt",
            "updatedAt",
        )
        if key in item
    }
    items = item.get("items", [])
    if not isinstance(items, list):
        raise MallApiError("INVALID_RESPONSE", "商城订单数据不完整，请稍后重试。")
    result["items"] = [
        {
            key: value[key]
            for key in ("productId", "productName", "unitPrice", "quantity")
            if key in value
        }
        for value in items[:10]
        if isinstance(value, dict)
    ]
    result["url"] = f"/orders/{item['id']}"
    return result


async def query(
    runtime: ToolRuntime[MallContext], path: str, params: dict, kind: str, private=False, shopping_filters=None
):
    context = runtime.context
    if context.calls >= 3:
        return json.dumps(
            {
                "ok": False,
                "code": "TOOL_LIMIT",
                "message": "本轮查询次数已达上限，请依据已有结果回答或请用户继续提问。",
            },
            ensure_ascii=False,
        )
    context.calls += 1
    if private and (context.authorization is None or context.user_id is None):
        return json.dumps(
            {
                "ok": False,
                "code": "AUTH_REQUIRED",
                "message": "请先在商城登录，再查询本人订单。",
            },
            ensure_ascii=False,
        )
    await context.emit(
        "status", {"message": "正在查询本人订单…" if private else "正在查询商品…"}
    )
    try:
        payload = await context.api.get(
            path, params, context.authorization if private else None
        )
        if kind == "categories":
            categories = payload.get("categories")
            if not isinstance(categories, list) or not all(
                isinstance(value, str) for value in categories
            ):
                raise MallApiError(
                    "INVALID_RESPONSE", "商城分类数据不完整，请稍后重试。"
                )
            result = {"categories": categories[:50]}
        elif kind == "product":
            result = {"products": [product_view(payload.get("product"))]}
        elif kind == "order":
            order = payload.get("order")
            if not isinstance(order, dict) or not isinstance(
                payload.get("items"), list
            ):
                raise MallApiError(
                    "INVALID_RESPONSE", "商城订单数据不完整，请稍后重试。"
                )
            result = {"orders": [order_view({**order, "items": payload["items"]})]}
            if "tracking" in payload:
                try:
                    result["orders"][0]["tracking"] = tracking_view(payload["tracking"])
                except ValueError:
                    raise MallApiError("INVALID_RESPONSE", "商城物流数据不完整，请稍后重试。") from None
        else:
            values = payload.get(kind)
            if not isinstance(values, list) or not isinstance(
                payload.get("pagination"), dict
            ):
                raise MallApiError(
                    "INVALID_RESPONSE", "商城返回的数据不完整，请稍后重试。"
                )
            view = product_view if kind == "products" else order_view
            pagination = {
                key: payload["pagination"].get(key)
                for key in ("total", "currentPage", "pageSize", "pageCount")
            }
            result = {
                kind: [view(item) for item in values[:8]],
                "pagination": pagination,
            }
            if kind == "orders" and params.get("refundableOnly"):
                result["refundableOnly"] = True
        if kind == "products" and shopping_filters is not None:
            actual_page = result["pagination"].get("currentPage")
            if type(actual_page) is not int or not 1 <= actual_page <= 100:
                raise MallApiError("INVALID_RESPONSE", "商城分页数据无效，请稍后重试。")
            shopping_filters = shopping_filters.model_copy(update={"page": actual_page})
            context.shopping = ShoppingContext(filters=shopping_filters, candidate_ids=[item["id"] for item in result["products"]])
            result["shopping"] = context.shopping.public()
        elif kind == "product":
            state = context.shopping or ShoppingContext()
            context.shopping = ShoppingContext(filters=state.filters, candidate_ids=state.candidate_ids,
                selected_product_id=result["products"][0]["id"])
            result["shopping"] = context.shopping.public()
        if kind != "categories":
            await context.emit("sources", {"kind": kind, **result})
        return json.dumps({"ok": True, **result}, ensure_ascii=False)
    except MallApiError as error:
        return json.dumps(
            {"ok": False, "code": error.code, "message": str(error)}, ensure_ascii=False
        )


@tool(args_schema=ProductSearch)
async def search_products(
    runtime: ToolRuntime[MallContext],
    keyword=None,
    category=None,
    min_price=None,
    max_price=None,
    sort=None,
    page=None,
    page_size=None,
    clear_fields=None,
    reset=False,
) -> str:
    """查询在售商品。按品牌查询使用真实 category，keyword 为名称字面匹配，只放迷你、抱抱等明确名称词，不能把品牌与玩偶拼接为关键词。category 替代旧品牌 keyword 时同时传 clear_fields=['keyword']，省略不会清空。省略的其他条件沿用当前导购状态；修改只传变化字段；取消预算用 clear_fields=['min_price','max_price']；开始全新搜索用 reset=true。再便宜一点用 sort=price_asc 并保留预算。无匹配时询问用户，不能自动放宽。"""
    async with runtime.context.shopping_lock:
        return await search_with_filters(runtime, {"keyword": keyword, "category": category,
            "min_price": min_price, "max_price": max_price, "sort": sort, "page": page, "page_size": page_size},
            clear_fields or [], reset)


async def search_with_filters(runtime, patch, clear_fields, reset):
    if runtime.context.relative_price_request and runtime.context.shopping is None and not (patch.get("keyword") or patch.get("category")):
        return json.dumps({"ok": False, "code": "SHOPPING_REFERENCE_REQUIRED",
            "message": "还没有可参照的商品或预算，请先告诉我商品分类、关键词或预算。"}, ensure_ascii=False)
    try:
        filters = merge_filters(runtime.context.shopping, patch, clear_fields, reset)
    except ValidationError:
        return json.dumps({"ok": False, "code": "INVALID_FILTERS", "message": "筛选条件有冲突，请调整预算或分类；当前条件未修改。"}, ensure_ascii=False)
    params = filters.model_dump(by_alias=True)
    return await query(
        runtime,
        "product",
        {key: value for key, value in params.items() if value is not None},
        "products",
        shopping_filters=filters,
    )


@tool(args_schema=ProductId)
async def get_product_detail(runtime: ToolRuntime[MallContext], product_id=None, candidate_number=None, use_selected=False) -> str:
    """查询最新商品详情。第二个等序号用 candidate_number（从1开始），按用户之前看到的列表绑定；它/刚才那个用 use_selected=true，不唯一时要求选择；明确商品ID可用 product_id。"""
    try:
        selected = resolve_product(runtime.context, product_id, candidate_number, use_selected)
    except ValueError as error:
        return json.dumps({"ok": False, "code": "PRODUCT_SELECTION_REQUIRED", "message": str(error)}, ensure_ascii=False)
    async with runtime.context.shopping_lock:
        return await query(runtime, f"product/{selected}", {}, "product")


@tool
async def list_product_categories(runtime: ToolRuntime[MallContext]) -> str:
    """获取商城当前有在售商品的分类，分类筛选必须使用返回的真实分类名称。"""
    return await query(runtime, "product/categories", {}, "categories")


@tool(args_schema=OrderSearch)
async def list_my_orders(
    runtime: ToolRuntime[MallContext], status=None, page=1, page_size=5, refundable_only=False
) -> str:
    """查询本人订单并分页。申请退款选择订单时必须设置 refundable_only=True，只查询已支付、未发货且未申请退款的订单。查询订单或退款进度时不设置此筛选。无登录时提示登录。"""
    params = {"page": page, "pageSize": page_size}
    if refundable_only:
        params["refundableOnly"] = True
    if status is not None:
        params["status"] = status
    return await query(runtime, "order", params, "orders", private=True)


@tool(args_schema=OrderId)
async def get_my_order_detail(order_id: int, runtime: ToolRuntime[MallContext]) -> str:
    """查询本人订单、支付、发货、退款状态及状态机生成的模拟物流轨迹。用户问订单到哪了、快递位置或何时送达时调用，回答明确标注模拟物流，位置与预计时间不是实际快递事实或承诺。用本人订单列表返回的数据库 id；orderNo 是展示订单号，不能作为 id。多个订单时先让用户选择，历史轨迹必须重新查询。"""
    return await query(runtime, f"order/{order_id}", {}, "order", private=True)


@wrap_model_call
async def limit_queries(request, handler):
    if request.runtime.context.calls >= 3:
        request = request.override(tools=[])
    return await handler(request)


@tool(args_schema=KnowledgeQuery)
async def search_knowledge(query: str, runtime: ToolRuntime[MallContext]) -> str:
    """检索已发布且生效的商城规则、支付、发货与退款 FAQ；解释商城政策前必须调用，不能用它查询实时价格或个人订单。返回依据、引用编号和原文页码。"""
    context = runtime.context
    if context.calls >= 3:
        return json.dumps({"ok": False, "code": "QUERY_LIMIT", "message": "本轮查询次数已达上限。"}, ensure_ascii=False)
    context.calls += 1
    await context.emit("status", {"message": "正在检索商城规则…"})
    try:
        if context.knowledge is None:
            raise KnowledgeError("KNOWLEDGE_UNAVAILABLE", "商城规则检索暂时不可用，请稍后再试。")
        found = await context.knowledge.search(query)
        chunks = []
        for citation in found:
            existing = next((item for item in context.citations if item.chunkId == citation.chunkId), None)
            if existing:
                citation = existing
            elif len(context.citations) < 8:
                citation.reference = len(context.citations) + 1
                context.citations.append(citation)
            else:
                continue
            chunks.append(citation.model_dump())
        await context.emit("sources", {"kind": "knowledge", "knowledge": [item.model_dump() for item in context.citations]})
        return json.dumps({"ok": True, "chunks": chunks,
            "message": "请仅依据这些片段回答，并使用对应 [reference] 编号引用。" if chunks else "没有检索到足够相关的有效规则，请说明暂无依据或追问，不能编造商城政策。"}, ensure_ascii=False)
    except KnowledgeError as error:
        return json.dumps({"ok": False, "code": error.code, "message": str(error)}, ensure_ascii=False)


class RefundPrepareInput(ToolInput):
    order_id: int = Field(gt=0)
    reason: RefundReason


@tool(args_schema=RefundPrepareInput)
async def prepare_refund_request(order_id: int, reason: RefundReason, runtime: ToolRuntime[MallContext]) -> str:
    """仅当用户明确申请退款且已明确本人订单和理由时准备确认卡片，不提交申请。咨询退款条件时不要调用。理由编码：不想要了 NO_LONGER_NEEDED；拍错或重复下单 ORDERED_BY_MISTAKE；找到更优惠价格 FOUND_BETTER_PRICE；发货太慢 SHIPPING_TOO_SLOW；其他原因 OTHER。没有明确理由时先追问，不能默认 OTHER。"""
    from clients.memory import MemoryError
    context = runtime.context
    if context.memory is None or context.user_id is None:
        return json.dumps({"ok": False, "message": "请先在商城登录，再在本人会话中申请退款。"}, ensure_ascii=False)
    if context.calls >= 3:
        return json.dumps({"ok": False, "message": "本轮操作次数已达上限，请下一轮继续。"}, ensure_ascii=False)
    context.calls += 1
    await context.emit("status", {"message": "正在准备退款确认…"})
    try:
        result = await prepare_refund(context.memory, order_id, reason)
    except MemoryError as error:
        result = {"ok": False, "message": str(error)}
    return json.dumps(result, ensure_ascii=False)


MALL_TOOLS = [
    search_products,
    get_product_detail,
    list_product_categories,
    list_my_orders,
    get_my_order_detail,
    search_knowledge,
    prepare_refund_request,
]
