"""请求级模型/工具追踪；生产日志直接输出到终端，不写追踪文件。"""
import json
import re
import threading
import time
import asyncio
from contextlib import contextmanager
from contextvars import ContextVar
from dataclasses import dataclass
from datetime import datetime, timezone
from functools import wraps
from hashlib import sha256
from itertools import count
from pathlib import Path
from uuid import uuid4

from langchain_core.callbacks import AsyncCallbackHandler
from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict

from clients.privacy import sanitize
from clients.console import emit
from prompts.registry import active_references

ROOT = Path(__file__).resolve().parents[1]
CURRENT_TRACE = ContextVar("chat_trace", default=None)
CURRENT_PROVIDER = ContextVar("model_provider", default=None)
CURRENT_SPAN = ContextVar("chat_span", default=None)
REQUEST_NUMBERS = count(1)
PROMPT_LOCK = threading.Lock()
PROMPT_VERSIONS = {}
STATUS_LABELS = {"success": "成功", "blocked": "阻止", "error": "失败", "cancelled": "取消"}
STEP_LABELS = {
    "identity.validate": "身份校验", "memory.prepare": "会话加载", "context.prepare": "上下文整理",
    "refund.decision": "退款决策", "memory.persist": "会话保存", "memory.close": "会话结束",
    "memory.summary": "历史摘要", "model.attempt": "模型尝试",
}
TOOL_STAGES = {
    "search_knowledge": "检索", "search_products": "商品查询", "get_product_detail": "商品详情",
    "list_product_categories": "商品分类", "list_my_orders": "订单查询",
    "get_my_order_detail": "订单详情", "prepare_refund_request": "退款准备",
}


def label(value):
    return re.sub(r"[^a-zA-Z0-9_./: -]", "_", sanitize(str(value)))[:100]


class TelemetrySettings(BaseSettings):
    model_config = SettingsConfigDict(env_prefix="TELEMETRY_", env_file=ROOT / ".env", extra="ignore")
    max_spans: int = Field(default=64, ge=16, le=256)
    stream_usage: bool = True


