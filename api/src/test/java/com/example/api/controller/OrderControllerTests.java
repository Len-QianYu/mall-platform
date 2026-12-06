package com.example.api.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import java.util.List;
import java.util.Optional;
import com.example.api.dto.OrderWithItemsView;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.time.LocalDateTime;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.example.api.entity.OrderEntity;
import com.example.api.enums.OrderStatus;
import com.example.api.enums.RefundReason;
import com.example.api.exception.TradeExceptionHandler;
import com.example.api.exception.TradeFailedException;
import com.example.api.security.SecurityConfiguration;
import com.example.api.service.OrderService;
import com.example.api.service.PaymentService;
import com.example.api.service.SeckillOrderDispatcher;

@WebMvcTest(OrderController.class)
@Import({ SecurityConfiguration.class, TradeExceptionHandler.class })
class OrderControllerTests {

    @Autowired private MockMvc mvc;
    @MockitoBean private OrderService orders;
    @MockitoBean private PaymentService payments;
    @MockitoBean private JwtDecoder jwtDecoder;
    @MockitoBean private SeckillOrderDispatcher seckillDispatcher;

    @Test
    void trackingRequiresLogin() throws Exception {
        mvc.perform(get("/order/42/tracking")).andExpect(status().isUnauthorized());
        verifyNoInteractions(orders);
    }

