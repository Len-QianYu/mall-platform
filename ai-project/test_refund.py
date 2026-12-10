import json
import pytest
from fastapi.testclient import TestClient
from api import main
from test_main import upstream, completion, sse_events, catalog, tool_call, tool_result
from test_memory import memory, CONVERSATION, LEASE, REQUEST, HEADERS

CONFIRMATION = "20000000-0000-0000-0000-000000000001"
BASE = f"/internal/ai/conversations/{CONVERSATION}/turns/{REQUEST}/refund/"


def card(status="PENDING"):
    return {"confirmation_id": CONFIRMATION, "conversation_id": CONVERSATION,
        "order_id": 20, "order_no": "ORDER-20", "total_amount": 129.0,
        "product_summary": "GPT 玩偶 × 1", "reason": "NO_LONGER_NEEDED",
        "expires_at": "2099-01-01T12:00:00+08:00", "status": status}


@pytest.fixture
def refund(upstream, memory):
    start = upstream["memory_payloads"]["/internal/ai/conversations/start"]
    state = {"confirmation": None}
    def begin(request):
        return {**start(request), "confirmation": state["confirmation"]}
    upstream["memory_payloads"]["/internal/ai/conversations/start"] = begin
    upstream["memory_payloads"][BASE + "prepare"] = {"confirmation": card()}
    upstream["memory_payloads"][BASE + "respond"] = {"confirmation": card("SUBMITTED"),
        "reply": "退款申请已提交，请等待管理员审核。",
        "order": {"id": 20, "orderNo": "ORDER-20", "totalAmount": 129.0, "status": "PAID", "refundRequestedAt": "2026-12-02T12:00:00"}}
    return state


def request(client, message="确认退款申请", stream=False, action=True):
    body = {"message": message, "conversation_id": CONVERSATION, "request_id": REQUEST}
    if action:
        body["action_response"] = {"confirmation_id": CONFIRMATION, "decision": "cancel" if message == "取消退款申请" else "confirm"}
    return client.post("/chat/stream" if stream else "/chat", headers=HEADERS, json=body)


@pytest.mark.parametrize("stream", [False, True])
@pytest.mark.parametrize("master", [False, True])
def test_disabled_refunds_block_existing_confirmation_but_allow_cancel(upstream, refund, stream, master):
    from tools.control import ToolConfigUpdate
    refund["confirmation"] = card()
    with TestClient(main.app) as client:
        changes = {"enabled": False} if master else {"tools": {"prepare_refund_request": False}}
        main.app.state.tool_control.update(ToolConfigUpdate(**changes))
        response = request(client, stream=stream)
        assert response.status_code == 200
        assert "退款申请已停用" in response.text
        assert not any(r.url.path.endswith("/refund/respond") for r in upstream["memory_requests"])
        upstream["memory_payloads"][BASE + "respond"] = {"confirmation": card("CANCELLED"), "reply": "已取消退款确认。"}
        response = request(client, message="取消退款申请", stream=stream)
        assert response.status_code == 200
        assert any(r.url.path.endswith("/refund/respond") for r in upstream["memory_requests"])


def test_model_can_prepare_card_but_cannot_submit_refund(upstream, refund):
    upstream["completions"] = [completion(None, tool_calls=[{"id": "prepare-1", "type": "function",
        "function": {"name": "prepare_refund_request", "arguments": json.dumps({"order_id": 20, "reason": "NO_LONGER_NEEDED"})}}]),
        completion("请核对退款确认卡片，申请尚未提交。")]
    with TestClient(main.app) as client:
        response = request(client, "订单20不想要了，帮我申请退款", action=False)
    assert response.status_code == 200
    assert response.json()["confirmation"]["status"] == "PENDING"
    assert any(r.url.path.endswith("/refund/prepare") for r in upstream["memory_requests"])
    assert not any(r.url.path.endswith("/refund/respond") for r in upstream["memory_requests"])
    assert CONFIRMATION not in upstream["requests"][-1].content.decode()


