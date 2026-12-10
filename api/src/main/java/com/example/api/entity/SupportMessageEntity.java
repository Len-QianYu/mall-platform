package com.example.api.entity;

import java.time.LocalDateTime;
import com.baomidou.mybatisplus.annotation.*;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

@Data
@TableName("mall_ai.support_message")
public class SupportMessageEntity {
    @TableId(type = IdType.AUTO) private Long id;
    private String ticketId;
    @JsonIgnore private Integer senderId;
    private String senderType;
    private String senderName;
    @TableField(exist = false) private String senderAvatarUrl;
    @JsonIgnore private String requestId;
    @JsonIgnore private String requestHash;
    private String content;
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private LocalDateTime createdAt;
}
