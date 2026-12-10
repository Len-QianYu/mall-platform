package com.example.api.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import java.io.ByteArrayInputStream;
import java.time.*;
import java.util.*;
import org.apache.rocketmq.client.apis.consumer.PushConsumer;
import org.apache.rocketmq.client.apis.producer.Producer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import com.example.api.dto.KnowledgeRequests;
import com.example.api.entity.*;
import com.example.api.exception.TradeFailedException;
import com.example.api.mapper.*;
import com.example.api.task.*;

@SpringBootTest(properties={"seckill.expiry-enabled=false", "product-notification.delivery-enabled=false"})
@EnabledIfEnvironmentVariable(named="KNOWLEDGE_INTEGRATION_TESTS", matches="true")
@Transactional
class KnowledgePersistenceTests {
    @Autowired KnowledgeService service;
    @Autowired KnowledgeDocumentMapper documents;
    @Autowired KnowledgeVersionMapper versions;
    @Autowired KnowledgeChunkMapper chunks;
    @Autowired UserMapper users;
    @MockitoBean KnowledgeProcessor processor;
    @MockitoBean FileStorageService files;
    @MockitoBean Producer rocketMQProducer;
    @MockitoBean PushConsumer orderPayTimeoutConsumer;
    @MockitoBean OrderPayTimeoutScanTask orderPayTimeoutScanTask;
    @MockitoBean PaymentReconciliationTask paymentReconciliationTask;
    private int owner;
    private KnowledgeRequests.TextDraft draft(String text) { return new KnowledgeRequests.TextDraft("退款规则", "商城规则", text, 800, 120); }
    @BeforeEach void setup() {
        UserEntity user = new UserEntity(); user.setUsername("kb" + UUID.randomUUID().toString().replace("-", "").substring(0, 10));
        user.setPassword("test-only"); user.setRole("admin"); user.setStatus(1);
        user.setRegisteredAt(LocalDateTime.now()); user.setUpdatedAt(LocalDateTime.now()); users.insert(user); owner = user.getId();
        when(processor.parse(any(), any())).thenAnswer(call -> {
            KnowledgeVersionEntity v = call.getArgument(0);
            String text = new String((byte[])call.getArgument(1), java.nio.charset.StandardCharsets.UTF_8);
            KnowledgeChunkEntity c = new KnowledgeChunkEntity();
            c.setId("doc-" + v.getDocumentId() + "-v" + v.getVersion() + "-c1"); c.setDocumentId(v.getDocumentId());
            c.setVersion(v.getVersion()); c.setChunkIndex(1); c.setText(text); c.setCharStart(0); c.setCharEnd(text.length());
            return new KnowledgeProcessor.Parsed(text, null, List.of(c));
        });
    }
    @Test void newVersionAndFailedPublishingPreservePreviousActiveVersion() {
        var first = service.saveText(null, owner, draft("已支付且未发货可申请退款"));
        long id = first.version().getDocumentId();
        service.publish(id, 1, LocalDateTime.now().minusMinutes(1));
        assertEquals(1, documents.selectById(id).getPublishedVersion());
        var second = service.saveText(id, owner, draft("退款申请须管理员审核"));
        assertEquals(2, second.version().getVersion());
        doThrow(new TradeFailedException("embedding 服务暂不可用")).when(processor).index(any(), any());
        var failed = service.publish(id, 2, LocalDateTime.now());
        assertEquals("DRAFT", failed.getStatus()); assertEquals("FAILED", failed.getIndexStatus());
        assertEquals(1, documents.selectById(id).getPublishedVersion());
        assertEquals("PUBLISHED", service.require(id, 1).getStatus());
        doNothing().when(processor).index(any(), any());
        service.publish(id, 2, LocalDateTime.now().plusHours(1));
        assertEquals(1, service.detail(id, 2).getPayload().get("activeVersion"));
        service.disable(id);
        assertNull(service.detail(id, 2).getPayload().get("activeVersion"));
        assertEquals(1, service.require(id, 1).getChunkCount());
        assertFalse(((List<?>)service.chunkPage(id, 1, 1, 10).getPayload().get("chunks")).isEmpty());
    }
    @Test void parseFailureRetainsSourceAndRetryDoesNotDuplicateChunks() throws Exception {
        byte[] raw = "退款规则原文".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        when(files.storeKnowledge(any(), eq("txt"))).thenReturn("knowledge/00000000-0000-0000-0000-000000000000.txt");
        when(files.loadKnowledge(any())).thenAnswer(call -> Optional.of(new FileStorageService.StoredFile(
            new ByteArrayInputStream(raw), "text/plain", raw.length, "hash", Instant.now())));
        doThrow(new TradeFailedException("解析服务暂不可用")).when(processor).parse(any(), any());
        var saved = service.importFile(null, owner, "退款规则", "商城", 800, 120, "refund.txt", raw);
        var v = saved.version(); assertEquals("FAILED", v.getParseStatus());
        try (var file = service.original(v.getDocumentId(), 1)) { assertArrayEquals(raw, file.content().readAllBytes()); }
        KnowledgeChunkEntity c = new KnowledgeChunkEntity(); c.setId("doc-"+v.getDocumentId()+"-v1-c1");
        c.setDocumentId(v.getDocumentId()); c.setVersion(1); c.setChunkIndex(1); c.setText("退款规则原文"); c.setCharStart(0); c.setCharEnd(6);
        doReturn(new KnowledgeProcessor.Parsed("退款规则原文", null, List.of(c))).when(processor).parse(any(), any());
        assertEquals("READY", service.parse(v.getDocumentId(), 1).getParseStatus());
        service.parse(v.getDocumentId(), 1);
        assertEquals(1, chunks.selectCount(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<KnowledgeChunkEntity>().eq("document_id", v.getDocumentId())));
        assertTrue(service.importFile(null, owner, "另一标题", "商城", 800, 120, "another.txt", raw).reused());
    }
    @Test void newerPublishedVersionCannotBeReplacedByOlderDraft() {
        long id = service.saveText(null, owner, draft("原规则")).version().getDocumentId();
        service.saveText(id, owner, draft("新规则")); service.publish(id, 2, LocalDateTime.now());
        assertThrows(TradeFailedException.class, () -> service.publish(id, 1, LocalDateTime.now()));
        assertEquals(2, documents.selectById(id).getPublishedVersion());
    }

