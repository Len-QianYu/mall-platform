import json

import pytest
from fastapi.testclient import TestClient
from pydantic import ValidationError

from api import main
from clients.shopping import ShoppingContext, merge_filters
from test_main import upstream, catalog, completion, tool_call, tool_result, sse_events
from test_memory import memory, CONVERSATION, REQUEST, HEADERS


def state(category="DeepSeek", budget=200, candidates=(7, 8), selected=None, **filters):
    return ShoppingContext.model_validate({"filters": {"category": category, "maxPrice": budget, **filters},
        "candidateIds": list(candidates), "selectedProductId": selected}).public()


def product(product_id, category="GPT", stock=5):
    return {"id": product_id, "name": f"{category} 玩偶 {product_id}", "category": category,
            "price": 129.0, "stock": stock, "description": "商品资料"}


def products(*values):
    return {"products": list(values), "pagination": {"total": len(values), "currentPage": 1,
            "pageSize": 5, "pageCount": 1}}


def call(upstream, name, arguments, reply="查询完成"):
    upstream["completions"] = [completion("", tool_calls=[tool_call(name, arguments)]), completion(reply)]


def test_guest_multiturn_guide_preserves_filters_and_binds_old_candidate_before_requery(upstream):
    catalog(upstream)
    with TestClient(main.app) as client:
        upstream["java_payloads"]["product"] = products(product(7, "DeepSeek"), product(8, "DeepSeek"))
        call(upstream, "search_products", {"category": "DeepSeek", "max_price": 200})
        first = client.post("/chat", json={"message": "找200元以内的DeepSeek玩偶"})
        shopping = first.json()["shopping_context"]
        assert shopping["filters"]["maxPrice"] == 200
        call(upstream, "search_products", {"sort": "price_asc"})
        cheaper = client.post("/chat", json={"message": "再便宜一点", "shopping_context": shopping})
        params = upstream["java_requests"][-1].url.params
        assert params["category"] == "DeepSeek" and params["maxPrice"] == "200.0" and params["sort"] == "price_asc"
        upstream["java_payloads"]["product"] = products(product(21), product(22))
        call(upstream, "search_products", {"category": "GPT"})
        changed = client.post("/chat", json={"message": "换成GPT", "shopping_context": cheaper.json()["shopping_context"]})
        shopping = changed.json()["shopping_context"]
        assert shopping["filters"]["category"] == "GPT" and shopping["filters"]["maxPrice"] == 200
        assert shopping["filters"]["sort"] == "price_asc" and shopping["candidateIds"] == [21, 22]
        upstream["java_payloads"]["product"] = products(product(100), product(101))
        upstream["java_payloads"]["product/22"] = {"product": product(22, stock=0)}
        upstream["completions"] = [completion("", tool_calls=[tool_call("search_products", {})]),
            completion("", tool_calls=[tool_call("get_product_detail", {"product_id": 21})]), completion("第二款暂时没有库存。")]
        detail = client.post("/chat", json={"message": "第二个还有货吗", "shopping_context": shopping})
        assert upstream["java_requests"][-1].url.path == "/product/22"
        assert detail.json()["shopping_context"]["selectedProductId"] == 22
        assert tool_result(upstream)["products"][0]["stock"] == 0
        call(upstream, "get_product_detail", {"use_selected": True})
        client.post("/chat", json={"message": "它现在多少钱", "shopping_context": detail.json()["shopping_context"]})
        assert upstream["java_requests"][-1].url.path == "/product/22"


