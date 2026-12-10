package com.example.api.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.*;

import org.apache.rocketmq.client.apis.consumer.PushConsumer;
import org.apache.rocketmq.client.apis.producer.Producer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.example.api.dto.KnowledgeRequests;
import com.example.api.entity.*;
import com.example.api.exception.TradeFailedException;
import com.example.api.mapper.*;
import com.example.api.task.OrderPayTimeoutScanTask;
import com.example.api.task.PaymentReconciliationTask;

@SpringBootTest(properties={"rustfs.endpoint=http://127.0.0.1:1", "alipay.enabled=false",
    "seckill.expiry-enabled=false", "product-notification.delivery-enabled=false"})
class KnowledgeDeletionPersistenceTests {
    @Autowired private KnowledgeService service;
    @Autowired private KnowledgeDocumentMapper documents;
    @Autowired private KnowledgeVersionMapper versions;
    @Autowired private KnowledgeChunkMapper chunks;
    @Autowired private UserMapper users;
    @MockitoBean private KnowledgeProcessor processor;
    @MockitoBean private FileStorageService files;
    @MockitoBean private Producer producer;
    @MockitoBean private PushConsumer consumer;
    @MockitoBean private OrderPayTimeoutScanTask timeoutScan;
    @MockitoBean private PaymentReconciliationTask reconciliation;
    private Integer owner;
    private final Set<Long> createdDocuments = new HashSet<>();
    private final Map<String, byte[]> stored = new HashMap<>();

    @BeforeEach
    void setup() throws Exception {
        UserEntity user = new UserEntity();
        user.setUsername("kbdel" + UUID.randomUUID().toString().replace("-", "").substring(0, 10));
        user.setPassword("test-only"); user.setRole("admin"); user.setStatus(1);
        user.setRegisteredAt(LocalDateTime.now()); user.setUpdatedAt(LocalDateTime.now());
        users.insert(user); owner = user.getId();
        when(files.storeKnowledge(any(), anyString())).thenAnswer(call -> {
            String path = "knowledge/" + UUID.randomUUID() + "." + call.getArgument(1);
            stored.put(path, call.getArgument(0)); return path;
        });
        when(files.loadKnowledge(anyString())).thenAnswer(call -> {
            byte[] content = stored.get(call.getArgument(0));
            return Optional.of(new FileStorageService.StoredFile(new ByteArrayInputStream(content),
                "text/plain", content.length, "test-hash", Instant.EPOCH));
        });
        when(processor.parse(any(), any())).thenAnswer(call -> {
            KnowledgeVersionEntity version = call.getArgument(0);
            String text = new String((byte[]) call.getArgument(1), StandardCharsets.UTF_8);
            KnowledgeChunkEntity chunk = new KnowledgeChunkEntity();
            chunk.setId("doc-" + version.getDocumentId() + "-v" + version.getVersion() + "-c1");
            chunk.setDocumentId(version.getDocumentId()); chunk.setVersion(version.getVersion());
            chunk.setChunkIndex(1); chunk.setText(text); chunk.setCharStart(0); chunk.setCharEnd(text.length());
            return new KnowledgeProcessor.Parsed(text, null, List.of(chunk));
        });
    }

    @AfterEach
    void cleanup() {
        for (Long id : createdDocuments) {
            chunks.delete(new QueryWrapper<KnowledgeChunkEntity>().eq("document_id", id));
            versions.delete(new QueryWrapper<KnowledgeVersionEntity>().eq("document_id", id));
            documents.deleteById(id);
        }
        if (owner != null) users.deleteById(owner);
    }

    @Test
    void deletesAllVersionsFilesAndChunksAfterLeavingTheManifestAndKeepsOtherDocuments() throws Exception {
        KnowledgeVersionEntity first = file(null, "旧版退款规则");
        long id = first.getDocumentId();
        service.publish(id, 1, LocalDateTime.now().minusMinutes(1));
        KnowledgeVersionEntity second = file(id, "新版退款规则");
        service.publish(id, 2, LocalDateTime.now().minusMinutes(1));
        KnowledgeVersionEntity other = file(null, "物流规则");
        service.publish(other.getDocumentId(), 1, LocalDateTime.now().minusMinutes(1));
        doAnswer(call -> {
            assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
            assertNull(documents.selectById(id).getPublishedVersion());
            assertTrue(versions.activeManifest().stream().noneMatch(v -> v.documentId() == id));
            assertNotNull(versions.find(id, 1));
            return null;
        }).when(processor).delete(id);

        service.delete(id);

        assertNull(documents.selectById(id));
        assertEquals(0, versions.selectCount(new QueryWrapper<KnowledgeVersionEntity>().eq("document_id", id)));
        assertEquals(0, chunks.selectCount(new QueryWrapper<KnowledgeChunkEntity>().eq("document_id", id)));
        verify(files).deleteKnowledge(first.getObjectPath());
        verify(files).deleteKnowledge(second.getObjectPath());
        assertNotNull(documents.selectById(other.getDocumentId()));
        assertTrue(versions.activeManifest().stream().anyMatch(v -> v.documentId().equals(other.getDocumentId())));
        service.delete(id);
        verify(processor, times(1)).delete(id);
    }

