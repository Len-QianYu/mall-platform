package com.example.api.controller;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.time.Instant;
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
import com.example.api.controller.admin.AdminObservabilityController;
import com.example.api.dto.ObservabilityConfig;
import com.example.api.security.SecurityConfiguration;
import com.example.api.service.ObservabilityService;

@WebMvcTest(AdminObservabilityController.class)
@Import(SecurityConfiguration.class)
class AdminObservabilityControllerTests {
    @Autowired MockMvc mvc;
    @MockitoBean ObservabilityService service;
    @MockitoBean JwtDecoder decoder;
    static final String ENDPOINT = "/admin/ai/observability/config";

    void authenticate(String role) {
        when(decoder.decode("settings-jwt")).thenReturn(Jwt.withTokenValue("settings-jwt").header("alg", "none")
            .subject("test").claim("userId", 7).claim("role", role)
            .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(3600)).build());
    }

    @Test void anonymousAndBuyerCannotReadOrWriteSettings() throws Exception {
        mvc.perform(get(ENDPOINT)).andExpect(status().isUnauthorized());
        mvc.perform(post(ENDPOINT).contentType(MediaType.APPLICATION_JSON).content("{\"tracingEnabled\":true}"))
            .andExpect(status().isUnauthorized());
        authenticate("user");
        mvc.perform(get(ENDPOINT).header(HttpHeaders.AUTHORIZATION, "Bearer settings-jwt"))
            .andExpect(status().isForbidden());
        mvc.perform(post(ENDPOINT).header(HttpHeaders.AUTHORIZATION, "Bearer settings-jwt")
            .contentType(MediaType.APPLICATION_JSON).content("{\"tracingEnabled\":true}"))
            .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @ParameterizedTest @ValueSource(strings={"admin", "super_admin"})
    void administratorsCanReadAndSaveIndependentSwitches(String role) throws Exception {
        authenticate(role);
        when(service.config()).thenReturn(new ObservabilityConfig(false, false));
        var update = new ObservabilityConfig.Update(null, true);
        when(service.update(update)).thenReturn(new ObservabilityConfig(false, true));
        mvc.perform(get(ENDPOINT).header(HttpHeaders.AUTHORIZATION, "Bearer settings-jwt"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.payload.observabilityConfig.tracingEnabled").value(false));
        mvc.perform(post(ENDPOINT).header(HttpHeaders.AUTHORIZATION, "Bearer settings-jwt")
            .contentType(MediaType.APPLICATION_JSON).content("{\"prechangeEvaluationEnabled\":true}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.payload.observabilityConfig.prechangeEvaluationEnabled").value(true));
        verify(service).update(update);
    }

    @Test void emptyUpdateIsRejectedBeforeCallingPython() throws Exception {
        authenticate("admin");
        mvc.perform(post(ENDPOINT).header(HttpHeaders.AUTHORIZATION, "Bearer settings-jwt")
            .contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test void failedSaveReturnsAControlledError() throws Exception {
        authenticate("admin");
        when(service.update(any())).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "可观测性服务暂不可用，请刷新后重试"));
        mvc.perform(post(ENDPOINT).header(HttpHeaders.AUTHORIZATION, "Bearer settings-jwt")
            .contentType(MediaType.APPLICATION_JSON).content("{\"tracingEnabled\":true}"))
            .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.status").value(false))
            .andExpect(jsonPath("$.payload.message").value("可观测性服务暂不可用，请刷新后重试"));
    }
}
