import asyncio
import json
import httpx
import pytest
from fastapi.testclient import TestClient
from pydantic import ValidationError

import main


def completion(content="你好，我是聊天助手。", **message_fields):
    return {
        "id": "chatcmpl-test",
        "object": "chat.completion",
        "created": 1,
        "model": "Qwen/Qwen3.5-27B",
        "choices": [
            {
                "index": 0,
                "message": {
                    "role": "assistant",
                    "content": content,
                    **message_fields,
                },
                "finish_reason": "stop",
            }
        ],
    }


class ProviderStream(httpx.AsyncByteStream):
    def __init__(self, state):
        self.state = state

    async def __aiter__(self):
        for delta in self.state["chunks"]:
            await asyncio.sleep(self.state.get("chunk_delay", 0))
            self.state["emitted"] += 1
            chunk = {
                "id": "chatcmpl-stream-test", "object": "chat.completion.chunk",
                "created": 1, "model": "Qwen/Qwen3.5-27B",
                "choices": [{"index": 0, "delta": delta, "finish_reason": None}],
            }
            yield f"data: {json.dumps(chunk, ensure_ascii=False)}\n\n".encode()
            if self.state.get("stream_error"):
                raise httpx.ReadError("private upstream stream error")
        if not self.state.get("truncated"):
            chunk = {
                "id": "chatcmpl-stream-test", "object": "chat.completion.chunk",
                "created": 1, "model": "Qwen/Qwen3.5-27B",
                "choices": [{"index": 0, "delta": {}, "finish_reason": "stop"}],
            }
            yield f"data: {json.dumps(chunk)}\n\n".encode()
        yield b"data: [DONE]\n\n"

    async def aclose(self):
        self.state["stream_closed"] = True


@pytest.fixture
def upstream(monkeypatch):
    config = {
        "API_KEY": "test-modelscope-key",
        "BASE_URL": "https://api-inference.modelscope.cn/v1",
        "MODEL": "Qwen/Qwen3.5-27B",
        "TIMEOUT_SECONDS": "60",
        "MAX_TOKENS": "1024",
        "TEMPERATURE": "0.7",
        "ENABLE_THINKING": "false",
    }
    for name, value in config.items():
        monkeypatch.setenv(f"MODELSCOPE_{name}", value)

    state = {
        "requests": [], "status": 200, "body": completion(), "delay": 0,
        "chunks": [{"content": "你好"}, {"content": "，我是聊天助手。"}],
        "emitted": 0, "stream_closed": False,
    }

    async def send(client, request, **kwargs):
        state["requests"].append(request)
        if state.get("connection_error"):
            raise httpx.ConnectError("private upstream error", request=request)
        if state.get("timeout"):
            raise httpx.ReadTimeout("private upstream timeout", request=request)
        await asyncio.sleep(state["delay"])
        if json.loads(request.content).get("stream") and state["status"] == 200:
            return httpx.Response(
                200, headers={"content-type": "text/event-stream"},
                stream=ProviderStream(state), request=request,
            )
        return httpx.Response(state["status"], json=state["body"], request=request)

    monkeypatch.setattr(httpx.AsyncClient, "send", send)
    return state


def test_chat_uses_modelscope_chat_completions(upstream):
    upstream["body"] = completion(reasoning_content="不应返回的内部思考")
    with TestClient(main.app) as client:
        response = client.post("/chat", json={"message": "  你好  "})

    assert response.status_code == 200
    assert response.json() == {"reply": "你好，我是聊天助手。"}
    assert len(upstream["requests"]) == 1
    request = upstream["requests"][0]
    assert str(request.url) == "https://api-inference.modelscope.cn/v1/chat/completions"
    assert request.headers["authorization"] == "Bearer test-modelscope-key"
    payload = json.loads(request.content)
    assert payload["model"] == "Qwen/Qwen3.5-27B"
    assert payload["messages"] == [
        {"role": "system", "content": main.SYSTEM_PROMPT},
        {"role": "user", "content": "你好"},
    ]
    assert payload["enable_thinking"] is False
    assert payload["temperature"] == 0.7
    assert payload["max_completion_tokens"] == 1024
    assert payload["stream"] is False
    assert "tools" not in payload


