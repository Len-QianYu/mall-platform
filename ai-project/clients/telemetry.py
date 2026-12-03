"""请求级模型/工具追踪；普通日志只写脱敏参数、状态、耗时和用量。"""
import json
import logging
import re
import threading
import time
from contextvars import ContextVar
from hashlib import sha256
from pathlib import Path
from uuid import uuid4

from langchain_core.callbacks import AsyncCallbackHandler
from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict

from clients.privacy import sanitize

ROOT = Path(__file__).resolve().parents[1]
CURRENT_TRACE = ContextVar("chat_trace", default=None)
CURRENT_PROVIDER = ContextVar("model_provider", default=None)
WRITE_LOCK = threading.Lock()


class TelemetrySettings(BaseSettings):
    model_config = SettingsConfigDict(env_prefix="TELEMETRY_", env_file=ROOT / ".env", extra="ignore")
    enabled: bool = True
    log_path: Path = Path("data/traces/chat.jsonl")
    max_spans: int = Field(default=64, ge=16, le=256)
    stream_usage: bool = True


class RequestTrace:
    def __init__(self, max_spans=64):
        self.trace_id = str(uuid4())
        self.started = time.perf_counter()
        self.first_text_ms = None
        self.duration_ms = None
        self.http_status = None
        self.outcome = "success"
        self.spans = []
        self.active = {}
        self.max_spans = max_spans
        self.dropped_spans = 0

    def begin(self, kind, name, arguments=None, key=None):
        key = str(key or uuid4())
        if len(self.spans) >= self.max_spans:
            self.dropped_spans += 1
            return key
        item = {"kind": kind, "name": name, "start_ms": self.elapsed(), "duration_ms": None,
                "status": "running", "arguments": sanitize(arguments or {})}
        self.spans.append(item)
        self.active[key] = item
        return key

    def end(self, key, result=None, error=None, usage=None):
        item = self.active.pop(str(key), None)
        if item is None:
            return
        item["duration_ms"] = round(self.elapsed() - item["start_ms"], 3)
        item["status"] = "error" if error else "blocked" if isinstance(result, dict) and result.get("ok") is False else "success"
        if error:
            item["error_type"] = type(error).__name__
        if result is not None:
            item["result"] = sanitize(result)
        if usage is not None:
            item["usage"] = {key: value if type(value) is int and value >= 0 else None
                for key, value in usage.items() if key in {"input_tokens", "output_tokens", "total_tokens"}}

    def elapsed(self):
        return round((time.perf_counter() - self.started) * 1000, 3)

    def text(self, content):
        if self.first_text_ms is None and content.strip():
            self.first_text_ms = self.elapsed()

    def finish(self):
        self.duration_ms = self.elapsed()
        for item in self.active.values():
            item["status"] = "cancelled"
            item["duration_ms"] = round(self.duration_ms - item["start_ms"], 3)
        self.active.clear()

    def export(self, include_results=False):
        spans = sanitize(self.spans)
        if not include_results:
            for span in spans:
                result = span.pop("result", None)
                if isinstance(result, dict):
                    span["result_summary"] = {key: result[key] for key in ("ok", "code") if key in result}
                for key in ("query", "keyword"):
                    text = span["arguments"].get(key)
                    if isinstance(text, str):
                        span["arguments"][key] = {"sha256": sha256(text.encode()).hexdigest(), "characters": len(text)}
        return {"trace_id": self.trace_id, "http_status": self.http_status, "outcome": self.outcome,
                "first_text_ms": self.first_text_ms, "duration_ms": self.duration_ms,
                "dropped_spans": self.dropped_spans, "spans": spans}


def parse_output(value):
    if hasattr(value, "content"):
        value = value.content
    if isinstance(value, str):
        try:
            return json.loads(value)
        except (ValueError, TypeError):
            return {"format": "text"}
    return value if isinstance(value, dict) else {"format": type(value).__name__}


