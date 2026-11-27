package com.quasys.redis.config;

import org.springframework.data.redis.serializer.GenericJacksonJsonRedisSerializer;
import tools.jackson.databind.jsontype.BasicPolymorphicTypeValidator;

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
 * and the entry is rewritten in the current format; nothing has to be flushed. The Jackson 3
 * serializer writes the same {@code @class} format as the Jackson 2 serializer it replaced, so
 * entries written before the Spring Boot 4 upgrade stay readable.
 */
public final class RedisJsonSerialization {

    /** Only classes in this package tree may be created from JSON read out of Redis. */
    public static final String ALLOWED_TYPE_PREFIX = "com.quasys.";

    private RedisJsonSerialization() {
    }

    public static GenericJacksonJsonRedisSerializer jsonSerializer() {
        return GenericJacksonJsonRedisSerializer.builder()
                .enableDefaultTyping(BasicPolymorphicTypeValidator.builder().allowIfSubType(ALLOWED_TYPE_PREFIX).build())
                .build();
    }
}
