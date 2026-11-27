package com.quasys.redis.config;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.jsontype.BasicPolymorphicTypeValidator;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;

/**
 * The single JSON serializer for values stored in Redis, shared by the cache manager and the
 * {@code RedisTemplate}.
 *
 * <p>Values carry their Java type in an {@code @class} property, so Jackson must pick a class from
 * data that anyone with write access to the database can change. Allowing any class lets such a
 * writer make the app instantiate arbitrary JDK or library types (a known deserialization gadget
 * risk). The polymorphic type validator therefore only accepts subtypes whose name starts with
 * {@value #ALLOWED_TYPE_PREFIX}; strings, numbers and booleans need no type id and still round-trip.
 *
 * <p>Upgrade note: entries written by older versions that name another class fail to deserialize.
 * On a cache read the cache error handler treats that as a miss, the method reads from the source
 * and the entry is rewritten in the current format; nothing has to be flushed.
 */
public final class RedisJsonSerialization {

    /** Only classes in this package tree may be created from JSON read out of Redis. */
    public static final String ALLOWED_TYPE_PREFIX = "com.quasys.";

    private RedisJsonSerialization() {
    }

    public static GenericJackson2JsonRedisSerializer jsonSerializer() {
        ObjectMapper objectMapper = new ObjectMapper();
        objectMapper.registerModule(new JavaTimeModule());
        objectMapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        objectMapper.activateDefaultTyping(
                BasicPolymorphicTypeValidator.builder().allowIfSubType(ALLOWED_TYPE_PREFIX).build(),
                ObjectMapper.DefaultTyping.NON_FINAL,
                JsonTypeInfo.As.PROPERTY
        );
        return new GenericJackson2JsonRedisSerializer(objectMapper);
    }
}
