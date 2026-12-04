"""Provider-failure regression tests. Simulated responses do not claim real-model effectiveness."""
import asyncio
import json
import time

import httpx
import pytest
from fastapi.testclient import TestClient
from langchain_core.messages import AIMessage

from api import main
from eval.fixtures import FixtureBackend
from test_main import upstream, completion, ProviderStream


class BrokenStream(httpx.AsyncByteStream):
    def __init__(self):
        self.closed = False

    async def __aiter__(self):
        chunk = {"id": "primary", "object": "chat.completion.chunk", "created": 1, "model": "deepseek-chat",
            "choices": [{"index": 0, "delta": {"content": "首选模型未完成的文本"}, "finish_reason": None}]}
        yield f"data: {json.dumps(chunk, ensure_ascii=False)}\n\n".encode()
        raise httpx.ReadError("private upstream error")

    async def aclose(self):
        self.closed = True


@pytest.fixture
def providers(upstream, monkeypatch):
    monkeypatch.setenv("DEEPSEEK_ENABLED", "true")
    monkeypatch.setenv("DEEPSEEK_API_KEY", "test-deepseek-key")
    monkeypatch.setenv("DEEPSEEK_BASE_URL", "https://api.deepseek.com")
    monkeypatch.setenv("MODEL_STATUS_SERVICE_TOKEN", "test-model-status-token")
    original = httpx.AsyncClient.send
    primary = {"requests": [], "status": 402, "stream": None, "body": completion("DeepSeek 已恢复")}

    async def send(client, request, **kwargs):
        if request.url.host == "api.deepseek.com":
            primary["requests"].append(request)
            if primary.get("malformed"):
                return httpx.Response(200, request=request, headers={"content-type": "application/json"}, content=b'{invalid')
            if primary["stream"] is not None:
                stream = primary["stream"](request) if callable(primary["stream"]) else primary["stream"]
                return httpx.Response(200, request=request, headers={"content-type": "text/event-stream"}, stream=stream)
            return httpx.Response(primary["status"], request=request,
                json=primary["body"] if primary["status"] == 200 else {"error": {"message": "private provider details", "type": "insufficient_balance"}})
        return await original(client, request, **kwargs)

    monkeypatch.setattr(httpx.AsyncClient, "send", send)
    return primary, upstream


def events(response):
    return [json.loads(block.split("data: ", 1)[1]) for block in response.text.replace("\r\n", "\n").split("\n\n")
        if block.startswith("event: delta")]


@pytest.mark.parametrize("status,code", [(402, "INSUFFICIENT_BALANCE"), (429, "RATE_LIMITED"), (401, "AUTH_FAILED"), (500, "PROVIDER_UNAVAILABLE")])
def test_provider_failure_falls_back_and_cooldown_prevents_repeated_probes(providers, status, code):
    primary, fallback = providers
    primary["status"] = status
    with TestClient(main.app) as client:
        for _ in range(2):
            response = client.post("/chat", json={"message": "你好"})
            assert response.status_code == 200 and response.json()["reply"] == "你好，我是聊天助手。"
        assert len(primary["requests"]) == 1 and len(fallback["requests"]) == 2
        assert client.get("/internal/models/status").status_code == 403
        status = client.get("/internal/models/status", headers={"X-Model-Status-Token": "test-model-status-token"}).json()
        assert status["activeProvider"] == "modelscope" and status["fallbackReason"] == code
        assert status["providers"][0]["failures"] == 1 and status["fallbackUses"] == 2
        assert status["retryAt"] and status["recentSwitches"][0]["reason"] == code
        assert "test-deepseek-key" not in json.dumps(status) and "test-model-status-token" not in json.dumps(status)
        primary["status"] = 200
        main.app.state.model_router.blocked_until = time.monotonic() - 1
        response = client.post("/chat", json={"message": "再次问候"})
        assert response.json()["reply"] == "DeepSeek 已恢复"
        assert main.app.state.model_router.snapshot()["activeProvider"] == "deepseek"


