package com.example.api.service;

import java.time.Duration;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import com.example.api.exception.TradeFailedException;

import tools.jackson.databind.json.JsonMapper;

/** Short-lived terminal results; order rows remain the durable source of success. */
@Component
public class SeckillOrderResultStore {
    private static final Logger log = LoggerFactory.getLogger(SeckillOrderResultStore.class);
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private final StringRedisTemplate redis;
    private final Duration ttl;

    public SeckillOrderResultStore(StringRedisTemplate redis,
        @Value("${seckill.executor.result-ttl:10m}") Duration ttl) {
        if (ttl.isNegative() || ttl.isZero()) throw new IllegalArgumentException("Result TTL must be positive");
        this.redis = redis;
        this.ttl = ttl;
    }

    public record Outcome(String requestHash, Long orderId, String message) {}

    public static String key(Integer userId, String requestId) {
        return "mall:seckill:result:" + userId + ":" + requestId;
    }

    public Optional<Outcome> find(Integer userId, String requestId) {
        try {
            String value = this.redis.opsForValue().get(key(userId, requestId));
            return value == null ? Optional.empty() : Optional.of(MAPPER.readValue(value, Outcome.class));
        } catch (RuntimeException unavailable) {
            throw new TradeFailedException("秒杀服务暂时不可用，请稍后重试");
        }
    }

    public void save(Integer userId, String requestId, Outcome outcome) {
        try {
            this.redis.opsForValue().set(key(userId, requestId), MAPPER.writeValueAsString(outcome), this.ttl);
        } catch (RuntimeException unavailable) {
            // A result cache failure must not turn a committed order into a reported failure.
            log.warn("秒杀结果缓存写入失败，可按请求号查库恢复: {}", unavailable.getClass().getSimpleName());
        }
    }
}