    @Test
    void trackingUsesJwtOwnerAndDoesNotLeakUnknownOrForeignOrders() throws Exception {
        authenticate();
        when(orders.fetchByIdForUser(42L, 7)).thenReturn(Optional.empty());
        mvc.perform(get("/order/42/tracking").param("userId", "999")
            .header(HttpHeaders.AUTHORIZATION, "Bearer order-token"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(false))
            .andExpect(jsonPath("$.payload.message").value("订单不存在"))
            .andExpect(jsonPath("$.payload.tracking").doesNotExist());
        verify(orders).fetchByIdForUser(42L, 7);
        verifyNoInteractions(payments);
    }

    @Test
    void detailAndTrackingExposeTheSamePublicSimulationWithoutReceiverFields() throws Exception {
        authenticate();
        OrderEntity order = new OrderEntity();
        order.setId(42L); order.setOrderNo("ORDER-42"); order.setStatus(OrderStatus.SHIPPED);
        order.setShippedAt(LocalDateTime.now().minusHours(7));
        order.setReceiverAddress("private-address"); order.setReceiverPhone("13900139000");
        when(orders.fetchByIdForUser(42L, 7)).thenReturn(Optional.of(order));
        when(orders.fetchItems(42L)).thenReturn(List.of());
        for (String path : List.of("/order/42", "/order/42/tracking")) {
            mvc.perform(get(path).header(HttpHeaders.AUTHORIZATION, "Bearer order-token"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(true))
                .andExpect(jsonPath("$.payload.tracking.simulated").value(true))
                .andExpect(jsonPath("$.payload.tracking.status").value("IN_TRANSIT"))
                .andExpect(jsonPath("$.payload.tracking.trackingNo").value("DEMO-42"))
                .andExpect(jsonPath("$.payload.tracking.events.length()").value(3))
                .andExpect(jsonPath("$.payload.tracking.receiverAddress").doesNotExist())
                .andExpect(jsonPath("$.payload.tracking.receiverPhone").doesNotExist());
        }
        verifyNoInteractions(payments);
    }

    @Test
    void refundSelectionUsesTheAuthenticatedOwnerAndFiltersBothCountAndPage() throws Exception {
        this.authenticate();
        when(orders.countForUser(7,null,true)).thenReturn(1);
        OrderEntity eligible=new OrderEntity(); eligible.setId(42L); eligible.setStatus(OrderStatus.PAID);
        when(orders.fetchForUser(eq(7),eq(null),eq(true),any())).thenReturn(List.of(OrderWithItemsView.of(eligible,List.of())));
        mvc.perform(get("/order").param("refundableOnly","true").param("userId","999")
            .header(HttpHeaders.AUTHORIZATION,"Bearer order-token"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.payload.pagination.total").value(1))
            .andExpect(jsonPath("$.payload.orders[0].id").value(42));
        verify(orders).countForUser(7,null,true);
        verify(orders).fetchForUser(eq(7),eq(null),eq(true),any());
    }

    @Test
    void orderCreationRequiresAuthentication() throws Exception {
        this.mvc.perform(post("/order/create").contentType(MediaType.APPLICATION_JSON)
            .content(this.body("request-1234567890"))).andExpect(status().isUnauthorized());
        verifyNoInteractions(this.orders, this.payments);
    }

    @Test
    void missingRequestIdIsRejectedBeforeCallingTheOrderService() throws Exception {
        this.authenticate();
        this.mvc.perform(post("/order/create").header(HttpHeaders.AUTHORIZATION, "Bearer order-token")
            .contentType(MediaType.APPLICATION_JSON).content(this.body("request-1234567890")
                .replace("\"requestId\":\"request-1234567890\",", "")))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.status").value(false));
        verifyNoInteractions(this.orders);
    }

    @ParameterizedTest
    @ValueSource(strings = { "", "short", "invalid request id", "invalid/request/id",
        "12345678901234567890123456789012345678901234567890123456789012345" })
    void malformedRequestIdsAreRejectedBeforeAnyBusinessWrites(String requestId) throws Exception {
        this.authenticate();
        this.mvc.perform(post("/order/create").header(HttpHeaders.AUTHORIZATION, "Bearer order-token")
            .contentType(MediaType.APPLICATION_JSON).content(this.body(requestId)))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.status").value(false));
        verifyNoInteractions(this.orders);
    }

    @Test
    void creationUsesTheJwtOwnerAndDoesNotExposeInternalIdempotencyFields() throws Exception {
        this.authenticate();
        OrderEntity order = new OrderEntity();
        order.setId(42L);
        order.setUserId(7);
        order.setRequestId("request-1234567890");
        order.setRequestHash("internal-hash");
        when(this.orders.create(eq(7), any())).thenReturn(order);

        this.mvc.perform(post("/order/create").header(HttpHeaders.AUTHORIZATION, "Bearer order-token")
            .contentType(MediaType.APPLICATION_JSON).content(this.body("request-1234567890")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(true))
            .andExpect(jsonPath("$.payload.order.id").value(42))
            .andExpect(jsonPath("$.payload.order.userId").value(7))
            .andExpect(jsonPath("$.payload.order.requestId").doesNotExist())
            .andExpect(jsonPath("$.payload.order.requestHash").doesNotExist());
        verify(this.orders).create(eq(7), any());
    }

    @Test
    void lockOrContentConflictsUseTheExistingBusinessErrorResponse() throws Exception {
        this.authenticate();
        when(this.orders.create(eq(7), any())).thenThrow(new TradeFailedException("该订单正在提交，请稍后重试"));
        this.mvc.perform(post("/order/create").header(HttpHeaders.AUTHORIZATION, "Bearer order-token")
            .contentType(MediaType.APPLICATION_JSON).content(this.body("request-1234567890")))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(false))
            .andExpect(jsonPath("$.payload.message").value("该订单正在提交，请稍后重试"));
    }

    @Test
    void refundApplicationRequiresAuthentication() throws Exception {
        this.mvc.perform(post("/order/refund").contentType(MediaType.APPLICATION_JSON)
            .content("{\"id\":42,\"reason\":\"NO_LONGER_NEEDED\"}"))
            .andExpect(status().isUnauthorized());
        verifyNoInteractions(this.orders, this.payments);
    }

    @Test
    void withdrawalUsesTheJwtOwnerAndReturnsTheResolvedApplication() throws Exception {
        authenticate();
        OrderEntity withdrawn = new OrderEntity();
        withdrawn.setRefundStatus(com.example.api.enums.RefundStatus.WITHDRAWN);
        when(orders.withdrawRefund(42L, 7, "refund-42")).thenReturn(withdrawn);
        mvc.perform(post("/order/refund/withdraw").header(HttpHeaders.AUTHORIZATION, "Bearer order-token")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"id\":42,\"refundRequestId\":\"refund-42\",\"userId\":999}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(true))
            .andExpect(jsonPath("$.payload.order.refundStatus").value("WITHDRAWN"));
        verify(orders).withdrawRefund(42L, 7, "refund-42");
        verifyNoInteractions(payments);
    }

    @Test
    void withdrawalRequiresAuthenticationAndAnApplicationIdentifier() throws Exception {
        mvc.perform(post("/order/refund/withdraw").contentType(MediaType.APPLICATION_JSON)
            .content("{\"id\":42}")) .andExpect(status().isUnauthorized());
        authenticate();
        mvc.perform(post("/order/refund/withdraw").header(HttpHeaders.AUTHORIZATION, "Bearer order-token")
            .contentType(MediaType.APPLICATION_JSON).content("{\"id\":42}"))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(orders, payments);
    }

    @ParameterizedTest
    @ValueSource(strings = { "{\"id\":42}", "{\"id\":42,\"reason\":null}",
        "{\"id\":0,\"reason\":\"OTHER\"}", "{\"reason\":\"OTHER\"}",
        "{\"id\":42,\"reason\":\"INVALID\"}" })
    void invalidRefundApplicationsAreRejectedBeforeBusinessWrites(String body) throws Exception {
        this.authenticate();
        this.mvc.perform(post("/order/refund").header(HttpHeaders.AUTHORIZATION, "Bearer order-token")
            .contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest());
        verifyNoInteractions(this.orders, this.payments);
    }

    @Test
    void refundApplicationUsesJwtOwnerAndReturnsTheOriginalRequestTimeWithoutPaying() throws Exception {
        this.authenticate();
        OrderEntity order = new OrderEntity();
        order.setId(42L);
        order.setUserId(7);
        order.setStatus(OrderStatus.PAID);
        order.setRefundReason(RefundReason.NO_LONGER_NEEDED);
        order.setRefundRequestedAt(LocalDateTime.of(2026, 11, 29, 10, 30));
        when(this.orders.requestRefund(42L, 7, RefundReason.NO_LONGER_NEEDED)).thenReturn(order);

        this.mvc.perform(post("/order/refund").header(HttpHeaders.AUTHORIZATION, "Bearer order-token")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"id\":42,\"reason\":\"NO_LONGER_NEEDED\",\"userId\":999,\"refundRequestedAt\":\"2000-01-01T00:00:00\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(true))
            .andExpect(jsonPath("$.payload.order.status").value("PAID"))
            .andExpect(jsonPath("$.payload.order.refundReason").value("NO_LONGER_NEEDED"))
            .andExpect(jsonPath("$.payload.order.refundRequestedAt").value("2026-11-29T10:30:00"))
            .andExpect(jsonPath("$.payload.message").value("退款申请已提交，请等待管理员审核"));
        verify(this.orders).requestRefund(42L, 7, RefundReason.NO_LONGER_NEEDED);
        verifyNoInteractions(this.payments);
    }

    @Test
    void applyingToAnotherUsersOrderReturnsTheBusinessError() throws Exception {
        this.authenticate();
        when(this.orders.requestRefund(42L, 7, RefundReason.OTHER))
            .thenThrow(new TradeFailedException("订单不存在"));
        this.mvc.perform(post("/order/refund").header(HttpHeaders.AUTHORIZATION, "Bearer order-token")
            .contentType(MediaType.APPLICATION_JSON).content("{\"id\":42,\"reason\":\"OTHER\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(false))
            .andExpect(jsonPath("$.payload.message").value("订单不存在"));
        verifyNoInteractions(this.payments);
    }

    private void authenticate() {
        Jwt jwt = Jwt.withTokenValue("order-token").header("alg", "RS256").subject("order-user")
            .claim("role", "user").claim("userId", 7L).build();
        when(this.jwtDecoder.decode("order-token")).thenReturn(jwt);
    }

    private String body(String requestId) {
        return """
            {"requestId":"%s","items":[{"productId":11,"quantity":2}],"fromCart":false,
             "receiverName":"receiver","receiverPhone":"13900139000","receiverAddress":"address",
             "remark":null,"userId":999,"totalAmount":0.01}
            """.formatted(requestId);
    }
}
