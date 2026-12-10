import json

import pytest
from fastapi.testclient import TestClient

from api import main
from clients.order_tracking import tracking_view
from test_main import upstream, catalog, completion, tool_call, tool_result, sse_events


def tracking(status="IN_TRANSIT"):
    return {
        "orderId": 20, "orderNo": "ORDER-20", "orderStatus": "SHIPPED", "simulated": True,
        "notice": "物流轨迹为模拟数据，仅用于功能演示，不代表真实快递位置或送达承诺",
        "status": status, "statusLabel": "运输中", "summary": "包裹正在模拟运输途中",
        "currentLocation": "运输途中", "carrier": "模拟配送", "trackingNo": "DEMO-20",
        "estimatedDeliveryAt": "2026-12-08T09:00:00", "nextUpdateAt": "2026-12-07T09:00:00",
        "queriedAt": "2026-12-06T16:00:00",
        "events": [{"status": "IN_TRANSIT", "statusLabel": "运输中", "description": "模拟运输",
            "location": "运输途中", "occurredAt": "2026-12-06T15:00:00", "simulated": True}],
    }


def prepare(upstream):
    catalog(upstream)
    payload = upstream["java_payloads"]["order/20"]
    payload["order"]["status"] = "SHIPPED"
    payload["tracking"] = tracking()
    payload["tracking"]["receiverPhone"] = "private-tracking-phone"
    payload["tracking"]["receiverAddress"] = "private-tracking-address"
    payload["tracking"]["events"][0]["receiverName"] = "private-tracking-name"
    return payload


def call(upstream):
    upstream["completions"] = [
        completion("", tool_calls=[tool_call("get_my_order_detail", {"order_id": 20})]),
        completion("模拟物流：包裹正在运输中。查看[订单详情](/orders/20)。"),
    ]


def test_order_tracking_is_fetched_fresh_and_private_fields_do_not_enter_the_model(upstream):
    payload = prepare(upstream)
    headers = {"Authorization": "Bearer test-user-token"}
    with TestClient(main.app) as client:
        call(upstream)
        response = client.post("/chat", headers=headers, json={"message": "订单20到哪了"})
        assert response.status_code == 200
        assert tool_result(upstream)["orders"][0]["tracking"]["status"] == "IN_TRANSIT"
        payload["tracking"].update(status="OUT_FOR_DELIVERY", statusLabel="派送中")
        call(upstream)
        client.post("/chat", headers=headers, json={"message": "这笔订单现在到哪了", "history": [
            {"role": "user", "content": "查订单20"}, {"role": "assistant", "content": "订单20模拟运输中"}]})
        assert tool_result(upstream)["orders"][0]["tracking"]["status"] == "OUT_FOR_DELIVERY"
    requests = [r for r in upstream["java_requests"] if r.url.path == "/order/20"]
    assert len(requests) == 2
    assert all(r.headers["authorization"] == headers["Authorization"] for r in requests)
    prompts = "\n".join(r.content.decode() for r in upstream["requests"])
    for secret in ("private-tracking-phone", "private-tracking-address", "private-tracking-name", "test-user-token"):
        assert secret not in prompts
    assert tool_result(upstream)["orders"][0]["tracking"]["simulated"] is True


def test_stream_sources_include_simulation_notice_and_order_link(upstream):
    prepare(upstream)
    upstream["stream_plans"] = [
        {"chunks": [{"tool_calls": [{"index": 0, **tool_call("get_my_order_detail", {"order_id": 20})}]}],
            "finish_reason": "tool_calls"},
        {"chunks": [{"content": "模拟物流正在运输中"}]},
    ]
    with TestClient(main.app) as client:
        response = client.post("/chat/stream", headers={"Authorization": "Bearer user-token"},
            json={"message": "订单20到哪了"})
    assert response.status_code == 200
    source = next(data for event, data in sse_events(response) if event == "sources")
    assert source["orders"][0]["tracking"]["simulated"] is True
    assert "模拟数据" in source["orders"][0]["tracking"]["notice"]
    assert source["orders"][0]["url"] == "/orders/20"
    assert "private-tracking" not in response.text


@pytest.mark.parametrize("field,value", [("simulated", False), ("status", "TELEPORTED"),
    ("events", {}), ("trackingNo", "REAL-20"), ("queriedAt", "invalid-date")])
def test_invalid_tracking_is_a_query_failure_without_raw_response_leaks(upstream, field, value):
    payload = prepare(upstream)
    payload["tracking"][field] = value
    call(upstream)
    with TestClient(main.app) as client:
        response = client.post("/chat", headers={"Authorization": "Bearer user-token"},
            json={"message": "订单20到哪了"})
    assert response.status_code == 200
    assert tool_result(upstream)["ok"] is False
    assert tool_result(upstream)["code"] == "INVALID_RESPONSE"
    assert "private-tracking" not in json.dumps(tool_result(upstream))


def test_guest_cannot_query_order_tracking(upstream):
    call(upstream)
    with TestClient(main.app) as client:
        client.post("/chat", json={"message": "订单20到哪了"})
    assert tool_result(upstream)["code"] == "AUTH_REQUIRED"
    assert upstream["java_requests"] == []


def test_tracking_view_drops_unknown_nested_fields():
    value = tracking()
    value["receiverAddress"] = "private"
    value["events"][0]["authorization"] = "Bearer private"
    assert "private" not in json.dumps(tracking_view(value))
