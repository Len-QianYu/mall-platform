"""Persist independent tracing and prechange model evaluation switches."""
import hmac
import os
from pathlib import Path
from threading import RLock
from uuid import uuid4

from fastapi import APIRouter, Depends, Header, HTTPException, Request
from pydantic import BaseModel, ConfigDict, Field, StrictBool, model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict

ROOT = Path(__file__).resolve().parents[1]


class ObservabilitySettings(BaseSettings):
    model_config = SettingsConfigDict(env_prefix="OBSERVABILITY_", env_file=ROOT / ".env", extra="ignore")
    config_path: Path = ROOT / "data" / "observability-config.json"


class ObservabilityConfig(BaseModel):
    model_config = ConfigDict(extra="forbid", populate_by_name=True, frozen=True)
    tracing_enabled: StrictBool = Field(default=False, alias="tracingEnabled")
    prechange_evaluation_enabled: StrictBool = Field(default=False, alias="prechangeEvaluationEnabled")


class ObservabilityUpdate(BaseModel):
    model_config = ConfigDict(extra="forbid", populate_by_name=True)
    tracing_enabled: StrictBool | None = Field(default=None, alias="tracingEnabled")
    prechange_evaluation_enabled: StrictBool | None = Field(default=None, alias="prechangeEvaluationEnabled")

    @model_validator(mode="after")
    def require_changes(self):
        if self.tracing_enabled is None and self.prechange_evaluation_enabled is None:
            raise ValueError("请选择要修改的可观测性开关")
        return self


class ObservabilityControl:
    def __init__(self, path: Path):
        self.path = path if path.is_absolute() else ROOT / path
        self.lock = RLock()
        self.config = ObservabilityConfig.model_validate_json(self.path.read_text(encoding="utf-8")) if self.path.exists() else ObservabilityConfig()

    def snapshot(self):
        with self.lock:
            return self.config.model_dump(by_alias=True)

    def update(self, changes: ObservabilityUpdate):
        with self.lock:
            updated = self.config.model_copy(update=changes.model_dump(exclude_none=True))
            temporary = self.path.with_name(f".{self.path.name}.{uuid4().hex}.tmp")
            try:
                self.path.parent.mkdir(parents=True, exist_ok=True)
                with temporary.open("x", encoding="utf-8") as output:
                    output.write(updated.model_dump_json(by_alias=True))
                    output.flush()
                    os.fsync(output.fileno())
                os.replace(temporary, self.path)
            finally:
                temporary.unlink(missing_ok=True)
            self.config = updated
            return self.snapshot()


router = APIRouter(prefix="/internal/observability", tags=["内部可观测性设置"])


def authorized_control(request: Request, x_model_status_token: str | None = Header(default=None)):
    expected = request.app.state.model_router.token.get_secret_value()
    if not expected:
        raise HTTPException(503, "可观测性服务未配置")
    if not x_model_status_token or not hmac.compare_digest(x_model_status_token.encode(), expected.encode()):
        raise HTTPException(403, "可观测性服务凭据无效")
    return request.app.state.observability_control


@router.get("/config")
def get_config(control: ObservabilityControl = Depends(authorized_control)):
    return control.snapshot()


@router.post("/config")
def update_config(changes: ObservabilityUpdate, control: ObservabilityControl = Depends(authorized_control)):
    try:
        return control.update(changes)
    except OSError:
        raise HTTPException(503, "可观测性配置保存失败，请检查配置目录权限后重试") from None