@pytest.mark.parametrize("stream", [False, True])
def test_refund_order_selection_filters_before_paging_and_persists_card_mode(upstream, refund, stream):
    catalog(upstream)
    call = tool_call("list_my_orders", {"refundable_only": True})
    if stream:
        upstream["stream_plans"] = [
            {"chunks": [{"tool_calls": [{"index": 0, **call}]}], "finish_reason": "tool_calls"},
            {"chunks": [{"content": "请选择可申请退款的订单。"}]},
        ]
    else:
        upstream["completions"] = [completion("", tool_calls=[call]), completion("请选择可申请退款的订单。")]
    with TestClient(main.app) as client:
        response = request(client, "我要申请退款", stream=stream, action=False)
    assert response.status_code == 200
    order_request = next(r for r in upstream["java_requests"] if r.url.path == "/order")
    assert order_request.url.params["refundableOnly"] == "true"
    assert tool_result(upstream)["refundableOnly"] is True
    saved = json.loads(upstream["memory_requests"][-1].content)
    assert saved["sources"][0]["refundableOnly"] is True
    if stream:
        sources = next(data for event, data in sse_events(response) if event == "sources")
        assert sources["refundableOnly"] is True


@pytest.mark.parametrize("stream", [False, True])
def test_confirmation_submits_without_model_authorization(upstream, refund, stream):
    refund["confirmation"] = card()
    with TestClient(main.app) as client:
        response = request(client, stream=stream)
    assert response.status_code == 200
    assert upstream["requests"] == []
    respond = next(r for r in upstream["memory_requests"] if r.url.path.endswith("/refund/respond"))
    assert json.loads(respond.content) == {"leaseToken": LEASE, "confirmationId": CONFIRMATION, "decision": "confirm"}
    start = json.loads(upstream["memory_requests"][0].content)
    assert start["actionResponse"] == {"confirmationId": CONFIRMATION, "decision": "confirm"}
    assert "test-memory-key" not in response.text and "user-token" not in response.text
    if stream:
        events = sse_events(response)
        assert any(event == "confirmation" and data["confirmation"]["status"] == "SUBMITTED" for event, data in events)
        assert events[-1] == ("done", {"status": "success"})
    else:
        assert response.json()["confirmation"]["status"] == "SUBMITTED"


def test_cancel_returns_cancelled_card_and_no_model_call(upstream, refund):
    refund["confirmation"] = card()
    upstream["memory_payloads"][BASE + "respond"] = {"confirmation": card("CANCELLED"), "reply": "已取消本次退款确认，未提交退款申请。"}
    with TestClient(main.app) as client:
        response = request(client, "取消退款申请")
    assert response.json()["confirmation"]["status"] == "CANCELLED"
    assert upstream["requests"] == []
    respond = next(r for r in upstream["memory_requests"] if r.url.path.endswith("/refund/respond"))
    assert json.loads(respond.content)["decision"] == "cancel"


def test_natural_confirmation_uses_current_server_card(upstream, refund):
    refund["confirmation"] = card()
    with TestClient(main.app) as client:
        response = request(client, "确认", action=False)
    assert response.status_code == 200
    respond = next(r for r in upstream["memory_requests"] if r.url.path.endswith("/refund/respond"))
    assert json.loads(respond.content)["confirmationId"] == CONFIRMATION


def test_confirmation_without_pending_card_cannot_submit(upstream, refund):
    with TestClient(main.app) as client:
        response = request(client, "确认退款申请", action=False)
    assert "没有有效" in response.json()["reply"]
    assert not any(r.url.path.endswith("/refund/respond") for r in upstream["memory_requests"])


