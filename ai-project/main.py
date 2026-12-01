"""使用魔搭模型提供支持请求上下文的聊天接口。"""
# uv run fastapi dev

import asyncio
from contextlib import aclosing, asynccontextmanager, suppress
from pathlib import Path
from typing import Literal

import anyio
import httpx
from fastapi import FastAPI, HTTPException, Request
from langchain.agents import create_agent
from langchain_core.messages import AIMessageChunk
from langchain_openai import ChatOpenAI
from openai import APITimeoutError, OpenAIError, PermissionDeniedError, RateLimitError
from pydantic import (
    BaseModel,
    ConfigDict,
    Field,
    SecretStr,
    ValidationError,
    field_validator,
    model_validator,
)
from pydantic_settings import BaseSettings, SettingsConfigDict
from sse_starlette import EventSourceResponse, JSONServerSentEvent


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_prefix="MODELSCOPE_",
        env_file=Path(__file__).resolve().parent / ".env",
        env_file_encoding="utf-8",
        extra="ignore",
        str_strip_whitespace=True,
        hide_input_in_errors=True,
    )

    api_key: SecretStr
    base_url: str = Field(
        default="https://api-inference.modelscope.cn/v1", min_length=1
    )
    model: str = Field(default="Qwen/Qwen3.5-27B", min_length=1)
    timeout_seconds: float = Field(default=60, gt=0)
    max_tokens: int = Field(default=1024, gt=0)
    temperature: float = Field(default=0.7, ge=0, le=2)
    enable_thinking: bool = False

    @field_validator("api_key")
    @classmethod
    def validate_api_key(cls, value: SecretStr) -> SecretStr:
        key = value.get_secret_value().strip()
        if not key:
            raise ValueError("MODELSCOPE_API_KEY 不能为空")
        return SecretStr(key)


class ChatMessage(BaseModel):
    model_config = ConfigDict(str_strip_whitespace=True, extra="forbid")

    role: Literal["user", "assistant"]
    content: str = Field(min_length=1, max_length=4000)


class ChatRequest(BaseModel):
    model_config = ConfigDict(str_strip_whitespace=True, extra="forbid")

    message: str = Field(min_length=1, max_length=4000, description="用户消息")
    history: list[ChatMessage] = Field(default_factory=list, max_length=20)

    @model_validator(mode="after")
    def validate_history(self) -> "ChatRequest":
        if len(self.history) % 2 or any(
            item.role != ("user" if index % 2 == 0 else "assistant")
            for index, item in enumerate(self.history)
        ):
            raise ValueError("history 必须由完整的用户与助手消息对组成")
        if sum(len(item.content) for item in self.history) + len(self.message) > 16000:
            raise ValueError("本轮消息与历史总长度不能超过 16000 个字符")
        return self


class ChatResponse(BaseModel):
    reply: str


SYSTEM_PROMPT = (
    "你是 Prompt Pals 商城的聊天助手，默认用中文简洁、友好地回答，用户使用其他语言时跟随用户语言。"
    "当前仅支持普通聊天，尚未接入商品、订单、知识库和售后工具。"
    "涉及实时商品信息、订单状态或商城规则时，说明暂时无法查询，"
    "不要编造数据或声称已执行操作。"
)


@asynccontextmanager
async def lifespan(app: FastAPI):
    try:
        settings = Settings()
    except ValidationError as exc:
        raise RuntimeError(f"请检查 ai-project/.env 中的魔搭配置：{exc}") from None

    with httpx.Client(timeout=settings.timeout_seconds) as http_client:
        async with httpx.AsyncClient(
            timeout=settings.timeout_seconds
        ) as http_async_client:
            model = ChatOpenAI(
                model=settings.model,
                api_key=settings.api_key.get_secret_value(),
                base_url=settings.base_url,
                timeout=settings.timeout_seconds,
                max_tokens=settings.max_tokens,
                temperature=settings.temperature,
                max_retries=0,
                use_responses_api=False,
                extra_body={"enable_thinking": settings.enable_thinking},
                http_client=http_client,
                http_async_client=http_async_client,
                http_socket_options=(),
            )
            # create_agent 基于 LangGraph 构建单 Agent；历史由当前请求提供，不在服务端保存。
            app.state.agent = create_agent(
                model=model, tools=[], system_prompt=SYSTEM_PROMPT
            )
            app.state.model_timeout_seconds = settings.timeout_seconds
            yield


