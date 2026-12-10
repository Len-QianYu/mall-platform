package com.example.api.dto;

import java.time.LocalDateTime;
import java.util.List;

import com.example.api.enums.OrderStatus;
import com.example.api.enums.OrderTrackingStatus;

public record OrderTrackingView(
    Long orderId,
    String orderNo,
    OrderStatus orderStatus,
    boolean simulated,
    String notice,
    OrderTrackingStatus status,
    String statusLabel,
    String summary,
    String currentLocation,
    String carrier,
    String trackingNo,
    LocalDateTime estimatedDeliveryAt,
    LocalDateTime nextUpdateAt,
    LocalDateTime queriedAt,
    List<Event> events
) {
    public record Event(OrderTrackingStatus status, String statusLabel, String description,
        String location, LocalDateTime occurredAt, boolean simulated) { }
}
