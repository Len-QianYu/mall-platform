"""只接收 Java 状态机的公开模拟轨迹；收货资料及额外字段不进入模型。"""

from datetime import datetime
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, ValidationError, field_validator


TrackingStatus = Literal[
    "WAITING_PAYMENT", "WAITING_SHIPMENT", "REFUND_PENDING", "SHIPPED", "COLLECTED",
    "IN_TRANSIT", "ARRIVED", "OUT_FOR_DELIVERY", "DELIVERED", "COMPLETED",
    "CANCELLED", "REFUNDED", "UNAVAILABLE",
]


class TrackingEvent(BaseModel):
    model_config = ConfigDict(extra="ignore", strict=True)
    status: TrackingStatus
    statusLabel: str = Field(min_length=1, max_length=64)
    description: str = Field(min_length=1, max_length=200)
    location: str | None = Field(default=None, max_length=64)
    occurredAt: str
    simulated: bool

    @field_validator("occurredAt")
    @classmethod
    def valid_time(cls, value):
        datetime.fromisoformat(value)
        return value


class TrackingView(BaseModel):
    model_config = ConfigDict(extra="ignore", strict=True)
    simulated: Literal[True]
    notice: str = Field(min_length=1, max_length=200)
    status: TrackingStatus
    statusLabel: str = Field(min_length=1, max_length=64)
    summary: str = Field(min_length=1, max_length=200)
    currentLocation: str | None = Field(default=None, max_length=64)
    carrier: str | None = Field(default=None, max_length=64)
    trackingNo: str | None = Field(default=None, pattern=r"^DEMO-[1-9][0-9]*$")
    estimatedDeliveryAt: str | None = None
    nextUpdateAt: str | None = None
    queriedAt: str
    events: list[TrackingEvent] = Field(max_length=8)

    @field_validator("estimatedDeliveryAt", "nextUpdateAt", "queriedAt")
    @classmethod
    def valid_time(cls, value):
        if value is not None:
            datetime.fromisoformat(value)
        return value


def tracking_view(value):
    try:
        return TrackingView.model_validate(value).model_dump()
    except (ValidationError, ValueError, TypeError):
        # 不把错误响应、原始字段或异常校验输入展示给模型。
        raise ValueError("商城物流数据不完整，请稍后重试。") from None
