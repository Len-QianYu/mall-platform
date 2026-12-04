package com.example.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class ShippingAddressRequests {
    private ShippingAddressRequests() {}

    // 账号身份从 JWT 取得；收货人沿用商城的用户名约定。
    public record Save(
        @Size(max = 32) String label,
        @NotBlank @Pattern(regexp = "1[3-9]\\d{9}") String receiverPhone,
        @NotBlank @Size(max = 255) String receiverAddress,
        Boolean isDefault
    ) {}
}
