"""持久化客服工具开关；模型可见工具和图中的实际执行共用同一份配置。"""

import hmac
import json
import os
from pathlib import Path
from threading import RLock
from typing import Literal
from uuid import uuid4

from fastapi import APIRouter, Depends, Header, HTTPException, Request
from langchain.agents.middleware import AgentMiddleware
from langchain_core.messages import SystemMessage, ToolMessage
from pydantic import BaseModel, ConfigDict, Field, StrictBool, model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict

ROOT = Path(__file__).resolve().parents[1]
ToolName = Literal[
    "search_products", "get_product_detail", "list_product_categories",
    "list_my_orders", "get_my_order_detail", "search_knowledge", "prepare_refund_request",
]
CATALOG = (
    ("search_products", "商品搜索", "按关键词、分类、预算和排序查询在售商品"),
    ("get_product_detail", "商品详情", "查询商品的最新价格、库存和详情"),
    ("list_product_categories", "商品分类", "查询当前有在售商品的分类"),
    ("list_my_orders", "本人订单列表", "查询当前登录用户的订单和退款申请状态"),
    ("get_my_order_detail", "本人订单详情", "查询当前登录用户的订单、支付和发货详情"),
    ("search_knowledge", "知识检索", "检索已发布的商城规则、支付、发货和退款知识"),
    ("prepare_refund_request", "退款申请确认", "准备退款确认卡片，用户确认后提交申请"),
)


class ToolSettings(BaseSettings):
    model_config = SettingsConfigDict(env_prefix="TOOLS_", env_file=ROOT / ".env", extra="ignore")
    config_path: Path = ROOT / "data" / "tool-config.json"


class ToolConfig(BaseModel):
    model_config = ConfigDict(extra="forbid")
    enabled: StrictBool = True
    tools: dict[ToolName, StrictBool] = Field(default_factory=dict)


class ToolConfigUpdate(BaseModel):
    model_config = ConfigDict(extra="forbid")
    enabled: StrictBool | None = None
    tools: dict[ToolName, StrictBool] = Field(default_factory=dict)

    @model_validator(mode="after")
    def require_changes(self):
        if self.enabled is None and not self.tools:
            raise ValueError("请选择要修改的工具开关")
        return self


class ToolControl:
    def __init__(self, path: Path):
        path = path if path.is_absolute() else ROOT / path
        self.path = path
        self.lock = RLock()
        # 配置损坏时拒绝启动，避免意外重新启用已关闭的工具。
        self.config = ToolConfig.model_validate_json(path.read_text(encoding="utf-8")) if path.exists() else ToolConfig()

    def allowed(self, name: str) -> bool:
        with self.lock:
            return self.config.enabled and name in {item[0] for item in CATALOG} and self.config.tools.get(name, True)

    def snapshot(self):
        with self.lock:
            return {"enabled": self.config.enabled, "tools": [
                {"name": name, "label": label, "description": description,
                 "enabled": self.config.tools.get(name, True),
                 "effectiveEnabled": self.config.enabled and self.config.tools.get(name, True)}
                for name, label, description in CATALOG
            ]}

    def update(self, changes: ToolConfigUpdate):
        with self.lock:
            updated = ToolConfig(
                enabled=self.config.enabled if changes.enabled is None else changes.enabled,
                tools={**self.config.tools, **changes.tools},
            )
            temporary = self.path.with_name(f".{self.path.name}.{uuid4().hex}.tmp")
            try:
                self.path.parent.mkdir(parents=True, exist_ok=True)
                with temporary.open("x", encoding="utf-8") as output:
                    output.write(updated.model_dump_json())
                    output.flush()
                    os.fsync(output.fileno())
                os.replace(temporary, self.path)
            finally:
                temporary.unlink(missing_ok=True)
            # 只有文件保存成功才让新开关生效。
            self.config = updated
            return self.snapshot()


class ToolControlMiddleware(AgentMiddleware):
    def __init__(self, control: ToolControl):
        self.control = control

    async def awrap_model_call(self, request, handler):
        available = [tool for tool in request.tools if self.control.allowed(tool.name)]
        disabled = [item["label"] for item in self.control.snapshot()["tools"] if not item["effectiveEnabled"]]
        if disabled:
            prompt = (
                "当前管理员已停用以下客服能力：" + "、".join(disabled) + "。"
                "对应工具不可用，优先遵守此限制；需要这些能力时说明暂时无法查询或办理，并引导用户使用商城页面。"
                "不能根据历史或常识编造实时商品、订单、政策或操作结果，也不能用其他工具绕过停用限制。"
            )
            system = request.system_message.text if request.system_message else ""
            request = request.override(system_message=SystemMessage(content=system + "\n\n" + prompt))
        return await handler(request.override(tools=available))

    async def awrap_tool_call(self, request, handler):
        # 模型请求发出后管理员仍可能关闭工具，执行前再次检查。
        if not self.control.allowed(request.tool_call["name"]):
            return ToolMessage(
                content=json.dumps({"ok": False, "code": "TOOL_DISABLED", "message": "此客服工具已停用，请使用商城页面或稍后重试。"}, ensure_ascii=False),
                tool_call_id=request.tool_call["id"],
                name=request.tool_call["name"],
            )
        return await handler(request)


router = APIRouter(prefix="/internal/tools", tags=["内部工具管理"])


def authorized_control(request: Request, x_model_status_token: str | None = Header(default=None)):
    expected = request.app.state.model_router.token.get_secret_value()
    if not expected:
        raise HTTPException(503, "工具管理服务未配置")
    if not x_model_status_token or not hmac.compare_digest(x_model_status_token.encode(), expected.encode()):
        raise HTTPException(403, "工具管理服务凭据无效")
    return request.app.state.tool_control


@router.get("/config")
def get_config(control: ToolControl = Depends(authorized_control)):
    return control.snapshot()


@router.post("/config")
def update_config(changes: ToolConfigUpdate, control: ToolControl = Depends(authorized_control)):
    try:
        return control.update(changes)
    except OSError:
        raise HTTPException(503, "工具配置保存失败，请检查配置目录权限后重试") from None
