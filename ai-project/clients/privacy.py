"""共享脱敏规则；日志不收集模型提示词、思考或认证凭据。"""
import re
import math
from decimal import Decimal


def redact(value: str) -> str:
    value = re.sub(r"(?i)Bearer\s+[A-Za-z0-9._~+/-]+", "[登录凭据已隐藏]", value)
    value = re.sub(r"sk-[A-Za-z0-9_-]{12,}", "[密钥已隐藏]", value)
    value = re.sub(r"(?<!\d)1[3-9]\d{9}(?!\d)", "[手机号已隐藏]", value)
    value = re.sub(r"(?i)(密码|password)\s*[:：=]\s*[^\s，。]+", r"\1：[已隐藏]", value)
    return re.sub(r"收货地址\s*(?:是|为|[:：])[^\r\n]+", "收货地址：[已隐藏]", value)


HIDDEN_FIELDS = {"authorization", "token", "apikey", "password", "servicetoken", "leasetoken",
    "confirmationid", "receiverphone", "receiveraddress", "receivername", "userid", "runtime", "headers"}


def sanitize(value, depth=0):
    if depth > 10:
        return "[truncated]"
    if isinstance(value, dict):
        return {str(key): sanitize(item, depth + 1) for key, item in value.items()
            if str(key).replace("_", "").replace("-", "").lower() not in HIDDEN_FIELDS}
    if isinstance(value, (list, tuple)):
        return [sanitize(item, depth + 1) for item in value[:64]]
    if isinstance(value, str):
        value = redact(value)
        value = re.sub(r"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}", "[邮箱已隐藏]", value)
        return value[:4000]
    if isinstance(value, Decimal):
        return float(value) if value.is_finite() else None
    if isinstance(value, float) and not math.isfinite(value):
        return None
    if value is None or isinstance(value, (bool, int, float)):
        return value
    return f"[{type(value).__name__}]"