def test_stream_failure_resets_partial_text_and_completes_with_fallback(providers):
    primary, fallback = providers
    broken = BrokenStream()
    primary["stream"] = broken
    fallback["chunks"] = [{"content": "千问完整回复"}]
    with TestClient(main.app) as client:
        response = client.post("/chat/stream", json={"message": "你好"})
    assert response.status_code == 200 and broken.closed
    assert response.text.index("首选模型未完成的文本") < response.text.index("event: reset") < response.text.index("千问完整回复")
    assert '"status":"success"' in response.text
    assert len(primary["requests"]) == 1 and len(fallback["requests"]) == 1


def test_both_providers_failing_returns_error_without_looping(providers):
    primary, fallback = providers
    fallback["status"] = 503
    with TestClient(main.app) as client:
        response = client.post("/chat", json={"message": "你好"})
        state = main.app.state.model_router.snapshot()
    assert response.status_code == 502 and len(primary["requests"]) == len(fallback["requests"]) == 1
    assert state["providers"][1]["state"] == "unavailable"
    assert "private provider details" not in response.text


def test_empty_primary_response_uses_fallback(providers):
    primary, _ = providers
    primary.update(status=200, body=completion(""))
    with TestClient(main.app) as client:
        response = client.post("/chat", json={"message": "你好"})
        state = main.app.state.model_router.snapshot()
    assert response.status_code == 200 and state["fallbackReason"] == "INVALID_RESPONSE"


def test_invalid_primary_json_is_a_provider_failure(providers):
    primary, _ = providers
    primary["malformed"] = True
    with TestClient(main.app) as client:
        response = client.post("/chat", json={"message": "你好"})
        state = main.app.state.model_router.snapshot()
    assert response.status_code == 200 and state["fallbackReason"] == "INVALID_RESPONSE"


@pytest.mark.parametrize("enabled,key,state,reason", [("false", "test-deepseek-key", "disabled", "PRIMARY_DISABLED"),
    ("true", "", "unconfigured", "NOT_CONFIGURED")])
def test_disabled_and_missing_keys_skip_primary_and_are_reported_distinctly(providers, monkeypatch, enabled, key, state, reason):
    primary, _ = providers
    monkeypatch.setenv("DEEPSEEK_ENABLED", enabled)
    monkeypatch.setenv("DEEPSEEK_API_KEY", key)
    with TestClient(main.app) as client:
        assert client.post("/chat", json={"message": "你好"}).status_code == 200
        status = main.app.state.model_router.snapshot()
    assert not primary["requests"] and status["fallbackReason"] == reason
    assert status["providers"][0]["state"] == state and status["providers"][0]["configured"] == bool(key)


@pytest.mark.asyncio
async def test_history_summary_uses_same_failover_and_preserves_bound_settings(providers):
    primary, fallback = providers
    with TestClient(main.app):
        model = main.app.state.model_router.bind(max_tokens=500, temperature=0)
        result = await model.ainvoke([{"role": "user", "content": "压缩历史"}])
    assert result.text and len(primary["requests"]) == len(fallback["requests"]) == 1
    payload = json.loads(fallback["requests"][0].content)
    assert payload.get("max_tokens", payload.get("max_completion_tokens")) == 500 and payload["temperature"] == 0
    primary_payload = json.loads(primary["requests"][0].content)
    assert primary_payload["max_tokens"] == 500 and "max_completion_tokens" not in primary_payload


@pytest.mark.asyncio
async def test_programming_errors_are_not_retried_as_provider_outages(providers):
    with TestClient(main.app):
        routing = main.app.state.model_router
        async def operation(model):
            raise ValueError("application error")
        with pytest.raises(ValueError):
            await routing.execute(operation)
        assert routing.fallback_uses == 0


