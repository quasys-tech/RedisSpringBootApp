package com.quasys.redis.config;

/**
 * How the Redis server's TLS certificate is verified.
 */
public enum RedisTlsMode {

    /** Certificate chain and hostname are verified (default). */
    FULL,

    /** Certificate chain is verified; the hostname is not compared with the certificate. */
    CHAIN_ONLY,

    /** Nothing is verified. For throwaway test setups only; logs a WARN on every startup. */
    NONE
}