    @Test void mineIncludesOwnEarlierUploadsWhenAnotherAdminCreatesLatestVersion() {
        long id = service.saveText(null, owner, draft("原文")).version().getDocumentId();
        UserEntity other = new UserEntity(); other.setUsername("kb"+UUID.randomUUID().toString().replace("-", "").substring(0, 10));
        other.setPassword("test-only"); other.setRole("admin"); other.setRegisteredAt(LocalDateTime.now()); users.insert(other);
        service.saveText(id, other.getId(), draft("修订内容"));
        var mine = service.list(owner, null, null, null, null, null, 1, 10);
        List<?> found = (List<?>)mine.getPayload().get("documents");
        assertEquals(1, found.size()); assertEquals(2, ((KnowledgeVersionEntity)found.getFirst()).getVersion());
        assertEquals(other.getUsername(), ((KnowledgeVersionEntity)found.getFirst()).getCreatedByUsername());
    }

    @Test void pdfAnalysisAndChunkRegionsRoundTripWithoutChangingOriginalFile() throws Exception {
        byte[] pdf = "%PDF-1.7\nfixture".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String path = "knowledge/" + UUID.randomUUID() + ".pdf";
        when(files.storeKnowledge(any(), eq("pdf"))).thenReturn(path);
        when(files.loadKnowledge(path)).thenAnswer(ignored -> Optional.of(new FileStorageService.StoredFile(
            new ByteArrayInputStream(pdf), "application/pdf", pdf.length, "hash", Instant.EPOCH)));
        String metadata = "{\"chunkType\":\"table\",\"regions\":[{\"page\":1,\"bbox\":[0.1,0.2,0.8,0.6]}]}";
        String analysis = "{\"schemaVersion\":1,\"blocks\":[{\"type\":\"table\",\"headers\":[\"价格\"],\"rows\":[[\"20\"]]}]}";
        doAnswer(call -> {
            KnowledgeVersionEntity v = call.getArgument(0);
            var c = new KnowledgeChunkEntity(); c.setDocumentId(v.getDocumentId()); c.setVersion(v.getVersion());
            c.setId("doc-" + v.getDocumentId() + "-v" + v.getVersion() + "-c1"); c.setChunkIndex(1);
            c.setText("价格：20"); c.setPageStart(1); c.setPageEnd(1); c.setMetadataJson(metadata);
            return new KnowledgeProcessor.Parsed("价格：20", 1, List.of(c), analysis);
        }).when(processor).parse(any(), any());
        var saved = service.importFile(null, owner, "规格表", "本地文件", 800, 120, "specification.pdf", pdf).version();
        assertEquals("READY", saved.getParseStatus());
        assertEquals(analysis, service.require(saved.getDocumentId(), 1).getAnalysisJson());
        assertEquals(metadata, chunks.selectById("doc-" + saved.getDocumentId() + "-v1-c1").getMetadataJson());
        try (var original = service.original(saved.getDocumentId(), 1)) {
            assertArrayEquals(pdf, original.content().readAllBytes());
        }
    }

    @Test void manifestExcludesDraftsFailedIndexesFutureVersionsAndDisabledDocuments() {
        long id = service.saveText(null, owner, draft("已生效规则")).version().getDocumentId();
        service.publish(id, 1, LocalDateTime.now().minusHours(1));
        long draftId = service.saveText(null, owner, draft("仅草稿规则")).version().getDocumentId();
        service.saveText(id, owner, draft("未来规则"));
        service.publish(id, 2, LocalDateTime.now().plusHours(1));
        var current = versions.activeManifest().stream().filter(v -> v.documentId().equals(id)).toList();
        assertEquals(1, current.size()); assertEquals(1, current.getFirst().version());
        assertTrue(versions.activeManifest().stream().noneMatch(v -> v.documentId().equals(draftId)));
        KnowledgeVersionEntity future = service.require(id, 2); future.setEffectiveAt(LocalDateTime.now().minusMinutes(1));
        versions.updateById(future);
        assertEquals(2, versions.activeManifest().stream().filter(v -> v.documentId().equals(id)).findFirst().orElseThrow().version());
        service.disable(id);
        assertTrue(versions.activeManifest().stream().noneMatch(v -> v.documentId().equals(id)));
    }
}
