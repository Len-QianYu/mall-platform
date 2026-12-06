package com.example.api.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Data;

// 合并通知列表；普通用户的查询不返回公告收发人资料，内部事件 ID 不下发。
@Data
public class UserNotificationView {
    private Long id;
    private String type;
    private Integer productId;
    private String productName;
    private String productImage;
    private BigDecimal oldPrice;
    private BigDecimal newPrice;
    private Long orderId;
    private String orderNo;
    private BigDecimal totalAmount;
    private LocalDateTime shippedAt;
    private LocalDateTime readAt;
    private LocalDateTime createdAt;
    private String title;
    private String content;
    private String ticketId;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Integer senderId;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String senderUsername;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String senderName;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String audience;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String recipientUsername;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String recipientName;
    private Integer buyerId;
    private String buyerUsername;
    private String buyerName;
}
