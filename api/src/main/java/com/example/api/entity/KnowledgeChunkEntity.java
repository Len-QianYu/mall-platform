package com.example.api.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

@Data
@TableName("mall_ai.knowledge_chunk")
public class KnowledgeChunkEntity {
    @TableId(type = IdType.INPUT) private String id;
    private Long documentId;
    private Integer version;
    private Integer chunkIndex;
    private String text;
    private Integer pageStart;
    private Integer pageEnd;
    private Integer charStart;
    private Integer charEnd;
    private String metadataJson;
}
