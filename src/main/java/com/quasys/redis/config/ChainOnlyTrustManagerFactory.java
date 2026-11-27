package com.quasys.redis.config;

import io.netty.handler.ssl.util.SimpleTrustManagerFactory;

import javax.net.ssl.ManagerFactoryParameters;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509ExtendedTrustManager;
import javax.net.ssl.X509TrustManager;
import java.net.Socket;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

/**
 * Trust manager factory for chain-only TLS verification: the server certificate chain must lead to
 * a trusted CA, but the hostname is not compared with the certificate.
 *
 * <p>Spring Data Redis 3.3 maps {@code verifyPeer} only to Lettuce {@code SslVerifyMode.FULL} or
 * {@code NONE}, and in FULL mode Lettuce turns on HTTPS endpoint identification. JSSE runs that
 * hostname check inside the socket/engine variants of {@code checkServerTrusted}. This factory wraps
 * the base trust manager and sends every socket/engine check to the 2-argument chain check, which
 * validates the chain without endpoint identification. A later Spring Data Redis that supports
 * Lettuce's {@code SslVerifyMode.CA} directly may replace this class (spec C).
 */
public final class ChainOnlyTrustManagerFactory extends SimpleTrustManagerFactory {

    private final TrustManagerFactory delegate;

    public ChainOnlyTrustManagerFactory(TrustManagerFactory delegate) {
        this.delegate = delegate;
    }

    @Override
    protected void engineInit(KeyStore keyStore) {
        // The delegate is already initialized.
    }

    @Override
    protected void engineInit(ManagerFactoryParameters managerFactoryParameters) {
        // The delegate is already initialized.
    }

    @Override
    protected TrustManager[] engineGetTrustManagers() {
        for (TrustManager trustManager : delegate.getTrustManagers()) {
            if (trustManager instanceof X509TrustManager x509TrustManager) {
                return new TrustManager[] { new ChainOnlyTrustManager(x509TrustManager) };
            }
        }
        throw new IllegalStateException("The base trust manager factory provides no X509TrustManager");
    }

    /** Checks the certificate chain only; never runs endpoint identification. */
    static final class ChainOnlyTrustManager extends X509ExtendedTrustManager {

        private final X509TrustManager delegate;

        ChainOnlyTrustManager(X509TrustManager delegate) {
            this.delegate = delegate;
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            delegate.checkServerTrusted(chain, authType);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket)
                throws CertificateException {
            delegate.checkServerTrusted(chain, authType);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine)
                throws CertificateException {
            delegate.checkServerTrusted(chain, authType);
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            delegate.checkClientTrusted(chain, authType);
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket)
                throws CertificateException {
            delegate.checkClientTrusted(chain, authType);
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine)
                throws CertificateException {
            delegate.checkClientTrusted(chain, authType);
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return delegate.getAcceptedIssuers();
        }
    }
}
