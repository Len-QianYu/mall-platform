package com.example.api.service;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.security.concurrent.DelegatingSecurityContextRunnable;
import org.springframework.stereotype.Component;

import com.example.api.dto.TradeRequests;
import com.example.api.entity.OrderEntity;
import com.example.api.exception.TradeFailedException;
import com.example.api.service.SeckillOrderResultStore.Outcome;
import com.example.api.utils.OrderRequestSignature;
import com.example.api.utils.ResultTemplate;

@Component
public class SeckillOrderDispatcher {
    private static final Logger log = LoggerFactory.getLogger(SeckillOrderDispatcher.class);
    private final ThreadPoolTaskExecutor executor;
    private final boolean enabled;
    private final Duration timeout;
    private final OrderService orders;
    private final SeckillService seckill;
    private final SeckillStockGate stock;
    private final SeckillOrderResultStore results;
    // Only accepted work is retained in memory, bounded by the executor and active HTTP callers.
    private final Map<RequestKey, Submission> pending = new ConcurrentHashMap<>();

    private record RequestKey(Integer userId, String requestId) {}
    private record Submission(String hash, long submittedAtNanos) {}

    public SeckillOrderDispatcher(@Qualifier("seckillOrderExecutor") ThreadPoolTaskExecutor executor,
        @Value("${seckill.executor.enabled:true}") boolean enabled,
        @Value("${seckill.executor.timeout:60s}") Duration timeout, OrderService orders,
        SeckillService seckill, SeckillStockGate stock, SeckillOrderResultStore results) {
        if (timeout.isNegative() || timeout.isZero()) throw new IllegalArgumentException("Seckill timeout must be positive");
        this.executor = executor;
        this.enabled = enabled;
        this.timeout = timeout;
        this.orders = orders;
        this.seckill = seckill;
        this.stock = stock;
        this.results = results;
    }

    public boolean isEnabled() { return this.enabled; }

    public Object dispatch(Integer userId, TradeRequests.OrderCreate request) {
        Map<Integer, Integer> quantities = OrderRequestSignature.quantities(request);
        if (quantities.size() != 1 || Boolean.TRUE.equals(request.fromCart())) {
            throw new TradeFailedException("秒杀商品请单独结算，不能与购物车商品混合下单");
        }
        String hash = OrderRequestSignature.hash(request, quantities);
        RequestKey key = new RequestKey(userId, request.requestId());
        Submission active = this.pending.get(key);
        if (active != null) {
            requireSameContent(active.hash(), hash);
            return queued(request.requestId());
        }
        Optional<Outcome> completed;
        try { completed = this.results.find(userId, request.requestId()); }
        catch (TradeFailedException unavailable) {
            Optional<OrderEntity> existing = this.orders.fetchByRequestForUser(request.requestId(), userId);
            if (existing.isEmpty()) throw unavailable;
            requireSameContent(existing.get().getRequestHash(), hash);
            return succeeded(existing.get());
        }
        if (completed.isPresent() && completed.get().orderId() != null) {
            requireSameContent(completed.get().requestHash(), hash);
            return this.result(userId, request.requestId());
        }

        var item = quantities.entrySet().iterator().next();
        try {
            // This runs in the HTTP thread. A warm inventory hash needs only a Redis read;
            // cache misses load a DB snapshot, never overwrite concurrent Lua deductions.
            this.stock.checkAvailable(request.seckillActivityId(), item.getValue(), () ->
                this.seckill.stockForAdmission(request.seckillActivityId(), item.getKey(), item.getValue()));
        } catch (TradeFailedException rejected) {
            // Even after result TTL expiry, a sold-out campaign must not hide a committed retry.
            Optional<OrderEntity> existing = this.orders.fetchByRequestForUser(request.requestId(), userId);
            if (existing.isEmpty()) throw rejected;
            requireSameContent(existing.get().getRequestHash(), hash);
            return succeeded(existing.get());
        }

        Submission submission = new Submission(hash, System.nanoTime());
        Submission previous = this.pending.putIfAbsent(key, submission);
        if (previous != null) {
            requireSameContent(previous.hash(), hash);
            return queued(request.requestId());
        }
        try {
            // ThreadPoolTaskExecutor uses a bounded LinkedBlockingQueue and AbortPolicy.
            // No inventory is reserved before successful submission; a rejection needs no compensation.
            this.executor.execute(new DelegatingSecurityContextRunnable(() -> this.create(key, submission, request)));
        } catch (RuntimeException rejected) {
            this.pending.remove(key, submission);
            throw rejected;
        }
        return queued(request.requestId());
    }

    private void create(RequestKey key, Submission submission, TradeRequests.OrderCreate request) {
        try {
            if (System.nanoTime() - submission.submittedAtNanos() > this.timeout.toNanos()) {
                throw new TradeFailedException("秒杀请求排队超时，请复用原请求号重试");
            }
            OrderEntity order = this.orders.create(key.userId(), request);
            this.results.save(key.userId(), key.requestId(), new Outcome(submission.hash(), order.getId(), null));
        } catch (TradeFailedException failure) {
            this.results.save(key.userId(), key.requestId(), new Outcome(submission.hash(), null, failure.getMessage()));
        } catch (RuntimeException failure) {
            log.error("秒杀后台下单失败: {}", failure.getClass().getSimpleName());
            this.results.save(key.userId(), key.requestId(),
                new Outcome(submission.hash(), null, "秒杀下单失败，请复用原请求号重试"));
        } finally {
            this.pending.remove(key, submission);
        }
    }

    public ResultTemplate result(Integer userId, String requestId) {
        if (this.pending.containsKey(new RequestKey(userId, requestId))) return queuedResult(requestId);
        Optional<Outcome> outcome;
        try { outcome = this.results.find(userId, requestId); }
        catch (TradeFailedException unavailable) { outcome = Optional.empty(); }
        // Only a committed row owned by the authenticated user can produce SUCCEEDED.
        Optional<OrderEntity> order = this.orders.fetchByRequestForUser(requestId, userId);
        if (order.isPresent()) return succeeded(order.get());
        if (outcome.isPresent() && outcome.get().orderId() == null) {
            return failed("FAILED", outcome.get().message());
        }
        return failed("UNKNOWN", "秒杀结果暂未确认，请复用原请求号重试");
    }

    private static void requireSameContent(String previous, String current) {
        if (!Objects.equals(previous, current)) {
            throw new TradeFailedException("该下单请求号已用于其他订单内容，请重新发起结算");
        }
    }

    private static ResponseEntity<ResultTemplate> queued(String requestId) {
        return ResponseEntity.accepted().body(queuedResult(requestId));
    }

    private static ResultTemplate queuedResult(String requestId) {
        return new ResultTemplate().putPayload("state", "QUEUED").putPayload("requestId", requestId)
            .putPayload("pollAfterMs", 250).putPayload("message", "排队中");
    }

    private static ResultTemplate succeeded(OrderEntity order) {
        return new ResultTemplate().putPayload("state", "SUCCEEDED").putPayload("order", order)
            .putPayload("message", "下单成功");
    }

    private static ResultTemplate failed(String state, String message) {
        ResultTemplate response = new ResultTemplate().putPayload("state", state).putPayload("message", message);
        response.setStatus(false);
        return response;
    }
}
