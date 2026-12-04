package com.example.api.service;

import java.util.List;
import com.example.api.entity.KnowledgeVersionEntity;
import com.example.api.entity.KnowledgeChunkEntity;

public interface KnowledgeProcessor {
    record Parsed(String text, Integer pageCount, List<KnowledgeChunkEntity> chunks) {}
    Parsed parse(KnowledgeVersionEntity version, byte[] content);
    void index(KnowledgeVersionEntity version, List<KnowledgeChunkEntity> chunks);
}
