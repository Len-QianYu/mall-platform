package com.example.api.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.example.api.controller.admin.AdminOrderController;
import com.example.api.entity.OrderEntity;
import com.example.api.enums.OrderStatus;
import com.example.api.enums.RefundReason;
import com.example.api.exception.TradeExceptionHandler;
import com.example.api.exception.TradeFailedException;
import com.example.api.security.SecurityConfiguration;
import com.example.api.service.OrderService;
import com.example.api.service.PaymentService;

@WebMvcTest(AdminOrderController.class)
@Import({ SecurityConfiguration.class, TradeExceptionHandler.class })
class AdminOrderRefundTests {

    @Autowired private MockMvc mvc;
    @MockitoBean private OrderService orders;
    @MockitoBean private PaymentService payments;
    @MockitoBean private JwtDecoder jwtDecoder;

    @Test
    void ordinaryUsersCannotApproveRefundsOrListApplications() throws Exception {
        this.authenticate("user");
        this.mvc.perform(post("/admin/order/refund").header(HttpHeaders.AUTHORIZATION, "Bearer admin-token")
            .contentType(MediaType.APPLICATION_JSON).content("{\"id\":42,\"refundRequestId\":\"refund-42\"}"))
            .andExpect(status().isForbidden());
        this.mvc.perform(get("/admin/order").header(HttpHeaders.AUTHORIZATION, "Bearer admin-token"))
            .andExpect(status().isForbidden());
        verifyNoInteractions(this.orders, this.payments);
    }

    @ParameterizedTest
    @ValueSource(strings = { "admin", "super_admin" })
    void bothAdministratorRolesCanApproveARefund(String role) throws Exception {
        this.authenticate(role);
        when(this.payments.refund(42L, "refund-42")).thenReturn(true);
        this.mvc.perform(post("/admin/order/refund").header(HttpHeaders.AUTHORIZATION, "Bearer admin-token")
            .contentType(MediaType.APPLICATION_JSON).content("{\"id\":42,\"refundRequestId\":\"refund-42\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(true))
            .andExpect(jsonPath("$.payload.message").value("已同意退款，款项已原路退回"));
        verify(this.payments).refund(42L, "refund-42");
    }

    @Test
    void absentApplicationAndGatewayFailureAreReportedAsFailedApprovals() throws Exception {
        this.authenticate("admin");
        when(this.payments.refund(42L, "refund-42")).thenReturn(false)
            .thenThrow(new TradeFailedException("支付宝退款失败"));
        this.mvc.perform(post("/admin/order/refund").header(HttpHeaders.AUTHORIZATION, "Bearer admin-token")
            .contentType(MediaType.APPLICATION_JSON).content("{\"id\":42,\"refundRequestId\":\"refund-42\"}"))
            .andExpect(jsonPath("$.status").value(false))
            .andExpect(jsonPath("$.payload.message").value("只有待审核的退款申请才能同意，请刷新后重试"));
        this.mvc.perform(post("/admin/order/refund").header(HttpHeaders.AUTHORIZATION, "Bearer admin-token")
            .contentType(MediaType.APPLICATION_JSON).content("{\"id\":42,\"refundRequestId\":\"refund-42\"}"))
            .andExpect(jsonPath("$.status").value(false))
            .andExpect(jsonPath("$.payload.message").value("支付宝退款失败"));
    }

    @Test
    void pendingApplicationFilterReturnsReasonAndRequestTime() throws Exception {
        this.authenticate("admin");
        OrderEntity order = new OrderEntity();
        order.setId(42L);
        order.setStatus(OrderStatus.PAID);
        order.setRefundReason(RefundReason.SHIPPING_TOO_SLOW);
        order.setRefundRequestedAt(LocalDateTime.of(2026, 11, 29, 10, 30));
        when(this.orders.count(null, null, true)).thenReturn(1);
        when(this.orders.fetch(eq(null), eq(null), eq(true), any())).thenReturn(List.of(order));
        this.mvc.perform(get("/admin/order").param("refundPending", "true")
            .header(HttpHeaders.AUTHORIZATION, "Bearer admin-token"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.payload.pagination.total").value(1))
            .andExpect(jsonPath("$.payload.orders[0].refundReason").value("SHIPPING_TOO_SLOW"))
            .andExpect(jsonPath("$.payload.orders[0].refundRequestedAt").value("2026-11-29T10:30:00"));
    }

    private void authenticate(String role) {
        Jwt jwt = Jwt.withTokenValue("admin-token").header("alg", "RS256").subject("reviewer")
            .claim("role", role).claim("userId", 8L).build();
        when(this.jwtDecoder.decode("admin-token")).thenReturn(jwt);
    }

    @ParameterizedTest
    @ValueSource(strings = { "admin", "super_admin" })
    void administratorCanRejectWithAReason(String role) throws Exception {
        authenticate(role);
        OrderEntity rejected = new OrderEntity();
        rejected.setRefundRejectionReason("商品已按约定备货");
        when(orders.rejectRefund(42L, "refund-42", "商品已按约定备货")).thenReturn(rejected);
        mvc.perform(post("/admin/order/refund/reject").header(HttpHeaders.AUTHORIZATION, "Bearer admin-token")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"id\":42,\"refundRequestId\":\"refund-42\",\"reason\":\"商品已按约定备货\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(true))
            .andExpect(jsonPath("$.payload.order.refundRejectionReason").value("商品已按约定备货"));
        verifyNoInteractions(payments);
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "   " })
    void emptyRejectionReasonsAreRejected(String reason) throws Exception {
        authenticate("admin");
        mvc.perform(post("/admin/order/refund/reject").header(HttpHeaders.AUTHORIZATION, "Bearer admin-token")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"id\":42,\"refundRequestId\":\"refund-42\",\"reason\":\"" + reason + "\"}"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.status").value(false));
        verifyNoInteractions(orders, payments);
    }

    @Test
    void ordinaryUserCannotRejectRefunds() throws Exception {
        authenticate("user");
        mvc.perform(post("/admin/order/refund/reject").header(HttpHeaders.AUTHORIZATION, "Bearer admin-token")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"id\":42,\"refundRequestId\":\"refund-42\",\"reason\":\"test\"}"))
            .andExpect(status().isForbidden());
        verifyNoInteractions(orders, payments);
    }

    @Test
    void approvalRequiresTheApplicationIdentifier() throws Exception {
        authenticate("admin");
        mvc.perform(post("/admin/order/refund").header(HttpHeaders.AUTHORIZATION, "Bearer admin-token")
            .contentType(MediaType.APPLICATION_JSON).content("{\"id\":42}"))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(orders, payments);
    }

}
