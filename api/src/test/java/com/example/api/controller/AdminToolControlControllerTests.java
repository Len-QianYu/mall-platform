package com.example.api.controller;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.time.Instant;
import java.util.List;
import java.util.Map;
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
import com.example.api.controller.admin.AdminToolControlController;
import com.example.api.dto.ToolControlConfig;
import com.example.api.security.SecurityConfiguration;
import com.example.api.service.ToolControlService;

@WebMvcTest(AdminToolControlController.class)
@Import(SecurityConfiguration.class)
class AdminToolControlControllerTests {
    @Autowired MockMvc mvc;
    @MockitoBean ToolControlService service;
    @MockitoBean JwtDecoder decoder;

    void authenticate(String role) {
        when(decoder.decode("tools-jwt")).thenReturn(Jwt.withTokenValue("tools-jwt").header("alg", "none")
            .subject("test").claim("userId", 7).claim("role", role)
            .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(3600)).build());
    }

    @Test void anonymousAndBuyerCannotReadOrChangeTools() throws Exception {
        mvc.perform(get("/admin/ai/tools/config")).andExpect(status().isUnauthorized());
        mvc.perform(post("/admin/ai/tools/config").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
            .andExpect(status().isUnauthorized());
        authenticate("user");
        mvc.perform(get("/admin/ai/tools/config").header(HttpHeaders.AUTHORIZATION,"Bearer tools-jwt"))
            .andExpect(status().isForbidden());
        mvc.perform(post("/admin/ai/tools/config").header(HttpHeaders.AUTHORIZATION,"Bearer tools-jwt")
            .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
            .andExpect(status().isForbidden());
        verifyNoInteractions(service);
    }

    @ParameterizedTest @ValueSource(strings={"admin","super_admin"})
    void administratorsCanReadAndChangeTools(String role) throws Exception {
        authenticate(role);
        var config = new ToolControlConfig(false, List.of(new ToolControlConfig.Tool("search_products", "商品搜索", "搜索商品", true, false)));
        when(service.config()).thenReturn(config);
        var update = new ToolControlConfig.Update(null, Map.of("search_products", false));
        when(service.update(update)).thenReturn(config);
        mvc.perform(get("/admin/ai/tools/config").header(HttpHeaders.AUTHORIZATION,"Bearer tools-jwt"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.payload.toolConfig.enabled").value(false));
        mvc.perform(post("/admin/ai/tools/config").header(HttpHeaders.AUTHORIZATION,"Bearer tools-jwt")
            .contentType(MediaType.APPLICATION_JSON).content("{\"tools\":{\"search_products\":false}}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.payload.toolConfig.tools[0].effectiveEnabled").value(false));
        verify(service).update(update);
    }

    @ParameterizedTest @ValueSource(strings={"{}", "{\"tools\":{\"arbitrary_http\":true}}", "{\"tools\":{\"search_products\":null}}"})
    void invalidChangesDoNotReachPython(String body) throws Exception {
        authenticate("admin");
        mvc.perform(post("/admin/ai/tools/config").header(HttpHeaders.AUTHORIZATION,"Bearer tools-jwt")
            .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }

    @Test void failedSaveReturnsControlledError() throws Exception {
        authenticate("admin");
        when(service.update(any())).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"工具管理服务暂不可用，请刷新后重试"));
        mvc.perform(post("/admin/ai/tools/config").header(HttpHeaders.AUTHORIZATION,"Bearer tools-jwt")
            .contentType(MediaType.APPLICATION_JSON).content("{\"enabled\":false}"))
            .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.status").value(false))
            .andExpect(jsonPath("$.payload.message").value("工具管理服务暂不可用，请刷新后重试"));
    }
}
