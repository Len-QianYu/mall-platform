package com.example.api.enums;

// 退款理由使用固定编码保存，前端按当前语言显示对应文案。
public enum RefundReason {
    NO_LONGER_NEEDED,
    ORDERED_BY_MISTAKE,
    FOUND_BETTER_PRICE,
    SHIPPING_TOO_SLOW,
    OTHER,
}
