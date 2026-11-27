package com.quasys.redis.config;

import java.security.Security;

/**
 * Makes the JVM cache positive DNS answers for 0 seconds.
 *
 * <p>The JDK reads {@code networkaddress.cache.ttl} once, at the first name lookup, so
 * {@link #apply()} must run before any lookup. Lettuce resolves hosts through the JDK
 * ({@code netty-resolver-dns} is not on the classpath), so after a GSLB or Active-Active
 * failover the new address is used on the next reconnect.
 */
public final class DnsCachePolicy {

    public static final String POSITIVE_TTL_PROPERTY = "networkaddress.cache.ttl";
    public static final String POSITIVE_TTL_SECONDS = "0";

    private DnsCachePolicy() {
    }

    public static void apply() {
        Security.setProperty(POSITIVE_TTL_PROPERTY, POSITIVE_TTL_SECONDS);
    }
}
