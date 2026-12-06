package com.example.api.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public final class OrderNotificationRequests {
    private OrderNotificationRequests() { }

    public record Read(@NotNull @Min(1) Long id,
        @Pattern(regexp = "NEW_ORDER|ANNOUNCEMENT|SUPPORT_TICKET|SUPPORT_REPLY") String type) { }
    public record Delete(@NotNull @Min(1) Long id,
        @Pattern(regexp = "NEW_ORDER|ANNOUNCEMENT|SUPPORT_TICKET|SUPPORT_REPLY") String type) { }
}
