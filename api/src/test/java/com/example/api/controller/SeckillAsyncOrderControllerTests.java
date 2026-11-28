package com.example.api.controller;

import static org.junit.jupiter.api.Assertions.*;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.example.api.configuration.SeckillExecutorConfiguration;
import com.example.api.entity.OrderEntity;
import com.example.api.exception.TradeExceptionHandler;
import com.example.api.exception.TradeFailedException;
import com.example.api.security.SecurityConfiguration;
import com.example.api.service.OrderService;
import com.example.api.service.PaymentService;
import com.example.api.service.SeckillOrderDispatcher;
import com.example.api.service.SeckillOrderResultStore;
import com.example.api.service.SeckillOrderResultStore.Outcome;
import com.example.api.service.SeckillStockGate;
import com.example.api.service.SeckillService;

@WebMvcTest(value = OrderController.class, properties = { "seckill.executor.enabled=true",
    "seckill.executor.workers=1", "seckill.executor.queue-capacity=1" })
@Import({ SecurityConfiguration.class, TradeExceptionHandler.class, SeckillExecutorConfiguration.class,
    SeckillOrderDispatcher.class })
class SeckillAsyncOrderControllerTests {
    @Autowired private MockMvc mvc;
    @MockitoBean private OrderService orders;
    @MockitoBean private PaymentService payments;
    @MockitoBean private JwtDecoder decoder;
    @MockitoBean private SeckillStockGate stock;
    @MockitoBean private SeckillService seckill;
    @MockitoBean private SeckillOrderResultStore results;
    private final Map<String, Outcome> outcomes = new ConcurrentHashMap<>();

    @BeforeEach
    void authenticate() {
        when(this.decoder.decode("seckill-token")).thenReturn(Jwt.withTokenValue("seckill-token")
            .header("alg", "RS256").subject("buyer").claim("role", "user").claim("userId", 7).build());
        this.outcomes.clear();
        when(this.results.find(anyInt(), anyString())).thenAnswer(call ->
            Optional.ofNullable(this.outcomes.get(SeckillOrderResultStore.key(call.getArgument(0), call.getArgument(1)))));
        doAnswer(call -> {
            this.outcomes.put(SeckillOrderResultStore.key(call.getArgument(0), call.getArgument(1)), call.getArgument(2));
            return null;
        }).when(this.results).save(anyInt(), anyString(), any());
        when(this.orders.fetchByRequestForUser(anyString(), anyInt())).thenAnswer(call -> {
            Outcome outcome = this.outcomes.get(SeckillOrderResultStore.key(call.getArgument(1), call.getArgument(0)));
            return outcome != null && outcome.orderId() != null ? Optional.of(this.order()) : Optional.empty();
        });
    }

    @Test
    void unauthenticatedRequestsNeverEnterTheBusinessExecutor() throws Exception {
        this.mvc.perform(post("/order/create").contentType(MediaType.APPLICATION_JSON).content(this.body("first")))
            .andExpect(status().isUnauthorized());
        this.mvc.perform(get("/order/seckill-result").param("requestId", "seckill_request_first"))
            .andExpect(status().isUnauthorized());
        verifyNoInteractions(this.orders, this.stock, this.results);
    }

