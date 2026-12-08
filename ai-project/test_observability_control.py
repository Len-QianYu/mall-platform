import json
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import Mock

import pytest
from fastapi.testclient import TestClient
from api import main
from clients import telemetry
from clients.observability import ObservabilityControl, ObservabilityUpdate
from eval import prechange
from test_main import upstream

CONFIG = "/internal/observability/config"
HEADERS = {"X-Model-Status-Token": "test-observability-token"}


@pytest.fixture
def managed(upstream, monkeypatch):
    monkeypatch.setenv("MODEL_STATUS_SERVICE_TOKEN", HEADERS["X-Model-Status-Token"])
    return upstream


def test_settings_default_off_require_authentication_and_survive_restart(managed):
    with TestClient(main.app) as client:
        for headers in ({}, {"X-Model-Status-Token": "wrong"}):
            assert client.get(CONFIG, headers=headers).status_code == 403
            assert client.post(CONFIG, headers=headers, json={"tracingEnabled": True}).status_code == 403
        assert client.get(CONFIG, headers=HEADERS).json() == {"tracingEnabled": False, "prechangeEvaluationEnabled": False}
        saved = client.post(CONFIG, headers=HEADERS, json={"tracingEnabled": True}).json()
        assert saved == {"tracingEnabled": True, "prechangeEvaluationEnabled": False}
        client.post(CONFIG, headers=HEADERS, json={"prechangeEvaluationEnabled": True})
        assert not managed["requests"]  # Reading/saving settings never invokes a model.
    with TestClient(main.app) as client:
        assert client.get(CONFIG, headers=HEADERS).json() == {"tracingEnabled": True, "prechangeEvaluationEnabled": True}
        assert client.post(CONFIG, headers=HEADERS, json={"tracingEnabled": False}).json() == {
            "tracingEnabled": False, "prechangeEvaluationEnabled": True}


@pytest.mark.parametrize("body", [{}, {"unknown": True}, {"tracingEnabled": "false"},
    {"prechangeEvaluationEnabled": 1}, {"tracingEnabled": None}, {"tracingEnabled": True, "secret": "no"}])
def test_invalid_changes_preserve_settings(managed, body):
    with TestClient(main.app) as client:
        assert client.post(CONFIG, headers=HEADERS, json=body).status_code == 422
        assert client.get(CONFIG, headers=HEADERS).json() == {"tracingEnabled": False, "prechangeEvaluationEnabled": False}


def test_failed_write_keeps_last_saved_settings(managed, monkeypatch):
    with TestClient(main.app) as client:
        client.post(CONFIG, headers=HEADERS, json={"tracingEnabled": True})
        before = main.app.state.observability_control.path.read_bytes()
        def fail(*args):
            raise OSError("private filesystem detail")
        monkeypatch.setattr("clients.observability.os.replace", fail)
        response = client.post(CONFIG, headers=HEADERS, json={"tracingEnabled": False})
        assert response.status_code == 503
        assert "private filesystem" not in response.text
        assert client.get(CONFIG, headers=HEADERS).json()["tracingEnabled"] is True
        assert main.app.state.observability_control.path.read_bytes() == before
        assert not list(main.app.state.observability_control.path.parent.glob("*.tmp"))


@pytest.mark.parametrize("path", ["/chat", "/chat/stream"])
def test_disabled_tracing_skips_collection_without_changing_model_calls(upstream, monkeypatch, tmp_path, path, capsys):
    create_trace = Mock(wraps=telemetry.RequestTrace)
    monkeypatch.setattr(telemetry, "RequestTrace", create_trace)
    with TestClient(main.app) as client:
        response = client.post(path, json={"message": "你好"})
    assert response.status_code == 200
    assert "x-chat-trace-id" not in response.headers
    assert not (tmp_path / "traces").exists()
    assert '[追踪]' not in capsys.readouterr().out
    create_trace.assert_not_called()
    assert len(upstream["requests"]) == 1