def test_stream_without_a_finish_marker_also_uses_fallback(providers):
    primary, fallback = providers
    primary["stream"] = ProviderStream({"chunks": [{"content": "未完成"}], "emitted": 0, "truncated": True})
    fallback["chunks"] = [{"content": "完整回答"}]
    with TestClient(main.app) as client:
        response = client.post("/chat/stream", json={"message": "你好"})
        state = main.app.state.model_router.snapshot()
    assert "event: reset" in response.text and '"status":"success"' in response.text
    assert state["fallbackReason"] == "INVALID_RESPONSE"


def test_tool_results_and_refund_preparation_are_not_replayed_after_failover(providers, monkeypatch):
    primary, fallback = providers
    backend = FixtureBackend()
    original = httpx.AsyncClient.send
    prepare_calls = []

    async def java_send(client, request, **kwargs):
        if request.url.host == "java.test":
            if request.url.path.endswith("/refund/prepare"):
                prepare_calls.append(request)
            return await backend.handle_async_request(request)
        return await original(client, request, **kwargs)

    monkeypatch.setattr(httpx.AsyncClient, "send", java_send)
    def primary_stream(request):
        if len(primary["requests"]) == 1:
            return ProviderStream({"chunks": [], "emitted": 0}, {"chunks": [{"tool_calls": [{"index": 0,
                "id": "prepare", "type": "function", "function": {"name": "prepare_refund_request",
                "arguments": json.dumps({"order_id": 701, "reason": "NO_LONGER_NEEDED"})}}]}], "finish_reason": "tool_calls"})
        return BrokenStream()
    primary["stream"] = primary_stream
    fallback["chunks"] = [{"content": "确认卡片已准备，请确认后提交申请。"}]
    with TestClient(main.app) as client:
        response = client.post("/chat/stream", json={"message": "帮我申请订单ID 701退款，理由是不想要了", "request_id": "fallback-regression-001"},
            headers={"Authorization": "Bearer fixture-owner"})
    assert '"status":"success"' in response.text
    assert len(prepare_calls) == 1 and backend.refund_write_count == 0
    assert len(primary["requests"]) == 2 and len(fallback["requests"]) == 1
    turn = next(iter(backend.conversations.values()))["turns"][0]
    assert turn["assistantContent"] == "确认卡片已准备，请确认后提交申请。"
    assert "首选模型未完成的文本" not in turn["assistantContent"]


@pytest.mark.asyncio
async def test_cancel_is_not_a_provider_failure_and_does_not_trigger_fallback(providers):
    with TestClient(main.app):
        routing = main.app.state.model_router
        started = asyncio.Event()
        async def operation(model):
            started.set()
            await asyncio.sleep(30)
        task = asyncio.create_task(routing.execute(operation))
        await started.wait()
        task.cancel()
        with pytest.raises(asyncio.CancelledError):
            await task
        assert routing.primary.failures == 0 and routing.fallback_uses == 0


@pytest.mark.asyncio
async def test_timeout_is_bounded_and_recovery_allows_only_one_probe(providers):
    with TestClient(main.app):
        routing = main.app.state.model_router
        routing.primary_settings.timeout_seconds = .01
        valid = AIMessage(content="正常", response_metadata={"finish_reason": "stop"})
        async def operation(model):
            if model is routing.primary.model:
                await asyncio.sleep(.1)
            return valid
        await routing.execute(operation)
        assert routing.primary.failure == "TIMEOUT" and routing.fallback.successes == 1
        routing.blocked_until = time.monotonic() - 1
        routing.primary_settings.timeout_seconds = 10
        started, release = asyncio.Event(), asyncio.Event()
        async def probe(model):
            if model is routing.primary.model:
                started.set()
                await release.wait()
            return valid
        first = asyncio.create_task(routing.execute(probe))
        await started.wait()
        await routing.execute(probe)
        assert routing.primary.attempts == 2 and routing.fallback.successes == 2
        release.set()
        await first
        assert routing.primary.state == "available" and not routing.probing