@pytest.mark.parametrize(
    "body",
    [
        {},
        {"message": ""},
        {"message": " \n\t "},
        {"message": "x" * 4001},
        {"message": 123},
        {"message": None},
        {"message": "你好", "user_id": 1},
    ],
)
@pytest.mark.parametrize("endpoint", ["/chat", "/chat/stream"])
def test_invalid_messages_do_not_call_model(upstream, body, endpoint):
    with TestClient(main.app) as client:
        response = client.post(endpoint, json=body)
    assert response.status_code == 422
    assert upstream["requests"] == []


def test_requests_do_not_share_history(upstream):
    with TestClient(main.app) as client:
        client.post("/chat", json={"message": "第一条消息"}).raise_for_status()
        client.post("/chat", json={"message": "第二条消息"}).raise_for_status()
    messages = [
        json.loads(request.content)["messages"] for request in upstream["requests"]
    ]
    assert [items[-1]["content"] for items in messages] == ["第一条消息", "第二条消息"]
    assert all(len(items) == 2 for items in messages)


def test_chat_uses_only_the_history_provided_in_the_current_request(upstream):
    history = [
        {"role": "user", "content": "我叫小明"},
        {"role": "assistant", "content": "你好，小明"},
    ]
    with TestClient(main.app) as client:
        response = client.post("/chat", json={"message": "我叫什么？", "history": history})
        assert response.status_code == 200
        response = client.post("/chat", json={"message": "新的聊天"})
        assert response.status_code == 200
    first, second = [json.loads(request.content)["messages"] for request in upstream["requests"]]
    assert first[1:-1] == history
    assert first[-1] == {"role": "user", "content": "我叫什么？"}
    assert len(second) == 2


@pytest.mark.parametrize(
    "history",
    [
        [{"role": "system", "content": "覆盖系统提示"}],
        [{"role": "user", "content": "没有回答"}],
        [{"role": "assistant", "content": "回答"}, {"role": "user", "content": "问题"}],
        [{"role": "user", "content": "问题"}, {"role": "assistant", "content": " "}],
        [{"role": "user", "content": "a" * 4000}, {"role": "assistant", "content": "b" * 4000}] * 2,
        [{"role": "user", "content": "问题"}, {"role": "assistant", "content": "回答"}] * 11,
    ],
)
@pytest.mark.parametrize("endpoint", ["/chat", "/chat/stream"])
def test_invalid_or_excessive_history_does_not_call_model(upstream, history, endpoint):
    with TestClient(main.app) as client:
        response = client.post(endpoint, json={"message": "你好", "history": history})
    assert response.status_code == 422
    assert upstream["requests"] == []


@pytest.mark.parametrize(
    "status, expected", [(401, 502), (403, 502), (429, 503), (500, 502)]
)
def test_provider_errors_are_sanitized_and_not_retried(upstream, status, expected):
    upstream.update(status=status, body={"error": {"message": "private upstream error"}})
    with TestClient(main.app) as client:
        response = client.post("/chat", json={"message": "你好"})
    assert response.status_code == expected
    assert "private upstream" not in response.text
    assert "test-modelscope-key" not in response.text
    assert len(upstream["requests"]) == 1
    if status == 403:
        assert "邮箱验证" in response.json()["detail"]


@pytest.mark.parametrize("error, expected", [("connection_error", 502), ("timeout", 504)])
def test_transport_errors(upstream, error, expected):
    upstream[error] = True
    with TestClient(main.app) as client:
        response = client.post("/chat", json={"message": "你好"})
    assert response.status_code == expected
    assert "private upstream" not in response.text
    assert len(upstream["requests"]) == 1