class RequestTrace:
    def __init__(self, max_spans=64):
        self.trace_id = str(uuid4())
        self.number = next(REQUEST_NUMBERS)
        self.terminal = False
        self.stages = []
        self.started_at = datetime.now(timezone.utc).isoformat()
        self.started = time.perf_counter()
        self.first_text_ms = None
        self.duration_ms = None
        self.http_status = None
        self.outcome = "success"
        self.spans = []
        self.active = {}
        self.max_spans = max_spans
        self.dropped_spans = 0
        self.request = {}
        self.prompt_versions = {}

    def begin(self, kind, name, arguments=None, key=None, parent=None):
        key = str(key or uuid4())
        if len(self.spans) >= self.max_spans:
            self.dropped_spans += 1
            return key
        item = {"span_id": key, "parent_span_id": str(parent or CURRENT_SPAN.get()) if parent or CURRENT_SPAN.get() else None,
                "sequence": len(self.spans) + 1, "kind": kind, "name": name, "start_ms": self.elapsed(), "duration_ms": None,
                "status": "running", "arguments": sanitize(arguments or {})}
        self.spans.append(item)
        self.active[key] = item
        if kind == "model":
            self.stage("生成" if name == "chat_model" else "摘要")
        elif kind == "tool":
            self.stage(TOOL_STAGES.get(name, "工具调用"))
        return key

    def end(self, key, result=None, error=None, usage=None):
        item = self.active.pop(str(key), None)
        if item is None:
            return
        item["duration_ms"] = round(self.elapsed() - item["start_ms"], 3)
        item["status"] = "cancelled" if isinstance(error, asyncio.CancelledError) else "error" if error else "blocked" if isinstance(result, dict) and result.get("ok") is False else "success"
        if error:
            item["error_type"] = type(error).__name__
        if result is not None:
            item["result"] = sanitize(result)
        if usage is not None:
            item["usage"] = {key: value if type(value) is int and value >= 0 else None
                for key, value in usage.items() if key in {"input_tokens", "output_tokens", "total_tokens"}}
        self.log_span(item)

    def log(self, category, message):
        if self.terminal:
            emit(category, f"#{self.number} {message}")

    def stage(self, name):
        if not self.stages or self.stages[-1] != name:
            self.stages.append(name)

    def log_span(self, item):
        if not self.terminal:
            return
        kind, name = item["kind"], item["name"]
        children = [span for span in self.spans if span["parent_span_id"] == item["span_id"]]
        if kind == "step" and name == "tool.dispatch":
            if any(span["kind"] == "tool" for span in children):
                return
            category, title = "工具", label(item["arguments"].get("tool", "unknown"))
        elif kind == "step" and name == "model.attempt":
            if any(span["kind"] == "model" for span in children):
                return
            category, title = "模型", "模型尝试 " + label(item["arguments"].get("provider", "unknown"))
        elif kind == "step":
            if name == "agent.run":
                return
            category, title = "追踪", STEP_LABELS.get(name, label(name))
        elif kind == "tool":
            category, title = "工具", label(name)
        elif kind == "model":
            category = "模型"
            title = label(item.get("provider", "model")) + "/" + label(item.get("model", name))
        else:
            category, title = "接口", label(name)
        detail = STATUS_LABELS[item["status"]]
        code = (item.get("result") or {}).get("code") if isinstance(item.get("result"), dict) else None
        if item["status"] == "blocked" and isinstance(code, str) and code.startswith(("JAVA_", "KNOWLEDGE_", "EMBEDDING_")):
            detail = "失败"
        if code or item.get("error_type"):
            detail += "（" + label(code or item["error_type"]) + "）"
        usage = item.get("usage", {})
        tokens = f" | Token {usage['total_tokens']}" if usage.get("total_tokens") is not None else ""
        self.log(category, f"{title} -> {detail} {item['duration_ms'] / 1000:.2f}s{tokens}")

    def log_prompt(self, ref):
        if not self.terminal:
            return
        with PROMPT_LOCK:
            previous = PROMPT_VERSIONS.get(ref["name"])
            PROMPT_VERSIONS[ref["name"]] = ref["version"]
            versions = f"{previous} -> {ref['version']}" if previous and previous != ref["version"] else ref["version"]
            self.log("提示", f"{ref['name']} 版本 {versions}")

    def elapsed(self):
        return round((time.perf_counter() - self.started) * 1000, 3)

    def text(self, content):
        if content.strip():
            self.stage("回答")
            if self.first_text_ms is None:
                self.first_text_ms = self.elapsed()

    def finish(self):
        self.duration_ms = self.elapsed()
        for item in self.active.values():
            item["status"] = "cancelled"
            item["duration_ms"] = round(self.duration_ms - item["start_ms"], 3)
            self.log_span(item)
        self.active.clear()
        stages = " -> ".join(self.stages) or "请求处理"
        self.log("追踪", f"{stages} | {STATUS_LABELS[self.outcome]} {self.duration_ms / 1000:.2f}s | trace {self.trace_id}")
        if self.dropped_spans:
            self.log("追踪", f"步骤数量超过上限，省略 {self.dropped_spans} 项")

    def export(self, include_results=False):
        spans = [sanitize(span) for span in self.spans]
        if not include_results:
            for span in spans:
                result = span.pop("result", None)
                if isinstance(result, dict):
                    span["result_summary"] = {key: result[key] for key in ("ok", "code") if key in result}
                for key in ("query", "keyword"):
                    text = span["arguments"].get(key)
                    if isinstance(text, str):
                        span["arguments"][key] = {"sha256": sha256(text.encode()).hexdigest(), "characters": len(text)}
        return {"schema_version": 2, "trace_id": self.trace_id, "started_at": self.started_at,
                "request": sanitize(self.request), "prompt_versions": list(self.prompt_versions.values()),
                "http_status": self.http_status, "outcome": self.outcome,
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


@dataclass
class TraceStep:
    result: object = None

    def record(self, result):
        self.result = result


@contextmanager
def trace_step(name, arguments=None):
    trace = CURRENT_TRACE.get()
    step = TraceStep()
    key = trace.begin("step", name, arguments) if trace else None
    token = CURRENT_SPAN.set(key) if trace else None
    try:
        yield step
    except BaseException as error:
        if trace:
            trace.end(key, error=error)
        raise
    else:
        if trace:
            trace.end(key, result=step.result)
    finally:
        if token is not None:
            CURRENT_SPAN.reset(token)


def traced_step(name):
    def decorate(operation):
        @wraps(operation)
        async def invoke(*args, **kwargs):
            with trace_step(name):
                return await operation(*args, **kwargs)
        return invoke
    return decorate


def bind_request_trace(request, body):
    trace = CURRENT_TRACE.get()
    if trace:
        for name in ("request_id", "conversation_id"):
            value = getattr(body, name, None)
            if value is not None:
                trace.request[name + "_sha256"] = sha256(str(value).encode()).hexdigest()


class TraceCallbacks(AsyncCallbackHandler):
    def __init__(self, trace, purpose="chat_model"):
        self.trace = trace
        self.purpose = purpose

    async def on_chat_model_start(self, serialized, messages, *, run_id, **kwargs):
        self.trace.begin("model", self.purpose, key=run_id)
        refs = active_references()
        for ref in refs:
            if ref["name"] + "/" + ref["version"] not in self.trace.prompt_versions:
                self.trace.log_prompt(ref)
            self.trace.prompt_versions[ref["name"] + "/" + ref["version"]] = ref
        if str(run_id) in self.trace.active:
            self.trace.active[str(run_id)]["prompt_versions"] = refs
            metadata = kwargs.get("metadata") or {}
            self.trace.active[str(run_id)]["graph"] = {key: metadata[key] for key in ("langgraph_node", "langgraph_step") if key in metadata}
        provider = CURRENT_PROVIDER.get()
        if provider and str(run_id) in self.trace.active:
            self.trace.active[str(run_id)].update(provider=provider[0], model=provider[1])

    async def on_llm_end(self, response, *, run_id, **kwargs):
        usage = None
        requested = []
        requested_calls = []
        for group in response.generations:
            for generation in group:
                message = getattr(generation, "message", None)
                metadata = getattr(message, "usage_metadata", None)
                if metadata:
                    usage = metadata
                requested.extend(call.get("name", "unknown") for call in getattr(message, "tool_calls", []) or [])
                requested_calls.extend({"id": call.get("id"), "name": call.get("name", "unknown")}
                    for call in getattr(message, "tool_calls", []) or [])
        if str(run_id) in self.trace.active:
            self.trace.active[str(run_id)]["requested_tools"] = requested
            self.trace.active[str(run_id)]["requested_tool_calls"] = requested_calls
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
        state = scope["app"].state
        sink = getattr(state, "telemetry_sink", None)
        control = getattr(state, "observability_control", None)
        # Explicit offline evaluations collect their own traces even if production tracing is off.
        if sink is None and (control is None or not control.snapshot()["tracingEnabled"]):
            return await self.app(scope, receive, send)
        settings = state.telemetry_settings
        trace = RequestTrace(settings.max_spans)
        trace.terminal = sink is None
        trace.request = {"method": scope.get("method"), "path": scope["path"]}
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
        except BaseException as error:
            trace.outcome = "cancelled" if isinstance(error, asyncio.CancelledError) else "error"
            raise
        finally:
            if trace.http_status is not None and trace.http_status >= 400:
                trace.outcome = "error"
            elif scope["path"] == "/chat/stream" and not completed and trace.outcome == "success":
                trace.outcome = "cancelled"
            trace.finish()
            CURRENT_TRACE.reset(token)
            if sink:
                sink(trace.export(include_results=True))
