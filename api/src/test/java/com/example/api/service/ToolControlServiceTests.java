package com.example.api.service;

import static org.junit.jupiter.api.Assertions.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.json.JsonMapper;
import com.example.api.dto.ToolControlConfig;

class ToolControlServiceTests {
    HttpServer server;
    ToolControlService service;
    JsonMapper json = JsonMapper.builder().build();
    String receivedToken;
    String receivedMethod;
    String receivedBody;
    String receivedUpgrade;
    String response;
    int responseCode = 200;

    @BeforeEach void setup() throws Exception {
        response = json.writeValueAsString(new ToolControlConfig(true, ToolControlConfig.TOOL_NAMES.stream()
            .map(name -> new ToolControlConfig.Tool(name, "工具", "工具说明", true, true)).toList()));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/internal/tools/config", exchange -> {
            receivedToken = exchange.getRequestHeaders().getFirst("X-Model-Status-Token");
            receivedMethod = exchange.getRequestMethod();
            receivedBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            receivedUpgrade = exchange.getRequestHeaders().getFirst("Upgrade");
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(responseCode,body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
        });
        server.start();
        service = new ToolControlService(json,URI.create("http://127.0.0.1:"+server.getAddress().getPort()),
            "",Duration.ofSeconds(2),"shared-test-token");
    }

    @AfterEach void cleanup() { server.stop(0); }

    @Test void readUsesInternalTokenAndPublicFieldsOnly() {
        response = response.substring(0, response.length()-1) + ",\"api_key\":\"PRIVATE_SECRET\"}";
        assertEquals(7, service.config().tools().size());
        assertEquals("shared-test-token",receivedToken);
        assertEquals("GET", receivedMethod);
        assertFalse(json.writeValueAsString(service.config()).contains("PRIVATE_SECRET"));
    }

    @Test void updatesSendOnlyChangedSwitches() {
        service.update(new ToolControlConfig.Update(null, Map.of("search_products", false)));
        assertEquals("POST",receivedMethod);
        assertEquals("{\"tools\":{\"search_products\":false}}",receivedBody);
        service.update(new ToolControlConfig.Update(false, null));
        assertEquals("{\"enabled\":false}",receivedBody);
    }

    @Test void writesDoNotNegotiateUnsupportedCleartextHttp2() {
        service.update(new ToolControlConfig.Update(false, null));
        assertNull(receivedUpgrade, "Python tool configuration writes must not request an h2c upgrade");
    }

    @Test void invalidUpstreamCannotAppearAsValidConfiguration() {
        String valid = response;
        for (String body : List.of("private server error", "{}", valid.replace("search_products", "arbitrary_http"),
            valid.replace("\"enabled\":true", "\"enabled\":\"true\""),
            valid.replace("\"effectiveEnabled\":true", "\"effectiveEnabled\":false"))) {
            response = body;
            var error = assertThrows(ResponseStatusException.class,service::config);
            assertEquals(503,error.getStatusCode().value());
            assertFalse(error.getReason().contains("private"));
        }
        responseCode = 403;
        assertEquals(503,assertThrows(ResponseStatusException.class,service::config).getStatusCode().value());
    }

    @Test void missingCredentialsNeverSendRequest() {
        service = new ToolControlService(json, URI.create("http://127.0.0.1:"+server.getAddress().getPort()), "", Duration.ofSeconds(2), "");
        assertThrows(ResponseStatusException.class, service::config);
        assertNull(receivedMethod);
    }
}
