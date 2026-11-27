package com.quasys.redis.config;

import org.springframework.boot.ssl.SslBundle;

import javax.net.ssl.TrustManagerFactory;
import java.security.GeneralSecurityException;
import java.security.KeyStore;

/**
 * The effective Redis TLS verification: mode, the trust manager factory Lettuce uses, and a
 * human-readable description of where the trusted CAs come from (for the startup log).
 *
 * @param mode                the verification mode
 * @param trustManagerFactory the trust managers to install; {@code null} only in {@link RedisTlsMode#NONE}
 * @param trustSource         where the trusted CAs come from, for example the SSL bundle name
 */
public record RedisTlsSettings(RedisTlsMode mode, TrustManagerFactory trustManagerFactory, String trustSource) {

    /**
     * Resolves the settings. {@code disable-peer-verification} wins and gives {@link RedisTlsMode#NONE}.
     * Otherwise the CAs come from the SSL bundle when it has a trust store (a configured PEM CA file),
     * else from the JVM default trust store; {@code verify-hostname=false} gives
     * {@link RedisTlsMode#CHAIN_ONLY}, otherwise {@link RedisTlsMode#FULL}.
     *
     * @param ssl         the application's TLS properties
     * @param trustBundle the SSL bundle named by {@code spring.data.redis.ssl.bundle}, or {@code null}
     * @param bundleName  the bundle's name, or {@code null}
     */
    public static RedisTlsSettings resolve(RedisConfigurationProperties.SslProperties ssl, SslBundle trustBundle,
            String bundleName) {
        if (ssl.isDisablePeerVerification()) {
            return new RedisTlsSettings(RedisTlsMode.NONE, null, "none");
        }
        TrustManagerFactory base;
        String trustSource;
        if (trustBundle != null && trustBundle.getStores().getTrustStore() != null) {
            base = trustBundle.getManagers().getTrustManagerFactory();
            trustSource = "PEM CA from SSL bundle '" + bundleName + "'";
        }
        else {
            base = jvmDefaultTrustManagerFactory();
            trustSource = "JVM default trust store";
        }
        if (ssl.isVerifyHostname()) {
            return new RedisTlsSettings(RedisTlsMode.FULL, base, trustSource);
        }
        return new RedisTlsSettings(RedisTlsMode.CHAIN_ONLY, new ChainOnlyTrustManagerFactory(base), trustSource);
    }

    private static TrustManagerFactory jvmDefaultTrustManagerFactory() {
        try {
            TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            factory.init((KeyStore) null);
            return factory;
        }
        catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Could not load the JVM default trust store", ex);
        }
    }
}
