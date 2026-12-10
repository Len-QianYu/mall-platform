package com.example.api.service;

import static org.junit.jupiter.api.Assertions.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.json.JsonMapper;
import com.example.api.dto.ObservabilityConfig;

class ObservabilityServiceTests {
    HttpServer server;
    ObservabilityService service;
    String response = "{\"tracingEnabled\":false,\"prechangeEvaluationEnabled\":false}";
    String receivedToken, receivedMethod, receivedBody, receivedUpgrade;
    int responseCode = 200;
    JsonMapper json = JsonMapper.builder().build();

    @BeforeEach void setup() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/observability/config", exchange -> {
            receivedToken = exchange.getRequestHeaders().getFirst("X-Model-Status-Token");
            receivedMethod = exchange.getRequestMethod();
            receivedUpgrade = exchange.getRequestHeaders().getFirst("Upgrade");
            receivedBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(responseCode, body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
        });
        server.start();
        service = new ObservabilityService(json, URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
            "", Duration.ofSeconds(2), "shared-test-token");
    }

    @AfterEach void cleanup() { server.stop(0); }

    @Test void readsOnlyPublicFlagsAndKeepsServiceTokenInBackend() {
        response = "{\"tracingEnabled\":false,\"prechangeEvaluationEnabled\":true,\"secret\":\"PRIVATE_SECRET\"}";
        assertEquals(new ObservabilityConfig(false, true), service.config());
        assertEquals("shared-test-token", receivedToken);
        assertEquals("GET", receivedMethod);
        assertFalse(json.writeValueAsString(service.config()).contains("PRIVATE_SECRET"));
    }

    @Test void sendsIndependentPartialUpdatesWithoutHttp2Upgrade() {
        service.update(new ObservabilityConfig.Update(true, null));
        assertEquals("{\"tracingEnabled\":true}", receivedBody);
        assertEquals("POST", receivedMethod);
        assertNull(receivedUpgrade);
        service.update(new ObservabilityConfig.Update(null, false));
        assertEquals("{\"prechangeEvaluationEnabled\":false}", receivedBody);
    }

    @Test void rejectsMalformedAndFailedUpstreamResponses() {
        for (String body : List.of("private error", "{}", "{\"tracingEnabled\":\"false\",\"prechangeEvaluationEnabled\":false}")) {
            response = body;
            var error = assertThrows(ResponseStatusException.class, service::config);
            assertEquals(503, error.getStatusCode().value());
            assertFalse(error.getReason().contains("private error"));
        }
        responseCode = 403;
        assertEquals(503, assertThrows(ResponseStatusException.class, service::config).getStatusCode().value());
    }

    @Test void missingCredentialsAndEmptyUpdateNeverContactPython() {
        assertThrows(ResponseStatusException.class, () -> service.update(new ObservabilityConfig.Update(null, null)));
        assertNull(receivedMethod);
        service = new ObservabilityService(json, URI.create("http://127.0.0.1:" + server.getAddress().getPort()), "", Duration.ofSeconds(2), "");
        assertThrows(ResponseStatusException.class, service::config);
        assertNull(receivedMethod);
    }
}
