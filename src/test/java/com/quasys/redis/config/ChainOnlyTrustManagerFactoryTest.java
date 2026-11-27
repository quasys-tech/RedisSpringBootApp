package com.quasys.redis.config;

import com.quasys.redis.config.ChainOnlyTrustManagerFactory.ChainOnlyTrustManager;
import org.junit.jupiter.api.Test;

import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.X509TrustManager;
import java.net.Socket;
import java.security.cert.X509Certificate;

import static com.quasys.redis.config.TlsLoopback.handshake;
import static com.quasys.redis.config.TlsLoopback.trustOnly;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

class ChainOnlyTrustManagerFactoryTest {

    private final X509Certificate[] chain = { mock(X509Certificate.class) };

    @Test
    void engineCheckDelegatesToChainOnlyCheck() throws Exception {
        X509TrustManager delegate = mock(X509TrustManager.class);
        SSLEngine engine = mock(SSLEngine.class);

        new ChainOnlyTrustManager(delegate).checkServerTrusted(chain, "RSA", engine);

        verify(delegate, times(1)).checkServerTrusted(chain, "RSA");
        verifyNoMoreInteractions(delegate);
        verifyNoInteractions(engine);
    }

    @Test
    void socketCheckDelegatesToChainOnlyCheck() throws Exception {
        X509TrustManager delegate = mock(X509TrustManager.class);
        Socket socket = mock(Socket.class);

        new ChainOnlyTrustManager(delegate).checkServerTrusted(chain, "RSA", socket);

        verify(delegate, times(1)).checkServerTrusted(chain, "RSA");
        verifyNoMoreInteractions(delegate);
        verifyNoInteractions(socket);
    }

    @Test
    void skipsHostnameButKeepsChain() {
        assertThatCode(() -> handshake(
                new ChainOnlyTrustManagerFactory(trustOnly("classpath:tls/test-ca.crt")), "wrong.test.example"))
                .doesNotThrowAnyException();
    }

    @Test
    void stillRejectsUntrustedChain() {
        assertThatThrownBy(() -> handshake(
                new ChainOnlyTrustManagerFactory(trustOnly("classpath:tls/other-ca.crt")), "redis.test.example"))
                .isInstanceOf(SSLHandshakeException.class);
    }

    @Test
    void fullCheckRejectsWrongHostname() {
        assertThatThrownBy(() -> handshake(trustOnly("classpath:tls/test-ca.crt"), "wrong.test.example"))
                .isInstanceOf(SSLHandshakeException.class);
        assertThatCode(() -> handshake(trustOnly("classpath:tls/test-ca.crt"), "redis.test.example"))
                .doesNotThrowAnyException();
    }
}
