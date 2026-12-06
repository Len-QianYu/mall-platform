package com.example.api.controller;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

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

import com.example.api.controller.admin.AdminOrderController;
import com.example.api.entity.OrderEntity;
import com.example.api.enums.OrderStatus;
import com.example.api.exception.TradeExceptionHandler;
import com.example.api.security.SecurityConfiguration;
import com.example.api.service.OrderService;
import com.example.api.service.PaymentService;

@WebMvcTest(AdminOrderController.class)
@Import({ SecurityConfiguration.class, TradeExceptionHandler.class })
class AdminOrderTrackingTests {
    @Autowired private MockMvc mvc;
    @MockitoBean private OrderService orders;
    @MockitoBean private PaymentService payments;
    @MockitoBean private JwtDecoder decoder;

    @ParameterizedTest
    @ValueSource(strings = {"/admin/order/42", "/admin/order/42/tracking"})
    void anonymousRequestsCannotReadWaybills(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isUnauthorized());
        verifyNoInteractions(orders, payments);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/admin/order/42", "/admin/order/42/tracking"})
    void ordinaryUsersCannotReadAnotherBuyersWaybill(String path) throws Exception {
        authenticate("user");
        mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, "Bearer admin-token"))
            .andExpect(status().isForbidden());
        verifyNoInteractions(orders, payments);
    }

    @ParameterizedTest
    @ValueSource(strings = {"admin", "super_admin"})
    void bothAdministratorRolesCanReadBuyersWaybills(String role) throws Exception {
        authenticate(role);
        OrderEntity order = new OrderEntity();
        order.setId(42L); order.setOrderNo("ORDER-42"); order.setUserId(7);
        order.setStatus(OrderStatus.SHIPPED); order.setShippedAt(LocalDateTime.now().minusHours(7));
        when(orders.fetchById(42L)).thenReturn(Optional.of(order));
        when(orders.fetchItems(42L)).thenReturn(List.of());
        for (String path : List.of("/admin/order/42", "/admin/order/42/tracking")) {
            mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, "Bearer admin-token"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(true))
                .andExpect(jsonPath("$.payload.tracking.orderId").value(42))
                .andExpect(jsonPath("$.payload.tracking.simulated").value(true))
                .andExpect(jsonPath("$.payload.tracking.status").value("IN_TRANSIT"))
                .andExpect(jsonPath("$.payload.tracking.trackingNo").value("DEMO-42"))
                .andExpect(jsonPath("$.payload.tracking.events.length()").value(3));
        }
        verify(orders).fetchItems(42L);
        verifyNoInteractions(payments);
    }

    @Test
    void missingOrderReturnsTheExistingBusinessFailure() throws Exception {
        authenticate("admin");
        when(orders.fetchById(999L)).thenReturn(Optional.empty());
        mvc.perform(get("/admin/order/999/tracking").header(HttpHeaders.AUTHORIZATION, "Bearer admin-token"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(false))
            .andExpect(jsonPath("$.payload.message").value("订单不存在"))
            .andExpect(jsonPath("$.payload.tracking").doesNotExist());
        verifyNoInteractions(payments);
    }

    private void authenticate(String role) {
        Jwt jwt = Jwt.withTokenValue("admin-token").header("alg", "RS256").subject("admin")
            .claim("userId", 8L).claim("role", role).build();
        when(decoder.decode("admin-token")).thenReturn(jwt);
    }
}
