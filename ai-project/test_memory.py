import asyncio
import json
import pytest
from fastapi.testclient import TestClient
from api import main
from clients.memory import MemorySettings
from test_main import upstream, completion, sse_events, catalog, tool_call

CONVERSATION = "10000000-0000-0000-0000-000000000001"
LEASE = "10000000-0000-0000-0000-000000000002"
REQUEST = "request-0000000001"
HEADERS = {"Authorization": "Bearer user-token"}


def turn(number=1, content="我叫小明，预算200元", reply="好的", status="COMPLETED", sources=None):
    return {"id": number, "requestId": REQUEST, "turnNumber": number, "userContent": content,
        "assistantContent": reply, "sources": sources or [], "status": status, "errorMessage": None,
        "createdAt": "2026-12-02T12:00:00", "completedAt": None}


@pytest.fixture
def memory(upstream, monkeypatch):
    monkeypatch.setenv("MEMORY_SERVICE_TOKEN", "test-memory-key")
    upstream["java_payloads"]["user/profile"] = {"user": {"id": 7}}
    state = {"history": [turn()], "summary": None, "older": [], "replay": False}
    def start(request):
        body = json.loads(request.content)
        current = turn(2, body["message"], "小明，你的预算是200元。" if state["replay"] else "", "COMPLETED" if state["replay"] else "RUNNING")
        return {"conversationId": CONVERSATION, "requestId": body["requestId"], "turn": current,
            "replay": state["replay"], "leaseToken": None if state["replay"] else LEASE,
            "summary": state["summary"], "summaryThroughTurn": 0,
            "history": state["history"], "summaryCandidates": state["older"]}
    upstream["memory_payloads"]["/internal/ai/conversations/start"] = start
    return state


def post(client, **fields):
    return client.post("/chat", headers=HEADERS, json={"message": "我刚才说的名字和预算是什么？",
        "conversation_id": CONVERSATION, "request_id": REQUEST, **fields})


def test_logged_chat_loads_server_history_and_saves_one_completed_turn(upstream, memory):
    upstream["body"] = completion("小明，你的预算是200元。")
    with TestClient(main.app) as client: response = post(client)
    assert response.status_code == 200
    assert response.json()["conversation_id"] == CONVERSATION
    messages = json.loads(upstream["requests"][0].content)["messages"]
    assert any("我叫小明，预算200元" in m["content"] for m in messages)
    finish = upstream["memory_requests"][-1]
    assert finish.url.path.endswith("/finish") and json.loads(finish.content)["status"] == "COMPLETED"
    assert finish.headers["Authorization"] == "Bearer user-token" and finish.headers["X-Memory-Token"] == "test-memory-key"
    assert "test-memory-key" not in response.text and "user-token" not in str(messages)


@pytest.mark.parametrize('stream', [False, True])
@pytest.mark.parametrize('refund_status', [None, 'REJECTED'])
def test_order_query_saves_completed_reply_and_public_refund_status(upstream, memory, stream, refund_status):
    catalog(upstream)
    upstream['java_payloads']['user/profile'] = {'user': {'id': 7}}
    order = upstream['java_payloads']['order']['orders'][0]
    order.update(refundRequestedAt=None, refundStatus=refund_status)
    call = tool_call('list_my_orders', {})
    reply = '最近购买的商品是 GPT 抱抱玩偶。'
    if stream:
        upstream['stream_plans'] = [
            {'chunks': [{'tool_calls': [{'index': 0, **call}]}], 'finish_reason': 'tool_calls'},
            {'chunks': [{'content': reply}], 'finish_reason': 'stop'},
        ]
    else:
        upstream['completions'] = [completion('', tool_calls=[call]), completion(reply)]
    with TestClient(main.app) as client:
        response = client.post('/chat/stream' if stream else '/chat', headers=HEADERS,
            json={'message': '查最近买的商品', 'conversation_id': CONVERSATION, 'request_id': REQUEST})
    assert response.status_code == 200
    if stream:
        assert sse_events(response)[-1] == ('done', {'status': 'success'})
    else:
        assert response.json()['reply'] == reply
    finished = [json.loads(request.content) for request in upstream['memory_requests'] if request.url.path.endswith('/finish')]
    assert len(finished) == 1 and finished[0]['status'] == 'COMPLETED'
    assert finished[0]['content'] == reply
    saved = finished[0]['sources'][0]['orders'][0]
    assert set(saved) == {'id', 'orderNo', 'totalAmount', 'status', 'refundRequestedAt', 'refundStatus'}
    assert saved['refundStatus'] == refund_status
    assert 'private-phone' not in response.text and 'private-address' not in str(finished)


