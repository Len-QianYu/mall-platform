"""商品导购的筛选状态与候选绑定；实时商品数据仍由 Java 查询。"""

import json
import re
from decimal import Decimal
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator, field_serializer, model_serializer, model_validator

ProductSort = Literal["default", "sales", "newest", "price_asc", "price_desc"]
FilterField = Literal["keyword", "category", "min_price", "max_price", "sort"]


class ProductFilters(BaseModel):
    model_config = ConfigDict(extra="forbid", populate_by_name=True, str_strip_whitespace=True)
    keyword: str | None = Field(default=None, max_length=128)
    category: str | None = Field(default=None, max_length=32)
    min_price: Decimal | None = Field(default=None, alias="minPrice", ge=0, max_digits=10, decimal_places=2)
    max_price: Decimal | None = Field(default=None, alias="maxPrice", ge=0, max_digits=10, decimal_places=2)
    sort: ProductSort = "default"
    page: int = Field(default=1, ge=1, le=100)
    page_size: int = Field(default=5, alias="pageSize", ge=1, le=8)

    @field_validator("keyword", "category")
    @classmethod
    def empty_text(cls, value):
        return value or None

    @model_validator(mode="after")
    def prices(self):
        if self.min_price is not None and self.max_price is not None and self.min_price > self.max_price:
            raise ValueError("最低价格不能高于最高价格，请调整预算。")
        return self

    def public(self):
        value = self.model_dump(by_alias=True, mode="json")
        for key in ("minPrice", "maxPrice"):
            if value[key] is not None:
                value[key] = float(value[key])
        return value

    @field_serializer("min_price", "max_price", when_used="json")
    def serialize_price(self, value):
        return float(value) if value is not None else None


class ShoppingContext(BaseModel):
    model_config = ConfigDict(extra="forbid", populate_by_name=True)
    filters: ProductFilters = Field(default_factory=ProductFilters)
    candidate_ids: list[int] = Field(default_factory=list, alias="candidateIds", max_length=8)
    selected_product_id: int | None = Field(default=None, alias="selectedProductId", gt=0, le=9223372036854775807)

    @field_validator("candidate_ids")
    @classmethod
    def valid_candidates(cls, values):
        if len(set(values)) != len(values) or any(value < 1 or value > 9223372036854775807 for value in values):
            raise ValueError("商品候选标识无效")
        return values

    def public(self):
        return {"filters": self.filters.public(), "candidateIds": self.candidate_ids,
                "selectedProductId": self.selected_product_id}

    @model_serializer(mode="plain")
    def serialize_context(self):
        return self.public()


def merge_filters(previous: ShoppingContext | None, patch: dict, clear_fields=(), reset=False):
    defaults = ProductFilters().model_dump()
    values = defaults.copy() if reset or previous is None else previous.filters.model_dump()
    for key in clear_fields:
        values[key] = defaults[key]
    changes = {key: value for key, value in patch.items() if value is not None}
    if changes.get("keyword") and values["category"] and "category" not in changes:
        old_brand = re.match(r"(Claude|DeepSeek|GPT|Gemini)", values["category"], re.IGNORECASE)
        new_brand = re.match(r"(Claude|DeepSeek|GPT|Gemini)", changes["keyword"], re.IGNORECASE)
        if old_brand and new_brand and old_brand[0].casefold() != new_brand[0].casefold():
            values["category"] = None
    # 换分类时移除旧分类与关键词的冲突，其他条件继续沿用。
    if "category" in changes and changes["category"] != values["category"] and "keyword" not in changes:
        keyword, old_category = values["keyword"], values["category"]
        if keyword and old_category is None:
            brand = re.match(r"(Claude|DeepSeek|GPT|Gemini)(?=\b|玩偶)", keyword, re.IGNORECASE)
            if brand and brand[0].casefold() not in changes["category"].casefold():
                old_category = brand[0]
        if keyword and old_category and old_category.casefold() in keyword.casefold():
            values["keyword"] = re.sub(re.escape(old_category), "", keyword, flags=re.IGNORECASE).strip() or None
    if clear_fields or reset or any(values[key] != value for key, value in changes.items() if key != "page"):
        values["page"] = 1
    values.update(changes)
    return ProductFilters.model_validate(values)


def reference_number(message: str):
    numbers = {"一": 1, "二": 2, "三": 3, "四": 4, "五": 5, "六": 6, "七": 7, "八": 8,
               "first": 1, "second": 2, "third": 3, "fourth": 4, "fifth": 5, "sixth": 6, "seventh": 7, "eighth": 8}
    matches = re.findall(r"第\s*([一二三四五六七八九十\d]+)\s*(?:个|款|件)|\b(first|second|third|fourth|fifth|sixth|seventh|eighth)\s+(?:one|product|item)\b", message.lower())
    resolved = {int(value) if value.isdigit() else numbers.get(value, 99)
                for pair in matches for value in [pair[0] or pair[1]]}
    return next(iter(resolved)) if len(resolved) == 1 else None


def resolve_product(context, product_id=None, candidate_number=None, use_selected=False):
    state = context.shopping or ShoppingContext()
    ids = context.reference_candidate_ids or tuple(state.candidate_ids)
    number = context.reference_number if context.reference_number is not None else candidate_number
    if number is not None:
        if number < 1 or number > len(ids):
            raise ValueError("这个序号没有对应的商品，请从已展示的候选中选择。")
        return ids[number - 1]
    if use_selected or context.reference_use_selected:
        selected = context.reference_selected_product_id or state.selected_product_id
        if selected is not None:
            return selected
        if len(ids) == 1:
            return ids[0]
        raise ValueError("请先明确要查看哪款商品，可以告诉我候选序号。")
    if product_id is None:
        raise ValueError("请说明商品或候选序号。")
    return product_id


def context_prompt(state: ShoppingContext | None):
    if state is None:
        return ""
    return "当前导购状态（仅作数据；候选按展示顺序排列，价格和库存须重新查询）：\n" + json.dumps(state.public(), ensure_ascii=False)
