package com.example.api.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.server.ResponseStatusException;
import com.example.api.dto.KnowledgeManifestEntry;
import com.example.api.entity.*;
import com.example.api.mapper.*;

class KnowledgeRegionTests {
    private final KnowledgeVersionMapper versions = mock(KnowledgeVersionMapper.class);
    private final KnowledgeChunkMapper chunks = mock(KnowledgeChunkMapper.class);
    private final FileStorageService files = mock(FileStorageService.class);
    private final KnowledgeProcessor processor = mock(KnowledgeProcessor.class);
    private KnowledgeService service;

    @BeforeEach void setup() throws Exception {
        service = new KnowledgeService(mock(KnowledgeDocumentMapper.class), versions, chunks, files, processor,
            mock(PlatformTransactionManager.class), 5242880, 10485760);
        var version = new KnowledgeVersionEntity(); version.setDocumentId(7L); version.setVersion(2);
        version.setFileType("PDF"); version.setObjectPath("knowledge/test.pdf");
        when(versions.find(7L, 2)).thenReturn(version);
        var chunk = new KnowledgeChunkEntity(); chunk.setId("doc-7-v2-c1"); chunk.setDocumentId(7L);
        chunk.setVersion(2); chunk.setMetadataJson("""
            {"chunkType":"table","regions":[{"page":1,"bbox":[0.1,0.2,0.8,0.6]}]}
            """);
        when(chunks.selectById("doc-7-v2-c1")).thenReturn(chunk);
        when(files.loadKnowledge("knowledge/test.pdf")).thenAnswer(ignored -> java.util.Optional.of(
            new FileStorageService.StoredFile(new ByteArrayInputStream(new byte[]{1,2,3}),
                "application/pdf", 3, "hash", Instant.EPOCH)));
        when(processor.renderRegion(any(), eq(1), eq(List.of(.1,.2,.8,.6)))).thenReturn(new byte[]{9,8,7});
    }

    @Test void anonymousReadersCannotReadDraftOrDisabledRegions() {
        when(versions.activeManifest()).thenReturn(List.of());
        assertThrows(ResponseStatusException.class, () -> service.regionInfo(7, 2, 1, true));
        verifyNoInteractions(files, processor);
    }

    @Test void publishedRegionUsesOnlySavedCoordinatesAndChecksEligibilityAfterRendering() throws Exception {
        var entry = new KnowledgeManifestEntry(7L, 2, "Rules", "Store", "rules.pdf", "PDF", 2);
        when(versions.activeManifest()).thenReturn(List.of(entry));
        assertArrayEquals(new byte[]{9,8,7}, service.originalRegion(7, 2, 1, 0, true));
        verify(versions, times(2)).activeManifest();
        when(versions.activeManifest()).thenReturn(List.of(entry), List.of());
        assertThrows(ResponseStatusException.class, () -> service.originalRegion(7, 2, 1, 0, true));
    }

    @Test void adminCanInspectHistoricalRegionsButIndicesCannotEscapeTheChunk() throws Exception {
        assertArrayEquals(new byte[]{9,8,7}, service.originalRegion(7, 2, 1, 0, false));
        assertThrows(ResponseStatusException.class, () -> service.originalRegion(7, 2, 1, 1, false));
        assertThrows(ResponseStatusException.class, () -> service.originalRegion(7, 2, 1, -1, false));
        verify(versions, never()).activeManifest();
    }
}