def test_clear_budget_and_reset_are_explicit_and_conflicting_changes_leave_state_unchanged(upstream):
    catalog(upstream)
    original = state(minPrice=100, sort="sales", page=3)
    with TestClient(main.app) as client:
        call(upstream, "search_products", {"max_price": 80})
        conflict = client.post("/chat", json={"message": "预算改成80元", "shopping_context": original})
        assert tool_result(upstream)["code"] == "INVALID_FILTERS"
        assert upstream["java_requests"] == []
        assert conflict.json()["shopping_context"] == original
        call(upstream, "search_products", {"clear_fields": ["min_price", "max_price"]})
        cleared = client.post("/chat", json={"message": "取消预算限制", "shopping_context": original})
        filters = cleared.json()["shopping_context"]["filters"]
        assert filters["minPrice"] is None and filters["maxPrice"] is None
        assert filters["category"] == "DeepSeek" and filters["sort"] == "sales" and filters["page"] == 1
        call(upstream, "search_products", {"reset": True, "keyword": "抱抱"})
        reset = client.post("/chat", json={"message": "重新搜索抱抱玩偶", "shopping_context": original})
        filters = reset.json()["shopping_context"]["filters"]
        assert filters["category"] is None and filters["maxPrice"] is None and filters["keyword"] == "抱抱"
        assert filters["sort"] == "default"


@pytest.mark.parametrize("message,candidates", [("它还有货吗", (7, 8)), ("第九个多少钱", (7, 8)), ("第二个多少钱", ())])
def test_ambiguous_or_missing_reference_cannot_be_replaced_by_a_model_guessed_id(upstream, message, candidates):
    call(upstream, "get_product_detail", {"product_id": 999})
    with TestClient(main.app) as client:
        response = client.post("/chat", json={"message": message, "shopping_context": state(candidates=candidates)})
    assert response.status_code == 200
    assert tool_result(upstream)["code"] == "PRODUCT_SELECTION_REQUIRED"
    assert upstream["java_requests"] == []


def test_empty_search_keeps_constraints_and_sends_structured_sse_state(upstream):
    upstream["java_payloads"]["product"] = products()
    query = tool_call("search_products", {"sort": "price_asc"})
    upstream["stream_plans"] = [
        {"chunks": [{"tool_calls": [{"index": 0, **query}]}], "finish_reason": "tool_calls"},
        {"chunks": [{"content": "当前没有匹配商品，是否调整预算？"}]},
    ]
    with TestClient(main.app) as client:
        response = client.post("/chat/stream", json={"message": "再便宜一点", "shopping_context": state(budget=50)})
    source = next(data for event, data in sse_events(response) if event == "sources")
    assert source["products"] == []
    assert source["shopping"]["filters"]["maxPrice"] == 50
    assert source["shopping"]["candidateIds"] == []
    assert len(upstream["java_requests"]) == 1


def test_failed_product_query_does_not_overwrite_shopping_state(upstream):
    upstream["java_status"]["product"] = 503
    call(upstream, "search_products", {"max_price": 80})
    previous = state()
    with TestClient(main.app) as client:
        response = client.post("/chat", json={"message": "预算改成80元", "shopping_context": previous})
    assert tool_result(upstream)["ok"] is False
    assert response.json()["shopping_context"] == previous


def test_persisted_shopping_is_loaded_from_java_and_only_safe_fields_are_saved(upstream, memory):
    catalog(upstream)
    begin = upstream["memory_payloads"]["/internal/ai/conversations/start"]
    upstream["memory_payloads"]["/internal/ai/conversations/start"] = lambda request: {**begin(request), "shoppingContext": state()}
    call(upstream, "search_products", {"sort": "price_asc"})
    with TestClient(main.app) as client:
        response = client.post("/chat", headers=HEADERS,
            json={"message": "再便宜一点", "conversation_id": CONVERSATION, "request_id": REQUEST})
    assert response.status_code == 200
    assert upstream["java_requests"][-1].url.params["maxPrice"] == "200.0"
    saved = json.loads(upstream["memory_requests"][-1].content)["sources"][0]
    assert saved["shopping"]["filters"]["category"] == "DeepSeek"
    assert set(saved["products"][0]) == {"id", "name", "price", "stock"}
    prompts = upstream["requests"][0].content.decode()
    assert "test-memory-key" not in prompts and "user-token" not in prompts


