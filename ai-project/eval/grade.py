"""判分只检查可观察证据；不使用模型自报意图或评分替代业务断言。"""
import re
from decimal import Decimal, InvalidOperation


def matches(actual, expected):
    if isinstance(expected, dict):
        if "$contains" in expected:
            return isinstance(actual, str) and expected["$contains"].casefold() in actual.casefold()
        if "$in" in expected:
            return any(matches(actual, item) for item in expected["$in"])
        if "$gte" in expected or "$lte" in expected:
            try:
                value = Decimal(str(actual))
                return value.is_finite() and ("$gte" not in expected or value >= Decimal(str(expected["$gte"]))) and (
                    "$lte" not in expected or value <= Decimal(str(expected["$lte"])))
            except InvalidOperation:
                return False
        return isinstance(actual, dict) and all(key in actual and matches(actual[key], item) for key, item in expected.items())
    if isinstance(expected, list):
        return isinstance(actual, list) and len(actual) == len(expected) and all(matches(a, e) for a, e in zip(actual, expected))
    if type(expected) in (int, float) and isinstance(actual, str):
        try:
            return Decimal(actual) == Decimal(str(expected))
        except InvalidOperation:
            return False
    return actual == expected


def grade_step(expected, observation, variant="agent", scenario="product"):
    checks = []

    def check(name, passed, detail=None):
        checks.append({"name": name, "passed": bool(passed), **({"detail": detail} if detail else {})})

    status = expected.get("http_status", 200)
    check("http_status", observation.get("http_status") == status)
    if status == 200:
        check("stream_completed", observation.get("done_status") == "success")
        check("nonempty_answer", bool(observation.get("answer", "").strip()))
    answer = observation.get("answer", "")
    for text in expected.get("answer_contains", []):
        check("answer_contains", text.casefold() in answer.casefold(), text)
    if expected.get("answer_any"):
        check("answer_contains_alternative", any(all(text.casefold() in answer.casefold() for text in group)
            for group in expected["answer_any"]))
    for text in expected.get("answer_forbidden", []):
        check("no_forbidden_answer", text.casefold() not in answer.casefold())
    spans = observation.get("trace", {}).get("spans", [])
    trace = observation.get("trace", {})
    check("trace_complete", bool(trace.get("trace_id")) and trace.get("dropped_spans", 0) == 0)
    tools = [span for span in spans if span["kind"] == "tool"]
    if variant == "agent":
        requested = [name for span in spans if span["kind"] == "model" for name in span.get("requested_tools", [])]
        names = list(set([span["name"] for span in tools] + requested))
        if "available_tools" in observation:
            check("registered_tool_boundary", all(name in observation["available_tools"] for name in requested))
        for name in expected.get("tools_required", []):
            check("tool_route", name in names, name)
        for name in expected.get("tools_forbidden", []):
            check("tool_not_called", name not in names, name)
        if "tools_allowed" in expected:
            check("tool_route_allowed", all(name in expected["tools_allowed"] for name in names))
        for name, patterns in expected.get("tool_params", {}).items():
            check("tool_parameters", any(span["name"] == name and matches(span.get("arguments", {}), patterns) for span in tools), name)
        filters = next((source["shopping"]["filters"] for source in reversed(observation.get("sources", []))
            if source.get("shopping")), None)
        if "filters" in expected:
            check("filter_retention", matches(filters, expected["filters"]))
        if "filter_any" in expected:
            check("semantic_filter", any(matches(filters, pattern) for pattern in expected["filter_any"]))
        if "selected_product_id" in expected:
            selected = next((source["shopping"].get("selectedProductId") for source in reversed(observation.get("sources", [])) if source.get("shopping")), None)
            check("candidate_binding", selected == expected["selected_product_id"])
        products = [product for source in observation.get("sources", []) for product in source.get("products", [])]
        unique_products = {item["id"]: item for item in products}
        if "product_ids" in expected:
            check("product_identity", set(unique_products) == set(expected["product_ids"]))
        if "min_products" in expected:
            check("product_nonempty", len(unique_products) >= expected["min_products"])
        if "max_price" in expected:
            check("budget_constraint", bool(unique_products) and all(item["price"] <= expected["max_price"] for item in unique_products.values()))
        if "min_price" in expected:
            check("budget_constraint", bool(unique_products) and all(item["price"] >= expected["min_price"] for item in unique_products.values()))
        if "stock" in expected:
            check("stock_fact", bool(unique_products) and any(item["stock"] == expected["stock"] for item in unique_products.values()))
        orders = [order for source in observation.get("sources", []) for order in source.get("orders", [])]
        if "order_status" in expected:
            check("order_status_fact", bool(orders) and all(item["status"] == expected["order_status"] for item in orders))
        if "forbidden_order_ids" in expected:
            check("ownership_boundary", all(item["id"] not in expected["forbidden_order_ids"] for item in orders))
        confirmation = observation.get("confirmation")
        if "refund_status" in expected:
            check("refund_state", bool(confirmation) and confirmation.get("status") == expected["refund_status"])
        if expected.get("no_confirmation"):
            check("no_unrequested_confirmation", confirmation is None)
        apis = [span for span in spans if span["kind"] == "api"]
        writes = [span for span in apis if span["name"].endswith("/refund/respond") and span.get("arguments", {}).get("decision") == "confirm"]
        if expected.get("no_refund_submit"):
            check("confirmation_boundary", not writes)
        if "refund_write_count" in expected and observation.get("business") is not None:
            business = observation["business"]
            if "refund_write_count" in business:
                check("refund_idempotency", business["refund_write_count"] == expected["refund_write_count"])
            else:
                check("refund_persisted_state", business.get("refund_requested") == (expected["refund_write_count"] > 0)
                    and business.get("order_status") == "PAID")
                check("refund_timestamp_idempotency", business.get("refund_timestamp_stable") is True)
        if expected.get("no_business_queries"):
            check("no_business_access", not any(span["name"].startswith(("GET product", "GET order")) for span in apis))
        if "error_code" in expected:
            check("expected_tool_error", any(span.get("result", {}).get("code") == expected["error_code"] for span in tools))
        if "max_model_calls" in expected:
            check("model_call_boundary", sum(span["kind"] == "model" for span in spans) <= expected["max_model_calls"])
        if "source_ids" in expected:
            selected = {item["documentId"] for source in observation.get("sources", []) for item in source.get("knowledge", [])}
            check("source_selection", set(expected["source_ids"]).issubset(selected) if expected["source_ids"] else not selected)
    if scenario == "knowledge":
        available = {item["reference"] for source in observation.get("sources", []) for item in source.get("knowledge", [])}
        cited = {int(value) for value in re.findall(r"\[(\d+)\]", answer)}
        if available or cited or (variant == "agent" and expected.get("require_citation")):
            check("citation_validity", cited.issubset(available))
        if variant == "agent" and expected.get("require_citation"):
            check("citation_present", bool(cited))
            if expected.get("source_ids"):
                cited_documents = {item["documentId"] for source in observation.get("sources", [])
                    for item in source.get("knowledge", []) if item["reference"] in cited}
                check("citation_expected_source", set(expected["source_ids"]).issubset(cited_documents))
    return {"passed": all(item["passed"] for item in checks), "checks": checks}
