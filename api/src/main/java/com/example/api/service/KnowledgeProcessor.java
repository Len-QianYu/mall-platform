package com.example.api.service;

import java.util.List;
import com.example.api.entity.KnowledgeVersionEntity;
import com.example.api.entity.KnowledgeChunkEntity;

public interface KnowledgeProcessor {
    record Parsed(String text, Integer pageCount, List<KnowledgeChunkEntity> chunks, String analysisJson) {
        public Parsed(String text, Integer pageCount, List<KnowledgeChunkEntity> chunks) {
            this(text, pageCount, chunks, null);
        }
    }
    Parsed parse(KnowledgeVersionEntity version, byte[] content);
    void index(KnowledgeVersionEntity version, List<KnowledgeChunkEntity> chunks);
    void delete(long documentId);
    default byte[] renderRegion(byte[] content, int page, List<Double> bbox) {
        throw new UnsupportedOperationException("原文区域预览未接入");
    }
}
