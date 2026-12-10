package com.example.api.service;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import com.example.api.dto.ToolControlConfig;

@Service
public class ToolControlService {
    private final URI endpoint;
    private final String token;
    private final Duration timeout;
    private final JsonMapper json;
    // Uvicorn does not support h2c upgrades with POST bodies; use HTTP/1.1 for tool configuration.
    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofSeconds(3)).build();

    public ToolControlService(JsonMapper json, @Value("${ai.models.python-base-url}") URI baseUrl,
        @Value("${ai.models.service-token:}") String token, @Value("${ai.models.timeout:5s}") Duration timeout,
        @Value("${ai.knowledge.service-token:}") String knowledgeToken) {
        this.json = json;
        this.endpoint = URI.create(baseUrl.toString().replaceAll("/$", "") + "/internal/tools/config");
        this.token = token.isBlank() ? knowledgeToken : token;
        this.timeout = timeout;
        if (timeout.isNegative() || timeout.isZero() || timeout.compareTo(Duration.ofSeconds(15)) > 0)
            throw new IllegalArgumentException("Tool control timeout must be within 15 seconds");
    }

    public ToolControlConfig config() { return exchange(null); }

    public ToolControlConfig update(ToolControlConfig.Update changes) {
        if (changes == null || !changes.isValid())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择有效的工具开关");
        var body = new LinkedHashMap<String, Object>();
        if (changes.enabled() != null) body.put("enabled", changes.enabled());
        if (changes.tools() != null && !changes.tools().isEmpty()) body.put("tools", changes.tools());
        return exchange(json.writeValueAsString(body));
    }

    private ToolControlConfig exchange(String body) {
        if (token.isBlank()) throw unavailable("工具管理服务未配置，请设置双方一致的服务凭据");
        try {
            var builder = HttpRequest.newBuilder(endpoint).timeout(timeout)
                .header("X-Model-Status-Token", token).header("Accept", "application/json");
            HttpRequest request = body == null ? builder.GET().build()
                : builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200 || response.body().length() > 16384)
                throw unavailable("工具管理服务暂不可用，请检查 Python 服务与服务凭据后重试");
            var tree = json.readTree(response.body());
            if (!tree.path("enabled").isBoolean() || !tree.path("tools").isArray()
                || tree.path("tools").size() != ToolControlConfig.TOOL_NAMES.size())
                throw unavailable("工具管理服务返回格式无效，请稍后重试");
            var names = new HashSet<String>();
            for (var tool : tree.path("tools")) {
                if (!tool.path("name").isTextual() || !names.add(tool.path("name").asString())
                    || !tool.path("label").isTextual() || !tool.path("description").isTextual()
                    || !tool.path("enabled").isBoolean() || !tool.path("effectiveEnabled").isBoolean()
                    || tool.path("effectiveEnabled").asBoolean() != (tree.path("enabled").asBoolean() && tool.path("enabled").asBoolean()))
                    throw unavailable("工具管理服务返回格式无效，请稍后重试");
            }
            if (!names.equals(ToolControlConfig.TOOL_NAMES))
                throw unavailable("工具管理服务返回格式无效，请稍后重试");
            return json.readValue(response.body(), ToolControlConfig.class);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw unavailable("工具配置请求已中断，请刷新后重试");
        } catch (java.io.IOException | tools.jackson.core.JacksonException error) {
            throw unavailable("工具管理服务暂不可用，请刷新后重试");
        }
    }

    private static ResponseStatusException unavailable(String message) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, message);
    }
}
