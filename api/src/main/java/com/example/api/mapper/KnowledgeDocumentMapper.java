package com.example.api.mapper;

import org.apache.ibatis.annotations.*;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.api.entity.KnowledgeDocumentEntity;

@Mapper
public interface KnowledgeDocumentMapper extends BaseMapper<KnowledgeDocumentEntity> {
    @Select("SELECT * FROM mall_ai.knowledge_document WHERE id = #{id} FOR UPDATE")
    KnowledgeDocumentEntity lock(@Param("id") Long id);
}
