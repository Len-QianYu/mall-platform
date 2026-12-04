package com.example.api.entity;

import java.time.LocalDateTime;
import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

@Data
@TableName("mall_ai.knowledge_document")
public class KnowledgeDocumentEntity {
    @TableId(type = IdType.AUTO) private Long id;
    private Integer latestVersion;
    @TableField(updateStrategy = FieldStrategy.ALWAYS) private Integer publishedVersion;
    private Integer createdBy;
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER) private LocalDateTime createdAt;
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER) private LocalDateTime updatedAt;
}
