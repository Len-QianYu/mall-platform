package com.example.api.controller;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import com.example.api.dto.KnowledgeManifestEntry;
import com.example.api.security.SecurityConfiguration;
import com.example.api.service.KnowledgeService;
import com.example.api.utils.ResultTemplate;

@WebMvcTest(value=KnowledgeManifestController.class, properties="ai.knowledge.service-token=internal-test-key")
@Import(SecurityConfiguration.class)
class KnowledgeManifestControllerTests {
    @Autowired MockMvc mvc;
    @MockitoBean KnowledgeService service;
    @MockitoBean JwtDecoder decoder;
    @Test void browserRequestsAndWrongTokensCannotReadManifest() throws Exception {
        mvc.perform(get("/internal/ai/knowledge/manifest")).andExpect(status().isForbidden());
        mvc.perform(get("/internal/ai/knowledge/manifest").header("X-Knowledge-Token", "wrong"))
            .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }
    @Test void internalServiceReadsOnlyPublicVersionMetadata() throws Exception {
        when(service.publishedManifest()).thenReturn(new ResultTemplate().putPayload("versions", List.of(
            new KnowledgeManifestEntry(7L, 2, "退款规则", "商城", "rules.pdf", "PDF", 2))).putPayload("truncated", false));
        mvc.perform(get("/internal/ai/knowledge/manifest").header("X-Knowledge-Token", "internal-test-key"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.payload.versions[0].version").value(2))
            .andExpect(jsonPath("$.payload.versions[0].objectPath").doesNotExist())
            .andExpect(jsonPath("$.payload.versions[0].originalText").doesNotExist())
            .andExpect(jsonPath("$.payload.versions[0].createdBy").doesNotExist());
    }
}
