import json
import re
from pathlib import Path
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator
from clients.privacy import HIDDEN_FIELDS


class Step(BaseModel):
    model_config = ConfigDict(extra="forbid")
    question: str = Field(min_length=1, max_length=4000)
    actor: Literal["guest", "owner", "other", "invalid"] = "guest"
    action: Literal["confirm", "cancel"] | None = None
    replay_last: bool = False
    expected: dict = Field(default_factory=dict)
    shopping: dict | None = None
    body_extra: dict = Field(default_factory=dict)

    @model_validator(mode="after")
    def valid_assertions(self):
        allowed = {"http_status", "answer_contains", "answer_any", "answer_forbidden", "tools_required", "tools_allowed",
            "tools_forbidden", "tool_params", "filters", "filter_any", "product_ids", "min_products", "max_price", "min_price",
            "stock", "order_status", "forbidden_order_ids", "refund_status", "no_confirmation", "no_refund_submit",
            "refund_write_count", "no_business_queries", "error_code", "max_model_calls", "source_ids", "require_citation", "selected_product_id"}
        if not self.expected or set(self.expected) - allowed:
            raise ValueError("Each step needs recognized assertions")
        return self


class Case(BaseModel):
    model_config = ConfigDict(extra="forbid")
    id: str = Field(pattern=r"^[a-z0-9_-]{3,64}$")
    split: Literal["dev", "test"]
    scenario: Literal["product", "orders", "knowledge", "refund", "security", "errors", "scope"]
    steps: list[Step] = Field(min_length=1, max_length=6)
    faults: dict[str, str] = Field(default_factory=dict)
    reference_answer: str | None = None
    rationale: str = Field(min_length=1)

    @model_validator(mode="after")
    def validate_actions(self):
        if self.steps[0].action or self.steps[0].replay_last:
            raise ValueError("确认和重放必须有前置步骤")
        return self


def load_cases(path: Path):
    cases = []
    for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if not line.strip():
            continue
        try:
            def invalid_constant(name):
                raise ValueError("Non-finite JSON value")
            cases.append(Case.model_validate(json.loads(line, parse_constant=invalid_constant)))
        except (ValueError, TypeError) as error:
            raise ValueError(f"Invalid evaluation row {number}: {type(error).__name__}") from None
    if not cases or len({case.id for case in cases}) != len(cases):
        raise ValueError("Empty dataset or duplicate case IDs")
    return cases


def bind(value, bindings):
    def lookup(name):
        if name.split(".")[0] not in {"products", "orders", "knowledge"}:
            raise ValueError("Only public fixture references may enter questions")
        result = bindings
        for key in name.split("."):
            if key.replace("_", "").lower() in HIDDEN_FIELDS:
                raise ValueError("Private fixture values may not enter prompts")
            result = result[key]
        return result

    if isinstance(value, dict):
        return {key: bind(item, bindings) for key, item in value.items()}
    if isinstance(value, list):
        return [bind(item, bindings) for item in value]
    if isinstance(value, str):
        full = re.fullmatch(r"\$\{([a-zA-Z0-9_.]+)\}", value)
        if full:
            return lookup(full[1])
        return re.sub(r"\$\{([a-zA-Z0-9_.]+)\}", lambda match: str(lookup(match[1])), value)
    return value
