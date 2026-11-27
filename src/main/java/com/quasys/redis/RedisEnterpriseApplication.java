package com.quasys.redis;

import com.quasys.redis.config.DnsCachePolicy;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Spring Boot Application demonstrating Redis Enterprise Best Practices using Lettuce.
 */
@SpringBootApplication
public class RedisEnterpriseApplication {

    // A static initializer runs before main and before Spring resolves any host,
    // so the JVM reads the DNS cache TTL of 0 at its first lookup.
    static {
        DnsCachePolicy.apply();
    }

    public static void main(String[] args) {
        SpringApplication.run(RedisEnterpriseApplication.class, args);
    }
}
