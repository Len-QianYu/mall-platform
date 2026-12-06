package com.example.api.service;

import static org.junit.jupiter.api.Assertions.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.json.JsonMapper;

class ModelStatusServiceTests {
    HttpServer server;
    ModelStatusService service;
    String receivedToken;
    String receivedUpgrade;
    String response = """
        {"preferredProvider":"deepseek","preferredModel":"deepseek-chat","activeProvider":"modelscope",
         "activeModel":"Qwen/Qwen3.5-27B","fallbackReason":"INSUFFICIENT_BALANCE","probing":false,"fallbackUses":1,"providers":[
          {"id":"deepseek","model":"deepseek-chat","state":"unavailable","configured":true,"attempts":1,"successes":0,"failures":1,"api_key":"PRIVATE_SECRET"},
          {"id":"modelscope","model":"Qwen/Qwen3.5-27B","state":"available","configured":true,"attempts":1,"successes":1,"failures":0}],
         "recentSwitches":[],"token":"PRIVATE_SECRET"}
        """;
    int responseCode = 200;
    @BeforeEach void setup() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/internal/models/status", exchange -> {
            receivedToken = exchange.getRequestHeaders().getFirst("X-Model-Status-Token");
            receivedUpgrade = exchange.getRequestHeaders().getFirst("Upgrade");
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(responseCode,body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
        });
        server.start();
        service = new ModelStatusService(JsonMapper.builder().build(),URI.create("http://127.0.0.1:"+server.getAddress().getPort()),
            "",Duration.ofSeconds(2),"shared-test-token");
    }
    @AfterEach void cleanup() { server.stop(0); }
    @Test void usesInternalTokenAndOnlyReturnsPublicStatusFields() {
        var status = service.status();
        assertEquals("shared-test-token",receivedToken);
        assertNull(receivedUpgrade, "Python model status requests must use HTTP/1.1 without h2c upgrades");
        assertEquals("modelscope",status.activeProvider());
        assertEquals("INSUFFICIENT_BALANCE",status.fallbackReason());
        assertFalse(JsonMapper.builder().build().writeValueAsString(status).contains("PRIVATE_SECRET"));
    }
    @Test void malformedAndFailedUpstreamResponsesAreSanitized() {
        for (String body : new String[]{"private server error","{\"activeProvider\":\"modelscope\"}"}) {
            response = body;
            var error = assertThrows(ResponseStatusException.class,service::status);
            assertEquals(503,error.getStatusCode().value()); assertFalse(error.getReason().contains("private"));
        }
        responseCode = 403;
        assertEquals(503,assertThrows(ResponseStatusException.class,service::status).getStatusCode().value());
    }
}
