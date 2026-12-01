package com.example.api.dto;

// 供 Python 确认可检索的公开规则版本，不包含上传人、原文件路径或草稿内容。
public record KnowledgeManifestEntry(Long documentId, Integer version, String title, String source,
    String fileName, String fileType, Integer pageCount) {}
