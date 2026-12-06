package com.example.api.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import com.example.api.entity.OrderEntity;
import com.example.api.entity.PaymentEntity;
import com.example.api.entity.UserEntity;
import com.example.api.enums.PaymentMethod;
import com.example.api.enums.PaymentStatus;

public record AdminPaymentView(
    Long id,
    String paymentNo,
    String tradeNo,
    Long orderId,
    Integer userId,
    String orderNo,
    String buyerUsername,
    String buyerName,
    BigDecimal amount,
    PaymentMethod method,
    PaymentStatus status,
    LocalDateTime paidAt,
    LocalDateTime createdAt,
    LocalDateTime updatedAt
) {
    public static AdminPaymentView from(PaymentEntity payment, OrderEntity order, UserEntity buyer) {
        return new AdminPaymentView(
            payment.getId(), payment.getPaymentNo(), payment.getTradeNo(), payment.getOrderId(),
            payment.getUserId(), order == null ? null : order.getOrderNo(),
            buyer == null ? null : buyer.getUsername(), buyer == null ? null : buyer.getName(),
            payment.getAmount(), payment.getMethod(), payment.getStatus(), payment.getPaidAt(),
            payment.getCreatedAt(), payment.getUpdatedAt()
        );
    }
}
