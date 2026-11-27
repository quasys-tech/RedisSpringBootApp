package com.quasys.redis;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.RedisTemplate;

/**
 * Tests against a real Redis, configured through the {@code REDIS_*} environment variables.
 * They run only with {@code REDIS_LIVE_TESTS=true}; otherwise JUnit reports them as skipped.
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "REDIS_LIVE_TESTS", matches = "true")
class LiveRedisTests {

    @Autowired
    private RedisTemplate<String, Object> redisTemplate;

    @Test
    void pingReturnsPong() {
        String ping = redisTemplate.execute((RedisConnection connection) -> connection.ping());
        assertThat(ping).isEqualTo("PONG");
    }
}