    @Test
    void returnsQueuedBeforeCommitAndChecksRedisInTheHttpThread() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<String> thread = new AtomicReference<>();
        AtomicReference<String> stockThread = new AtomicReference<>();
        String httpThread = Thread.currentThread().getName();
        doAnswer(call -> { stockThread.set(Thread.currentThread().getName()); return null; })
            .when(this.stock).checkAvailable(eq(3L), eq(1), any());
        when(this.orders.create(eq(7), any())).thenAnswer(call -> {
            thread.set(Thread.currentThread().getName());
            assertEquals("buyer", SecurityContextHolder.getContext().getAuthentication().getName());
            started.countDown();
            assertTrue(release.await(5, TimeUnit.SECONDS));
            return this.order();
        });
        var pending = this.mvc.perform(this.orderRequest("first")).andExpect(status().isAccepted())
            .andExpect(request().asyncNotStarted()).andExpect(jsonPath("$.payload.state").value("QUEUED"))
            .andExpect(jsonPath("$.payload.message").value("排队中"))
            .andExpect(jsonPath("$.payload.requestId").value("seckill_request_first"))
            .andExpect(jsonPath("$.payload.order").doesNotExist()).andReturn();
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            assertTrue(thread.get().startsWith("seckill-order-"));
            assertEquals(httpThread, stockThread.get());
            assertFalse(pending.getRequest().isAsyncStarted());
            this.mvc.perform(this.resultRequest("first")).andExpect(status().isOk())
                .andExpect(jsonPath("$.payload.state").value("QUEUED"));
            verify(this.orders, never()).fetchByRequestForUser(anyString(), anyInt());
        } finally { release.countDown(); }
        this.awaitResult("first", true);
        verify(this.orders).create(eq(7), any());
        verify(this.stock, never()).reserve(anyLong(), anyInt(), anyString(), anyInt(), anyInt(), anyInt(), anyInt());
    }

    @Test
    void boundedBlockingQueueRejectsTheThirdRequestBeforeWrites() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(this.orders.create(eq(7), any())).thenAnswer(call -> {
            started.countDown();
            assertTrue(release.await(5, TimeUnit.SECONDS));
            return this.order();
        });
        this.mvc.perform(this.orderRequest("first")).andExpect(status().isAccepted());
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            this.mvc.perform(this.orderRequest("second")).andExpect(status().isAccepted());
            this.mvc.perform(this.orderRequest("third")).andExpect(status().isServiceUnavailable())
                .andExpect(request().asyncNotStarted()).andExpect(jsonPath("$.status").value(false))
                .andExpect(jsonPath("$.payload.message").value("秒杀请求过多，请稍后重试"));
            verify(this.orders, times(1)).create(eq(7), any());
        } finally { release.countDown(); }
        this.awaitResult("second", true);
        this.mvc.perform(this.orderRequest("third")).andExpect(status().isAccepted());
        this.awaitResult("third", true);
        verify(this.orders, times(3)).create(eq(7), any());
    }

    @Test
    void aQueuedRequestCanFailAndTheResultReportsTheBusinessReason() throws Exception {
        when(this.orders.create(eq(7), any())).thenThrow(new TradeFailedException("秒杀商品已抢完"));
        this.mvc.perform(this.orderRequest("soldout")).andExpect(status().isAccepted());
        this.awaitResult("soldout", false);
        this.mvc.perform(this.resultRequest("soldout")).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value(false))
            .andExpect(jsonPath("$.payload.state").value("FAILED"))
            .andExpect(jsonPath("$.payload.message").value("秒杀商品已抢完"));
    }

    @Test
    void soldOutRedisStockRejectsWithoutEnteringTheExecutor() throws Exception {
        doThrow(new TradeFailedException("秒杀商品已抢完，请稍后刷新"))
            .when(this.stock).checkAvailable(eq(3L), eq(1), any());
        this.mvc.perform(this.orderRequest("soldout")).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value(false))
            .andExpect(jsonPath("$.payload.message").value("秒杀商品已抢完，请稍后刷新"));
        verify(this.orders, never()).create(anyInt(), any());
    }

    @Test
    void pendingRetriesShareOneTaskAndChangedContentCannotReuseTheRequestId() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(this.orders.create(eq(7), any())).thenAnswer(call -> {
            started.countDown();
            assertTrue(release.await(5, TimeUnit.SECONDS));
            return this.order();
        });
        this.mvc.perform(this.orderRequest("retry")).andExpect(status().isAccepted());
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS));
            this.mvc.perform(this.orderRequest("retry")).andExpect(status().isAccepted());
            this.mvc.perform(this.orderRequest("retry").content(this.body("retry")
                .replace("13900139000", "13800138000"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(false));
            verify(this.orders, times(1)).create(eq(7), any());
        } finally { release.countDown(); }
        this.awaitResult("retry", true);
    }

    @Test
    void expiredResultsAndRedisFailureStillRecoverCommittedOrdersForTheirOwner() throws Exception {
        OrderEntity order = this.order();
        when(this.orders.fetchByRequestForUser("seckill_request_recover", 7)).thenReturn(Optional.of(order));
        this.mvc.perform(this.resultRequest("recover")).andExpect(jsonPath("$.payload.state").value("SUCCEEDED"))
            .andExpect(jsonPath("$.payload.order.id").value(42));
        when(this.results.find(7, "seckill_request_recover"))
            .thenThrow(new TradeFailedException("秒杀服务暂时不可用，请稍后重试"));
        this.mvc.perform(this.resultRequest("recover")).andExpect(jsonPath("$.payload.state").value("SUCCEEDED"));
        this.mvc.perform(this.resultRequest("another")).andExpect(jsonPath("$.payload.state").value("UNKNOWN"))
            .andExpect(jsonPath("$.payload.order").doesNotExist());
        verify(this.orders, never()).create(anyInt(), any());
    }

    @Test
    void pollingRequiresAValidRequestIdAndNeverTrustsTheClientUserId() throws Exception {
        this.mvc.perform(get("/order/seckill-result").header(HttpHeaders.AUTHORIZATION, "Bearer seckill-token")
            .param("requestId", "short")).andExpect(status().isBadRequest());
        this.mvc.perform(this.resultRequest("unknown").param("userId", "999"))
            .andExpect(jsonPath("$.payload.state").value("UNKNOWN"));
        verify(this.orders).fetchByRequestForUser("seckill_request_unknown", 7);
        verify(this.orders, never()).fetchByRequestForUser(anyString(), eq(999));
    }

    private void awaitResult(String suffix, boolean success) {
        await().atMost(5, TimeUnit.SECONDS).untilAsserted(() -> {
            var response = this.mvc.perform(this.resultRequest(suffix)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(success));
            if (success) response.andExpect(jsonPath("$.payload.state").value("SUCCEEDED"))
                .andExpect(jsonPath("$.payload.order.id").value(42))
                .andExpect(jsonPath("$.payload.order.userId").value(7))
                .andExpect(jsonPath("$.payload.order.requestHash").doesNotExist());
        });
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder resultRequest(String suffix) {
        return get("/order/seckill-result").header(HttpHeaders.AUTHORIZATION, "Bearer seckill-token")
            .param("requestId", "seckill_request_" + suffix);
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder orderRequest(String suffix) {
        return post("/order/create").header(HttpHeaders.AUTHORIZATION, "Bearer seckill-token")
            .contentType(MediaType.APPLICATION_JSON).content(this.body(suffix));
    }

    private String body(String suffix) {
        return """
            {"requestId":"seckill_request_%s","items":[{"productId":11,"quantity":1}],"fromCart":false,
             "receiverName":"buyer","receiverPhone":"13900139000","receiverAddress":"address",
             "seckillActivityId":3,"userId":999}
            """.formatted(suffix);
    }

    private OrderEntity order() {
        OrderEntity order = new OrderEntity();
        order.setId(42L);
        order.setUserId(7);
        order.setRequestHash("internal-hash");
        return order;
    }
}
