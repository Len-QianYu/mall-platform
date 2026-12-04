package com.example.api.controller;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.*;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import com.example.api.exception.ConversationExceptionHandler;
import com.example.api.security.SecurityConfiguration;
import com.example.api.service.ConversationService;
import com.example.api.utils.ResultTemplate;

@WebMvcTest(controllers={ConversationController.class,ConversationInternalController.class},properties="ai.memory.service-token=test-memory-key")
@Import({SecurityConfiguration.class,ConversationExceptionHandler.class})
class ConversationControllerTests {
    @Autowired MockMvc mvc;
    @MockitoBean ConversationService service;
    @MockitoBean JwtDecoder decoder;
    private void authenticate() {
        when(decoder.decode("owner-token")).thenReturn(Jwt.withTokenValue("owner-token").header("alg","none").subject("owner")
            .claim("userId",7).claim("role","user").issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(3600)).build());
    }
    @Test void anonymousUsersCannotReadOrWriteConversationHistory() throws Exception {
        mvc.perform(get("/ai/conversations")).andExpect(status().isUnauthorized());
        mvc.perform(post("/internal/ai/conversations/start").header("X-Memory-Token","test-memory-key")
            .contentType(MediaType.APPLICATION_JSON).content("{\"requestId\":\"request-0000000001\",\"message\":\"你好\"}"))
            .andExpect(status().isUnauthorized());
        verifyNoInteractions(service);
    }
    @Test void ownerIsTakenFromValidatedJwtAndUserCannotImpersonateAnAiWriter() throws Exception {
        authenticate(); when(service.list(7,1,20)).thenReturn(new ResultTemplate().putPayload("conversations",List.of()));
        mvc.perform(get("/ai/conversations").param("userId","999").header(HttpHeaders.AUTHORIZATION,"Bearer owner-token"))
            .andExpect(status().isOk());
        verify(service).list(7,1,20);
        mvc.perform(post("/internal/ai/conversations/start").header(HttpHeaders.AUTHORIZATION,"Bearer owner-token")
            .contentType(MediaType.APPLICATION_JSON).content("{\"requestId\":\"request-0000000001\",\"message\":\"你好\"}"))
            .andExpect(status().isForbidden());
        verify(service,never()).start(anyInt(),any());
    }
    @Test void internalWriterRequiresBothCredentialsAndCannotSupplyOwner() throws Exception {
        authenticate(); when(service.start(eq(7),any())).thenReturn(new ResultTemplate().putPayload("conversationId","test"));
        mvc.perform(post("/internal/ai/conversations/start").header(HttpHeaders.AUTHORIZATION,"Bearer owner-token")
            .header("X-Memory-Token","test-memory-key").contentType(MediaType.APPLICATION_JSON)
            .content("{\"requestId\":\"request-0000000001\",\"message\":\"你好\",\"userId\":999}"))
            .andExpect(status().isOk());
        verify(service).start(eq(7),any());
    }
    @Test void refundActionsRequireUserJwtAndServiceCredentials() throws Exception {
        String path="/internal/ai/conversations/10000000-0000-0000-0000-000000000001/turns/request-0000000001/refund/respond";
        String body="{\"leaseToken\":\"10000000-0000-0000-0000-000000000002\",\"confirmationId\":\"20000000-0000-0000-0000-000000000001\",\"decision\":\"confirm\"}";
        mvc.perform(post(path).header("X-Memory-Token","test-memory-key").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isUnauthorized());
        authenticate();
        mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION,"Bearer owner-token").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isForbidden());
        when(service.respondRefund(eq(7),anyString(),anyString(),any())).thenReturn(new ResultTemplate().putPayload("reply","退款申请已提交"));
        mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION,"Bearer owner-token").header("X-Memory-Token","test-memory-key")
            .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
        verify(service,times(1)).respondRefund(eq(7),anyString(),anyString(),any());
    }
}
