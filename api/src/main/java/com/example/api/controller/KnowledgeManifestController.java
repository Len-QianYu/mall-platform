package com.example.api.controller;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import com.example.api.service.KnowledgeService;
import com.example.api.utils.ResultTemplate;

@RestController
public class KnowledgeManifestController {
    private final KnowledgeService service;
    private final String token;
    public KnowledgeManifestController(KnowledgeService service, @Value("${ai.knowledge.service-token:}") String token) {
        this.service = service; this.token = token;
    }

    @GetMapping("/internal/ai/knowledge/manifest")
    public ResponseEntity<ResultTemplate> manifest(@RequestHeader(value="X-Knowledge-Token", required=false) String supplied) {
        if (token.isBlank()) return failure(503, "知识检索服务尚未配置");
        if (supplied == null || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), supplied.getBytes(StandardCharsets.UTF_8)))
            return failure(403, "无权访问知识检索服务");
        return ResponseEntity.ok().header("Cache-Control", "private, no-store").body(service.publishedManifest());
    }
    private ResponseEntity<ResultTemplate> failure(int code, String message) {
        ResultTemplate result = new ResultTemplate(); result.setStatus(false);
        return ResponseEntity.status(code).body(result.putPayload("message", message));
    }
}
