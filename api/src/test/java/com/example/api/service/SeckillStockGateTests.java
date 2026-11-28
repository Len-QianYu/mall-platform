package com.example.api.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.example.api.exception.TradeFailedException;

class SeckillStockGateTests {
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final HashOperations<String, Object, Object> inventory = mock(HashOperations.class);
    private final SeckillStockGate gate = new SeckillStockGate(this.redis);

    @BeforeEach
    void setup() { when(this.redis.<Object, Object>opsForHash()).thenReturn(this.inventory); }

    @Test
    void warmStockIsReadWithoutDatabaseWorkOrReservation() {
        when(this.inventory.get(SeckillStockGate.key(3L), "stock")).thenReturn("2");
        this.gate.checkAvailable(3L, 2, () -> { fail("A warm gate must not read MySQL"); return 0; });
        verify(this.inventory).get(SeckillStockGate.key(3L), "stock");
        verify(this.redis, never()).execute(any(), anyList(), any(Object[].class));
    }

    @Test
    void insufficientStockRejectsWithoutLoadingOrReserving() {
        when(this.inventory.get(SeckillStockGate.key(3L), "stock")).thenReturn("0");
        TradeFailedException error = assertThrows(TradeFailedException.class, () ->
            this.gate.checkAvailable(3L, 1, () -> { fail("Sold-out stock is cached"); return 0; }));
        assertTrue(error.getMessage().contains("抢完"));
    }

    @Test
    void redisFailureDoesNotAdmitAnUnverifiedRequest() {
        when(this.inventory.get(anyString(), eq("stock")))
            .thenThrow(new RedisConnectionFailureException("offline"));
        assertThrows(TradeFailedException.class, () -> this.gate.checkAvailable(3L, 1, () -> 3));
    }
}
