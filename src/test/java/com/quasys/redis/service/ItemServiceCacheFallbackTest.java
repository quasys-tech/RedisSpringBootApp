package com.quasys.redis.service;

import com.quasys.redis.config.CacheConfiguration;
import com.quasys.redis.config.RedisConfigurationProperties;
import com.quasys.redis.config.RedisJsonSerialization;
import com.quasys.redis.model.Item;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.cache.Cache;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.core.RedisTemplate;
import testfixtures.outside.Canary;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Behavior 4: a cached value that names a class outside {@code com.quasys} is a cache miss.
 * The error handler logs a WARN, the method reads from the source and the entry is rewritten.
 * Uses a mocked {@link RedisCacheWriter}, so no Redis server is needed.
 */
@ExtendWith(OutputCaptureExtension.class)
class ItemServiceCacheFallbackTest {

    private static final byte[] CANARY_PAYLOAD =
            "{\"@class\":\"testfixtures.outside.Canary\",\"name\":\"x\"}".getBytes(StandardCharsets.UTF_8);

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(CacheTestConfiguration.class);

    @BeforeEach
    void resetCanary() {
        Canary.INSTANCES.set(0);
    }

    @Test
    void rejectedCachedValueFallsBackToSourceAndIsRewritten(CapturedOutput output) {
        runner.run(context -> {
            RedisCacheWriter writer = context.getBean(RedisCacheWriter.class);
            stubGet(writer, CANARY_PAYLOAD);

            Item item = context.getBean(ItemService.class).getItemById("1");

            assertThat(item).isNotNull();
            assertThat(item.getName()).isEqualTo("Enterprise SSD");
            assertThat(Canary.INSTANCES.get()).isZero();
            assertThat(output).contains("Redis Cache GET error on cache 'items'");

            ArgumentCaptor<byte[]> written = ArgumentCaptor.forClass(byte[].class);
            verify(writer, times(1)).put(eq("items"), aryEq(key("items:1")), written.capture(), any());
            Object rewritten = RedisJsonSerialization.jsonSerializer().deserialize(written.getValue());
            assertThat(rewritten).isInstanceOf(Item.class);
            assertThat(((Item) rewritten).getId()).isEqualTo("1");
        });
    }

    @Test
    void cachedEntryWrittenBeforeUpgradeIsReturned(CapturedOutput output) {
        runner.run(context -> {
            RedisCacheWriter writer = context.getBean(RedisCacheWriter.class);
            stubGet(writer, itemWrittenByBoot3());

            Item item = context.getBean(ItemService.class).getItemById("1");

            assertThat(item.getCreatedAt()).isEqualTo(LocalDateTime.of(2026, 1, 2, 3, 4, 5));
            assertThat(item.getName()).isEqualTo("Enterprise SSD");
            verify(writer, never()).put(eq("items"), any(byte[].class), any(byte[].class), any());
            assertThat(output).doesNotContain("Redis Cache GET error");
        });
    }

    @Test
    void cachedItemAndStringRoundTripThroughCache() {
        runner.run(context -> {
            RedisCacheWriter writer = context.getBean(RedisCacheWriter.class);
            Cache cache = context.getBean(RedisCacheManager.class).getCache("items");
            assertThat(cache).isNotNull();

            Item item = new Item("1", "Enterprise SSD", "Hardware", 299.99, LocalDateTime.of(2026, 1, 2, 3, 4, 5));
            cache.put("a", item);
            stubGet(writer, lastWrittenValue(writer, "items:a", 1));
            assertThat(cache.get("a")).isNotNull();
            assertThat(cache.get("a").get()).usingRecursiveComparison().isEqualTo(item);

            cache.put("b", "plain-value");
            stubGet(writer, lastWrittenValue(writer, "items:b", 1));
            assertThat(cache.get("b")).isNotNull();
            assertThat(cache.get("b").get()).isEqualTo("plain-value");
        });
    }

    /** Exact bytes the Boot 3.3.4 build wrote for item 1 (spec C AC5). */
    private static byte[] itemWrittenByBoot3() throws IOException {
        try (InputStream in = ItemServiceCacheFallbackTest.class.getResourceAsStream("/cache/item-1-written-by-boot-3.json")) {
            assertThat(in).as("cache/item-1-written-by-boot-3.json").isNotNull();
            return in.readAllBytes();
        }
    }

    private static byte[] key(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] lastWrittenValue(RedisCacheWriter writer, String key, int expectedCalls) {
        ArgumentCaptor<byte[]> written = ArgumentCaptor.forClass(byte[].class);
        verify(writer, times(expectedCalls)).put(eq("items"), aryEq(key(key)), written.capture(), any());
        return written.getValue();
    }

    private static void stubGet(RedisCacheWriter writer, byte[] payload) {
        when(writer.get(eq("items"), any(byte[].class))).thenReturn(payload);
        when(writer.get(eq("items"), any(byte[].class), any())).thenReturn(payload);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableCaching
    static class CacheTestConfiguration {

        @Bean
        RedisConfigurationProperties redisConfigurationProperties() {
            RedisConfigurationProperties properties = new RedisConfigurationProperties();
            properties.setCacheTtls(Map.of("items", 300L));
            properties.setKeyPrefix("");
            return properties;
        }

        @Bean
        RedisCacheWriter redisCacheWriter() {
            return mock(RedisCacheWriter.class);
        }

        @Bean
        RedisCacheManager cacheManager(RedisConfigurationProperties properties, RedisCacheWriter writer) {
            return new CacheConfiguration(properties).createCacheManager(writer);
        }

        @Bean
        CachingConfigurer cachingConfigurer(RedisConfigurationProperties properties) {
            CacheErrorHandler errorHandler = new CacheConfiguration(properties).errorHandler();
            return new CachingConfigurer() {
                @Override
                public CacheErrorHandler errorHandler() {
                    return errorHandler;
                }
            };
        }

        @Bean
        @SuppressWarnings("unchecked")
        ItemService itemService() {
            return new ItemService(mock(RedisTemplate.class));
        }
    }
}