app = FastAPI(title="Prompt Pals 聊天服务", lifespan=lifespan)


def model_error(error: Exception) -> HTTPException:
    if isinstance(error, (TimeoutError, APITimeoutError)):
        return HTTPException(status_code=504, detail="模型响应超时，请稍后重试。")
    if isinstance(error, RateLimitError):
        return HTTPException(
            status_code=503, detail="模型服务调用额度不足或请求过于频繁，请稍后重试。"
        )
    if isinstance(error, PermissionDeniedError):
        return HTTPException(
            status_code=502, detail="魔搭账号暂无模型调用权限，请完成邮箱验证并检查模型访问权限。"
        )
    return HTTPException(
        status_code=502, detail="模型服务调用失败，请检查魔搭配置或稍后重试。"
    )


@app.post("/chat", response_model=ChatResponse)
async def chat(body: ChatRequest, request: Request) -> ChatResponse:
    try:
        async with asyncio.timeout(request.app.state.model_timeout_seconds):
            result = await request.app.state.agent.ainvoke(
                {
                    "messages": [
                        *(item.model_dump() for item in body.history),
                        {"role": "user", "content": body.message},
                    ]
                }
            )
    except (TimeoutError, OpenAIError) as error:
        raise model_error(error) from None

    reply = result["messages"][-1].text.strip()
    if not reply:
        raise HTTPException(status_code=502, detail="模型未返回有效回复，请稍后重试。")
    return ChatResponse(reply=reply)


@app.post("/chat/stream")
async def chat_stream(body: ChatRequest, request: Request) -> EventSourceResponse:
    async def produce(queue: asyncio.Queue[JSONServerSentEvent]):
        has_reply = False
        finished = False
        failure = None
        try:
            async with asyncio.timeout(request.app.state.model_timeout_seconds):
                # SSE 断开时取消并关闭 LangGraph 流，释放尚未完成的模型请求。
                async with aclosing(
                    request.app.state.agent.astream(
                        {
                            "messages": [
                                *(item.model_dump() for item in body.history),
                                {"role": "user", "content": body.message},
                            ]
                        },
                        stream_mode="messages",
                    )
                ) as stream:
                    async for chunk, metadata in stream:
                        if (
                            not isinstance(chunk, AIMessageChunk)
                            or metadata.get("langgraph_node") != "model"
                        ):
                            continue
                        finished = (
                            finished
                            or chunk.response_metadata.get("finish_reason") is not None
                        )
                        # .text 只提取回答文本，不输出 reasoning_content 或工具调用。
                        content = chunk.text
                        if content:
                            has_reply = has_reply or bool(content.strip())
                            await queue.put(
                                JSONServerSentEvent(data={"content": content}, event="delta")
                            )
        except Exception as error:
            failure = model_error(error)

        if failure is None and not has_reply:
            failure = HTTPException(status_code=502, detail="模型未返回有效回复，请稍后重试。")
        if failure is None and not finished:
            failure = HTTPException(status_code=502, detail="模型回复意外中断，请稍后重试。")
        if failure is not None:
            await queue.put(
                JSONServerSentEvent(
                    data={"code": failure.status_code, "message": failure.detail, "retryable": True},
                    event="error",
                )
            )
        await queue.put(
            JSONServerSentEvent(
                data={"status": "error" if failure else "success"}, event="done"
            )
        )

    async def events():
        # 独立 asyncio 任务让 LangGraph 收到一次取消并完成清理，避免 SSE
        # 的 AnyIO 重复取消中断模型连接关闭；队列有界，客户端慢时暂停转发。
        queue: asyncio.Queue[JSONServerSentEvent] = asyncio.Queue(maxsize=1)
        producer = asyncio.create_task(produce(queue))
        try:
            while True:
                event = await queue.get()
                yield event
                if event.event == "done":
                    break
        finally:
            producer.cancel()
            with anyio.CancelScope(shield=True):
                with suppress(asyncio.CancelledError):
                    await producer

    return EventSourceResponse(
        events(),
        ping=15,
        send_timeout=10,
        headers={"Cache-Control": "no-cache, no-transform", "X-Accel-Buffering": "no"},
    )


def main():
    import uvicorn

    uvicorn.run(app, host="127.0.0.1", port=8000)


if __name__ == "__main__":
    main()
