package com.example.api.configuration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

import java.net.InetSocketAddress;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.redisson.config.Credentials;
import org.springframework.boot.data.redis.autoconfigure.DataRedisProperties;

class RedissonConfigurationTests {

    @Test
    void redisAclCredentialsAreProvidedThroughTheResolver() {
        DataRedisProperties redis = new DataRedisProperties();
        redis.setUsername("mall-user");
        redis.setPassword("test-password");
        Credentials credentials = this.credentials(redis);
        assertEquals("mall-user", credentials.getUsername());
        assertEquals("test-password", credentials.getPassword());
    }

    @Test
    void passwordOnlyRedisAuthenticationKeepsTheDefaultUsername() {
        DataRedisProperties redis = new DataRedisProperties();
        redis.setUsername(" ");
        redis.setPassword("test-password");
        Credentials credentials = this.credentials(redis);
        assertNull(credentials.getUsername());
        assertEquals("test-password", credentials.getPassword());
    }

    private Credentials credentials(DataRedisProperties redis) {
        try (var factory = mockStatic(Redisson.class)) {
            factory.when(() -> Redisson.create(any(Config.class))).thenReturn(mock(RedissonClient.class));
            new RedissonConfiguration().redissonClient(redis);
            ArgumentCaptor<Config> configuration = ArgumentCaptor.forClass(Config.class);
            factory.verify(() -> Redisson.create(configuration.capture()));
            return configuration.getValue().getCredentialsResolver()
                .resolve(new InetSocketAddress("127.0.0.1", 6379)).toCompletableFuture().join();
        }
    }
}
