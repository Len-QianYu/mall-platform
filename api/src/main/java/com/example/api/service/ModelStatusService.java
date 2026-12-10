package com.example.api.service;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import com.example.api.dto.ModelStatus;

@Service
public class ModelStatusService {
    private final URI baseUrl;
    private final String token;
    private final Duration timeout;
    private final JsonMapper json;
    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofSeconds(3)).build();

    public ModelStatusService(JsonMapper json, @Value("${ai.models.python-base-url}") URI baseUrl,
        @Value("${ai.models.service-token:}") String token, @Value("${ai.models.timeout:5s}") Duration timeout,
        @Value("${ai.knowledge.service-token:}") String knowledgeToken) {
        this.json = json; this.baseUrl = baseUrl; this.token = token.isBlank() ? knowledgeToken : token; this.timeout = timeout;
        if (timeout.isNegative() || timeout.isZero() || timeout.compareTo(Duration.ofSeconds(15)) > 0)
            throw new IllegalArgumentException("Model status timeout must be within 15 seconds");
    }

    public ModelStatus status() {
        if (token.isBlank()) throw unavailable("模型状态服务未配置，请设置双方一致的服务凭据");
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl.toString().replaceAll("/$", "") + "/internal/models/status"))
                .timeout(timeout).header("X-Model-Status-Token", token).header("Accept", "application/json").GET().build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200 || response.body().length() > 65536)
                throw unavailable("模型状态服务暂不可用，请检查 Python 服务与服务凭据后重试");
            // Jackson records form an allowlist; unknown upstream fields never reach the browser.
            var tree = json.readTree(response.body());
            if (!tree.path("providers").isArray() || tree.path("providers").size() != 2
                || !tree.path("activeProvider").isTextual() || !tree.path("recentSwitches").isArray())
                throw unavailable("模型状态服务返回格式无效，请稍后重试");
            return json.readValue(response.body(), ModelStatus.class);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt(); throw unavailable("模型状态查询已中断，请重试");
        } catch (java.io.IOException | tools.jackson.core.JacksonException error) {
            throw unavailable("模型状态服务暂不可用，请稍后重试");
        }
    }

    private static ResponseStatusException unavailable(String message) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, message);
    }
}
