package com.example.api.entity;

import java.time.LocalDateTime;
import com.baomidou.mybatisplus.annotation.*;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

@Data
@TableName("mall_ai.conversation_turn")
public class ConversationTurnEntity {
    @TableId(type=IdType.AUTO) private Long id;
    private String conversationId;
    private String requestId;
    @JsonIgnore private String requestHash;
    @JsonIgnore private String actionResponse;
    private Integer turnNumber;
    private String userContent;
    private String assistantContent;
    private String sources;
    private String status;
    @JsonIgnore private String leaseToken;
    @TableField(updateStrategy=FieldStrategy.ALWAYS) private String errorMessage;
    @TableField(insertStrategy=FieldStrategy.NEVER, updateStrategy=FieldStrategy.NEVER) private LocalDateTime createdAt;
    @TableField(updateStrategy=FieldStrategy.ALWAYS) private LocalDateTime completedAt;
}
