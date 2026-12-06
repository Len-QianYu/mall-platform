package com.example.api.entity;

import java.time.LocalDateTime;
import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

@Data
@TableName("mall_ai.support_notification")
public class SupportNotificationEntity {
    @TableId(type = IdType.AUTO) private Long id;
    private Integer userId;
    private String ticketId;
    private String type;
    private String title;
    private String content;
    private LocalDateTime readAt;
    private LocalDateTime createdAt;
}