@pytest.mark.parametrize('path', ['/chat', '/chat/stream'])
def test_tracing_can_be_enabled_and_disabled_without_restart(managed, tmp_path, capsys, path):
    with TestClient(main.app) as client:
        client.post(CONFIG, headers=HEADERS, json={"tracingEnabled": True})
        first = client.post(path, json={"message": "你好"})
        assert "x-chat-trace-id" in first.headers
        assert '[追踪]' in capsys.readouterr().out
        client.post(CONFIG, headers=HEADERS, json={"tracingEnabled": False})
        second = client.post(path, json={"message": "你好"})
        assert second.status_code == 200 and "x-chat-trace-id" not in second.headers
        assert '[追踪]' not in capsys.readouterr().out
        assert not (tmp_path / "traces").exists()
        assert len(managed["requests"]) == 2


def test_offline_sink_can_collect_when_production_tracing_is_disabled(upstream, tmp_path, capsys):
    traces = []
    with TestClient(main.app) as client:
        main.app.state.telemetry_sink = traces.append
        try:
            response = client.post("/chat", json={"message": "你好"})
        finally:
            del main.app.state.telemetry_sink
    assert response.headers["x-chat-trace-id"] == traces[0]["trace_id"]
    assert traces[0]["spans"]
    assert not (tmp_path / "traces").exists()
    assert '[追踪]' not in capsys.readouterr().out


def test_corrupt_settings_do_not_silently_enable_tracing(tmp_path):
    path = tmp_path / "config.json"
    path.write_text('{"tracingEnabled":"false"}')
    with pytest.raises(ValueError):
        ObservabilityControl(path)


@pytest.mark.parametrize("enabled,explicit", [(False, False), (True, False), (False, True)])
def test_prechange_uses_model_only_when_enabled_or_explicit(tmp_path, monkeypatch, enabled, explicit, capsys):
    config_path = tmp_path / "config.json"
    ObservabilityControl(config_path).update(ObservabilityUpdate(prechange_evaluation_enabled=enabled))
    monkeypatch.setenv("OBSERVABILITY_CONFIG_PATH", str(config_path))
    monkeypatch.setattr(prechange, "ROOT", tmp_path)
    monkeypatch.setattr(prechange, "source_fingerprint", lambda: "same")
    monkeypatch.setattr(prechange, "unit_summary", lambda _: {"tests": 5, "failures": 0, "errors": 0, "skipped": 0})
    commands = []
    def run(command, **kwargs):
        commands.append(command)
        if "eval.run" in command:
            report = Path(command[command.index("--output") + 1]) / "model-test"
            report.mkdir(parents=True)
            (report / "manifest.json").write_text('{}')
            (report / "summary.json").write_text(json.dumps({"scheduled_cases": 7, "executed_cases": 7, "unexecuted_cases": 0}))
        return SimpleNamespace(returncode=0)
    monkeypatch.setattr(prechange.subprocess, "run", run)
    assert prechange.main(["--with-model"] if explicit else []) == 0
    assert len(commands) == (2 if enabled or explicit else 1)
    checkpoint = json.loads(next((tmp_path / "eval/results/checkpoints").glob("*/checkpoint.json")).read_text())
    assert checkpoint["eligible_for_changes"] is True
    assert checkpoint["model_evaluation_enabled"] is (enabled or explicit)
    assert checkpoint["status"] == ("complete" if enabled or explicit else "complete_unit_only")
    text = capsys.readouterr().out
    assert '[测评] 改动前普通回归：5/5 项通过' in text
    if not enabled and not explicit:
        assert '跳过真实模型题目' in text


def test_unit_only_prechange_rejects_source_changes(tmp_path, monkeypatch):
    monkeypatch.setenv("OBSERVABILITY_CONFIG_PATH", str(tmp_path / "config.json"))
    monkeypatch.setattr(prechange, "ROOT", tmp_path)
    fingerprints = iter(["before", "after"])
    monkeypatch.setattr(prechange, "source_fingerprint", lambda: next(fingerprints))
    monkeypatch.setattr(prechange, "unit_summary", lambda _: {"tests": 5, "failures": 0, "errors": 0, "skipped": 0})
    monkeypatch.setattr(prechange.subprocess, "run", lambda *a, **k: SimpleNamespace(returncode=0))
    assert prechange.main([]) == 2
