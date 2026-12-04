package com.example.api.controller;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.time.Instant;
import java.util.List;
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
import org.springframework.web.server.ResponseStatusException;
import com.example.api.controller.admin.AdminModelStatusController;
import com.example.api.dto.ModelStatus;
import com.example.api.security.SecurityConfiguration;
import com.example.api.service.ModelStatusService;

@WebMvcTest(AdminModelStatusController.class)
@Import(SecurityConfiguration.class)
class AdminModelStatusControllerTests {
    @Autowired MockMvc mvc;
    @MockitoBean ModelStatusService service;
    @MockitoBean JwtDecoder decoder;
    void authenticate(String role) {
        when(decoder.decode("model-status-jwt")).thenReturn(Jwt.withTokenValue("model-status-jwt").header("alg", "none")
            .subject("test").claim("userId", 7).claim("role", role).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(3600)).build());
    }
    @Test void anonymousAndBuyerCannotReadModelOperations() throws Exception {
        mvc.perform(get("/admin/ai/models/status")).andExpect(status().isUnauthorized());
        authenticate("user");
        mvc.perform(get("/admin/ai/models/status").header(HttpHeaders.AUTHORIZATION,"Bearer model-status-jwt")).andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }
    @ParameterizedTest @ValueSource(strings={"admin","super_admin"})
    void administratorsCanReadFallbackState(String role) throws Exception {
        authenticate(role);
        when(service.status()).thenReturn(new ModelStatus("deepseek","deepseek-chat","modelscope","Qwen/Qwen3.5-27B",null,
            "INSUFFICIENT_BALANCE",null,false,1,"2026-12-03T00:00:00Z",List.of(),List.of()));
        mvc.perform(get("/admin/ai/models/status").header(HttpHeaders.AUTHORIZATION,"Bearer model-status-jwt"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.payload.modelStatus.activeProvider").value("modelscope"))
            .andExpect(jsonPath("$.payload.modelStatus.fallbackReason").value("INSUFFICIENT_BALANCE"));
    }
    @Test void unavailablePythonReturnsControlled503() throws Exception {
        authenticate("admin");
        when(service.status()).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"模型状态服务暂不可用"));
        mvc.perform(get("/admin/ai/models/status").header(HttpHeaders.AUTHORIZATION,"Bearer model-status-jwt"))
            .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.status").value(false))
            .andExpect(jsonPath("$.payload.message").value("模型状态服务暂不可用"));
    }
}
