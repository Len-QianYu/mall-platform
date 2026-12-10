package com.example.api.mapper;

import java.util.List;
import org.apache.ibatis.annotations.*;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.example.api.entity.KnowledgeVersionEntity;
import com.example.api.dto.KnowledgeManifestEntry;

@Mapper
public interface KnowledgeVersionMapper extends BaseMapper<KnowledgeVersionEntity> {
    @Select("SELECT id FROM user WHERE id = #{id} FOR UPDATE")
    Integer lockOwner(@Param("id") int id);
    String FILTER = """
        FROM mall_ai.knowledge_document d JOIN mall_ai.knowledge_version v
        ON v.document_id = d.id AND v.version = d.latest_version
        LEFT JOIN user uploader ON uploader.id = v.created_by WHERE 1=1
        <if test="owner != null">AND EXISTS (SELECT 1 FROM mall_ai.knowledge_version owned
            WHERE owned.document_id = d.id AND owned.created_by = #{owner})</if>
        <if test="keyword != null">AND (LOCATE(#{keyword}, v.title) > 0 OR LOCATE(#{keyword}, v.file_name) > 0)</if>
        <if test="type != null">AND v.file_type = #{type}</if>
        <if test="status != null">AND v.status = #{status}</if>
        <if test="parse != null">AND v.parse_status = #{parse}</if>
        <if test="index != null">AND v.index_status = #{index}</if>
        """;
    @Select("<script>SELECT COUNT(*) " + FILTER + "</script>")
    int countDocuments(@Param("owner") Integer owner, @Param("keyword") String keyword, @Param("type") String type,
        @Param("status") String status, @Param("parse") String parse, @Param("index") String index);
    @Select("<script>SELECT v.id, v.document_id, v.version, v.title, v.source, v.file_name, v.file_type, v.file_size, "
        + "v.parse_status, v.index_status, v.status, v.chunk_count, v.created_by, uploader.username AS created_by_username, "
        + "v.created_at, v.error_message, v.effective_at "
        + FILTER + " ORDER BY d.updated_at DESC, d.id DESC LIMIT #{limit} OFFSET #{offset}</script>")
    List<KnowledgeVersionEntity> listDocuments(@Param("owner") Integer owner, @Param("keyword") String keyword,
        @Param("type") String type, @Param("status") String status, @Param("parse") String parse, @Param("index") String index,
        @Param("limit") int limit, @Param("offset") int offset);
    @Select("SELECT * FROM mall_ai.knowledge_version WHERE document_id = #{documentId} AND version = #{version}")
    KnowledgeVersionEntity find(@Param("documentId") Long documentId, @Param("version") int version);
    @Select("SELECT v.* FROM mall_ai.knowledge_version v WHERE v.created_by = #{owner} AND v.content_hash = #{hash} "
        + "AND v.file_type = #{type} AND NOT EXISTS (SELECT 1 FROM mall_ai.knowledge_version deleting "
        + "WHERE deleting.document_id = v.document_id AND deleting.status = 'DISABLED' "
        + "AND deleting.operation_token IS NOT NULL) ORDER BY v.id DESC LIMIT 1")
    KnowledgeVersionEntity duplicate(@Param("owner") int owner, @Param("hash") String hash, @Param("type") String type);

    @Select("""
        SELECT v.document_id, v.version, v.title, v.source, v.file_name, v.file_type, v.page_count
        FROM mall_ai.knowledge_version v JOIN mall_ai.knowledge_document d ON d.id = v.document_id
        WHERE d.published_version IS NOT NULL AND v.version <= d.published_version
          AND v.status = 'PUBLISHED' AND v.parse_status = 'READY' AND v.index_status = 'READY'
          AND v.effective_at <= NOW(3)
          AND NOT EXISTS (SELECT 1 FROM mall_ai.knowledge_version newer
            WHERE newer.document_id = v.document_id AND newer.version > v.version
              AND newer.version <= d.published_version AND newer.status = 'PUBLISHED'
              AND newer.parse_status = 'READY' AND newer.index_status = 'READY' AND newer.effective_at <= NOW(3))
        ORDER BY v.document_id LIMIT 2001
        """)
    List<KnowledgeManifestEntry> activeManifest();
}
