package com.example.api.entity;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import com.baomidou.mybatisplus.annotation.*;
import com.example.api.enums.RefundReason;
import lombok.Data;

@Data
@TableName("mall_ai.conversation_refund")
public class ConversationRefundEntity {
    @TableId(type = IdType.INPUT) private String id;
    private String conversationId;
    private Integer userId;
    private Long orderId;
    private String orderNo;
    private BigDecimal totalAmount;
    private String productSummary;
    private RefundReason reason;
    private String status;
    private LocalDateTime expiresAt;
    private LocalDateTime createdAt;
}