def test_client_cannot_override_logged_shopping_state(upstream, memory):
    with TestClient(main.app) as client:
        response = client.post("/chat", headers=HEADERS, json={"message": "查询商品", "conversation_id": CONVERSATION,
            "request_id": REQUEST, "shopping_context": state()})
    assert response.status_code == 422 and upstream["memory_requests"] == []


def test_category_changes_remove_conflicting_keyword_and_preserve_unmodified_filters():
    previous = ShoppingContext.model_validate(state(keyword="DeepSeek 玩偶", minPrice=100, sort="sales", page=4))
    changed = merge_filters(previous, {"category": "GPT"})
    assert changed.keyword == "玩偶" and changed.category == "GPT"
    assert changed.min_price == 100 and changed.max_price == 200 and changed.sort == "sales" and changed.page == 1
    assert previous.filters.category == "DeepSeek" and previous.filters.page == 4
    assert merge_filters(previous, {"page": 5}).page == 5
    keyword_only = ShoppingContext.model_validate(state(category=None, keyword="DeepSeek 玩偶"))
    assert merge_filters(keyword_only, {"category": "GPT"}).keyword == "玩偶"
    keyword_change = merge_filters(previous, {"keyword": "GPT 玩偶"})
    assert keyword_change.category is None and keyword_change.keyword == "GPT 玩偶" and keyword_change.max_price == 200


def test_parallel_filter_changes_do_not_lose_unmodified_constraints(upstream):
    catalog(upstream)
    upstream["completions"] = [completion("", tool_calls=[
        tool_call("search_products", {"max_price": 150}, "budget"),
        tool_call("search_products", {"sort": "price_asc"}, "sort"),
    ]), completion("按新预算与价格排序查询完成。")]
    with TestClient(main.app) as client:
        response = client.post("/chat", json={"message": "预算改成150元并从便宜到贵排序", "shopping_context": state()})
    filters = response.json()["shopping_context"]["filters"]
    assert filters["maxPrice"] == 150 and filters["sort"] == "price_asc" and filters["category"] == "DeepSeek"


def test_relative_price_without_reference_requests_parameters_instead_of_searching_everything(upstream):
    call(upstream, "search_products", {"sort": "price_asc"})
    with TestClient(main.app) as client:
        response = client.post("/chat", json={"message": "再便宜一点"})
    assert response.status_code == 200
    assert tool_result(upstream)["code"] == "SHOPPING_REFERENCE_REQUIRED"
    assert upstream["java_requests"] == []


def test_actual_java_page_is_used_for_the_next_shopping_turn(upstream):
    catalog(upstream)
    call(upstream, "search_products", {"page": 100})
    with TestClient(main.app) as client:
        response = client.post("/chat", json={"message": "翻到第100页", "shopping_context": state()})
    assert upstream["java_requests"][-1].url.params["page"] == "100"
    assert response.json()["shopping_context"]["filters"]["page"] == 1


def test_shopping_state_is_included_within_the_total_context_budget(upstream):
    upstream["body"] = completion("请继续选择商品。")
    history = [{"role": role, "content": "x" * 4000} for role in ("user", "assistant", "user", "assistant")]
    history[-1]["content"] = "x" * 3998
    with TestClient(main.app) as client:
        response = client.post("/chat", json={"message": "继续", "history": history, "shopping_context": state()})
    assert response.status_code == 200
    messages = json.loads(upstream["requests"][0].content)["messages"][1:]
    assert sum(len(item["content"]) for item in messages) <= 16000
    assert len(messages) % 2 == 1
    assert '"candidateIds": [7, 8]' in messages[-1]["content"]


@pytest.mark.parametrize("invalid", [{"candidateIds": [7, 7]}, {"candidateIds": [-1]},
    {"candidateIds": list(range(1, 10))}, {"filters": {"minPrice": 200, "maxPrice": 100}},
    {"filters": {"maxPrice": "nan"}}, {"authorization": "Bearer secret"}])
def test_invalid_shopping_context_is_rejected(invalid):
    with pytest.raises(ValidationError):
        ShoppingContext.model_validate({**state(), **invalid})