class TraceCallbacks(AsyncCallbackHandler):
    def __init__(self, trace, purpose="chat_model"):
        self.trace = trace
        self.purpose = purpose

    async def on_chat_model_start(self, serialized, messages, *, run_id, **kwargs):
        self.trace.begin("model", self.purpose, key=run_id)
        provider = CURRENT_PROVIDER.get()
        if provider and str(run_id) in self.trace.active:
            self.trace.active[str(run_id)].update(provider=provider[0], model=provider[1])

    async def on_llm_end(self, response, *, run_id, **kwargs):
        usage = None
        requested = []
        for group in response.generations:
            for generation in group:
                message = getattr(generation, "message", None)
                metadata = getattr(message, "usage_metadata", None)
                if metadata:
                    usage = metadata
                requested.extend(call.get("name", "unknown") for call in getattr(message, "tool_calls", []) or [])
        if str(run_id) in self.trace.active:
            self.trace.active[str(run_id)]["requested_tools"] = requested
        self.trace.end(run_id, usage=usage)

    async def on_llm_error(self, error, *, run_id, **kwargs):
        self.trace.end(run_id, error=error)

    async def on_tool_start(self, serialized, input_str, *, run_id, inputs=None, **kwargs):
        self.trace.begin("tool", serialized.get("name", "unknown"), parse_output(inputs if inputs is not None else input_str), run_id)

    async def on_tool_end(self, output, *, run_id, **kwargs):
        self.trace.end(run_id, result=parse_output(output))

    async def on_tool_error(self, error, *, run_id, **kwargs):
        self.trace.end(run_id, error=error)


def callbacks(purpose="chat_model"):
    trace = CURRENT_TRACE.get()
    return [TraceCallbacks(trace, purpose)] if trace else []


def text_generated(content):
    trace = CURRENT_TRACE.get()
    if trace:
        trace.text(content)


async def api_call(method, path, arguments, operation):
    trace = CURRENT_TRACE.get()
    if path.endswith("/start"):
        action = arguments.get("actionResponse") or {}
        arguments = {"message_characters": len(arguments.get("message", "")), "decision": action.get("decision")}
    elif path.endswith(("/finish", "/progress", "/summary")):
        arguments = {key: arguments[key] for key in ("status", "expectedThroughTurn", "throughTurn") if key in arguments}
    normalized = re.sub(r"[0-9a-fA-F-]{36}", ":id", path)
    normalized = re.sub(r"(?<=/turns/)[^/]+", ":request", normalized)
    key = trace.begin("api", f"{method} {normalized}", arguments) if trace else None
    try:
        result = await operation
    except BaseException as error:
        if trace:
            trace.end(key, error=error, result={"ok": False, "code": getattr(error, "code", type(error).__name__)})
        raise
    if trace:
        trace.end(key, result={"ok": True})
    return result


class ChatTelemetryMiddleware:
    def __init__(self, app):
        self.app = app

    async def __call__(self, scope, receive, send):
        if scope["type"] != "http" or scope["path"] not in {"/chat", "/chat/stream"}:
            return await self.app(scope, receive, send)
        settings = TelemetrySettings()
        trace = RequestTrace(settings.max_spans)
        scope.setdefault("state", {})["trace"] = trace
        token = CURRENT_TRACE.set(trace)
        completed = False

        async def traced_send(message):
            nonlocal completed
            if message["type"] == "http.response.start":
                trace.http_status = message["status"]
                message = {**message, "headers": [*message.get("headers", []), (b"x-chat-trace-id", trace.trace_id.encode())]}
            elif message["type"] == "http.response.body":
                body = message.get("body", b"")
                if b'event: error' in body or b'"status":"error"' in body:
                    trace.outcome = "error"
                if b"event: done" in body:
                    completed = True
            await send(message)

        try:
            await self.app(scope, receive, traced_send)
        except BaseException:
            trace.outcome = "cancelled" if trace.http_status == 200 else "error"
            raise
        finally:
            if trace.http_status is not None and trace.http_status >= 400:
                trace.outcome = "error"
            elif scope["path"] == "/chat/stream" and not completed:
                trace.outcome = "cancelled"
            trace.finish()
            CURRENT_TRACE.reset(token)
            sink = getattr(scope.get("app").state, "telemetry_sink", None) if scope.get("app") else None
            if sink:
                sink(trace.export(include_results=True))
            elif settings.enabled:
                try:
                    path = settings.log_path if settings.log_path.is_absolute() else ROOT / settings.log_path
                    path.parent.mkdir(parents=True, exist_ok=True)
                    with WRITE_LOCK, path.open("a", encoding="utf-8") as output:
                        output.write(json.dumps(trace.export(), ensure_ascii=False, allow_nan=False) + "\n")
                except (OSError, ValueError):
                    logging.getLogger(__name__).warning("Chat telemetry could not be saved")
