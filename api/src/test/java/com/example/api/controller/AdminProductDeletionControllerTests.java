package com.example.api.controller;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.example.api.controller.admin.AdminProductController;
import com.example.api.exception.FileStorageExceptionHandler;
import com.example.api.exception.TradeExceptionHandler;
import com.example.api.security.SecurityConfiguration;
import com.example.api.service.ProductService;

@WebMvcTest(AdminProductController.class)
@Import({ SecurityConfiguration.class, TradeExceptionHandler.class, FileStorageExceptionHandler.class })
class AdminProductDeletionControllerTests {
    @Autowired private MockMvc mvc;
    @MockitoBean private ProductService products;
    @MockitoBean private JwtDecoder jwtDecoder;

    @Test
    void anonymousAndOrdinaryUsersCannotDeleteProducts() throws Exception {
        this.mvc.perform(post("/admin/product/delete").contentType(MediaType.APPLICATION_JSON)
            .content("{\"id\":11}"))
            .andExpect(status().isUnauthorized());
        this.mvc.perform(post("/admin/product/delete")
            .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_user")))
            .contentType(MediaType.APPLICATION_JSON).content("{\"id\":11}"))
            .andExpect(status().isForbidden());
        verifyNoInteractions(this.products);
    }

    @ParameterizedTest
    @ValueSource(strings = { "admin", "super_admin" })
    void administratorsDeleteByIdWithoutTrustingClientImagePaths(String role) throws Exception {
        when(this.products.delete(11)).thenReturn(1);
        this.mvc.perform(post("/admin/product/delete")
            .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_" + role)))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"id\":11,\"mainImage\":\"/images/someone-else.png\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(true))
            .andExpect(jsonPath("$.payload.message").value("商品已删除"));
        verify(this.products).delete(11);
    }

    @ParameterizedTest
    @ValueSource(strings = { "{}", "{\"id\":null}", "{\"id\":0}", "{\"id\":-1}" })
    void invalidProductIdsAreRejectedBeforeDeletion(String body) throws Exception {
        this.mvc.perform(post("/admin/product/delete")
            .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_admin")))
            .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.status").value(false));
        verifyNoInteractions(this.products);
    }

    @Test
    void missingProductReturnsFailure() throws Exception {
        this.mvc.perform(post("/admin/product/delete")
            .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_admin")))
            .contentType(MediaType.APPLICATION_JSON).content("{\"id\":11}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(false))
            .andExpect(jsonPath("$.payload.message").value("商品不存在"));
    }

    @Test
    void unavailableStorageReturnsRetryableFailure() throws Exception {
        doThrow(new IOException("RustFS offline")).when(this.products).delete(11);
        this.mvc.perform(post("/admin/product/delete")
            .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_admin")))
            .contentType(MediaType.APPLICATION_JSON).content("{\"id\":11}"))
            .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.status").value(false))
            .andExpect(jsonPath("$.payload.message").value("文件服务暂不可用，请稍后重试"));
    }
}