def test_lost_submit_response_queries_state_and_redacts_order(upstream, refund):
    refund["confirmation"] = card()
    upstream["memory_status"][BASE + "respond"] = 503
    upstream["java_payloads"][f"ai/conversations/{CONVERSATION}"] = {"confirmation": card("SUBMITTED")}
    upstream["java_payloads"]["order/20"] = {"order": {"id": 20, "orderNo": "ORDER-20", "totalAmount": 129.0,
        "status": "PAID", "refundRequestedAt": "2026-12-02T12:00:00", "receiverPhone": "13812345678", "receiverAddress": "private address"}}
    with TestClient(main.app) as client:
        response = request(client, stream=True)
    assert "退款申请已提交" in response.text
    assert "13812345678" not in response.text and "private address" not in response.text
    assert len([r for r in upstream["memory_requests"] if r.url.path.endswith("/refund/respond")]) == 1
    saved = json.loads(upstream["memory_requests"][-1].content)
    assert "receiverPhone" not in str(saved["sources"])


def test_consultation_does_not_prepare_application(upstream, refund):
    upstream["body"] = completion("需要先确认本人订单是否已支付且未发货。")
    with TestClient(main.app) as client:
        response = request(client, "这笔订单能退款吗？", action=False)
    assert response.status_code == 200
    assert not any("/refund/" in r.url.path for r in upstream["memory_requests"])


def test_forged_action_payload_is_rejected_before_java_call(upstream, refund):
    with TestClient(main.app) as client:
        response = client.post("/chat", headers=HEADERS, json={"message": "确认", "action_response":
            {"confirmation_id": CONFIRMATION, "decision": "confirm", "order_id": 999, "reason": "OTHER"}})
    assert response.status_code == 422
    assert upstream["memory_requests"] == []


def test_generic_confirmation_without_refund_card_stays_in_normal_chat(upstream, refund):
    upstream["body"] = completion("好的，我会按这个预算查找商品。")
    with TestClient(main.app) as client:
        response = request(client, "确认", action=False)
    assert response.status_code == 200
    assert "预算" in response.json()["reply"]
    assert len(upstream["requests"]) == 1
    assert not any("/refund/" in r.url.path for r in upstream["memory_requests"])


@pytest.mark.parametrize("stream", [False, True])
def test_uncertain_submission_remains_retryable_and_is_never_automatically_repeated(upstream, refund, stream):
    refund["confirmation"] = card()
    upstream["memory_status"][BASE + "respond"] = 503
    upstream["java_payloads"][f"ai/conversations/{CONVERSATION}"] = {"confirmation": card()}
    with TestClient(main.app) as client:
        response = request(client, stream=stream)
    assert "提交结果暂时无法确认" in response.text
    assert len([r for r in upstream["memory_requests"] if r.url.path.endswith("/refund/respond")]) == 1
    saved = json.loads(upstream["memory_requests"][-1].content)
    assert saved["status"] == "FAILED"
    if stream:
        assert sse_events(response)[-1] == ("done", {"status": "error"})
    else:
        assert response.status_code == 503


@pytest.mark.parametrize("stream", [False, True])
def test_completed_confirmation_replays_without_writing_again(upstream, refund, memory, stream):
    refund["confirmation"] = card("SUBMITTED")
    memory["replay"] = True
    with TestClient(main.app) as client:
        response = request(client, stream=stream)
    assert response.status_code == 200
    assert len(upstream["memory_requests"]) == 1
    assert upstream["requests"] == []
    if not stream:
        assert response.json()["confirmation"]["status"] == "SUBMITTED"


@pytest.mark.parametrize("invalid", [
    {"conversation_id": "10000000-0000-0000-0000-000000000002"},
    {"expires_at": "invalid-date"},
    {"expires_at": "2099-01-01T12:00:00"},
])
def test_invalid_server_confirmation_cannot_reach_submission(upstream, refund, invalid):
    refund["confirmation"] = {**card(), **invalid}
    with TestClient(main.app) as client:
        response = request(client)
    assert response.status_code == 503
    assert not any(r.url.path.endswith("/refund/respond") for r in upstream["memory_requests"])
