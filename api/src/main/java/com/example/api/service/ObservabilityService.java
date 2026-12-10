package com.example.api.service;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.LinkedHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import com.example.api.dto.ObservabilityConfig;

@Service
public class ObservabilityService {
    private final URI endpoint;
    private final String token;
    private final Duration timeout;
    private final JsonMapper json;
    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofSeconds(3)).build();

    public ObservabilityService(JsonMapper json, @Value("${ai.models.python-base-url}") URI baseUrl,
        @Value("${ai.models.service-token:}") String token, @Value("${ai.models.timeout:5s}") Duration timeout,
        @Value("${ai.knowledge.service-token:}") String knowledgeToken) {
        this.json = json;
        this.endpoint = URI.create(baseUrl.toString().replaceAll("/$", "") + "/internal/observability/config");
        this.token = token.isBlank() ? knowledgeToken : token;
        this.timeout = timeout;
        if (timeout.isNegative() || timeout.isZero() || timeout.compareTo(Duration.ofSeconds(15)) > 0)
            throw new IllegalArgumentException("Observability timeout must be within 15 seconds");
    }

    public ObservabilityConfig config() { return exchange(null); }

    public ObservabilityConfig update(ObservabilityConfig.Update changes) {
        if (changes == null || !changes.isValid())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择要修改的可观测性开关");
        var body = new LinkedHashMap<String, Object>();
        if (changes.tracingEnabled() != null) body.put("tracingEnabled", changes.tracingEnabled());
        if (changes.prechangeEvaluationEnabled() != null) body.put("prechangeEvaluationEnabled", changes.prechangeEvaluationEnabled());
        return exchange(json.writeValueAsString(body));
    }

    private ObservabilityConfig exchange(String body) {
        if (token.isBlank()) throw unavailable("可观测性服务未配置，请设置双方一致的服务凭据");
        try {
            var builder = HttpRequest.newBuilder(endpoint).timeout(timeout)
                .header("X-Model-Status-Token", token).header("Accept", "application/json");
            var request = body == null ? builder.GET().build()
                : builder.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200 || response.body().length() > 4096)
                throw unavailable("可观测性服务暂不可用，请刷新后重试");
            var tree = json.readTree(response.body());
            if (!tree.path("tracingEnabled").isBoolean() || !tree.path("prechangeEvaluationEnabled").isBoolean())
                throw unavailable("可观测性服务返回格式无效，请稍后重试");
            return json.readValue(response.body(), ObservabilityConfig.class);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw unavailable("可观测性请求已中断，请刷新后重试");
        } catch (java.io.IOException | tools.jackson.core.JacksonException error) {
            throw unavailable("可观测性服务暂不可用，请刷新后重试");
        }
    }

    private static ResponseStatusException unavailable(String message) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, message);
    }
}