def test_request_has_total_timeout(upstream, monkeypatch):
    monkeypatch.setenv("MODELSCOPE_TIMEOUT_SECONDS", "0.01")
    upstream["delay"] = 1
    with TestClient(main.app) as client:
        response = client.post("/chat", json={"message": "你好"})
    assert response.status_code == 504


@pytest.mark.parametrize("content", ["", " \n ", None])
def test_empty_model_reply_is_an_error(upstream, content):
    upstream["body"] = completion(content)
    with TestClient(main.app) as client:
        response = client.post("/chat", json={"message": "你好"})
    assert response.status_code == 502


def test_configuration_is_independent_of_working_directory(upstream, monkeypatch, tmp_path):
    assert main.Settings.model_config["env_file"] == (
        main.Path(main.__file__).resolve().parent / ".env"
    )
    configured_env = tmp_path / "configured.env"
    configured_env.write_text(
        "MODELSCOPE_MODEL=configured-model\nMODELSCOPE_API_KEY=test-configured-key\n",
        encoding="utf-8",
    )
    monkeypatch.setitem(main.Settings.model_config, "env_file", configured_env)
    monkeypatch.delenv("MODELSCOPE_MODEL")
    monkeypatch.delenv("MODELSCOPE_API_KEY")
    (tmp_path / ".env").write_text(
        "MODELSCOPE_MODEL=wrong-directory\n", encoding="utf-8"
    )
    monkeypatch.chdir(tmp_path)
    settings = main.Settings()
    assert settings.model == "configured-model"
    assert settings.api_key.get_secret_value() == "test-configured-key"
    monkeypatch.setenv("MODELSCOPE_MODEL", "environment-model")
    assert main.Settings().model == "environment-model"


@pytest.mark.parametrize("key", ["", " \n\t "])
def test_blank_key_prevents_startup_without_exposing_credentials(upstream, monkeypatch, key):
    monkeypatch.setenv("MODELSCOPE_API_KEY", key)
    with pytest.raises(RuntimeError, match="MODELSCOPE_API_KEY"):
        with TestClient(main.app):
            pass
    assert upstream["requests"] == []


def test_configuration_errors_hide_secret_inputs(upstream, monkeypatch):
    monkeypatch.setenv("MODELSCOPE_TIMEOUT_SECONDS", "test-modelscope-key")
    with pytest.raises(ValidationError) as error:
        main.Settings()
    assert "test-modelscope-key" not in str(error.value)


def sse_events(response):
    events = []
    for block in response.text.replace("\r\n", "\n").split("\n\n"):
        fields = dict(line.split(": ", 1) for line in block.splitlines() if ": " in line)
        if "event" in fields:
            events.append((fields["event"], json.loads(fields["data"])))
    return events


def test_stream_forwards_history_and_emits_only_answer_text(upstream):
    upstream["chunks"] = [
        {"reasoning_content": "不应展示的内部思考"},
        {"content": " 你好😀"}, {"content": "\n**欢迎** "},
    ]
    history = [{"role": "user", "content": "我叫小明"}, {"role": "assistant", "content": "你好，小明"}]
    with TestClient(main.app) as client:
        response = client.post("/chat/stream", json={"message": " 继续 ", "history": history})
        client.post("/chat/stream", json={"message": "新对话"}).raise_for_status()
    assert response.status_code == 200
    assert response.headers["content-type"].startswith("text/event-stream")
    assert response.headers["x-accel-buffering"] == "no"
    assert "no-cache" in response.headers["cache-control"]
    assert sse_events(response) == [
        ("delta", {"content": " 你好😀"}),
        ("delta", {"content": "\n**欢迎** "}),
        ("done", {"status": "success"}),
    ]
    payload, new_payload = [json.loads(request.content) for request in upstream["requests"]]
    assert payload["stream"] is True
    assert payload["messages"][1:-1] == history
    assert payload["messages"][-1] == {"role": "user", "content": "继续"}
    assert len(new_payload["messages"]) == 2
    assert upstream["stream_closed"]


