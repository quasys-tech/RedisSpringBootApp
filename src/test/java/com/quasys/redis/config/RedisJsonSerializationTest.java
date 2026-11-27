package com.quasys.redis.config;

import com.quasys.redis.model.Item;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.data.redis.serializer.SerializationException;
import testfixtures.outside.Canary;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class RedisJsonSerializationTest {

    static final byte[] CANARY_PAYLOAD =
            "{\"@class\":\"testfixtures.outside.Canary\",\"name\":\"x\"}".getBytes(StandardCharsets.UTF_8);
    static final byte[] HASHMAP_PAYLOAD =
            "{\"@class\":\"java.util.HashMap\",\"k\":\"v\"}".getBytes(StandardCharsets.UTF_8);

    @BeforeEach
    void resetCanary() {
        Canary.INSTANCES.set(0);
    }

    @Test
    void rejectsApplicationOutsideTypeWithoutCreatingIt() {
        assertThatThrownBy(() -> RedisJsonSerialization.jsonSerializer().deserialize(CANARY_PAYLOAD))
                .isInstanceOf(SerializationException.class);
        assertThat(Canary.INSTANCES.get()).isZero();
    }

    @Test
    void rejectsJdkTypeOutsideAllowedPackage() {
        assertThatThrownBy(() -> RedisJsonSerialization.jsonSerializer().deserialize(HASHMAP_PAYLOAD))
                .isInstanceOf(SerializationException.class);
    }

    @Test
    void itemRoundTrips() {
        assertItemRoundTrips(RedisJsonSerialization.jsonSerializer());
    }

    @Test
    void plainStringRoundTrips() {
        assertStringRoundTrips(RedisJsonSerialization.jsonSerializer());
    }

    @Test
    void jsonSerializerIsJackson3() {
        assertThat(RedisJsonSerialization.jsonSerializer()).isInstanceOf(GenericJacksonJsonRedisSerializer.class);
    }

    @Test
    void readsItemWrittenBeforeUpgrade() throws Exception {
        Object restored = RedisJsonSerialization.jsonSerializer().deserialize(itemWrittenByBoot3());
        assertThat(restored).isInstanceOf(Item.class);
        assertThat(restored).usingRecursiveComparison().isEqualTo(sampleItem());
    }

    @Test
    @SuppressWarnings("unchecked")
    void templateUsesRestrictedSerializer() {
        RedisTemplate<String, Object> template = new RedisConfiguration(new RedisConfigurationProperties())
                .redisTemplate(mock(RedisConnectionFactory.class));

        for (RedisSerializer<?> serializer : new RedisSerializer<?>[] {
                template.getValueSerializer(), template.getHashValueSerializer() }) {
            RedisSerializer<Object> objectSerializer = (RedisSerializer<Object>) serializer;
            assertThatThrownBy(() -> objectSerializer.deserialize(CANARY_PAYLOAD))
                    .isInstanceOf(SerializationException.class);
            assertThat(Canary.INSTANCES.get()).isZero();
            assertItemRoundTrips(objectSerializer);
            assertStringRoundTrips(objectSerializer);
        }
    }

    static Item sampleItem() {
        return new Item("1", "Enterprise SSD", "Hardware", 299.99, LocalDateTime.of(2026, 1, 2, 3, 4, 5));
    }

    /** Exact bytes the Boot 3.3.4 build wrote for {@link #sampleItem()} (spec C AC5). */
    private static byte[] itemWrittenByBoot3() throws IOException {
        try (InputStream in = RedisJsonSerializationTest.class.getResourceAsStream("/cache/item-1-written-by-boot-3.json")) {
            assertThat(in).as("cache/item-1-written-by-boot-3.json").isNotNull();
            return in.readAllBytes();
        }
    }

    private static void assertItemRoundTrips(RedisSerializer<Object> serializer) {
        Item original = sampleItem();
        Object restored = serializer.deserialize(serializer.serialize(original));
        assertThat(restored).isInstanceOf(Item.class);
        assertThat(restored).usingRecursiveComparison().isEqualTo(original);
    }

    private static void assertStringRoundTrips(RedisSerializer<Object> serializer) {
        String original = "concurrency-val-1";
        assertThat(serializer.deserialize(serializer.serialize(original))).isEqualTo(original);
    }
}
