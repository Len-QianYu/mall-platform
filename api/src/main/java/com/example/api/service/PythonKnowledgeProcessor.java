package com.example.api.service;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;
import com.example.api.entity.*;
import com.example.api.exception.TradeFailedException;

@Service
public class PythonKnowledgeProcessor implements KnowledgeProcessor {
    private final URI baseUrl;
    private final String token;
    private final Duration timeout;
    private final JsonMapper json;
    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofSeconds(5)).build();
    public PythonKnowledgeProcessor(JsonMapper json, @Value("${ai.knowledge.python-base-url}") URI baseUrl,
        @Value("${ai.knowledge.service-token:}") String token, @Value("${ai.knowledge.timeout:90s}") Duration timeout) {
        this.json = json; this.baseUrl = baseUrl; this.token = token; this.timeout = timeout;
        if (timeout.isNegative() || timeout.isZero() || timeout.compareTo(Duration.ofMinutes(3)) > 0)
            throw new IllegalArgumentException("Knowledge timeout must be within 3 minutes");
    }

    @Override
    public Parsed parse(KnowledgeVersionEntity version, byte[] content) {
        Map<String, Object> request = new HashMap<>();
        request.put("documentId", version.getDocumentId()); request.put("version", version.getVersion());
        request.put("fileType", version.getFileType()); request.put("content", Base64.getEncoder().encodeToString(content));
        request.put("chunkSize", version.getChunkSize()); request.put("chunkOverlap", version.getChunkOverlap());
        return json.readValue(call("parse", request), Parsed.class);
    }

    @Override
    public void index(KnowledgeVersionEntity version, List<KnowledgeChunkEntity> chunks) {
        String response = call("index", Map.of("documentId", version.getDocumentId(), "version", version.getVersion(),
            "title", version.getTitle(), "source", version.getSource(), "fileName", version.getFileName(), "chunks", chunks));
        var result = json.readTree(response);
        if (!"READY".equals(result.path("status").asText()) || result.path("chunkCount").asInt() != chunks.size())
            throw new TradeFailedException("索引服务未确认全部切片就绪，请重试发布");
    }

    @Override
    public void delete(long documentId) {
        var result = json.readTree(call("delete", Map.of("documentId", documentId)));
        if (!"DELETED".equals(result.path("status").asText()) || result.path("documentId").asLong() != documentId)
            throw new TradeFailedException("索引服务未确认知识删除完成，请重试删除");
    }

    @Override public byte[] renderRegion(byte[] content, int page, List<Double> bbox) {
        var result = json.readTree(call("region", Map.of("content", Base64.getEncoder().encodeToString(content),
            "page", page, "bbox", bbox)));
        if (!"image/png".equals(result.path("contentType").asText()))
            throw new TradeFailedException("原文区域格式无效");
        byte[] image;
        try { image = Base64.getDecoder().decode(result.path("content").asText()); }
        catch (IllegalArgumentException error) { throw new TradeFailedException("原文区域内容无效"); }
        byte[] signature = {(byte)137,80,78,71,13,10,26,10};
        if (image.length < 8 || image.length > 5 * 1024 * 1024 || !Arrays.equals(signature, Arrays.copyOf(image, 8)))
            throw new TradeFailedException("原文区域内容无效");
        return image;
    }

    private String call(String action, Object body) {
        if (token.isBlank()) throw new TradeFailedException("知识处理服务未配置，请设置双方一致的 KNOWLEDGE_SERVICE_TOKEN 后重试");
        try {
            String url = baseUrl.toString().replaceAll("/$", "") + "/internal/knowledge/" + action;
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(timeout)
                .header("Content-Type", "application/json").header("X-Knowledge-Token", token)
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200) return response.body();
            if (response.statusCode() == 400 || response.statusCode() == 503) {
                String reason = json.readTree(response.body()).path("detail").asText();
                if (!reason.isBlank() && reason.length() <= 1000) throw new TradeFailedException(reason);
            }
            throw new TradeFailedException("知识处理失败，请检查 Python 服务配置后重试");
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt(); throw new TradeFailedException("知识处理已中断，请查看状态后重试");
        } catch (java.io.IOException error) {
            throw new TradeFailedException("知识处理服务暂不可用或超时，请稍后重试");
        }
    }
}
