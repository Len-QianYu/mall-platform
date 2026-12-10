package com.example.api.entity;

import java.time.LocalDateTime;
import com.baomidou.mybatisplus.annotation.*;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

@Data
@TableName("mall_ai.knowledge_version")
public class KnowledgeVersionEntity {
    @TableId(type = IdType.AUTO) private Long id;
    private Long documentId;
    private Integer version;
    private String title;
    private String source;
    private String fileName;
    private String fileType;
    @JsonIgnore private String objectPath;
    private Long fileSize;
    @JsonIgnore private String contentHash;
    private String originalText;
    private Integer pageCount;
    private Integer chunkCount;
    private Integer chunkSize;
    private Integer chunkOverlap;
    @TableField(updateStrategy = FieldStrategy.ALWAYS) private String analysisJson;
    private String parseStatus;
    private String indexStatus;
    private String status;
    @TableField(updateStrategy = FieldStrategy.ALWAYS) private String errorMessage;
    private LocalDateTime effectiveAt;
    private LocalDateTime publishedAt;
    private Integer createdBy;
    @TableField(exist = false) private String createdByUsername;
    @JsonIgnore @TableField(updateStrategy = FieldStrategy.ALWAYS) private String operationToken;
    @JsonIgnore @TableField(updateStrategy = FieldStrategy.ALWAYS) private LocalDateTime processingStartedAt;
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER) private LocalDateTime createdAt;
}