    @Test
    void unindexedDraftsCanBeDeletedWithoutThePythonService() throws Exception {
        KnowledgeVersionEntity draft = file(null, "尚未发布的草稿");
        service.delete(draft.getDocumentId());
        verify(processor, never()).delete(anyLong());
        verify(files).deleteKnowledge(draft.getObjectPath());
        assertNull(documents.selectById(draft.getDocumentId()));
    }

    @Test
    void failedIndexCleanupKeepsRetryableRecordsAndPreventsEditingOrReusingTheDeletingDocument() throws Exception {
        KnowledgeVersionEntity original = file(null, "退款须管理员审核");
        long id = original.getDocumentId();
        service.publish(id, 1, LocalDateTime.now().minusMinutes(1));
        doThrow(new TradeFailedException("Chroma offline")).when(processor).delete(id);

        assertThrows(TradeFailedException.class, () -> service.delete(id));

        assertNull(documents.selectById(id).getPublishedVersion());
        KnowledgeVersionEntity pending = versions.find(id, 1);
        assertEquals("DISABLED", pending.getStatus());
        assertNotNull(pending.getOperationToken());
        assertNull(pending.getProcessingStartedAt());
        assertEquals("知识删除未完成，请重试删除", pending.getErrorMessage());
        verify(files, never()).deleteKnowledge(anyString());
        assertThrows(TradeFailedException.class, () -> service.saveText(id, owner,
            new KnowledgeRequests.TextDraft("新规则", "商城", "请核对新版规则", 800, 120)));
        assertThrows(TradeFailedException.class, () -> service.publish(id, 1, LocalDateTime.now()));
        assertThrows(TradeFailedException.class, () -> service.disable(id));
        KnowledgeVersionEntity replacement = file(null, "退款须管理员审核");
        assertNotEquals(id, replacement.getDocumentId());

        doNothing().when(processor).delete(id);
        service.delete(id);
        assertNull(documents.selectById(id));
        assertNotNull(documents.selectById(replacement.getDocumentId()));
        verify(files).deleteKnowledge(original.getObjectPath());
    }

    @Test
    void partialFileCleanupCanBeRetriedWithoutLosingThePaths() throws Exception {
        KnowledgeVersionEntity first = file(null, "退款旧原文");
        long id = first.getDocumentId();
        KnowledgeVersionEntity second = file(id, "退款新原文");
        doThrow(new IOException("RustFS offline")).when(files).deleteKnowledge(second.getObjectPath());

        assertThrows(IOException.class, () -> service.delete(id));

        assertNotNull(documents.selectById(id));
        assertEquals(first.getObjectPath(), versions.find(id, 1).getObjectPath());
        assertNotNull(versions.find(id, 2).getOperationToken());
        verify(files).deleteKnowledge(first.getObjectPath());
        doNothing().when(files).deleteKnowledge(second.getObjectPath());
        service.delete(id);
        assertNull(documents.selectById(id));
        verify(files, times(2)).deleteKnowledge(first.getObjectPath());
        verify(processor, never()).delete(anyLong());
    }

    @Test
    void activeParsingAndConcurrentDeletionAreRejectedButInterruptedDeletionCanResume() throws Exception {
        KnowledgeVersionEntity draft = file(null, "订单物流规则");
        long id = draft.getDocumentId();
        draft.setOperationToken(UUID.randomUUID().toString());
        draft.setProcessingStartedAt(LocalDateTime.now()); draft.setParseStatus("PROCESSING");
        versions.updateById(draft);
        assertThrows(TradeFailedException.class, () -> service.delete(id));
        verify(files, never()).deleteKnowledge(anyString());
        draft.setStatus("DISABLED"); versions.updateById(draft);
        assertThrows(TradeFailedException.class, () -> service.delete(id));
        draft.setProcessingStartedAt(LocalDateTime.now().minusMinutes(6)); versions.updateById(draft);
        service.delete(id);
        assertNull(documents.selectById(id));
    }

    @Test
    void sourceFilesSharedWithAnotherDocumentRemainAvailable() throws Exception {
        KnowledgeVersionEntity first = file(null, "共享规则原文");
        KnowledgeVersionEntity other = file(null, "另一知识条目");
        other.setObjectPath(first.getObjectPath()); versions.updateById(other);
        service.delete(first.getDocumentId());
        verify(files, never()).deleteKnowledge(first.getObjectPath());
        assertNotNull(versions.find(other.getDocumentId(), 1));
    }

    private KnowledgeVersionEntity file(Long documentId, String text) throws Exception {
        KnowledgeService.Saved saved = service.importFile(documentId, owner, "删除测试", "商城", 800, 120,
            "rules.txt", text.getBytes(StandardCharsets.UTF_8));
        createdDocuments.add(saved.version().getDocumentId());
        return saved.version();
    }
}
