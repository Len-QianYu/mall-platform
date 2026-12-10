"""DeepSeek-first routing. Retry only the failed model step; business tools stay in the graph."""
import asyncio
import hmac
import json
import time
from collections import deque
from dataclasses import dataclass, field
from datetime import datetime, timedelta, timezone
from pathlib import Path

import httpx
from fastapi import APIRouter, Header, HTTPException, Request
from langchain.agents.middleware import AgentMiddleware
from langchain_core.messages import AIMessage
from langchain_openai import ChatOpenAI
from langgraph.config import get_stream_writer
from openai import OpenAIError
from pydantic import Field, SecretStr
from pydantic_settings import BaseSettings, SettingsConfigDict

from clients.telemetry import CURRENT_PROVIDER, trace_step

ROOT = Path(__file__).resolve().parents[1]
router = APIRouter(prefix="/internal/models", tags=["内部模型状态"])


class DeepSeekSettings(BaseSettings):
    model_config = SettingsConfigDict(env_prefix="DEEPSEEK_", env_file=ROOT / ".env", extra="ignore", hide_input_in_errors=True)
    enabled: bool = True
    api_key: SecretStr = SecretStr("")
    base_url: str = Field(default="https://api.deepseek.com", min_length=1)
    model: str = Field(default="deepseek-chat", min_length=1, max_length=128)
    timeout_seconds: float = Field(default=12, gt=0, le=30)
    max_tokens: int = Field(default=1024, gt=0)
    temperature: float = Field(default=.7, ge=0, le=2)


class ModelRoutingSettings(BaseSettings):
    model_config = SettingsConfigDict(env_prefix="MODEL_", env_file=ROOT / ".env", extra="ignore", hide_input_in_errors=True)
    fallback_cooldown_seconds: float = Field(default=60, gt=0, le=3600)
    status_service_token: SecretStr = SecretStr("")


class InvalidModelReply(RuntimeError):
    pass


class DeepSeekChatModel(ChatOpenAI):
    """Keep DeepSeek's max_tokens contract instead of OpenAI-specific parameter renaming."""
    def _get_request_payload(self, *args, **kwargs):
        payload = super()._get_request_payload(*args, **kwargs)
        if "max_completion_tokens" in payload:
            payload["max_tokens"] = payload.pop("max_completion_tokens")
        return payload


def failure_code(error):
    status = getattr(error, "status_code", None)
    if status == 402:
        return "INSUFFICIENT_BALANCE"
    if status == 429:
        return "RATE_LIMITED"
    if status in (401, 403):
        return "AUTH_FAILED"
    if isinstance(error, (TimeoutError, httpx.TimeoutException)) or "Timeout" in type(error).__name__:
        return "TIMEOUT"
    if isinstance(error, (InvalidModelReply, json.JSONDecodeError)):
        return "INVALID_RESPONSE"
    return "PROVIDER_UNAVAILABLE"


def validate_reply(value):
    messages = value.result if hasattr(value, "result") else [value]
    message = next((item for item in reversed(messages) if isinstance(item, AIMessage)), None)
    if (message is None or (not message.text.strip() and not message.tool_calls)
            or message.response_metadata.get("finish_reason") not in ("stop", "length", "tool_calls")):
        raise InvalidModelReply("Model response did not complete")


def now():
    return datetime.now(timezone.utc).isoformat()


@dataclass
class Provider:
    id: str
    label: str
    model_name: str
    model: ChatOpenAI | None = field(repr=False)
    state: str = "untested"
    failure: str | None = None
    last_attempt: str | None = None
    last_success: str | None = None
    last_failure: str | None = None
    latency_ms: float | None = None
    attempts: int = 0
    successes: int = 0
    failures: int = 0
    key_configured: bool | None = field(default=None, repr=False)

    def public(self):
        configured = self.model is not None if self.key_configured is None else self.key_configured
        return {"id": self.id, "label": self.label, "model": self.model_name, "configured": configured,
            "state": self.state if self.model else "disabled" if configured else "unconfigured", "failureCode": self.failure,
            "lastAttemptAt": self.last_attempt, "lastSuccessAt": self.last_success, "lastFailureAt": self.last_failure,
            "lastLatencyMs": self.latency_ms, "attempts": self.attempts, "successes": self.successes, "failures": self.failures}


