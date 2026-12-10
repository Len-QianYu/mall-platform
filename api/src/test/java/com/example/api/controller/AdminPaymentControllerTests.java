package com.example.api.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.example.api.controller.admin.AdminPaymentController;
import com.example.api.dto.AdminPaymentView;
import com.example.api.entity.OrderEntity;
import com.example.api.entity.PaymentEntity;
import com.example.api.entity.UserEntity;
import com.example.api.enums.PaymentMethod;
import com.example.api.enums.PaymentStatus;
import com.example.api.security.SecurityConfiguration;
import com.example.api.service.PaymentService;

@WebMvcTest(AdminPaymentController.class)
@Import(SecurityConfiguration.class)
class AdminPaymentControllerTests {
    @Autowired private MockMvc mvc;
    @MockitoBean private PaymentService payments;
    @MockitoBean private JwtDecoder decoder;

    @Test
    void anonymousAndOrdinaryUsersCannotReadBuyerInformation() throws Exception {
        this.mvc.perform(get("/admin/payment")).andExpect(status().isUnauthorized());
        this.authenticate("user");
        this.mvc.perform(get("/admin/payment")
            .header(HttpHeaders.AUTHORIZATION, "Bearer admin-payment-test"))
            .andExpect(status().isForbidden());
        verifyNoInteractions(this.payments);
    }

    @ParameterizedTest
    @ValueSource(strings = { "admin", "super_admin" })
    void administratorsSeeBuyerIdentityAndOrderNumberWithoutPrivateAccountFields(String role) throws Exception {
        this.authenticate(role);
        PaymentEntity payment = new PaymentEntity();
        payment.setId(99L);
        payment.setPaymentNo("TEST-PAYMENT-99");
        payment.setTradeNo("PROVIDER-99");
        payment.setOrderId(42L);
        payment.setUserId(7);
        payment.setAmount(new BigDecimal("33.60"));
        payment.setMethod(PaymentMethod.ALIPAY);
        payment.setStatus(PaymentStatus.SUCCESS);
        payment.setPaidAt(LocalDateTime.of(2026, 12, 5, 10, 20));
        OrderEntity order = new OrderEntity();
        order.setOrderNo("TEST-ORDER-42");
        UserEntity buyer = new UserEntity();
        buyer.setUsername("buyer_zhang");
        buyer.setName("购买者张三");
        buyer.setPassword("hidden-test-password");
        buyer.setEmail("hidden@example.test");
        buyer.setPhone("13900001234");
        when(this.payments.count("PAYMENT", PaymentMethod.ALIPAY, PaymentStatus.SUCCESS)).thenReturn(1);
        when(this.payments.fetch(eq("PAYMENT"), eq(PaymentMethod.ALIPAY), eq(PaymentStatus.SUCCESS), any()))
            .thenReturn(List.of(AdminPaymentView.from(payment, order, buyer)));

        this.mvc.perform(get("/admin/payment").param("keyword", "PAYMENT")
            .param("method", "ALIPAY").param("status", "SUCCESS")
            .header(HttpHeaders.AUTHORIZATION, "Bearer admin-payment-test"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.payload.payments[0].orderNo").value("TEST-ORDER-42"))
            .andExpect(jsonPath("$.payload.payments[0].buyerUsername").value("buyer_zhang"))
            .andExpect(jsonPath("$.payload.payments[0].buyerName").value("购买者张三"))
            .andExpect(jsonPath("$.payload.payments[0].amount").value(33.60))
            .andExpect(jsonPath("$.payload.payments[0].paidAt").value("2026-12-05T10:20:00"))
            .andExpect(jsonPath("$.payload.payments[0].password").doesNotExist())
            .andExpect(jsonPath("$.payload.payments[0].email").doesNotExist())
            .andExpect(jsonPath("$.payload.payments[0].phone").doesNotExist())
            .andExpect(jsonPath("$.payload.pagination.total").value(1));
        verify(this.payments).fetch(eq("PAYMENT"), eq(PaymentMethod.ALIPAY), eq(PaymentStatus.SUCCESS), any());
    }

    private void authenticate(String role) {
        when(this.decoder.decode("admin-payment-test")).thenReturn(Jwt.withTokenValue("admin-payment-test")
            .header("alg", "none").subject("buyer-test").claim("userId", 7).claim("role", role)
            .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(3600)).build());
    }
}
