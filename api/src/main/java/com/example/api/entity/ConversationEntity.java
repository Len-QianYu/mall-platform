package com.example.api.entity;

import java.time.LocalDateTime;
import com.baomidou.mybatisplus.annotation.*;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

@Data
@TableName("mall_ai.conversation")
public class ConversationEntity {
    @TableId(type=IdType.INPUT) private String id;
    @JsonIgnore private Integer userId;
    @JsonIgnore private String creationKey;
    private String title;
    @JsonIgnore private String summary;
    @JsonIgnore private Integer summaryThroughTurn;
    @JsonIgnore private Integer nextTurn;
    @JsonIgnore @TableField(updateStrategy=FieldStrategy.ALWAYS) private String activeRequestId;
    @JsonIgnore @TableField(updateStrategy=FieldStrategy.ALWAYS) private String leaseToken;
    @JsonIgnore @TableField(updateStrategy=FieldStrategy.ALWAYS) private LocalDateTime leaseExpiresAt;
    @JsonIgnore private LocalDateTime deletedAt;
    @TableField(insertStrategy=FieldStrategy.NEVER, updateStrategy=FieldStrategy.NEVER) private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
