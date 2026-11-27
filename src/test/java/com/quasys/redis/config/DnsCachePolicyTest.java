package com.quasys.redis.config;

import org.junit.jupiter.api.Test;

import java.security.Security;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * AC5: the JVM caches positive DNS answers for 0 seconds.
 */
class DnsCachePolicyTest {

    @Test
    void applySetsPositiveTtlToZero() {
        Security.setProperty("networkaddress.cache.ttl", "30");
        DnsCachePolicy.apply();
        assertThat(Security.getProperty("networkaddress.cache.ttl")).isEqualTo("0");
    }
}
