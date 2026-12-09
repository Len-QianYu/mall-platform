package com.example.api.service;

import static org.junit.jupiter.api.Assertions.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.*;
import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.json.JsonMapper;
import com.example.api.entity.*;
import com.example.api.exception.TradeFailedException;

class PythonKnowledgeProcessorTests {
    private HttpServer server;
    private PythonKnowledgeProcessor processor;
    private String receivedToken;
    private String receivedBody;
    private String receivedUpgrade;
    private String receivedPath;
    private int responseCode = 200;
    private String response;
    @BeforeEach void setup() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/internal/knowledge/", exchange -> {
            receivedPath = exchange.getRequestURI().getPath();
            receivedToken = exchange.getRequestHeaders().getFirst("X-Knowledge-Token");
            receivedBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            receivedUpgrade = exchange.getRequestHeaders().getFirst("Upgrade");
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(responseCode, body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
        });
        server.start();
        processor = new PythonKnowledgeProcessor(JsonMapper.builder().build(),
            URI.create("http://127.0.0.1:" + server.getAddress().getPort()), "internal-test-token", Duration.ofSeconds(5));
    }
    @AfterEach void cleanup() { server.stop(0); }
    private KnowledgeVersionEntity version() {
        var v = new KnowledgeVersionEntity(); v.setDocumentId(7L); v.setVersion(2); v.setFileType("TXT");
        v.setChunkSize(800); v.setChunkOverlap(120); v.setTitle("退款规则"); v.setSource("商城"); v.setFileName("rules.txt"); return v;
    }
    @Test void sendsRawFileAndTrustedMetadataAndReadsPythonChunkContract() {
        response = """
            {"text":"退款须审核","pageCount":null,"chunks":[{"id":"doc-7-v2-c1","documentId":7,"version":2,
              "chunkIndex":1,"text":"退款须审核","pageStart":null,"pageEnd":null,"charStart":0,"charEnd":5}]}
            """;
        byte[] content = "退款须审核".getBytes(StandardCharsets.UTF_8);
        var parsed = processor.parse(version(), content);
        assertEquals("internal-test-token", receivedToken);
        assertNull(receivedUpgrade, "Python knowledge writes must use HTTP/1.1 without h2c upgrades");
        assertArrayEquals(content, Base64.getDecoder().decode(JsonMapper.builder().build().readTree(receivedBody).path("content").asText()));
        assertEquals(7L, parsed.chunks().getFirst().getDocumentId());
        assertEquals("doc-7-v2-c1", parsed.chunks().getFirst().getId());
    }
    @Test void requiresCompleteIndexAcknowledgement() {
        response = "{\"status\":\"FAILED\",\"chunkCount\":1}";
        var c = new KnowledgeChunkEntity(); c.setId("doc-7-v2-c1"); c.setDocumentId(7L); c.setVersion(2);
        c.setChunkIndex(1); c.setText("退款须审核");
        assertThrows(TradeFailedException.class, () -> processor.index(version(), List.of(c)));
        response = "{\"status\":\"READY\",\"chunkCount\":0}";
        assertThrows(TradeFailedException.class, () -> processor.index(version(), List.of(c)));
        response = "{\"status\":\"READY\",\"chunkCount\":1}";
        assertDoesNotThrow(() -> processor.index(version(), List.of(c)));
    }
    @Test void rendersOnlyTheRequestedSavedRegionAndValidatesThePngResponse() {
        byte[] png = {(byte)137,80,78,71,13,10,26,10,0};
        response = "{\"contentType\":\"image/png\",\"content\":\"" + Base64.getEncoder().encodeToString(png) + "\"}";
        assertArrayEquals(png, processor.renderRegion(new byte[]{1,2,3}, 2, List.of(.1,.2,.8,.6)));
        var body = JsonMapper.builder().build().readTree(receivedBody);
        assertEquals(2, body.path("page").asInt()); assertEquals(4, body.path("bbox").size());
        assertEquals("internal-test-token", receivedToken); assertNull(receivedUpgrade);
        response = "{\"contentType\":\"image/png\",\"content\":\"YmFk\"}";
        assertThrows(TradeFailedException.class, () -> processor.renderRegion(new byte[]{1}, 1, List.of(.1,.2,.8,.6)));
    }
    @Test void returnsControlledFailureReasonAndDoesNotExposeServerErrors() {
        responseCode = 503; response = "{\"detail\":\"尚未配置 embedding 服务\"}";
        var error = assertThrows(TradeFailedException.class, () -> processor.parse(version(), new byte[]{1}));
        assertEquals("尚未配置 embedding 服务", error.getMessage());
        responseCode = 500; response = "private backend details";
        error = assertThrows(TradeFailedException.class, () -> processor.parse(version(), new byte[]{1}));
        assertFalse(error.getMessage().contains("private"));
    }

    @Test void deletesOnlyTheTrustedDocumentAndRequiresMatchingAcknowledgement() {
        response = "{\"status\":\"DELETED\",\"documentId\":7}";
        assertDoesNotThrow(() -> processor.delete(7));
        assertEquals("/internal/knowledge/delete", receivedPath);
        assertEquals("internal-test-token", receivedToken);
        assertEquals(7, JsonMapper.builder().build().readTree(receivedBody).path("documentId").asInt());
        assertNull(receivedUpgrade);
        response = "{\"status\":\"DELETED\",\"documentId\":8}";
        assertThrows(TradeFailedException.class, () -> processor.delete(7));
        response = "{\"status\":\"FAILED\",\"documentId\":7}";
        assertThrows(TradeFailedException.class, () -> processor.delete(7));
    }
}
