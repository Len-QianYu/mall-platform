import json

import pytest
from fastapi.testclient import TestClient

from api import main
from tools.control import CATALOG, ToolControl, ToolConfigUpdate
from test_main import upstream, completion, tool_call, tool_result, sse_events
from test_model_fallback import providers

HEADERS = {"X-Model-Status-Token": "test-tool-token"}
CONFIG = "/internal/tools/config"


@pytest.fixture
def managed(upstream, monkeypatch):
    monkeypatch.setenv("MODEL_STATUS_SERVICE_TOKEN", HEADERS["X-Model-Status-Token"])
    return upstream


def test_internal_authentication_and_restart_persistence(managed):
    with TestClient(main.app) as client:
        for headers in ({}, {"X-Model-Status-Token": "wrong"}):
            assert client.get(CONFIG, headers=headers).status_code == 403
            assert client.post(CONFIG, headers=headers, json={"enabled": False}).status_code == 403
        result = client.post(CONFIG, headers=HEADERS, json={"tools": {"search_products": False}})
        assert result.status_code == 200
        client.post(CONFIG, headers=HEADERS, json={"enabled": False})
    with TestClient(main.app) as client:
        snapshot = client.get(CONFIG, headers=HEADERS).json()
        assert snapshot["enabled"] is False
        assert not any(tool["effectiveEnabled"] for tool in snapshot["tools"])
        snapshot = client.post(CONFIG, headers=HEADERS, json={"enabled": True}).json()
        assert next(tool for tool in snapshot["tools"] if tool["name"] == "search_products")["enabled"] is False
        assert next(tool for tool in snapshot["tools"] if tool["name"] == "search_knowledge")["effectiveEnabled"] is True


@pytest.mark.parametrize("body", [
    {}, {"tools": {"arbitrary_http": True}}, {"tools": {"search_products": "false"}},
    {"enabled": 1}, {"enabled": False, "unknown": True}, {"tools": {"search_products": None}},
])
def test_invalid_settings_cannot_change_tools(managed, body):
    with TestClient(main.app) as client:
        assert client.post(CONFIG, headers=HEADERS, json=body).status_code == 422
        assert client.get(CONFIG, headers=HEADERS).json()["enabled"] is True


def test_failed_save_preserves_running_config(managed, monkeypatch):
    with TestClient(main.app) as client:
        def fail_replace(*args):
            raise OSError("private path details")
        monkeypatch.setattr("tools.control.os.replace", fail_replace)
        response = client.post(CONFIG, headers=HEADERS, json={"enabled": False})
        assert response.status_code == 503
        assert "private path" not in response.text
        assert client.get(CONFIG, headers=HEADERS).json()["enabled"] is True
        assert not list(main.app.state.tool_control.path.parent.glob("*.tmp"))


@pytest.mark.parametrize("stream", [False, True])
@pytest.mark.parametrize("name", [item[0] for item in CATALOG])
def test_disabled_tools_cannot_execute_even_if_model_calls_them(managed, name, stream):
    call = tool_call(name, {})
    if stream:
        managed["stream_plans"] = [
            {"chunks": [{"tool_calls": [{"index": 0, **call}]}], "finish_reason": "tool_calls"},
            {"chunks": [{"content": "此功能暂时不可用，请使用商城页面。"}]},
        ]
    else:
        managed["completions"] = [completion("", tool_calls=[call]), completion("此功能暂时不可用，请使用商城页面。")]
    with TestClient(main.app) as client:
        client.post(CONFIG, headers=HEADERS, json={"tools": {name: False}})
        response = client.post("/chat/stream" if stream else "/chat", json={"message": "帮我查询"})
    assert response.status_code == 200
    assert not managed["java_requests"] and not managed["memory_requests"] and not managed["embedding_requests"]
    offered = json.loads(managed["requests"][0].content).get("tools", [])
    assert name not in [tool["function"]["name"] for tool in offered]
    assert tool_result(managed)["code"] == "TOOL_DISABLED"
    if stream:
        assert not any(event in {"sources", "confirmation"} for event, _ in sse_events(response))


def test_switch_changed_during_model_request_blocks_execution(managed):
    def model_reply(payload):
        if len(managed["requests"]) == 1:
            main.app.state.tool_control.update(ToolConfigUpdate(enabled=False))
            return completion("", tool_calls=[tool_call("list_product_categories", {})])
        assert not payload.get("tools")
        return completion("工具已停用。")
    managed["model_handler"] = model_reply
    with TestClient(main.app) as client:
        assert client.post("/chat", json={"message": "查一下分类"}).status_code == 200
    assert not managed["java_requests"]
    assert tool_result(managed)["code"] == "TOOL_DISABLED"


def test_fallback_model_obeys_same_switches(providers):
    primary, fallback = providers
    with TestClient(main.app) as client:
        main.app.state.tool_control.update(ToolConfigUpdate(enabled=False))
        assert client.post("/chat", json={"message": "查一下商品"}).status_code == 200
    assert len(primary["requests"]) == len(fallback["requests"]) == 1
    assert not json.loads(primary["requests"][0].content).get("tools")
    assert not json.loads(fallback["requests"][0].content).get("tools")


def test_corrupt_config_does_not_enable_tools(tmp_path):
    path = tmp_path / "tool-config.json"
    path.write_text('{"enabled":"false"}', encoding="utf-8")
    with pytest.raises(ValueError):
        ToolControl(path)