class ModelRouter:
    def __init__(self, primary, fallback, primary_settings, settings, token, summary_timeout=10):
        self.primary, self.fallback = primary, fallback
        self.primary_settings, self.settings = primary_settings, settings
        self.token = token
        self.summary_timeout = summary_timeout
        self.started_at = now()
        self.blocked_until = 0.
        self.retry_at = None
        self.probing = False
        self.lock = asyncio.Lock()
        self.fallback_uses = 0
        self.last_used = None
        self.switches = deque(maxlen=10)

    def snapshot(self):
        blocked = self.blocked_until > time.monotonic() or self.probing
        active = self.fallback if self.primary.model is None or blocked else self.primary
        return {"preferredProvider": "deepseek", "preferredModel": self.primary.model_name,
            "activeProvider": active.id, "activeModel": active.model_name, "lastUsedProvider": self.last_used,
            "fallbackReason": ("PRIMARY_DISABLED" if not self.primary_settings.enabled else "NOT_CONFIGURED")
            if self.primary.model is None else self.primary.failure if blocked else None,
            "retryAt": self.retry_at if blocked else None, "probing": self.probing,
            "fallbackUses": self.fallback_uses, "startedAt": self.started_at,
            "providers": [self.primary.public(), self.fallback.public()], "recentSwitches": list(self.switches)}

    async def select(self):
        async with self.lock:
            if self.primary.model is None or self.blocked_until > time.monotonic() or self.probing:
                return self.fallback
            if self.primary.failure is not None:
                self.probing = True
            return self.primary

    async def attempt(self, provider, operation, timeout):
        provider.attempts += 1
        provider.last_attempt = now()
        started = time.perf_counter()
        token = CURRENT_PROVIDER.set((provider.id, provider.model_name))
        try:
            with trace_step("model.attempt", {"provider": provider.id, "model": provider.model_name}):
                async with asyncio.timeout(timeout):
                    value = await operation(provider.model)
                validate_reply(value)
        except (OpenAIError, httpx.HTTPError, TimeoutError, InvalidModelReply, json.JSONDecodeError) as error:
            provider.state = "unavailable"
            provider.failure = failure_code(error)
            provider.last_failure = now()
            provider.failures += 1
            raise
        else:
            provider.state = "available"
            provider.failure = None
            provider.last_success = now()
            provider.successes += 1
            self.last_used = provider.id
            if provider is self.primary:
                self.blocked_until, self.retry_at = 0., None
            return value
        finally:
            provider.latency_ms = round((time.perf_counter() - started) * 1000, 2)
            CURRENT_PROVIDER.reset(token)
            if provider is self.primary:
                self.probing = False

    async def execute(self, operation, context=None, budget=None):
        provider = await self.select()
        if provider is self.primary:
            remaining = budget or 60.
            if context is not None and context.model_deadline is not None:
                remaining = max(.01, context.model_deadline - asyncio.get_running_loop().time())
            primary_timeout = min(self.primary_settings.timeout_seconds, max(.01, remaining / 3))
            try:
                return await self.attempt(provider, operation, primary_timeout)
            except (OpenAIError, httpx.HTTPError, TimeoutError, InvalidModelReply, json.JSONDecodeError):
                self.blocked_until = time.monotonic() + self.settings.fallback_cooldown_seconds
                self.retry_at = (datetime.now(timezone.utc) + timedelta(seconds=self.settings.fallback_cooldown_seconds)).isoformat()
                self.switches.appendleft({"from": "deepseek", "to": "modelscope", "reason": self.primary.failure, "at": now()})
                if context is not None:
                    if context.memory is not None:
                        context.memory.partial = ""
                    if context.events is not None:
                        # Use the same ordered graph stream as text chunks, so queued primary
                        # deltas cannot arrive after the reset and contaminate the fallback reply.
                        get_stream_writer()({"event": "model_fallback"})
        self.fallback_uses += 1
        return await self.attempt(self.fallback, operation, budget or 60.)

    def bind(self, **kwargs):
        return RoutedSummary(self, kwargs)


class RoutedSummary:
    def __init__(self, routing, kwargs):
        self.routing, self.kwargs = routing, kwargs

    async def ainvoke(self, messages, config=None):
        return await self.routing.execute(lambda model: model.bind(**self.kwargs).ainvoke(messages, config=config),
            budget=self.routing.summary_timeout)


class ModelFallbackMiddleware(AgentMiddleware):
    def __init__(self, routing):
        self.routing = routing

    async def awrap_model_call(self, request, handler):
        return await self.routing.execute(lambda model: handler(request.override(model=model)), request.runtime.context)


def create_router(fallback_model, deepseek, settings, knowledge_token, http_client, http_async_client, summary_timeout):
    primary_model = None
    if deepseek.enabled and deepseek.api_key.get_secret_value().strip():
        primary_model = DeepSeekChatModel(model=deepseek.model, api_key=deepseek.api_key.get_secret_value().strip(),
            base_url=deepseek.base_url, timeout=deepseek.timeout_seconds, max_tokens=deepseek.max_tokens,
            temperature=deepseek.temperature, max_retries=0, use_responses_api=False,
            http_client=http_client, http_async_client=http_async_client, http_socket_options=(), stream_usage=True)
    key = settings.status_service_token if settings.status_service_token.get_secret_value().strip() else knowledge_token
    return ModelRouter(Provider("deepseek", "DeepSeek", deepseek.model, primary_model,
        key_configured=bool(deepseek.api_key.get_secret_value().strip())),
        Provider("modelscope", "魔搭 · 千问", fallback_model.model_name, fallback_model), deepseek, settings, key, summary_timeout)


@router.get("/status")
async def status(request: Request, x_model_status_token: str | None = Header(default=None)):
    routing = request.app.state.model_router
    expected = routing.token.get_secret_value()
    if not expected:
        raise HTTPException(503, "模型状态服务未配置")
    if not x_model_status_token or not hmac.compare_digest(x_model_status_token.encode(), expected.encode()):
        raise HTTPException(403, "模型状态服务凭据无效")
    return routing.snapshot()
