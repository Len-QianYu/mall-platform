package com.example.api.controller;

import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.*;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import com.example.api.controller.admin.AdminKnowledgeController;
import com.example.api.exception.KnowledgeExceptionHandler;
import com.example.api.security.SecurityConfiguration;
import com.example.api.service.KnowledgeService;
import com.example.api.utils.ResultTemplate;

@WebMvcTest({AdminKnowledgeController.class, com.example.api.controller.KnowledgeRegionController.class})
@Import({SecurityConfiguration.class, KnowledgeExceptionHandler.class})
class AdminKnowledgeControllerTests {
    @Autowired MockMvc mvc;
    @MockitoBean KnowledgeService service;
    @MockitoBean JwtDecoder decoder;
    void authenticate(String role) {
        Jwt jwt = Jwt.withTokenValue("knowledge-token").header("alg", "none").subject("admin")
            .claim("userId", 7).claim("role", role).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(3600)).build();
        when(decoder.decode("knowledge-token")).thenReturn(jwt);
    }
    @Test void visitorsAndBuyersCannotReadOriginalFilesOrManageKnowledge() throws Exception {
        mvc.perform(get("/admin/ai/knowledge/documents")).andExpect(status().isUnauthorized());
        mvc.perform(post("/admin/ai/knowledge/documents/7/delete")).andExpect(status().isUnauthorized());
        authenticate("user");
        for (String path : List.of("/documents", "/documents/7/versions/1", "/documents/7/versions/1/file", "/documents/7/versions/1/chunks",
            "/documents/7/versions/1/chunks/1/regions", "/documents/7/versions/1/chunks/1/region"))
            mvc.perform(get("/admin/ai/knowledge" + path).header(HttpHeaders.AUTHORIZATION, "Bearer knowledge-token"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/admin/ai/knowledge/documents/7/disable").header(HttpHeaders.AUTHORIZATION, "Bearer knowledge-token"))
            .andExpect(status().isForbidden());
        mvc.perform(post("/admin/ai/knowledge/documents/7/delete").header(HttpHeaders.AUTHORIZATION, "Bearer knowledge-token"))
            .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }
    @Test void visitorsCanInspectPublishedRegionsWithoutAccessToTheWholeOriginalFile() throws Exception {
        String path = "/ai/knowledge/documents/7/versions/1/chunks/1";
        when(service.regionInfo(7, 1, 1, true)).thenReturn(new ResultTemplate().putPayload("metadata", Map.of("regions", List.of())));
        when(service.originalRegion(7, 1, 1, 0, true)).thenReturn(new byte[]{1,2,3});
        mvc.perform(get(path + "/regions")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value(true));
        mvc.perform(get(path + "/region")).andExpect(status().isOk()).andExpect(content().contentType("image/png"));
        mvc.perform(get("/ai/knowledge/documents/7/versions/1/file")).andExpect(status().isUnauthorized());
        verify(service).originalRegion(7, 1, 1, 0, true);
    }
    @Test void unpublishedRegionsAreRejectedByThePublicEndpoint() throws Exception {
        when(service.regionInfo(7, 2, 1, true)).thenThrow(
            new org.springframework.web.server.ResponseStatusException(HttpStatus.NOT_FOUND));
        mvc.perform(get("/ai/knowledge/documents/7/versions/2/chunks/1/regions")).andExpect(status().isNotFound());
    }
    @ParameterizedTest @ValueSource(strings={"admin", "super_admin"})
    void mineFilterUsesAuthenticatedOwner(String role) throws Exception {
        authenticate(role);
        when(service.list(eq(7), any(), any(), any(), any(), any(), eq(1), eq(10)))
            .thenReturn(new ResultTemplate().putPayload("documents", List.of()));
        mvc.perform(get("/admin/ai/knowledge/documents").param("mine", "true").param("userId", "999")
            .header(HttpHeaders.AUTHORIZATION, "Bearer knowledge-token"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(true));
        verify(service).list(eq(7), any(), any(), any(), any(), any(), eq(1), eq(10));
    }
    @Test void invalidDraftAndMissingEffectiveTimeDoNotCallService() throws Exception {
        authenticate("admin");
        mvc.perform(post("/admin/ai/knowledge/documents").header(HttpHeaders.AUTHORIZATION, "Bearer knowledge-token")
            .contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"\",\"source\":\"\",\"text\":\"\"}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.status").value(false));
        mvc.perform(post("/admin/ai/knowledge/documents/7/versions/1/publish").header(HttpHeaders.AUTHORIZATION, "Bearer knowledge-token")
            .contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @ParameterizedTest @ValueSource(strings={"admin", "super_admin"})
    void administratorsCanDeleteTheWholeKnowledgeDocument(String role) throws Exception {
        authenticate(role);
        mvc.perform(post("/admin/ai/knowledge/documents/7/delete")
            .header(HttpHeaders.AUTHORIZATION, "Bearer knowledge-token"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(true))
            .andExpect(jsonPath("$.payload.message").value("知识已删除"));
        verify(service).delete(7L);
    }

    @Test void invalidDeletionIdIsRejectedBeforeCallingService() throws Exception {
        authenticate("admin");
        mvc.perform(post("/admin/ai/knowledge/documents/0/delete")
            .header(HttpHeaders.AUTHORIZATION, "Bearer knowledge-token"))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test void deletionReturnsControlledStorageAndProcessingFailures() throws Exception {
        authenticate("admin");
        doThrow(new java.io.IOException("storage offline")).when(service).delete(7L);
        mvc.perform(post("/admin/ai/knowledge/documents/7/delete")
            .header(HttpHeaders.AUTHORIZATION, "Bearer knowledge-token"))
            .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.status").value(false))
            .andExpect(jsonPath("$.payload.message").value("原文件服务暂不可用，请稍后重试"));
        doThrow(new com.example.api.exception.TradeFailedException("知识删除未完成，请重试删除")).when(service).delete(7L);
        mvc.perform(post("/admin/ai/knowledge/documents/7/delete")
            .header(HttpHeaders.AUTHORIZATION, "Bearer knowledge-token"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.status").value(false))
            .andExpect(jsonPath("$.payload.message").value("知识删除未完成，请重试删除"));
    }
}