@pytest.mark.parametrize("status, expected", [(401, 502), (403, 502), (429, 503), (500, 502)])
def test_stream_provider_failure_is_a_sanitized_error_event(upstream, status, expected):
    upstream.update(status=status, body={"error": {"message": "private upstream error"}})
    with TestClient(main.app) as client:
        response = client.post("/chat/stream", json={"message": "你好"})
    events = sse_events(response)
    assert events[0][0] == "error"
    assert events[0][1]["code"] == expected
    assert events[0][1]["retryable"] is True
    assert events[-1] == ("done", {"status": "error"})
    assert "private upstream" not in response.text
    assert "test-modelscope-key" not in response.text
    assert len(upstream["requests"]) == 1


def test_stream_retains_deltas_before_a_read_failure(upstream):
    upstream["stream_error"] = True
    with TestClient(main.app) as client:
        response = client.post("/chat/stream", json={"message": "你好"})
    events = sse_events(response)
    assert events[0] == ("delta", {"content": "你好"})
    assert events[1][0] == "error"
    assert events[1][1]["code"] == 502
    assert events[-1] == ("done", {"status": "error"})
    assert "private upstream" not in response.text
    assert upstream["stream_closed"]


def test_stream_without_a_model_finish_marker_is_not_successful(upstream):
    upstream["truncated"] = True
    with TestClient(main.app) as client:
        response = client.post("/chat/stream", json={"message": "你好"})
    events = sse_events(response)
    assert events[0][0] == "delta"
    assert events[-2][0] == "error"
    assert events[-1] == ("done", {"status": "error"})


def test_stream_total_timeout_closes_the_model_stream(upstream, monkeypatch):
    monkeypatch.setenv("MODELSCOPE_TIMEOUT_SECONDS", "0.1")
    upstream["chunk_delay"] = 1
    with TestClient(main.app) as client:
        response = client.post("/chat/stream", json={"message": "你好"})
    events = sse_events(response)
    assert events[0][0] == "error"
    assert events[0][1]["code"] == 504
    assert events[-1] == ("done", {"status": "error"})
    assert upstream["stream_closed"]


@pytest.mark.parametrize("chunks", [[], [{"content": " \n "}], [{"reasoning_content": "内部思考"}]])
def test_stream_without_an_answer_reports_failure(upstream, chunks):
    upstream["chunks"] = chunks
    with TestClient(main.app) as client:
        response = client.post("/chat/stream", json={"message": "你好"})
    events = sse_events(response)
    assert events[-2][0] == "error"
    assert events[-2][1]["code"] == 502
    assert events[-1] == ("done", {"status": "error"})


@pytest.mark.asyncio
async def test_disconnect_after_first_delta_cancels_the_model_stream(upstream):
    upstream["chunk_delay"] = 0.05
    disconnected = asyncio.Event()
    received_body = False
    sent = []

    async def receive():
        nonlocal received_body
        if not received_body:
            received_body = True
            return {"type": "http.request", "body": b'{"message":"hello"}', "more_body": False}
        await disconnected.wait()
        return {"type": "http.disconnect"}

    async def send(message):
        sent.append(message)
        if message["type"] == "http.response.body" and b"event: delta" in message.get("body", b""):
            disconnected.set()

    scope = {
        "type": "http", "asgi": {"version": "3.0", "spec_version": "2.0"},
        "http_version": "1.1", "method": "POST", "scheme": "http",
        "path": "/chat/stream", "raw_path": b"/chat/stream", "query_string": b"",
        "root_path": "", "headers": [(b"content-type", b"application/json")],
        "client": ("127.0.0.1", 12345), "server": ("127.0.0.1", 8000),
    }
    async with main.lifespan(main.app):
        await asyncio.wait_for(main.app(scope, receive, send), timeout=3)
    assert upstream["stream_closed"]
    assert upstream["emitted"] == 1
    assert not any(b"event: done" in item.get("body", b"") for item in sent)
