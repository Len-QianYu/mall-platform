package com.example.api.entity;

import java.time.LocalDateTime;
import com.baomidou.mybatisplus.annotation.*;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

@Data
@TableName("mall_ai.support_ticket")
public class SupportTicketEntity {
    @TableId(type = IdType.INPUT) private String id;
    private Integer userId;
    @JsonIgnore private String creationKey;
    @JsonIgnore private String requestHash;
    private String subject;
    private Long orderId;
    private String orderNo;
    private String conversationId;
    @JsonIgnore private String contextSnapshot;
    private String status;
    private Integer assigneeId;
    private LocalDateTime resolvedAt;
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    @TableField(exist = false) private String requesterUsername;
    @TableField(exist = false) private String requesterAvatarUrl;
    @TableField(exist = false) private String assigneeName;
    @TableField(exist = false) private String assigneeAvatarUrl;
}