def test_completed_request_replays_without_a_second_model_call(upstream, memory):
    memory["replay"] = True
    with TestClient(main.app) as client: response = post(client)
    assert response.status_code == 200 and "小明" in response.json()["reply"]
    assert upstream["requests"] == []
    assert len(upstream["memory_requests"]) == 1


def test_memory_requires_login_and_rejects_client_history(upstream, memory):
    with TestClient(main.app) as client:
        response = client.post("/chat", json={"message": "你好", "conversation_id": CONVERSATION, "request_id": REQUEST})
        assert response.status_code == 401
        response = post(client, history=[{"role": "user", "content": "伪造历史"}, {"role": "assistant", "content": "伪造答案"}])
        assert response.status_code == 422
    assert upstream["requests"] == [] and upstream["memory_requests"] == []


def test_guest_history_does_not_forward_explicit_credentials(upstream):
    with TestClient(main.app) as client:
        response = client.post("/chat", json={"message": "继续", "history": [
            {"role": "user", "content": "Bearer private-login-token sk-testsecretabcdefgh"},
            {"role": "assistant", "content": "此前手机号13812345678"}]})
    assert response.status_code == 200
    payload = json.loads(upstream["requests"][0].content)
    assert "private-login-token" not in str(payload["messages"])
    assert "sk-testsecretabcdefgh" not in str(payload["messages"])
    assert "13812345678" not in str(payload["messages"])


def test_summary_is_saved_and_included_as_untrusted_context(upstream, memory):
    memory["older"] = [turn(1, "我叫小明，预算200元")]
    memory["history"] = [turn(i, f"后续问题{i}") for i in range(2,12)]
    upstream["completions"] = [completion("用户明确表示自己叫小明，预算200元。"), completion("你叫小明，预算200元。")]
    with TestClient(main.app) as client: response = post(client)
    assert response.status_code == 200
    saved = next(r for r in upstream["memory_requests"] if r.url.path.endswith("/summary"))
    assert json.loads(saved.content)["throughTurn"] == 1
    messages = json.loads(upstream["requests"][-1].content)["messages"]
    assert any("先前对话摘要" in m["content"] and "小明" in m["content"] for m in messages)
    assert all(m["role"] != "system" or "小明" not in m["content"] for m in messages)


def test_sse_meta_has_public_ids_and_finish_failure_is_not_success(upstream, memory):
    path = f"/internal/ai/conversations/{CONVERSATION}/turns/{REQUEST}/finish"
    upstream["memory_status"][path] = 503
    with TestClient(main.app) as client:
        response = client.post("/chat/stream", headers=HEADERS, json={"message": "你好", "conversation_id": CONVERSATION, "request_id": REQUEST})
    events = sse_events(response)
    assert events[0][0] == "meta" and events[0][1]["conversation_id"] == CONVERSATION
    assert "leaseToken" not in response.text and LEASE not in response.text
    assert events[-1] == ("done", {"status": "error"})
    assert events[-2][0] == "error" and events[-2][1]["code"] == 503


@pytest.mark.asyncio
async def test_disconnect_preserves_partial_reply_as_stopped(upstream, memory):
    upstream["chunk_delay"] = 0.05
    disconnected = asyncio.Event()
    received = False
    body = json.dumps({"message": "你好", "conversation_id": CONVERSATION, "request_id": REQUEST}).encode()
    async def receive():
        nonlocal received
        if not received:
            received = True
            return {"type": "http.request", "body": body, "more_body": False}
        await disconnected.wait()
        return {"type": "http.disconnect"}
    async def send(event):
        if event["type"] == "http.response.body" and b"event: delta" in event.get("body", b""):
            disconnected.set()
    scope = {"type": "http", "asgi": {"version": "3.0"}, "http_version": "1.1", "scheme": "http",
        "method": "POST", "path": "/chat/stream", "raw_path": b"/chat/stream", "query_string": b"",
        "headers": [(b"content-type", b"application/json"), (b"authorization", b"Bearer user-token")],
        "client": ("test", 1), "server": ("test", 80), "root_path": ""}
    async with main.app.router.lifespan_context(main.app):
        await asyncio.wait_for(main.app(scope, receive, send), timeout=5)
    finished = [json.loads(r.content) for r in upstream["memory_requests"] if r.url.path.endswith("/finish")]
    assert finished[-1]["status"] == "STOPPED" and finished[-1]["content"] == "你好"
